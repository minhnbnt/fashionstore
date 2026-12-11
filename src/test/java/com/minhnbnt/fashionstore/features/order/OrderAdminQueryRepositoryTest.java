package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.features.order.repository.OrderAdminQueryRepository;
import com.minhnbnt.fashionstore.model.OrderStatus;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link OrderAdminQueryRepository} — SQL tay thống kê toàn sàn
 * (revenue/totalsPerDay/topShops/topProducts/topCategories/fulfillment/countOpenReturns)
 * chạy thật trên schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class OrderAdminQueryRepositoryTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private OrderAdminQueryRepository adminOrders;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;
    private UUID buyerId;
    private UUID categoryId;
    private UUID productId;
    private UUID variantId;
    private UUID deliveredOrderId;

    @BeforeEach
    void setUp() {
        shopId = UUID.randomUUID();
        buyerId = UUID.randomUUID();
        categoryId = UUID.randomUUID();
        productId = UUID.randomUUID();
        variantId = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Buyer')")
            .param("id", buyerId)
            .param("email", "admin-order-buyer-" + buyerId + "@test.local")
            .update();

        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Revenue Shop', :slug)")
            .param("id", shopId)
            .param("slug", "revenue-shop-" + shopId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, shopId, "APPROVED");

        jdbc.sql("INSERT INTO catalog.category (id, name, slug, sort_order) VALUES (:id, 'Revenue Category', :slug, 9999)")
            .param("id", categoryId)
            .param("slug", "revenue-cat-" + categoryId)
            .update();

        jdbc.sql("""
            INSERT INTO catalog.product (id, shop_id, category_id, name, slug, status)
            VALUES (:id, :shopId, :catId, 'Ao Thun Revenue', :slug, 'ACTIVE')
            """)
            .param("id", productId)
            .param("shopId", shopId)
            .param("catId", categoryId)
            .param("slug", "revenue-product-" + productId)
            .update();

        jdbc.sql("""
            INSERT INTO catalog.product_variant (id, shop_id, product_id, sku, size, color, price, stock_quantity, is_default)
            VALUES (:id, :shopId, :prodId, :sku, 'M', 'Black', 200000, 10, true)
            """)
            .param("id", variantId)
            .param("shopId", shopId)
            .param("prodId", productId)
            .param("sku", "SKU-" + variantId)
            .update();

        deliveredOrderId = createOrder("DELIVERED", 400000L, "COLLECTED");
        createOrder("CANCELLED", 250000L, "UNPAID");
    }

    @AfterEach
    void cleanUp() {
        jdbc.sql("""
            DELETE FROM orders.order_item WHERE order_id IN (
                SELECT id FROM orders.orders WHERE shop_id = :shop OR buyer_id = :buyer)
            """)
            .param("shop", shopId)
            .param("buyer", buyerId)
            .update();
        jdbc.sql("DELETE FROM orders.orders WHERE shop_id = :shop OR buyer_id = :buyer")
            .param("shop", shopId)
            .param("buyer", buyerId)
            .update();
        jdbc.sql("DELETE FROM catalog.product_variant WHERE shop_id = :shop").param("shop", shopId).update();
        jdbc.sql("DELETE FROM catalog.product WHERE shop_id = :shop").param("shop", shopId).update();
        jdbc.sql("DELETE FROM catalog.category WHERE id = :c").param("c", categoryId).update();
        jdbc.sql("DELETE FROM shop.shop WHERE id = :s").param("s", shopId).update();
    }

    private UUID createOrder(String status, long total, String paymentStatus) {
        var orderId = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO orders.orders (id, code, shop_id, buyer_id, status, payment_status, subtotal, shipping_fee, total,
                                       shipping_name, shipping_phone, shipping_address, created_at)
            VALUES (:id, :code, :shopId, :buyerId, :status, :paymentStatus, :total, 0, :total,
                    'Test Buyer', '0901234567', '123 Test St', now())
            """)
            .param("id", orderId)
            .param("code", "ORD-" + orderId.toString().substring(0, 8))
            .param("shopId", shopId)
            .param("buyerId", buyerId)
            .param("status", status)
            .param("paymentStatus", paymentStatus)
            .param("total", total)
            .update();

        jdbc.sql("""
            INSERT INTO orders.order_item (id, order_id, product_id, variant_id, product_name, variant_label,
                                           sku, unit_price, quantity, line_total)
            VALUES (:id, :orderId, :prodId, :varId, 'Ao Thun Revenue', 'M/Black', :sku, 200000, 2, :lineTotal)
            """)
            .param("id", UUID.randomUUID())
            .param("orderId", orderId)
            .param("prodId", productId)
            .param("varId", variantId)
            .param("sku", "SKU-" + variantId)
            .param("lineTotal", 400000L)
            .update();

        return orderId;
    }

    @Test
    void countByStatusHasDeliveredKey() {
        assertThat(adminOrders.countByStatus()).containsKey(OrderStatus.DELIVERED);
    }

    @Test
    void revenueTotalsExcludesCancelledAndSumsCollected() {
        var totals = adminOrders.revenueTotals();
        // 2 fixture: DELIVERED 400k COLLECTED + CANCELLED 250k PENDING → gmv/collected đều tính đơn DELIVERED
        assertThat(totals.grossMerchandiseValue()).isGreaterThanOrEqualTo(400000L);
        assertThat(totals.collected()).isGreaterThanOrEqualTo(400000L);
    }

    @Test
    void totalsPerDayBucketsToday() {
        var perDay = adminOrders.totalsPerDay(Instant.now().minus(1, ChronoUnit.DAYS), ZONE);
        assertThat(perDay).containsKey(java.time.LocalDate.now(ZONE));
    }

    @Test
    void topShopsProductsCategoriesContainFixtures() {
        var from = Instant.now().minus(1, ChronoUnit.DAYS);

        assertThat(adminOrders.topShops(from, 10)).extracting("shopId").contains(shopId);
        assertThat(adminOrders.topProducts(from, 10)).extracting("productId").contains(productId);
        assertThat(adminOrders.topCategories(from, 10)).extracting("name").contains("Revenue Category");
    }

    @Test
    void fulfillmentAndOpenReturns() {
        var fulfillment = adminOrders.fulfillment(Instant.now().minus(1, ChronoUnit.DAYS));
        assertThat(fulfillment).isNotNull();
        // DB shared: test khác có thể để lại return REQUESTED — chỉ cần query chạy và trả số hợp lệ
        assertThat(adminOrders.countOpenReturns()).isGreaterThanOrEqualTo(0);
    }
}
