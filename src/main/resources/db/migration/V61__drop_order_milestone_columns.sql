-- V61 — drop 4 mốc thời gian chuyển trạng thái trên orders.orders (rà 2026-12-10,
-- docs/issues/db-derivable-audit-2026-12-10.md).
--
-- confirmed_at / shipped_at / delivered_at / cancelled_at là copy của created_at
-- trên dòng order_status_history tương ứng (to_status = CONFIRMED / SHIPPING /
-- DELIVERED / CANCELLED). Mọi điểm chuyển trạng thái — checkout, confirm, ship,
-- deliver, cancel buyer/seller/admin/system, auto-complete — đều ghi history trong
-- cùng transaction, nên history là nguồn chân lý đủ và không cần backfill.
--
-- GIỮ: status (derive ở bước sau), received_at (buyer xác nhận nhận hàng — event
-- riêng, không có dòng history tương ứng), cancel_reason/cancel_note/cancelled_by
-- (cancel không ghi nội dung này vào history; cancelled_by là enum actor).
ALTER TABLE orders.orders DROP COLUMN confirmed_at;
ALTER TABLE orders.orders DROP COLUMN shipped_at;
ALTER TABLE orders.orders DROP COLUMN delivered_at;
ALTER TABLE orders.orders DROP COLUMN cancelled_at;
