# Shop Profile Fixes & Rejected Shop Edit/Resubmit Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix all data-loss and stale-state bugs in Shop Profile updates (including enforcing bank holder name == CCCD legal name), and enable shop owners whose shop registration was `REJECTED` to reopen the 4-step eKYC registration modal pre-filled with their previous submission, see the rejection reason, update fields (with fixed `slug` and conditional Napas re-lookup), and atomically resubmit for approval.

**Architecture:** Extend the backend `Shop` aggregate and `ShopService`/`ShopController` with pessimistic row locking on `updateProfile`, CCCD legal-name matching on profile bank updates, an OWNER-only `GET /api/shops/{id}/registration` read endpoint (returning short-lived presigned GET URLs for KYC uploads), `statusReason` in `SellerShopMembershipResponse`, and an atomic `POST /api/shops/{id}/resubmit` accepting an optional `ResubmitShopRequest` body. Sync OpenAPI (`docs/openapi.json`) to regenerate Orval React Query hooks in `fashionstore-ui`, then fix `sellerAdapters` / `ShopDashboard` / `SellerProfileTab` and add edit-and-resubmit mode to `MyShopsTab` / `Account` / `ShopKycRegistrationModal`.

**Tech Stack:**
- Backend (`d:\fashionstore\fashionstore`): Java 21, Spring Boot 4, Spring Data JDBC, PostgreSQL + Testcontainers, springdoc-openapi, Gradle (`.\gradlew.bat`), NullAway.
- Frontend (`d:\fashionstore\fashionstore-ui`): React 19, TypeScript, Vite Plus (`vp`), Tailwind CSS v4, TanStack React Query, Orval (`pnpm codegen`), Vitest (`vp test run`), `pnpm`.

**Spec:** `d:\fashionstore\fashionstore\docs\superpowers\specs\2026-12-09-shop-profile-fix-and-rejected-resubmit-design.md`

## Global Constraints

- Backend (`fashionstore/AGENTS.md`): No ternary operators (`? :`) — use `if` + early `return`; entity forbids `@Data`/`@Setter`/`@EqualsAndHashCode`; NullAway enforced at `ERROR` (use `@Nullable` only when genuinely optional); exception messages in English; full springdoc annotations (`@Operation`, `@ApiResponse`, `@Parameter`, `@Schema`, `@SecurityRequirement`); `.\gradlew.bat test` green.
- Frontend (`fashionstore-ui/AGENTS.md`): `pnpm` only (never `npm`); no ternary operators (`? :`) — use `if` + early `return` and `&&` in JSX; never hand-edit `generated/` (regenerate from `docs/openapi.json` via `pnpm codegen`); `pnpm format`, `pnpm lint` (0 errors, 0 warnings), `pnpm test`, `pnpm build` green.
- Security & privacy: `GET /api/shops/{slug}` and `GET /api/shops/mine` must remain free of KYC PII and KYC upload URLs; KYC images are served only via `S3UrlService.presignKycRead(...)` on OWNER-only `GET /api/shops/{id}/registration`.
- Git hygiene: `d:\fashionstore\fashionstore` and `d:\fashionstore\fashionstore-ui` are separate git repositories; `fashionstore-ui` has unrelated pre-existing modified files — stage only files touched by this plan.
- No DB schema migrations are needed (all columns already exist in `shop`).

## Review Focus

1. **Partial profile update without `bankHolder` (e.g. `SellerChatTab` saving `autoReplyText`):** Sending `bankHolder = null` to `PATCH /api/shops/{id}/profile` must succeed without triggering the CCCD legal-name check and must preserve existing bank fields, logo, and banner. *(Pinned in Task 1)*
2. **Saving Shop Profile without re-uploading logo/banner vs explicitly removing one:** Keeping images untouched must echo existing `logoUploadId`/`bannerUploadId` (preserving them), clicking "Bỏ ảnh" must send `null` (deleting that image), and sequential mutations must never overwrite each other. *(Pinned in Task 1 & Task 4)*
3. **Editing `legalName` in Step 2 of rejected-shop modal while leaving bank/STK untouched in Step 3:** Even though unchanged bank + account number skips mandatory Napas re-lookup, Step 3 must still block progression when `normalizeLegalName(bankHolder) !== normalizeLegalName(legalName)`, and backend `resubmit` must reject mismatches with `400`. *(Pinned in Task 2 & Task 5)*
4. **Access control & state-transition guards on registration read and resubmit:** `STAFF` or non-member calling `GET /api/shops/{id}/registration` or `POST /api/shops/{id}/resubmit` must receive `403 Forbidden`; `OWNER` resubmitting with payload on a `PENDING`/`APPROVED`/`SUSPENDED` shop must receive `409 Conflict` without mutating any field. *(Pinned in Task 2 & Task 5)*
5. **Direct load / F5 on `/shop?tab=profile` when `mineQuery` resolves after `membershipsQuery`:** `ShopDashboard` must render `<TabLoading />` until `currentShop` is available so `SellerProfileTab` never mounts with empty fallback fields. *(Pinned in Task 4)*

---

## File Structure

### Backend (`d:\fashionstore\fashionstore`)
- Create `src/main/java/com/minhnbnt/fashionstore/dto/shop/ShopRegistrationResponse.java` — owner-only full registration + KYC + presigned URLs + rejection reason DTO.
- Create `src/main/java/com/minhnbnt/fashionstore/dto/shop/ResubmitShopRequest.java` — resubmit request DTO (same validated fields as `CreateShopRequest` without `slug`).
- Modify `src/main/java/com/minhnbnt/fashionstore/model/Shop.java` — add `updateRegistration(...)` (REJECTED-only).
- Modify `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopService.java` — lock row & enforce CCCD `bankHolder` check in `updateProfile`; validate `logoUploadId`/`bannerUploadId` in `update`; add `getRegistration(ownerId, id)` and `resubmit(ownerId, id, @Nullable ResubmitShopRequest)`.
- Modify `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopController.java` — add `GET /{id}/registration` (`operationId = "getShopRegistration"`) and optional `@RequestBody` on `POST /{id}/resubmit`.
- Modify `src/main/java/com/minhnbnt/fashionstore/dto/shop/SellerShopMembershipResponse.java`, `ShopMemberRepository.java`, `ShopStaffService.java` — expose `@Nullable String statusReason`.
- Modify `src/main/java/com/minhnbnt/fashionstore/infrastructure/seed/DemoShopOpsSeeder.java` — align seeded `bankHolder` with `DemoSeeder` `legalName` (`"NGUYEN HOANG HIEP"`).

### Frontend (`d:\fashionstore\fashionstore-ui`)
- Create `src/lib/shop/personName.ts` + `src/lib/shop/personName.test.ts` — shared Vietnamese accent-insensitive legal-name normalizer (`normalizePersonName`) used by `SellerProfileTab` and `ShopKycRegistrationModal`.
- Modify `src/types/seller/shop.ts` & `src/lib/seller/sellerAdapters.ts` — carry `logoUploadId`/`bannerUploadId`, keep `''` for null media URLs, map `CORPORATE` -> `BUSINESS`, clamp `daysToShip` to `[1, 3]`.
- Modify `src/pages/shop/ShopDashboard.tsx` — wait for `mineQuery` before mounting `SellerProfileTab`.
- Modify `src/components/seller-dashboard-tab/SellerProfileTab.tsx` — echo upload IDs, sequential save + invalidate `mine` & `my-shops`, live CCCD `legalName` check via `useGetShopRegistration`, clearable `returnPolicy`, upload-busy lock, functional state updates.
- Modify `src/components/account/MyShopsTab.tsx` & `src/pages/account/Account.tsx` — render `statusReason` on `REJECTED` cards, open modal in edit mode for `OWNER`, reset modal state via `key`.
- Modify `src/components/shop/ShopKycRegistrationModal.tsx` — add `editShopId?: string | null` mode with pre-fill, rejection banner, fixed `slug`, removable optional `businessCert`, conditional Step 3 Napas verification, and atomic `useResubmitShop` submit.
- Create `src/components/shop/ShopKycRegistrationModal.test.tsx` — unit & interaction tests for create mode and rejected edit/resubmit mode.

---

### Task 1: Backend — Fix Shop Profile Locking, Upload Validation, and CCCD Bank Holder Check

**Files:**
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/features/shop/ShopService.java:200-232`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/infrastructure/seed/DemoShopOpsSeeder.java:64-77`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/ShopServiceTest.java`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/SellerPermissionEnforcementTest.java:426-438`

**Interfaces:**
- Consumes: `ShopRepository.findLockedById(UUID)`, `ShopService.validateImageUpload(UUID, String)`, `ShopService.normalizeName(String)`.
- Produces:
  - `ShopService.update(UUID userId, UUID id, UpdateShopRequest request)` — validates non-null `logoUploadId` and `bannerUploadId` (`400 Bad Request` on missing/non-image/SVG upload).
  - `ShopService.updateProfile(UUID userId, UUID id, UpdateShopProfileRequest request)` — locks row via `lockedShop(id)`; when `request.bankHolder() != null` and `shop.getLegalName() != null && !shop.getLegalName().isBlank()`, enforces `normalizeName(request.bankHolder()).equalsIgnoreCase(normalizeName(shop.getLegalName()))` else throws `400 Bad Request` (`"Bank account holder name must match ID card legal name"`).

- [ ] **Step 1: Write failing tests in `ShopServiceTest.java` and align `SellerPermissionEnforcementTest.java`**

Add tests to `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/ShopServiceTest.java`:
```java
@Test
void updateRejectsUnknownOrNonImageLogoUpload() {
    var ownerId = mirroredUser();
    var created = shops.register(
        ownerId, ShopTestFixtures.createRequest(uploads, "Shop Bad Logo", "shop-bad-logo"));

    assertThatThrownBy(() -> shops.update(ownerId, created.id(),
        new UpdateShopRequest(null, null, UUID.randomUUID(), created.bannerUploadId())))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> shops.update(ownerId, created.id(),
        new UpdateShopRequest(null, null, uploadOf("image/svg+xml"), created.bannerUploadId())))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
}

@Test
void updateProfileRejectsBankHolderNotMatchingLegalName() {
    var ownerId = mirroredUser();
    var created = shops.register(
        ownerId, ShopTestFixtures.createRequest(uploads, "Shop Bank Guard", "shop-bank-guard"));

    var mismatch = new UpdateShopProfileRequest(
        "0901234567", "123 Pho Hue", "Doi tra 7 ngay", 2,
        "Vietcombank", "0123456789", "TRAN THI KHAC", null, "08:00-21:00"
    );

    assertThatThrownBy(() -> shops.updateProfile(ownerId, created.id(), mismatch))
        .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.getReason()).isEqualTo("Bank account holder name must match ID card legal name");
        });
}

@Test
void updateProfileAcceptsNormalizedMatchingBankHolderAndAllowsPartialUpdateWithoutBankHolder() {
    var ownerId = mirroredUser();
    var created = shops.register(
        ownerId, ShopTestFixtures.createRequest(uploads, "Shop Bank Match", "shop-bank-match"));

    // Accent/case/whitespace variation of "NGUYEN VAN A" succeeds and preserves logo/banner
    var matching = new UpdateShopProfileRequest(
        "0909888777", "456 Le Loi", "", 3,
        "Techcombank", "1903999888", "  nguyễn   văn  a ", null, "09:00-22:00"
    );
    var updated = shops.updateProfile(ownerId, created.id(), matching);
    assertThat(updated.phone()).isEqualTo("0909888777");
    assertThat(updated.returnPolicy()).isEqualTo("");
    assertThat(updated.logoUploadId()).isEqualTo(created.logoUploadId());
    assertThat(updated.bannerUploadId()).isEqualTo(created.bannerUploadId());

    // Partial update (e.g., SellerChatTab autoReplyText with bankHolder = null) succeeds
    var autoReply = new UpdateShopProfileRequest(
        null, null, null, null, null, null, null, "Xin chao!", null
    );
    var afterAutoReply = shops.updateProfile(ownerId, created.id(), autoReply);
    assertThat(afterAutoReply.autoReplyText()).isEqualTo("Xin chao!");
    assertThat(afterAutoReply.bankHolder()).isEqualTo("  nguyễn   văn  a ");
}
```
Update `SellerPermissionEnforcementTest.ownerCanUpdateShopProfile` (line 432): change `"NGUYEN VAN OWNER"` to `"NGUYEN VAN A"` (matching `ShopTestFixtures.createRequest` `legalName`).

- [ ] **Step 2: Run targeted tests to verify they fail for the expected reasons**

Run (from `d:\fashionstore\fashionstore`):
```powershell
.\gradlew.bat test --tests "com.minhnbnt.fashionstore.features.shop.ShopServiceTest"
```
Expected: FAIL — `updateRejectsUnknownOrNonImageLogoUpload` fails (FK violation / no 400 validation) and `updateProfileRejectsBankHolderNotMatchingLegalName` fails (no exception thrown).

- [ ] **Step 3: Implement fixes in `ShopService.java` and `DemoShopOpsSeeder.java`**

1. In `ShopService.update(UUID userId, UUID id, UpdateShopRequest request)`:
   - After `access.requireShopRole(userId, id, MemberRole.OWNER, MemberRole.STAFF)`:
     - If `request.logoUploadId() != null`, call `validateImageUpload(request.logoUploadId(), "Shop logo")`.
     - If `request.bannerUploadId() != null`, call `validateImageUpload(request.bannerUploadId(), "Shop banner")`.
2. In `ShopService.updateProfile(UUID userId, UUID id, UpdateShopProfileRequest request)`:
   - Replace `shops.findById(id)` with `var shop = lockedShop(id);`.
   - Keep `access.requireShopRole(userId, id, MemberRole.OWNER);`.
   - Validate bank holder against `shop.getLegalName()` when `request.bankHolder() != null`:
     - Extract a small helper `requireBankHolderMatchesLegalName(String bankHolder, @Nullable String legalName)` (also reused by `register` and `resubmit`): if `legalName != null && !legalName.isBlank()`, compare `normalizeName(bankHolder)` with `normalizeName(legalName)` and throw `ResponseStatusException(HttpStatus.BAD_REQUEST, "Bank account holder name must match ID card legal name")` on mismatch.
3. In `DemoShopOpsSeeder.seedProfile(UUID ownerId, UUID shopId)`:
   - Change `"DEMO OWNER"` to `"NGUYEN HOANG HIEP"` (matches `DemoSeeder.java:165`).

- [ ] **Step 4: Run backend tests to verify Task 1 passes**

Run (from `d:\fashionstore\fashionstore`):
```powershell
.\gradlew.bat test --tests "com.minhnbnt.fashionstore.features.shop.ShopServiceTest" --tests "com.minhnbnt.fashionstore.features.shop.SellerPermissionEnforcementTest" --tests "com.minhnbnt.fashionstore.infrastructure.seed.DemoSeederTest"
```
Expected: BUILD SUCCESSFUL, all tests PASS.

- [ ] **Step 5: Commit Task 1 in `d:\fashionstore\fashionstore`**

```powershell
git -C d:\fashionstore\fashionstore add src/main/java/com/minhnbnt/fashionstore/features/shop/ShopService.java src/main/java/com/minhnbnt/fashionstore/infrastructure/seed/DemoShopOpsSeeder.java src/test/java/com/minhnbnt/fashionstore/features/shop/ShopServiceTest.java src/test/java/com/minhnbnt/fashionstore/features/shop/SellerPermissionEnforcementTest.java
git -C d:\fashionstore\fashionstore commit -m "fix(shop): lock profile updates, validate media uploads, enforce CCCD bank holder match"
```

---

### Task 2: Backend — Owner Registration Read, Atomic Resubmit with Payload, and Membership `statusReason`

**Files:**
- Create: `fashionstore/src/main/java/com/minhnbnt/fashionstore/dto/shop/ShopRegistrationResponse.java`
- Create: `fashionstore/src/main/java/com/minhnbnt/fashionstore/dto/shop/ResubmitShopRequest.java`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/model/Shop.java:280-340`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/features/shop/ShopService.java:180-270,466-506`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/features/shop/ShopController.java:98-120`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/dto/shop/SellerShopMembershipResponse.java`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/features/shop/ShopMemberRepository.java:121-188`
- Modify: `fashionstore/src/main/java/com/minhnbnt/fashionstore/features/shop/ShopStaffService.java:662-698`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/model/ShopTest.java`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/ShopServiceTest.java`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/ShopControllerTest.java`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/controller/SellerShopMembershipControllerTest.java`
- Test: `fashionstore/src/test/java/com/minhnbnt/fashionstore/features/shop/ShopMemberRepositoryIntegrationTest.java`

**Interfaces:**
- Produces:
  - `GET /api/shops/{id}/registration` (`operationId = "getShopRegistration"`) -> `ShopRegistrationResponse` with fields:
    `UUID id`, `String name`, `String slug`, `String description`, `@Nullable String logoUrl`, `@Nullable UUID logoUploadId`, `@Nullable String bannerUrl`, `@Nullable UUID bannerUploadId`, `@Nullable String phone`, `@Nullable String address`, `String sellerType`, `@Nullable String legalName`, `@Nullable String idNumber`, `@Nullable String idIssuedDate`, `@Nullable String idIssuedPlace`, `@Nullable String taxCode`, `@Nullable String idFrontUrl`, `@Nullable UUID idFrontUploadId`, `@Nullable String idBackUrl`, `@Nullable UUID idBackUploadId`, `@Nullable String idSelfieUrl`, `@Nullable UUID idSelfieUploadId`, `@Nullable String businessCertUrl`, `@Nullable UUID businessCertUploadId`, `@Nullable String bankName`, `@Nullable String bankAccount`, `@Nullable String bankHolder`, `String status`, `@Nullable String statusReason`, `String kycStatus`, `@Nullable String kycRejectionReason`.
  - `POST /api/shops/{id}/resubmit` (`operationId = "resubmitShop"`) -> accepts `@RequestBody(required = false) @Valid @Nullable ResubmitShopRequest request` -> returns `ShopResponse`. `ResubmitShopRequest` has the exact same fields & Bean Validation annotations as `CreateShopRequest`, **omitting `slug`**.
  - `SellerShopMembershipResponse` gains `@Nullable String statusReason` (after `ShopStatus shopStatus`).
  - `Shop.updateRegistration(...)` updates all registration + eKYC + bank fields (including setting `idDocUploadId = idFrontUploadId`) and throws `409 Conflict` (`"Only rejected shops can update registration"`) if `status != ShopStatus.REJECTED`.

- [ ] **Step 1: Write failing tests across unit, service, repository, and controller suites**

1. `ShopTest.java`:
   - `updateRegistrationUpdatesFieldsOnlyWhenRejected`: verify `REJECTED` shop updates name, description, logo/banner, phone, address, sellerType, legalName, idNumber, idIssuedDate, idIssuedPlace, taxCode, idFront/idBack/idSelfie/businessCert (and `idDocUploadId == idFrontUploadId`), bankName/bankAccount/bankHolder, while keeping original `slug`; verify calling `updateRegistration` on `PENDING` or `APPROVED` throws `ResponseStatusException` with `HttpStatus.CONFLICT`.
2. `ShopServiceTest.java`:
   - `ownerReadsFullRegistrationWithPresignedKycUrlsAndReason`: register shop, reject with `"Ảnh CCCD bị mờ"`, call `shops.getRegistration(ownerId, created.id())`, assert all fields match, `statusReason` & `kycRejectionReason` equal `"Ảnh CCCD bị mờ"`, `logoUrl`/`bannerUrl` are public URLs, `idFrontUrl`/`idBackUrl`/`idSelfieUrl` are presigned URLs (non-null, contain signature query params), and `idFrontUploadId` etc. match.
   - `nonOwnerAndStaffCannotReadRegistration`: verify stranger and active `STAFF` member receive `403 Forbidden` on `shops.getRegistration(...)`.
   - `ownerResubmitsRejectedShopWithUpdatedRegistrationData`: register shop, reject with `"Ảnh CCCD bị mờ"`, call `shops.resubmit(ownerId, created.id(), updatedRequest)` (with new name, phone, legalName, new CCCD upload IDs, new bankHolder matching new legalName, optional businessCert cleared to `null`), assert `status == "PENDING"`, `statusReason == null`, `kycStatus == "PENDING_REVIEW"`, `kycRejectionReason == null`, `slug` unchanged, and `shops.getRegistration(ownerId, created.id())` reflects all updated fields.
   - `resubmitWithPayloadRejectsMismatchedBankHolderAndNonRejectedStatusAndNonOwner`:
     - Mismatched `bankHolder` vs `legalName` -> `400 Bad Request` (shop stays `REJECTED`, unchanged).
     - Invalid/SVG upload ID -> `400 Bad Request`.
     - Shop is `PENDING` or `APPROVED` -> `409 Conflict` (fields untouched).
     - `STAFF` or stranger -> `403 Forbidden`.
   - Keep existing `ownerResubmitsRejectedShop()` calling `shops.resubmit(ownerId, created.id())` (no-body overload) passing.
3. `ShopControllerTest.java`:
   - `getRegistrationReturns200ForAuthenticatedUser` (`GET /api/shops/{id}/registration`) and `getRegistrationWithoutTokenIsUnauthorized` (`401`).
   - `resubmitWithBodyUsesOwnerIdAndRequest` (`POST /api/shops/{id}/resubmit` with valid `ResubmitShopRequest` JSON -> `200`) and `resubmitWithInvalidBodyReturns400` (bad `idNumber` or `idIssuedDate` -> `400`).
4. `SellerShopMembershipControllerTest.java` & `ShopMemberRepositoryIntegrationTest.java`:
   - Update `SellerShopMembershipResponse` construction to include `statusReason`; add assertion that a `REJECTED` shop's `statusReason` is returned by `findMembershipsByUser` and `GET /api/seller/my-shops`.

- [ ] **Step 2: Run targeted backend tests to verify compilation/test failure**

Run (from `d:\fashionstore\fashionstore`):
```powershell
.\gradlew.bat test --tests "com.minhnbnt.fashionstore.model.ShopTest" --tests "com.minhnbnt.fashionstore.features.shop.ShopControllerTest" --tests "com.minhnbnt.fashionstore.features.shop.ShopServiceTest" --tests "com.minhnbnt.fashionstore.features.shop.controller.SellerShopMembershipControllerTest" --tests "com.minhnbnt.fashionstore.features.shop.ShopMemberRepositoryIntegrationTest"
```
Expected: FAIL (missing DTOs / methods).

- [ ] **Step 3: Implement DTOs, `Shop.updateRegistration`, `ShopService`, `ShopController`, and membership `statusReason`**

1. Create `ShopRegistrationResponse.java` with `@Schema` annotations on every field (NullAway compliant; only genuinely optional/nullable fields marked `@Nullable`).
2. Create `ResubmitShopRequest.java` copying the exact field definitions and Jakarta validation constraints from `CreateShopRequest.java` without `slug`.
3. In `Shop.java`: add `updateRegistration(...)` checking `if (status != ShopStatus.REJECTED)` -> throw `ResponseStatusException(HttpStatus.CONFLICT, "Only rejected shops can update registration")`, updating `name`, `description`, `logoUploadId`, `bannerUploadId`, `phone`, `address`, `sellerType` (default `"INDIVIDUAL"` if null), `legalName`, `idNumber`, `idIssuedDate`, `idIssuedPlace`, `taxCode`, `idDocUploadId = idFrontUploadId`, `idFrontUploadId`, `idBackUploadId`, `idSelfieUploadId`, `businessCertUploadId`, `bankName`, `bankAccount`, `bankHolder`, and `updatedAt = Instant.now()`.
4. In `ShopService.java`:
   - Add `getRegistration(@NonNull UUID ownerId, @NonNull UUID id)` (`@Transactional(readOnly = true)`): fetch shop (`404` if missing), call `access.requireShopRole(ownerId, id, MemberRole.OWNER)`, return `toRegistrationResponse(shop)` using `mediaUrlOf(...)` for logo/banner and `kycPresignedUrlOf(...)` (calling `s3Urls.presignKycRead(upload.getS3Key()).url()`) for `idFront`, `idBack`, `idSelfie`, `businessCert`.
   - Keep `resubmit(@NonNull UUID ownerId, @NonNull UUID id)` delegating to `resubmit(ownerId, id, null)`.
   - Implement `resubmit(@NonNull UUID ownerId, @NonNull UUID id, @Nullable ResubmitShopRequest request)`: inside `transition(ownerId, id, "", shop -> { ... })`:
     - `access.requireShopRole(ownerId, id, MemberRole.OWNER);`
     - If `request != null`:
       - Verify `shop.getStatus() == ShopStatus.REJECTED` first (so `409 Conflict` beats validation errors on non-rejected shops).
       - Call `requireBankHolderMatchesLegalName(request.bankHolder(), request.legalName())`.
       - Validate `logoUploadId`, `bannerUploadId`, `idFrontUploadId`, `idBackUploadId`, `idSelfieUploadId` with `validateImageUpload` and `businessCertUploadId` (if non-null) with `validateBusinessCertUpload`.
       - Trim inputs (`trimOrNull` for `sellerType` defaulting to `"INDIVIDUAL"`, `trimOrNull` for `taxCode`), call `shop.updateRegistration(...)`.
     - Call `shop.resubmit();`.
5. In `ShopController.java`:
   - Add `@GetMapping("/{id}/registration")` with `@Operation(operationId = "getShopRegistration", ...)` and complete `@ApiResponse` (200, 401, 403, 404) + `@SecurityRequirement(name = "bearerAuth")`.
   - Update `@PostMapping("/{id}/resubmit")` parameter list to add `@RequestBody(required = false) @Valid @Nullable ResubmitShopRequest request` and call `shops.resubmit(ownerId, id, request)`. Add `@ApiResponse(responseCode = "400", ...)` to its annotations.
6. In `ShopMemberRepository.java`, `ShopStaffService.java`, `SellerShopMembershipResponse.java`:
   - Add `s.status_reason` to the `SELECT` in `findMembershipsByUser`, add `@Nullable String statusReason` to `UserShopMembershipRow` and `SellerShopMembershipResponse`, and pass it through in `ShopStaffService.getMyMemberships`.

- [ ] **Step 4: Run targeted backend tests to verify Task 2 passes**

Run (from `d:\fashionstore\fashionstore`):
```powershell
.\gradlew.bat test --tests "com.minhnbnt.fashionstore.model.ShopTest" --tests "com.minhnbnt.fashionstore.features.shop.ShopControllerTest" --tests "com.minhnbnt.fashionstore.features.shop.ShopServiceTest" --tests "com.minhnbnt.fashionstore.features.shop.controller.SellerShopMembershipControllerTest" --tests "com.minhnbnt.fashionstore.features.shop.ShopMemberRepositoryIntegrationTest"
```
Expected: BUILD SUCCESSFUL, all tests PASS.

- [ ] **Step 5: Commit Task 2 in `d:\fashionstore\fashionstore`**

```powershell
git -C d:\fashionstore\fashionstore add src/main/java/com/minhnbnt/fashionstore/dto/shop/ src/main/java/com/minhnbnt/fashionstore/model/Shop.java src/main/java/com/minhnbnt/fashionstore/features/shop/ src/test/java/com/minhnbnt/fashionstore/
git -C d:\fashionstore\fashionstore commit -m "feat(shop): add owner registration read, atomic resubmit payload, and membership statusReason"
```

---

### Task 3: Sync OpenAPI Specification & Regenerate Frontend Orval Client

**Files:**
- Modify: `fashionstore/docs/openapi.json` (generated by Gradle)
- Modify: `fashionstore-ui/docs/openapi.json` (copied from backend)
- Regenerated (gitignored): `fashionstore-ui/generated/**`

**Interfaces:**
- Consumes: Task 2 backend OpenAPI endpoints (`getShopRegistration`, `resubmitShop`, `SellerShopMembershipResponse.statusReason`).
- Produces: Generated React Query hooks in `@generated/endpoints/shops/shops`:
  - `useGetShopRegistration`, `getGetShopRegistrationQueryKey`
  - `useResubmitShop` (variables `{ id: string; data?: ResubmitShopRequest }`)
  - Generated models: `ShopRegistrationResponse`, `ResubmitShopRequest`, updated `SellerShopMembershipResponse` (with `statusReason?: string | null`).

- [ ] **Step 1: Export OpenAPI spec from backend**

Run (from `d:\fashionstore\fashionstore`):
```powershell
.\gradlew.bat openApiExport
```
Expected: BUILD SUCCESSFUL and `d:\fashionstore\fashionstore\docs\openapi.json` updated containing `/api/shops/{id}/registration`, `ResubmitShopRequest`, `ShopRegistrationResponse`, and `statusReason` in `SellerShopMembershipResponse`.

- [ ] **Step 2: Copy OpenAPI spec to frontend and run Orval codegen**

Run:
```powershell
Copy-Item d:\fashionstore\fashionstore\docs\openapi.json d:\fashionstore\fashionstore-ui\docs\openapi.json -Force
cd d:\fashionstore\fashionstore-ui; pnpm codegen
```
Expected: Orval succeeds without errors; inspect `fashionstore-ui/generated/endpoints/shops/shops.ts` and `fashionstore-ui/generated/model/shopRegistrationResponse.ts` / `resubmitShopRequest.ts` / `sellerShopMembershipResponse.ts` to confirm exact hook names & signatures.

- [ ] **Step 3: Commit updated `openapi.json` in backend (and stage/commit `docs/openapi.json` in frontend)**

```powershell
git -C d:\fashionstore\fashionstore add docs/openapi.json docs/superpowers/specs/2026-12-09-shop-profile-fix-and-rejected-resubmit-design.md docs/superpowers/plans/2026-12-09-shop-profile-fix-and-rejected-resubmit.md
git -C d:\fashionstore\fashionstore commit -m "docs(openapi): export shop registration and resubmit endpoints"
git -C d:\fashionstore\fashionstore-ui add docs/openapi.json
git -C d:\fashionstore\fashionstore-ui commit -m "chore(api): sync openapi spec for shop registration and resubmit"
```

---

### Task 4: Frontend — Fix Shop Profile Adapter, Loading Race, Sequential Save, Echo Upload IDs, and CCCD Bank Holder Check

**Files:**
- Create: `fashionstore-ui/src/lib/shop/personName.ts`
- Create: `fashionstore-ui/src/lib/shop/personName.test.ts`
- Modify: `fashionstore-ui/src/types/seller/shop.ts:45-62`
- Modify: `fashionstore-ui/src/lib/seller/sellerAdapters.ts:681-706`
- Modify: `fashionstore-ui/src/pages/shop/ShopDashboard.tsx:309-313,459-462`
- Modify: `fashionstore-ui/src/components/seller-dashboard-tab/SellerProfileTab.tsx`
- Test: `fashionstore-ui/src/lib/seller/sellerAdapters.test.ts`
- Test: `fashionstore-ui/src/components/seller-dashboard-tab/SellerProfileTab.test.tsx`

**Interfaces:**
- Consumes: `@generated/endpoints/shops/shops` (`useGetShopRegistration`, `useUpdate2`, `useUpdateProfile`, `getMineQueryKey`), `@generated/endpoints/seller-staff-roles/seller-staff-roles` (`getGetMyShopsQueryKey`).
- Produces:
  - `normalizePersonName(name: string | null | undefined): string` in `src/lib/shop/personName.ts` (NFD strip accents, `đ/Đ -> d`, collapse whitespace, uppercase).
  - `ShopProfileData` gains `logoUploadId?: string | null` and `bannerUploadId?: string | null`.
  - `shopProfile(shop: ShopResponse): ShopProfileData` preserves `logoUploadId`/`bannerUploadId`, keeps `logoUrl`/`bannerUrl` as `''` when null/undefined, maps `CORPORATE` or `BUSINESS` -> `'BUSINESS'`, clamps `daysToShip` to `1..3` (fallback `2`).
  - `SellerProfileTab({ shopId, profile })` echoes unchanged `logoUploadId`/`bannerUploadId`, sends `null` on remove, saves sequentially (`PUT` then `PATCH`), validates `bankHolder` against `legalName` from `useGetShopRegistration(shopId)`, and disables save during upload.

- [ ] **Step 1: Write failing frontend tests**

1. Create `src/lib/shop/personName.test.ts`: test `normalizePersonName('  Nguyễn  Đức  Anh ') === 'NGUYEN DUC ANH'` and `normalizePersonName(null) === ''`.
2. Extend `src/lib/seller/sellerAdapters.test.ts`:
   - `shopProfile` copies `logoUploadId`/`bannerUploadId`, keeps `logoUrl: ''` and `bannerUrl: ''` when API returns `null`/`undefined` (NOT `PLACEHOLDER_IMAGE`), maps `sellerType: 'CORPORATE'` to `'BUSINESS'`, and clamps `processingDays: 7` to `2` (or `3`).
3. Expand `src/components/seller-dashboard-tab/SellerProfileTab.test.tsx` (using `@testing-library/react` + `userEvent` in happy-dom alongside existing SSR render test):
   - Mock `useGetShopRegistration` returning `{ legalName: 'NGUYEN VAN A' }`, `useUpdate2`, `useUpdateProfile`, `useListBanks`.
   - Test 1 (**echo unchanged upload IDs + sequential save + clear returnPolicy**): submit form without touching logo/banner after clearing `returnPolicy` -> assert `update2` was called FIRST with `logoUploadId: 'logo-id-1', bannerUploadId: 'banner-id-1'`, `updateProfile` was called ONLY AFTER `update2` resolved (verify call order via deferred promise), `returnPolicy` sent as `''`, and both `getMineQueryKey()` & `getGetMyShopsQueryKey()` invalidated.
   - Test 2 (**explicitly removing logo sends `null` while keeping banner**): click "Bỏ ảnh" on logo then submit -> `update2` receives `logoUploadId: null, bannerUploadId: 'banner-id-1'`.
   - Test 3 (**CCCD bankHolder validation**): change `bankHolderInput` to `'TRAN THI KHAC'` -> assert warning message mentioning `'NGUYEN VAN A'` is displayed and submitting does NOT call `update2` or `updateProfile`. Change back to `'Nguyễn Văn A'` (accented match) -> warning clears and submit succeeds.
   - Test 4 (**ShopDashboard loading guard**): test that when `mineQuery.isPending` is true on `PROFILE` tab (or helper `resolveProfileTabState`), `SellerProfileTab` is not mounted with `emptyProfile`.

- [ ] **Step 2: Run targeted frontend tests to verify they fail**

Run (from `d:\fashionstore\fashionstore-ui`):
```powershell
pnpm test src/lib/shop/personName.test.ts src/lib/seller/sellerAdapters.test.ts src/components/seller-dashboard-tab/SellerProfileTab.test.tsx
```
Expected: FAIL on all newly added test cases.

- [ ] **Step 3: Implement `personName.ts`, `ShopProfileData`, `sellerAdapters.ts`, `ShopDashboard.tsx`, and `SellerProfileTab.tsx`**

1. Create `src/lib/shop/personName.ts` exporting `normalizePersonName(name: string | null | undefined): string` (no ternary).
2. Update `src/types/seller/shop.ts`: add `logoUploadId?: string | null` and `bannerUploadId?: string | null` to `ShopProfileData`.
3. Update `src/lib/seller/sellerAdapters.ts`:
   - In `shopProfile(shop)`:
     - `logoUrl: safeText(shop.logoUrl)` (not `urlOrPlaceholder`), `logoUploadId: shop.logoUploadId ?? null`.
     - `bannerUrl: safeText(shop.bannerUrl)`, `bannerUploadId: shop.bannerUploadId ?? null`.
     - Map `shop.sellerType === 'BUSINESS' || shop.sellerType === 'CORPORATE'` -> `'BUSINESS'`.
     - Clamp `daysToShip`: if `shop.processingDays` is `1`, `2`, or `3`, use it; otherwise `2`.
4. Update `src/pages/shop/ShopDashboard.tsx`:
   - In `emptyProfile`: initialize `logoUploadId: null`, `bannerUploadId: null`.
   - For `activeTab === 'PROFILE'`:
     - If `mineQuery.isPending`, render `<TabLoading />`.
     - Else if `mineQuery.isError`, render `<ShopError status={errorStatus(mineQuery.error)} />`.
     - Else if `currentShop !== null`, render `<SellerProfileTab key={`${shopId}:${currentShop.id}`} shopId={shopId} profile={profile} />`.
5. Update `src/components/seller-dashboard-tab/SellerProfileTab.tsx`:
   - State:
     - `const [logoUploadId, setLogoUploadId] = useState<string | null>(profile.logoUploadId ?? null)`
     - `const [bannerUploadId, setBannerUploadId] = useState<string | null>(profile.bannerUploadId ?? null)`
     - `const [logoUploading, setLogoUploading] = useState(false)` & `const [bannerUploading, setBannerUploading] = useState(false)`
   - Query `useGetShopRegistration(shopId, { query: { enabled: shopId !== '' } })` to read `legalName = takeData(...).legalName ?? ''`.
   - Compute `hasLegalName = legalName.trim() !== ''` and `isBankHolderMismatch = hasLegalName && normalizePersonName(formData.bankHolder) !== normalizePersonName(legalName)`.
   - In Section 3 (KYC card): if `hasLegalName`, show a read-only display of `Họ và tên trên CCCD` (`legalName`).
   - In Section 4 (Bank account): under `bankHolderInput`, show live match indicator (`CheckCircle` green when matching `legalName`, `Warning` rose alert when `isBankHolderMismatch`).
   - In `ImageUploadField` `onChange`: use functional updater `setFormData((prev) => ({ ...prev, logoUrl: previewUrl }))` and `setLogoUploadId(uploadId)` (same for banner); pass `onUploadingChange={setLogoUploading}` / `setBannerUploading`.
   - `const isBusy = isSaving || logoUploading || bannerUploading`. Disable submit buttons when `isBusy || isBankHolderMismatch`.
   - In `handleSubmit`: guard `if (isBusy) return`; if `isBankHolderMismatch`, call `notify.error(...)` and return.
   - In `handleSaveProfile`: run sequentially inside an `async` IIFE passed to `notify.promise(...)` (with `.catch(() => undefined)`):
     1. `await updateShopMutation.mutateAsync({ id: shopId, data: { name: next.shopName, description: next.bio, logoUploadId, bannerUploadId } })`
     2. `await updateProfileMutation.mutateAsync({ id: shopId, data: { phone: next.phone, address: next.pickupAddress, returnPolicy: next.returnPolicy ?? '', processingDays: next.daysToShip, bankName: next.bankName, bankAccount: next.bankAccount, bankHolder: next.bankHolder, workingHours: next.workingHours } })`
     3. `await Promise.all([queryClient.invalidateQueries({ queryKey: getMineQueryKey() }), queryClient.invalidateQueries({ queryKey: getGetMyShopsQueryKey() })])`
   - Map backend mismatch error (`'Bank account holder name must match ID card legal name'` / `'match ID card'`) in the `error` callback to Vietnamese `'Tên chủ tài khoản ngân hàng phải trùng khớp với Họ và tên trên CCCD.'`.

- [ ] **Step 4: Run targeted frontend tests to verify Task 4 passes**

Run (from `d:\fashionstore\fashionstore-ui`):
```powershell
pnpm test src/lib/shop/personName.test.ts src/lib/seller/sellerAdapters.test.ts src/components/seller-dashboard-tab/SellerProfileTab.test.tsx src/pages/shop/ShopDashboardNavigation.test.tsx
```
Expected: All tests PASS.

- [ ] **Step 5: Commit Task 4 in `d:\fashionstore\fashionstore-ui`**

```powershell
git -C d:\fashionstore\fashionstore-ui add src/lib/shop/personName.ts src/lib/shop/personName.test.ts src/types/seller/shop.ts src/lib/seller/sellerAdapters.ts src/lib/seller/sellerAdapters.test.ts src/pages/shop/ShopDashboard.tsx src/components/seller-dashboard-tab/SellerProfileTab.tsx src/components/seller-dashboard-tab/SellerProfileTab.test.tsx
git -C d:\fashionstore\fashionstore-ui commit -m "fix(seller-profile): preserve uploadIds, serialize saves, wait for shop load, enforce CCCD bank holder"
```

---

### Task 5: Frontend — Rejected Shop Card & Pre-filled Edit/Resubmit Mode in `ShopKycRegistrationModal`

**Files:**
- Modify: `fashionstore-ui/src/components/account/MyShopsTab.tsx`
- Modify: `fashionstore-ui/src/pages/account/Account.tsx`
- Modify: `fashionstore-ui/src/components/shop/ShopKycRegistrationModal.tsx`
- Test: `fashionstore-ui/src/components/account/MyShopsTab.test.tsx`
- Create: `fashionstore-ui/src/components/shop/ShopKycRegistrationModal.test.tsx`

**Interfaces:**
- Consumes:
  - `normalizePersonName` from `@/lib/shop/personName`
  - `useGetShopRegistration`, `useResubmitShop`, `getMineQueryKey`, `getGetShopRegistrationQueryKey` from `@generated/endpoints/shops/shops`
  - `getGetMyShopsQueryKey` from `@generated/endpoints/seller-staff-roles/seller-staff-roles`
- Produces:
  - `MyShopsTabProps`: `{ onOpenRegisterModal: () => void; onOpenEditRejectedShop: (shopId: string) => void }`
  - `ShopKycRegistrationModal` props: `{ isOpen: boolean; userEmail: string; editShopId?: string | null; onClose: () => void; onSuccess: () => void }`

- [ ] **Step 1: Write failing tests in `MyShopsTab.test.tsx` and `ShopKycRegistrationModal.test.tsx`**

1. Update `src/components/account/MyShopsTab.test.tsx`:
   - `REJECTED` shop with `role: 'OWNER'` and `statusReason: 'Ảnh CCCD bị mờ'`: displays `'Ảnh CCCD bị mờ'` and button `'Cập nhật & nộp lại hồ sơ'`; clicking the button invokes `onOpenEditRejectedShop('shop-rejected-1')` (and does NOT directly call `resubmit`).
   - `REJECTED` shop with `role: 'STAFF'`: displays rejection notice (and reason if present) but does NOT render the `'Cập nhật & nộp lại hồ sơ'` button.
   - `APPROVED` shop: does NOT render `'Cập nhật & nộp lại hồ sơ'`.
2. Create `src/components/shop/ShopKycRegistrationModal.test.tsx` (using `@testing-library/react` + `userEvent`):
   - Test 1 (**Edit mode pre-fill & rejection banner & fixed slug**): open with `editShopId="shop-rej-1"`, mock `useGetShopRegistration` returning full data (`name: 'Shop Cũ'`, `slug: 'shop-cu-ab12'`, `statusReason: 'Ảnh CCCD bị mờ'`, `logoUploadId`, `logoUrl`, `bannerUploadId`, `bannerUrl`, `legalName: 'NGUYEN VAN A'`, `idNumber: '001202001234'`, `idIssuedDate: '15/08/2021'`, `idIssuedPlace: 'Cục QLHC'`, `idFrontUploadId`/`idFrontUrl`, `idBackUploadId`/`idBackUrl`, `idSelfieUploadId`/`idSelfieUrl`, `bankName: 'Vietcombank'`, `bankAccount: '0011001234567'`, `bankHolder: 'NGUYEN VAN A'`).
     - Assert rejection banner shows `'Ảnh CCCD bị mờ'`.
     - Assert Step 1 inputs are pre-filled; edit `name` to `'Shop Mới'` -> assert `slug` stays `'shop-cu-ab12'` (NOT regenerated!).
   - Test 2 (**Step 3 skip Napas when bank & STK unchanged, submit calls `resubmitShop` atomically**): walk Step 1 -> Step 2 -> Step 3 without changing bank or STK -> assert `'Tiếp tục'` is enabled without clicking `'Tra cứu Napas'` -> advance to Step 4 -> check 3 pledges -> submit -> assert `useResubmitShop.mutateAsync` called with `{ id: 'shop-rej-1', data: { ... } }` (no `slug` property in payload!) and `useRegister` NOT called.
   - Test 3 (**Step 3 requires Napas re-lookup when STK or bank changes**): on Step 3, modify `bankAccount` -> assert `bankHolder` clears, `'Tiếp tục'` disables until `'Tra cứu Napas'` runs and succeeds.
   - Test 4 (**Step 3 blocks if Step 2 `legalName` changed and no longer matches unchanged `bankHolder`**): on Step 2 edit `legalName` to `'TRAN VAN B'`, go to Step 3 without changing bank/STK -> assert mismatch warning displays and `'Tiếp tục'` is disabled.
   - Test 5 (**Fetch error state in edit mode**): mock `useGetShopRegistration` returning `isError: true` -> assert error panel + retry button render.

- [ ] **Step 2: Run targeted frontend tests to verify they fail**

Run (from `d:\fashionstore\fashionstore-ui`):
```powershell
pnpm test src/components/account/MyShopsTab.test.tsx src/components/shop/ShopKycRegistrationModal.test.tsx
```
Expected: FAIL.

- [ ] **Step 3: Implement `MyShopsTab.tsx`, `Account.tsx`, and `ShopKycRegistrationModal.tsx`**

1. Update `src/components/account/MyShopsTab.tsx`:
   - Remove direct `useResubmitShop` mutation from `MyShopsTab`.
   - Accept `onOpenEditRejectedShop: (shopId: string) => void` in `MyShopsTabProps`.
   - In the `shop.shopStatus === 'REJECTED'` footer block:
     - Show rejection notice, and if `shop.statusReason` is non-empty, render a rose callout displaying `"Lý do từ chối: " + shop.statusReason`.
     - If `shop.role === 'OWNER' && shop.shopId !== undefined`, render button `"Cập nhật & nộp lại hồ sơ"` calling `onOpenEditRejectedShop(shop.shopId)`.
2. Update `src/pages/account/Account.tsx`:
   - Add `const [editingShopId, setEditingShopId] = useState<string | null>(null)`.
   - Wire `MyShopsTab`:
     - `onOpenRegisterModal`: `setEditingShopId(null); setModalOpen(true)`.
     - `onOpenEditRejectedShop(shopId)`: `setEditingShopId(shopId); setModalOpen(true)`.
   - In `handleShopSubmitted()`:
     - Differentiate toast copy using `if (editingShopId !== null)` -> `'Cập nhật và nộp lại hồ sơ shop thành công'` else `'Đăng ký mở shop thành công'`.
     - Close modal (`setModalOpen(false); setEditingShopId(null)`), invalidate `getGetMyShopsQueryKey()` and `getMineQueryKey()`.
   - Render `<ShopKycRegistrationModal key={modalKey} isOpen={modalOpen} editShopId={editingShopId} ... />` where `modalKey` changes when switching between create / different `editingShopId` / reopening (`isOpen` false vs true) so local form state always starts clean.
3. Update `src/components/shop/ShopKycRegistrationModal.tsx`:
   - Reuse `normalizePersonName` from `@/lib/shop/personName` (delete local duplicate `normalizeName`).
   - Accept `editShopId?: string | null`; `const isEditMode = editShopId !== undefined && editShopId !== null && editShopId !== ''`.
   - Call `useGetShopRegistration(editShopId ?? '', { query: { enabled: isOpen && isEditMode } })`.
   - Add `useResubmitShop()` mutation.
   - Track `initialBankSnapshot` (`{ bankName: string; bankAccount: string } | null`) and `hydratedShopId` (to hydrate form state once when `registrationQuery.data` arrives, without overwriting user edits on refetch).
   - Match `selectedBankBin` from `banksList` whenever `banksList` loads and `bankName` is hydrated (without clearing `bankHolder` or `isNapasVerified`).
   - In edit mode:
     - Modal title: `"Cập nhật & Nộp lại Hồ sơ Gian hàng"`.
     - Loading/error guards while `registrationQuery.isPending` / `registrationQuery.isError` (with Retry button).
     - Render rose rejection banner showing `registration.statusReason || registration.kycRejectionReason` above the stepper.
     - `handleNameChange(val)`: if `isEditMode`, only `setName(val)` (do NOT touch `slug`); show note that `slug` is fixed on edit.
     - Step 2 optional `businessCert`: if `businessCertPreview` is present, provide a clear `"Bỏ ảnh"` button (`setBusinessCertUploadId(''); setBusinessCertPreview(null)`).
     - Step 3:
       - On initial hydrate, if `bankName`, `bankAccount`, and `bankHolder` are non-empty, set `initialBankSnapshot = { bankName, bankAccount }` and `isNapasVerified = true`.
       - When user selects a different bank or edits `bankAccount`: clear `bankHolder`, set `isNapasVerified = false`, `bankLookupError = null`.
       - Validation still enforces `bankHolder.trim() !== '' && isNapasVerified && isBankHolderMatch`.
     - Step 4 submit button: `"Cập nhật & Nộp lại hồ sơ"`; calls `resubmitShop.mutateAsync({ id: editShopId, data: { ...without slug } })` (skipping unnecessary `upsertUser` or keeping safe `upsertUser` first), invalidates `getGetShopRegistrationQueryKey(editShopId)`.
     - Close confirmation (`hasUnsavedData`): in edit mode, prompt confirm only when form is dirty vs hydrated data (or keep safe confirmation when closing mid-edit).

- [ ] **Step 4: Run targeted frontend tests to verify Task 5 passes**

Run (from `d:\fashionstore\fashionstore-ui`):
```powershell
pnpm test src/components/account/MyShopsTab.test.tsx src/components/shop/ShopKycRegistrationModal.test.tsx
```
Expected: All tests PASS.

- [ ] **Step 5: Commit Task 5 in `d:\fashionstore\fashionstore-ui`**

```powershell
git -C d:\fashionstore\fashionstore-ui add src/components/account/MyShopsTab.tsx src/components/account/MyShopsTab.test.tsx src/pages/account/Account.tsx src/components/shop/ShopKycRegistrationModal.tsx src/components/shop/ShopKycRegistrationModal.test.tsx
git -C d:\fashionstore\fashionstore-ui commit -m "feat(shop): allow editing and resubmitting rejected shop applications in KYC modal"
```

---

### Task 6: Full Verification (Both Repositories)

**Files:** None (verification only)

- [ ] **Step 1: Run full backend test suite**

Run (from `d:\fashionstore\fashionstore`):
```powershell
.\gradlew.bat test
```
Expected: BUILD SUCCESSFUL, 0 failures.

- [ ] **Step 2: Run full frontend format, lint, test, and build checks**

Run (from `d:\fashionstore\fashionstore-ui`):
```powershell
pnpm format
pnpm lint
pnpm test
pnpm build
```
Expected:
- `pnpm lint`: 0 errors, 0 warnings.
- `pnpm test`: all test files PASS.
- `pnpm build`: `orval && tsc -b && vp build` completes with exit code 0.
- Check `git status` in both repos to confirm no stray files and no modifications to unrelated pre-existing dirty files in `fashionstore-ui`.
