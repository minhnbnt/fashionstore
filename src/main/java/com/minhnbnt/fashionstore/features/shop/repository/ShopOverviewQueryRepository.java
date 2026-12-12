package com.minhnbnt.fashionstore.features.shop.repository;

import com.minhnbnt.fashionstore.dto.admin.DailyOrderTotals;
import com.minhnbnt.fashionstore.dto.admin.FulfillmentTotals;
import com.minhnbnt.fashionstore.dto.shop.ShopReviewTotals;
import com.minhnbnt.fashionstore.dto.shop.ShopStockLevels;
import com.minhnbnt.fashionstore.dto.shop.ShopTopBuyerResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopTopCategoryResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopTopProductResponse;
import com.minhnbnt.fashionstore.model.OrderStatus;
import com.minhnbnt.fashionstore.model.ProductStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read model số liệu cho trang tổng quan của một shop. Mọi truy vấn đều lọc theo {@code shopId}.
 */
@Repository
@RequiredArgsConstructor
public class ShopOverviewQueryRepository {

    static final String UNCATEGORIZED = "Chưa phân loại";

    private final JdbcClient jdbc;

    /**
     * Số đơn theo trạng thái từ trước tới nay; trạng thái không có đơn vẫn có key với giá trị 0.
     */
    public Map<OrderStatus, Long> orderCountsByStatus(UUID shopId) {
        var counts = new EnumMap<OrderStatus, Long>(OrderStatus.class);
        for (var status : OrderStatus.values()) {
            counts.put(status, 0L);
        }

        var rows = jdbc.sql("SELECT status, count(*) AS total FROM orders.orders WHERE shop_id = :shopId GROUP BY status")
            .param("shopId", shopId)
            .query((rs, rowNum) -> Map.entry(OrderStatus.valueOf(rs.getString("status")), rs.getLong("total")))
            .list();
        for (var row : rows) {
            counts.put(row.getKey(), row.getValue());
        }

        return counts;
    }

    public long grossMerchandiseValue(UUID shopId) {
        var sql = "SELECT coalesce(sum(total), 0) FROM orders.orders WHERE shop_id = :shopId AND status <> 'CANCELLED'";

        return jdbc.sql(sql)
            .param("shopId", shopId)
            .query(Long.class)
            .single();
    }

    /**
     * Gom đơn theo ngày đặt (tính theo {@code zone}) từ {@code from}: số đơn kể cả đơn hủy,
     * giá trị chỉ tính đơn chưa hủy. Ngày không có đơn thì không có key.
     */
    public Map<LocalDate, DailyOrderTotals> orderTotalsPerDay(UUID shopId, Instant from, ZoneId zone) {
        var sql = """
            SELECT (created_at AT TIME ZONE :zone)::date AS day,
                   count(*) AS orders,
                   coalesce(sum(total) FILTER (WHERE status <> 'CANCELLED'), 0) AS value
            FROM orders.orders
            WHERE shop_id = :shopId AND created_at >= :from
            GROUP BY day
            """;

        var rows = jdbc.sql(sql)
            .param("zone", zone.getId())
            .param("shopId", shopId)
            .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
            .query((rs, rowNum) -> Map.entry(
                rs.getObject("day", LocalDate.class),
                new DailyOrderTotals(rs.getLong("orders"), rs.getLong("value"))
            ))
            .list();

        var result = new HashMap<LocalDate, DailyOrderTotals>();
        for (var row : rows) {
            result.put(row.getKey(), row.getValue());
        }

        return result;
    }

    public Map<LocalDate, Long> visitsPerDay(UUID shopId, Instant from, ZoneId zone) {
        var sql = """
            SELECT (visited_at AT TIME ZONE :zone)::date AS day, count(*) AS total
            FROM shop.shop_visit_log
            WHERE shop_id = :shopId AND visited_at >= :from
            GROUP BY day
            """;

        return countPerDay(sql, shopId, from, zone);
    }

    public Map<LocalDate, Long> newFollowersPerDay(UUID shopId, Instant from, ZoneId zone) {
        var sql = """
            SELECT (created_at AT TIME ZONE :zone)::date AS day, count(*) AS total
            FROM shop.shop_follower
            WHERE shop_id = :shopId AND created_at >= :from
            GROUP BY day
            """;

        return countPerDay(sql, shopId, from, zone);
    }

    private Map<LocalDate, Long> countPerDay(String sql, UUID shopId, Instant from, ZoneId zone) {
        var rows = jdbc.sql(sql)
            .param("zone", zone.getId())
            .param("shopId", shopId)
            .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
            .query((rs, rowNum) -> Map.entry(rs.getObject("day", LocalDate.class), rs.getLong("total")))
            .list();

        var result = new HashMap<LocalDate, Long>();
        for (var row : rows) {
            result.put(row.getKey(), row.getValue());
        }

        return result;
    }

    /**
     * Giờ xử lý trung bình (đặt → xác nhận, đặt → giao) và số người mua / người mua lại
     * trên đơn của shop đặt từ {@code from}.
     */
    public FulfillmentTotals fulfillment(UUID shopId, Instant from) {
        var sql = """
            WITH recent AS (
                SELECT * FROM orders.orders WHERE shop_id = :shopId AND created_at >= :from
            ),
            milestones AS (
                SELECT r.id,
                       r.created_at,
                       MAX(h.created_at) FILTER (WHERE h.to_status = 'CONFIRMED') AS confirmed_at,
                       MAX(h.created_at) FILTER (WHERE h.to_status = 'DELIVERED') AS delivered_at
                FROM recent r
                LEFT JOIN orders.order_status_history h ON h.order_id = r.id
                GROUP BY r.id, r.created_at
            ),
            buyers AS (
                SELECT buyer_id, count(*) AS placed
                FROM recent
                WHERE status <> 'CANCELLED'
                GROUP BY buyer_id
            )
            SELECT
                coalesce(
                    (SELECT avg(extract(epoch FROM confirmed_at - created_at)) FROM milestones
                     WHERE confirmed_at IS NOT NULL),
                    0
                ) / 3600.0 AS confirm_hours,
                coalesce(
                    (SELECT avg(extract(epoch FROM delivered_at - created_at)) FROM milestones
                     WHERE delivered_at IS NOT NULL),
                    0
                ) / 3600.0 AS delivery_hours,
                (SELECT count(*) FROM buyers) AS active_buyers,
                (SELECT count(*) FROM buyers WHERE placed >= 2) AS repeat_buyers
            """;

        return jdbc.sql(sql)
            .param("shopId", shopId)
            .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
            .query((rs, rowNum) -> new FulfillmentTotals(
                rs.getDouble("confirm_hours"),
                rs.getDouble("delivery_hours"),
                rs.getLong("active_buyers"),
                rs.getLong("repeat_buyers")
            ))
            .single();
    }

    public ShopReviewTotals reviewTotals(UUID shopId) {
        var sql = """
            SELECT count(*) AS total,
                   coalesce(avg(r.stars), 0) AS average,
                   count(*) FILTER (WHERE r.seller_reply IS NULL) AS unreplied
            FROM review.review r
            JOIN catalog.product p ON p.id = r.product_id
            WHERE p.shop_id = :shopId
            """;

        return jdbc.sql(sql)
            .param("shopId", shopId)
            .query((rs, rowNum) -> new ShopReviewTotals(
                rs.getLong("total"),
                rs.getDouble("average"),
                rs.getLong("unreplied")
            ))
            .single();
    }

    /**
     * Số sản phẩm theo trạng thái, bỏ sản phẩm đã xóa; trạng thái không có sản phẩm nào thì không có key.
     */
    public Map<ProductStatus, Long> productCountsByStatus(UUID shopId) {
        var sql = """
            SELECT status, count(*) AS total
            FROM catalog.product
            WHERE shop_id = :shopId AND status <> 'DELETED'
            GROUP BY status
            """;

        var rows = jdbc.sql(sql)
            .param("shopId", shopId)
            .query((rs, rowNum) -> Map.entry(ProductStatus.valueOf(rs.getString("status")), rs.getLong("total")))
            .list();

        var counts = new EnumMap<ProductStatus, Long>(ProductStatus.class);
        for (var row : rows) {
            counts.put(row.getKey(), row.getValue());
        }

        return counts;
    }

    /**
     * Sản phẩm đang bán theo mức tồn kho. Hết hàng: tổng tồn các phân loại bằng 0. Sắp hết: còn hàng
     * nhưng có phân loại tồn &lt;= ngưỡng cảnh báo (mặc định 5, giống màn quản lý tồn kho).
     */
    public ShopStockLevels stockLevels(UUID shopId) {
        var sql = """
            WITH stock AS (
                SELECT p.id,
                       coalesce(sum(pv.stock_quantity), 0) AS total_stock,
                       count(pv.id) FILTER (
                           WHERE pv.stock_quantity <= coalesce(pv.low_stock_threshold, 5)
                       ) AS low_variants
                FROM catalog.product p
                LEFT JOIN catalog.product_variant pv ON pv.product_id = p.id
                WHERE p.shop_id = :shopId AND p.status = 'ACTIVE'
                GROUP BY p.id
            )
            SELECT
                count(*) FILTER (WHERE total_stock > 0 AND low_variants = 0) AS in_stock,
                count(*) FILTER (WHERE total_stock > 0 AND low_variants > 0) AS low_stock,
                count(*) FILTER (WHERE total_stock = 0) AS out_of_stock
            FROM stock
            """;

        return jdbc.sql(sql)
            .param("shopId", shopId)
            .query((rs, rowNum) -> new ShopStockLevels(
                rs.getLong("in_stock"),
                rs.getLong("low_stock"),
                rs.getLong("out_of_stock")
            ))
            .single();
    }

    public long countFollowers(UUID shopId) {
        return jdbc.sql("SELECT count(*) FROM shop.shop_follower WHERE shop_id = :shopId")
            .param("shopId", shopId)
            .query(Long.class)
            .single();
    }

    /**
     * Sản phẩm xếp theo số lượng bán trong đơn chưa hủy đặt từ {@code from}. Dòng hàng mà sản phẩm
     * đã bị xóa cứng ({@code product_id} null) không tính.
     */
    public List<ShopTopProductResponse> topProducts(UUID shopId, Instant from, int limit) {
        var sql = """
            SELECT p.id, p.name, sum(oi.quantity) AS quantity, sum(oi.line_total) AS revenue
            FROM orders.order_item oi
            JOIN orders.orders o ON o.id = oi.order_id
            JOIN catalog.product p ON p.id = oi.product_id
            WHERE o.shop_id = :shopId AND o.status <> 'CANCELLED' AND o.created_at >= :from
            GROUP BY p.id, p.name
            ORDER BY quantity DESC, revenue DESC, p.name
            LIMIT :limit
            """;

        return jdbc.sql(sql)
            .param("shopId", shopId)
            .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
            .param("limit", limit)
            .query((rs, rowNum) -> new ShopTopProductResponse(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getLong("quantity"),
                rs.getLong("revenue")
            ))
            .list();
    }

    /**
     * Danh mục xếp theo doanh số dòng hàng; sản phẩm chưa gắn danh mục gom chung một nhóm.
     */
    public List<ShopTopCategoryResponse> topCategories(UUID shopId, Instant from, int limit) {
        var sql = """
            SELECT coalesce(c.name, :uncategorized) AS name,
                   sum(oi.quantity) AS quantity, sum(oi.line_total) AS revenue
            FROM orders.order_item oi
            JOIN orders.orders o ON o.id = oi.order_id
            LEFT JOIN catalog.product p ON p.id = oi.product_id
            LEFT JOIN catalog.category c ON c.id = p.category_id
            WHERE o.shop_id = :shopId AND o.status <> 'CANCELLED' AND o.created_at >= :from
            GROUP BY c.id, c.name
            ORDER BY revenue DESC, quantity DESC, name
            LIMIT :limit
            """;

        return jdbc.sql(sql)
            .param("uncategorized", UNCATEGORIZED)
            .param("shopId", shopId)
            .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
            .param("limit", limit)
            .query((rs, rowNum) -> new ShopTopCategoryResponse(
                rs.getString("name"),
                rs.getLong("quantity"),
                rs.getLong("revenue")
            ))
            .list();
    }

    /**
     * Người mua xếp theo tổng giá trị đơn chưa hủy đặt từ {@code from}, cao trước.
     */
    public List<ShopTopBuyerResponse> topBuyers(UUID shopId, Instant from, int limit) {
        var sql = """
            SELECT u.id, u.display_name, count(*) AS orders, sum(o.total) AS spent
            FROM orders.orders o
            JOIN identity.user_profile u ON u.id = o.buyer_id
            WHERE o.shop_id = :shopId AND o.status <> 'CANCELLED' AND o.created_at >= :from
            GROUP BY u.id, u.display_name
            ORDER BY spent DESC, orders DESC, u.display_name
            LIMIT :limit
            """;

        return jdbc.sql(sql)
            .param("shopId", shopId)
            .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
            .param("limit", limit)
            .query((rs, rowNum) -> new ShopTopBuyerResponse(
                rs.getObject("id", UUID.class),
                rs.getString("display_name"),
                rs.getLong("orders"),
                rs.getLong("spent")
            ))
            .list();
    }
}
