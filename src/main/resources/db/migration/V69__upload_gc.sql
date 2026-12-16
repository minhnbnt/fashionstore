-- V69__upload_gc.sql
-- Hàm consumer GC + producer thứ hai cho queue upload_gc:
-- - upload_is_referenced: consumer GC phía Node (apps/upload-gc-worker) hỏi hàm này
--   trước khi xoá object S3 — còn bất kỳ FK nghiệp vụ nào trỏ tới upload thì giữ
--   file, không thì xoá object theo s3_key trong message + xoá row upload.upload
--   (FK không CASCADE là "vệ sĩ" chặn race attach ở tầng DB).
--   Danh sách bên dưới là MỌI cột FK tới upload.upload hiện có (đối chiếu catalog
--   ở UploadGcFunctionMigrationTest — thêm FK mới tới upload mà quên thêm vào đây
--   là test đỏ). Ngoại lệ cố ý: catalog.product_embedding.upload_id (V46 đặt
--   ON DELETE SET NULL để consumer không bị chặn) — embedding là bản phái sinh
--   của product_image, không giữ file sống.
-- - trg_upload_gc_delete: xoá row upload (consumer, dọn tay, script) phải bắn ngay
--   một message mang s3_key để consumer xoá object S3 — kể cả khi message hẹn 24h
--   lúc INSERT (trigger trg_upload_gc ở V37) đã bị ack/archive từ trước (lúc đó row
--   còn được tham chiếu). Message do chính consumer sinh ra khi nó xoá row là vô hại:
--   vòng sau row đã mất → upload_is_referenced false → DELETE 0 row (trigger không
--   bắn) → DeleteObject idempotent (worker coi object missing là xong).

CREATE OR REPLACE FUNCTION upload.upload_is_referenced(p_upload_id UUID)
RETURNS BOOLEAN AS $$
BEGIN
    RETURN EXISTS (SELECT 1 FROM identity.user_profile WHERE avatar_upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM shop.shop
                   WHERE logo_upload_id = p_upload_id
                      OR banner_upload_id = p_upload_id
                      OR id_doc_upload_id = p_upload_id
                      OR business_cert_upload_id = p_upload_id
                      OR id_front_upload_id = p_upload_id
                      OR id_back_upload_id = p_upload_id
                      OR id_selfie_upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM catalog.product_image WHERE upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM catalog.product
                   WHERE video_upload_id = p_upload_id
                      OR garment_upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM catalog.product_garment WHERE upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM content.site_banner
                   WHERE image_upload_id = p_upload_id
                      OR mobile_image_upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM content.site_popup WHERE image_upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM chat.chat_message WHERE image_upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM review.review_media WHERE upload_id = p_upload_id)
        OR EXISTS (SELECT 1 FROM orders.return_evidence WHERE upload_id = p_upload_id);
END;
$$ LANGUAGE plpgsql STABLE;

CREATE OR REPLACE FUNCTION upload.enqueue_upload_gc_on_delete() RETURNS trigger AS $$
BEGIN
    PERFORM pgmq.send(
        'upload_gc',
        jsonb_build_object('upload_id', OLD.id, 's3_key', OLD.s3_key)
    );
    RETURN OLD;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_upload_gc_delete
AFTER DELETE ON upload.upload
FOR EACH ROW EXECUTE FUNCTION upload.enqueue_upload_gc_on_delete();
