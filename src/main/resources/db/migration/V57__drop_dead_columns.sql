-- Dọn các cột "ghi rồi chết" về một migration duy nhất:
--
-- 1) catalog.product.created_by (V1): CatalogService gán userId khi tạo nhưng không có
--    DTO/query/API nào đọc. Xoá cột.
--    Xem docs/superpowers/specs/2026-12-09-drop-product-created-by-design.md.
--
-- 2) shop.approved_by (V1): Shop.approve(adminId) gán nhưng không có DTO/query/API nào đọc;
--    "ai duyệt" đã được lưu ở shop_status_history (transition() lưu actorId). Xoá cột.
--    Xem docs/superpowers/specs/2026-12-09-drop-shop-approved-by-design.md.
--
-- 3) shop.status / shop.status_reason (V1): "trạng thái hiện tại" lưu trùng với dòng mới nhất
--    của shop_status_history (V6): mọi đường ghi đều qua transition()/register() kèm dòng
--    history. Về một nguồn chân lý duy nhất: trạng thái hiện tại = dòng mới nhất của history
--    (ORDER BY created_at DESC, id DESC). Xem
--    docs/superpowers/specs/2026-12-09-drop-shop-status-columns-design.md.
--
-- Backfill trước khi drop: shop tạo trước V6 chưa có dòng history nào → tổng hợp 1 dòng từ
-- trạng thái hiện tại (status NOT NULL DEFAULT 'PENDING' nên không có NULL; reason NULL thay
-- bằng '' để khớp NULLIF(reason, '') của đường derive).
ALTER TABLE catalog.product DROP COLUMN created_by;

ALTER TABLE shop.shop DROP COLUMN approved_by;

INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, changed_by, reason, created_at)
SELECT gen_random_uuid(), s.id, NULL, s.status, NULL, COALESCE(s.status_reason, ''), s.updated_at
FROM shop.shop s
WHERE NOT EXISTS (
    SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id
);

ALTER TABLE shop.shop DROP COLUMN status;
ALTER TABLE shop.shop DROP COLUMN status_reason;

-- === Phần bổ sung (cùng đợt rà 2026-12-10) ===
--
-- 4) identity.user_profile.status / status_reason (V1): cùng bệnh shop.status — lock()/unlock()
--    đều ghi user_status_history (V6), register không ghi → derive rule: không có dòng = ACTIVE,
--    có dòng = to_status mới nhất (ORDER BY created_at DESC, id DESC); status_reason =
--    NULLIF(latest.reason, ''). Không cần backfill.
--
-- 5) shop.approved_at (V1): markApproved() set cùng transaction với dòng history
--    to_status = 'APPROVED' do transition() ghi → derive = created_at của dòng APPROVED mới nhất.
--
-- 6) shop.submitted_at (V6): register và resubmit đều ghi dòng to_status = 'PENDING' qua
--    transition() → derive = created_at của dòng PENDING mới nhất, fallback created_at của shop
--    cho shop cũ trước V6. Hàng đợi admin xếp FIFO theo biểu thức derive này.
ALTER TABLE identity.user_profile DROP COLUMN status;
ALTER TABLE identity.user_profile DROP COLUMN status_reason;

ALTER TABLE shop.shop DROP COLUMN approved_at;
ALTER TABLE shop.shop DROP COLUMN submitted_at;
