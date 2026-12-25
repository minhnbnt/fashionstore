package com.minhnbnt.fashionstore.features.payment.repository;

import com.minhnbnt.fashionstore.model.BuyerWalletTransaction;
import com.minhnbnt.fashionstore.model.WalletTransactionType;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class BuyerWalletTransactionRepository {

    private final JdbcClient jdbc;

    public boolean tryInsert(BuyerWalletTransaction tx) {
        var sql = """
            INSERT INTO payment.buyer_wallet_transaction (
                id, buyer_id, type, amount, balance_after,
                reference_type, reference_id, idempotency_key,
                description, created_by, created_at
            ) VALUES (
                :id, :buyerId, :type, :amount, :balanceAfter,
                :referenceType, :referenceId, :idempotencyKey,
                :description, :createdBy, :createdAt
            )
            ON CONFLICT (idempotency_key) DO NOTHING
            """;

        var updated = jdbc.sql(sql)
            .param("id", tx.getId())
            .param("buyerId", tx.getBuyerId())
            .param("type", tx.getType().name())
            .param("amount", tx.getAmount())
            .param("balanceAfter", tx.getBalanceAfter())
            .param("referenceType", tx.getReferenceType())
            .param("referenceId", tx.getReferenceId())
            .param("idempotencyKey", tx.getIdempotencyKey())
            .param("description", tx.getDescription())
            .param("createdBy", tx.getCreatedBy())
            .param("createdAt", utcOf(tx.getCreatedAt()))
            .update();

        if (updated == 1) {
            tx.markPersisted();
            return true;
        }
        return false;
    }

    public long sumTotalRefunded(UUID buyerId) {
        var sql = """
            SELECT COALESCE(SUM(amount), 0)::bigint
            FROM payment.buyer_wallet_transaction
            WHERE buyer_id = :buyerId
              AND type IN ('REFUND_ORDER_CANCEL', 'REFUND_RETURN', 'REFUND_OVERPAYMENT', 'REFUND_UNDERPAYMENT')
            """;
        return jdbc.sql(sql)
            .param("buyerId", buyerId)
            .query(Long.class)
            .single();
    }

    public List<BuyerWalletTransaction> findPageByBuyer(
        UUID buyerId,
        @Nullable WalletTransactionType type,
        int page,
        int size
    ) {
        var params = new HashMap<String, Object>();
        params.put("buyerId", buyerId);
        var sql = new StringBuilder("""
            SELECT * FROM payment.buyer_wallet_transaction
            WHERE buyer_id = :buyerId
            """);
        if (type != null) {
            sql.append(" AND type = :type");
            params.put("type", type.name());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        return jdbc.sql(sql.toString())
            .params(params)
            .param("limit", size)
            .param("offset", (long) page * size)
            .query(BuyerWalletTransactionRepository::mapRow)
            .list();
    }

    public long countByBuyer(UUID buyerId, @Nullable WalletTransactionType type) {
        var params = new HashMap<String, Object>();
        params.put("buyerId", buyerId);
        var sql = new StringBuilder("""
            SELECT COUNT(*) FROM payment.buyer_wallet_transaction
            WHERE buyer_id = :buyerId
            """);
        if (type != null) {
            sql.append(" AND type = :type");
            params.put("type", type.name());
        }
        return jdbc.sql(sql.toString())
            .params(params)
            .query(Long.class)
            .single();
    }

    private static BuyerWalletTransaction mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new BuyerWalletTransaction(
            Objects.requireNonNull(rs.getObject("id", UUID.class)),
            Objects.requireNonNull(rs.getObject("buyer_id", UUID.class)),
            WalletTransactionType.valueOf(Objects.requireNonNull(rs.getString("type"))),
            rs.getLong("amount"),
            rs.getLong("balance_after"),
            Objects.requireNonNull(rs.getString("reference_type")),
            Objects.requireNonNull(rs.getObject("reference_id", UUID.class)),
            Objects.requireNonNull(rs.getString("idempotency_key")),
            Objects.requireNonNull(rs.getString("description")),
            rs.getObject("created_by", UUID.class),
            instantOf(rs, "created_at"),
            false
        );
    }

    private static Instant instantOf(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class)).toInstant();
    }

    private static OffsetDateTime utcOf(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
