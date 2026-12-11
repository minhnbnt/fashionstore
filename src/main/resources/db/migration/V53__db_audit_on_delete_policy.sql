-- Audit 2026-12-05 mục 10 — chốt policy ON DELETE một luật chung:
-- bản ghi tiền/chứng cứ không được cuốn theo cha khi cha bị xoá (RESTRICT).
--
-- Luật (docs/data.md — Spring Data JDBC aggregate):
--   * Bảng tiền/chứng cứ (seller_settlement, seller_withdrawal, return_request):
--     mọi FK lên cha = RESTRICT. Xoá shop/order không được nuốn sổ rút tiền
--     và chứng cứ đổi trả đi theo.
--   * Member của aggregate (order_item, order_status_history, variant, image...)
--     giữ CASCADE theo thiết kế — root là đơn vị xoá.
--   * Actor ref nullable (created_by, changed_by...) = SET NULL.
--   * FK sang upload không ON DELETE ("vệ sĩ" cho consumer GC).
--
-- 6 FK dưới đây đổi CASCADE -> RESTRICT. Không cần data fix: policy mới chỉ
-- chặn xoá tương lai, không đổi row hiện có.

ALTER TABLE seller_settlement DROP CONSTRAINT seller_settlement_shop_id_fkey;
ALTER TABLE seller_settlement ADD CONSTRAINT seller_settlement_shop_id_fkey
    FOREIGN KEY (shop_id) REFERENCES shop (id) ON DELETE RESTRICT;

ALTER TABLE seller_settlement DROP CONSTRAINT seller_settlement_order_id_fkey;
ALTER TABLE seller_settlement ADD CONSTRAINT seller_settlement_order_id_fkey
    FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT;

ALTER TABLE seller_withdrawal DROP CONSTRAINT seller_withdrawal_shop_id_fkey;
ALTER TABLE seller_withdrawal ADD CONSTRAINT seller_withdrawal_shop_id_fkey
    FOREIGN KEY (shop_id) REFERENCES shop (id) ON DELETE RESTRICT;

ALTER TABLE return_request DROP CONSTRAINT return_request_buyer_id_fkey;
ALTER TABLE return_request ADD CONSTRAINT return_request_buyer_id_fkey
    FOREIGN KEY (buyer_id) REFERENCES user_profile (id) ON DELETE RESTRICT;

ALTER TABLE return_request DROP CONSTRAINT return_request_order_id_fkey;
ALTER TABLE return_request ADD CONSTRAINT return_request_order_id_fkey
    FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT;

ALTER TABLE return_request DROP CONSTRAINT return_request_shop_id_fkey;
ALTER TABLE return_request ADD CONSTRAINT return_request_shop_id_fkey
    FOREIGN KEY (shop_id) REFERENCES shop (id) ON DELETE RESTRICT;
