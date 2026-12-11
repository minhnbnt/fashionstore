package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V57 — {@code catalog.product.created_by} (V1) là dữ liệu ghi rồi chết: CatalogService gán userId
 * khi tạo nhưng không có DTO/query/API nào đọc. Ghim bất biến: cột đã bị drop và không được quay lại.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ProductSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void productHasNoCreatedByColumn() {
        var count = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'catalog'
                  AND table_name = 'product'
                  AND column_name = 'created_by'
                """)
            .query(Long.class)
            .single();

        assertThat(count).isZero();
    }
}
