package com.minhnbnt.fashionstore.model;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuyerWalletModelTest {

    private static final Instant T0 = Instant.parse("2026-12-25T01:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-25T02:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-25T03:00:00Z");

    private PaymentTransaction paidTransaction(long amount) {
        var tx = PaymentTransaction.create(
            UUID.randomUUID(),
            "DHMQWALLET01",
            amount,
            "970422",
            "MB",
            "0900123456789",
            "SAN TMDT FASHIONSTORE",
            "https://example.invalid/qr.png",
            T0.plusSeconds(900)
        );
        tx.markSuccess(amount, "FT-WALLET-1", "CK DHMQWALLET01", "{}", T0);
        return tx;
    }

    @Test
    void buyerWalletCreditDebitAndBankVerification() {
        var buyerId = UUID.randomUUID();
        var wallet = BuyerWallet.create(buyerId, T0);

        assertThat(wallet.getId()).isEqualTo(buyerId);
        assertThat(wallet.isNew()).isTrue();
        assertThat(wallet.getBalance()).isZero();
        assertThat(wallet.hasVerifiedBankAccount()).isFalse();

        wallet.credit(150_000L, T1);
        assertThat(wallet.getBalance()).isEqualTo(150_000L);
        assertThat(wallet.getUpdatedAt()).isEqualTo(T1);

        wallet.debit(50_000L, T2);
        assertThat(wallet.getBalance()).isEqualTo(100_000L);
        assertThat(wallet.getUpdatedAt()).isEqualTo(T2);

        assertThatThrownBy(() -> wallet.credit(0L, T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> wallet.credit(-100L, T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> wallet.debit(0L, T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> wallet.debit(100_001L, T2))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> {
                var rse = (ResponseStatusException) ex;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(rse.getReason()).isEqualTo("Insufficient wallet balance");
            });

        wallet.updateVerifiedBankAccount("970436", "VCB", "Vietcombank", "0011001234567", "NGUYEN VAN A", T2);
        assertThat(wallet.hasVerifiedBankAccount()).isTrue();
        assertThat(wallet.getBankVerifiedAt()).isEqualTo(T2);
        assertThat(wallet.getUpdatedAt()).isEqualTo(T2);

        wallet.markPersisted();
        assertThat(wallet.isNew()).isFalse();
    }

    @Test
    void hasVerifiedBankAccountRequiresNonBlankFieldsAndTimestamp() {
        var buyerId = UUID.randomUUID();

        var blankBin = new BuyerWallet(buyerId, 0L, " ", "VCB", "Vietcombank", "123456", "NGUYEN VAN A", T0, T0, T0, false);
        assertThat(blankBin.hasVerifiedBankAccount()).isFalse();

        var blankAccount = new BuyerWallet(buyerId, 0L, "970436", "VCB", "Vietcombank", "", "NGUYEN VAN A", T0, T0, T0, false);
        assertThat(blankAccount.hasVerifiedBankAccount()).isFalse();

        var blankHolder = new BuyerWallet(buyerId, 0L, "970436", "VCB", "Vietcombank", "123456", "   ", T0, T0, T0, false);
        assertThat(blankHolder.hasVerifiedBankAccount()).isFalse();

        var noTimestamp = new BuyerWallet(buyerId, 0L, "970436", "VCB", "Vietcombank", "123456", "NGUYEN VAN A", null, T0, T0, false);
        assertThat(noTimestamp.hasVerifiedBankAccount()).isFalse();
    }

    @Test
    void refundRequestTransitionsAndTransactionTypeMapping() {
        var buyerId = UUID.randomUUID();
        var adminId = UUID.randomUUID();

        assertThatThrownBy(() -> RefundRequest.create(
            buyerId, RefundSourceType.ORDER_CANCEL, UUID.randomUUID(), null, null, 0L, "reason", "key-0", T0
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var orderCancel = RefundRequest.create(
            buyerId, RefundSourceType.ORDER_CANCEL, UUID.randomUUID(), null, null, 100_000L, "Huỷ đơn", "key-1", T0
        );
        var returnVietQr = RefundRequest.create(
            buyerId, RefundSourceType.RETURN_VIETQR, UUID.randomUUID(), UUID.randomUUID(), null, 50_000L, "Trả hàng", "key-2", T0
        );
        var returnCod = RefundRequest.create(
            buyerId, RefundSourceType.RETURN_COD, UUID.randomUUID(), UUID.randomUUID(), null, 50_000L, "Trả hàng COD", "key-3", T0
        );
        var overpayment = RefundRequest.create(
            buyerId, RefundSourceType.OVERPAYMENT, null, null, UUID.randomUUID(), 20_000L, "Chuyển dư", "key-4", T0
        );
        var underpayment = RefundRequest.create(
            buyerId, RefundSourceType.UNDERPAYMENT, null, null, UUID.randomUUID(), 30_000L, "Chuyển thiếu", "key-5", T0
        );

        assertThat(orderCancel.walletTransactionType()).isEqualTo(WalletTransactionType.REFUND_ORDER_CANCEL);
        assertThat(returnVietQr.walletTransactionType()).isEqualTo(WalletTransactionType.REFUND_RETURN);
        assertThat(returnCod.walletTransactionType()).isEqualTo(WalletTransactionType.REFUND_RETURN);
        assertThat(overpayment.walletTransactionType()).isEqualTo(WalletTransactionType.REFUND_OVERPAYMENT);
        assertThat(underpayment.walletTransactionType()).isEqualTo(WalletTransactionType.REFUND_UNDERPAYMENT);

        orderCancel.markCredited(adminId, "Đã cộng ví", T1);
        assertThat(orderCancel.getStatus()).isEqualTo(RefundRequestStatus.CREDITED_TO_WALLET);
        assertThat(orderCancel.getAdminNote()).isEqualTo("Đã cộng ví");
        assertThat(orderCancel.getProcessedBy()).isEqualTo(adminId);
        assertThat(orderCancel.getProcessedAt()).isEqualTo(T1);

        assertThatThrownBy(() -> orderCancel.reject(adminId, "Từ chối", T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> orderCancel.cancel("Huỷ", T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        returnVietQr.reject(adminId, "Không hợp lệ", T1);
        assertThat(returnVietQr.getStatus()).isEqualTo(RefundRequestStatus.REJECTED);
        assertThat(returnVietQr.getRejectReason()).isEqualTo("Không hợp lệ");
        assertThat(returnVietQr.getProcessedBy()).isEqualTo(adminId);
        assertThat(returnVietQr.getProcessedAt()).isEqualTo(T1);

        assertThatThrownBy(() -> returnVietQr.markCredited(adminId, "Cộng ví", T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        returnCod.cancel("Đã xử lý ngoài", T1);
        assertThat(returnCod.getStatus()).isEqualTo(RefundRequestStatus.CANCELLED);
        assertThat(returnCod.getAdminNote()).isEqualTo("Đã xử lý ngoài");
        assertThat(returnCod.getProcessedAt()).isEqualTo(T1);
    }

    @Test
    void buyerWalletTransactionValidatesAmountAndBalance() {
        var buyerId = UUID.randomUUID();
        var refId = UUID.randomUUID();

        var txn = BuyerWalletTransaction.create(
            buyerId,
            WalletTransactionType.REFUND_ORDER_CANCEL,
            100_000L,
            100_000L,
            "REFUND_REQUEST",
            refId,
            "idem-1",
            "Hoàn tiền đơn huỷ",
            UUID.randomUUID(),
            T0
        );
        assertThat(txn.isNew()).isTrue();
        assertThat(txn.getAmount()).isEqualTo(100_000L);
        assertThat(txn.getBalanceAfter()).isEqualTo(100_000L);

        assertThatThrownBy(() -> BuyerWalletTransaction.create(
            buyerId, WalletTransactionType.WITHDRAWAL_HOLD, 0L, 100_000L, "WITHDRAWAL", refId, "idem-2", "desc", null, T0
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> BuyerWalletTransaction.create(
            buyerId, WalletTransactionType.WITHDRAWAL_HOLD, -50_000L, -1L, "WITHDRAWAL", refId, "idem-3", "desc", null, T0
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void buyerWithdrawalEnforcesMinAmountAndTransitions() {
        var buyerId = UUID.randomUUID();
        var adminId = UUID.randomUUID();

        assertThat(BuyerWithdrawal.MIN_AMOUNT).isEqualTo(50_000L);

        assertThatThrownBy(() -> BuyerWithdrawal.request(
            buyerId, 49_999L, "970436", "VCB", "Vietcombank", "0011001234567", "NGUYEN VAN A", T0
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var w1 = BuyerWithdrawal.request(
            buyerId, 50_000L, "970436", "VCB", "Vietcombank", "0011001234567", "NGUYEN VAN A", T0
        );
        assertThat(w1.isNew()).isTrue();
        assertThat(w1.getStatus()).isEqualTo(BuyerWithdrawalStatus.REQUESTED);

        w1.complete(adminId, "Đã chuyển khoản", T1);
        assertThat(w1.getStatus()).isEqualTo(BuyerWithdrawalStatus.COMPLETED);
        assertThat(w1.getAdminNote()).isEqualTo("Đã chuyển khoản");
        assertThat(w1.getProcessedBy()).isEqualTo(adminId);
        assertThat(w1.getProcessedAt()).isEqualTo(T1);

        assertThatThrownBy(() -> w1.reject(adminId, "Từ chối", T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> w1.cancelByBuyer(T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        var w2 = BuyerWithdrawal.request(
            buyerId, 80_000L, "970436", "VCB", "Vietcombank", "0011001234567", "NGUYEN VAN A", T0
        );
        w2.reject(adminId, "Sai thông tin", T1);
        assertThat(w2.getStatus()).isEqualTo(BuyerWithdrawalStatus.REJECTED);
        assertThat(w2.getRejectReason()).isEqualTo("Sai thông tin");

        var w3 = BuyerWithdrawal.request(
            buyerId, 60_000L, "970436", "VCB", "Vietcombank", "0011001234567", "NGUYEN VAN A", T0
        );
        w3.cancelByBuyer(T1);
        assertThat(w3.getStatus()).isEqualTo(BuyerWithdrawalStatus.CANCELLED);
        assertThat(w3.getProcessedAt()).isEqualTo(T1);

        assertThatThrownBy(() -> w3.complete(adminId, "Đã chuyển", T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void paymentTransactionSettlePartialRefundAndReleasePendingRefund() {
        var adminId = UUID.randomUUID();
        var tx = paidTransaction(100_000L);
        tx.addRefund(60_000L, "Hoàn một phần", T0);

        assertThatThrownBy(() -> tx.settlePartialRefund(0L, adminId, "invalid", T1))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> tx.settlePartialRefund(60_001L, adminId, "too much", T1))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        tx.settlePartialRefund(25_000L, adminId, "Đợt 1", T1);
        assertThat(tx.getRefundStatus()).isEqualTo(RefundStatus.PENDING);
        assertThat(tx.getRefundAmount()).isEqualTo(35_000L);
        assertThat(tx.getRefundedAmount()).isEqualTo(25_000L);
        assertThat(tx.getRefundedBy()).isEqualTo(adminId);
        assertThat(tx.getRefundNote()).isEqualTo("Đợt 1");
        assertThat(tx.getRefundedAt()).isEqualTo(T1);

        // Settling exact remaining pending amount flips status to REFUNDED and blocks further settles.
        var fullSettleTx = paidTransaction(100_000L);
        fullSettleTx.addRefund(40_000L, "Hoàn đủ", T0);
        fullSettleTx.settlePartialRefund(40_000L, adminId, "Hoàn đủ 1 lần", T1);
        assertThat(fullSettleTx.getRefundStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(fullSettleTx.getRefundAmount()).isZero();
        assertThat(fullSettleTx.getRefundedAmount()).isEqualTo(40_000L);
        assertThatThrownBy(() -> fullSettleTx.settlePartialRefund(1L, adminId, "Hoàn thêm", T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> tx.releasePendingRefund(0L, T2))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        tx.releasePendingRefund(15_000L, T2);
        assertThat(tx.getRefundStatus()).isEqualTo(RefundStatus.PENDING);
        assertThat(tx.getRefundAmount()).isEqualTo(20_000L);

        tx.releasePendingRefund(50_000L, T2);
        assertThat(tx.getRefundStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(tx.getRefundAmount()).isZero();
        assertThat(tx.getRefundedAmount()).isEqualTo(25_000L);

        // When nothing was ever refunded, releasing all pending resets status to NONE.
        var freshTx = paidTransaction(100_000L);
        freshTx.addRefund(40_000L, "Chờ hoàn", T0);
        freshTx.releasePendingRefund(40_000L, T1);
        assertThat(freshTx.getRefundStatus()).isEqualTo(RefundStatus.NONE);
        assertThat(freshTx.getRefundAmount()).isZero();
        assertThat(freshTx.getRefundedAmount()).isZero();
    }
}
