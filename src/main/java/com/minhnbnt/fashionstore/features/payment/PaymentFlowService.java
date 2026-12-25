package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.payment.PaymentTransactionResponse;
import com.minhnbnt.fashionstore.dto.payment.VietQrSessionResponse;
import com.minhnbnt.fashionstore.features.identity.IdentityDirectoryService;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.settings.ConfigAuditService;
import com.minhnbnt.fashionstore.model.ConfigAuditEntity;
import com.minhnbnt.fashionstore.model.PaymentTransaction;
import com.minhnbnt.fashionstore.model.PaymentTransactionStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.RefundStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentFlowService {

    private final PaymentTransactionService paymentTransactions;

    private final RefundRequestService refundRequests;

    private final OrderService orderService;

    private final IdentityDirectoryService identityDirectory;

    private final ConfigAuditService configAudit;

    private final Clock clock;

    @Transactional(readOnly = true)
    public VietQrSessionResponse getSessionForViewer(UUID viewerId, boolean isAdmin, String txnRef) {
        return paymentTransactions.getSessionForViewer(txnRef, viewerId, isAdmin);
    }

    @Transactional
    public TransferProcessResult processIncomingTransfer(
        String transferContent,
        long transferAmount,
        @Nullable String bankTransactionId,
        String rawPayload
    ) {
        if (transferAmount <= 0L) {
            return new TransferProcessResult(TransferOutcome.IGNORED, null, 0L, transferAmount, List.of());
        }

        var txnRef = VietQrUrlBuilder.extractTxnRef(transferContent);
        if (txnRef == null) {
            return new TransferProcessResult(TransferOutcome.NOT_FOUND, null, 0L, transferAmount, List.of());
        }

        var txUnlocked = paymentTransactions.findByTxnRef(txnRef);
        if (txUnlocked.isEmpty()) {
            return new TransferProcessResult(TransferOutcome.NOT_FOUND, txnRef, 0L, transferAmount, List.of());
        }

        var txId = txUnlocked.get().getId();
        var orderIds = paymentTransactions.findOrderIdsByTransactionId(txId);
        orderService.lockOrdersInOrder(orderIds);

        var tx = paymentTransactions.findLockedById(txId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment transaction not found"));

        var now = clock.instant();

        // Ledger append-only là nền idempotency: insert-first trong tx đã khóa order+transaction.
        // Replay (kể cả không liên tiếp) bị unique (provider, bank_transaction_id) chặn.
        var transferIdOpt = paymentTransactions.recordTransferReturningId(
            txId, tx.getProvider(), bankTransactionId, transferAmount, transferContent, rawPayload
        );
        if (transferIdOpt.isEmpty()) {
            return new TransferProcessResult(
                TransferOutcome.ALREADY_PROCESSED,
                tx.getTxnRef(),
                tx.getAmount(),
                tx.getReceivedAmount(),
                orderIds
            );
        }
        var transferId = transferIdOpt.get();
        var wasUnderpaid = tx.getStatus() == PaymentTransactionStatus.UNDERPAID;

        if (tx.getStatus() == PaymentTransactionStatus.SUCCESS) {
            // Khoản chuyển THẬT khác sau SUCCESS: ghi nhận tiền vào sổ và flag hoàn phần dư,
            // thay vì nuốt mất như trước (ALREADY_PROCESSED chỉ còn dành cho replay trùng mã).
            tx.recordAdditionalReceived(transferAmount, bankTransactionId, transferContent, rawPayload, now);
            tx.addRefund(transferAmount, "Chuyển khoản thêm sau khi giao dịch đã thành công", now);
            paymentTransactions.save(tx);
            refundRequests.enqueue(
                tx.getBuyerId(),
                RefundSourceType.OVERPAYMENT,
                null,
                null,
                tx.getId(),
                transferAmount,
                "Chuyển khoản thêm sau khi giao dịch đã thành công",
                "rreq:overpay:" + transferId
            );
            return new TransferProcessResult(
                TransferOutcome.SUCCESS,
                tx.getTxnRef(),
                tx.getAmount(),
                tx.getReceivedAmount(),
                orderIds
            );
        }
        long effectiveHeld = tx.getReceivedAmount() + transferAmount - tx.alreadyRefundedAmount();
        if (effectiveHeld < tx.getAmount()) {
            tx.markUnderpaid(transferAmount, bankTransactionId, transferContent, rawPayload, now);
            paymentTransactions.save(tx);
            refundRequests.enqueue(
                tx.getBuyerId(),
                RefundSourceType.UNDERPAYMENT,
                null,
                null,
                tx.getId(),
                transferAmount,
                "Chuyển khoản thiếu tiền (" + effectiveHeld + "/" + tx.getAmount() + "₫)",
                "rreq:underpay:" + transferId
            );
            return new TransferProcessResult(
                TransferOutcome.UNDERPAID,
                tx.getTxnRef(),
                tx.getAmount(),
                tx.getReceivedAmount(),
                orderIds
            );
        }

        tx.markSuccess(transferAmount, bankTransactionId, transferContent, rawPayload, now);
        if (wasUnderpaid) {
            refundRequests.cancelPendingUnderpayments(
                tx.getId(),
                "Khách đã chuyển bù đủ tiền cho giao dịch " + tx.getTxnRef()
            );
        }
        if (effectiveHeld > tx.getAmount()) {
            long overpaid = effectiveHeld - tx.getAmount();
            refundRequests.enqueue(
                tx.getBuyerId(),
                RefundSourceType.OVERPAYMENT,
                null,
                null,
                tx.getId(),
                overpaid,
                "Khách chuyển dư tiền",
                "rreq:overpay:" + transferId
            );
        }
        for (var orderId : orderIds) {
            var outcome = orderService.applyVietQrPaymentSuccess(orderId, tx.getTxnRef());
            if (outcome.refundRequired() && outcome.refundReason() != null) {
                tx.addRefund(outcome.total(), outcome.refundReason(), now);
                refundRequests.enqueue(
                    tx.getBuyerId(),
                    RefundSourceType.ORDER_CANCEL,
                    orderId,
                    null,
                    tx.getId(),
                    outcome.total(),
                    outcome.refundReason(),
                    "rreq:late:" + orderId + ":" + transferId
                );
            }
        }
        paymentTransactions.save(tx);

        return new TransferProcessResult(
            TransferOutcome.SUCCESS,
            tx.getTxnRef(),
            tx.getAmount(),
            tx.getReceivedAmount(),
            orderIds
        );
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public VietQrSessionResponse retryForOrder(UUID buyerId, UUID orderId) {
        return orderService.retryVietQrPayment(buyerId, orderId);
    }

    public int expireOverdueOrders() {
        var expiredOrders = orderService.findExpiredAwaitingPaymentOrders();
        var count = 0;
        for (var order : expiredOrders) {
            try {
                if (orderService.systemExpireAwaitingPaymentOrder(order.getId())) {
                    count++;
                }
            } catch (Exception ex) {
                log.error(
                    "Failed to expire overdue awaiting-payment order {}: {}",
                    order.getId(),
                    ex.getMessage(),
                    ex
                );
            }
        }
        return count;
    }

    @Transactional(readOnly = true)
    public PageResponse<PaymentTransactionResponse> searchTransactionsForAdmin(
        @Nullable PaymentTransactionStatus status,
        @Nullable RefundStatus refundStatus,
        @Nullable String q,
        int page,
        int size
    ) {
        var safePage = Math.max(0, page);
        var safeSize = Math.clamp(size, 1, 100);
        var found = paymentTransactions.searchForAdmin(status, refundStatus, q, safePage, safeSize);
        var total = paymentTransactions.countForAdmin(status, refundStatus, q);
        var items = found.stream()
            .map(this::toTransactionResponse)
            .toList();
        return new PageResponse<>(items, total, safePage, safeSize);
    }

    @Transactional
    public PaymentTransactionResponse markTransactionRefunded(
        UUID adminId,
        UUID transactionId,
        String note
    ) {
        if (paymentTransactions.findById(transactionId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment transaction not found");
        }
        var orderIds = paymentTransactions.findOrderIdsByTransactionId(transactionId);
        orderService.lockOrdersInOrder(orderIds);

        var tx = paymentTransactions.findLockedById(transactionId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment transaction not found"));

        if (refundRequests.hasPendingForTransaction(transactionId)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Transaction has pending refund requests; process them in the refund-to-wallet queue"
            );
        }

        var trimmedNote = note.trim();
        tx.markRefunded(adminId, trimmedNote, clock.instant());
        var saved = paymentTransactions.save(tx);

        for (var orderId : orderIds) {
            orderService.settleOrderRefund(adminId, orderId, trimmedNote);
        }

        configAudit.record(
            ConfigAuditEntity.PAYMENT_TRANSACTION,
            saved.getTxnRef(),
            "REFUND",
            "PENDING",
            "REFUNDED: " + trimmedNote,
            adminId
        );

        return toTransactionResponse(saved);
    }

    private PaymentTransactionResponse toTransactionResponse(PaymentTransaction tx) {
        var buyerEmail = "";
        var account = identityDirectory.findById(tx.getBuyerId()).orElse(null);
        if (account != null && account.email() != null) {
            buyerEmail = account.email();
        }
        var briefs = paymentTransactions.findOrderBriefsByTransactionId(tx.getId());
        return new PaymentTransactionResponse(
            tx.getId(),
            tx.getBuyerId(),
            buyerEmail,
            tx.getProvider(),
            tx.getTxnRef(),
            tx.getAmount(),
            tx.getReceivedAmount(),
            tx.getStatus().name(),
            tx.getBankCode(),
            tx.getAccountNumber(),
            tx.getBankTransactionId(),
            tx.getTransferContent(),
            tx.getPaidAt(),
            tx.getExpiresAt(),
            tx.getRefundStatus().name(),
            tx.getRefundAmount(),
            tx.alreadyRefundedAmount(),
            tx.getRefundReason(),
            tx.getRefundedAt(),
            tx.getRefundNote(),
            briefs,
            tx.getCreatedAt()
        );
    }
}
