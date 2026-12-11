package com.minhnbnt.fashionstore.features.qna;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V60 — drop {@code qna.product_question.shop_id}: transitive-FK trùng lặp của
 * {@code product_id → catalog.product.shop_id} (rà 2026-12-10:
 * docs/issues/db-derivable-audit-2026-12-10.md). Product không đổi shop, mọi reader
 * derive qua join product.
 *
 * <p>Drop cột kéo theo: FK rời {@code shop_id → shop}, composite FK
 * {@code (shop_id, product_id) → product(shop_id, id)}, 2 index bắt đầu bằng
 * {@code shop_id} — composite FK là neo DUY NHẤT của {@code product_id}, nên V60
 * phải dựng lại FK riêng {@code product_id → catalog.product(id) ON DELETE CASCADE}
 * (giữ nguyên hành vi xoá product cuốn question theo) ngay sau khi drop cột.
 * Ghim thêm những thứ KHÔNG được mất: {@code product_id NOT NULL},
 * index lookup theo product, trigger {@code trg_product_question_updated}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbProductQuestionShopIdSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shopIdColumnAndDependantsAreDropped() {
        var columns = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'qna' AND table_name = 'product_question'
                  AND column_name = 'shop_id'
                """)
            .query(Long.class)
            .single();
        assertThat(columns).isZero();

        // FK rời shop_id → shop phải biến mất cùng cột
        var shopFks = jdbc.sql("""
                SELECT count(*)
                FROM pg_constraint
                WHERE conrelid = 'qna.product_question'::regclass
                  AND contype = 'f'
                  AND conname = 'product_question_shop_id_fkey'
                """)
            .query(Long.class)
            .single();
        assertThat(shopFks).isZero();
    }

    @Test
    void productIdKeepsStandaloneForeignKey() {
        // Composite FK cũ chết cùng shop_id — product_id phải có FK riêng thay thế,
        // không thì question mồ côi khi xoá product (seller list mất dữ liệu, buyer vẫn thấy)
        var productFks = jdbc.sql("""
                SELECT count(*)
                FROM pg_constraint
                WHERE conrelid = 'qna.product_question'::regclass
                  AND contype = 'f'
                  AND conname = 'fk_product_question_product'
                  AND confrelid = 'catalog.product'::regclass
                  AND confdeltype = 'c'
                  AND pg_get_constraintdef(oid) LIKE '%(product_id)%'
                """)
            .query(Long.class)
            .single();
        assertThat(productFks).isEqualTo(1L);

        var indexes = jdbc.sql("""
                SELECT count(*)
                FROM pg_indexes
                WHERE schemaname = 'qna' AND tablename = 'product_question'
                  AND indexname IN ('idx_product_question_shop_status_created',
                                    'idx_product_question_shop_product_created')
                """)
            .query(Long.class)
            .single();
        assertThat(indexes).isZero();
    }

    @Test
    void productAnchorStaysIntact() {
        // product_id giờ là nguồn chân lý duy nhất — phải NOT NULL và vẫn lookup được
        var notNull = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'qna' AND table_name = 'product_question'
                  AND column_name = 'product_id' AND is_nullable = 'NO'
                """)
            .query(Long.class)
            .single();
        assertThat(notNull).isEqualTo(1L);

        var productIndex = jdbc.sql("""
                SELECT count(*)
                FROM pg_indexes
                WHERE schemaname = 'qna' AND tablename = 'product_question'
                  AND indexname = 'idx_product_question_product_created'
                """)
            .query(Long.class)
            .single();
        assertThat(productIndex).isEqualTo(1L);

        var trigger = jdbc.sql("""
                SELECT count(*)
                FROM pg_trigger
                WHERE tgrelid = 'qna.product_question'::regclass
                  AND tgname = 'trg_product_question_updated'
                  AND NOT tgisinternal
                """)
            .query(Long.class)
            .single();
        assertThat(trigger).isEqualTo(1L);
    }
}
