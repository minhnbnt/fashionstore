-- Audit mục 5 / RBAC enforce (design seller-staff-management 2026-10-24 §3.2):
-- cập nhật chi tiết shop (tên, mô tả, logo, banner) chuyển từ check coarse OWNER/STAFF
-- sang permission SHOP_WRITE. Role hệ thống "Quản lý (Manager)" được cấp quyền này;
-- code Java initDefaultRoles cấp cho shop mới, migration này cấp cho shop đã tồn tại.
-- Idempotent: chỉ append khi chưa có.
UPDATE shop_role SET permissions = array_append(permissions, 'SHOP_WRITE')
WHERE is_system = TRUE AND name = 'Quản lý (Manager)'
  AND NOT ('SHOP_WRITE' = ANY(permissions));
