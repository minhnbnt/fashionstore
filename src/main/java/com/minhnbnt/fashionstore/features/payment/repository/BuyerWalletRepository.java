package com.minhnbnt.fashionstore.features.payment.repository;

import com.minhnbnt.fashionstore.model.BuyerWallet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class BuyerWalletRepository {

    private final JdbcClient jdbc;

    public Optional<BuyerWallet> findByBuyerId(UUID buyerId) {
        return jdbc.sql("SELECT * FROM payment.buyer_wallet WHERE buyer_id = :buyerId")
            .param("buyerId", buyerId)
            .query(BuyerWalletRepository::mapRow)
            .optional();
    }

    public void ensureExists(UUID buyerId) {
        jdbc.sql("""
                INSERT INTO payment.buyer_wallet (buyer_id)
                VALUES (:buyerId)
                ON CONFLICT (buyer_id) DO NOTHING
                """)
            .param("buyerId", buyerId)
            .update();
    }

    public Optional<BuyerWallet> findLockedByBuyerId(UUID buyerId) {
        return jdbc.sql("SELECT * FROM payment.buyer_wallet WHERE buyer_id = :buyerId FOR UPDATE")
            .param("buyerId", buyerId)
            .query(BuyerWalletRepository::mapRow)
            .optional();
    }

    public BuyerWallet save(BuyerWallet wallet) {
        var sql = """
            INSERT INTO payment.buyer_wallet (
                buyer_id, balance, bank_bin, bank_code, bank_name,
                bank_account, bank_holder, bank_verified_at, created_at, updated_at
            ) VALUES (
                :buyerId, :balance, :bankBin, :bankCode, :bankName,
                :bankAccount, :bankHolder, :bankVerifiedAt, :createdAt, :updatedAt
            )
            ON CONFLICT (buyer_id) DO UPDATE SET
                balance = EXCLUDED.balance,
                bank_bin = EXCLUDED.bank_bin,
                bank_code = EXCLUDED.bank_code,
                bank_name = EXCLUDED.bank_name,
                bank_account = EXCLUDED.bank_account,
                bank_holder = EXCLUDED.bank_holder,
                bank_verified_at = EXCLUDED.bank_verified_at,
                updated_at = EXCLUDED.updated_at
            """;

        jdbc.sql(sql)
            .param("buyerId", wallet.getBuyerId())
            .param("balance", wallet.getBalance())
            .param("bankBin", wallet.getBankBin())
            .param("bankCode", wallet.getBankCode())
            .param("bankName", wallet.getBankName())
            .param("bankAccount", wallet.getBankAccount())
            .param("bankHolder", wallet.getBankHolder())
            .param("bankVerifiedAt", utcOrNull(wallet.getBankVerifiedAt()))
            .param("createdAt", utcOf(wallet.getCreatedAt()))
            .param("updatedAt", utcOf(wallet.getUpdatedAt()))
            .update();

        wallet.markPersisted();
        return wallet;
    }

    private static BuyerWallet mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new BuyerWallet(
            Objects.requireNonNull(rs.getObject("buyer_id", UUID.class)),
            rs.getLong("balance"),
            rs.getString("bank_bin"),
            rs.getString("bank_code"),
            rs.getString("bank_name"),
            rs.getString("bank_account"),
            rs.getString("bank_holder"),
            nullableInstantOf(rs, "bank_verified_at"),
            instantOf(rs, "created_at"),
            instantOf(rs, "updated_at"),
            false
        );
    }

    private static Instant instantOf(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class)).toInstant();
    }

    private static @Nullable Instant nullableInstantOf(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        if (value == null) {
            return null;
        }
        return value.toInstant();
    }

    private static OffsetDateTime utcOf(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static @Nullable OffsetDateTime utcOrNull(@Nullable Instant instant) {
        if (instant == null) {
            return null;
        }
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
