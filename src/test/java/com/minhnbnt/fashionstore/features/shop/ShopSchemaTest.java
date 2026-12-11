package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V57 — {@code shop.shop.approved_by} (V1) là dữ liệu ghi rồi chết: {@code Shop.approve()} từng
 * gán adminId nhưng không có DTO/query/API nào đọc; "ai duyệt" đã được ghi ở
 * {@code shop_status_history} (transition() lưu actorId). Ghim bất biến: cột đã bị drop và
 * không được quay lại.
 *
 * <p>V57 — {@code shop.shop.status} + {@code status_reason} bị drop: trạng thái hiện tại được
 * derive từ dòng mới nhất của {@code shop_status_history} (một nguồn chân lý duy nhất). Ghim
 * bất biến: 2 cột không được quay lại.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shopHasNoApprovedByColumn() {
        var count = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'shop'
                  AND table_name = 'shop'
                  AND column_name = 'approved_by'
                """)
            .query(Long.class)
            .single();

        assertThat(count).isZero();
    }

    @Test
    void shopHasNoStatusColumns() {
        var count = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'shop'
                  AND table_name = 'shop'
                  AND column_name IN ('status', 'status_reason')
                """)
            .query(Long.class)
            .single();

        assertThat(count).isZero();
    }
}
