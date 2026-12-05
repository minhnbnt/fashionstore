package com.minhnbnt.fashionstore.features.order.repository;

import com.minhnbnt.fashionstore.model.SellerSettlement;
import com.minhnbnt.fashionstore.model.SettlementStatus;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SellerSettlementRepository extends CrudRepository<SellerSettlement, UUID> {

    List<SellerSettlement> findByShopIdOrderByCreatedAtDesc(UUID shopId);

    List<SellerSettlement> findByShopIdAndStatusOrderByCreatedAtDesc(UUID shopId, SettlementStatus status);

    Optional<SellerSettlement> findByOrderId(UUID orderId);

    /**
     * Khoá các settlement RELEASED của shop đến hết transaction (FOR UPDATE) — hai withdrawal
     * song song được tuần tự hoá, cái sau thấy số dư đã trừ (audit 2026-12-05 mục 7).
     */
    @Query("""
        SELECT * FROM public.seller_settlement
        WHERE shop_id = :shopId AND status = 'RELEASED'
        ORDER BY released_at, created_at
        FOR UPDATE
        """)
    List<SellerSettlement> lockReleasedByShopId(UUID shopId);

    @Query("SELECT COALESCE(SUM(net_amount), 0) FROM public.seller_settlement WHERE shop_id = :shopId AND status = 'RELEASED'")
    long sumAvailableBalance(UUID shopId);

    @Query("SELECT COALESCE(SUM(net_amount), 0) FROM public.seller_settlement WHERE shop_id = :shopId AND status = 'HOLDING'")
    long sumHoldingBalance(UUID shopId);
}
