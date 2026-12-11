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
-- Backfill trước khi drop: shop tạo trước V6 chưa có dòng history nào → dựng lại trail từ
-- snapshot còn sót trên bảng shop, dùng timestamp THẬT của từng mốc (submitted_at/approved_at/
-- approved_by) thay vì stamp updated_at — "lần cuối đụng vào row" là một thời điểm khác thời
-- điểm sự kiện, mà cột bị drop ngay sau đó nên sai một lần là mất vĩnh viễn:
--   * dòng 1 PENDING (mọi shop): created_at = COALESCE(submitted_at, created_at) —
--     submitted_at là "lần nộp gần nhất" (V6 backfill = created_at cho shop cũ hơn V6).
--   * dòng 2 APPROVED (shop từng được duyệt): created_at = approved_at, changed_by = approved_by.
--     COALESCE(approved_at, updated_at) chỉ cho shop APPROVED lạ không có approved_at.
--   * dòng 3 trạng thái cuối REJECTED/SUSPENDED: không có cột thời điểm riêng (chưa từng có
--     rejected_at/suspended_at) → updated_at là best-effort.
--   GREATEST(...) chỉ là bảo hiểm thứ tự cho data lạ (approved_at < submitted_at...): data
--   sane thì GREATEST trả về đúng timestamp thật.
-- reason NULL thay bằng '' để khớp NULLIF(reason, '') của đường derive.
ALTER TABLE catalog.product DROP COLUMN created_by;

INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, changed_by, reason, created_at)
SELECT gen_random_uuid(), s.id, NULL, 'PENDING', NULL, '', COALESCE(s.submitted_at, s.created_at)
FROM shop.shop s
WHERE NOT EXISTS (
    SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id
)
UNION ALL
SELECT gen_random_uuid(), s.id, 'PENDING', 'APPROVED', s.approved_by, '',
       GREATEST(COALESCE(s.approved_at, s.updated_at), COALESCE(s.submitted_at, s.created_at))
FROM shop.shop s
WHERE (s.approved_at IS NOT NULL OR s.status = 'APPROVED')
  AND NOT EXISTS (
    SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id
)
UNION ALL
SELECT gen_random_uuid(), s.id,
       CASE WHEN s.approved_at IS NOT NULL THEN 'APPROVED' ELSE 'PENDING' END,
       s.status, NULL, COALESCE(s.status_reason, ''),
       GREATEST(s.updated_at, COALESCE(s.approved_at, s.updated_at), COALESCE(s.submitted_at, s.created_at))
FROM shop.shop s
WHERE s.status IN ('REJECTED', 'SUSPENDED')
  AND NOT EXISTS (
    SELECT 1 FROM shop.shop_status_history h WHERE h.shop_id = s.id
);

ALTER TABLE shop.shop DROP COLUMN approved_by;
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
--    Backfill ở trên đã giữ nguyên giá trị này cho shop legacy trước khi drop.
--
-- 6) shop.submitted_at (V6): register và resubmit đều ghi dòng to_status = 'PENDING' qua
--    transition() → derive = created_at của dòng PENDING mới nhất, fallback created_at của shop
--    cho shop cũ trước V6. Hàng đợi admin xếp FIFO theo biểu thức derive này.
ALTER TABLE identity.user_profile DROP COLUMN status;
ALTER TABLE identity.user_profile DROP COLUMN status_reason;

ALTER TABLE shop.shop DROP COLUMN approved_at;
ALTER TABLE shop.shop DROP COLUMN submitted_at;
