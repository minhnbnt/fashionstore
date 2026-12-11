-- V68__upload_owner.sql
-- Gắn owner cho upload tạo qua presign (subject từ JWT) để các upload riêng tư
-- (giấy tờ eKYC dưới prefix kyc/) không bị người khác gắn vào hồ sơ của họ rồi
-- đọc qua presigned URL. Hàng cũ/seeder/importer có owner_id NULL được giữ lại
-- tương thích ngược (grandfather) — kiểm tra owner chỉ áp khi owner_id khác NULL.

ALTER TABLE upload.upload ADD COLUMN IF NOT EXISTS owner_id UUID;
