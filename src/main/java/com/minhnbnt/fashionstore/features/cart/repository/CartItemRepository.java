package com.minhnbnt.fashionstore.features.cart.repository;

import com.minhnbnt.fashionstore.model.CartItem;
import org.springframework.data.jdbc.repository.query.Modifying;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.CrudRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CartItemRepository extends CrudRepository<CartItem, UUID> {

    List<CartItem> findByCartIdOrderByCreatedAtAsc(UUID cartId);

    Optional<CartItem> findByCartIdAndVariantId(UUID cartId, UUID variantId);

    void deleteByCartId(UUID cartId);

    /**
     * Thêm món vào giỏ nguyên tử: chưa có thì chèn, đã có (kể cả khi một transaction khác
     * vừa commit dòng trùng sau khi mình SELECT) thì cộng dồn quantity. Tránh race
     * check-then-insert sinh dòng trùng nổ UNIQUE (order_id, variant_id) lúc checkout
     * (audit 2026-12-05, docs/issues/db-schema-audit-2026-12-05.md mục 1).
     */
    @Modifying
    @Query("""
        INSERT INTO public.cart_item (id, cart_id, variant_id, quantity, price_at_added, created_at)
        VALUES (:id, :cartId, :variantId, :quantity, :priceAtAdded, :createdAt)
        ON CONFLICT (cart_id, variant_id)
        DO UPDATE SET quantity = cart_item.quantity + EXCLUDED.quantity
        """)
    void upsertAddItem(
        UUID id,
        UUID cartId,
        UUID variantId,
        int quantity,
        long priceAtAdded,
        Instant createdAt
    );
}
