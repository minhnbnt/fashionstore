package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V61 — drop 4 mốc thời gian chuyển trạng thái trên {@code orders.orders}
 * (rà 2026-12-10: docs/issues/db-derivable-audit-2026-12-10.md):
 * {@code confirmed_at, shipped_at, delivered_at, cancelled_at} đều derive được từ
 * {@code order_status_history} (created_at của dòng {@code to_status} tương ứng —
 * mọi điểm chuyển trạng thái, kể cả auto-cancel/auto-complete, đều ghi history).
 *
 * <p>Ghim nguyên vẹn: {@code status} (bước 2 mới derive), {@code received_at}
 * (event buyer xác nhận, không có dòng history tương ứng), bộ {@code cancel_*},
 * và index {@code idx_order_history (order_id, created_at)} làm nguồn derive.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbOrderMilestoneColumnsSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void milestoneColumnsAreDropped() {
        var count = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'orders' AND table_name = 'orders'
                  AND column_name IN ('confirmed_at', 'shipped_at', 'delivered_at', 'cancelled_at')
                """)
            .query(Long.class)
            .single();

        assertThat(count).isZero();
    }

    @Test
    void deriveSourceStaysIntact() {
        var status = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'orders' AND table_name = 'orders'
                  AND column_name = 'status'
                """)
            .query(Long.class)
            .single();
        assertThat(status).isEqualTo(1L);

        var receivedAt = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'orders' AND table_name = 'orders'
                  AND column_name = 'received_at'
                """)
            .query(Long.class)
            .single();
        assertThat(receivedAt).isEqualTo(1L);

        var historyIndex = jdbc.sql("""
                SELECT count(*)
                FROM pg_indexes
                WHERE schemaname = 'orders' AND tablename = 'order_status_history'
                  AND indexname = 'idx_order_history'
                """)
            .query(Long.class)
            .single();
        assertThat(historyIndex).isEqualTo(1L);
    }
}
