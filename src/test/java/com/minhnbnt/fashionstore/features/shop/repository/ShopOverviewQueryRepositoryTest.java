package com.minhnbnt.fashionstore.features.shop.repository;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.admin.DailyOrderTotals;
import com.minhnbnt.fashionstore.model.OrderStatus;
import com.minhnbnt.fashionstore.model.ProductStatus;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopOverviewQueryRepositoryTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private ShopOverviewQueryRepository queries;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;

    private UUID otherShopId;

    private UUID lanId;

    private UUID minhId;

    private UUID categoryId;

    private UUID shirtId;

    private UUID jacketId;

    private Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.now();
        lanId = user("Lan");
        minhId = user("Minh");
        shopId = shop();
        otherShopId = shop();

        categoryId = UUID.randomUUID();
        jdbc.sql("INSERT INTO catalog.category (id, name, slug) VALUES (:id, 'Áo', :slug)")
            .param("id", categoryId)
            .param("slug", "ao-" + categoryId)
            .update();

        shirtId = product(shopId, "Áo thun", "ACTIVE", categoryId);
        jacketId = product(shopId, "Áo khoác", "ACTIVE", null);
    }

    @Test
    void orderCountsByStatusOnlyCountsThisShopAndFillsMissingStatusesWithZero() {
        order(shopId, lanId, "PENDING", 100_000, now, shirtId, 1);
        order(shopId, lanId, "DELIVERED", 200_000, now, shirtId, 1);
        order(shopId, minhId, "DELIVERED", 300_000, now, shirtId, 1);
        order(otherShopId, lanId, "DELIVERED", 999_000, now, null, 0);

        var counts = queries.orderCountsByStatus(shopId);

        assertThat(counts.get(OrderStatus.PENDING)).isEqualTo(1L);
        assertThat(counts.get(OrderStatus.DELIVERED)).isEqualTo(2L);
        assertThat(counts.get(OrderStatus.CANCELLED)).isZero();
    }

    @Test
    void grossMerchandiseValueSumsNonCancelledOrdersOfThisShop() {
        order(shopId, lanId, "DELIVERED", 200_000, now, shirtId, 1);
        order(shopId, lanId, "CANCELLED", 500_000, now, shirtId, 1);
        order(otherShopId, lanId, "DELIVERED", 999_000, now, null, 0);

        assertThat(queries.grossMerchandiseValue(shopId)).isEqualTo(200_000);
    }

    @Test
    void orderTotalsPerDayCountCancelledOrdersButNotTheirValue() {
        order(shopId, lanId, "DELIVERED", 200_000, now, shirtId, 1);
        order(shopId, lanId, "CANCELLED", 500_000, now, shirtId, 1);

        var totals = queries.orderTotalsPerDay(shopId, now.minus(1, ChronoUnit.DAYS), ZONE);

        var today = LocalDate.ofInstant(now, ZONE);
        assertThat(totals).containsEntry(today, new DailyOrderTotals(2, 200_000));
    }

    @Test
    void visitsAndNewFollowersAreBucketedByVietnamDay() {
        visit(now);
        visit(now);
        visit(now.minus(10, ChronoUnit.DAYS));
        follower(lanId, now);

        var from = now.minus(2, ChronoUnit.DAYS);
        var visits = queries.visitsPerDay(shopId, from, ZONE);
        var followers = queries.newFollowersPerDay(shopId, from, ZONE);

        var today = LocalDate.ofInstant(now, ZONE);
        assertThat(visits).containsOnlyKeys(today);
        assertThat(visits.get(today)).isEqualTo(2L);
        assertThat(followers.get(today)).isEqualTo(1L);
        assertThat(queries.countFollowers(shopId)).isEqualTo(1L);
    }

    @Test
    void fulfillmentAveragesHoursAndCountsRepeatBuyersInWindow() {
        var placed = now.minus(2, ChronoUnit.DAYS);
        var lanFirst = order(shopId, lanId, "DELIVERED", 200_000, placed, shirtId, 1);
        markTimes(lanFirst, placed.plus(2, ChronoUnit.HOURS), placed.plus(48, ChronoUnit.HOURS));
        var lanSecond = order(shopId, lanId, "CONFIRMED", 100_000, placed, shirtId, 1);
        markTimes(lanSecond, placed.plus(4, ChronoUnit.HOURS), null);
        order(shopId, minhId, "CANCELLED", 100_000, placed, shirtId, 1);
        order(shopId, minhId, "DELIVERED", 100_000, now.minus(40, ChronoUnit.DAYS), shirtId, 1);

        var totals = queries.fulfillment(shopId, now.minus(30, ChronoUnit.DAYS));

        assertThat(totals.avgConfirmHours()).isCloseTo(3.0, offset(0.01));
        assertThat(totals.avgDeliveryHours()).isCloseTo(48.0, offset(0.01));
        assertThat(totals.activeBuyers()).isEqualTo(1);
        assertThat(totals.repeatBuyers()).isEqualTo(1);
    }

    @Test
    void reviewTotalsAverageStarsAndCountUnreplied() {
        review(shirtId, lanId, 5, "Cảm ơn bạn");
        review(shirtId, minhId, 3, null);

        var totals = queries.reviewTotals(shopId);

        assertThat(totals.count()).isEqualTo(2);
        assertThat(totals.averageRating()).isCloseTo(4.0, offset(0.001));
        assertThat(totals.unreplied()).isEqualTo(1);
    }

    @Test
    void reviewTotalsAreZeroWhenShopHasNoReviews() {
        var totals = queries.reviewTotals(otherShopId);

        assertThat(totals.count()).isZero();
        assertThat(totals.averageRating()).isZero();
    }

    @Test
    void productCountsSkipDeletedProducts() {
        product(shopId, "Quần ẩn", "HIDDEN", null);
        product(shopId, "Quần xóa", "DELETED", null);

        var counts = queries.productCountsByStatus(shopId);

        assertThat(counts.get(ProductStatus.ACTIVE)).isEqualTo(2L);
        assertThat(counts.get(ProductStatus.HIDDEN)).isEqualTo(1L);
        assertThat(counts).doesNotContainKey(ProductStatus.DELETED);
    }

    @Test
    void stockLevelsSplitActiveProductsByVariantThreshold() {
        variant(shirtId, 20);
        variant(jacketId, 20);
        variant(jacketId, 2, "L", "Đen");
        var emptyId = product(shopId, "Váy", "ACTIVE", null);
        variant(emptyId, 0);
        var hiddenId = product(shopId, "Quần ẩn", "HIDDEN", null);
        variant(hiddenId, 0);

        var levels = queries.stockLevels(shopId);

        assertThat(levels.inStock()).isEqualTo(1);
        assertThat(levels.lowStock()).isEqualTo(1);
        assertThat(levels.outOfStock()).isEqualTo(1);
    }

    @Test
    void rankingsIgnoreCancelledAndOldOrdersAndGroupUncategorized() {
        order(shopId, lanId, "DELIVERED", 400_000, now, shirtId, 2);
        order(shopId, minhId, "DELIVERED", 300_000, now, jacketId, 1);
        order(shopId, minhId, "CANCELLED", 900_000, now, jacketId, 5);
        order(shopId, lanId, "DELIVERED", 900_000, now.minus(40, ChronoUnit.DAYS), jacketId, 9);

        var from = now.minus(30, ChronoUnit.DAYS);
        var products = queries.topProducts(shopId, from, 5);
        var categories = queries.topCategories(shopId, from, 5);
        var buyers = queries.topBuyers(shopId, from, 5);

        assertThat(products).extracting("name").containsExactly("Áo thun", "Áo khoác");
        assertThat(products.getFirst().quantity()).isEqualTo(2);
        assertThat(categories).extracting("name").containsExactly("Áo", ShopOverviewQueryRepository.UNCATEGORIZED);
        assertThat(buyers).extracting("name").containsExactly("Lan", "Minh");
        assertThat(buyers.getFirst().spent()).isEqualTo(400_000);
    }

    private UUID user(String name) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, :name)")
            .param("id", id)
            .param("email", name + "-" + id + "@test.local")
            .param("name", name)
            .update();
        return id;
    }

    private UUID shop() {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, :name, :slug)")
            .param("id", id)
            .param("name", "Shop " + id)
            .param("slug", "shop-" + id)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, id, "APPROVED");
        return id;
    }

    private UUID product(UUID shop, String name, String status, @Nullable UUID category) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO catalog.product (id, shop_id, category_id, name, slug, status)
            VALUES (:id, :shopId, :categoryId, :name, :slug, :status)
            """)
            .param("id", id)
            .param("shopId", shop)
            .param("categoryId", category)
            .param("name", name)
            .param("slug", "p-" + id)
            .param("status", status)
            .update();
        return id;
    }

    private void variant(UUID productId, int stock) {
        variant(productId, stock, "M", "Đen");
    }

    private void variant(UUID productId, int stock, String size, String color) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO catalog.product_variant (id, shop_id, product_id, sku, size, color, price, stock_quantity, is_default)
            VALUES (:id, :shopId, :productId, :sku, :size, :color, 100000, :stock, false)
            """)
            .param("id", id)
            .param("shopId", shopId)
            .param("productId", productId)
            .param("sku", "SKU-" + id)
            .param("size", size)
            .param("color", color)
            .param("stock", stock)
            .update();
    }

    /**
     * Đơn một dòng hàng; {@code productId} null thì không tạo dòng hàng.
     */
    private UUID order(
        UUID shop,
        UUID buyerId,
        String status,
        long total,
        Instant createdAt,
        @Nullable UUID productId,
        int quantity
    ) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO orders.orders (id, code, shop_id, buyer_id, status, subtotal, shipping_fee, total,
                                shipping_name, shipping_phone, shipping_address, created_at)
            VALUES (:id, :code, :shopId, :buyerId, :status, :total, 0, :total,
                    'Người nhận', '0901234567', '1 Đường Thử', :createdAt)
            """)
            .param("id", id)
            .param("code", "ORD-" + id.toString().substring(0, 8))
            .param("shopId", shop)
            .param("buyerId", buyerId)
            .param("status", status)
            .param("total", total)
            .param("createdAt", Timestamp.from(createdAt))
            .update();

        if (productId == null) {
            return id;
        }

        jdbc.sql("""
            INSERT INTO orders.order_item (id, order_id, product_id, product_name, variant_label,
                                    sku, unit_price, quantity, line_total)
            VALUES (:id, :orderId, :productId, 'Sản phẩm', 'M', 'SKU', :unitPrice, :quantity, :lineTotal)
            """)
            .param("id", UUID.randomUUID())
            .param("orderId", id)
            .param("productId", productId)
            .param("unitPrice", total / quantity)
            .param("quantity", quantity)
            .param("lineTotal", total)
            .update();
        return id;
    }

    private void markTimes(UUID orderId, Instant confirmedAt, @Nullable Instant deliveredAt) {
        // Cột *_at đã drop (V61) — seed mốc bằng dòng order_status_history.
        jdbc.sql("""
                INSERT INTO orders.order_status_history (order_id, from_status, to_status, note, created_at)
                VALUES (:orderId, NULL, 'CONFIRMED', '', :confirmedAt)
                """)
            .param("orderId", orderId)
            .param("confirmedAt", Timestamp.from(confirmedAt))
            .update();

        if (deliveredAt != null) {
            jdbc.sql("""
                    INSERT INTO orders.order_status_history (order_id, from_status, to_status, note, created_at)
                    VALUES (:orderId, 'CONFIRMED', 'DELIVERED', '', :deliveredAt)
                    """)
                .param("orderId", orderId)
                .param("deliveredAt", Timestamp.from(deliveredAt))
                .update();
        }
    }

    private void visit(Instant at) {
        jdbc.sql("INSERT INTO shop.shop_visit_log (shop_id, visited_at) VALUES (:shopId, :at)")
            .param("shopId", shopId)
            .param("at", Timestamp.from(at))
            .update();
    }

    private void follower(UUID userId, Instant at) {
        jdbc.sql("INSERT INTO shop.shop_follower (shop_id, user_id, created_at) VALUES (:shopId, :userId, :at)")
            .param("shopId", shopId)
            .param("userId", userId)
            .param("at", Timestamp.from(at))
            .update();
    }

    private void review(UUID productId, UUID buyerId, int stars, @Nullable String reply) {
        jdbc.sql("""
            INSERT INTO review.review (id, product_id, buyer_id, buyer_display_name, stars, seller_reply)
            VALUES (:id, :productId, :buyerId, 'Người mua', :stars, :reply)
            """)
            .param("id", UUID.randomUUID())
            .param("productId", productId)
            .param("buyerId", buyerId)
            .param("stars", stars)
            .param("reply", reply)
            .update();
    }
}
