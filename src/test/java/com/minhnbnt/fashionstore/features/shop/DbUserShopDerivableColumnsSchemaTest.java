package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V57 (phần bổ sung) — drop 4 cột derive được từ bảng history:
 * <ul>
 *   <li>{@code identity.user_profile.status}/{@code status_reason}: trùng dòng mới nhất của
 *       {@code user_status_history}; không có dòng nào = ACTIVE (register không ghi history).</li>
 *   <li>{@code shop.shop.approved_at}: {@code created_at} của dòng {@code to_status = 'APPROVED'}
 *       mới nhất (mọi đường duyệt đều ghi history cùng transaction).</li>
 *   <li>{@code shop.shop.submitted_at}: {@code created_at} của dòng {@code to_status = 'PENDING'}
 *       mới nhất (register + resubmit đều qua {@code transition()}).</li>
 * </ul>
 *
 * <p>Ghim nguyên vẹn: 2 bảng history + index {@code (id tham chiếu, created_at)} làm nguồn derive,
 * {@code user_profile.role} (không đụng).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbUserShopDerivableColumnsSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void userAndShopDerivableColumnsAreDropped() {
        var userColumns = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'identity' AND table_name = 'user_profile'
                  AND column_name IN ('status', 'status_reason')
                """)
            .query(Long.class)
            .single();
        assertThat(userColumns).isZero();

        var shopColumns = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'shop' AND table_name = 'shop'
                  AND column_name IN ('approved_at', 'submitted_at')
                """)
            .query(Long.class)
            .single();
        assertThat(shopColumns).isZero();
    }

    @Test
    void deriveSourcesStayIntact() {
        var userIndex = jdbc.sql("""
                SELECT count(*)
                FROM pg_indexes
                WHERE schemaname = 'identity' AND tablename = 'user_status_history'
                  AND indexname = 'idx_user_status_history'
                """)
            .query(Long.class)
            .single();
        assertThat(userIndex).isEqualTo(1L);

        var shopIndex = jdbc.sql("""
                SELECT count(*)
                FROM pg_indexes
                WHERE schemaname = 'shop' AND tablename = 'shop_status_history'
                  AND indexname = 'idx_shop_status_history'
                """)
            .query(Long.class)
            .single();
        assertThat(shopIndex).isEqualTo(1L);

        var roleColumn = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'identity' AND table_name = 'user_profile'
                  AND column_name = 'role'
                """)
            .query(Long.class)
            .single();
        assertThat(roleColumn).isEqualTo(1L);
    }
}
