package com.minhnbnt.fashionstore.features.payment.repository;

import com.minhnbnt.fashionstore.infrastructure.SqlLike;
import com.minhnbnt.fashionstore.model.RefundRequest;
import com.minhnbnt.fashionstore.model.RefundRequestStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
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
public class RefundRequestRepository {

    private final JdbcClient jdbc;

    public boolean tryInsert(RefundRequest req) {
        var sql = """
            INSERT INTO payment.refund_request (
                id, buyer_id, source_type, order_id, return_request_id, transaction_id,
                amount, reason, status, idempotency_key,
                admin_note, reject_reason, processed_by, created_at, processed_at
            ) VALUES (
                :id, :buyerId, :sourceType, :orderId, :returnRequestId, :transactionId,
                :amount, :reason, :status, :idempotencyKey,
                :adminNote, :rejectReason, :processedBy, :createdAt, :processedAt
            )
            ON CONFLICT (idempotency_key) DO NOTHING
            """;

        var updated = jdbc.sql(sql)
            .param("id", req.getId())
            .param("buyerId", req.getBuyerId())
            .param("sourceType", req.getSourceType().name())
            .param("orderId", req.getOrderId())
            .param("returnRequestId", req.getReturnRequestId())
            .param("transactionId", req.getTransactionId())
            .param("amount", req.getAmount())
            .param("reason", req.getReason())
            .param("status", req.getStatus().name())
            .param("idempotencyKey", req.getIdempotencyKey())
            .param("adminNote", req.getAdminNote())
            .param("rejectReason", req.getRejectReason())
            .param("processedBy", req.getProcessedBy())
            .param("createdAt", utcOf(req.getCreatedAt()))
            .param("processedAt", utcOrNull(req.getProcessedAt()))
            .update();

        if (updated == 1) {
            req.markPersisted();
            return true;
        }
        return false;
    }

    public Optional<RefundRequest> findById(UUID id) {
        return jdbc.sql("SELECT * FROM payment.refund_request WHERE id = :id")
            .param("id", id)
            .query(RefundRequestRepository::mapRow)
            .optional();
    }

    public Optional<RefundRequest> findLockedById(UUID id) {
        return jdbc.sql("SELECT * FROM payment.refund_request WHERE id = :id FOR UPDATE")
            .param("id", id)
            .query(RefundRequestRepository::mapRow)
            .optional();
    }

    public List<RefundRequest> findByOrderId(UUID orderId) {
        return jdbc.sql("""
                SELECT * FROM payment.refund_request
                WHERE order_id = :orderId
                ORDER BY created_at DESC, id DESC
                """)
            .param("orderId", orderId)
            .query(RefundRequestRepository::mapRow)
            .list();
    }

    public boolean hasPendingForTransaction(UUID transactionId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM payment.refund_request
                    WHERE transaction_id = :transactionId
                      AND status = 'PENDING'
                )
                """)
            .param("transactionId", transactionId)
            .query(Boolean.class)
            .single();
    }

    public boolean hasPendingForOrder(UUID orderId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM payment.refund_request
                    WHERE order_id = :orderId
                      AND status = 'PENDING'
                )
                """)
            .param("orderId", orderId)
            .query(Boolean.class)
            .single();
    }

    public List<RefundRequest> findLockedPendingUnderpaymentsByTxId(UUID transactionId) {
        return jdbc.sql("""
                SELECT * FROM payment.refund_request
                WHERE transaction_id = :txId
                  AND source_type = 'UNDERPAYMENT'
                  AND status = 'PENDING'
                ORDER BY id ASC
                FOR UPDATE
                """)
            .param("txId", transactionId)
            .query(RefundRequestRepository::mapRow)
            .list();
    }

    public RefundRequest save(RefundRequest req) {
        var sql = """
            INSERT INTO payment.refund_request (
                id, buyer_id, source_type, order_id, return_request_id, transaction_id,
                amount, reason, status, idempotency_key,
                admin_note, reject_reason, processed_by, created_at, processed_at
            ) VALUES (
                :id, :buyerId, :sourceType, :orderId, :returnRequestId, :transactionId,
                :amount, :reason, :status, :idempotencyKey,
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
            .param("id", req.getId())
            .param("buyerId", req.getBuyerId())
            .param("sourceType", req.getSourceType().name())
            .param("orderId", req.getOrderId())
            .param("returnRequestId", req.getReturnRequestId())
            .param("transactionId", req.getTransactionId())
            .param("amount", req.getAmount())
            .param("reason", req.getReason())
            .param("status", req.getStatus().name())
            .param("idempotencyKey", req.getIdempotencyKey())
            .param("adminNote", req.getAdminNote())
            .param("rejectReason", req.getRejectReason())
            .param("processedBy", req.getProcessedBy())
            .param("createdAt", utcOf(req.getCreatedAt()))
            .param("processedAt", utcOrNull(req.getProcessedAt()))
            .update();

        req.markPersisted();
        return req;
    }

    public List<RefundRequest> searchForAdmin(
        @Nullable RefundRequestStatus status,
        @Nullable RefundSourceType sourceType,
        @Nullable String q,
        int page,
        int size
    ) {
        var where = adminWhereOf(status, sourceType, q);
        var sql = "SELECT rr.* FROM payment.refund_request rr WHERE " + where.sql()
            + " ORDER BY rr.created_at DESC, rr.id DESC LIMIT :limit OFFSET :offset";
        return jdbc.sql(sql)
            .params(where.params())
            .param("limit", size)
            .param("offset", (long) page * size)
            .query(RefundRequestRepository::mapRow)
            .list();
    }

    public long countForAdmin(
        @Nullable RefundRequestStatus status,
        @Nullable RefundSourceType sourceType,
        @Nullable String q
    ) {
        var where = adminWhereOf(status, sourceType, q);
        var sql = "SELECT COUNT(*) FROM payment.refund_request rr WHERE " + where.sql();
        return jdbc.sql(sql)
            .params(where.params())
            .query(Long.class)
            .single();
    }

    private record AdminFilterWhere(String sql, Map<String, Object> params) {
    }

    private static AdminFilterWhere adminWhereOf(
        @Nullable RefundRequestStatus status,
        @Nullable RefundSourceType sourceType,
        @Nullable String q
    ) {
        var clauses = new ArrayList<String>();
        var params = new HashMap<String, Object>();
        clauses.add("TRUE");

        if (status != null) {
            clauses.add("rr.status = :status");
            params.put("status", status.name());
        }
        if (sourceType != null) {
            clauses.add("rr.source_type = :sourceType");
            params.put("sourceType", sourceType.name());
        }
        if (q != null && !q.isBlank()) {
            clauses.add("""
                (rr.reason ILIKE :q
                 OR EXISTS (
                     SELECT 1
                     FROM identity.user_profile u
                     WHERE u.id = rr.buyer_id
                       AND (u.email ILIKE :q OR u.display_name ILIKE :q)
                 )
                 OR (rr.order_id IS NOT NULL AND EXISTS (
                     SELECT 1
                     FROM orders.orders o
                     WHERE o.id = rr.order_id
                       AND o.code ILIKE :q
                 ))
                 OR (rr.transaction_id IS NOT NULL AND EXISTS (
                     SELECT 1
                     FROM payment.payment_transaction pt
                     WHERE pt.id = rr.transaction_id
                       AND pt.txn_ref ILIKE :q
                 )))""");
            params.put("q", SqlLike.contains(q));
        }

        return new AdminFilterWhere(String.join(" AND ", clauses), params);
    }

    private static RefundRequest mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new RefundRequest(
            Objects.requireNonNull(rs.getObject("id", UUID.class)),
            Objects.requireNonNull(rs.getObject("buyer_id", UUID.class)),
            RefundSourceType.valueOf(Objects.requireNonNull(rs.getString("source_type"))),
            rs.getObject("order_id", UUID.class),
            rs.getObject("return_request_id", UUID.class),
            rs.getObject("transaction_id", UUID.class),
            rs.getLong("amount"),
            Objects.requireNonNull(rs.getString("reason")),
            RefundRequestStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
            Objects.requireNonNull(rs.getString("idempotency_key")),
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
