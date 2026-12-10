# DB derivable-audit — 2026-12-10

Rà toàn bộ relation có thể derive từ relation khác, trên DB live (flyway đã đến V57 merged).
Phương pháp: dump `information_schema` (811 cột, 134 FK), đối chiếu writer/reader trong code,
trigger DB (`information_schema.triggers` + `pg_proc`), và data thực.

Kết luận nhanh: **5 nhóm derivable đáng drop, 6 cột chết (không ai ghi), 1 đống denormalize hợp lý phải GIỮ.**

---

## A. Derivable — có nguồn chân lý khác, đề xuất drop

### A1. `orders.orders.status` + `confirmed_at`/`shipped_at`/`delivered_at`/`cancelled_at` (= V61 đã queue)

`order_status_history` được ghi **đủ ở cả ~11 điểm chuyển trạng thái** trong `OrderService`
(checkout, confirm, ship, deliver, cancel buyer/seller/admin…) → `status` = `to_status` của dòng
mới nhất; 4 cột `*_at` = `created_at` của dòng tương ứng theo `to_status`.

**Kết quả 2026-12-10:** 4 cột `*_at` đã drop (V61, commit `89ecfc0`). Còn `status`: user chốt
**GIỮ** vì hiệu năng — ~39 chỗ SQL filter trên bảng nóng (checkout/cart/search/monitoring),
derive sẽ thay 1 cột bằng subquery-per-row ở mọi query. Chuyển sang nhóm C.

**Giữ lại (KHÔNG derive được):**
- `received_at` — event buyer xác nhận đã nhận hàng, không có dòng history tương ứng.
- `cancel_reason`/`cancel_note`/`cancelled_by` — cancel của buyer/seller KHÔNG ghi note vào
  history (`OrderStatusHistory.record(orderId, from, CANCELLED, userId)` không truyền note);
  `cancelled_by` là enum actor (`OrderCanceller`: BUYER/SELLER/ADMIN) chứ không phải UUID.

### A2. `qna.product_question.shop_id` (= V60 đã queue)

Derive qua `product_id → catalog.product.shop_id`; product không đổi shop; composite FK
`(shop_id, product_id) REFERENCES product(shop_id, id)` đã chặn drift. ~10 chỗ
`question.getShopId()` đổi lấy từ product; 3 query `WHERE q.shop_id` đổi sang join.

**Kết quả 2026-12-10:** ✅ xong (V60, commit `f7f503a` — FK riêng `product_id → product(id)
ON DELETE CASCADE` dựng lại vì composite FK cũ là neo duy nhất của `product_id`).

### A3. `identity.user_profile.status` + `status_reason` → `user_status_history`

Cùng bệnh V57 của shop: trạng thái hiện tại lưu trùng dòng mới nhất của history.
- Writers: `lock()`/`unlock()` đều ghi history đủ (`UserService:96-117`); register không ghi
  → derive rule: **không có dòng = ACTIVE**, có dòng = `to_status` mới nhất;
  `status_reason` = `NULLIF(latest.reason, '')`. Không cần backfill.
- Readers: `UserResponse.status` (`UserService:161,231`), `AccountProvisioner:47` (auth path).
- **Đánh giá:** chỉ 2 trạng thái (ACTIVE/LOCKED) → value thấp hơn shop; derive tốn +1 query
  trên auth path. Ưu tiên thấp-trung.

**Kết quả 2026-12-10:** ✅ xong (gộp vào file V57, commit `ebf2bb5`) — drop 2 cột;
`UserCurrentStatusRepository` (fragment + `findCurrent`), guard lock/unlock chuyển từ entity
xuống `UserService` (3 test guard port theo), `UserAdminQueryRepository` SELECT/filter/GROUP BY
đều derive qua fragment.

### A4. `catalog.product.status` + `status_reason` + `violation_type` → `product_moderation_history`

Cùng bệnh, nhưng **nặng hơn**: history hiện THIẾU coverage — 5 path đổi status KHÔNG ghi dòng
history nào (audit ban đầu đếm 3, recon kỹ ra 5):
create (anchor), seller toggle, soft delete, bulk toggle, bulk delete.

**Kết quả 2026-12-10:** ✅ **coverage đã vá** (V64, commit `eb767c7`): 5 path đều ghi history
+ migration backfill 1 dòng anchor cho sản phẩm chưa có dòng nào. **3 cột GIỮ** — user chốt
giữ vì hiệu năng: `product.status` lọc ở 14 chỗ SQL + BM25 search + image search; hơn nữa
`violation_type`/`status_reason` chỉ có giá trị "lần gỡ gần nhất" mà vẫn phải đọc khi hiển thị
admin list. Coverage đầy đủ khiến cột không còn là "trạng thái stale" — history là audit trail
song song, đồng bộ tuyệt đối.

### A5. `shop.shop.approved_at` → dòng history APPROVED mới nhất

`markApproved()` set `approvedAt = Instant.now()` (`Shop.java:251`) — cùng transaction với dòng
history `to_status = APPROVED` do `transition()` ghi. Reader: `ShopAdminQueryRepository:56,240`
(admin list/detail) → chuyển sang derive trong lateral join (query đã join history sẵn).
Sau V57 thì `approved_by` đã drop, `approved_at` là phần còn sót của cùng cụm.

**Kết quả 2026-12-10:** ✅ xong (gộp vào file V57, commit `ebf2bb5`) — fragment
`ShopCurrentStatusRepository.APPROVED_AT_SQL`.

### A6. `shop.shop.submitted_at` (optional)

Derive = `created_at` của dòng `to_status = 'PENDING'` mới nhất (register và resubmit đều ghi
history ✓ — `ShopService.resubmit:205-209` qua `transition()`). Hàng đợi admin sort theo
`submitted_at` mà query đã join history. Lưu ý precision: lúc register `submitted_at = created_at`
còn history ghi `Instant.now()` app-side — lệch micro-giây. Value thấp → optional.

**Kết quả 2026-12-10:** ✅ xong (cùng commit `ebf2bb5`) — fragment `SUBMITTED_AT_SQL`
(fallback `s.created_at` cho shop cũ trước V6), FIFO hàng đợi admin sort theo biểu thức derive.

### A7. Transitive-FK family — con copy `shop_id` của cha

| Bảng | Derive qua | Readers hiện tại | Đánh giá |
|---|---|---|---|
| `qna.product_question.shop_id` | product | ~10 chỗ | V60, đã chốt |
| `orders.return_request.shop_id` + `buyer_id` | orders (bất biến) | `ReturnRequestRepository:14-24` (findByShopId/BuyerId) | drop + đổi sang join qua order |
| `catalog.stock_movement.shop_id` | product_variant.shop_id | `StockMovementRepository:15` | drop + join |
| `catalog.product_audit_log.shop_id` | product | **0 reader** | vừa derivable vừa chết |
| `catalog.product_variant.shop_id` | product | `ProductVariantRepository:19-23` + 2 SQL repo | **DEBATABLE** — composite FK đã chặn drift, variant là hot path (cart/order/search); giữ cũng có lý để tránh join nóng. User quyết. |

**Kết quả 2026-12-10:** ✅ 3 bảng đầu xong (V58, commit `058482f`): `return_request` derive qua
JOIN `orders.orders` (order_id FK RESTRICT nên order luôn tồn tại; service load order 1 lần
dùng chung permission/audit/notification/response), 2 reader chết (`findByShopId` của stock,
`findByShopIdOrderByCreatedAtDesc` của audit log) xoá thẳng. `product_variant.shop_id`:
user chốt **GIỮ** (hot path, composite FK chặn drift) → nhóm C.

---

## B. Cột CHẾT — không ai ghi (nghiêm trọng hơn derivable)

### B1. `shop.shop.rating` + `rating_count` + `follower_count` — API đang nói dối client

- **0 writer**: không code (`setRating` không tồn tại), không trigger, không seeder.
- Data thực: `0|0|0|1` (toàn NULL/0).
- **Nhưng được expose**: `ShopService.toResponse:553-555` → `ShopResponse.rating/ratingCount/followerCount`
  → client nhận null/0 vĩnh viễn.
- SQL derive đã có sẵn: `ShopStatsRepository:164` (avgRating), `ShopFollowerRepository:27`.
- Đề xuất: **drop 3 cột + derive tại read** trong `toResponse` (hoặc wire sync nếu muốn counter
  nóng — nhưng shop profile không phải hot path).

### B2. `catalog.product.view_count`

- 0 writer (code/migration/trigger đều không), data `0|9`, có reader (`ShopStatsRepository:467`
  GROUP BY + conversion rate `ShopStatsService:386`).
- Không có event source nào đếm view sản phẩm (shop_visit_log là visit của SHOP).
- Đề xuất: drop + bỏ khỏi stats, hoặc implement product-view tracking nếu muốn feature này.

### B3. `content.{faq_item, site_banner, site_popup, site_page}.updated_by`

- `setUpdatedBy` không tồn tại trong codebase → không bao giờ được ghi; không có DTO nào expose
  → không ai đọc. Data thực: 4/4 bảng toàn NULL. → **Drop 4 cột.**
- (Khác với `public_holiday.updated_by` — có reader thật `HolidayResponse.updatedByEmail` → GIỮ.)

### B4. `settings.system_setting.updated_by`

- Writer có (`SystemSettingRepository:32`), **reader 0**; derivable từ
  `admin_config_audit` (đã ghi `changed_by` mỗi lần sửa — `ConfigAuditRepository:25`).
- → Drop (nếu sau này admin UI cần "ai sửa cuối", query từ audit).

### B5. `wishlist_item.updated_at`

- Wishlist chỉ add/remove, không có update path nào → cột luôn bằng `created_at`
  (trigger `trg_wishlist_item_updated` không bao giờ có việc). → Drop.

### B6. Ghi chú: `catalog.product_audit_log` toàn bảng write-only

Không có query nào đọc bảng này (chỉ model + write). Là audit append-only — giữ hay bỏ thuộc
quyết định compliance của user. (Update 2026-12-10: cột `shop_id` đã drop theo A7/V58;
reader `listProductAuditLogs` của admin tuy nhiên có thật — đếm "0 reader" ban đầu sai,
response của nó derive `shopId` từ product sau V58.)

---

## C. Derivable nhưng GIỮ — denormalize có chủ đích (đã verify sync)

| Cột / nhóm | Nguồn derive | Lý do giữ |
|---|---|---|
| `chat.chat_conversation.last_message_text/at` + 2 unread counters | `chat_message` | Domain method sync in-code (`ChatConversation:54-59`), hot list query |
| `review.review.helpful_count` | `review_helpful` | Sync +1/`GREATEST(-1,0)` (`ReviewRepository:86,90`), readers sort |
| `orders.subtotal/total` + `order_item.line_total` | SUM(items) | Hóa đơn bất biến, chuẩn ngành. (Optional: CHECK constraint `total = subtotal + shipping_fee`) |
| `shop.seller_settlement.net_amount` | `gross - platform_fee` | Financial doc. (Optional: CHECK constraint) |
| `product_embedding.product_id` | `product_image.product_id` | ANN hot path tránh join thêm |
| `product_embedding.upload_id` | `product_image.upload_id` | **Optimistic-lock guard** của embed-worker (`db.test.ts:63` — chống ABA khi ảnh đổi) |
| Snapshot: `order_item.product_name/sku/unit_price`, `cart_item.price_at_added`, `review.variant_label/buyer_display_name`, `qna.*.author_display_name/verified_buyer` | — | Ghi thời điểm write, KHÔNG derive ngược được (nguồn thay đổi theo thời gian) |
| `orders.orders.status` | `order_status_history.to_status` mới nhất | **User chốt 2026-12-10** — ~39 chỗ SQL filter trên bảng nóng; derive sẽ thay 1 cột bằng subquery-per-row ở mọi query (search/cart/monitoring/scheduler) |
| `catalog.product_variant.shop_id` | `product.shop_id` | **User chốt 2026-12-10** — hot path cart/order/search; composite FK `(shop_id, id)` đã chặn drift |
| `catalog.product.status` + `violation_type` + `status_reason` | `product_moderation_history` | **User chốt 2026-12-10** — 14 chỗ SQL filter + BM25 + image search; coverage history đã vá đủ (V64) nên cột không còn stale |

`auth.*` (GoTrue) và `pgmq.*` — third-party, out of scope.

---

## Quyết định user 2026-12-10

- **Nhóm B (cột chết: rating×2, view_count, updated_by×5, wishlist updated_at) GIỮ NGUYÊN** —
  không drop, không đụng nghiệp vụ. Chỉ xoá field **derivable bằng quan hệ** (nhóm A),
  theo mẫu V57: API/flow giữ nguyên, chỉ đổi nguồn giá trị sang derive lúc đọc.
- Đợt "dead columns" đã làm dở bị rollback toàn bộ (22 file source + test + migration V60 cũ).

## Tiến độ 2026-12-10 (buổi sau)

- ✅ **V60 xong, commit `f7f503a`**: drop `qna.product_question.shop_id` + FK rời + composite FK
  `(shop_id, product_id)` + 2 index đầu `shop_id`. Composite FK cũ là neo DUY NHẤT của
  `product_id` (V47 không có FK rời) → V60 dựng lại FK riêng
  `product_id → catalog.product(id) ON DELETE CASCADE` ngay sau DROP COLUMN (đặt sau để giải
  phóng tên constraint), giữ hành vi xoá product cuốn question. Seller QNA derive qua JOIN
  `catalog.product` (`SellerQuestionRow.shopId`, `findShopIdByQuestionId`); pin test
  `DbProductQuestionShopIdSchemaTest` (test riêng pin FK mới: đúng bảng, đúng CASCADE).
- ✅ **V61 xong, commit `89ecfc0`**: drop `orders.orders.confirmed_at/shipped_at/delivered_at/cancelled_at`.
  Derive từ `order_status_history` (`OrderHistoryQueryRepository.milestonesFor/Of` — constant
  `EMPTY` dùng chung, CTE `milestones` trong stats SQL, lateral `sh` trong monitoring, scheduler
  query dùng EXISTS). `status`, `received_at`, bộ `cancel_*` GIỮ. Pin test
  `DbOrderMilestoneColumnsSchemaTest` + integration test milestone (confirm → `confirmedAt`,
  cancel → `cancelledAt` đều bằng `created_at` dòng history). Lưu ý: test seed mốc giờ ghi
  `order_status_history` thay vì UPDATE cột (đã đổi 4 chỗ).

## Tiến độ 2026-12-10 (buổi cuối — hết queue derivable)

- ✅ **V63 + V65a xong, commit `ebf2bb5`** (gộp vào file `V57__drop_dead_columns.sql` theo rule
  "migration ngắn thì sửa thẳng file cũ"): drop `user_profile.status`/`status_reason` +
  `shop.approved_at`/`submitted_at`. `UserCurrentStatusRepository` mới (fragment
  `CURRENT_STATUS_SQL`/`CURRENT_REASON_SQL` + `findCurrent`); guard lock/unlock chuyển từ
  entity xuống `UserService` (validation qua `findCurrent`, 3 test guard port theo);
  `ShopCurrentStatusRepository` thêm `APPROVED_AT_SQL`/`SUBMITTED_AT_SQL` (fallback
  `s.created_at`), FIFO hàng đợi admin sort theo biểu thức derive. Pin test
  `DbUserShopDerivableColumnsSchemaTest`.
- ✅ **V65b xong, commit `058482f`** (file `V58__drop_transitive_fk_columns.sql`): drop
  `return_request.shop_id`/`buyer_id` (derive qua JOIN `orders.orders` — order_id FK RESTRICT
  nên order luôn tồn tại; 3 derived query của repo đổi sang `@Query` JOIN; service load order
  1 lần dùng chung permission/audit/notification/response), `stock_movement.shop_id` (derive
  qua `product_variant.shop_id` — nhóm C được giữ), `product_audit_log.shop_id` (derive qua
  `product.shop_id`). 2 reader chết xoá thẳng (`StockMovementRepository.findByShopId`,
  `ProductAuditLogRepository.findByShopIdOrderByCreatedAtDesc` — audit ban đầu đếm reader
  audit-log sai, `listProductAuditLogs` của admin có đọc). Pin test
  `DbTransitiveFkColumnsSchemaTest` (ghim cả FK RESTRICT của `return_request.order_id`).
- ✅ **V64 (phần coverage) xong, commit `eb767c7`** (file `V64__product_moderation_history_backfill.sql`):
  5 path đổi `product.status` trước đây không ghi history (create, seller toggle, soft delete,
  bulk toggle, bulk delete) đều ghi dòng `product_moderation_history`; migration backfill 1
  dòng anchor cho sản phẩm chưa có dòng nào. **3 cột `status`/`status_reason`/`violation_type`
  GIỮ** theo quyết định hiệu năng (14 chỗ SQL filter + BM25/image search) — không drop.
- ⚠️ DB live (`backend-postgres-1`) chưa apply V57 (bổ sung)/V58/V64 — flyway tự migrate khi
  chạy app/testcontainers lần tới; dump schema trong `/tmp/opencode/schema-*.txt` đã cũ.
- Full suite xanh sau cả 3 commit (1151 tests). Working tree chỉ còn WIP user + `docs/data.md`
  (edit nhưng KHÔNG commit).

### Theo dõi hiệu năng (nhắc lại khi bảng to)

- V61 kéo mất partial index `idx_orders_delivered_unreceived` (V35, trên `delivered_at`);
  hiện scheduler quét theo `idx_orders_status_created` vẫn ổn. Bảng `orders` lớn dần thì
  EXPLAIN lại job auto-complete, cân nhắc partial index trên `order_status_history`
  (ví dụ `(order_id) WHERE to_status = 'DELIVERED'`).
- Lateral `sh` (mốc SHIPPING) trong `OrderMonitoringQueryRepository` chạy ở cả
  search/count/summary — chấp nhận được ở scale hiện tại, EXPLAIN lại khi giám sát chậm.

## Queue đề xuất (thứ tự user quyết)

| # | Nội dung | Độ lớn | Ghi chú |
|---|---|---|---|
| V60 | `product_question.shop_id` | nhỏ | ✅ xong `f7f503a` |
| V61 | `orders.status` + 4 `*_at` | lớn | ✅ xong `89ecfc0` — `status` sau đó được user chuyển sang nhóm C (giữ vì hiệu năng) |
| V62 | ~~Cột chết đợt 1: B1-B5~~ | — | **STALE — xoá khỏi queue**: user quyết nhóm B GIỮ NGUYÊN (2026-12-10) |
| V63 | `user_profile.status` + `status_reason` (A3) | vừa | ✅ xong `ebf2bb5` (gộp vào file V57) |
| V64 | `product.status` + `status_reason` + `violation_type` (A4, 2 bước) | vừa-lớn | ✅ xong `eb767c7` — chỉ bước (1) coverage + backfill; bước (2) drop bị user bãi bỏ (giữ cột vì hiệu năng) |
| V65 | `shop.approved_at` + `submitted_at` + transitive-FK (A5-A7, trừ product_variant) | vừa | ✅ xong `ebf2bb5` (A5+A6) + `058482f` (A7) |
| ? | `product_variant.shop_id` | lớn | **User chốt GIỮ** → nhóm C, không làm |

**Hết queue derivable.** Việc còn treo: push nhánh (7+3 commit unpushed, chờ user).
