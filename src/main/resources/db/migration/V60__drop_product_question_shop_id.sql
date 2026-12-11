-- V60 — drop qna.product_question.shop_id (rà 2026-12-10,
-- docs/issues/db-derivable-audit-2026-12-10.md).
--
-- shop_id là transitive-FK: copy của catalog.product.shop_id qua product_id.
-- Product không đổi shop, composite FK (shop_id, product_id) → product(shop_id, id)
-- trước đây chặn drift; giờ cột bị drop nên chỉ còn một nguồn chân lý: product_id.
-- Mọi reader (shop-side QNA) derive shop qua JOIN catalog.product.
--
-- Drop cột tự kéo theo: FK rời shop_id → shop, composite FK, và 2 index bắt đầu
-- bằng shop_id (idx_product_question_shop_status_created,
-- idx_product_question_shop_product_created).
--
-- Composite FK cũ là neo DUY NHẤT của product_id → catalog.product (product_id
-- không có FK rời), nên phải dựng lại FK riêng cùng hành vi ON DELETE CASCADE —
-- xoá product vẫn cuốn question theo, không sinh question mồ côi làm
-- findShopIdByQuestionId ném exception. Đặt sau DROP COLUMN vì composite FK
-- đang giữ tên fk_product_question_product.
ALTER TABLE qna.product_question DROP COLUMN shop_id;

ALTER TABLE qna.product_question
    ADD CONSTRAINT fk_product_question_product
    FOREIGN KEY (product_id) REFERENCES catalog.product (id) ON DELETE CASCADE;
