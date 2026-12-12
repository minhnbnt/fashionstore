package com.minhnbnt.fashionstore.features.shop.service;

import com.minhnbnt.fashionstore.features.shop.repository.ShopOverviewQueryRepository;
import com.minhnbnt.fashionstore.dto.admin.DailyOrderTotals;
import com.minhnbnt.fashionstore.dto.shop.ShopDailyStatResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopOverviewStatsResponse;
import com.minhnbnt.fashionstore.model.OrderStatus;
import com.minhnbnt.fashionstore.model.ProductStatus;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.security.ShopAccessChecker;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Số liệu cho trang "Tổng quan shop": cùng khuôn với dashboard admin nhưng chỉ trong phạm vi một shop.
 */
@Service
@RequiredArgsConstructor
public class ShopOverviewStatsService {

    /**
     * Ngày của số liệu theo giờ Việt Nam, không theo UTC của server.
     */
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /**
     * 60 ngày để client so sánh N ngày gần nhất với N ngày liền trước (N tối đa 30).
     */
    static final int TREND_DAYS = 60;

    /**
     * Cửa sổ của bảng xếp hạng, tốc độ xử lý đơn và người mua lại.
     */
    static final int WINDOW_DAYS = 30;

    static final int TOP_LIMIT = 5;

    private static final DailyOrderTotals NO_ORDERS = new DailyOrderTotals(0, 0);

    private final ShopOverviewQueryRepository queries;

    private final ShopAccessChecker access;

    private final Clock clock;

    @Transactional(readOnly = true)
    public ShopOverviewStatsResponse getOverview(@NonNull UUID userId, @NonNull UUID shopId) {
        access.requireShopPermission(userId, shopId, ShopPermission.REVENUE_READ);

        var orderCounts = queries.orderCountsByStatus(shopId);
        var productCounts = queries.productCountsByStatus(shopId);
        var stock = queries.stockLevels(shopId);
        var reviews = queries.reviewTotals(shopId);

        var windowFrom = startOfDayAgo(WINDOW_DAYS - 1);
        var fulfillment = queries.fulfillment(shopId, windowFrom);

        return new ShopOverviewStatsResponse(
            sum(orderCounts),
            countOf(orderCounts, OrderStatus.PENDING),
            countOf(orderCounts, OrderStatus.CONFIRMED),
            countOf(orderCounts, OrderStatus.SHIPPING),
            countOf(orderCounts, OrderStatus.DELIVERED),
            countOf(orderCounts, OrderStatus.CANCELLED),
            queries.grossMerchandiseValue(shopId),
            fulfillment.avgConfirmHours(),
            fulfillment.avgDeliveryHours(),
            fulfillment.activeBuyers(),
            fulfillment.repeatBuyers(),
            reviews.count(),
            reviews.averageRating(),
            reviews.unreplied(),
            sum(productCounts),
            countOf(productCounts, ProductStatus.ACTIVE),
            countOf(productCounts, ProductStatus.PENDING),
            countOf(productCounts, ProductStatus.HIDDEN),
            countOf(productCounts, ProductStatus.BANNED),
            stock.inStock(),
            stock.lowStock(),
            stock.outOfStock(),
            queries.countFollowers(shopId),
            queries.topProducts(shopId, windowFrom, TOP_LIMIT),
            queries.topCategories(shopId, windowFrom, TOP_LIMIT),
            queries.topBuyers(shopId, windowFrom, TOP_LIMIT),
            dailyTrend(shopId)
        );
    }

    private LocalDate today() {
        return clock.instant().atZone(ZONE).toLocalDate();
    }

    /**
     * 00:00 giờ Việt Nam của ngày cách hôm nay {@code days} ngày.
     */
    private Instant startOfDayAgo(int days) {
        return today().minusDays(days).atStartOfDay(ZONE).toInstant();
    }

    private List<ShopDailyStatResponse> dailyTrend(UUID shopId) {
        var firstDay = today().minusDays(TREND_DAYS - 1);
        var from = startOfDayAgo(TREND_DAYS - 1);

        var orderTotals = queries.orderTotalsPerDay(shopId, from, ZONE);
        var visits = queries.visitsPerDay(shopId, from, ZONE);
        var followers = queries.newFollowersPerDay(shopId, from, ZONE);

        var trend = new ArrayList<ShopDailyStatResponse>();
        for (var offset = 0; offset < TREND_DAYS; offset++) {
            var day = firstDay.plusDays(offset);
            var dayOrders = orderTotalsOf(orderTotals, day);

            trend.add(new ShopDailyStatResponse(
                day,
                dayOrders.orders(),
                dayOrders.value(),
                countOf(visits, day),
                countOf(followers, day)
            ));
        }

        return trend;
    }

    private static <K> long sum(Map<K, Long> counts) {
        long total = 0;
        for (var count : counts.values()) {
            total += count;
        }
        return total;
    }

    private static <K> long countOf(Map<K, Long> counts, K key) {
        return Objects.requireNonNullElse(counts.get(key), 0L);
    }

    private static DailyOrderTotals orderTotalsOf(Map<LocalDate, DailyOrderTotals> totals, LocalDate day) {
        return Objects.requireNonNullElse(totals.get(day), NO_ORDERS);
    }
}
