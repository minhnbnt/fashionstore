# DB findings & quyết định — 2026-12-06

Ba finding rà được khi đối chiếu migration với code (mục 3 từ lần rà index riêng). Finding 1 và 3 đã vá (V55, V56), finding 2 mới ghi chú/quyết định.

## 1. `cart.buyer_id` thiếu FK sang `user_profile`

Trạng thái: ✅ Đã vá — `V55__cart_buyer_fk.sql` + ghim ở `DbAuditYellowSchemaTest` (`cartBuyerForeignKeyExists`, `cartRejectsUnknownBuyer`).

### Finding

`src/main/resources/db/migration/V4__cart.sql:3` tạo cột:

```sql
buyer_id UUID NOT NULL UNIQUE,
```

Chỉ có `UNIQUE` (mỗi buyer đúng 1 giỏ), **không có `REFERENCES user_profile (id)`**.

Đã rà các migration sau: `V23`, `V50` chỉ đụng `cart_item` (V50 thêm FK `variant_id → product_variant`); không migration nào thêm FK cho `cart.buyer_id`. `docs/issues/db-schema-audit-2026-12-05.md` mục 9 liệt kê FK thiếu cũng bỏ sót cột này.

So sánh: `wishlist_item.buyer_id` (V10), `address.user_id` (V5), `return_request.buyer_id` (V8, V53) đều đã có FK — riêng giỏ thì không.

### Hệ quả

- UUID bất kỳ nhét vào `cart.buyer_id` được; DB không ép buyer tồn tại.
- Xoá `user_profile` để lại row `cart` mồ côi (và `cart_item` theo đó, dù `cart_item.cart_id` có `ON DELETE CASCADE` nhưng cascade từ `cart` sẽ không bao giờ chạy vì không có hàng cha bị xoá).

### Fix đề xuất

Migration `V55+`, tên bảng phải schema-qualified theo luật V54:

```sql
DELETE FROM cart.cart c
WHERE NOT EXISTS (SELECT 1 FROM identity.user_profile u WHERE u.id = c.buyer_id);

ALTER TABLE cart.cart
    ADD CONSTRAINT fk_cart_buyer
    FOREIGN KEY (buyer_id) REFERENCES identity.user_profile (id) ON DELETE CASCADE;
```

Chọn `CASCADE` vì giỏ là dữ liệu tạm, cùng nhánh `wishlist`/`address` — không phải sổ sách tiền/chứng cứ nên không dùng `RESTRICT` như V53.

Sau khi thêm, cân nhắc đưa vào `DbAuditOnDeleteSchemaTest` để ghim policy.

## 2. Bỏ `shop.approved_by` — ✅ Quyết định: bỏ

Trạng thái: ⬜ Chưa thực hiện.

### Finding

`V1__marketplace.sql:23` khai báo `approved_by UUID REFERENCES user_profile (id)`. Cột này chỉ xuất hiện 5 chỗ trong repo: khai báo migration + 4 chỗ trong `model/Shop.java` (field dòng 38, param `@PersistenceCreator` dòng 113, gán dòng 152, gán trong `approve()` dòng 263).

**Write-only**: không DTO nào trả ra — `AdminShopResponse` chỉ có `approvedAt` (dòng 57), không có `approvedBy`; grep `approvedBy` trong `src/test` cũng trống. Không ai đọc lại cột này.

### Lý do bỏ

- Chức năng "ai duyệt" đã lưu đúng chỗ: `shop_status_history.changed_by` (V6:30) ghi **mọi** transition qua `ShopService.transition` (dòng 390–397), kèm `reason`, `created_at`; `ShopAdminQueryRepository:97-110` đã join `user_profile` để hiện email người thao tác. `approved_by` chỉ là bản copy chết của cái đó.
- `reinstate()` (`Shop.java:311-318`) set lại `APPROVED` nhưng **không reset** `approvedBy`/`approvedAt` → sau mở khóa, cột nói dối là admin cũ duyệt.
- FK `REFERENCES user_profile(id)` không có `ON DELETE` → mặc định NO ACTION, có thể cản xoá profile; trong khi bảng history dùng `SET NULL` (V6:30) đúng policy actor ref.

### Giữ lại

`approved_at` — có đọc thật (`ShopAdminQueryRepository:53,223`, `AdminShopResponse:57`).

Nếu sau này cần biết ai duyệt, query history là đủ:

```sql
SELECT changed_by FROM shop.shop_status_history
WHERE shop_id = :id AND to_status = 'APPROVED'
ORDER BY created_at DESC LIMIT 1;
```

### Việc cần làm khi triển khai

- Migration `V55+`: `ALTER TABLE shop.shop DROP COLUMN approved_by;` (schema-qualified theo V54).
- `model/Shop.java`: bỏ field `approvedBy`, param constructor, lệnh gán, và dòng `approvedBy = adminId;` trong `approve()`.
- Test: không có chỗ nào reference — grep `approvedBy`/`approved_by` trong `src/test` trống.

## 3. Rà index: 1 index thiếu cho `review.buyer_id`, 7 index bị bao trọn prefix

Trạng thái: ✅ Đã vá — `V56__db_index_cleanup.sql`, ghim ở `DbIndexCleanupSchemaTest`.

### Finding a — `review.buyer_id` không có index dẫn đầu

`ReviewRepository.findByBuyerIdOrderByUpdatedAtDescCreatedAtDesc` ("đánh giá của tôi", `ReviewService:291`) lọc theo `buyer_id`, nhưng trên `review` không index nào dẫn đầu bằng `buyer_id`: `uq_review_one_per_buyer (product_id, buyer_id)` (V7) dẫn bằng `product_id` và đã bị V36 drop; `idx_review_helpful_user` là của `review_helpful`. Query phải seq scan.

Fix: `CREATE INDEX idx_review_buyer ON review.review (buyer_id, updated_at DESC, created_at DESC);`

### Finding b — 7 index bị bao trọn prefix (luật drop trùng của V31/V50)

| Index thừa | Bị bao trọn bởi |
|---|---|
| `idx_review_product` (V7:15) | `idx_review_product_created` (V36) |
| `idx_shop_audit_shop` (V8:207) | `idx_shop_audit_shop_created` (V28) |
| `idx_cart_item_cart` (V4:16) | `uq_cart_item_cart_variant` (V49) |
| `idx_wishlist_buyer` (V10:10) | `uq_wishlist_one_per_product` (V10) |
| `idx_variant_product` (V1:87) | index ngầm `UNIQUE (product_id, size, color)` (V1:84) |
| `idx_chat_conversation_shop` (V8:140) | index ngầm `UNIQUE (shop_id, buyer_id)` (V8:138) |
| `idx_shop_role_shop` (V8:175) | `uq_shop_role_shop_id` (V50 thêm làm FK target mà quên drop) |

Cả 7 drop trong V56; index bao trọn giữ nguyên, ghim "người thay thế phải còn" ở test.

### Giữ lại (cân nhắc rồi quyết định không đụng)

- `idx_notification_unread` (V30, partial `WHERE read_at IS NULL`) — về logic bị `idx_notification_user` (V28) phủ nhưng partial nhỏ hơn hẳn và path badge chưa đọc là nóng nhất.
- `idx_review_created_at` (V45, `created_at DESC` toàn bảng) — chưa thấy query nào dùng; chờ `pg_stat_user_indexes.idx_scan = 0` trên môi trường chạy thật rồi hẵng drop.
- ~15 cột FK `*_upload_id` (V38–V44, V46) chưa có index — chỉ đe dọa consumer GC upload (TODO ở `docs/data.md` mục S3): xoá row `upload` sẽ seq scan bảng tham chiếu. Index cho các cột này làm cùng change GC, không vá vội ở đây.
