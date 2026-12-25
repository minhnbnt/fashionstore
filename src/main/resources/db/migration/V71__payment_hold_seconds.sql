-- Thời gian giữ đơn chờ thanh toán lưu theo giây để admin chọn được đơn vị giờ/phút/giây.
UPDATE settings.system_setting
SET key = 'order.payment_hold_seconds',
    value = (value::bigint * 60)::text
WHERE key = 'order.payment_hold_minutes';
