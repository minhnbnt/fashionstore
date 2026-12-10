-- V58 — drop 4 cột transitive-FK: giá trị lặp lại của bảng cha, join 1 nhịp là có lại.
-- Không cần backfill (derive lúc đọc, cùng pattern V57/V60/V61).

-- 1) orders.return_request.shop_id / buyer_id: trùng orders.orders qua order_id.
--    order_id FK RESTRICT (policy V53: chứng cứ đổi trả không bị cuốn theo cha) nên
--    order luôn tồn tại khi return còn → derive tuyệt đối an toàn.
--    Reader: ReturnRequestRepository (3 derived query đổi sang JOIN orders.orders),
--    ReturnRequestService (permission/audit/notification/response lấy từ order).
DROP INDEX IF EXISTS idx_return_request_shop;
DROP INDEX IF EXISTS idx_return_request_buyer;
ALTER TABLE orders.return_request DROP COLUMN shop_id;
ALTER TABLE orders.return_request DROP COLUMN buyer_id;

-- 2) catalog.stock_movement.shop_id: trùng product_variant.shop_id (cột nhóm C được giữ
--    vì hot path cart/order/search) qua variant_id, FK variant CASCADE nên luôn tồn tại.
--    Reader duy nhất đã chết (StockMovementRepository.findByShopId, 0 caller) → xoá method.
DROP INDEX IF EXISTS idx_stock_movement_shop;
ALTER TABLE catalog.stock_movement DROP COLUMN shop_id;

-- 3) catalog.product_audit_log.shop_id: write-only (0 reader), trùng product.shop_id
--    qua product_id (log CASCADE theo product).
DROP INDEX IF EXISTS idx_product_audit_shop;
ALTER TABLE catalog.product_audit_log DROP COLUMN shop_id;
