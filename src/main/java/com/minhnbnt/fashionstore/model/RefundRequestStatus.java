package com.minhnbnt.fashionstore.model;

/**
 * Trạng thái xử lý yêu cầu hoàn tiền trong hàng đợi quản trị.
 */
public enum RefundRequestStatus {
    PENDING,
    CREDITED_TO_WALLET,
    REJECTED,
    CANCELLED
}
