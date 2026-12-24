package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.model.ShopStatus;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Trạng thái hiện tại của shop, derive từ dòng mới nhất của {@code shop_status_history} —
 * nguồn chân lý duy nhất kể từ V57 (cột {@code shop.status}/{@code status_reason} đã bị drop).
 *
 * <p>Hai fragment SQL dưới đây nhét vào query khác và <b>giả định alias ngoài của bảng
 * {@code shop.shop} là {@code s}</b> (đúng ở mọi nơi đang dùng). "Mới nhất" là
 * {@code ORDER BY created_at DESC, id DESC}: created_at có độ chính xác micro giây, các
 * transition cùng shop bị khóa dòng shop serialize nên không trùng thời điểm; {@code id DESC}
 * chỉ để tie-break deterministic.
 */
@Repository
@RequiredArgsConstructor
public class ShopCurrentStatusRepository {

    /** Trạng thái hiện tại của shop {@code s} (alias ngoài) — dùng trong SELECT/WHERE. */
    public static final String CURRENT_STATUS_SQL = """
            (SELECT h.to_status FROM shop.shop_status_history h
             WHERE h.shop_id = s.id
             ORDER BY h.created_at DESC, h.id DESC
             LIMIT 1)""";

    /** Lý do hiện tại của shop {@code s}: reason của dòng mới nhất, rỗng → NULL. */
    public static final String CURRENT_REASON_SQL = """
            (SELECT NULLIF(h.reason, '') FROM shop.shop_status_history h
             WHERE h.shop_id = s.id
             ORDER BY h.created_at DESC, h.id DESC
             LIMIT 1)""";

    /**
     * Join cho hot path (public search): bảng derived cỡ số shop, tính 1 lần mỗi query thay vì
     * subquery-per-row.
     */
    public static final String APPROVED_SHOP_JOIN_SQL = """
            JOIN (
                SELECT DISTINCT ON (h.shop_id) h.shop_id, h.to_status
                FROM shop.shop_status_history h
                ORDER BY h.shop_id, h.created_at DESC, h.id DESC
            ) cur ON cur.shop_id = s.id AND cur.to_status = 'APPROVED'""";

    /**
     * Thời điểm duyệt gần nhất của shop {@code s} (alias ngoài) — {@code created_at} của dòng
     * {@code to_status = 'APPROVED'} mới nhất. Chưa từng được duyệt → NULL.
     */
    public static final String APPROVED_AT_SQL = """
            (SELECT h.created_at FROM shop.shop_status_history h
             WHERE h.shop_id = s.id AND h.to_status = 'APPROVED'
             ORDER BY h.created_at DESC, h.id DESC
             LIMIT 1)""";

    /**
     * Lần nộp hồ sơ gần nhất của shop {@code s} — {@code created_at} của dòng
     * {@code to_status = 'PENDING'} mới nhất (register và resubmit đều ghi), fallback
     * {@code s.created_at} cho shop cũ trước V6.
     */
    public static final String SUBMITTED_AT_SQL = """
            COALESCE(
                (SELECT h.created_at FROM shop.shop_status_history h
                 WHERE h.shop_id = s.id AND h.to_status = 'PENDING'
                 ORDER BY h.created_at DESC, h.id DESC
                 LIMIT 1),
                s.created_at)""";

    private final JdbcClient jdbc;

    public record CurrentShopStatus(ShopStatus status, @Nullable String reason) {
    }

    /** Trạng thái + lý do hiện tại của một shop. Không có dòng history → {@link Optional#empty()}. */
    public Optional<CurrentShopStatus> findCurrent(UUID shopId) {
        return jdbc.sql("""
                SELECT h.to_status, NULLIF(h.reason, '') AS reason
                FROM shop.shop_status_history h
                WHERE h.shop_id = :shop
                ORDER BY h.created_at DESC, h.id DESC
                LIMIT 1
                """)
            .param("shop", shopId)
            .query((rs, rowNum) -> new CurrentShopStatus(
                ShopStatus.valueOf(rs.getString("to_status")),
                rs.getString("reason")
            ))
            .optional();
    }

    /** Batch của {@link #findCurrent}: 1 query cho nhiều shop, shop thiếu dòng thì không có key. */
    public Map<UUID, ShopStatus> findCurrentStatuses(Collection<UUID> shopIds) {
        if (shopIds.isEmpty()) {
            return new LinkedHashMap<>();
        }
        var rows = jdbc.sql("""
                SELECT DISTINCT ON (h.shop_id) h.shop_id, h.to_status
                FROM shop.shop_status_history h
                WHERE h.shop_id IN (:ids)
                ORDER BY h.shop_id, h.created_at DESC, h.id DESC
                """)
            .param("ids", shopIds)
            .query((rs, rowNum) -> Map.entry(
                rs.getObject("shop_id", UUID.class),
                ShopStatus.valueOf(rs.getString("to_status"))
            ))
            .list();

        var result = new LinkedHashMap<UUID, ShopStatus>();
        for (var row : rows) {
            result.put(row.getKey(), row.getValue());
        }
        return result;
    }
}
