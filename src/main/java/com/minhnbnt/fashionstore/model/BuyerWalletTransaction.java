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

@Table(schema = "payment", name = "buyer_wallet_transaction")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class BuyerWalletTransaction implements Persistable<UUID> {

    @Id
    private UUID id;

    private UUID buyerId;

    private WalletTransactionType type;

    private long amount;

    private long balanceAfter;

    private String referenceType;

    private UUID referenceId;

    private String idempotencyKey;

    private String description;

    private @Nullable UUID createdBy;

    private Instant createdAt;

    @Transient
    private boolean newRecord;

    public static BuyerWalletTransaction create(
        UUID buyerId,
        WalletTransactionType type,
        long amount,
        long balanceAfter,
        String referenceType,
        UUID referenceId,
        String idempotencyKey,
        String description,
        @Nullable UUID createdBy,
        Instant now
    ) {
        if (amount == 0L || balanceAfter < 0L) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid wallet transaction amount or balance"
            );
        }
        return new BuyerWalletTransaction(
            UUID.randomUUID(),
            buyerId,
            type,
            amount,
            balanceAfter,
            referenceType,
            referenceId,
            idempotencyKey,
            description,
            createdBy,
            now,
            true
        );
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
