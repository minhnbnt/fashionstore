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

@Table(schema = "payment", name = "buyer_withdrawal")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class BuyerWithdrawal implements Persistable<UUID> {

    public static final long MIN_AMOUNT = 50_000L;

    @Id
    private UUID id;

    private UUID buyerId;

    private long amount;

    private String bankBin;

    private @Nullable String bankCode;

    private String bankName;

    private String bankAccount;

    private String bankHolder;

    private BuyerWithdrawalStatus status;

    private @Nullable String adminNote;

    private @Nullable String rejectReason;

    private @Nullable UUID processedBy;

    private Instant createdAt;

    private @Nullable Instant processedAt;

    @Transient
    private boolean newRecord;

    public static BuyerWithdrawal request(
        UUID buyerId,
        long amount,
        String bankBin,
        @Nullable String bankCode,
        String bankName,
        String bankAccount,
        String bankHolder,
        Instant now
    ) {
        if (amount < MIN_AMOUNT) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Minimum withdrawal amount is " + MIN_AMOUNT
            );
        }
        return new BuyerWithdrawal(
            UUID.randomUUID(),
            buyerId,
            amount,
            bankBin,
            bankCode,
            bankName,
            bankAccount,
            bankHolder,
            BuyerWithdrawalStatus.REQUESTED,
            null,
            null,
            null,
            now,
            null,
            true
        );
    }

    public void complete(UUID adminId, String note, Instant now) {
        if (this.status != BuyerWithdrawalStatus.REQUESTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Withdrawal is not in REQUESTED status");
        }
        this.status = BuyerWithdrawalStatus.COMPLETED;
        this.adminNote = note;
        this.processedBy = adminId;
        this.processedAt = now;
    }

    public void reject(UUID adminId, String reason, Instant now) {
        if (this.status != BuyerWithdrawalStatus.REQUESTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Withdrawal is not in REQUESTED status");
        }
        this.status = BuyerWithdrawalStatus.REJECTED;
        this.rejectReason = reason;
        this.processedBy = adminId;
        this.processedAt = now;
    }

    public void cancelByBuyer(Instant now) {
        if (this.status != BuyerWithdrawalStatus.REQUESTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Withdrawal is not in REQUESTED status");
        }
        this.status = BuyerWithdrawalStatus.CANCELLED;
        this.processedAt = now;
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
