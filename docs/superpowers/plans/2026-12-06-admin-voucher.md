# Voucher toàn sàn do Admin tạo (Platform Voucher) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Admin tạo/quản lý mã giảm giá toàn sàn. Người mua dùng nó cùng lúc với voucher shop: mỗi đơn shop mang tối đa một mã sàn, tính trên số tiền còn lại sau voucher shop.

**Architecture:** Có bảng `admin_voucher` riêng và aggregate `AdminVoucher` (Spring Data JDBC + `JdbcClient`, theo pattern `ShopVoucher`). `AdminVoucherService` nằm trong `features/voucher/service`, không phụ thuộc `OrderService`. `OrderService.prepareCheckout` khóa dòng voucher sàn, tính voucher shop trước rồi tới voucher sàn, và ghi snapshot lên `orders`. `CartService` truyền tổng tiền giỏ (tính phía server) xuống. UI thêm trang Admin, ô chọn mã sàn trong từng khối shop ở checkout, và dòng "Voucher sàn" ở chi tiết đơn.

**Tech Stack:** Backend Spring Boot 4, Spring Data JDBC, Postgres, Flyway, JUnit 5 + Testcontainers + MockMvc. UI React 19, Vite (`vp`), TanStack Query, orval codegen, vitest + Testing Library.

**Spec:** `2026-12-05-admin-voucher-design.md` (gốc workspace `f:\TTTN\fashion_store`; Task 1 chép vào `fashionstore/docs/superpowers/specs/`).

## Global Constraints

- **Nhánh gốc:** cả `fashionstore` và `fashionstore-ui` tạo nhánh `feature/admin-voucher` từ `origin/feature/vietqr-escrow-payment`. Shop Voucher chỉ có trên nhánh này, chưa có trên `master`.
- **Migration:** `V54__admin_vouchers.sql`, không dùng `V52` như spec ghi. `master` đã dùng tới `V53`, nên `V54` không đụng số khi merge. Việc teammate đổi số `V49/V50` của họ nằm ngoài plan này.
- Quy tắc repo backend (`fashionstore/AGENTS.md`): cấm ternary `? :`, dùng `if` + early return. Entity cấm `@Data`, `@Setter`, `@EqualsAndHashCode`. Mặc định non-null (NullAway), `@Nullable` chỉ dùng khi field thật sự optional. Exception/message viết tiếng Anh. `./gradlew test` phải xanh.
- Quy tắc repo UI (`fashionstore-ui/AGENTS.md`): chỉ dùng `pnpm`. Không dùng ternary, trong JSX dùng `&&`. `pnpm format`, `pnpm lint` (0 error, 0 warning), `pnpm build`, `pnpm test` phải xanh. Không commit `dist/`, không sửa tay `generated/`.
- Mã voucher: `trim().toUpperCase(Locale.ROOT)`, regex `^[A-Z0-9]{4,20}$`. Trùng mã trả `409` `"Voucher code already exists"`.
- `PERCENTAGE` nhận giá trị `1–99`. `FIXED_AMOUNT` thì `maxDiscountAmount` luôn về `null`.
- `usageLimit` để `null` nghĩa là không giới hạn. `usedCount` luôn tăng mỗi lần dùng, kể cả khi không giới hạn. Không có giới hạn lượt dùng theo người mua.
- Thứ tự tính: voucher shop trước. Sau đó `adminBase = subtotal - discountAmount` và `adminDiscountAmount = min(raw, adminBase)`. `total = subtotal + shippingFee - discountAmount - adminDiscountAmount`.
- `minOrderSubtotal` của mã sàn so với **tổng tiền hàng của cả lần checkout**, không so với tiền từng đơn.
- Không sửa schema/API/hành vi của Shop Voucher. Không sửa `SellerVouchersTab`, `ShopVoucherModal`, `ShopVoucherStrip`.
- `SellerSettlement.grossAmount` giữ nguyên `subtotal - discountAmount` (`Order.netMerchandiseTotal()` không đổi).
- Copy UI tiếng Việt. Dòng giảm giá hiển thị dạng `Voucher sàn (MÃ): -XX.XXX ₫`, dùng `formatVnd`.

### Chỗ plan lệch spec (cần người dùng xác nhận)

1. **Mã sàn chọn theo từng shop:** request dùng `adminVouchers: Map<UUID,String>` (shopId → code), giống `shopVouchers`. Spec ghi một field `adminVoucherCode` duy nhất, nhưng lại đặt ô chọn trong từng khối shop (4.5) và áp mã theo từng đơn (quyết định 2). Map là cách duy nhất khớp cả hai. Vì vậy `adminVoucherCode`, `adminDiscountAmount`, `adminVoucherError` nằm trên `ShopCheckoutPreview`. `CheckoutPreviewResponse` chỉ có tổng `adminDiscountAmount`.
2. **`cartSubtotal` không nằm trong `CheckoutRequest`:** `CheckoutRequest` cũng là body của `POST /api/orders`. Nếu để field này ở đó, client có thể gửi số lớn để lách điều kiện đơn tối thiểu. Thay vào đó, `cartSubtotal` đi qua tham số nội bộ của `OrderService`. Đường `POST /api/orders` dùng tiền của chính đơn đó.
3. **Index:** dùng `orders (admin_voucher_id)` thay cho `(buyer_id, admin_voucher_id)`. Không có giới hạn theo buyer nên index cũ không có truy vấn nào dùng. Index mới phục vụ FK `ON DELETE SET NULL`.
4. **Thứ tự khóa:** khóa dòng voucher sàn **trước** voucher shop (xếp theo `code`) để tránh deadlock giữa hai checkout đồng thời.
5. **Hoàn tiền toàn phần:** khi hoàn `>= netMerchandiseTotalPaid()`, settlement của shop bị hủy toàn bộ (trừ `grossAmount`). Hoàn một phần thì trừ đúng số tiền hoàn. Nếu không làm vậy, khi hàng bị trả hết, shop vẫn giữ phần sàn tài trợ.
6. **Thêm `GET /api/admin/vouchers/stats`** cho thẻ thống kê ở trang Admin, vì danh sách có phân trang nên không đếm được đúng ở client.
7. **`GET /api/vouchers` public**, không cần đăng nhập: thêm vào `PUBLIC_GET_PATHS`.

## Review Focus

1. **Hai checkout đồng thời cùng dùng một mã sàn kèm voucher shop:** không được deadlock hay trả 500. Hệ thống khóa mã sàn trước (Task 7: `concurrentCheckoutsWithShopAndAdminVouchersDoNotDeadlock`).
2. **Client gửi thẳng `POST /api/orders` với đơn nhỏ hơn `minOrderSubtotal`:** phải trả `409`. Không có đường nào để client tự khai tổng tiền giỏ (Task 6: `directCheckoutUsesOwnSubtotalForMinimum`).
3. **Giỏ 3 shop cùng chọn một mã chỉ còn 2 lượt:** preview báo lỗi ở đơn thứ 3. Checkout trả `409`, không tạo đơn nào, `usedCount` không đổi, giỏ còn nguyên (Task 7: `previewFlagsShopsBeyondRemainingUses`, `multiShopOverLimitRollsBackEverything`).
4. **Trả hàng toàn phần của đơn có mã sàn:** settlement bị hủy và trần hoàn bằng số tiền khách thực trả (Task 8: `fullRefundOfAdminVoucherOrderCancelsSettlement`).
5. **Nhập mã chữ thường hoặc có khoảng trắng (`"  sale10 "`):** preview và checkout đều nhận. Mã `PRIVATE` dùng được khi nhập tay nhưng không hiện trong danh sách public (Task 5: `quoteNormalizesCode`; Task 3: `publicListHidesPrivateDepletedAndExpired`).

---

## Repo: `fashionstore` (backend)

Gốc mã nguồn: `src/main/java/com/minhnbnt/fashionstore/` (viết tắt `J/`). Gốc test: `src/test/java/com/minhnbnt/fashionstore/` (viết tắt `T/`).

### Task 1: Nhánh, migration V54, model `AdminVoucher`

**Files:**
- Create: `src/main/resources/db/migration/V54__admin_vouchers.sql`
- Create: `J/model/AdminVoucher.java`
- Modify: `J/model/ConfigAuditEntity.java` (thêm `VOUCHER`)
- Create: `docs/superpowers/specs/2026-12-05-admin-voucher-design.md`, `docs/superpowers/plans/2026-12-06-admin-voucher.md` (chép từ workspace)
- Test: `T/model/AdminVoucherTest.java`

**Interfaces:**
- Consumes: enum có sẵn `VoucherDiscountType`, `VoucherVisibility`, `VoucherStatus`.
- Produces (`AdminVoucher implements Persistable<UUID>`, `@Table("admin_voucher")`, `@Getter`, `@AllArgsConstructor(onConstructor_ = @PersistenceCreator)`. Field theo thứ tự cột của bảng, `@Nullable Integer usageLimit`, `@Transient boolean newRecord`):
  - `static AdminVoucher create(String code, String name, String description, VoucherDiscountType discountType, long discountValue, @Nullable Long maxDiscountAmount, long minOrderSubtotal, VoucherVisibility visibility, @Nullable Integer usageLimit, Instant startsAt, Instant endsAt, boolean active, @Nullable UUID createdBy, Instant now)`
  - `void update(String code, String name, String description, VoucherDiscountType discountType, long discountValue, @Nullable Long maxDiscountAmount, long minOrderSubtotal, VoucherVisibility visibility, @Nullable Integer usageLimit, Instant startsAt, Instant endsAt, boolean active, Instant now)`
  - `VoucherStatus statusAt(Instant now)`, `long calculateDiscount(long base)`, `boolean hasRemainingUses(int extraClaims)`, `void incrementUsedCount(Instant now)`, `void setActive(boolean active, Instant now)`, `void markPersisted()`

- [ ] **Step 1: Tạo nhánh và chép tài liệu**

```bash
cd fashionstore && git fetch origin && git switch -c feature/admin-voucher origin/feature/vietqr-escrow-payment
mkdir -p docs/superpowers/specs docs/superpowers/plans
cp ../2026-12-05-admin-voucher-design.md docs/superpowers/specs/
cp ../docs/superpowers/plans/2026-12-06-admin-voucher.md docs/superpowers/plans/
./gradlew test
```
Expected: `BUILD SUCCESSFUL`. Đây là baseline. Nếu nhánh gốc đã đỏ, dừng lại và báo người dùng.

- [ ] **Step 2: Viết test fail `AdminVoucherTest`** (JUnit thuần, `now = Instant.parse("2026-12-06T00:00:00Z")`)

```java
@Test void createNormalizesCodeAndDropsMaxForFixed() {
    var v = AdminVoucher.create("  sale10 ", "Sale", "", FIXED_AMOUNT, 50_000L, 99_000L, 0L, PUBLIC, null, now.minusSeconds(60), now.plusSeconds(3600), true, null, now);
    assertThat(v.getCode()).isEqualTo("SALE10");
    assertThat(v.getMaxDiscountAmount()).isNull();
    assertThat(v.getUsedCount()).isZero();
    assertThat(v.isNew()).isTrue();
}
@Test void createRejectsBadCodePercentAndLimit() {
    // "AB", "SALE-10" -> 400; PERCENTAGE 0 and 100 -> 400; usageLimit 0 -> 400; endsAt == startsAt -> 400
    assertThatThrownBy(() -> create("AB")).isInstanceOf(ResponseStatusException.class)
        .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
}
@Test void calculateDiscountRules() {
    assertThat(percent(10, null).calculateDiscount(450_000L)).isEqualTo(45_000L);   // spec example
    assertThat(percent(10, 30_000L).calculateDiscount(450_000L)).isEqualTo(30_000L);
    assertThat(fixed(50_000L).calculateDiscount(20_000L)).isEqualTo(20_000L);
    assertThat(fixed(50_000L).calculateDiscount(0L)).isZero();
}
@Test void unlimitedVoucherNeverDepletesButCountsUsage() {
    var v = limited(null);
    for (int i = 0; i < 5; i++) { v.incrementUsedCount(now); }
    assertThat(v.getUsedCount()).isEqualTo(5);
    assertThat(v.statusAt(now)).isEqualTo(VoucherStatus.ONGOING);
    assertThat(v.hasRemainingUses(1_000)).isTrue();
}
@Test void limitedVoucherDepletesAndIncrementThrows409() {
    var v = limited(2); v.incrementUsedCount(now);
    assertThat(v.hasRemainingUses(1)).isFalse();
    v.incrementUsedCount(now);
    assertThat(v.statusAt(now)).isEqualTo(VoucherStatus.DEPLETED);
    assertThatThrownBy(() -> v.incrementUsedCount(now)).hasMessageContaining("409");
}
@Test void statusOrder() { /* !active -> PAUSED; now >= endsAt -> EXPIRED; now < startsAt -> UPCOMING */ }
@Test void updateAfterUseLocksCoreTermsOnly() {
    // usedCount = 1: changing code/discountType/discountValue/maxDiscountAmount/minOrderSubtotal -> 409
    // changing name/description/visibility/startsAt/endsAt/active -> ok
    // usageLimit < usedCount -> 409; usageLimit null -> ok
}
```
Helper trong test, mỗi hàm dựng một voucher hợp lệ đang ONGOING: `create(String code)`, `percent(long value, @Nullable Long max)`, `fixed(long value)`, `limited(@Nullable Integer usageLimit)`.

- [ ] **Step 3: Chạy test, kiểm tra fail**
Run: `./gradlew test --tests "com.minhnbnt.fashionstore.model.AdminVoucherTest"`. Expected: lỗi compile `AdminVoucher` chưa tồn tại.

- [ ] **Step 4: Viết migration `V54__admin_vouchers.sql`**

Dùng đúng SQL ở spec mục 4.1, chỉ khác ba chỗ:
- `id UUID PRIMARY KEY`, bỏ `DEFAULT` vì id sinh ở Java.
- Thay index cuối bằng:
```sql
CREATE INDEX idx_orders_admin_voucher ON orders (admin_voucher_id) WHERE admin_voucher_id IS NOT NULL;
```
- Thêm vào cuối file (để audit nhận entity mới):
```sql
ALTER TABLE admin_config_audit DROP CONSTRAINT IF EXISTS admin_config_audit_entity_check;
ALTER TABLE admin_config_audit ADD CONSTRAINT admin_config_audit_entity_check CHECK (
    entity IN ('CARRIER','SHIPPING_RATE','PAYMENT_GATEWAY','PAYMENT_TRANSACTION','SETTING','VOUCHER')
);
```

- [ ] **Step 5: Viết `AdminVoucher`** theo `ShopVoucher.java` (chép `validateTerms` và `normalize*`, bỏ `productScope`, `perBuyerLimit`, `shopId`). Chỗ khác:
  - `statusAt` chỉ trả `DEPLETED` khi `usageLimit != null && usedCount >= usageLimit`.
  - `hasRemainingUses(int extraClaims)` trả `usageLimit == null || usedCount + extraClaims < usageLimit`.
  - `update` khi `usedCount > 0` chỉ khóa 5 field core theo spec 4.3. `startsAt` được đổi, khác `ShopVoucher`.

Message lỗi: `"Cannot modify core discount terms of a voucher that has already been used"`, `"Usage limit cannot be less than current used count"`, `"Voucher usage limit has been reached"`.

- [ ] **Step 6: Thêm `VOUCHER` vào `ConfigAuditEntity`. Chạy test, kiểm tra pass**
Run: lệnh ở Step 3. Expected: PASS.

- [ ] **Step 7: Commit**
```bash
git add -A src docs && git commit -m "feat(voucher): add admin_voucher migration and AdminVoucher domain model"
```

### Task 2: `AdminVoucherRepository` + ràng buộc DB

**Files:**
- Create: `J/features/voucher/repository/AdminVoucherRepository.java`
- Test: `T/features/voucher/AdminVoucherRepositoryTest.java` (`@Import(TestcontainersConfiguration.class) @SpringBootTest @TestPropertySource(properties = "test.isolation=AdminVoucherRepositoryTest")`)

**Interfaces:**
- Consumes: `AdminVoucher` (Task 1).
- Produces (`@Repository`, `JdbcClient`, pattern như `ShopVoucherRepository`: upsert `ON CONFLICT (id)`, `mapRow`, `utcOf`, `nullableLongOf`; thêm `nullableIntOf` cho `usage_limit`):
  - `AdminVoucher save(AdminVoucher v)`, `Optional<AdminVoucher> findById(UUID id)`, `Optional<AdminVoucher> findByCode(String code)`
  - `Optional<AdminVoucher> findLockedById(UUID id)`, `Optional<AdminVoucher> findLockedByCode(String code)` (`FOR UPDATE`)
  - `List<AdminVoucher> lockByCodes(Collection<String> codes)`: `SELECT * FROM admin_voucher WHERE code IN (:codes) ORDER BY code FOR UPDATE`, trả `List.of()` nếu input rỗng
  - `List<AdminVoucher> findAllOrderByCreatedAtDesc()`, `void deleteById(UUID id)`, `void decrementUsedCount(UUID id, Instant now)` (`GREATEST(0, used_count - 1)`)

- [ ] **Step 1: Viết test fail**
```java
@Test void roundTripsUnlimitedVoucher() { /* save với usageLimit null -> findByCode("RT" + suffix) có usageLimit null, isNew() false */ }
@Test void duplicateCodeViolatesUnique() { /* save 2 voucher khác id cùng code -> DataIntegrityViolationException */ }
@Test void dbRejectsUsedCountAboveLimit() {
    // save voucher limit 1; jdbc.sql("UPDATE admin_voucher SET used_count = 2 WHERE id = :id") -> DataIntegrityViolationException
}
@Test void decrementFloorsAtZero() { /* decrement trên usedCount 0 -> vẫn 0 */ }
@Test void lockByCodesReturnsSortedExistingOnly() { /* codes [ZZ.., AA.., MISSING] -> trả [AA.., ZZ..] */ }
```

- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `./gradlew test --tests "*.AdminVoucherRepositoryTest"`. Expected: lỗi compile.
- [ ] **Step 3: Viết `AdminVoucherRepository`.**
- [ ] **Step 4: Chạy test, kiểm tra pass.** Expected: PASS. Đây cũng là bằng chứng Flyway V54 chạy được.
- [ ] **Step 5: Commit** `feat(voucher): add AdminVoucherRepository`

### Task 3: `AdminVoucherService`: CRUD Admin, thống kê, danh sách public

**Files:**
- Create: `J/features/voucher/service/AdminVoucherService.java`
- Create DTO trong `J/dto/voucher/`: `CreateAdminVoucherRequest`, `UpdateAdminVoucherRequest`, `AdminVoucherResponse`, `AdminVoucherStatsResponse`, `PublicAdminVoucherResponse`
- Test: `T/features/voucher/AdminVoucherServiceTest.java` (SpringBootTest + Testcontainers, `test.isolation=AdminVoucherServiceTest`)

**Interfaces:**
- Consumes: `AdminVoucherRepository` (Task 2), `ConfigAuditService.record(ConfigAuditEntity, String entityKey, String action, @Nullable Object old, @Nullable Object new, UUID changedBy)`, `Clock`, `PageResponse<T>(items, total, page, size)`.
- Produces:
  - `CreateAdminVoucherRequest` / `UpdateAdminVoucherRequest`: chép annotation từ `CreateShopVoucherRequest`, bỏ `productScope`, `perBuyerLimit`, `productIds`. Đổi `usageLimit` thành `@Nullable @Min(1) Integer usageLimit` với `@Schema(description = "Tổng lượt dùng tối đa, null = không giới hạn", nullable = true)`.
  - `AdminVoucherResponse(UUID id, String code, String name, String description, VoucherDiscountType discountType, long discountValue, @Nullable Long maxDiscountAmount, long minOrderSubtotal, VoucherVisibility visibility, @Nullable Integer usageLimit, int usedCount, Instant startsAt, Instant endsAt, boolean active, VoucherStatus status, Instant createdAt, Instant updatedAt)`
  - `AdminVoucherStatsResponse(long total, long ongoing, long upcoming, long paused, long depleted, long expired, long totalUsed)`
  - `PublicAdminVoucherResponse(UUID id, String code, String name, String description, VoucherDiscountType discountType, long discountValue, @Nullable Long maxDiscountAmount, long minOrderSubtotal, @Nullable Integer usageLimit, int usedCount, Instant startsAt, Instant endsAt, VoucherStatus status)`
  - Service: `PageResponse<AdminVoucherResponse> list(@Nullable String status, @Nullable String q, int page, int size)` · `AdminVoucherStatsResponse stats()` · `AdminVoucherResponse get(UUID id)` · `AdminVoucherResponse create(UUID adminId, CreateAdminVoucherRequest r)` · `AdminVoucherResponse update(UUID adminId, UUID id, UpdateAdminVoucherRequest r)` · `AdminVoucherResponse toggleActive(UUID adminId, UUID id, boolean active)` · `void delete(UUID adminId, UUID id)` · `List<PublicAdminVoucherResponse> listPublic()`

- [ ] **Step 1: Viết test fail**
```java
@Test void createPersistsAndAudits() {
    var r = service.create(adminId, req("  new10 ", PERCENTAGE, 10, 30_000L, null));
    assertThat(r.code()).isEqualTo("NEW10" /* + suffix */); assertThat(r.usageLimit()).isNull(); assertThat(r.status()).isEqualTo(ONGOING);
    assertThat(jdbc.sql("SELECT count(*) FROM admin_config_audit WHERE entity='VOUCHER' AND action='ADMIN_VOUCHER_CREATE' AND entity_key=:c")
        .param("c", r.code()).query(Long.class).single()).isEqualTo(1L);
}
@Test void duplicateCodeIs409() { /* "Voucher code already exists" */ }
@Test void deleteUsedVoucherIs409AndUnusedIsRemoved() { /* set used_count=1 qua jdbc -> delete 409; voucher khác -> get 404 sau delete */ }
@Test void listFiltersByStatusAndQueryAndPages() { /* status "PAUSED" chỉ trả voucher tắt; q khớp code hoặc name, không phân biệt hoa thường; size clamp 1..100 */ }
@Test void statsCountsEachStatus() { /* tạo 1 ONGOING, 1 PAUSED, 1 UPCOMING -> các trường tương ứng tăng đúng 1 so với trước */ }
@Test void publicListHidesPrivateDepletedAndExpired() { /* chỉ còn PUBLIC ONGOING/UPCOMING; ONGOING đứng trước */ }
@Test void toggleActiveAuditsStatus() { /* ADMIN_VOUCHER_STATUS */ }
```
Dữ liệu giữa các test có thể dính nhau. Dùng code có hậu tố ngẫu nhiên và so sánh theo delta.

- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `./gradlew test --tests "*.AdminVoucherServiceTest"`.
- [ ] **Step 3: Viết DTO và service.** Logic list/filter/sort/paging chép từ `VoucherService.listForSeller` và `listPublicForShop`. Kiểm tra trùng mã như `VoucherService.create/update`, nhưng message là `"Voucher code already exists"`. Not found trả `404 "Voucher not found"`. Xóa voucher đã dùng trả `409 "Cannot delete a voucher that has already been used; deactivate it instead"`. `update`, `toggleActive`, `delete` dùng `findLockedById`. Audit gọi `ConfigAuditEntity.VOUCHER`, `entityKey = code`, action `ADMIN_VOUCHER_CREATE|UPDATE|STATUS|DELETE`, kèm `old`/`new` là `AdminVoucherResponse` (null khi tạo hoặc xóa).
- [ ] **Step 4: Chạy test, kiểm tra pass.**
- [ ] **Step 5: Commit** `feat(voucher): add AdminVoucherService admin CRUD, stats and public listing`

### Task 4: Controller Admin + public, bảo mật

**Files:**
- Create: `J/features/voucher/controller/AdminVoucherController.java`, `J/features/voucher/controller/PublicAdminVoucherController.java`
- Modify: `J/config/SecurityConfig.java` (thêm `"/api/vouchers"` vào `PUBLIC_GET_PATHS`)
- Test: `T/features/voucher/controller/AdminVoucherControllerTest.java` (`@WebMvcTest({AdminVoucherController.class, PublicAdminVoucherController.class}) @Import(SecurityConfig.class)`, `@MockitoBean JwtDecoder`, `@MockitoBean AdminVoucherService`, pattern như `SellerVoucherControllerTest`)

**Interfaces:**
- Consumes: service ở Task 3. `ToggleVoucherActiveRequest` có sẵn.
- Produces: `@Tag(name = "Admin - Vouchers")` với `@RequestMapping("/api/admin/vouchers")`. operationId: `listAdminVouchers` (GET, `status`, `q`, `page`=0, `size`=20), `getAdminVoucherStats` (GET `/stats`), `getAdminVoucher` (GET `/{id}`), `createAdminVoucher` (POST, trả 201), `updateAdminVoucher` (PUT `/{id}`), `toggleAdminVoucherActive` (PATCH `/{id}/active`), `deleteAdminVoucher` (DELETE `/{id}`, trả 204). `@Tag(name = "Platform Vouchers")` với `GET /api/vouchers` → `listPublicAdminVouchers`. Annotation `@Operation`/`@ApiResponse`/`@SecurityRequirement` viết như `AdminHolidayController`. Lấy `adminId` từ `UUID.fromString(jwt.getSubject())`.

- [ ] **Step 1: Viết test fail**
```java
@Test void nonAdminGets403() { mockMvc.perform(get("/api/admin/vouchers").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_BUYER")))).andExpect(status().isForbidden()); }
@Test void adminCreateReturns201AndPassesSubject() { /* verify(service).create(eq(adminId), any()) ; status 201 ; jsonPath("$.code") */ }
@Test void createValidatesBody() { /* thiếu name -> 400, không gọi service */ }
@Test void toggleAndDeleteRouteToService() { /* PATCH .../active {"active":false} -> 200 ; DELETE -> 204 */ }
@Test void statsRouteIsNotShadowedByIdRoute() { /* GET /api/admin/vouchers/stats -> service.stats() */ }
@Test void publicListNeedsNoAuth() { mockMvc.perform(get("/api/vouchers")).andExpect(status().isOk()); }
```
- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `./gradlew test --tests "*.AdminVoucherControllerTest"`.
- [ ] **Step 3: Viết controller và sửa `SecurityConfig`.**
- [ ] **Step 4: Chạy test, kiểm tra pass.**
- [ ] **Step 5: Commit** `feat(voucher): expose admin and public platform voucher endpoints`

### Task 5: `AdminVoucherService`: các thao tác khi checkout

**Files:**
- Modify: `J/features/voucher/service/AdminVoucherService.java`
- Test: `T/features/voucher/AdminVoucherCheckoutOpsTest.java` (SpringBootTest + Testcontainers)

**Interfaces:**
- Consumes: `VoucherQuoteResult(@Nullable UUID voucherId, String voucherCode, long discountAmount, @Nullable String error)` và `AppliedVoucher(UUID voucherId, String voucherCode, long discountAmount)` có sẵn (dùng lại, không tạo DTO mới).
- Produces:
  - `static String normalizeCode(String raw)` (trim + upper ROOT)
  - `void lockByCodes(Collection<String> rawCodes)`: chuẩn hóa, bỏ code rỗng, gọi `repository.lockByCodes`
  - `VoucherQuoteResult quoteForPreview(String rawCode, long cartSubtotal, long orderBase, int claimedEarlierInCart)`: chỉ đọc, không khóa
  - `AppliedVoucher redeemForOrder(String rawCode, long cartSubtotal, long orderBase)`: `findLockedByCode`, kiểm tra, tính, `incrementUsedCount`, `save`
  - `void releaseUsage(@Nullable UUID voucherId)`

Thứ tự kiểm tra (preview và redeem giống nhau): không tồn tại → status `PAUSED`/`EXPIRED`/`DEPLETED`/`UPCOMING` → (`preview` thì `!hasRemainingUses(claimedEarlierInCart)`) → `cartSubtotal < minOrderSubtotal`. Discount = `calculateDiscount(Math.max(0, orderBase))`.

| Trường hợp | Lỗi preview (`error`) | Redeem |
|---|---|---|
| không tồn tại | `Mã giảm giá sàn không tồn tại` | 404 `Platform voucher code not found` |
| PAUSED | `Mã giảm giá sàn đang tạm dừng` | 409 `Platform voucher is currently paused` |
| EXPIRED | `Mã giảm giá sàn đã hết hạn` | 409 `Platform voucher has expired` |
| DEPLETED | `Mã giảm giá sàn đã hết lượt sử dụng` | 409 `Platform voucher usage limit has been reached` |
| UPCOMING | `Mã giảm giá sàn chưa đến thời gian áp dụng` | 409 `Platform voucher is not active yet` |
| không đủ lượt cho đơn này trong giỏ | `Mã giảm giá sàn không còn đủ lượt cho đơn này` | (không có, redeem kiểm tra bằng DEPLETED sau khi khóa) |
| chưa đạt tối thiểu | `Tổng tiền hàng chưa đạt giá trị tối thiểu để dùng mã sàn` | 409 `Order subtotal does not meet platform voucher minimum requirement` |

- [ ] **Step 1: Viết test fail**
```java
@Test void quoteNormalizesCode() { assertThat(service.quoteForPreview("  " + code.toLowerCase() + " ", 500_000L, 450_000L, 0).discountAmount()).isEqualTo(45_000L); }
@Test void quoteReportsEachError() { /* mỗi dòng của bảng -> đúng chuỗi error, discountAmount 0 */ }
@Test void quoteFlagsInsufficientRemainingUses() { /* limit 2, used 1, claimedEarlierInCart 1 -> error "không còn đủ lượt" */ }
@Test void quoteZeroBaseStillValid() { /* orderBase 0 -> error null, discount 0, voucherId != null */ }
@Test void redeemIncrementsAndThrowsAtLimit() { /* limit 1: redeem lần 1 ok (usedCount 1), lần 2 -> 409 */ }
@Test void redeemUnlimitedKeepsCounting() { /* limit null: 3 lần -> usedCount 3 */ }
@Test void redeemChecksCartSubtotalNotOrderBase() { /* min 300k, cartSubtotal 300k, orderBase 100k -> ok */ }
@Test void releaseUsageDecrementsAndIgnoresNull() { }
```
Gọi `redeem` trong `TransactionTemplate` vì `FOR UPDATE` cần transaction.

- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `./gradlew test --tests "*.AdminVoucherCheckoutOpsTest"`.
- [ ] **Step 3: Viết các method.** `redeemForOrder` và `lockByCodes` là `@Transactional` (propagation mặc định, tham gia transaction của checkout). `quoteForPreview` là `@Transactional(readOnly = true)`.
- [ ] **Step 4: Chạy test, kiểm tra pass.**
- [ ] **Step 5: Commit** `feat(voucher): add platform voucher quote, redeem and release operations`

### Task 6: Đơn hàng: snapshot voucher sàn, checkout một shop, hủy đơn hoàn lượt

**Files:**
- Modify: `J/model/Order.java`, `J/dto/order/CheckoutRequest.java`, `J/dto/order/OrderResponse.java`, `J/dto/admin/AdminOrderDetailResponse.java`, `J/features/order/OrderService.java`
- Test: `T/features/order/OrderAdminVoucherIntegrationTest.java` (chép helper `createUser`, `createApprovedShop`, `createVariant` từ `OrderVoucherIntegrationTest.java:101-133`)

**Interfaces:**
- Consumes: `AdminVoucherService.lockByCodes`, `redeemForOrder`, `releaseUsage` (Task 5).
- Produces:
  - `Order`: thêm field `@Nullable UUID adminVoucherId`, `@Nullable String adminVoucherCode`, `long adminDiscountAmount` ngay sau `discountAmount`. Thêm overload `createCod(..., long discountAmount, @Nullable UUID adminVoucherId, @Nullable String adminVoucherCode, long adminDiscountAmount, String shippingName, String shippingPhone, String shippingAddress)` và `createVietQr(...)` tương ứng. Overload cũ gọi sang overload mới với `null, null, 0L`. Thêm `long netMerchandiseTotalPaid()` = `Math.max(0, subtotal - discountAmount - adminDiscountAmount)`.
  - `CheckoutRequest`: thêm component cuối `@Nullable String adminVoucherCode` (`@Schema(description = "Mã giảm giá toàn sàn áp dụng cho đơn này", nullable = true)`). Constructor 7 tham số cũ giữ làm alias, truyền `null`.
  - `OrderResponse`: thêm cuối `@Nullable UUID adminVoucherId`, `@Nullable String adminVoucherCode`, `long adminDiscountAmount`. Sửa `withPaymentSession` và `buildOrderResponse` để chép các field này.
  - `AdminOrderDetailResponse`: thêm cuối 3 field cùng tên.
  - `OrderService`: `OrderResponse checkout(UUID buyerId, CheckoutRequest r)` giữ nguyên chữ ký. Thêm `OrderResponse checkoutForCart(UUID buyerId, CheckoutRequest r, long cartSubtotal)`. Đổi `VietQrDraftOrder checkoutVietQrDraft(UUID buyerId, CheckoutRequest r, Instant expiresAt, long cartSubtotal)`. `prepareCheckout(buyerId, request, method, long cartSubtotal)` dùng `minBasis = Math.max(cartSubtotal, subtotal)`. Đường public gọi với `0L`, kể cả lời gọi `checkoutVietQrDraft` bên trong `checkout(...)`.

Thứ tự trong `prepareCheckout` (chỉ khi `adminVoucherCode` không rỗng):
1. `adminVouchers.lockByCodes(List.of(code))`, **trước** khi redeem voucher shop (Global Constraints, lệch spec 4).
2. Redeem voucher shop như hiện tại để có `discountAmount`.
3. `adminVouchers.redeemForOrder(code, minBasis, subtotal - discountAmount)`.
4. `total = subtotal + shippingFee - discountAmount - adminDiscountAmount`, rồi `paymentGateways.requireAvailable(method, total)`.

`restockOrderItems`: thêm `adminVouchers.releaseUsage(order.getAdminVoucherId())` cạnh dòng `vouchers.releaseVoucherUsage`.

- [ ] **Step 1: Viết test fail**
```java
@Test void singleShopCheckoutStacksShopThenAdminVoucher() {
    // variant 250_000 x2 = 500_000; shop voucher FIXED 50_000; admin PERCENTAGE 10
    var order = orderService.checkout(buyerId, new CheckoutRequest(shopId, items, "A", "0900000000", "HN", COD, "SHOPV" + s, "  adm" + s.toLowerCase() + " "));
    assertThat(order.discountAmount()).isEqualTo(50_000L);
    assertThat(order.adminDiscountAmount()).isEqualTo(45_000L);
    assertThat(order.adminVoucherCode()).isEqualTo("ADM" + s);
    assertThat(order.total()).isEqualTo(500_000L + order.shippingFee() - 95_000L);
    assertThat(adminRepo.findByCode("ADM" + s).orElseThrow().getUsedCount()).isEqualTo(1);
}
@Test void directCheckoutUsesOwnSubtotalForMinimum() { /* admin min 600_000, đơn 500_000 qua checkout(...) -> 409; usedCount 0 */ }
@Test void unknownAdminCodeIs404AndCreatesNoOrder() { /* orderService.getMine(buyer) rỗng; tồn kho không đổi */ }
@Test void cancelReleasesAdminVoucherUsage() { /* checkout -> cancel(buyer, id) -> usedCount 0 */ }
@Test void dbTotalMathRejectsOverDiscount() {
    // jdbc UPDATE orders SET admin_discount_amount = subtotal, total = shipping_fee - discount_amount WHERE id = :id  (discount_amount > 0) -> DataIntegrityViolationException
}
@Test void adminOrderDetailExposesAdminVoucher() { /* orderService.getForAdmin(id).adminDiscountAmount() == 45_000 */ }
```
- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `./gradlew test --tests "*.OrderAdminVoucherIntegrationTest"`.
- [ ] **Step 3: Sửa `Order`, các DTO, `OrderService`** như phần Interfaces. Inject `AdminVoucherService adminVouchers` vào `OrderService`.
- [ ] **Step 4: Chạy test, kiểm tra pass.** Chạy thêm `./gradlew test --tests "*Order*"` để chắc test đơn hàng cũ vẫn xanh sau khi đổi constructor.
- [ ] **Step 5: Commit** `feat(order): apply platform voucher after shop voucher and release on cancel`

### Task 7: Giỏ hàng: preview và checkout nhiều shop

**Files:**
- Modify: `J/dto/cart/CheckoutPreviewRequest.java`, `J/dto/cart/CartCheckoutRequest.java`, `J/dto/cart/ShopCheckoutPreview.java`, `J/dto/cart/CheckoutPreviewResponse.java`, `J/features/cart/CartService.java`
- Test: mở rộng `T/features/order/OrderAdminVoucherIntegrationTest.java`

**Interfaces:**
- Consumes: `AdminVoucherService.quoteForPreview`, `lockByCodes`, `normalizeCode` (Task 5). `OrderService.checkoutForCart`, `checkoutVietQrDraft(..., cartSubtotal)` (Task 6).
- Produces:
  - `CheckoutPreviewRequest` / `CartCheckoutRequest`: thêm cuối `@Nullable Map<UUID, String> adminVouchers` (`@Schema(description = "Mã giảm giá toàn sàn theo từng shop (shopId -> code)", nullable = true)`). Giữ các constructor cũ làm alias.
  - `ShopCheckoutPreview`: thêm cuối `@Nullable String adminVoucherCode`, `long adminDiscountAmount`, `@Nullable String adminVoucherError`. `total` trừ thêm `adminDiscountAmount`. Constructor 11 tham số cũ thành alias.
  - `CheckoutPreviewResponse`: thêm cuối `long adminDiscountAmount`. `total` trừ thêm. Các constructor cũ thành alias.

Preview: `cartSubtotal` = tổng `totals.subtotal()` của mọi shop trong lần preview. Duyệt shop theo thứ tự giỏ, giữ `Map<String, Integer> claimed` theo code đã chuẩn hóa. Gọi `quoteForPreview(raw, cartSubtotal, shopSubtotal - shopDiscount, claimed.getOrDefault(code, 0))`. Chỉ tăng `claimed` khi `error == null`.

Checkout: tính `cartSubtotal` từ `totalsByShop`. **Trước vòng lặp shop**, nếu `request.adminVouchers() != null` thì gọi `adminVouchers.lockByCodes(request.adminVouchers().values())`. Mỗi `CheckoutRequest` nhận `resolveShopVoucherCode(request.adminVouchers(), shopId)`. Nhánh COD gọi `orders.checkoutForCart(...)`, nhánh VietQR gọi `orders.checkoutVietQrDraft(..., cartSubtotal)`.

- [ ] **Step 1: Viết test fail**
```java
@Test void previewAppliesAdminVoucherPerShopAgainstCartSubtotal() {
    // shop1 300_000, shop2 200_000; admin FIXED 30_000 min 450_000 dùng cho cả 2 shop
    var p = cartService.previewCheckout(buyer, new CheckoutPreviewRequest(null, null, Map.of(s1, code, s2, code)));
    assertThat(p.shops()).allSatisfy(s -> { assertThat(s.adminDiscountAmount()).isEqualTo(30_000L); assertThat(s.adminVoucherError()).isNull(); });
    assertThat(p.adminDiscountAmount()).isEqualTo(60_000L);
    assertThat(p.total()).isEqualTo(p.subtotal() + p.shippingFee() - p.discountAmount() - 60_000L);
}
@Test void previewFlagsShopsBeyondRemainingUses() { /* limit 2 used 1, 2 shop cùng code -> shop thứ 2 error "Mã giảm giá sàn không còn đủ lượt cho đơn này" */ }
@Test void multiShopCheckoutConsumesOneUsePerOrder() { /* 2 shop, limit null -> 2 đơn, usedCount 2, mỗi đơn adminVoucherCode == code */ }
@Test void multiShopOverLimitRollsBackEverything() {
    // limit 3 used 2; 2 shop cùng code -> cartService.checkout 409; orderService.getMine(buyer) rỗng; usedCount 2; cart vẫn 2 món
}
@Test void vietQrSessionAmountIncludesAdminDiscount() { /* PaymentMethod.VIETQR -> tổng tiền phiên thanh toán == sum(order.total()) */ }
@Test void concurrentCheckoutsWithShopAndAdminVouchersDoNotDeadlock() throws Exception {
    // 2 buyer, mỗi người giỏ 2 shop (shopA, shopB) có shop voucher của A và B + cùng admin code, limit null
    // chạy song song (pattern concurrentCartCheckoutOnlyCreatesOneOrderSet): cả 2 Future thành công, usedCount == 4
}
@Test void concurrentLastUseOnlyOneBuyerWins() { /* limit 1, 2 buyer 1 shop -> đúng 1 thành công, 1 lỗi 409, usedCount 1 */ }
```
- [ ] **Step 2: Chạy test, kiểm tra fail.**
- [ ] **Step 3: Sửa DTO và `CartService`.** Inject `AdminVoucherService adminVouchers`.
- [ ] **Step 4: Chạy test, kiểm tra pass.** Chạy thêm `./gradlew test --tests "*Cart*" --tests "*OrderVoucher*"`.
- [ ] **Step 5: Commit** `feat(cart): preview and checkout platform vouchers per shop order`

### Task 8: Tài chính: trần hoàn tiền và trừ settlement

**Files:**
- Modify: `J/model/Order.java`, `J/features/order/ReturnRequestService.java:191,299-302`
- Test: mở rộng `T/features/order/OrderAdminVoucherIntegrationTest.java`. Luồng trả hàng chép theo `OrderVoucherIntegrationTest.settlementGrossAmountAndReturnRefundUseNetMerchandiseTotalAfterVoucher`.

**Interfaces:**
- Consumes: `Order.netMerchandiseTotalPaid()` (Task 6).
- Produces: `long Order.settlementDeductionForRefund(long refundAmount)`. Nếu `refundAmount >= netMerchandiseTotalPaid()` thì trả `netMerchandiseTotal()`, ngược lại trả `refundAmount`.

Sửa `ReturnRequestService`: dòng 191 so với `netMerchandiseTotalPaid()`, giữ message cũ. Dòng 299, REFUND không nhập số tiền thì mặc định `netMerchandiseTotalPaid()`. Dòng 302 gọi `revenue.adjustSettlementOnReturn(order.getId(), order.settlementDeductionForRefund(refundAmount))`. `paymentTransactions.flagOrderRefund` vẫn dùng `refundAmount` (tiền trả khách).

- [ ] **Step 1: Viết test fail** (đơn 500_000, shop −50_000, sàn −45_000, đã giao → settlement gross 450_000)
```java
@Test void settlementGrossIgnoresAdminDiscount() { assertThat(settlement.getGrossAmount()).isEqualTo(450_000L); }
@Test void refundCapIsAmountBuyerPaid() { /* approve refund 405_001 -> 400 ; 405_000 -> ok */ }
@Test void fullRefundOfAdminVoucherOrderCancelsSettlement() { /* hoàn 405_000 hoàn tất -> settlement CANCELLED ; flagOrderRefund amount 405_000 */ }
@Test void partialRefundDeductsRefundAmount() { /* hoàn 100_000 -> settlement gross 350_000 RELEASED */ }
@Test void orderSettlementDeductionUnit() { /* unit test trên Order: 405_000 -> 450_000 ; 100_000 -> 100_000 */ }
```
- [ ] **Step 2: Chạy test, kiểm tra fail.**
- [ ] **Step 3: Sửa code.**
- [ ] **Step 4: Chạy test, kiểm tra pass.** Chạy thêm `./gradlew test --tests "*Return*" --tests "*Revenue*"`.
- [ ] **Step 5: Commit** `fix(order): cap refunds at amount paid and cancel settlement on full refund with platform voucher`

### Task 9: OpenAPI + tài liệu + toàn bộ test backend

**Files:**
- Modify: `docs/openapi.json` (sinh bởi `OpenApiExportTest`), `docs/api-endpoints.md` (thêm mục "Voucher toàn sàn" với 8 endpoint của Task 4, đánh dấu `[x]`)

- [ ] **Step 1:** Run `./gradlew test --tests "com.minhnbnt.fashionstore.OpenApiExportTest"`. Expected: PASS, `docs/openapi.json` có `listAdminVouchers`, `getAdminVoucherStats`, `listPublicAdminVouchers`, `adminVouchers`, `adminDiscountAmount`. Test cũng ghi sang `../fashionstore-ui/docs/openapi.json`. Kiểm tra file bên UI đã đổi, nhưng chỉ commit nó ở Task 10.
- [ ] **Step 2:** Run `./gradlew test`. Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 3: Commit** `docs(api): export openapi.json with platform voucher endpoints`

---

## Repo: `fashionstore-ui`

### Task 10: Codegen + trang Admin "Mã giảm giá"

**Files:**
- Create: `src/lib/admin/adminVoucher.ts`, `src/lib/admin/adminVoucher.test.ts`
- Create: `src/components/admin/dialogs/AdminVoucherFormDialog.tsx`
- Create: `src/pages/admin/AdminVouchers.tsx`, `src/pages/admin/AdminVouchers.test.tsx`
- Modify: `src/components/admin/AdminShell.tsx` (`NAV_GROUPS`: thêm `{ to: '/admin/vouchers', label: 'Mã giảm giá', icon: Ticket, end: false }` vào nhóm có "Thanh toán"; breadcrumb `/admin/vouchers` → `[root, { label: 'Mã giảm giá' }]`), `src/App.tsx` (route `/admin/vouchers` bọc `RequireRole requiredRole="admin"`), `docs/openapi.json`

**Interfaces:**
- Consumes: hook do orval sinh từ `@generated/endpoints/admin-vouchers/admin-vouchers`: `useListAdminVouchers`, `useGetAdminVoucherStats`, `useCreateAdminVoucher`, `useUpdateAdminVoucher`, `useToggleAdminVoucherActive`, `useDeleteAdminVoucher`, `getListAdminVouchersQueryKey`, `getGetAdminVoucherStatsQueryKey`. Kiểu dữ liệu từ `@generated/model/adminVoucherResponse` v.v.
- Produces (`src/lib/admin/adminVoucher.ts`):
  - `interface AdminVoucherForm { code: string; name: string; description: string; discountType: 'FIXED_AMOUNT' | 'PERCENTAGE'; discountValue: string; maxDiscountAmount: string; minOrderSubtotal: string; visibility: 'PUBLIC' | 'PRIVATE'; usageLimit: string; startsAt: string; endsAt: string; active: boolean }` (số dạng chuỗi từ input, thời gian dạng `datetime-local`)
  - `validateAdminVoucherForm(form: AdminVoucherForm): string | null`
  - `toAdminVoucherRequest(form: AdminVoucherForm): CreateAdminVoucherRequest`
  - `formatAdminVoucherUsage(usedCount: number, usageLimit: number | null | undefined): string`
  - `formatAdminVoucherDiscount(v: { discountType?: string; discountValue?: number; maxDiscountAmount?: number | null }): string`
  - `isCoreLocked(v: AdminVoucherResponse | null): boolean` (`usedCount > 0`)

- [ ] **Step 1: Tạo nhánh, codegen**
```bash
cd fashionstore-ui && git fetch origin && git switch -c feature/admin-voucher origin/feature/vietqr-escrow-payment
pnpm install && pnpm codegen
```
Expected: có `generated/endpoints/admin-vouchers/` và `generated/endpoints/platform-vouchers/`.

- [ ] **Step 2: Viết test fail `adminVoucher.test.ts`**
```ts
expect(formatAdminVoucherUsage(12, null)).toBe('12 / Không giới hạn')
expect(formatAdminVoucherUsage(12, 100)).toBe('12 / 100')
expect(toAdminVoucherRequest({ ...base, usageLimit: '  ' }).usageLimit).toBeNull()
expect(toAdminVoucherRequest({ ...base, discountType: 'FIXED_AMOUNT', maxDiscountAmount: '5000' }).maxDiscountAmount).toBeNull()
expect(toAdminVoucherRequest({ ...base, code: ' sale10 ' }).code).toBe('SALE10')
expect(validateAdminVoucherForm({ ...base, code: 'AB' })).toBe('Mã gồm 4–20 ký tự chữ hoặc số')
expect(validateAdminVoucherForm({ ...base, discountType: 'PERCENTAGE', discountValue: '100' })).toBe('Phần trăm giảm phải từ 1 đến 99')
expect(validateAdminVoucherForm({ ...base, usageLimit: '0' })).toBe('Số lượt dùng tối đa phải lớn hơn 0 hoặc để trống')
expect(validateAdminVoucherForm({ ...base, endsAt: base.startsAt })).toBe('Thời gian kết thúc phải sau thời gian bắt đầu')
expect(validateAdminVoucherForm(base)).toBeNull()
```
- [ ] **Step 3: Viết test fail `AdminVouchers.test.tsx`** (mock generated module theo `AdminPayments.test.tsx`)
```tsx
it('hiển thị tiến độ lượt dùng và "Không giới hạn"', ...)          // row usageLimit null -> "3 / Không giới hạn"
it('hiển thị thẻ thống kê từ getAdminVoucherStats', ...)
it('đổi tab trạng thái gửi status lên useListAdminVouchers', ...)   // expect(useListAdminVouchers).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'PAUSED' }), ...)
it('form tạo: để trống số lượt gửi usageLimit null', ...)          // mutate called with data.usageLimit === null
it('form sửa voucher đã dùng khóa mã, loại, giá trị, trần, đơn tối thiểu', ...) // các input đó disabled
it('nút xóa ẩn khi usedCount > 0', ...)
it('không có ô giới hạn mỗi người mua', ...)                       // queryByLabelText(/mỗi người/i) null
```
- [ ] **Step 4: Chạy test, kiểm tra fail.** Run: `pnpm test src/lib/admin/adminVoucher.test.ts src/pages/admin/AdminVouchers.test.tsx`.
- [ ] **Step 5: Viết helper, dialog, page, nav, route.** Dialog dùng `ContentDialog` + `INPUT_CLASS`/`LABEL_CLASS`/`HINT_CLASS` như `FaqFormDialog`. Ô "Số lượt dùng tối đa" có hint "Để trống = không giới hạn". Page: thẻ thống kê (Đang diễn ra, Sắp diễn ra, Tạm dừng, Hết lượt, Hết hạn, Tổng lượt dùng), tab trạng thái, ô tìm kiếm, bảng (mã, tên, mức giảm, lượt dùng, thời gian, trạng thái, thao tác bật/tắt/sửa/xóa). Mutation thành công thì invalidate list key và stats key, rồi gọi `notify`. Xóa cần confirm.
- [ ] **Step 6: Chạy test, kiểm tra pass**, rồi `pnpm format && pnpm lint && pnpm build`. Expected: 0 error, 0 warning, build xanh.
- [ ] **Step 7: Commit** `feat(admin): platform voucher management page` (gồm `docs/openapi.json`, không gồm `generated/`)

### Task 11: Checkout: chọn voucher sàn trong từng khối shop

**Files:**
- Create: `src/components/checkout/PlatformVoucherModal.tsx`
- Modify: `src/hooks/useCheckoutPreview.ts`, `src/pages/checkout/Checkout.tsx`
- Test: `src/pages/checkout/Checkout.test.tsx` (mở rộng), `src/components/checkout/PlatformVoucherModal.test.tsx`

**Interfaces:**
- Consumes: `useListPublicAdminVouchers` từ `@generated/endpoints/platform-vouchers/platform-vouchers`. Các field mới của `ShopCheckoutPreview` và `CheckoutPreviewResponse` (Task 7).
- Produces:
  - `useCheckoutPreview(variantIds: string[], enabled: boolean, shopVouchers?: Record<string,string>, adminVouchers?: Record<string,string>)`: chuẩn hóa `adminVouchers` bằng hàm `normalizeShopVouchers` (đổi tên thành `normalizeVoucherMap`) và đưa vào query key.
  - `PlatformVoucherModalProps { open: boolean; shopName: string; orderBase: number; cartSubtotal: number; currentCode: string | null; onApply: (code: string | null) => void; onClose: () => void }`. Liệt kê mã public, mã chưa đủ `minOrderSubtotal` so với `cartSubtotal` thì làm mờ. Có ô nhập mã tay.

Trong `Checkout.tsx`: state `selectedAdminVouchers: Record<string,string>`. Mỗi khối shop thêm hàng "Voucher sàn" ngay dưới hàng "Voucher của Shop", nút "Chọn hoặc nhập mã" / "Đổi mã" / bỏ chọn, `-formatVnd(shopQuote.adminDiscountAmount)`, và `shopQuote.adminVoucherError` hiển thị như `voucherError`. Cột tổng thêm dòng `Voucher sàn:` `-formatVnd(preview.adminDiscountAmount)` khi > 0. Payload chỉ gửi `adminVouchers` cho shop không có `adminVoucherError`, theo cách đang làm với `shopVouchers` (dòng 323-339). Khi checkout trả 409 thì hiện lỗi qua `notify` như hiện có (backend đã rollback cả lần checkout).

- [ ] **Step 1: Viết test fail**
```tsx
it('chọn voucher sàn ở một shop gửi adminVouchers vào preview', ...) // previewCheckout called with { variantIds, adminVouchers: { 'shop-1': 'SALE10' } }
it('hiển thị dòng "Voucher sàn" và tổng giảm sàn', ...)             // getByText('-45.000 ₫')
it('hiện adminVoucherError trong khối shop và không gửi mã lỗi khi đặt hàng', ...)
it('không gửi adminVouchers khi không chọn mã', ...)
// PlatformVoucherModal.test.tsx
it('làm mờ mã chưa đạt đơn tối thiểu theo tổng giỏ', ...)
it('nhập tay mã chữ thường và áp dụng thì gọi onApply với mã đã trim', ...)
```
- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `pnpm test src/pages/checkout/Checkout.test.tsx src/components/checkout/PlatformVoucherModal.test.tsx`.
- [ ] **Step 3: Viết code.** Bố cục modal chép theo `ShopVoucherModal.tsx` (dùng `Modal`, `formatVnd`, `formatDateTime`) nhưng **không import hay sửa file đó**.
- [ ] **Step 4: Chạy test, kiểm tra pass**, rồi `pnpm format && pnpm lint && pnpm build`.
- [ ] **Step 5: Commit** `feat(checkout): select platform voucher per shop order`

### Task 12: Chi tiết đơn: dòng "Voucher sàn" cho buyer, seller, admin

**Files:**
- Create: `src/components/order/PlatformVoucherDiscountRow.tsx`, `src/components/order/PlatformVoucherDiscountRow.test.tsx`
- Modify: `src/pages/checkout/OrderDetail.tsx:~626-640`, `src/components/admin/AdminOrderDetailPanel.tsx:~271-284`, `src/components/seller-dashboard-tab/orders/SellerOrdersTab.tsx:~832-842` và `~1105-1115` (đặt ngay dưới hàng "Voucher Shop" ở mỗi chỗ)

**Interfaces:**
- Produces: `PlatformVoucherDiscountRow({ code, amount }: { code?: string | null; amount?: number | null })`. Trả `null` khi `(amount ?? 0) <= 0`. Hiển thị nhãn `Voucher sàn`, badge mã nếu có, và `-{formatVnd(amount)}`. Class lấy từ hàng "Voucher Shop" trong `OrderDetail.tsx`.

- [ ] **Step 1: Viết test fail**
```tsx
it('không render khi amount 0', () => { const { container } = render(<PlatformVoucherDiscountRow code="SALE10" amount={0} />); expect(container).toBeEmptyDOMElement() })
it('render nhãn, mã và số tiền', () => { render(<PlatformVoucherDiscountRow code="SALE10" amount={45000} />); expect(screen.getByText('Voucher sàn')).toBeTruthy(); expect(screen.getByText('SALE10')).toBeTruthy(); expect(screen.getByText('-45.000 ₫')).toBeTruthy() })
```
- [ ] **Step 2: Chạy test, kiểm tra fail.** Run: `pnpm test src/components/order/PlatformVoucherDiscountRow.test.tsx`.
- [ ] **Step 3: Viết component và gắn vào 4 chỗ** với `order.adminVoucherCode` / `order.adminDiscountAmount` (admin: `detail.adminVoucherCode` / `detail.adminDiscountAmount`).
- [ ] **Step 4: Chạy toàn bộ UI.** Run: `pnpm format && pnpm lint && pnpm build && pnpm test`. Expected: tất cả xanh.
- [ ] **Step 5: Commit** `feat(order): show platform voucher discount on order details`
