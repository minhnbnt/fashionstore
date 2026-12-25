package com.minhnbnt.fashionstore.model;

/**
 * Loại biến động sổ cái ví người mua.
 */
public enum WalletTransactionType {
    REFUND_ORDER_CANCEL,
    REFUND_RETURN,
    REFUND_OVERPAYMENT,
    REFUND_UNDERPAYMENT,
    WITHDRAWAL_HOLD,
    WITHDRAWAL_RELEASE
}
