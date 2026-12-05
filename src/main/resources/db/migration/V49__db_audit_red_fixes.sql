-- V49__db_audit_red_fixes.sql
-- Audit 2026-12-05 (docs/issues/db-schema-audit-2026-12-05.md), các mục đỏ:
-- 1. cart_item unique (cart_id, variant_id): race addItem không sinh được dòng trùng
--    — trước đây dòng trùng làm checkout nổ UNIQUE (order_id, variant_id) của order_item.
-- 2. seller_settlement unique (order_id): race job auto-complete + xác nhận tay
--    không nhân đôi settlement (bảng tiền, doanh thu không bị cộng hai lần).

-- Gộp dòng trùng (nếu còn) vào dòng cũ nhất rồi xoá phần còn lại, trước khi thêm unique.
UPDATE cart_item dst
SET quantity = dst.quantity + src.quantity
FROM cart_item src
WHERE dst.cart_id = src.cart_id
  AND dst.variant_id = src.variant_id
  AND (dst.created_at, dst.id) < (src.created_at, src.id);

DELETE FROM cart_item src
USING cart_item dst
WHERE src.cart_id = dst.cart_id
  AND src.variant_id = dst.variant_id
  AND (src.created_at, src.id) > (dst.created_at, dst.id);

CREATE UNIQUE INDEX uq_cart_item_cart_variant ON cart_item (cart_id, variant_id);

-- Settlement trùng order (nếu có trong dev data): giữ bản mới nhất.
DELETE FROM seller_settlement a
USING seller_settlement b
WHERE a.order_id = b.order_id
  AND (a.created_at, a.id) < (b.created_at, b.id);

ALTER TABLE seller_settlement
    ADD CONSTRAINT uq_seller_settlement_order UNIQUE (order_id);
