-- V56__db_index_cleanup.sql
-- Rà index 2026-12-06 (docs/issues/db-findings-2026-12-06.md mục 3), ghim ở
-- DbIndexCleanupSchemaTest. Luật chung từ V31/V50: index bị bao trọn prefix
-- (btree quét ngược được nhau) chỉ tốn phí ghi, không rẻ hơn khi đọc → drop.

-- "Đánh giá của tôi" (ReviewRepository.findByBuyerIdOrderByUpdatedAtDescCreatedAtDesc)
-- lọc theo buyer_id; uq_review_one_per_buyer cũ dẫn bằng product_id và đã bị V36
-- drop nên không còn index nào dẫn đầu buyer_id — query phải seq scan.
CREATE INDEX idx_review_buyer
    ON review.review (buyer_id, updated_at DESC, created_at DESC);

-- idx_review_product (V7) ⊂ idx_review_product_created (V36).
DROP INDEX IF EXISTS review.idx_review_product;

-- idx_shop_audit_shop (V8) ⊂ idx_shop_audit_shop_created (V28).
DROP INDEX IF EXISTS shop.idx_shop_audit_shop;

-- idx_cart_item_cart (V4) ⊂ uq_cart_item_cart_variant (V49).
DROP INDEX IF EXISTS cart.idx_cart_item_cart;

-- idx_wishlist_buyer (V10) ⊂ uq_wishlist_one_per_product (V10).
DROP INDEX IF EXISTS wishlist.idx_wishlist_buyer;

-- idx_variant_product (V1) ⊂ index ngầm của UNIQUE (product_id, size, color).
DROP INDEX IF EXISTS catalog.idx_variant_product;

-- idx_chat_conversation_shop (V8) ⊂ index ngầm của UNIQUE (shop_id, buyer_id).
DROP INDEX IF EXISTS chat.idx_chat_conversation_shop;

-- idx_shop_role_shop (V8) ⊂ uq_shop_role_shop_id (V50 thêm làm FK target mà quên drop index cũ).
DROP INDEX IF EXISTS shop.idx_shop_role_shop;
