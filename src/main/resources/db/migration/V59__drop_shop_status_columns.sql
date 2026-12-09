-- shop.status / shop.status_reason (V1) là "trạng thái hiện tại" lưu trùng với dòng mới nhất
-- của shop_status_history (V6): mọi đường ghi đều qua transition()/register() kèm dòng history.
-- Về một nguồn chân lý duy nhất: trạng thái hiện tại = dòng mới nhất của history
-- (ORDER BY created_at DESC, id DESC). Xem docs/superpowers/specs/2026-12-09-drop-shop-status-columns-design.md.

-- Backfill: shop tạo trước V6 chưa có dòng history nào → tổng hợp 1 dòng từ trạng thái hiện tại
-- (status NOT NULL DEFAULT 'PENDING' nên không có NULL; reason NULL thay bằng '' để khớp
-- NULLIF(reason, '') của đường derive).
INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, changed_by, reason, created_at)
SELECT gen_random_uuid(), s.id, NULL, s.status, NULL, COALESCE(s.status_reason, ''), s.updated_at
FROM shop.shop s
WHERE NOT EXISTS (
    SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id
);

ALTER TABLE shop.shop DROP COLUMN status;
ALTER TABLE shop.shop DROP COLUMN status_reason;
