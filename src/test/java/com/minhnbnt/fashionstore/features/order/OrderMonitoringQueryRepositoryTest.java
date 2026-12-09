package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.features.order.repository.OrderMonitoringQueryRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.admin.AdminOrderFilter;
import com.minhnbnt.fashionstore.features.order.OrderSlaPolicy;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.AfterEach;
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
 * Coverage test cho {@link OrderMonitoringQueryRepository} — SQL tay màn giám sát đơn
 * (search/count/summary/findById/shopStatusOf/timeline + LATERAL join) chạy thật trên
 * schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class OrderMonitoringQueryRepositoryTest {

    @Autowired
    private OrderMonitoringQueryRepository monitoring;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;
    private UUID buyerId;
    private UUID productId;
    private UUID variantId;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        shopId = UUID.randomUUID();
        buyerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        variantId = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Buyer')")
            .param("id", buyerId)
            .param("email", "monitoring-buyer-" + buyerId + "@test.local")
            .update();

        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Monitoring Shop', :slug)")
            .param("id", shopId)
            .param("slug", "monitoring-shop-" + shopId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, shopId, "APPROVED");

        jdbc.sql("""
            INSERT INTO catalog.product (id, shop_id, name, slug, status)
            VALUES (:id, :shopId, 'Monitoring Product', :slug, 'ACTIVE')
            """)
            .param("id", productId)
            .param("shopId", shopId)
            .param("slug", "monitoring-product-" + productId)
            .update();

        jdbc.sql("""
            INSERT INTO catalog.product_variant (id, shop_id, product_id, sku, size, color, price, stock_quantity, is_default)
            VALUES (:id, :shopId, :prodId, :sku, 'M', 'Black', 300000, 10, true)
            """)
            .param("id", variantId)
            .param("shopId", shopId)
            .param("prodId", productId)
            .param("sku", "SKU-" + variantId)
            .update();

        orderId = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO orders.orders (id, code, shop_id, buyer_id, status, payment_status, subtotal, shipping_fee, total,
                                       shipping_name, shipping_phone, shipping_address, created_at)
            VALUES (:id, :code, :shopId, :buyerId, 'PENDING', 'UNPAID', 300000, 0, 300000,
                    'Test Buyer', '0901234567', '123 Test St', now())
            """)
            .param("id", orderId)
            .param("code", "ORD-" + orderId.toString().substring(0, 8))
            .param("shopId", shopId)
            .param("buyerId", buyerId)
            .update();

        jdbc.sql("""
            INSERT INTO orders.order_item (id, order_id, product_id, variant_id, product_name, variant_label,
                                           sku, unit_price, quantity, line_total)
            VALUES (:id, :orderId, :prodId, :varId, 'Monitoring Product', 'M/Black', :sku, 300000, 1, 300000)
            """)
            .param("id", UUID.randomUUID())
            .param("orderId", orderId)
            .param("prodId", productId)
            .param("varId", variantId)
            .param("sku", "SKU-" + variantId)
            .update();

        jdbc.sql("""
            INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, note, created_at)
            VALUES (:id, :orderId, NULL, 'PENDING', 'tao don', now())
            """)
            .param("id", UUID.randomUUID())
            .param("orderId", orderId)
            .update();
    }

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM orders.order_status_history WHERE order_id = :o").param("o", orderId).update();
        jdbc.sql("DELETE FROM orders.order_item WHERE order_id = :o").param("o", orderId).update();
        jdbc.sql("DELETE FROM orders.orders WHERE id = :o").param("o", orderId).update();
        jdbc.sql("DELETE FROM catalog.product_variant WHERE shop_id = :s").param("s", shopId).update();
        jdbc.sql("DELETE FROM catalog.product WHERE shop_id = :s").param("s", shopId).update();
        jdbc.sql("DELETE FROM shop.shop WHERE id = :s").param("s", shopId).update();
    }

    private OrderSlaPolicy.Cutoffs cutoffs() {
        var now = Instant.now();
        return new OrderSlaPolicy.Cutoffs(now.plusSeconds(3600), now.plusSeconds(7200), now.plusSeconds(172800));
    }

    private AdminOrderFilter filter() {
        return new AdminOrderFilter(null, null, null, null, null, null, null);
    }

    @Test
    void searchFindsOrderWithAlertAndItemSummary() {
        var result = monitoring.search(filter(), cutoffs(), 0, 10);
        assertThat(result).extracting("id").contains(orderId);
    }

    @Test
    void countAndSummary() {
        assertThat(monitoring.count(filter(), cutoffs())).isGreaterThanOrEqualTo(1);
        assertThat(monitoring.summary(filter(), cutoffs())).isNotNull();
    }

    @Test
    void findByIdShopStatusAndTimeline() {
        var order = monitoring.findById(orderId, cutoffs());
        assertThat(order).isPresent();
        assertThat(order.get().id()).isEqualTo(orderId);

        assertThat(monitoring.shopStatusOf(orderId)).isEqualTo("APPROVED");
        assertThat(monitoring.timeline(orderId)).hasSize(1);
    }
}
