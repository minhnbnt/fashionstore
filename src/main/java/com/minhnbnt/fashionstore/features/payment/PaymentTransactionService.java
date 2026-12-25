package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.dto.payment.PaymentGatewayResponse;
import com.minhnbnt.fashionstore.dto.payment.VietQrOrderBrief;
import com.minhnbnt.fashionstore.dto.payment.VietQrSessionResponse;
import com.minhnbnt.fashionstore.features.payment.repository.PaymentTransactionRepository;
import com.minhnbnt.fashionstore.model.Order;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.PaymentTransaction;
import com.minhnbnt.fashionstore.model.PaymentTransactionStatus;
import com.minhnbnt.fashionstore.model.RefundStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentTransactionService {

    private final PaymentTransactionRepository transactions;

    private final PaymentGatewayService paymentGateways;

    @Transactional
    public PaymentTransaction createSession(UUID buyerId, List<Order> orders, Instant expiresAt) {
        if (orders.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Orders list must not be empty");
        }

        var gateway = paymentGateways.requireActiveVietQrGateway();
        var bankBin = Objects.requireNonNull(gateway.getBankBin());
        var accountNumber = Objects.requireNonNull(gateway.getAccountNumber());
        var accountName = Objects.requireNonNull(gateway.getAccountName());

        var bankCode = gateway.getBankCode();
        if (bankCode == null || bankCode.isBlank()) {
            bankCode = bankBin;
        }

        var totalAmount = 0L;
        var orderIds = new ArrayList<UUID>(orders.size());
        for (var order : orders) {
            totalAmount += order.getTotal();
            orderIds.add(order.getId());
        }

        var txnRef = generateUniqueTxnRef();
        var qrImageUrl = VietQrUrlBuilder.buildQrImageUrl(
            bankBin,
            accountNumber,
            accountName,
            totalAmount,
            txnRef
        );

        var tx = PaymentTransaction.create(
            buyerId,
            txnRef,
            totalAmount,
            bankBin,
            bankCode,
            accountNumber,
            accountName,
            qrImageUrl,
            expiresAt
        );
        var saved = transactions.save(tx);
        transactions.linkOrders(saved.getId(), orderIds);
        return saved;
    }

    @Transactional(readOnly = true)
    public Optional<PaymentTransaction> findById(UUID id) {
        return transactions.findById(id);
    }

    @Transactional(readOnly = true)
    public List<UUID> findOrderIdsByTransactionId(UUID transactionId) {
        return transactions.findOrderIdsByTransactionId(transactionId);
    }

    @Transactional(readOnly = true)
    public List<VietQrOrderBrief> findOrderBriefsByTransactionId(UUID transactionId) {
        return transactions.findOrderBriefsByTransactionId(transactionId);
    }

    @Transactional(readOnly = true)
    public Optional<PaymentTransaction> findByTxnRef(String txnRef) {
        return transactions.findByTxnRef(txnRef);
    }

    @Transactional
    public Optional<PaymentTransaction> findLockedByTxnRef(String txnRef) {
        return transactions.findLockedByTxnRef(txnRef);
    }

    @Transactional
    public Optional<PaymentTransaction> findLockedById(UUID id) {
        return transactions.findLockedById(id);
    }

    @Transactional
    public Optional<UUID> recordTransferReturningId(
        UUID transactionId,
        String provider,
        @Nullable String bankTransactionId,
        long amount,
        @Nullable String transferContent,
        @Nullable String rawPayload
    ) {
        return transactions.recordTransferReturningId(
            transactionId, provider, bankTransactionId, amount, transferContent, rawPayload
        );
    }

    @Transactional
    public boolean tryRecordTransfer(
        UUID transactionId,
        String provider,
        @Nullable String bankTransactionId,
        long amount,
        @Nullable String transferContent,
        @Nullable String rawPayload
    ) {
        return transactions.tryRecordTransfer(
            transactionId, provider, bankTransactionId, amount, transferContent, rawPayload
        );
    }

    @Transactional(readOnly = true)
    public List<PaymentTransaction> searchForAdmin(
        @Nullable PaymentTransactionStatus status,
        @Nullable RefundStatus refundStatus,
        @Nullable String q,
        int page,
        int size
    ) {
        return transactions.searchForAdmin(status, refundStatus, q, page, size);
    }

    @Transactional(readOnly = true)
    public long countForAdmin(
        @Nullable PaymentTransactionStatus status,
        @Nullable RefundStatus refundStatus,
        @Nullable String q
    ) {
        return transactions.countForAdmin(status, refundStatus, q);
    }

    @Transactional
    public PaymentTransaction save(PaymentTransaction tx) {
        return transactions.save(tx);
    }

    @Transactional
    public Optional<PaymentTransaction> findPendingSessionForOrder(UUID orderId, Instant now) {
        var list = transactions.findLockedTransactionsByOrderId(orderId);
        for (var tx : list) {
            if (tx.getStatus() == PaymentTransactionStatus.PENDING) {
                if (tx.getExpiresAt().isAfter(now)) {
                    return Optional.of(tx);
                }
                tx.markExpired(now);
                transactions.save(tx);
            }
        }
        return Optional.empty();
    }

    @Transactional
    public void expirePendingSessionsForOrder(UUID orderId, Instant now) {
        var list = transactions.findTransactionsByOrderId(orderId);
        for (var tx : list) {
            if (tx.getStatus() == PaymentTransactionStatus.PENDING) {
                var locked = transactions.findLockedById(tx.getId()).orElse(null);
                if (locked != null && locked.getStatus() == PaymentTransactionStatus.PENDING) {
                    locked.markExpired(now);
                    transactions.save(locked);
                }
            }
        }
    }

    @Transactional(readOnly = true)
    public @Nullable UUID findSuccessTransactionIdForOrder(UUID orderId) {
        var list = transactions.findTransactionsByOrderId(orderId);
        for (var tx : list) {
            if (tx.getStatus() == PaymentTransactionStatus.SUCCESS) {
                return tx.getId();
            }
        }
        return null;
    }

    @Transactional
    public boolean flagOrderRefund(UUID orderId, long refundAmount, String reason) {
        if (refundAmount <= 0) {
            return false;
        }
        var list = transactions.findTransactionsByOrderId(orderId);
        for (var tx : list) {
            if (tx.getStatus() == PaymentTransactionStatus.SUCCESS) {
                var locked = transactions.findLockedById(tx.getId()).orElse(null);
                if (locked != null) {
                    locked.addRefund(refundAmount, reason, Instant.now());
                    transactions.save(locked);
                    return true;
                }
            }
        }
        log.warn(
            "No successful online payment transaction found to flag refund of {} VND for order {}",
            refundAmount,
            orderId
        );
        return false;
    }

    @Transactional(readOnly = true)
    public VietQrSessionResponse getSessionForViewer(String txnRef, UUID viewerId, boolean isAdmin) {
        var tx = transactions.findByTxnRef(txnRef)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment transaction not found"));

        if (!isAdmin && !tx.getBuyerId().equals(viewerId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment transaction not found");
        }

        return toSessionResponse(tx);
    }

    @Transactional(readOnly = true)
    public VietQrSessionResponse toSessionResponse(PaymentTransaction tx) {
        var briefs = transactions.findOrderBriefsByTransactionId(tx.getId());
        var vietQrConfig = findVietQrGatewayResponse();

        var bankName = tx.getBankCode();
        var sandboxMode = vietQrConfig.sandboxMode();
        var configuredBankName = vietQrConfig.bankName();
        if (configuredBankName != null && !configuredBankName.isBlank()) {
            bankName = configuredBankName;
        }

        long refundedAmount = tx.alreadyRefundedAmount();
        long effectiveHeld = Math.max(0L, tx.getReceivedAmount() - refundedAmount);
        boolean awaitingMorePayment = tx.getStatus() == PaymentTransactionStatus.PENDING
            || tx.getStatus() == PaymentTransactionStatus.UNDERPAID;
        long remainingAmount = awaitingMorePayment ? Math.max(0L, tx.getAmount() - effectiveHeld) : 0L;

        return new VietQrSessionResponse(
            tx.getId(),
            tx.getTxnRef(),
            tx.getStatus().name(),
            tx.getAmount(),
            tx.getReceivedAmount(),
            tx.getBankBin(),
            tx.getBankCode(),
            bankName,
            tx.getAccountNumber(),
            tx.getAccountName(),
            tx.getQrImageUrl(),
            tx.getExpiresAt(),
            tx.getPaidAt(),
            sandboxMode,
            tx.getRefundStatus().name(),
            tx.getRefundAmount(),
            refundedAmount,
            remainingAmount,
            tx.getRefundReason(),
            briefs
        );
    }

    private PaymentGatewayResponse findVietQrGatewayResponse() {
        for (var g : paymentGateways.list()) {
            if (PaymentMethod.VIETQR.name().equals(g.code())) {
                return g;
            }
        }
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "VietQR gateway configuration missing");
    }

    private String generateUniqueTxnRef() {
        for (int attempt = 0; attempt < 5; attempt++) {
            var candidate = VietQrUrlBuilder.generateTxnRef();
            if (transactions.findByTxnRef(candidate).isEmpty()) {
                return candidate;
            }
        }
        return VietQrUrlBuilder.generateTxnRef();
    }
}
