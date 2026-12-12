package com.minhnbnt.fashionstore.features.shop.service;

import com.minhnbnt.fashionstore.features.shop.repository.ShopRepository;
import com.minhnbnt.fashionstore.features.shop.repository.ShopStatsRepository;
import com.minhnbnt.fashionstore.features.shop.repository.ShopVisitLogRepository;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.security.ShopAccessChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShopStatsServiceTest {

    @Mock
    private ShopStatsRepository repository;

    @Mock
    private ShopVisitLogRepository visitLog;

    @Mock
    private ShopAccessChecker access;

    @Mock
    private ShopRepository shopRepository;

    @Mock
    private com.minhnbnt.fashionstore.features.shop.excel.SellerExcelReportBuilder reportBuilder;

    private ShopStatsService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID shopId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ShopStatsService(repository, visitLog, access, shopRepository, reportBuilder);
    }

    @Test
    void getDashboardReturnsTodayStats() {
        when(repository.todayStats(shopId))
            .thenReturn(new ShopStatsRepository.TodayStatsRow(100000L, 5L, 80000L, 3L));
        when(repository.countPendingOrders(shopId)).thenReturn(2L);
        when(visitLog.countByShopIdAndVisitedAtAfter(eq(shopId), any(Instant.class))).thenReturn(50L);

        var result = service.getDashboard(userId, shopId);

        assertThat(result.todayRevenue()).isEqualTo(100000L);
        assertThat(result.todayOrders()).isEqualTo(5L);
        assertThat(result.yesterdayRevenue()).isEqualTo(80000L);
        assertThat(result.yesterdayOrders()).isEqualTo(3L);
        assertThat(result.pendingOrders()).isEqualTo(2L);
        assertThat(result.shopVisits()).isEqualTo(50L);

        verify(access).requireShopPermission(userId, shopId, ShopPermission.REVENUE_READ);
    }

    @Test
    void getPerformanceCalculatesRatesCorrectly() {
        when(repository.shopPerformance(shopId))
            .thenReturn(new ShopStatsRepository.ShopPerformanceRow(0.05, 0.98, 4.8));

        var result = service.getPerformance(userId, shopId);

        assertThat(result.cancelRate()).isEqualTo(0.05);
        assertThat(result.onTimeDeliveryRate()).isEqualTo(0.98);
        assertThat(result.avgRating()).isEqualTo(4.8);
        assertThat(result.chatResponseRate()).isGreaterThanOrEqualTo(0.0);
    }

    @Test
    void getAlertsIncludesOutOfStockWhenPresent() {
        when(repository.countPendingOrders(shopId)).thenReturn(3L);
        when(repository.outOfStockProducts(shopId)).thenReturn(List.of(
            new ShopStatsRepository.ProductStatsRow(UUID.randomUUID(), "P1", null, 10, 200000, 50, 0),
            new ShopStatsRepository.ProductStatsRow(UUID.randomUUID(), "P2", null, 5, 100000, 30, 0)
        ));

        var alerts = service.getAlerts(userId, shopId);

        assertThat(alerts).anyMatch(a -> "OUT_OF_STOCK".equals(a.type()) && a.count() == 2);
        assertThat(alerts).anyMatch(a -> "PENDING_ORDER".equals(a.type()) && a.count() == 3);
    }

    @Test
    void getPeriodComparisonCalculatesChangePercent() {
        when(repository.revenueByPeriod(eq(shopId), eq("day"), any(Instant.class), any(Instant.class)))
            .thenReturn(List.of(
                new ShopStatsRepository.RevenuePeriodRow("2026-10-23", 100000L, 5L),
                new ShopStatsRepository.RevenuePeriodRow("2026-10-24", 120000L, 6L)
            ));

        var comparison = service.getPeriodComparison(userId, shopId, "day");

        assertThat(comparison.currentRevenue()).isEqualTo(120000L);
        assertThat(comparison.previousRevenue()).isEqualTo(100000L);
        assertThat(comparison.changePercent()).isCloseTo(0.20, offset(0.001));
    }

    @Test
    void getRevenueByCategoryWithRangeQueriesVietnamDaysInclusive() {
        var from = LocalDate.of(2026, 11, 1);
        var to = LocalDate.of(2026, 11, 7);
        var fromInstant = Instant.parse("2026-10-31T17:00:00Z");
        var toInstant = Instant.parse("2026-11-07T17:00:00Z");
        when(repository.revenueByCategory(shopId, fromInstant, toInstant)).thenReturn(List.of(
            new ShopStatsRepository.RevenueByCategoryRow(UUID.randomUUID(), "Áo", 900000L, 6L)
        ));

        var result = service.getRevenueByCategory(userId, shopId, from, to);

        verify(access).requireShopPermission(userId, shopId, ShopPermission.REVENUE_READ);
        assertThat(result).singleElement().satisfies(row -> {
            assertThat(row.categoryName()).isEqualTo("Áo");
            assertThat(row.revenue()).isEqualTo(900000L);
        });
    }

    @Test
    void getRevenueByCategoryWithoutRangeKeepsAllTimeTotals() {
        when(repository.revenueByCategory(shopId)).thenReturn(List.of());

        var result = service.getRevenueByCategory(userId, shopId, null, null);

        assertThat(result).isEmpty();
        verify(repository).revenueByCategory(shopId);
    }

    @Test
    void getTopCustomersReturnsMappedList() {
        var bId = UUID.randomUUID();
        var lastOrder = Instant.now();
        when(repository.topCustomers(shopId, 5)).thenReturn(List.of(
            new ShopStatsRepository.TopCustomerRow(bId, "Alice", 500000L, 3L, lastOrder)
        ));

        var top = service.getTopCustomers(userId, shopId, 5);

        assertThat(top).hasSize(1);
        assertThat(top.get(0).buyerId()).isEqualTo(bId);
        assertThat(top.get(0).buyerName()).isEqualTo("Alice");
        assertThat(top.get(0).totalSpent()).isEqualTo(500000L);
        assertThat(top.get(0).orderCount()).isEqualTo(3);
    }

    @Test
    void exportRevenueReportCsvCallsReportBuilder() {
        var rows = List.of(new ShopStatsRepository.RevenuePeriodRow("2026-10-24", 100000L, 1L));
        when(repository.revenueByPeriod(eq(shopId), eq("day"), any(), any())).thenReturn(rows);
        when(reportBuilder.buildCsvReport(rows))
            .thenReturn("test-csv".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        var bytes = service.exportRevenueReport(userId, shopId, "csv", null, null);

        assertThat(bytes).isEqualTo("test-csv".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        verify(access).requireShopPermission(userId, shopId, ShopPermission.REVENUE_READ);
        verify(reportBuilder).buildCsvReport(rows);
    }

    @Test
    void exportRevenueReportXlsxGathersDataAndCallsReportBuilder() {
        var rows = List.of(new ShopStatsRepository.RevenuePeriodRow("2026-10-24", 100000L, 1L));
        var shop = org.mockito.Mockito.mock(com.minhnbnt.fashionstore.model.Shop.class);
        when(shop.getName()).thenReturn("Test Shop");
        when(shop.getSlug()).thenReturn("test-shop");
        when(shopRepository.findById(shopId)).thenReturn(java.util.Optional.of(shop));

        when(repository.revenueByPeriod(eq(shopId), eq("day"), any(), any())).thenReturn(rows);
        var summary = new ShopStatsRepository.OrderStatusSummaryRow(1, 100000, 0, 0, 0, 0);
        when(repository.orderStatusSummary(eq(shopId), any(), any())).thenReturn(summary);
        when(repository.revenueByPayment(eq(shopId), any(), any())).thenReturn(List.of());
        when(repository.productPerformanceForExport(eq(shopId), any(), any())).thenReturn(List.of());
        when(repository.ordersForExport(eq(shopId), any(), any())).thenReturn(List.of());

        var expectedBytes = new byte[]{1, 2, 3};
        when(reportBuilder.buildExcelReport(
            eq("Test Shop"), eq("test-shop"), any(), any(), eq(summary), eq(rows), any(), any(), any(), eq(true)
        )).thenReturn(expectedBytes);

        var bytes = service.exportRevenueReport(userId, shopId, "xlsx", null, null);

        assertThat(bytes).isEqualTo(expectedBytes);
        verify(access).requireShopPermission(userId, shopId, ShopPermission.REVENUE_READ);
    }

    @Test
    void exportRevenueReportThrowsNotFoundWhenShopDoesNotExist() {
        when(shopRepository.findById(shopId)).thenReturn(java.util.Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            service.exportRevenueReport(userId, shopId, "xlsx", null, null)
        ).isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
         .hasMessageContaining("Shop not found");
    }
}
