package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.dto.payment.PaymentGatewayResponse;
import com.minhnbnt.fashionstore.features.payment.repository.PaymentTransactionRepository;
import com.minhnbnt.fashionstore.model.PaymentTransaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentTransactionSessionMappingUnitTest {

    @Mock
    private PaymentTransactionRepository transactions;

    @Mock
    private PaymentGatewayService paymentGateways;

    private PaymentTransactionService service;

    @BeforeEach
    void setUp() {
        service = new PaymentTransactionService(transactions, paymentGateways);
        when(paymentGateways.list()).thenReturn(List.of(new PaymentGatewayResponse(
            "VIETQR",
            "Chuyển khoản ngân hàng (VietQR)",
            true,
            "970422",
            "MB",
            "Ngân hàng TMCP Quân Đội (MB Bank)",
            "0900123456789",
            "SAN TMDT FASHIONSTORE",
            true,
            false,
            Instant.parse("2026-12-25T00:00:00Z")
        )));
    }

    private static PaymentTransaction newTransaction(long amount) {
        var now = Instant.parse("2026-12-25T00:00:00Z");
        return PaymentTransaction.create(
            UUID.randomUUID(),
            "NET123456789",
            amount,
            "970422",
            "MB",
            "0900123456789",
            "SAN TMDT FASHIONSTORE",
            "https://example.invalid/qr.png",
            now.plusSeconds(900)
        );
    }

    @Test
    void toSessionResponseComputesRemainingAfterUnderpaidRefundAndSecondTransfer() {
        var tx = newTransaction(130_000L);
        var now = Instant.parse("2026-12-25T00:01:00Z");
        when(transactions.findOrderBriefsByTransactionId(tx.getId())).thenReturn(List.of());

        tx.markUnderpaid(50_000L, "FT-1", "CK " + tx.getTxnRef(), "{}", now);
        var beforeRefund = service.toSessionResponse(tx);
        assertThat(beforeRefund.receivedAmount()).isEqualTo(50_000L);
        assertThat(beforeRefund.refundedAmount()).isZero();
        assertThat(beforeRefund.remainingAmount()).isEqualTo(80_000L);

        tx.settlePartialRefund(50_000L, UUID.randomUUID(), "Da hoan tien vao vi", now.plusSeconds(10));
        var afterRefund = service.toSessionResponse(tx);
        assertThat(afterRefund.receivedAmount()).isEqualTo(50_000L);
        assertThat(afterRefund.refundedAmount()).isEqualTo(50_000L);
        assertThat(afterRefund.remainingAmount()).isEqualTo(130_000L);

        tx.markUnderpaid(80_000L, "FT-2", "CK " + tx.getTxnRef(), "{}", now.plusSeconds(20));
        var afterSecondPartial = service.toSessionResponse(tx);
        assertThat(afterSecondPartial.receivedAmount()).isEqualTo(130_000L);
        assertThat(afterSecondPartial.refundedAmount()).isEqualTo(50_000L);
        assertThat(afterSecondPartial.remainingAmount()).isEqualTo(50_000L);
    }

    @Test
    void toSessionResponseReturnsZeroRemainingForExactAndOverpaidTransfers() {
        var exact = newTransaction(100_000L);
        var overpaid = newTransaction(100_000L);
        var now = Instant.parse("2026-12-25T00:01:00Z");
        when(transactions.findOrderBriefsByTransactionId(exact.getId())).thenReturn(List.of());
        when(transactions.findOrderBriefsByTransactionId(overpaid.getId())).thenReturn(List.of());

        exact.markSuccess(100_000L, "FT-EX", "CK " + exact.getTxnRef(), "{}", now);
        var exactSession = service.toSessionResponse(exact);
        assertThat(exactSession.refundedAmount()).isZero();
        assertThat(exactSession.remainingAmount()).isZero();

        overpaid.markSuccess(120_000L, "FT-OV", "CK " + overpaid.getTxnRef(), "{}", now);
        var overpaidSession = service.toSessionResponse(overpaid);
        assertThat(overpaidSession.refundAmount()).isEqualTo(20_000L);
        assertThat(overpaidSession.refundedAmount()).isZero();
        assertThat(overpaidSession.remainingAmount()).isZero();
    }

    @Test
    void toSessionResponseReturnsZeroRemainingForRefundedSuccessAndExpiredSessions() {
        var refundedSuccess = newTransaction(130_000L);
        var expired = newTransaction(130_000L);
        var now = Instant.parse("2026-12-25T00:01:00Z");
        when(transactions.findOrderBriefsByTransactionId(refundedSuccess.getId())).thenReturn(List.of());
        when(transactions.findOrderBriefsByTransactionId(expired.getId())).thenReturn(List.of());

        refundedSuccess.markSuccess(130_000L, "FT-PAID", "CK " + refundedSuccess.getTxnRef(), "{}", now);
        refundedSuccess.addRefund(130_000L, "Huy don sau thanh toan", now.plusSeconds(5));
        refundedSuccess.settlePartialRefund(130_000L, UUID.randomUUID(), "Da hoan tien", now.plusSeconds(10));
        var refundedSession = service.toSessionResponse(refundedSuccess);
        assertThat(refundedSession.refundedAmount()).isEqualTo(130_000L);
        assertThat(refundedSession.remainingAmount()).isZero();

        expired.markExpired(now.plusSeconds(1000));
        var expiredSession = service.toSessionResponse(expired);
        assertThat(expiredSession.status()).isEqualTo("EXPIRED");
        assertThat(expiredSession.remainingAmount()).isZero();
    }
}
