package com.minhnbnt.fashionstore.features.payment.repository;

import com.minhnbnt.fashionstore.infrastructure.SqlLike;
import com.minhnbnt.fashionstore.model.BuyerWithdrawal;
import com.minhnbnt.fashionstore.model.BuyerWithdrawalStatus;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class BuyerWithdrawalRepository {

    private final JdbcClient jdbc;

    public BuyerWithdrawal save(BuyerWithdrawal withdrawal) {
        var sql = """
            INSERT INTO payment.buyer_withdrawal (
                id, buyer_id, amount, bank_bin, bank_code, bank_name,
                bank_account, bank_holder, status,
                admin_note, reject_reason, processed_by, created_at, processed_at
            ) VALUES (
                :id, :buyerId, :amount, :bankBin, :bankCode, :bankName,
                :bankAccount, :bankHolder, :status,
                :adminNote, :rejectReason, :processedBy, :createdAt, :processedAt
            )
            ON CONFLICT (id) DO UPDATE SET
                status = EXCLUDED.status,
                admin_note = EXCLUDED.admin_note,
                reject_reason = EXCLUDED.reject_reason,
                processed_by = EXCLUDED.processed_by,
                processed_at = EXCLUDED.processed_at
            """;

        jdbc.sql(sql)
            .param("id", withdrawal.getId())
            .param("buyerId", withdrawal.getBuyerId())
            .param("amount", withdrawal.getAmount())
            .param("bankBin", withdrawal.getBankBin())
            .param("bankCode", withdrawal.getBankCode())
            .param("bankName", withdrawal.getBankName())
            .param("bankAccount", withdrawal.getBankAccount())
            .param("bankHolder", withdrawal.getBankHolder())
            .param("status", withdrawal.getStatus().name())
            .param("adminNote", withdrawal.getAdminNote())
            .param("rejectReason", withdrawal.getRejectReason())
            .param("processedBy", withdrawal.getProcessedBy())
            .param("createdAt", utcOf(withdrawal.getCreatedAt()))
            .param("processedAt", utcOrNull(withdrawal.getProcessedAt()))
            .update();

        withdrawal.markPersisted();
        return withdrawal;
    }

    public Optional<BuyerWithdrawal> findById(UUID id) {
        return jdbc.sql("SELECT * FROM payment.buyer_withdrawal WHERE id = :id")
            .param("id", id)
            .query(BuyerWithdrawalRepository::mapRow)
            .optional();
    }

    public Optional<BuyerWithdrawal> findLockedById(UUID id) {
        return jdbc.sql("SELECT * FROM payment.buyer_withdrawal WHERE id = :id FOR UPDATE")
            .param("id", id)
            .query(BuyerWithdrawalRepository::mapRow)
            .optional();
    }

    public long sumRequestedAmount(UUID buyerId) {
        var sql = """
            SELECT COALESCE(SUM(amount), 0)::bigint
            FROM payment.buyer_withdrawal
            WHERE buyer_id = :buyerId
              AND status = 'REQUESTED'
            """;
        return jdbc.sql(sql)
            .param("buyerId", buyerId)
            .query(Long.class)
            .single();
    }

    public List<BuyerWithdrawal> findPageByBuyer(UUID buyerId, int page, int size) {
        return jdbc.sql("""
                SELECT * FROM payment.buyer_withdrawal
                WHERE buyer_id = :buyerId
                ORDER BY created_at DESC, id DESC
                LIMIT :limit OFFSET :offset
                """)
            .param("buyerId", buyerId)
            .param("limit", size)
            .param("offset", (long) page * size)
            .query(BuyerWithdrawalRepository::mapRow)
            .list();
    }

    public long countByBuyer(UUID buyerId) {
        return jdbc.sql("SELECT COUNT(*) FROM payment.buyer_withdrawal WHERE buyer_id = :buyerId")
            .param("buyerId", buyerId)
            .query(Long.class)
            .single();
    }

    public List<BuyerWithdrawal> searchForAdmin(
        @Nullable BuyerWithdrawalStatus status,
        @Nullable String q,
        int page,
        int size
    ) {
        var where = adminWhereOf(status, q);
        var sql = "SELECT bw.* FROM payment.buyer_withdrawal bw WHERE " + where.sql()
            + " ORDER BY bw.created_at DESC, bw.id DESC LIMIT :limit OFFSET :offset";
        return jdbc.sql(sql)
            .params(where.params())
            .param("limit", size)
            .param("offset", (long) page * size)
            .query(BuyerWithdrawalRepository::mapRow)
            .list();
    }

    public long countForAdmin(@Nullable BuyerWithdrawalStatus status, @Nullable String q) {
        var where = adminWhereOf(status, q);
        var sql = "SELECT COUNT(*) FROM payment.buyer_withdrawal bw WHERE " + where.sql();
        return jdbc.sql(sql)
            .params(where.params())
            .query(Long.class)
            .single();
    }

    private record AdminFilterWhere(String sql, Map<String, Object> params) {
    }

    private static AdminFilterWhere adminWhereOf(
        @Nullable BuyerWithdrawalStatus status,
        @Nullable String q
    ) {
        var clauses = new ArrayList<String>();
        var params = new HashMap<String, Object>();
        clauses.add("TRUE");

        if (status != null) {
            clauses.add("bw.status = :status");
            params.put("status", status.name());
        }
        if (q != null && !q.isBlank()) {
            clauses.add("""
                (bw.bank_account ILIKE :q
                 OR bw.bank_holder ILIKE :q
                 OR bw.bank_name ILIKE :q
                 OR EXISTS (
                     SELECT 1
                     FROM identity.user_profile u
                     WHERE u.id = bw.buyer_id
                       AND (u.email ILIKE :q OR u.display_name ILIKE :q)
                 ))""");
            params.put("q", SqlLike.contains(q));
        }

        return new AdminFilterWhere(String.join(" AND ", clauses), params);
    }

    private static BuyerWithdrawal mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new BuyerWithdrawal(
            Objects.requireNonNull(rs.getObject("id", UUID.class)),
            Objects.requireNonNull(rs.getObject("buyer_id", UUID.class)),
            rs.getLong("amount"),
            Objects.requireNonNull(rs.getString("bank_bin")),
            rs.getString("bank_code"),
            Objects.requireNonNull(rs.getString("bank_name")),
            Objects.requireNonNull(rs.getString("bank_account")),
            Objects.requireNonNull(rs.getString("bank_holder")),
            BuyerWithdrawalStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
            rs.getString("admin_note"),
            rs.getString("reject_reason"),
            rs.getObject("processed_by", UUID.class),
            instantOf(rs, "created_at"),
            nullableInstantOf(rs, "processed_at"),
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
