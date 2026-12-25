package com.minhnbnt.fashionstore.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Table;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Table(schema = "payment", name = "refund_request")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class RefundRequest implements Persistable<UUID> {

    @Id
    private UUID id;

    private UUID buyerId;

    private RefundSourceType sourceType;

    private @Nullable UUID orderId;

    private @Nullable UUID returnRequestId;

    private @Nullable UUID transactionId;

    private long amount;

    private String reason;

    private RefundRequestStatus status;

    private String idempotencyKey;

    private @Nullable String adminNote;

    private @Nullable String rejectReason;

    private @Nullable UUID processedBy;

    private Instant createdAt;

    private @Nullable Instant processedAt;

    @Transient
    private boolean newRecord;

    public static RefundRequest create(
        UUID buyerId,
        RefundSourceType sourceType,
        @Nullable UUID orderId,
        @Nullable UUID returnRequestId,
        @Nullable UUID transactionId,
        long amount,
        String reason,
        String idempotencyKey,
        Instant now
    ) {
        if (amount <= 0L) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Refund amount must be positive");
        }
        return new RefundRequest(
            UUID.randomUUID(),
            buyerId,
            sourceType,
            orderId,
            returnRequestId,
            transactionId,
            amount,
            reason,
            RefundRequestStatus.PENDING,
            idempotencyKey,
            null,
            null,
            null,
            now,
            null,
            true
        );
    }

    public void markCredited(UUID adminId, String note, Instant now) {
        if (this.status != RefundRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request is not pending");
        }
        this.status = RefundRequestStatus.CREDITED_TO_WALLET;
        this.adminNote = note;
        this.processedBy = adminId;
        this.processedAt = now;
    }

    public void reject(UUID adminId, String reason, Instant now) {
        if (this.status != RefundRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request is not pending");
        }
        this.status = RefundRequestStatus.REJECTED;
        this.rejectReason = reason;
        this.processedBy = adminId;
        this.processedAt = now;
    }

    public void cancel(String reason, Instant now) {
        if (this.status != RefundRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request is not pending");
        }
        this.status = RefundRequestStatus.CANCELLED;
        this.adminNote = reason;
        this.processedAt = now;
    }

    public WalletTransactionType walletTransactionType() {
        return switch (this.sourceType) {
            case ORDER_CANCEL -> WalletTransactionType.REFUND_ORDER_CANCEL;
            case RETURN_VIETQR, RETURN_COD -> WalletTransactionType.REFUND_RETURN;
            case OVERPAYMENT -> WalletTransactionType.REFUND_OVERPAYMENT;
            case UNDERPAYMENT -> WalletTransactionType.REFUND_UNDERPAYMENT;
        };
    }

    public void markPersisted() {
        this.newRecord = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newRecord;
    }
}
