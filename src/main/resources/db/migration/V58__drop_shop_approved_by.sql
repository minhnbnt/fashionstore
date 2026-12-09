-- shop.approved_by (V1) là dữ liệu ghi rồi chết: Shop.approve(adminId) gán nhưng không có
-- DTO/query/API nào đọc; "ai duyệt" đã được lưu ở shop_status_history (transition() lưu actorId).
-- Xem docs/superpowers/specs/2026-12-09-drop-shop-approved-by-design.md.
ALTER TABLE shop.shop DROP COLUMN approved_by;
