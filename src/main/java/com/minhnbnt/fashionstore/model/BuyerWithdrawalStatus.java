package com.minhnbnt.fashionstore.model;

/**
 * Trạng thái lệnh rút tiền từ ví người mua.
 */
public enum BuyerWithdrawalStatus {
    REQUESTED,
    COMPLETED,
    REJECTED,
    CANCELLED
}
