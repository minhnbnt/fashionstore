package com.minhnbnt.fashionstore.model;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentTransactionTest {

    private PaymentTransaction paidTransaction(long amount) {
        var now = Instant.now();
        var tx = PaymentTransaction.create(
            UUID.randomUUID(),
            "DHMQTEST1234",
            amount,
            "970422",
            "MB",
            "0900123456789",
            "SAN TMDT FASHIONSTORE",
            "https://example.invalid/qr.png",
            now.plusSeconds(900)
        );
        tx.markSuccess(amount, "FT-1", "CK DHMQTEST1234", "{}", now);
        return tx;
    }

    @Test
    void secondRefundFlagAfterRefundedKeepsPaidAmountTrackedSeparately() {
        var now = Instant.now();
        var tx = paidTransaction(100_000L);

        tx.addRefund(30_000L, "Hoàn trả hàng lần 1", now);
        tx.markRefunded(UUID.randomUUID(), "Đã chuyển khoản", now);
        assertThat(tx.alreadyRefundedAmount()).isEqualTo(30_000L);

        // Flag hoàn lần 2 SAU khi đã hoàn lần 1: tiền đã trả phải giữ nguyên 30k,
        // pending chỉ là 20k mới — không được cộng dồn thành 50k rồi trả trùng.
        tx.addRefund(20_000L, "Hoàn trả hàng lần 2", now);

        assertThat(tx.getRefundStatus()).isEqualTo(RefundStatus.PENDING);
        assertThat(tx.getRefundAmount()).isEqualTo(20_000L);
        assertThat(tx.alreadyRefundedAmount()).isEqualTo(30_000L);
    }

    @Test
    void addRefundCannotExceedMoneyActuallyReceived() {
        var now = Instant.now();
        var tx = paidTransaction(100_000L);

        tx.addRefund(80_000L, "Hoàn trả hàng", now);
        tx.markRefunded(UUID.randomUUID(), "Đã chuyển khoản", now);

        // Đã trả 80k trên tổng nhận 100k: flag thêm 80k nữa sẽ vượt tiền đã thu.
        assertThatThrownBy(() -> tx.addRefund(80_000L, "Flag vượt hạn mức", now))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        assertThat(tx.getRefundAmount()).isZero();
        assertThat(tx.alreadyRefundedAmount()).isEqualTo(80_000L);
    }

    @Test
    void exactTopUpAfterPriorPartialRefundPreservesRefundedStatus() {
        var now = Instant.now();
        var tx = PaymentTransaction.create(
            UUID.randomUUID(),
            "DHMQPARTIAL1",
            100_000L,
            "970422",
            "MB",
            "0900123456789",
            "SAN TMDT FASHIONSTORE",
            "https://example.invalid/qr.png",
            now.plusSeconds(900)
        );

        tx.markUnderpaid(40_000L, "FT-1", "CK DHMQPARTIAL1", "{}", now);
        tx.settlePartialRefund(40_000L, UUID.randomUUID(), "Da hoan 40k vao vi", now.plusSeconds(5));
        tx.markUnderpaid(30_000L, "FT-2", "CK DHMQPARTIAL1", "{}", now.plusSeconds(10));
        tx.markSuccess(70_000L, "FT-3", "CK DHMQPARTIAL1", "{}", now.plusSeconds(15));

        assertThat(tx.getStatus()).isEqualTo(PaymentTransactionStatus.SUCCESS);
        assertThat(tx.getRefundStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(tx.alreadyRefundedAmount()).isEqualTo(40_000L);
        assertThat(tx.getRefundAmount()).isZero();
        assertThat(tx.getRefundReason()).isNull();
    }
}
