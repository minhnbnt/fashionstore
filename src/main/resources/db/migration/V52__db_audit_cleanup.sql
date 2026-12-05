-- Audit 2026-12-05 mục 6 — đợt quét rác còn lại.
--
-- 1) Backstop set_updated_at cho mọi bảng có cột updated_at. Trước đây chỉ 4 bảng
--    của V1 (shop, product, product_variant, orders) được gắn trigger; các bảng
--    còn lại cập nhật updated_at ở Java là chính. Có một case thật bị lệch:
--    ReviewRepository.incrementHelpfulCount/decrementHelpfulCount chạy raw SQL
--    UPDATE không set updated_at → review.updated_at đứng im. Gắn trigger cho
--    toàn bộ bảng có updated_at (trừ 4 bảng đã có từ V1, product_review đã bị
--    V11 drop) để invariant "có updated_at là có backstop" giữ đúng vĩnh viễn.
--
-- 2) shop.id_issued_date TEXT → DATE. Controller đã validate định dạng dd/MM/yyyy
--    từ trước (@Pattern trên CreateShopRequest.idIssuedDate) nên data là ngày hợp lệ;
--    giá trị rác/ISO cũ (nếu có từ trước khi có validate) về NULL/ngày tương ứng,
--    không chặn migration. Java parse/format dd/MM/yyyy ở biên, API giữ nguyên.

CREATE TRIGGER trg_address_updated BEFORE UPDATE ON address
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_ai_conversation_updated BEFORE UPDATE ON ai_conversation
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_cart_updated BEFORE UPDATE ON cart
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_faq_item_updated BEFORE UPDATE ON faq_item
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_product_answer_updated BEFORE UPDATE ON product_answer
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_product_embedding_updated BEFORE UPDATE ON product_embedding
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_product_question_updated BEFORE UPDATE ON product_question
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_public_holiday_updated BEFORE UPDATE ON public_holiday
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_return_request_updated BEFORE UPDATE ON return_request
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_review_updated BEFORE UPDATE ON review
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_review_reply_template_updated BEFORE UPDATE ON review_reply_template
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_shop_decoration_updated BEFORE UPDATE ON shop_decoration
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_site_banner_updated BEFORE UPDATE ON site_banner
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_site_page_updated BEFORE UPDATE ON site_page
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_site_popup_updated BEFORE UPDATE ON site_popup
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_system_setting_updated BEFORE UPDATE ON system_setting
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_wishlist_item_updated BEFORE UPDATE ON wishlist_item
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE shop ALTER COLUMN id_issued_date TYPE DATE
    USING CASE
        WHEN id_issued_date IS NULL OR btrim(id_issued_date) = '' THEN NULL
        WHEN id_issued_date ~ '^\d{2}/\d{2}/\d{4}$' THEN to_date(id_issued_date, 'DD/MM/YYYY')
        WHEN id_issued_date ~ '^\d{4}-\d{2}-\d{2}$' THEN to_date(id_issued_date, 'YYYY-MM-DD')
        ELSE NULL
    END;
