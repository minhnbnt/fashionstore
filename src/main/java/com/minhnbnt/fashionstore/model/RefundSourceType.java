package com.minhnbnt.fashionstore.model;

/**
 * Nguồn phát sinh yêu cầu hoàn tiền về ví người mua.
 */
public enum RefundSourceType {
    ORDER_CANCEL,
    RETURN_VIETQR,
    RETURN_COD,
    OVERPAYMENT,
    UNDERPAYMENT
}
