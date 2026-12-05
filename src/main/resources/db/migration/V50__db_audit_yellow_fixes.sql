-- V50__db_audit_yellow_fixes.sql
-- Audit 2026-12-05 (docs/issues/db-schema-audit-2026-12-05.md), các mục vàng 3, 4, 8b, 9 và mục 6.

-- Mục 3: cart_item.variant_id phải có FK — variant bị xoá thì dòng giỏ theo (CASCADE),
-- không còn row mồ côi buộc app phải "bỏ qua variant null" ở preview/checkout.
DELETE FROM cart_item
WHERE NOT EXISTS (SELECT 1 FROM product_variant pv WHERE pv.id = cart_item.variant_id);

ALTER TABLE cart_item
    ADD CONSTRAINT fk_cart_item_variant
    FOREIGN KEY (variant_id) REFERENCES product_variant (id) ON DELETE CASCADE;

-- Mục 4: trả lại invariant "giá gốc >= giá bán" mà V26 đã nới lỏng mất
-- (giá gốc thấp hơn giá bán làm badge giảm giá âm trên UI).
UPDATE product_variant SET compare_at_price = NULL
WHERE compare_at_price IS NOT NULL AND compare_at_price < price;

ALTER TABLE product_variant DROP CONSTRAINT product_variant_compare_at_price_check;

ALTER TABLE product_variant
    ADD CONSTRAINT product_variant_compare_at_price_check
    CHECK (compare_at_price IS NULL OR compare_at_price >= price);

-- Mục 8b: role_id của shop_member phải thuộc cùng shop — dùng đúng pattern
-- composite FK đã dùng cho product_variant/product_question ở V1/V47.
-- Dòng lệch shop (code JOIN lọc rơi ra nên chưa bao giờ lộ) đặt lại NULL trước.
UPDATE shop_member m
SET role_id = NULL
WHERE m.role_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM shop_role r WHERE r.id = m.role_id AND r.shop_id = m.shop_id
  );

ALTER TABLE shop_role ADD CONSTRAINT uq_shop_role_shop_id UNIQUE (shop_id, id);

ALTER TABLE shop_member DROP CONSTRAINT IF EXISTS shop_member_role_id_fkey;

ALTER TABLE shop_member
    ADD CONSTRAINT fk_shop_member_role
    FOREIGN KEY (shop_id, role_id) REFERENCES shop_role (shop_id, id) ON DELETE SET NULL;

-- Mục 9: các FK còn thiếu. NULL vẫn hợp lệ (guest / sự kiện hệ thống).
DELETE FROM shop_visit_log v
WHERE v.visitor_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM user_profile u WHERE u.id = v.visitor_id);

ALTER TABLE shop_visit_log
    ADD CONSTRAINT fk_shop_visit_visitor
    FOREIGN KEY (visitor_id) REFERENCES user_profile (id) ON DELETE SET NULL;

DELETE FROM order_tracking_event t
WHERE t.created_by IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM user_profile u WHERE u.id = t.created_by);

ALTER TABLE order_tracking_event
    ADD CONSTRAINT fk_order_tracking_created_by
    FOREIGN KEY (created_by) REFERENCES user_profile (id) ON DELETE SET NULL;

-- Mục 6: idx_orders_shop bị idx_orders_shop_status_created (V29) bao trọn
-- (btree quét ngược được nhau) — drop để bớt phí ghi.
DROP INDEX IF EXISTS idx_orders_shop;
