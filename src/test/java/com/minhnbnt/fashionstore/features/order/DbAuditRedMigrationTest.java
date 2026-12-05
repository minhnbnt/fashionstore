package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ghim các ràng buộc DB do audit 2026-12-05 phát hiện (docs/issues/db-schema-audit-2026-12-05.md,
 * mục đỏ): cart_item phải unique theo (cart_id, variant_id) để race addItem không sinh dòng trùng
 * nổ UNIQUE (order_id, variant_id) lúc checkout; seller_settlement phải unique theo order_id
 * để race auto-complete + xác nhận tay không nhân đôi settlement (bảng tiền).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbAuditRedMigrationTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void cartItemHasUniqueCartVariantIndex() {
        var count = jdbc.sql("""
            SELECT count(*)
            FROM pg_indexes
            WHERE tablename = 'cart_item' AND indexname = 'uq_cart_item_cart_variant'
            """)
            .query(Long.class)
            .single();

        assertThat(count).isEqualTo(1L);
    }

    @Test
    void sellerSettlementHasUniqueOrderConstraint() {
        var count = jdbc.sql("""
            SELECT count(*)
            FROM pg_constraint
            WHERE conrelid = 'public.seller_settlement'::regclass
              AND conname = 'uq_seller_settlement_order'
              AND contype = 'u'
            """)
            .query(Long.class)
            .single();

        assertThat(count).isEqualTo(1L);
    }
}
