# Drop `shop.status` + `shop.status_reason` (V59) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Về một nguồn chân lý duy nhất cho trạng thái shop: drop cột `shop.shop.status` + `shop.shop.status_reason`, mọi chỗ đọc derive từ dòng mới nhất của `shop.shop_status_history`; API/DTO giữ nguyên shape.

**Architecture:** Migration V59 backfill dòng history cho shop thiếu rồi drop 2 cột. Một class mới `ShopCurrentStatusRepository` giữ SQL derive chuẩn (fragment nhét vào query khác + method đơn/batch). Guard trạng thái chuyển từ entity `Shop` xuống lambda của `ShopService.transition()` (vẫn khóa dòng shop rồi mới đọc derived status trong lock). 6 file SQL tay đổi sang fragment/join derived.

**Tech Stack:** Spring Boot 4, Data JDBC, JdbcClient, Flyway, Testcontainers (image Postgres của project), JUnit 5, AssertJ, Mockito.

**Spec:** `docs/superpowers/specs/2026-12-09-drop-shop-status-columns-design.md` (đã builder-check; đọc cả hai).

## Global Constraints

- Cấm ternary (`? :`): dùng `if` + early return/throw.
- Entity cấm `@Data`/`@Setter`/`@EqualsAndHashCode`; mặc định non-null (NullAway); `@Nullable` chỉ khi nghiệp vụ optional.
- Exception/message tiếng Anh, GIỮ NGUYÊN text message 409/403/404 hiện có.
- Flyway chỉ thêm mới `V59__drop_shop_status_columns.sql`, không sửa migration cũ.
- TDD: Task 1 RED trước; suite `./gradlew test` xanh trước khi commit.
- KHÔNG đụng WIP của user: `compose.yml`, `config/springboot.yml`, `docs/data.md`, `src/test/java/com/minhnbnt/fashionstore/features/shop/DbAuditYellowSchemaTest.java`, `src/test/resources/junit-platform.properties`, `V55/V56` untracked, `data_bak/`.
- Commit đúng 1 lần cuối Task 3, CHỈ source + SQL + test, KHÔNG kèm docs markdown (`docs/superpowers/**` ở lại working tree).
- Testcontainers dùng image Postgres của project.

## Review Focus

- Shop không có dòng history nào (dữ liệu hỏng/lọt backfill): mọi đường derive phải fail loud (500 `INTERNAL_SERVER_ERROR` "Shop has no status history" trong `transition`, 404 ở luồng public) thay vì NPE/hidden-null. Pin: Task 3 test `transitionFailsLoudWhenHistoryMissing` (xóa thẳng history row bằng SQL rồi gọi approve).
- Reject/suspend KHÔNG kèm lý do → DTO `statusReason` phải là `null` (không phải `""`) nhờ `NULLIF(reason, '')`. Pin: Task 3 `rejectWithoutReasonYieldsNullStatusReason`.
- `setTrusted` vẫn ghi dòng history `from == to` (hành vi cũ giữ nguyên). Pin: Task 3 assertion trong `setTrustedWritesNoopHistoryRow`.
- Public search vẫn ẩn shop chưa APPROVED sau khi đổi sang join derived. Pin: test hiện có `ImageSearchRepositoryTest`/`ImageSearchServiceTest`/`ProductSearchRepository*` (Task 2 sweep) phải xanh không sửa assertion.
- Hàng đợi PENDING vẫn `ORDER BY s.submitted_at` dù mất `idx_shop_status`. Pin: test hiện có `pendingQueueIsOldestSubmissionFirst` (Task 2 sweep).

---

### Task 1: RED — schema test ghim cột bị drop

**Files:**
- Modify: `src/test/java/com/minhnbnt/fashionstore/features/shop/ShopSchemaTest.java`

**Interfaces:**
- Consumes: (không)
- Produces: test `shopHasNoStatusColumns()` — Task 2 làm nó xanh.

- [ ] **Step 1: Thêm test vào `ShopSchemaTest`** (class đã có, cùng pattern `shopHasNoApprovedByColumn`)

```java
@Test
void shopHasNoStatusColumns() {
    var count = jdbc.sql("""
            SELECT count(*)
            FROM information_schema.columns
            WHERE table_schema = 'shop'
              AND table_name = 'shop'
              AND column_name IN ('status', 'status_reason')
            """)
        .query(Long.class)
        .single();

    assertThat(count).isZero();
}
```

- [ ] **Step 2: Chạy xác nhận RED**

Run: `./gradlew test --tests "com.minhnbnt.fashionstore.features.shop.ShopSchemaTest"`
Expected: FAIL `shopHasNoStatusColumns` với `expected: 0L but was: 2L`. Các test khác xanh. KHÔNG commit.

### Task 2: GREEN — migration V59 + derive repository + refactor toàn bộ đường đọc/ghi

Mọi thay đổi trong task này là MỘT KHỐI nguyên tử (migration drop cột phải đi cùng toàn bộ SQL đọc cột và Java đọc field). Chưa commit — commit ở Task 3.

**Files:**
- Create: `src/main/resources/db/migration/V59__drop_shop_status_columns.sql`
- Create: `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopCurrentStatusRepository.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/model/Shop.java` (xoá 2 field + constructor + `Shop.create`; method mark*; xoá approve/reject/resubmit/suspend/reinstate/unsuspend cũ)
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopService.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopCatalogService.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/security/ShopAccessChecker.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopAdminQueryRepository.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/catalog/repository/ProductSearchRepository.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/catalog/search/ImageSearchRepository.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/catalog/repository/ProductAdminQueryRepository.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/order/repository/OrderMonitoringQueryRepository.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/shop/ShopMemberRepository.java`
- Modify: `src/test/java/com/minhnbnt/fashionstore/model/ShopTest.java` (viết lại cho mark*)
- Modify: `src/test/java/com/minhnbnt/fashionstore/features/shop/ShopCatalogServiceUnitTest.java` (thêm mock)
- Sweep compile: mọi test còn tham chiếu field/method đã xoá

**Interfaces:**
- Consumes: Task 1 test (sẽ xanh cuối task).
- Produces (Task 3 phụ thuộc):
  - `ShopCurrentStatusRepository` — `public static final String CURRENT_STATUS_SQL`, `CURRENT_REASON_SQL`, `APPROVED_SHOP_JOIN_SQL`; `record CurrentShopStatus(ShopStatus status, @Nullable String reason)`; `Optional<CurrentShopStatus> findCurrent(UUID shopId)`; `Map<UUID, ShopStatus> findCurrentStatuses(Collection<UUID> shopIds)`.
  - `Shop` — `markApproved()`, `markRejected(@Nullable String reason)`, `markResubmitted()`, `touchUpdatedAt()`; KHÔNG còn `getStatus()/getStatusReason()/approve()/reject()/resubmit()/suspend()/reinstate()/unsuspend()`.
  - `ShopService` — signature public KHÔNG ĐỔI.

- [ ] **Step 1: Migration `V59__drop_shop_status_columns.sql`**

```sql
-- shop.status / shop.status_reason (V1) là "trạng thái hiện tại" lưu trùng với dòng mới nhất
-- của shop_status_history (V6): mọi đường ghi đều qua transition()/register() kèm dòng history.
-- Về một nguồn chân lý duy nhất: trạng thái hiện tại = dòng mới nhất của history
-- (ORDER BY created_at DESC, id DESC). Xem docs/superpowers/specs/2026-12-09-drop-shop-status-columns-design.md.

-- Backfill: shop tạo trước V6 chưa có dòng history nào → tổng hợp 1 dòng từ trạng thái hiện tại
-- (status NOT NULL DEFAULT 'PENDING' nên không có NULL; reason NULL thay bằng '' để khớp
-- NULLIF(reason, '') của đường derive).
INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, changed_by, reason, created_at)
SELECT gen_random_uuid(), s.id, NULL, s.status, NULL, COALESCE(s.status_reason, ''), s.updated_at
FROM shop.shop s
WHERE NOT EXISTS (
    SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id
);

ALTER TABLE shop.shop DROP COLUMN status;
ALTER TABLE shop.shop DROP COLUMN status_reason;
```

(idx_shop_status mất cùng cột; approved_at/submitted_at giữ nguyên.)

- [ ] **Step 2: `ShopCurrentStatusRepository`** (mới, `features/shop`, `@Repository @RequiredArgsConstructor`, `JdbcClient`)

```java
public static final String CURRENT_STATUS_SQL = """
    (SELECT h.to_status FROM shop.shop_status_history h
     WHERE h.shop_id = s.id
     ORDER BY h.created_at DESC, h.id DESC
     LIMIT 1)""";

public static final String CURRENT_REASON_SQL = """
    (SELECT NULLIF(h.reason, '') FROM shop.shop_status_history h
     WHERE h.shop_id = s.id
     ORDER BY h.created_at DESC, h.id DESC
     LIMIT 1)""";

public static final String APPROVED_SHOP_JOIN_SQL = """
    JOIN (
        SELECT DISTINCT ON (h.shop_id) h.shop_id, h.to_status
        FROM shop.shop_status_history h
        ORDER BY h.shop_id, h.created_at DESC, h.id DESC
    ) cur ON cur.shop_id = s.id AND cur.to_status = 'APPROVED'""";
```

Methods: `findCurrent` (SQL đơn theo `:shop`, không phụ thuộc alias ngoài, map `ShopStatus.valueOf` + `reason`), `findCurrentStatuses` (`SELECT DISTINCT ON (h.shop_id) h.shop_id, h.to_status ... WHERE h.shop_id IN (:ids) ORDER BY h.shop_id, h.created_at DESC, h.id DESC`, trả `Map`). Javadoc ghi rõ: 2 fragment đầu GIẢ ĐỊNH alias ngoài là `s`.

- [ ] **Step 3: Entity `Shop`** — xoá field `status`/`statusReason` (field, constructor `@PersistenceCreator` param + assignment, positional arg trong `Shop.create` — signature `create(...)` KHÔNG đổi vì nó không nhận status). Thay method:
  - `approve()` → `markApproved()`: `kycStatus = "VERIFIED"; approvedAt = Instant.now();`
  - `reject(@Nullable String)` / `reject()` → `markRejected(@Nullable String reason)`: `kycStatus = "REJECTED"; kycRejectionReason = reason;`
  - `resubmit()` → `markResubmitted()`: `kycStatus = "PENDING_REVIEW"; kycRejectionReason = null; submittedAt = Instant.now();`
  - Xoá `suspend(String)/suspend()/reinstate()/unsuspend()` (chỉ còn mutation status/reason đã drop).
  - Thêm `touchUpdatedAt()`: `updatedAt = Instant.now();`
  - Giữ nguyên `setTrusted`, `updateDetails`, `updateProfile`, followers, rating.

- [ ] **Step 4: `ShopService`** — inject `ShopCurrentStatusRepository currentStatuses`. Đổi `transition`:

```java
@FunctionalInterface
private interface ShopMutation {
    ShopStatus apply(Shop shop, ShopStatus from);
}

private ShopResponse transition(UUID actorId, UUID id, String reason, ShopMutation change) {
    var shop = lockedShop(id);
    var from = currentStatuses.findCurrent(id).orElse(null);
    if (from == null) {
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shop has no status history");
    }
    var to = change.apply(shop, from.status());
    shop.touchUpdatedAt();
    shops.save(shop);
    histories.save(ShopStatusHistory.record(id, from.status(), to, actorId, reason));
    return toResponse(shop);
}

private static void requireState(boolean ok, String message) {
    if (!ok) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
```

- [ ] **Step 5: Lambda từng action trong `ShopService`** (message giữ nguyên text cũ):
  - `approve`: guard `from == PENDING` "Only pending shops can be approved"; `shop.markApproved()`; return `APPROVED`.
  - `reject(adminId, id, reason)`: guard `from == PENDING` "Only pending shops can be rejected"; `shop.markRejected(reason)`; return `REJECTED`.
  - `resubmit`: giữ `access.requireShopRole(ownerId, id, MemberRole.OWNER)` trong lambda; guard `from == REJECTED` "Only rejected shops can be resubmitted"; `shop.markResubmitted()`; return `PENDING`.
  - `suspend(adminId, id, reason)`: guard `from == APPROVED` "Only approved shops can be suspended"; không mutation entity; return `SUSPENDED`.
  - `reinstate`: guard `from == SUSPENDED` "Only suspended shops can be reinstated"; return `APPROVED`.
  - `setTrusted`: `shop.setTrusted(trusted); return from;` (không guard).
- [ ] **Step 6: Đường đọc trong `ShopService`** (không ternary; không đổi signature public):
  - `register`: `histories.save(ShopStatusHistory.record(shop.getId(), null, ShopStatus.PENDING, ownerId, ""));`
  - `toResponse(shop)`: `var current = currentStatuses.findCurrent(shop.getId()).orElse(null); if (current == null) { throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shop has no status history"); }` → dùng `current.status().name()` và `current.reason()`.
  - `getBySlug`: sau khi resolve shop (giữ path slug→id cũ), `if (shop == null) throw 404 "Shop not found";` rồi `current` → `if (current == null || current.status() != APPROVED) throw 404 "Shop not found";`
  - `isShopApproved`: `findCurrent` → null/false-safe.
  - `findApprovedShopIds` + `findShopSummariesByIds`: 1 lần `findCurrentStatuses(ids)` rồi tra map (`statuses.get(id) == ShopStatus.APPROVED`).
- [ ] **Step 7: `ShopCatalogService` + `ShopAccessChecker`** — inject `ShopCurrentStatusRepository`:
  - `ShopCatalogService` (2 chỗ): `var current = currentStatuses.findCurrent(shopId).orElse(null); if (shop == null || current == null || current.status() != ShopStatus.APPROVED) throw 404 "Shop not found";`
  - `ShopAccessChecker.requireShopApproved`: giữ `shops.findById` cho 404; rồi `findCurrent` → `if (current == null || current.status() != APPROVED) throw 403 "Shop is not approved for selling"`.
- [ ] **Step 8: 6 file SQL tay**:
  - `ShopAdminQueryRepository`: SELECT dòng `s.status, s.status_reason,` → `ShopCurrentStatusRepository.CURRENT_STATUS_SQL + " AS status, " + ShopCurrentStatusRepository.CURRENT_REASON_SQL + " AS status_reason,"` (label giữ nguyên, `toAdminShop` không đổi); `filterOf` → `clauses.add("(" + CURRENT_STATUS_SQL + ") = :status");`; `findApprovedShopIdsOwnedBy` → `... AND (CURRENT_STATUS_SQL) = 'APPROVED'`; `countByStatus` →
    ```sql
    SELECT cur.status, count(*) AS total
    FROM shop.shop s
    JOIN LATERAL (SELECT h.to_status AS status FROM shop.shop_status_history h
                  WHERE h.shop_id = s.id
                  ORDER BY h.created_at DESC, h.id DESC LIMIT 1) cur ON true
    GROUP BY cur.status
    ```
  - `ProductSearchRepository`: giữ join `s` (SELECT còn dùng `s.name/s.slug`), thêm `+ ShopCurrentStatusRepository.APPROVED_SHOP_JOIN_SQL +` vào `BASE_FROM`, bỏ điều kiện `AND s.status = 'APPROVED'`.
  - `ImageSearchRepository`: giữ `JOIN shop.shop s ON s.id = p.shop_id` làm anchor, thêm `APPROVED_SHOP_JOIN_SQL`, bỏ `AND s.status = 'APPROVED'`.
  - `ProductAdminQueryRepository`: `s.status AS shop_status` → `(...CURRENT_STATUS_SQL...) AS shop_status` (concat).
  - `OrderMonitoringQueryRepository.shopStatusOf`: `SELECT (CURRENT_STATUS_SQL) FROM orders.orders o JOIN shop.shop s ON s.id = o.shop_id WHERE o.id = :id`.
  - `ShopMemberRepository.findMembershipsByUser`: `s.status as shop_status` → `(CURRENT_STATUS_SQL) as shop_status` (`ShopStatus.valueOf` giữ nguyên).
- [ ] **Step 9: Viết lại `ShopTest`** — thay 8 test cũ bằng 4 test mark* (không còn guard trên entity): `newShopHasNoKycVerification` (kycStatus mặc định PENDING_REVIEW), `markApprovedSetsKycVerifiedAndApprovedAt`, `markRejectedStoresKycRejectionReason`, `markResubmittedResetsKycAndBumpsSubmittedAt`. Dùng `ShopTestFixtures.shop(...)` như cũ.
- [ ] **Step 10: `ShopCatalogServiceUnitTest`** — thêm `@Mock private ShopCurrentStatusRepository currentStatuses;` (`@InjectMocks` tự nạp); các test happy-path stub `when(currentStatuses.findCurrent(shopId)).thenReturn(Optional.of(new ShopCurrentStatusRepository.CurrentShopStatus(ShopStatus.APPROVED, null)))`; test not-found không cần stub (mock trả `Optional.empty()`).
- [ ] **Step 11: Sweep compile + assertion** — `grep -rn "getStatus()\|getStatusReason()\|\.approve()\|\.suspend(\|\.reinstate(\|\.resubmit()\|s\.status\|shop_status" src/main src/test --include="*.java"`, xử lý TẤT CẢ hit còn trỏ tới shop-status đã drop (test dùng DTO `status()`/`statusReason()` của response THÌ GIỮ). Chú ý các test seed shop bằng SQL: `ShopKycUploadMigrationTest` migrate có target riêng — không đụng; test insert `shop.shop` raw (`DbAuditYellowSchemaTest` — WIP, không sửa) phải vẫn compile/pass vì chỉ insert (id, name, slug).
- [ ] **Step 12: Chạy suite**

Run: `./gradlew test`
Expected: BUILD SUCCESSFUL (Task 1 đã xanh). KHÔNG commit.

### Task 3: Pin hành vi + backfill migration test + commit

**Files:**
- Create: `src/test/java/com/minhnbnt/fashionstore/features/shop/ShopStatusBackfillMigrationTest.java` (theo mẫu `ShopKycUploadMigrationTest`: `TestcontainersConfiguration.isolatedDatabase()` + `migrateTo(MigrationVersion.fromVersion("58"))` → seed → `migrateToLatest()`)
- Modify: `src/test/java/com/minhnbnt/fashionstore/features/shop/ShopServiceTest.java`

**Interfaces:**
- Consumes: Task 2 (`ShopCurrentStatusRepository.findCurrent`, service guards).
- Produces: (không — kết thúc change)

- [ ] **Step 1: Backfill test** — `@BeforeAll`: migrate tới V58; seed 3 shop qua SQL `INSERT INTO shop.shop (id, name, slug) VALUES ...` (đủ chạy ở trạng thái V58 — WIP test đã chứng minh) + 1 dòng history cho shop thứ 2 (`to_status='APPROVED'`, `reason=''`); `migrateToLatest()`. Assert: cột `status`/`status_reason` biến mất (information_schema = 0); shop legacy (không history) có đúng 1 dòng history mới (`from_status` NULL, `to_status` khớp status cũ — set status khác nhau cho từng shop khi seed, ví dụ 'PENDING'/'REJECTED', `reason` khớp `status_reason` cũ khi seed có); shop đã có history KHÔNG bị nhân đôi. Migration version `59` có trong `flyway_schema_history`.
- [ ] **Step 2: Pin service trong `ShopServiceTest`** (mỗi test dùng `ShopTestFixtures.createRequest(uploads, ...)` + `shops.register` như test hiện có):
  - `registerWritesFirstHistoryRow`: `historyOf` → đúng 1 dòng, `toStatus == "PENDING"`, `fromStatus == null`.
  - `suspendOnlyFromApproved` / `reinstateOnlyFromSuspended` / `resubmitOnlyFromRejected`: sai state → `ResponseStatusException` (409).
  - `suspendStoresReasonAndReinstateClearsIt`: approve → suspend("Bán hàng giả") → DTO `status()=="SUSPENDED"` + `statusReason()=="Bán hàng giả"`; reinstate → `status()=="APPROVED"` + `statusReason()==null` (chứng minh derive qua DTO).
  - `rejectWithoutReasonYieldsNullStatusReason`: `shops.reject(adminId, id)` → DTO `statusReason()==null`.
  - `resubmitMovesBackToPending`: reject → resubmit(owner) → DTO `status()=="PENDING"`, `statusReason()==null`, history `["PENDING","REJECTED","PENDING"]`.
  - `setTrustedWritesNoopHistoryRow`: approve → setTrusted(true) → history dòng cuối `fromStatus == toStatus == "APPROVED"`.
  - `transitionFailsLoudWhenHistoryMissing`: register xong xoá sạch history row bằng `jdbc.sql("DELETE FROM shop.shop_status_history WHERE shop_id = :id")` → approve → 500 `INTERNAL_SERVER_ERROR` "Shop has no status history".
- [ ] **Step 3: Chạy suite**

Run: `./gradlew test`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit (MỘT commit cho toàn bộ V59, chỉ source + SQL + test)**

```bash
git add src/main/resources/db/migration/V59__drop_shop_status_columns.sql \
  src/main/java/com/minhnbnt/fashionstore/features/shop/ShopCurrentStatusRepository.java \
  src/main/java/com/minhnbnt/fashionstore/model/Shop.java \
  src/main/java/com/minhnbnt/fashionstore/features/shop/ShopService.java \
  src/main/java/com/minhnbnt/fashionstore/features/shop/ShopCatalogService.java \
  src/main/java/com/minhnbnt/fashionstore/security/ShopAccessChecker.java \
  src/main/java/com/minhnbnt/fashionstore/features/shop/ShopAdminQueryRepository.java \
  src/main/java/com/minhnbnt/fashionstore/features/catalog/repository/ProductSearchRepository.java \
  src/main/java/com/minhnbnt/fashionstore/features/catalog/search/ImageSearchRepository.java \
  src/main/java/com/minhnbnt/fashionstore/features/catalog/repository/ProductAdminQueryRepository.java \
  src/main/java/com/minhnbnt/fashionstore/features/order/repository/OrderMonitoringQueryRepository.java \
  src/main/java/com/minhnbnt/fashionstore/features/shop/ShopMemberRepository.java \
  src/test/java/com/minhnbnt/fashionstore/features/shop/ShopSchemaTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/shop/ShopStatusBackfillMigrationTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/shop/ShopServiceTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/shop/ShopCatalogServiceUnitTest.java \
  src/test/java/com/minhnbnt/fashionstore/model/ShopTest.java
git commit -m "refactor: derive shop status from shop_status_history, drop status/status_reason (V59)"
```

(Sweep có thể đụng thêm test file khác — `git add` từng file bị sweep vào commit này, vẫn KHÔNG add `docs/`.)
