-- V64 — backfill anchor cho catalog.product_moderation_history.
--
-- Bối cảnh: trước V64 chỉ 4 path admin (ban/restore/approve/reject) ghi history; 5 path
-- (create, seller toggle, soft delete, bulk toggle, bulk delete) bị hở. Code đã vá ghi đầy đủ
-- từ giờ; migration này tạo 1 dòng anchor (from_status = to_status = trạng thái hiện tại)
-- cho các sản phẩm chưa có dòng nào, để trail của mọi sản phẩm đều có mốc khởi đầu.
--
-- Cột product.status được GIỮ (hot path: 14 chỗ SQL filter + BM25/image search) — history là
-- audit trail song song, không derive.

INSERT INTO catalog.product_moderation_history (id, product_id, from_status, to_status, violation_type, changed_by, reason, created_at)
SELECT gen_random_uuid(), p.id, p.status, p.status, NULL, NULL, 'Backfill: status snapshot before V64 coverage', p.created_at
FROM catalog.product p
WHERE NOT EXISTS (
    SELECT 1 FROM catalog.product_moderation_history h WHERE h.product_id = p.id
);
