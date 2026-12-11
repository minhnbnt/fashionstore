package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V58 — drop 4 cột transitive-FK (giá trị lặp lại của bảng cha, join 1 nhịp là có lại):
 * <ul>
 *   <li>{@code orders.return_request.shop_id}/{@code buyer_id}: {@code order_id} FK RESTRICT
 *       nên order luôn tồn tại → derive qua {@code orders.orders}.</li>
 *   <li>{@code catalog.stock_movement.shop_id}: trùng {@code product_variant.shop_id} (cột được
 *       giữ nhóm C vì hot path) qua {@code variant_id}.</li>
 *   <li>{@code catalog.product_audit_log.shop_id}: trùng {@code product.shop_id} qua
 *       {@code product_id} (log CASCADE theo product).</li>
 * </ul>
 *
 * <p>Ghim neo derive: cột nguồn trên bảng cha + FK RESTRICT của {@code return_request.order_id}
 * (nếu đổi thành CASCADE, xoá order cuốn chứng cứ đổi trả — policy V53 cấm) + FK của
 * {@code product_variant.shop_id} về shop (chống drift nhóm C).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbTransitiveFkColumnsSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void transitiveFkColumnsAreDropped() {
        var dropped = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE (table_schema = 'orders' AND table_name = 'return_request'
                       AND column_name IN ('shop_id', 'buyer_id'))
                   OR (table_schema = 'catalog' AND table_name = 'stock_movement'
                       AND column_name = 'shop_id')
                   OR (table_schema = 'catalog' AND table_name = 'product_audit_log'
                       AND column_name = 'shop_id')
                """)
            .query(Long.class)
            .single();
        assertThat(dropped).isZero();
    }

    @Test
    void deriveAnchorsStayIntact() {
        var parentColumns = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE (table_schema = 'orders' AND table_name = 'orders'
                       AND column_name IN ('shop_id', 'buyer_id'))
                   OR (table_schema = 'catalog' AND table_name = 'product_variant'
                       AND column_name = 'shop_id')
                   OR (table_schema = 'catalog' AND table_name = 'product'
                       AND column_name = 'shop_id')
                """)
            .query(Long.class)
            .single();
        assertThat(parentColumns).isEqualTo(4L);

        var returnOrderFk = jdbc.sql("""
                SELECT count(*)
                FROM pg_constraint
                WHERE conrelid = 'orders.return_request'::regclass
                  AND contype = 'f'
                  AND pg_get_constraintdef(oid) LIKE '%order_id%REFERENCES%orders.orders(id)%ON DELETE RESTRICT%'
                """)
            .query(Long.class)
            .single();
        assertThat(returnOrderFk).isEqualTo(1L);

        var variantShopFk = jdbc.sql("""
                SELECT count(*)
                FROM pg_constraint
                WHERE conrelid = 'catalog.product_variant'::regclass
                  AND contype = 'f'
                  AND pg_get_constraintdef(oid) LIKE '%shop_id%REFERENCES%shop%'
                """)
            .query(Long.class)
            .single();
        assertThat(variantShopFk).isEqualTo(1L);
    }
}
