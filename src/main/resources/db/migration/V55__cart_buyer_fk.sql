-- Finding 2026-12-06 mục 1 (docs/issues/db-findings-2026-12-06.md): cart.buyer_id
-- được V4 tạo chỉ với UNIQUE, thiếu FK sang user_profile — DB không ép buyer tồn tại,
-- xoá user_profile để lại giỏ (và cart_item theo đó) mồ côi.
-- Vá đúng pattern V50: dọn row mồ côi trước, thêm FK sau. Schema-qualified theo luật V54.
-- CASCADE vì giỏ là dữ liệu tạm, cùng nhánh wishlist_item (V10) / address (V5) —
-- không phải sổ sách tiền/chứng cứ nên không dùng RESTRICT như V53.

DELETE FROM cart.cart c
WHERE NOT EXISTS (SELECT 1 FROM identity.user_profile u WHERE u.id = c.buyer_id);

ALTER TABLE cart.cart
    ADD CONSTRAINT fk_cart_buyer
    FOREIGN KEY (buyer_id) REFERENCES identity.user_profile (id) ON DELETE CASCADE;
