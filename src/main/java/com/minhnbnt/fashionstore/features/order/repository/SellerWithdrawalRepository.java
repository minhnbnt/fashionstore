package com.minhnbnt.fashionstore.features.order.repository;

import com.minhnbnt.fashionstore.model.SellerWithdrawal;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.CrudRepository;

import java.util.List;
import java.util.UUID;

public interface SellerWithdrawalRepository extends CrudRepository<SellerWithdrawal, UUID> {

    List<SellerWithdrawal> findByShopIdOrderByCreatedAtDesc(UUID shopId);

    /**
     * Tổng tiền đã cam kết rút (mọi withdrawal chưa bị REJECTED) — trừ vào số dư RELEASED
     * để tính số dư khả dụng; REJECTED hoàn tiền về ví (audit 2026-12-05 mục 7).
     */
    @Query("SELECT COALESCE(SUM(amount), 0) FROM public.seller_withdrawal WHERE shop_id = :shopId AND status <> 'REJECTED'")
    long sumActiveAmount(UUID shopId);
}
