package com.minhnbnt.fashionstore.features.order.repository;

import com.minhnbnt.fashionstore.model.ReturnRequest;
import com.minhnbnt.fashionstore.model.ReturnStatus;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.relational.core.sql.LockMode;
import org.springframework.data.relational.repository.Lock;
import org.springframework.data.repository.CrudRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReturnRequestRepository extends CrudRepository<ReturnRequest, UUID> {

    @Lock(LockMode.PESSIMISTIC_WRITE)
    Optional<ReturnRequest> findLockedById(UUID id);

    /**
     * Từ V58, {@code shop_id}/{@code buyer_id} bị drop khỏi {@code return_request} — derive qua
     * JOIN {@code orders.orders} (order_id FK RESTRICT nên order luôn tồn tại).
     */
    @Query("""
        SELECT rr.*
        FROM orders.return_request rr
        JOIN orders.orders o ON o.id = rr.order_id
        WHERE o.shop_id = :shopId
        ORDER BY rr.created_at DESC
        """)
    List<ReturnRequest> findByShopIdOrderByCreatedAtDesc(UUID shopId);

    @Query("""
        SELECT rr.*
        FROM orders.return_request rr
        JOIN orders.orders o ON o.id = rr.order_id
        WHERE o.shop_id = :shopId AND rr.status = :status
        ORDER BY rr.created_at DESC
        """)
    List<ReturnRequest> findByShopIdAndStatusOrderByCreatedAtDesc(UUID shopId, ReturnStatus status);

    List<ReturnRequest> findByOrderId(UUID orderId);

    List<ReturnRequest> findByOrderIdOrderByCreatedAtDesc(UUID orderId);

    List<ReturnRequest> findByOrderIdInOrderByCreatedAtDesc(Collection<UUID> orderIds);

    @Query("""
        SELECT rr.*
        FROM orders.return_request rr
        JOIN orders.orders o ON o.id = rr.order_id
        WHERE o.buyer_id = :buyerId
        ORDER BY rr.created_at DESC
        """)
    List<ReturnRequest> findByBuyerIdOrderByCreatedAtDesc(UUID buyerId);

    @Query("""
        SELECT EXISTS (
            SELECT 1
            FROM orders.return_request rr
            WHERE rr.order_id = :orderId
              AND rr.status IN ('REQUESTED', 'APPROVED', 'COMPLETED')
        )
        """)
    boolean existsBlockingByOrderId(UUID orderId);
}
