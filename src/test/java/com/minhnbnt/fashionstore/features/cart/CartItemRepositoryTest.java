package com.minhnbnt.fashionstore.features.cart;

import com.minhnbnt.fashionstore.features.cart.repository.CartItemRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link CartItemRepository} — đặc biệt là {@code upsertAddItem}
 * (audit 2026-12-05 mục 1: thêm món nguyên tử, cộng dồn quantity, không nổ UNIQUE).
 * SQL tay chạy thật trên schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class CartItemRepositoryTest {

    @Autowired
    private CartItemRepository items;

    @Autowired
    private JdbcClient jdbc;

    private UUID cartId;
    private UUID variantA;
    private UUID variantB;

    @BeforeEach
    void setUp() {
        var userId = UUID.randomUUID();
        cartId = UUID.randomUUID();
        var shopId = UUID.randomUUID();
        var productId = UUID.randomUUID();
        variantA = UUID.randomUUID();
        variantB = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Buyer')")
            .param("id", userId)
            .param("email", "cart-buyer-" + userId + "@test.local")
            .update();

        jdbc.sql("INSERT INTO cart.cart (id, buyer_id, created_at, updated_at) VALUES (:id, :buyerId, now(), now())")
            .param("id", cartId)
            .param("buyerId", userId)
            .update();

        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Shop', :slug)")
            .param("id", shopId)
            .param("slug", "cart-shop-" + shopId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, shopId, "APPROVED");

        jdbc.sql("""
            INSERT INTO catalog.product (id, shop_id, name, slug, status)
            VALUES (:id, :shopId, 'Product', :slug, 'ACTIVE')
            """)
            .param("id", productId)
            .param("shopId", shopId)
            .param("slug", "cart-product-" + productId)
            .update();

        for (var variantId : new UUID[]{variantA, variantB}) {
            var size = "M";
            var color = "Black";
            if (variantId.equals(variantB)) {
                size = "L";
                color = "Blue";
            }
            jdbc.sql("""
                INSERT INTO catalog.product_variant (id, shop_id, product_id, sku, size, color, price, stock_quantity, is_default)
                VALUES (:id, :shopId, :prodId, :sku, :size, :color, 100000, 10, :isDefault)
                """)
                .param("id", variantId)
                .param("shopId", shopId)
                .param("prodId", productId)
                .param("sku", "SKU-" + variantId)
                .param("size", size)
                .param("color", color)
                .param("isDefault", variantId.equals(variantA))
                .update();
        }
    }

    @Test
    void upsertAddsThenAccumulatesQuantity() {
        items.upsertAddItem(UUID.randomUUID(), cartId, variantA, 1, 100000L, Instant.now());
        items.upsertAddItem(UUID.randomUUID(), cartId, variantA, 2, 100000L, Instant.now());
        items.upsertAddItem(UUID.randomUUID(), cartId, variantB, 1, 100000L, Instant.now());

        var rows = items.findByCartIdOrderByCreatedAtAsc(cartId);
        assertThat(rows).hasSize(2);

        var merged = items.findByCartIdAndVariantId(cartId, variantA).orElseThrow();
        assertThat(merged.getQuantity()).isEqualTo(3);
        assertThat(merged.getPriceAtAdded()).isEqualTo(100000L);
    }

    @Test
    void deleteByCartIdClearsAllItems() {
        items.upsertAddItem(UUID.randomUUID(), cartId, variantA, 1, 100000L, Instant.now());
        items.upsertAddItem(UUID.randomUUID(), cartId, variantB, 1, 100000L, Instant.now());

        items.deleteByCartId(cartId);

        assertThat(items.findByCartIdOrderByCreatedAtAsc(cartId)).isEmpty();
    }
}
