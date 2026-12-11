# Audit thiết kế database (schema + quan hệ) — 2026-12-05

Phạm vi: toàn bộ 46 file `src/main/resources/db/migration/` (V1–V48, ~4.9k dòng), đối chiếu `docs/data.md`, kèm đọc code xác minh các nghi vấn (`CartService`, `OrderService`, `RevenueService`, `SellerSettlementRepository`, `ShopAccessChecker`, `ShopMemberRepository`, `SellerRevenueController`).

Kết luận ngắn: khung xương schema tốt (UUID PK, tiền BIGINT, TIMESTAMPTZ, CHECK toán học, partial unique index, composite FK). Không có lỗi cấu trúc lớn, nhưng **chuỗi tiền settlement ↔ withdrawal đứt quan hệ** và có **2 race condition có thể prod-fired** (cart, settlement). Ưu tiên fix mục 1–4.

---

## Điểm tốt (giữ nguyên, đừng "cải thiện" lung tung)

- Tiền VND = `BIGINT`, thời gian = `TIMESTAMPTZ`, PK UUID, `order_item` snapshot (`product_name`, `variant_label`, `sku`, `unit_price`) + FK `SET NULL` — không phụ dữ liệu sống.
- CHECK toán học ngay trong DB: `orders` `total = subtotal + shipping_fee`; `order_item` `line_total = unit_price * quantity`.
- Partial unique index dùng đúng: 1 OWNER/shop (V1), 1 default variant (V1), 1 report mở/user/sản phẩm + 1 cờ hệ thống/sản phẩm (V14), 1 lời mời pending/email (V28), 1 review/đơn/sản phẩm (V36).
- Pattern composite FK ép cùng-chuỗi-cung-tứ: `product_variant` → `product (shop_id, id)`, `product_image` → `product_variant (product_id, id)` (V1), `product_question` → `product (shop_id, id)` (V47).
- Tập trung upload vào bảng `upload` + FK "vệ sĩ" không ON DELETE (V37–V44) — design rõ ràng, có docs.
- Vệ sinh index có chủ đích: V31 drop `idx_product_shop_status` bị bao trọn.
- Cardinality đúng: 1 cart/user, 1 conversation/(shop, buyer), 1 decoration/shop, `product_embedding` 1-1 `product_image` (PK = FK).

---

## Findings — cấp schema

### 1. 🔴 `cart_item` thiếu `UNIQUE (cart_id, variant_id)` → checkout nổ 500

- V4 tạo `cart_item` không có unique. `CartService.addItem` là **check-then-insert** (`findByCartIdAndVariantId` rồi save) — 2 request song song cùng variant chèn 2 dòng.
- Checkout từ giỏ đẩy **từng dòng** thành `CheckoutItemRequest` → `OrderService.checkout` tạo 2 `order_item` cùng `variant_id` trong 1 đơn → dính `UNIQUE (order_id, variant_id)` (V1) → `DataIntegrityViolationException` → khách ăn 500. (Transaction rollback nên không mất kho, chỉ lỗi trải nghiệm.)
- **Fix:** gộp dòng trùng (nếu có) rồi `CREATE UNIQUE INDEX uq_cart_item_cart_variant ON cart_item (cart_id, variant_id);` + đổi `addItem` sang upsert / bắt conflict.

### 2. 🔴 `seller_settlement` thiếu `UNIQUE (order_id)` — bảng tiền

- `RevenueService.createSettlementForOrder` cũng check-then-act (`findByOrderId` rồi save). Job auto-complete (V35) chạy song song với xác nhận tay → 2 settlement/đơn → doanh thu double-count trong `SUM(net_amount)`.
- **Fix:** `ALTER TABLE seller_settlement ADD CONSTRAINT uq_seller_settlement_order UNIQUE (order_id);`

### 3. 🟡 `cart_item.variant_id` không có FK

- Product xoá (cascade variant) → row giỏ thành mồ côi ở lại mãi; app phải "bỏ qua variant null" ở preview/checkout để vá (`CartService` có comment riêng cho case này).
- **Fix:** `FOREIGN KEY (variant_id) REFERENCES product_variant (id) ON DELETE CASCADE;`

### 4. 🟡 V26 nới lỏng sai semantics `compare_at_price`

- Ban đầu `compare_at_price > price` (giá gốc cao hơn giá bán); V26 đổi thành `compare_at_price >= 0` → cho phép giá "gốc" thấp hơn giá bán → badge giảm giá âm trên UI.
- **Fix:** `CHECK (compare_at_price IS NULL OR compare_at_price >= price)`.

### 5. 🟡 Authorization có 2 nguồn sự thật — ✅ ĐÃ XỬ LÝ (V51, PR #49)

- `shop_member.role` (OWNER/STAFF) — dùng bởi `ShopAccessChecker.requireShopRole` (16 call sites); đồng thời `shop_member.role_id → shop_role.permissions` (14 quyền, V28) — dùng bởi `permissionsOf`. Endpoint nào dùng model nào là tùy từng chỗ; STAFF gắn role "Quản lý" vẫn bị chặn ở endpoint coarse.
- ~~**Khuyến nghị:** chốt 1 mô hình (nên là permissions) hoặc viết rõ luật interplay vào `docs/`.~~
- **Đã xử lý (2026-12-05, PR #49):** đối chiếu design seller-staff-management 2026-10-24 §3.2 + rbac-fixes 2026-10-25 §2.1.4 → chốt mô hình permissions. Thêm `SHOP_WRITE` (V51 + `initDefaultRoles`), `ShopService.update` chuyển sang `requireShopPermission(SHOP_WRITE)`, 4 chỗ membership chuyển sang `requireShopMember` (mới), javadoc 3 cổng + luật ghi ở `docs/data.md` (section "Authz seller — luật phân quyền"). Behavior thay đổi duy nhất: staff không có `SHOP_WRITE` (CSKH/Kho vận/Marketing) mất quyền sửa chi tiết shop — chủ đích fail-closed.

### 6. 🟢 Vụn vặt schema — ✅ ĐÃ XỬ LÝ (V52, nhánh db-audit-cleanup)

- ~~`order_tracking_event.created_by` (V35) không có FK~~ — ✅ V50 (PR #48).
- ~~Bảng `shop` KYC rác: hai bộ cột V8/V9 chồng chéo~~ — **đính chính sau khi kiểm chứng:** 5 cột `*_key` đã bị V39 drop từ trước (thay bằng 7 cột `*_upload_id`, cả 7 đều được Java dùng — không phải rác). Sót lại duy nhất: `id_issued_date` `TEXT` → ✅ V52 đổi sang `DATE` (controller đã validate dd/MM/yyyy từ trước; format API giữ nguyên, parse/format ở biên).
- ~~`idx_orders_shop` trùng lặp~~ — ✅ V50 (PR #48).
- ~~Trigger `set_updated_at` chỉ cover 4 bảng V1~~ — ✅ V52 gắn cho mọi bảng có `updated_at` (17 bảng, gồm case thật `review.helpful_count` chạy raw SQL bị lệch `updated_at`); test invariant "mọi bảng có updated_at là có backstop" ghim vĩnh viễn.

---

## Findings — cấp quan hệ

### 7. 🔴 Chuỗi tiền `seller_settlement ↔ seller_withdrawal` đứt hoàn toàn (nặng nhất)

- `seller_withdrawal` **không có mối quan hệ nào với `seller_settlement`** — không FK, không bảng nối, không cột liên kết. Rút tiền = 1 con số `amount` trôi nổi.
- Số dư khả dụng = `SUM(net_amount WHERE status = 'RELEASED')` (`SellerSettlementRepository.sumAvailableBalance`) — nhưng **không có chỗ nào** chuyển settlement sang `WITHDRAWN`: `SellerSettlement.withdraw()` là dead code, không có endpoint/ job nào gọi.
- Hệ quả: available balance **không bao giờ giảm** → shop rút lại cùng một khoản tiền nhiều lần vẫn qua. Balance check còn là check-then-act (`createWithdrawal`: sum rồi save, không khoá gì) → race thêm một lớp nữa.
- **Fix (đủ 3 lớp):**
  1. Bảng nối ledger `withdrawal_settlement (withdrawal_id, settlement_id)` hoặc tối thiểu trong 1 transaction: insert withdrawal + `UPDATE seller_settlement SET status='WITHDRAWN' WHERE shop_id=? AND status='RELEASED' ...` và kiểm tra rowcount đủ `amount`.
  2. `UNIQUE (order_id)` trên settlement (mục 2).
  3. Lock/serialise theo shop khi rút (vd `SELECT ... FOR UPDATE` hoặc constraint-based guard).

### 8. 🟡 Mẫu composite FK làm ở V1/V47 nhưng quên áp cho các bảng sau

- **`review`**: `order_id`, `buyer_id`, `product_id` là 3 FK rời — DB không ép được buyer này là chủ đơn đó, product có thuộc đơn đó không. Review có thể "gắn" vào đơn người khác (service chặn, DB không).
  - Lưu ý: FK `(order_id, product_id) → order_item` không làm được trực tiếp vì 1 đơn có thể có nhiều variant cùng product (2 dòng `order_item` cùng product) — không có UNIQUE `(order_id, product_id)`. Làm được: `UNIQUE (id, buyer_id)` trên `orders` + FK `(order_id, buyer_id)` từ `review`; phần "product thuộc đơn" để service.
- **`shop_member.role_id → shop_role(id)`**: FK 1 cột — `role_id` có thể trỏ vào `shop_role` của **shop khác**. Code vá bằng `LEFT JOIN shop_role r ON r.id = m.role_id AND r.shop_id = m.shop_id` — lệch thì permissions rỗng, staff mất quyền **im lặng**.
  - **Fix:** `UNIQUE (shop_id, id)` trên `shop_role` + FK `(shop_id, role_id)` từ `shop_member`, `ON DELETE SET NULL`.
- Cùng kiểu, nhẹ hơn: `return_request.shop_id` không ép khớp `orders.shop_id`; `stock_movement.shop_id` không ép khớp shop của variant; `product_audit_log.shop_id` tương tự.

### 9. 🟡 Danh sách FK bị bỏ sót (rà từng cột `_id`)

| Bảng.cột | Trạng thái | Ghi chú |
|---|---|---|
| `cart_item.variant_id` | ❌ | Mục 3 |
| `shop_visit_log.visitor_id` (V29) | ❌ | `NULL` = guest hợp lý; nhưng id logged-in phải có FK — hiện UUID nào cũng nhét được |
| `order_tracking_event.created_by` (V35) | ❌ | Mục 6 |
| `user_notification.ref_id`, `stock_movement.reference_id`, `shop_member_audit.target_id` | ⚪ polymorphic | Chấp nhận được (nhiều kiểu đích); service tự kiểm |

### 10. 🟡 Chính sách `ON DELETE` bất nhất trong toàn đồ thị — ✅ ĐÃ XỬ LÝ (V53, nhánh db-audit-on-delete)

- ~~`orders.buyer_id/shop_id`: RESTRICT (mặc định)~~ — đúng, giữ nguyên.
- ~~`seller_settlement.shop_id`, `seller_withdrawal.shop_id` = `CASCADE` → xoá shop mất sổ sách tiền; `return_request.buyer_id` = `CASCADE` → mất chứng cứ đổi trả~~ — ✅ V53 đổi 6 FK (settlement×2 gồm cả `order_id`, withdrawal×1, return_request×3) sang `RESTRICT`.
- `chat_message.sender_id` = `CASCADE` — **giữ nguyên theo chốt policy**: chat thuộc nhóm "sống theo chủ".
- ~~Không có rule chung~~ — ✅ luật 4 nhánh ghi ở `docs/data.md` (tiền/chứng cứ RESTRICT; member aggregate CASCADE theo thiết kế; actor ref nullable SET NULL; FK sang upload không ON DELETE), invariant ghim ở `DbAuditOnDeleteSchemaTest`. Recipe reset demo trong `DemoSeeder` cập nhật đúng thứ tự FK-safe.
- Ghi chú có chủ đích: `product_audit_log` vẫn CASCADE theo product — product có flow xoá thật của seller; muốn RESTRICT trước hết cần soft-delete product (làm khi flow đó đổi).

### 11. 🟢 Denormalize không có guard DB (chấp nhận, nắm là được)

- `chat_conversation.seller_unread_count/buyer_unread_count` vs `chat_message.is_read` — lệch là DB không hay biết.
- `shop.rating/rating_count/follower_count`, `product.view_count` — counter cột.
- Snapshot tên (`review.buyer_display_name`, `product_question.asker_display_name`) — chủ đích, OK (PII snapshot).

---

## Docs drift (sửa `docs/data.md`)

- Ghi `V28__shop_invitations.sql` — file thật là `V28__seller_staff_management.sql`.
- Ghi `shop_member.status` CHECK `('ACTIVE','DEACTIVATED')` — thật ra V8 tạo CHECK `('PENDING','ACTIVE','DEACTIVATED')`.

## Đã biết / TODO có trong docs (nhắc lại)

- Consumer GC queue `upload_gc` chưa viết → queue tăng vô hạn (producer bắn cho **mọi** INSERT vào `upload`, kể cả media hợp lệ). Làm sớm.
- `shop_visit_log` tăng vô hạn, chưa partition/cleanup — scale hiện tại ổn.

---

## Đề xuất migration V49 (draft)

```sql
-- V49__db_audit_fixes.sql

-- 1. cart_item: gộp dòng trùng (nếu có) rồi thêm unique + FK
UPDATE cart_item a SET quantity = a.quantity + b.quantity
FROM cart_item b
WHERE a.cart_id = b.cart_id AND a.variant_id = b.variant_id AND a.created_at > b.created_at;
DELETE FROM cart_item a
USING cart_item b
WHERE a.cart_id = b.cart_id AND a.variant_id = b.variant_id AND a.created_at > b.created_at;
CREATE UNIQUE INDEX uq_cart_item_cart_variant ON cart_item (cart_id, variant_id);
ALTER TABLE cart_item
    ADD CONSTRAINT fk_cart_item_variant
    FOREIGN KEY (variant_id) REFERENCES product_variant (id) ON DELETE CASCADE;

-- 2. settlement: 1 đơn 1 settlement
ALTER TABLE seller_settlement
    ADD CONSTRAINT uq_seller_settlement_order UNIQUE (order_id);

-- 4. trả lại semantics compare_at_price
ALTER TABLE product_variant DROP CONSTRAINT product_variant_compare_at_price_check;
ALTER TABLE product_variant ADD CONSTRAINT product_variant_compare_at_price_check
    CHECK (compare_at_price IS NULL OR compare_at_price >= price);

-- 8b. role_id cùng shop
ALTER TABLE shop_role ADD CONSTRAINT uq_shop_role_shop_id UNIQUE (shop_id, id);
ALTER TABLE shop_member DROP CONSTRAINT shop_member_role_id_fkey;
ALTER TABLE shop_member
    ADD CONSTRAINT fk_shop_member_role
    FOREIGN KEY (shop_id, role_id) REFERENCES shop_role (shop_id, id) ON DELETE SET NULL;

-- 9. FK còn thiếu
ALTER TABLE shop_visit_log
    ADD CONSTRAINT fk_shop_visit_visitor
    FOREIGN KEY (visitor_id) REFERENCES user_profile (id) ON DELETE SET NULL;
ALTER TABLE order_tracking_event
    ADD CONSTRAINT fk_order_tracking_created_by
    FOREIGN KEY (created_by) REFERENCES user_profile (id) ON DELETE SET NULL;

-- 6. drop index trùng
DROP INDEX IF EXISTS idx_orders_shop;
```

Code đi kèm (không thuộc migration):

- `CartService.addItem`: đổi sang merge/update khi đã có dòng (hoặc bắt `DataIntegrityViolationException`).
- `RevenueService`: rút tiền trong 1 transaction — insert withdrawal + chuyển settlement `RELEASED → WITHDRAWN` đủ `amount`, kiểm tra rowcount; xem xét bảng nối ledger nếu cần truy vết từng khoản.
- `review` composite FK `(order_id, buyer_id)`: cần `UNIQUE (id, buyer_id)` trên `orders` — làm change riêng nếu muốn.

## Thứ tự ưu tiên đề xuất

1. Mục 7 (ledger rút tiền) + mục 2 — tiền. — ✅ V49, PR #48 (đã merge 2026-12-05)
2. Mục 1 (cart unique) — UX/độ tin cậy checkout. — ✅ V49, PR #48 (đã merge 2026-12-05)
3. Mục 3, 4, 8b, 9, 6 — một đợt V49. — ✅ thành V50, PR #48 (đã merge 2026-12-05)
4. Mục 5 (authz 1 nguồn sự thật) — ✅ V51, PR #49 (đã merge 2026-12-05); mục 10 (ON DELETE policy) — ✅ V53 (nhánh db-audit-on-delete).
5. Docs drift — sửa `docs/data.md` lúc rảnh. — ✅ V52: bổ sung V8/V9 + V51/V52 vào "Schema đã chốt", sửa tên file V28 + CHECK `shop_member.status` (thêm `PENDING`).

**Kết luận: toàn bộ 11 mục đã xử lý xong (2026-12-05).**
