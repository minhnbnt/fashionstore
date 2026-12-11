package com.minhnbnt.fashionstore.features.order.repository;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Đọc mốc thời gian chuyển trạng thái đơn hàng từ {@code order_status_history} —
 * nguồn chân lý duy nhất sau V61 (các cột {@code *_at} trên {@code orders.orders}
 * đã drop). Mọi điểm chuyển trạng thái đều ghi history nên không cần backfill.
 */
@Repository
@RequiredArgsConstructor
public class OrderHistoryQueryRepository {

    /** Một order luôn có ít nhất dòng PENDING nên map luôn chứa key đã hỏi. */
    public static final OrderMilestones EMPTY = new OrderMilestones(null, null, null, null);

    private final JdbcClient jdbc;

    public record OrderMilestones(
        @Nullable Instant confirmedAt,
        @Nullable Instant shippedAt,
        @Nullable Instant deliveredAt,
        @Nullable Instant cancelledAt
    ) {
    }

    public Map<UUID, OrderMilestones> milestonesFor(Collection<UUID> orderIds) {
        var result = new LinkedHashMap<UUID, OrderMilestones>();
        if (orderIds.isEmpty()) {
            return result;
        }

        jdbc.sql("""
                SELECT order_id,
                       MAX(created_at) FILTER (WHERE to_status = 'CONFIRMED') AS confirmed_at,
                       MAX(created_at) FILTER (WHERE to_status = 'SHIPPING') AS shipped_at,
                       MAX(created_at) FILTER (WHERE to_status = 'DELIVERED') AS delivered_at,
                       MAX(created_at) FILTER (WHERE to_status = 'CANCELLED') AS cancelled_at
                FROM orders.order_status_history
                WHERE order_id IN (:orderIds)
                GROUP BY order_id
                """)
            .param("orderIds", orderIds)
            .query((rs, rowNum) -> {
                var orderId = rs.getObject("order_id", UUID.class);
                result.put(orderId, new OrderMilestones(
                    readInstant(rs.getTimestamp("confirmed_at")),
                    readInstant(rs.getTimestamp("shipped_at")),
                    readInstant(rs.getTimestamp("delivered_at")),
                    readInstant(rs.getTimestamp("cancelled_at"))
                ));
                return orderId;
            })
            .list();

        return result;
    }

    public OrderMilestones milestonesOf(UUID orderId) {
        return milestonesFor(List.of(orderId)).getOrDefault(orderId, EMPTY);
    }

    private static @Nullable Instant readInstant(@Nullable Timestamp timestamp) {
        if (timestamp == null) {
            return null;
        }
        return timestamp.toInstant();
    }
}
