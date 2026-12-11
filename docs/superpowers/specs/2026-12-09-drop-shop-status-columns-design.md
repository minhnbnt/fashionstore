# Drop `shop.status` + `shop.status_reason` — derive từ `shop_status_history` (Design)

> 2026-12-09 (sau review): V57/V58/V59 đã gộp thành một file duy nhất
> `V57__drop_dead_columns.sql` — version trong tài liệu này đọc là V57.

Date: 2026-12-09

## Intent & why

`shop.shop.status` và `shop.shop.status_reason` là "trạng thái hiện tại" lưu trùng với dòng
mới nhất của `shop_status_history` (bảng audit ghi lại MỌI lần đổi trạng thái kèm actor + reason,
từ V6). Muốn **một nguồn chân lý duy nhất**: trạng thái hiện tại = dòng mới nhất của history.
Kế tiếp cột audit sau V57 (`product.created_by`), V58 (`shop.approved_by`).

API/DTO **giữ nguyên shape** (`status`, `statusReason` vẫn trả như cũ) → frontend không đổi.

## Goals / non-goals / anti-goals

- **Goal:** drop 2 cột; mọi chỗ đọc derive từ history; mọi chỗ ghi vẫn ghi history.
- **Non-goal:** không đổi signature public của `ShopService` (approve/reject/suspend/... như cũ);
  không đụng pattern status của product/user/order; không đổi bảng history.
- **Anti-goal:** API response khác trước một cách âm thầm. Mọi delta phải ghi rõ (dưới đây có 1).

## Constraints

- Luật project: cấm ternary; entity cấm `@Data`/`@Setter`; NullAway; TDD (RED trước);
  `./gradlew test` xanh trước khi xong; Testcontainers image Postgres của project.
- Flyway chỉ thêm mới (`V59`), không sửa migration cũ.
- Làm việc tại chỗ trên nhánh hiện tại, KHÔNG đụng WIP của user (`compose.yml`,
  `config/springboot.yml`, `docs/data.md`, `DbAuditYellowSchemaTest.java`,
  `junit-platform.properties`, V55/V56 untracked, `data_bak/`). Đã kiểm: WIP không ghim
  cột status; `INSERT INTO shop.shop (id, name, slug)` của WIP vẫn chạy sau khi drop cột.

## Kiểm chứng đã làm (recon)

- **Mọi đường ghi status đều qua `transition()`/`register()`** và cả hai đều ghi history
  (`ShopService:118,397`). Không có `setStatus` nào ngoài entity constructor. `DemoSeeder`
  đi qua `register()` ✓. Không nơi nào khác save Shop ngoài ShopService.
- **Đường đọc (tổng kê — đã builder-check, inventory đầy đủ):**
  - SQL tay 6 file (đủ 6 đều alias shop là `s` → fragment dùng chung khớp hết):
    - `ShopAdminQueryRepository` (SELECT `s.status, s.status_reason` :51; filter
      `s.status = :status` :182; `findApprovedShopIdsOwnedBy` :163; `countByStatus` :123)
    - `ProductSearchRepository` (:36 `AND s.status = 'APPROVED'` trong BASE_FROM — dùng chung
      bởi search/count/sizes/colors/priceRange — **buyer-facing BM25, hot path**)
    - `ImageSearchRepository` (:50 join `s.status = 'APPROVED'` — public search)
    - `ProductAdminQueryRepository` (:46 `s.status AS shop_status` — admin product list)
    - `OrderMonitoringQueryRepository` (:153 `shopStatusOf()` → AdminOrderDetailResponse)
    - `ShopMemberRepository` (:145 `findMembershipsByUser()` map `ShopStatus.valueOf(shop_status)`)
  - In-memory qua entity: `ShopService` (getBySlug :281, isShopApproved :339,
    findApprovedShopIds :347, findShopSummariesByIds :136, toResponse :496, transition :392),
    `ShopCatalogService` (:33,:57), `ShopAccessChecker.requireShopApproved` (:147).
  - Guard trong entity: `Shop.approve/reject/resubmit/suspend/reinstate` tự check status.
- **Concurrency:** `findLockedById` (FOR UPDATE dòng shop) là điểm khóa của `transition()`.
  Giữ nguyên: khóa dòng shop rồi đọc derived status trong cùng transaction → vẫn serialize
  đúng, không có race mới.
- **Index:** `idx_shop_status (status, submitted_at)` mất cùng cột. Hàng đợi PENDING vẫn
  ORDER BY `s.submitted_at` (cột còn lại trên shop). Queue nhỏ + trang admin → chấp nhận;
  thêm index riêng nếu sau này chậm (non-goal).
- **Backfill:** `status` là `NOT NULL DEFAULT 'PENDING'` (V1) → không có row NULL. Shop tạo
  trước V6 (nếu có trong DB prod) chưa có dòng history → V59 phải backfill trước khi drop.
  Migration test (fresh DB) không có seed shop nào → backfill là no-op ở đó nhưng vẫn cần cho
  prod; bất biến "mọi shop có ≥1 dòng history" được ghim bằng schema test.
- **Id UUID trong migration:** `gen_random_uuid()` là idiom sẵn có (V12).

## Approaches đã cân nhắc

1. **Subquery chuẩn hóa + repository derive (CHỌN).** Một nơi định nghĩa SQL "dòng mới nhất"
   (hằng fragment + method query), các query tay nhét fragment vào; chỗ in-memory gọi repo.
   Rõ ràng, explicit, không thêm object DB. Nhược: 4-5 chỗ lặp lại cùng fragment (giảm bằng
   cách dùng chung hằng).
2. **VIEW `shop.shop_current`.** Query tay chỉ đổi FROM, đỡ lặp. Nhược: thêm object ẩn trong
   DB, người đọc code phải biết nó tồn tại — ngược chất explicit của project.
3. **`@Transient status` trên entity, populate khi load.** Giữ nguyên guard in entity. Nhược:
   Data JDBC không populate tự động → mỗi load site phải tự nạp, quên một chỗ là NPE; vẫn còn
   2 nguồn trong bộ nhớ. Đã loại.

## Design

### Migration `V59__drop_shop_status_columns.sql`

Backfill TRƯỚC rồi drop (trong cùng file, đúng thứ tự). Bản gốc của spec tổng hợp 1 dòng
stamp `updated_at` — review 2026-12-11 bắt được việc đó làm mất timestamp thật (approved_at/
submitted_at/approved_by còn nguyên trên bảng lúc migration chạy, drop ngay sau đó là mất
vĩnh viễn) nên đã sửa lại: dựng trail nhiều dòng với timestamp thật của từng mốc (chi tiết
ở comment V57; `updated_at` chỉ còn là best-effort cho mốc chưa từng có cột riêng như
REJECTED/SUSPENDED). Test `ShopStatusBackfillMigrationTest` ghim bằng cách seed 3 mốc tách
bạch (submitted < approved < updated_at):

```sql
INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, changed_by, reason, created_at)
SELECT gen_random_uuid(), s.id, NULL, 'PENDING', NULL, '', COALESCE(s.submitted_at, s.created_at)
FROM shop.shop s
WHERE NOT EXISTS (SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id)
UNION ALL
SELECT gen_random_uuid(), s.id, 'PENDING', 'APPROVED', s.approved_by, '',
       GREATEST(COALESCE(s.approved_at, s.updated_at), COALESCE(s.submitted_at, s.created_at))
FROM shop.shop s
WHERE (s.approved_at IS NOT NULL OR s.status = 'APPROVED')
  AND NOT EXISTS (SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id)
UNION ALL
SELECT gen_random_uuid(), s.id,
       CASE WHEN s.approved_at IS NOT NULL THEN 'APPROVED' ELSE 'PENDING' END,
       s.status, NULL, COALESCE(s.status_reason, ''),
       GREATEST(s.updated_at, COALESCE(s.approved_at, s.updated_at), COALESCE(s.submitted_at, s.created_at))
FROM shop.shop s
WHERE s.status IN ('REJECTED', 'SUSPENDED')
  AND NOT EXISTS (SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id);

ALTER TABLE shop.shop DROP COLUMN status;
ALTER TABLE shop.shop DROP COLUMN status_reason;
```

`idx_shop_status` mất cùng cột `status`. `approved_at`, `submitted_at`, `approved_by` cũng
được drop (V57 phần bổ sung) — sau khi backfill đã kịp đọc giá trị thật của chúng.

### SQL "trạng thái hiện tại" — một nơi định nghĩa

`ShopCurrentStatusRepository` (mới, JdbcClient) trong `features/shop`:

- Fragment public dùng để nhét vào query khác (giả định alias ngoài là `s` — đúng ở cả
  `ShopAdminQueryRepository` lẫn `ImageSearchRepository`):
  - `CURRENT_STATUS_SQL` = `(SELECT h.to_status FROM shop.shop_status_history h WHERE h.shop_id = s.id ORDER BY h.created_at DESC, h.id DESC LIMIT 1)`
  - `CURRENT_REASON_SQL` = `(SELECT NULLIF(h.reason, '') FROM ... như trên ... LIMIT 1)`
- Method cho service:
  - `Optional<ShopStatus> findCurrentStatus(UUID shopId)` (cùng ORDER BY, không phụ thuộc alias)
  - `Map<UUID, ShopStatus> findCurrentStatuses(Collection<UUID> ids)` — `DISTINCT ON (shop_id)`
    cho batch (summaries, approved-ids).
- Tie-break `, h.id DESC`: created_at có độ chính xác micro giây, các transition cùng shop bị
  row lock serialize nên hai dòng cùng shop không trùng thời điểm; id DESC chỉ để deterministic.

### Entity `Shop`

- Xoá field `status`, `statusReason` (khoi constructor `@PersistenceCreator` + `Shop.create`).
- Method đổi trạng thái thành "side-effect thuần", KHÔNG còn guard (guard chuyển xuống service):
  - `approve()` → `markApproved()`: kycStatus VERIFIED, approvedAt.
  - `reject(reason)` → `markRejected(reason)`: kycStatus REJECTED, kycRejectionReason.
  - `resubmit()` → `markResubmitted()`: kycStatus PENDING_REVIEW, kycRejectionReason null,
    submittedAt = now.
  - `suspend(reason)`/`reinstate()`: không còn side-effect nào trên entity (chỉ status/reason
    đã bị drop) → xoá method; mutation nằm ở lambda service.
  - `setTrusted(boolean)` giữ nguyên (không đụng status).
  - Thêm `touchUpdatedAt()` để `transition()` bump thống nhất.

### `ShopService`

- `transition(UUID actorId, UUID id, String reason, ShopMutation change)` với
  `interface ShopMutation { ShopStatus apply(Shop shop, ShopStatus from); }` (thay `Consumer<Shop>`):
  1. `lockedShop(id)` — FOR UPDATE dòng shop (điểm khóa giữ nguyên)
  2. `from = currentStatuses...findCurrentStatus(id)` — đọc trong lock; shop luôn có dòng
     (register ghi ngay, V59 backfill) → không có dòng là lỗi dữ liệu, fail loud (409/500)
  3. `to = change.apply(shop, from)` — guard + mutation (guard dùng if + throw, cấm ternary)
  4. `shop.touchUpdatedAt()`; save; ghi `ShopStatusHistory.record(id, from, to, actorId, reason)`
  5. `toResponse(shop)`
- Guard từng action (message GIỮ NGUYÊN text cũ):
  - approve: from == PENDING; reject: from == PENDING; resubmit: from == REJECTED (+
    `access.requireShopRole` như cũ); suspend: from == APPROVED; reinstate: from == SUSPENDED;
    setTrusted: không guard, return `from`.
- `register()`: `ShopStatusHistory.record(shop.getId(), null, ShopStatus.PENDING, ownerId, "")`
  (không còn `shop.getStatus()`).
- `toResponse(shop)`: resolve `(status, reason)` qua `ShopCurrentStatusRepository` (1 query
  thêm mỗi response; `getMine` là N+1 nhưng số shop mỗi user rất nhỏ — chấp nhận).
- `getBySlug`, `isShopApproved`, `findApprovedShopIds`, `findShopSummariesByIds`: derive qua
  repo (batch cho 2 chỗ batch).
- Signature public KHÔNG ĐỔI → `AdminShopService`, importers, controller không đụng.

### `ShopCatalogService`, `ShopAccessChecker`

- Cùng pattern: load shop (tồn tại?) + `findCurrentStatus` == APPROVED.
  `ShopAccessChecker.requireShopApproved` giữ message "Shop is not approved for selling".

### `ShopAdminQueryRepository`, `ImageSearchRepository` + 4 file SQL còn lại

**Rule (ruling sau builder check): MỌI tham chiếu SQL tới `shop.status`/`status_reason` đều
đổi sang derive — không ngoại lệ.** Cross-feature import fragment constant (`features/catalog`,
`features/order`, `features/identity` import từ `features/shop`) chấp nhận: codebase đã import
chéo feature sẵn (`AdminShopService` → `ShopService`), và SQL cross-schema là chuẩn từ V54.

- `ShopAdminQueryRepository`:
  - SELECT: `s.status, s.status_reason` → nhét 2 fragment `AS status, AS status_reason`
    (label giữ nguyên → `toAdminShop` không đổi).
  - `filterOf`: `(<CURRENT_STATUS_SQL>) = :status`.
  - `findApprovedShopIdsOwnedBy`: `(<CURRENT_STATUS_SQL>) = 'APPROVED'`.
  - `countByStatus`: `JOIN LATERAL (fragment không alias ngoài) cur ON true ... GROUP BY cur.status`.
- **Hai repo public search dùng shape pre-aggregated** (ruling #3 builder check — tránh
  subquery-per-row trên hot path; bảng derived cỡ #shops, tính 1 lần/query):
  `JOIN (SELECT DISTINCT ON (h.shop_id) h.shop_id, h.to_status AS status
         FROM shop.shop_status_history h
         ORDER BY h.shop_id, h.created_at DESC, h.id DESC) cur
        ON cur.shop_id = s.id AND cur.status = 'APPROVED'`
  — áp cho `ProductSearchRepository` (BASE_FROM) và `ImageSearchRepository`. Theo dõi EXPLAIN
  khi có data thật (follow-up, không chặn).
- `ProductAdminQueryRepository`: SELECT `s.status AS shop_status` → `(<CURRENT_STATUS_SQL>) AS shop_status`.
- `OrderMonitoringQueryRepository.shopStatusOf()`: cùng fragment (query theo 1 shop — fragment).
- `ShopMemberRepository.findMembershipsByUser()`: SELECT shop_status → fragment `AS shop_status`.

### Delta hành vi đã được chấp nhận (1 cái duy nhất)

- `statusReason` derive = `NULLIF(latest.reason, '')`: reject/suspend **không kèm lý do**
  hôm nay trả `""` (frontend admin render khung đỏ rỗng — quirk có sẵn), sau V59 trả `null`
  → khung rỗng biến mất. Đây là fix, đã ghi ở đây chứ không âm thầm.

## Test plan (TDD)

1. **RED:** `ShopSchemaTest` thêm `shopHasNoStatusColumns()` (cột status + status_reason = 0) —
   test không phụ thuộc data, an toàn trên shared DB.
   **KHÔNG** có test bất biến toàn-DB "mọi shop có history" (ruling #2 builder check: flake
   với shared DB chạy parallel + WIP insert shop không history). Bất biến được ghim bằng
   write-path test thay thế: register/transition xong phải có dòng history và derived status
   khớp (mở rộng test audit đã có). Backfill V59: test theo máy móc của
   `ShopKycUploadMigrationTest` (flyway target) nếu machinery cho phép chèn data "legacy"
   trước V59; không được thì backfill được chứng minh bằng review SQL + bất biến write-path,
   ghi rõ ở đây.
2. `ShopTest` viết lại: mark* methods (markApproved set kyc/approvedAt...) — không còn test
   guard trên entity; guard chuyển thành test service (dưới).
3. Guard service: `ShopServiceTest` (đã có) thêm/giữ: approve shop APPROVED → 409
   "Only pending shops can be approved", v.v. (mỗi action một case wrong-state).
4. Derive: test đọc `ShopResponse.status/statusReason` sau từng transition (approve → APPROVED,
   reject có lý do → statusReason đúng, approve sau reject → statusReason null).
5. Batch: `findApprovedShopIds`/summaries đúng sau approve/suspend.
6. Sweep các test hiện có dùng status: `ShopControllerTest`, `ShopAdminQueryRepositoryTest`,
   `ShopAuditIntegrationTest`, `SellerPermissionEnforcementTest`, `StaffInvitationIntegrationTest`,
   `DemoSeederTest`, `ShopCatalogServiceUnitTest` (mock repo mới), `ShopSchemaTest`,
   `DbDomainSchemaTest`, `DbSchemaQualificationTest` (nếu liệt kê cột), **cộng test của 4 file
   SQL mới vào scope**: `ProductSearchRepository*`, `ProductAdminQueryRepository*`,
   `OrderMonitoring*`/`AdminOrder*`, `ShopMemberRepository*`/`ShopStaffService*` — sweep bằng
   compile error + grep `getStatus\(\)|getStatusReason\(\)|s\.status|shop_status` toàn repo
   (kể cả WIP-read-only, không sửa file WIP).
7. Suite xanh: `./gradlew test`.

## Migration trên prod

Flyway chạy V59: backfill (row thiếu) → drop 2 cột. Không có downtime; trong transaction
của Flyway, code cũ (đọc cột) và migration không chạy song song (deploy stop-the-world
như các lần trước).
