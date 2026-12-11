package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ghim kết quả rà index 2026-12-06 (docs/issues/db-findings-2026-12-06.md mục 3):
 * index "đánh giá của tôi" theo buyer_id phải tồn tại, còn các index bị bao trọn
 * prefix (cùng luật drop trùng của V31/V50) phải được drop — giữ lại chỉ tốn phí ghi.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbIndexCleanupSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    private long indexCount(String schema, String name) {
        return jdbc.sql("""
                SELECT count(*) FROM pg_indexes
                WHERE schemaname = :schema AND indexname = :name
                """)
            .param("schema", schema)
            .param("name", name)
            .query(Long.class)
            .single();
    }

    @Test
    void reviewBuyerIndexLeadsWithBuyerId() {
        // "Đánh giá của tôi" (ReviewService, ReviewRepository.findByBuyerIdOrderByUpdatedAtDescCreatedAtDesc)
        // lọc theo buyer_id — uq_review_one_per_buyer cũ dẫn bằng product_id (đã bị V36 drop),
        // không index nào dẫn đầu buyer_id thì query phải seq scan.
        var count = jdbc.sql("""
                SELECT count(*) FROM pg_index i
                JOIN pg_class c ON c.oid = i.indexrelid
                JOIN pg_namespace n ON n.oid = c.relnamespace
                JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
                WHERE n.nspname = 'review'
                  AND c.relname = 'idx_review_buyer'
                  AND a.attname = 'buyer_id'
                """)
            .query(Long.class)
            .single();

        assertThat(count).isEqualTo(1L);
    }

    @Test
    void redundantIndexesDropped() {
        // Btree quét ngược được nhau: index bị bao trọn prefix không bao giờ rẻ hơn
        // index bao trọn nó — giữ lại chỉ thêm phí maintain khi ghi.
        record Redundant(String schema, String name, String coveredBy) {
        }
        List<Redundant> redundant = List.of(
            new Redundant("review", "idx_review_product", "idx_review_product_created (V36)"),
            new Redundant("shop", "idx_shop_audit_shop", "idx_shop_audit_shop_created (V28)"),
            new Redundant("cart", "idx_cart_item_cart", "uq_cart_item_cart_variant (V49)"),
            new Redundant("wishlist", "idx_wishlist_buyer", "uq_wishlist_one_per_product (V10)"),
            new Redundant("catalog", "idx_variant_product", "UNIQUE (product_id, size, color) (V1)"),
            new Redundant("chat", "idx_chat_conversation_shop", "UNIQUE (shop_id, buyer_id) (V8)"),
            new Redundant("shop", "idx_shop_role_shop", "uq_shop_role_shop_id (V50)")
        );

        for (var r : redundant) {
            assertThat(indexCount(r.schema(), r.name()))
                .as("%s.%s bị %s bao trọn — phải drop", r.schema(), r.name(), r.coveredBy())
                .isZero();
        }
    }

    @Test
    void coveringIndexesStillExist() {
        // Index bao trọn (người thay thế) phải còn nguyên — drop thừa không được làm mất đường query.
        assertThat(indexCount("review", "idx_review_product_created")).isEqualTo(1L);
        assertThat(indexCount("shop", "idx_shop_audit_shop_created")).isEqualTo(1L);
        assertThat(indexCount("cart", "uq_cart_item_cart_variant")).isEqualTo(1L);
        assertThat(indexCount("wishlist", "uq_wishlist_one_per_product")).isEqualTo(1L);
        // Index ngầm của UNIQUE constraint theo chuẩn đặt tên Postgres <table>_<các_cột>_key.
        assertThat(indexCount("catalog", "product_variant_product_id_size_color_key")).isEqualTo(1L);
        assertThat(indexCount("chat", "chat_conversation_shop_id_buyer_id_key")).isEqualTo(1L);
        assertThat(indexCount("shop", "uq_shop_role_shop_id")).isEqualTo(1L);
    }
}
