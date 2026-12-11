-- V67__product_garment_images.sql
-- Cho phép người bán tải lên nhiều ảnh Garment cho một sản phẩm (Virtual Try-On).
-- Cột upload_id tham chiếu bảng upload (không ON DELETE CASCADE) theo thiết kế D6
-- để consumer upload_gc không xóa nhầm file S3 đang gắn với sản phẩm.
-- (Đánh số V67 + qualify schema catalog/upload theo V54 domain schemas;
--  bản gốc trong PR #46 dùng V51 chưa qualify và đã trùng với V51 trên master.)

CREATE TABLE catalog.product_garment (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES catalog.product (id) ON DELETE CASCADE,
    upload_id UUID NOT NULL REFERENCES upload.upload (id),
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_product_garment_product_sort
    ON catalog.product_garment (product_id, sort_order ASC);

-- Backfill dữ liệu garment_upload_id hiện có trên bảng product sang product_garment
INSERT INTO catalog.product_garment (id, product_id, upload_id, sort_order, created_at)
SELECT gen_random_uuid(), id, garment_upload_id, 0, updated_at
FROM catalog.product
WHERE garment_upload_id IS NOT NULL;
