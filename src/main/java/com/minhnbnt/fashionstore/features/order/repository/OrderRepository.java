package com.minhnbnt.fashionstore.features.order.repository;

import com.minhnbnt.fashionstore.model.Order;
import com.minhnbnt.fashionstore.model.OrderStatus;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.relational.core.sql.LockMode;
import org.springframework.data.relational.repository.Lock;
import org.springframework.data.repository.CrudRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends CrudRepository<Order, UUID> {

    List<Order> findByBuyerIdOrderByCreatedAtDesc(UUID buyerId);

    List<Order> findByShopIdOrderByCreatedAtDesc(UUID shopId);

    @Query("SELECT * FROM orders.orders WHERE shop_id = :shopId AND placed_at IS NOT NULL ORDER BY created_at DESC")
    List<Order> findPlacedByShopIdOrderByCreatedAtDesc(UUID shopId);

    List<Order> findByStatusAndCreatedAtBefore(OrderStatus status, Instant cutoff);

    @Query("""
        SELECT *
        FROM orders.orders
        WHERE status = 'AWAITING_PAYMENT'
          AND payment_expires_at IS NOT NULL
          AND payment_expires_at <= :now
        ORDER BY payment_expires_at ASC, id ASC
        """)
    List<Order> findExpiredAwaitingPaymentOrders(Instant now);

    /**
     * SELECT ... FOR UPDATE: shop chuyển trạng thái và admin hủy can thiệp đi qua đây để không ghi đè nhau.
     */
    @Lock(LockMode.PESSIMISTIC_WRITE)
    Optional<Order> findLockedById(UUID id);

    long countByBuyerId(UUID buyerId);

    long countByShopId(UUID shopId);

    @Query("SELECT COUNT(*) FROM orders.orders WHERE shop_id = :shopId AND placed_at IS NOT NULL")
    long countPlacedByShopId(UUID shopId);

    public record RevenueSummaryRow(long totalRevenue, long totalOrders, long avgOrderValue) {
    }

    public record DailyRevenueRow(LocalDate day, long revenue, long orders) {
    }

    public record DailyDeductionRow(LocalDate day, long deduction) {
    }

    // Doanh thu gộp và tiền hoàn completed được tính bằng các query aggregate riêng
    // (không correlated subquery theo từng đơn), caller trừ lại trong cùng snapshot
    // REPEATABLE READ — xem RevenueService.getSummary/getDailyRevenue. avg_order_value
    // để 0 ở query này vì giá trị ròng chỉ biết sau khi trừ tiền hoàn ở service.
    @Query("""
        SELECT COALESCE(SUM(subtotal - discount_amount), 0)::bigint AS total_revenue,
               COUNT(*) AS total_orders,
               0 AS avg_order_value
        FROM orders.orders
        WHERE shop_id = :shopId
          AND status = 'DELIVERED'
        """)
    RevenueSummaryRow sumDeliveredGross(UUID shopId);

    @Query("""
        SELECT COALESCE(SUM(
            CASE
                WHEN UPPER(COALESCE(rr.resolution, '')) = 'EXCHANGE' THEN 0
                WHEN rr.refund_amount IS NOT NULL
                     AND rr.refund_amount > 0
                     AND o.admin_discount_amount > 0
                     AND rr.refund_amount >= GREATEST(0, o.subtotal - o.discount_amount - o.admin_discount_amount)
                    THEN (o.subtotal - o.discount_amount)
                WHEN rr.refund_amount IS NOT NULL AND rr.refund_amount > 0 THEN rr.refund_amount
                WHEN UPPER(COALESCE(rr.resolution, '')) = 'REFUND' THEN (o.subtotal - o.discount_amount)
                ELSE 0
            END
        ), 0)::bigint
        FROM orders.return_request rr
        JOIN orders.orders o ON o.id = rr.order_id
        WHERE o.shop_id = :shopId
          AND o.status = 'DELIVERED'
          AND rr.status = 'COMPLETED'
        """)
    long sumCompletedReturnDeductions(UUID shopId);

    @Query("""
        SELECT (created_at AT TIME ZONE 'UTC')::date AS day,
               COALESCE(SUM(subtotal - discount_amount), 0)::bigint AS revenue,
               COUNT(*) AS orders
        FROM orders.orders
        WHERE shop_id = :shopId
          AND status = 'DELIVERED'
        GROUP BY day
        ORDER BY day DESC
        """)
    List<DailyRevenueRow> sumDailyGross(UUID shopId);

    @Query("""
        SELECT (o.created_at AT TIME ZONE 'UTC')::date AS day,
               COALESCE(SUM(
                   CASE
                       WHEN UPPER(COALESCE(rr.resolution, '')) = 'EXCHANGE' THEN 0
                       WHEN rr.refund_amount IS NOT NULL
                            AND rr.refund_amount > 0
                            AND o.admin_discount_amount > 0
                            AND rr.refund_amount >= GREATEST(0, o.subtotal - o.discount_amount - o.admin_discount_amount)
                           THEN (o.subtotal - o.discount_amount)
                       WHEN rr.refund_amount IS NOT NULL AND rr.refund_amount > 0 THEN rr.refund_amount
                       WHEN UPPER(COALESCE(rr.resolution, '')) = 'REFUND' THEN (o.subtotal - o.discount_amount)
                       ELSE 0
                   END
               ), 0)::bigint AS deduction
        FROM orders.return_request rr
        JOIN orders.orders o ON o.id = rr.order_id
        WHERE o.shop_id = :shopId
          AND o.status = 'DELIVERED'
          AND rr.status = 'COMPLETED'
        GROUP BY day
        ORDER BY day DESC
        """)
    List<DailyDeductionRow> sumDailyReturnDeductions(UUID shopId);

    @Query("""
        SELECT o.*
        FROM orders.orders o
        WHERE o.status = 'DELIVERED'
          AND o.received_at IS NULL
          AND EXISTS (
              SELECT 1
              FROM orders.order_status_history h
              WHERE h.order_id = o.id
                AND h.to_status = 'DELIVERED'
                AND h.created_at <= :cutoff
          )
          AND NOT EXISTS (
              SELECT 1
              FROM orders.return_request rr
              WHERE rr.order_id = o.id
                AND rr.status IN ('REQUESTED', 'APPROVED', 'COMPLETED')
          )
        ORDER BY (SELECT MAX(h2.created_at)
                  FROM orders.order_status_history h2
                  WHERE h2.order_id = o.id AND h2.to_status = 'DELIVERED') ASC, o.id
        """)
    List<Order> findDeliveredReadyForAutoComplete(Instant cutoff);
}
