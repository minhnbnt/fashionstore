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

@Table(schema = "payment", name = "buyer_wallet")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class BuyerWallet implements Persistable<UUID> {

    @Id
    private UUID buyerId;

    private long balance;

    private @Nullable String bankBin;

    private @Nullable String bankCode;

    private @Nullable String bankName;

    private @Nullable String bankAccount;

    private @Nullable String bankHolder;

    private @Nullable Instant bankVerifiedAt;

    private Instant createdAt;

    private Instant updatedAt;

    @Transient
    private boolean newRecord;

    public static BuyerWallet create(UUID buyerId, Instant now) {
        return new BuyerWallet(
            buyerId,
            0L,
            null,
            null,
            null,
            null,
            null,
            null,
            now,
            now,
            true
        );
    }

    public void credit(long amount, Instant now) {
        if (amount <= 0L) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Credit amount must be positive");
        }
        this.balance = this.balance + amount;
        this.updatedAt = now;
    }

    public void debit(long amount, Instant now) {
        if (amount <= 0L) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debit amount must be positive");
        }
        if (amount > this.balance) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Insufficient wallet balance");
        }
        this.balance = this.balance - amount;
        this.updatedAt = now;
    }

    public void updateVerifiedBankAccount(
        String bankBin,
        String bankCode,
        String bankName,
        String bankAccount,
        String bankHolder,
        Instant verifiedAt
    ) {
        this.bankBin = bankBin;
        this.bankCode = bankCode;
        this.bankName = bankName;
        this.bankAccount = bankAccount;
        this.bankHolder = bankHolder;
        this.bankVerifiedAt = verifiedAt;
        this.updatedAt = verifiedAt;
    }

    public boolean hasVerifiedBankAccount() {
        return bankVerifiedAt != null
            && bankBin != null && !bankBin.isBlank()
            && bankAccount != null && !bankAccount.isBlank()
            && bankHolder != null && !bankHolder.isBlank();
    }

    public void markPersisted() {
        this.newRecord = false;
    }

    @Override
    public UUID getId() {
        return buyerId;
    }

    @Override
    public boolean isNew() {
        return newRecord;
    }
}
