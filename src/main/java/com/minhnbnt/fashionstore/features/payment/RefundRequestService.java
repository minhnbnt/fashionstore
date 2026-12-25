package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.wallet.RefundRequestResponse;
import com.minhnbnt.fashionstore.features.identity.UserProfileRepository;
import com.minhnbnt.fashionstore.features.notification.NotificationCategory;
import com.minhnbnt.fashionstore.features.notification.NotificationService;
import com.minhnbnt.fashionstore.features.order.repository.OrderRepository;
import com.minhnbnt.fashionstore.features.order.repository.OrderStatusHistoryRepository;
import com.minhnbnt.fashionstore.features.payment.repository.PaymentTransactionRepository;
import com.minhnbnt.fashionstore.features.payment.repository.RefundRequestRepository;
import com.minhnbnt.fashionstore.features.settings.ConfigAuditService;
import com.minhnbnt.fashionstore.model.ConfigAuditEntity;
import com.minhnbnt.fashionstore.model.Order;
import com.minhnbnt.fashionstore.model.OrderStatusHistory;
import com.minhnbnt.fashionstore.model.PaymentStatus;
import com.minhnbnt.fashionstore.model.PaymentTransaction;
import com.minhnbnt.fashionstore.model.RefundRequest;
import com.minhnbnt.fashionstore.model.RefundRequestStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.RefundStatus;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RefundRequestService {

    private static final String WALLET_LINK = "/account/wallet";

    private final RefundRequestRepository refundRequests;

    private final BuyerWalletService buyerWalletService;

    private final PaymentTransactionRepository paymentTransactions;

    private final OrderRepository orders;

    private final OrderStatusHistoryRepository orderHistories;

    private final UserProfileRepository users;

    private final ConfigAuditService configAudit;

    private final NotificationService notifications;

    private final Clock clock;

    @Transactional
    public boolean enqueue(
        UUID buyerId,
        RefundSourceType sourceType,
        @Nullable UUID orderId,
        @Nullable UUID returnRequestId,
        @Nullable UUID transactionId,
        long amount,
        String reason,
        String idempotencyKey
    ) {
        if (amount <= 0L) {
            return false;
        }
        var req = RefundRequest.create(
            buyerId,
            sourceType,
            orderId,
            returnRequestId,
            transactionId,
            amount,
            reason,
            idempotencyKey,
            clock.instant()
        );
        return refundRequests.tryInsert(req);
    }

    @Transactional
    public int cancelPendingUnderpayments(UUID transactionId, String reason) {
        var pending = refundRequests.findLockedPendingUnderpaymentsByTxId(transactionId);
        var now = clock.instant();
        for (var req : pending) {
            req.cancel(reason, now);
            refundRequests.save(req);
        }
        return pending.size();
    }

    @Transactional(readOnly = true)
    public List<RefundRequestResponse> listByOrderId(UUID orderId) {
        return refundRequests.findByOrderId(orderId).stream()
            .map(this::toResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public boolean hasPendingForTransaction(UUID transactionId) {
        return refundRequests.hasPendingForTransaction(transactionId);
    }

    @Transactional(readOnly = true)
    public boolean hasPendingForOrder(UUID orderId) {
        return refundRequests.hasPendingForOrder(orderId);
    }

    @Transactional(readOnly = true)
    public PageResponse<RefundRequestResponse> searchForAdmin(
        @Nullable RefundRequestStatus status,
        @Nullable RefundSourceType sourceType,
        @Nullable String q,
        int page,
        int size
    ) {
        var safePage = Math.max(0, page);
        var safeSize = Math.clamp(size, 1, 100);
        var items = refundRequests.searchForAdmin(status, sourceType, q, safePage, safeSize).stream()
            .map(this::toResponse)
            .toList();
        var total = refundRequests.countForAdmin(status, sourceType, q);
        return new PageResponse<>(items, total, safePage, safeSize);
    }

    @Transactional
    public RefundRequestResponse approveToWallet(UUID adminId, UUID refundRequestId, String note) {
        var trimmedNote = requireLength(note, "Admin note");
        var existing = refundRequests.findById(refundRequestId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Refund request not found"));
        if (existing.getStatus() != RefundRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request is not pending");
        }

        // Lock order: order -> payment_transaction -> buyer_wallet -> refund_request
        Order lockedOrder = null;
        if (existing.getOrderId() != null) {
            lockedOrder = orders.findLockedById(existing.getOrderId()).orElse(null);
        }

        PaymentTransaction lockedTx = null;
        if (existing.getTransactionId() != null) {
            lockedTx = paymentTransactions.findLockedById(existing.getTransactionId()).orElse(null);
        }

        // Fail fast before crediting wallet if linked transaction no longer holds enough pending refund.
        if (lockedTx != null
            && (lockedTx.getRefundStatus() != RefundStatus.PENDING
                || lockedTx.getRefundAmount() < existing.getAmount())) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Linked payment transaction is not pending sufficient refund amount"
            );
        }

        var req = refundRequests.findLockedById(refundRequestId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Refund request not found"));
        if (req.getStatus() != RefundRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request is not pending");
        }
        var oldSnap = Map.of("status", req.getStatus().name(), "amount", req.getAmount());
        var now = clock.instant();
        req.markCredited(adminId, trimmedNote, now);
        var saved = refundRequests.save(req);

        buyerWalletService.creditRefundInTx(
            saved.getBuyerId(),
            saved.walletTransactionType(),
            saved.getAmount(),
            saved.getId(),
            "refund:req:" + saved.getId(),
            saved.getReason(),
            adminId
        );

        if (lockedTx != null) {
            lockedTx.settlePartialRefund(saved.getAmount(), adminId, trimmedNote, now);
            paymentTransactions.save(lockedTx);
        }

        if (lockedOrder != null && lockedOrder.getPaymentStatus() == PaymentStatus.REFUND_PENDING) {
            lockedOrder.markRefunded();
            orders.save(lockedOrder);
            orderHistories.save(OrderStatusHistory.record(
                lockedOrder.getId(),
                lockedOrder.getStatus(),
                lockedOrder.getStatus(),
                adminId,
                "Đã hoàn về ví khách hàng: " + trimmedNote
            ));
        }

        var newSnap = Map.of(
            "status", saved.getStatus().name(),
            "amount", saved.getAmount(),
            "adminNote", trimmedNote
        );
        configAudit.record(
            ConfigAuditEntity.PAYMENT_TRANSACTION,
            saved.getId().toString(),
            "BUYER_REFUND_APPROVE",
            oldSnap,
            newSnap,
            adminId
        );

        notifications.create(
            Set.of(saved.getBuyerId()),
            NotificationCategory.ORDER,
            "WALLET_REFUNDED",
            "Đã hoàn tiền vào ví",
            "Khoản hoàn tiền " + formatVnd(saved.getAmount()) + " đã được cộng vào ví của bạn.",
            WALLET_LINK,
            saved.getId()
        );

        return toResponse(saved);
    }

    @Transactional
    public RefundRequestResponse reject(UUID adminId, UUID refundRequestId, String reason) {
        var trimmedReason = requireLength(reason, "Reject reason");
        var existing = refundRequests.findById(refundRequestId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Refund request not found"));
        if (existing.getStatus() != RefundRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request is not pending");
        }

        // Lock order: order -> payment_transaction -> refund_request
        Order lockedOrder = null;
        if (existing.getOrderId() != null) {
            lockedOrder = orders.findLockedById(existing.getOrderId()).orElse(null);
        }

        PaymentTransaction lockedTx = null;
        if (existing.getTransactionId() != null) {
            lockedTx = paymentTransactions.findLockedById(existing.getTransactionId()).orElse(null);
        }

        var req = refundRequests.findLockedById(refundRequestId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Refund request not found"));
        var oldSnap = Map.of("status", req.getStatus().name(), "amount", req.getAmount());
        var now = clock.instant();
        req.reject(adminId, trimmedReason, now);
        var saved = refundRequests.save(req);

        if (lockedTx != null) {
            lockedTx.releasePendingRefund(saved.getAmount(), now);
            paymentTransactions.save(lockedTx);
        }

        if (lockedOrder != null
            && lockedOrder.getPaymentStatus() == PaymentStatus.REFUND_PENDING
            && !refundRequests.hasPendingForOrder(lockedOrder.getId())) {
            lockedOrder.revertPendingRefund();
            orders.save(lockedOrder);
            orderHistories.save(OrderStatusHistory.record(
                lockedOrder.getId(),
                lockedOrder.getStatus(),
                lockedOrder.getStatus(),
                adminId,
                "Từ chối hoàn tiền về ví: " + trimmedReason
            ));
        }

        var newSnap = Map.of(
            "status", saved.getStatus().name(),
            "amount", saved.getAmount(),
            "rejectReason", trimmedReason
        );
        configAudit.record(
            ConfigAuditEntity.PAYMENT_TRANSACTION,
            saved.getId().toString(),
            "BUYER_REFUND_REJECT",
            oldSnap,
            newSnap,
            adminId
        );

        notifications.create(
            Set.of(saved.getBuyerId()),
            NotificationCategory.ORDER,
            "WALLET_REFUND_REJECTED",
            "Yêu cầu hoàn tiền bị từ chối",
            "Yêu cầu hoàn tiền " + formatVnd(saved.getAmount()) + " đã bị từ chối: " + trimmedReason,
            WALLET_LINK,
            saved.getId()
        );

        return toResponse(saved);
    }

    private RefundRequestResponse toResponse(RefundRequest req) {
        var profile = users.findById(req.getBuyerId()).orElse(null);
        var buyerEmail = profile != null && profile.getEmail() != null ? profile.getEmail() : "";
        var buyerName = profile != null && profile.getDisplayName() != null ? profile.getDisplayName() : "";

        String orderCode = null;
        if (req.getOrderId() != null) {
            orderCode = orders.findById(req.getOrderId()).map(Order::getCode).orElse(null);
        }

        String txnRef = null;
        if (req.getTransactionId() != null) {
            txnRef = paymentTransactions.findById(req.getTransactionId())
                .map(PaymentTransaction::getTxnRef)
                .orElse(null);
        }

        return new RefundRequestResponse(
            req.getId(),
            req.getBuyerId(),
            buyerEmail,
            buyerName,
            req.getSourceType().name(),
            req.getOrderId(),
            orderCode,
            req.getReturnRequestId(),
            req.getTransactionId(),
            txnRef,
            req.getAmount(),
            req.getReason(),
            req.getStatus().name(),
            req.getAdminNote(),
            req.getRejectReason(),
            req.getCreatedAt(),
            req.getProcessedAt()
        );
    }

    private static String requireLength(@Nullable String value, String fieldName) {
        var trimmed = value == null ? "" : value.trim();
        if (trimmed.length() < 5 || trimmed.length() > 500) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                fieldName + " must be between 5 and 500 characters"
            );
        }
        return trimmed;
    }

    private static String formatVnd(long amount) {
        return String.format(Locale.ROOT, "%,d", amount).replace(',', '.') + " VND";
    }
}
