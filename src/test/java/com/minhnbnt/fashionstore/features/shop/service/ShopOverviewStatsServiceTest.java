package com.minhnbnt.fashionstore.features.shop.service;

import com.minhnbnt.fashionstore.features.shop.repository.ShopOverviewQueryRepository;
import com.minhnbnt.fashionstore.dto.admin.DailyOrderTotals;
import com.minhnbnt.fashionstore.dto.admin.FulfillmentTotals;
import com.minhnbnt.fashionstore.dto.shop.ShopReviewTotals;
import com.minhnbnt.fashionstore.dto.shop.ShopStockLevels;
import com.minhnbnt.fashionstore.dto.shop.ShopTopBuyerResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopTopCategoryResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopTopProductResponse;
import com.minhnbnt.fashionstore.model.OrderStatus;
import com.minhnbnt.fashionstore.model.ProductStatus;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.security.ShopAccessChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ShopOverviewStatsServiceTest {

    /**
     * 2026-11-27 10:00 giờ Việt Nam.
     */
    private static final Instant NOW = Instant.parse("2026-11-27T03:00:00Z");

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    /**
     * 00:00 giờ Việt Nam của ngày cách hôm nay 59 ngày (đầu chuỗi 60 ngày).
     */
    private static final Instant TREND_FROM = Instant.parse("2026-09-28T17:00:00Z");

    /**
     * 00:00 giờ Việt Nam của ngày cách hôm nay 29 ngày (đầu cửa sổ 30 ngày).
     */
    private static final Instant WINDOW_FROM = Instant.parse("2026-10-28T17:00:00Z");

    private final UUID userId = UUID.randomUUID();

    private final UUID shopId = UUID.randomUUID();

    private ShopOverviewQueryRepository queries;

    private ShopAccessChecker access;

    private ShopOverviewStatsService service;

    @BeforeEach
    void setUp() {
        queries = mock(ShopOverviewQueryRepository.class);
        access = mock(ShopAccessChecker.class);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        service = new ShopOverviewStatsService(queries, access, clock);

        var orderCounts = new EnumMap<OrderStatus, Long>(OrderStatus.class);
        orderCounts.put(OrderStatus.PENDING, 2L);
        orderCounts.put(OrderStatus.CONFIRMED, 1L);
        orderCounts.put(OrderStatus.SHIPPING, 3L);
        orderCounts.put(OrderStatus.DELIVERED, 10L);
        orderCounts.put(OrderStatus.CANCELLED, 4L);
        when(queries.orderCountsByStatus(shopId)).thenReturn(orderCounts);
        when(queries.grossMerchandiseValue(shopId)).thenReturn(7_500_000L);

        when(queries.productCountsByStatus(shopId)).thenReturn(Map.of(
            ProductStatus.ACTIVE, 7L,
            ProductStatus.HIDDEN, 2L,
            ProductStatus.BANNED, 1L
        ));
        when(queries.stockLevels(shopId)).thenReturn(new ShopStockLevels(4, 2, 1));
        when(queries.reviewTotals(shopId)).thenReturn(new ShopReviewTotals(12, 4.5, 3));
        when(queries.countFollowers(shopId)).thenReturn(40L);
        when(queries.fulfillment(eq(shopId), any())).thenReturn(new FulfillmentTotals(1.5, 50.0, 8, 3));
        when(queries.topProducts(eq(shopId), any(), eq(5))).thenReturn(List.of());
        when(queries.topCategories(eq(shopId), any(), eq(5))).thenReturn(List.of());
        when(queries.topBuyers(eq(shopId), any(), eq(5))).thenReturn(List.of());
        when(queries.orderTotalsPerDay(eq(shopId), any(), any())).thenReturn(Map.of());
        when(queries.visitsPerDay(eq(shopId), any(), any())).thenReturn(Map.of());
        when(queries.newFollowersPerDay(eq(shopId), any(), any())).thenReturn(Map.of());
    }

    @Test
    void requiresRevenueReadPermissionBeforeQuerying() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
            .when(access).requireShopPermission(userId, shopId, ShopPermission.REVENUE_READ);

        assertThatThrownBy(() -> service.getOverview(userId, shopId))
            .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(queries);
    }

    @Test
    void mapsOrderCountsAndTotal() {
        var overview = service.getOverview(userId, shopId);

        assertThat(overview.totalOrders()).isEqualTo(20);
        assertThat(overview.pendingOrders()).isEqualTo(2);
        assertThat(overview.confirmedOrders()).isEqualTo(1);
        assertThat(overview.shippingOrders()).isEqualTo(3);
        assertThat(overview.deliveredOrders()).isEqualTo(10);
        assertThat(overview.cancelledOrders()).isEqualTo(4);
        assertThat(overview.grossMerchandiseValue()).isEqualTo(7_500_000);
    }

    @Test
    void mapsProductsStockReviewsAndFollowers() {
        var overview = service.getOverview(userId, shopId);

        assertThat(overview.totalProducts()).isEqualTo(10);
        assertThat(overview.activeProducts()).isEqualTo(7);
        assertThat(overview.pendingProducts()).isZero();
        assertThat(overview.hiddenProducts()).isEqualTo(2);
        assertThat(overview.bannedProducts()).isEqualTo(1);
        assertThat(overview.inStockProducts()).isEqualTo(4);
        assertThat(overview.lowStockProducts()).isEqualTo(2);
        assertThat(overview.outOfStockProducts()).isEqualTo(1);
        assertThat(overview.totalReviews()).isEqualTo(12);
        assertThat(overview.averageRating()).isEqualTo(4.5);
        assertThat(overview.unrepliedReviews()).isEqualTo(3);
        assertThat(overview.totalFollowers()).isEqualTo(40);
    }

    @Test
    void fulfillmentAndRankingsUseThirtyDayWindowInVietnamTime() {
        var products = List.of(new ShopTopProductResponse(UUID.randomUUID(), "Áo thun", 6, 900_000));
        var categories = List.of(new ShopTopCategoryResponse("Áo", 6, 900_000));
        var buyers = List.of(new ShopTopBuyerResponse(UUID.randomUUID(), "Lan", 2, 1_200_000));
        when(queries.topProducts(shopId, WINDOW_FROM, 5)).thenReturn(products);
        when(queries.topCategories(shopId, WINDOW_FROM, 5)).thenReturn(categories);
        when(queries.topBuyers(shopId, WINDOW_FROM, 5)).thenReturn(buyers);

        var overview = service.getOverview(userId, shopId);

        verify(queries).fulfillment(shopId, WINDOW_FROM);
        assertThat(overview.avgConfirmHours()).isEqualTo(1.5);
        assertThat(overview.avgDeliveryHours()).isEqualTo(50.0);
        assertThat(overview.activeBuyers()).isEqualTo(8);
        assertThat(overview.repeatBuyers()).isEqualTo(3);
        assertThat(overview.topProducts()).isEqualTo(products);
        assertThat(overview.topCategories()).isEqualTo(categories);
        assertThat(overview.topBuyers()).isEqualTo(buyers);
    }

    @Test
    void dailyTrendCoversSixtyDaysEndingTodayAndFillsGapsWithZero() {
        var yesterday = TODAY.minusDays(1);
        when(queries.orderTotalsPerDay(eq(shopId), eq(TREND_FROM), any()))
            .thenReturn(Map.of(TODAY, new DailyOrderTotals(3, 450_000), yesterday, new DailyOrderTotals(1, 0)));
        when(queries.visitsPerDay(eq(shopId), eq(TREND_FROM), any())).thenReturn(Map.of(TODAY, 25L));
        when(queries.newFollowersPerDay(eq(shopId), eq(TREND_FROM), any())).thenReturn(Map.of(yesterday, 2L));

        var trend = service.getOverview(userId, shopId).dailyTrend();

        assertThat(trend).hasSize(60);
        assertThat(trend.getFirst().date()).isEqualTo(TODAY.minusDays(59));
        assertThat(trend.getFirst().orders()).isZero();
        assertThat(trend.getFirst().visits()).isZero();

        var last = trend.getLast();
        assertThat(last.date()).isEqualTo(TODAY);
        assertThat(last.orders()).isEqualTo(3);
        assertThat(last.orderValue()).isEqualTo(450_000);
        assertThat(last.visits()).isEqualTo(25);
        assertThat(last.newFollowers()).isZero();

        var beforeLast = trend.get(58);
        assertThat(beforeLast.date()).isEqualTo(yesterday);
        assertThat(beforeLast.orders()).isEqualTo(1);
        assertThat(beforeLast.newFollowers()).isEqualTo(2);
    }
}
