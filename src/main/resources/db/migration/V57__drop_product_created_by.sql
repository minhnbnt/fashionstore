-- product.created_by (V1) là dữ liệu ghi rồi chết: CatalogService gán userId khi tạo,
-- nhưng không có DTO/query/API nào đọc. Xoá cột + FK vô dụng.
-- Xem docs/superpowers/specs/2026-12-09-drop-product-created-by-design.md.
ALTER TABLE catalog.product DROP COLUMN created_by;
