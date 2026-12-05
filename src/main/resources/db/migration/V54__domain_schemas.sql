-- Domain schemas (bước 2/3 kế hoạch 2026-12-05): 55 bảng app rời `public`
-- vào 16 schema theo domain, khớp 1:1 với packages `features/*` và `dto/*`.
--
-- Luật (docs/data.md — section "Domain schemas"):
--   * Mọi SQL tham chiếu bảng app phải schema-qualified: runtime query lẫn DDL.
--   * V1..V53 là lịch sử bất khả xâm — bảng được tạo ở `public` rồi dời tại đây.
--   * V55+ tạo bảng phải qualified (ví dụ `CREATE TABLE catalog.product ...`).
--   * Không đụng: `flyway_schema_history` (`public`), extension `vector` /
--     `pg_textsearch` (`public`), `pgmq` + các queue (schema `pgmq`) —
--     extension gắn với database, không theo bảng.
--
-- Danh sách 55 bảng pin ở `DbDomainSchemaTest` / `DomainSchemas` (test):
-- pin lệch một bảng là test đỏ trước khi migration kịp nổ.

CREATE SCHEMA IF NOT EXISTS identity;
CREATE SCHEMA IF NOT EXISTS shop;
CREATE SCHEMA IF NOT EXISTS catalog;
CREATE SCHEMA IF NOT EXISTS orders;
CREATE SCHEMA IF NOT EXISTS review;
CREATE SCHEMA IF NOT EXISTS qna;
CREATE SCHEMA IF NOT EXISTS cart;
CREATE SCHEMA IF NOT EXISTS wishlist;
CREATE SCHEMA IF NOT EXISTS chat;
CREATE SCHEMA IF NOT EXISTS ai;
CREATE SCHEMA IF NOT EXISTS notification;
CREATE SCHEMA IF NOT EXISTS upload;
CREATE SCHEMA IF NOT EXISTS location;
CREATE SCHEMA IF NOT EXISTS holiday;
CREATE SCHEMA IF NOT EXISTS content;
CREATE SCHEMA IF NOT EXISTS settings;

-- identity (3)
ALTER TABLE public.address SET SCHEMA identity;
ALTER TABLE public.user_profile SET SCHEMA identity;
ALTER TABLE public.user_status_history SET SCHEMA identity;

-- shop (11)
ALTER TABLE public.shop SET SCHEMA shop;
ALTER TABLE public.shop_decoration SET SCHEMA shop;
ALTER TABLE public.shop_follower SET SCHEMA shop;
ALTER TABLE public.shop_invitation SET SCHEMA shop;
ALTER TABLE public.shop_member SET SCHEMA shop;
ALTER TABLE public.shop_member_audit SET SCHEMA shop;
ALTER TABLE public.shop_role SET SCHEMA shop;
ALTER TABLE public.shop_status_history SET SCHEMA shop;
ALTER TABLE public.shop_visit_log SET SCHEMA shop;
ALTER TABLE public.seller_settlement SET SCHEMA shop;
ALTER TABLE public.seller_withdrawal SET SCHEMA shop;

-- catalog (8)
ALTER TABLE public.category SET SCHEMA catalog;
ALTER TABLE public.product SET SCHEMA catalog;
ALTER TABLE public.product_audit_log SET SCHEMA catalog;
ALTER TABLE public.product_embedding SET SCHEMA catalog;
ALTER TABLE public.product_image SET SCHEMA catalog;
ALTER TABLE public.product_moderation_history SET SCHEMA catalog;
ALTER TABLE public.product_variant SET SCHEMA catalog;
ALTER TABLE public.stock_movement SET SCHEMA catalog;

-- orders (6)
ALTER TABLE public.order_item SET SCHEMA orders;
ALTER TABLE public.order_status_history SET SCHEMA orders;
ALTER TABLE public.order_tracking_event SET SCHEMA orders;
ALTER TABLE public.orders SET SCHEMA orders;
ALTER TABLE public.return_evidence SET SCHEMA orders;
ALTER TABLE public.return_request SET SCHEMA orders;

-- review (4)
ALTER TABLE public.review SET SCHEMA review;
ALTER TABLE public.review_helpful SET SCHEMA review;
ALTER TABLE public.review_media SET SCHEMA review;
ALTER TABLE public.review_reply_template SET SCHEMA review;

-- qna (3)
ALTER TABLE public.product_answer SET SCHEMA qna;
ALTER TABLE public.product_question SET SCHEMA qna;
ALTER TABLE public.product_report SET SCHEMA qna;

-- cart (2)
ALTER TABLE public.cart SET SCHEMA cart;
ALTER TABLE public.cart_item SET SCHEMA cart;

-- wishlist (1)
ALTER TABLE public.wishlist_item SET SCHEMA wishlist;

-- chat (2)
ALTER TABLE public.chat_conversation SET SCHEMA chat;
ALTER TABLE public.chat_message SET SCHEMA chat;

-- ai (3)
ALTER TABLE public.ai_conversation SET SCHEMA ai;
ALTER TABLE public.ai_message SET SCHEMA ai;
ALTER TABLE public.banned_keyword SET SCHEMA ai;

-- notification (1)
ALTER TABLE public.user_notification SET SCHEMA notification;

-- upload (1)
ALTER TABLE public.upload SET SCHEMA upload;

-- location (2)
ALTER TABLE public.province SET SCHEMA location;
ALTER TABLE public.ward SET SCHEMA location;

-- holiday (2)
ALTER TABLE public.holiday_sync SET SCHEMA holiday;
ALTER TABLE public.public_holiday SET SCHEMA holiday;

-- content (4)
ALTER TABLE public.faq_item SET SCHEMA content;
ALTER TABLE public.site_banner SET SCHEMA content;
ALTER TABLE public.site_page SET SCHEMA content;
ALTER TABLE public.site_popup SET SCHEMA content;

-- settings (2)
ALTER TABLE public.admin_config_audit SET SCHEMA settings;
ALTER TABLE public.system_setting SET SCHEMA settings;

-- enqueue_embed_job (V46) đọc `upload` trong thân hàm bằng tên không qualification:
-- plpgsql resolve lúc FIRE chứ không lúc tạo, nên sau khi dời schema sẽ không còn
-- thấy bảng. Tạo lại nguyên văn với tham chiếu qualified — trigger gắn function
-- bằng OID nên không cần đụng trigger. Hai function trigger còn lại không cần:
-- set_updated_at (V1) chỉ đụng NEW; enqueue_upload_gc (V37) chỉ gọi pgmq (qualified).
CREATE OR REPLACE FUNCTION enqueue_embed_job() RETURNS trigger AS $$
DECLARE
    v_s3_key TEXT;
BEGIN
    SELECT u.s3_key INTO v_s3_key FROM upload.upload u WHERE u.id = NEW.upload_id;
    PERFORM pgmq.send(
        'embed_jobs',
        jsonb_build_object(
            'product_image_id', NEW.id,
            'product_id', NEW.product_id,
            'upload_id', NEW.upload_id,
            's3_key', v_s3_key
        )
    );
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
