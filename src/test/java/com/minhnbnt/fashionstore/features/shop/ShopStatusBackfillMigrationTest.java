package com.minhnbnt.fashionstore.features.shop;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Migration test V57 (file gộp V57–V59): trạng thái shop về một nguồn chân lý duy nhất ở
 * {@code shop_status_history}. Seed ở trạng thái V54 (cột {@code status}/{@code status_reason}
 * còn nguyên): shop legacy tạo trước V6 KHÔNG có dòng history nào phải được backfill đúng 1
 * dòng tổng hợp (to_status = trạng thái cũ, reason = COALESCE(status_reason, '')); shop ĐÃ có
 * history không bị nhân đôi; sau đó 2 cột bị drop.
 */
class ShopStatusBackfillMigrationTest {

    private static final TestcontainersConfiguration.IsolatedDatabase DB =
        TestcontainersConfiguration.isolatedDatabase();

    @BeforeAll
    static void migrateSeedAndMigrateAgain() throws SQLException {

        migrateTo(MigrationVersion.fromVersion("54"));
        seedLegacyData();
        migrateToLatest();
    }

    private static void migrateTo(MigrationVersion target) {

        baseFlyway().target(target).load().migrate();
    }

    private static void migrateToLatest() {

        baseFlyway().load().migrate();
    }

    private static FluentConfiguration baseFlyway() {

        return Flyway.configure()
            .dataSource(DB.jdbcUrl(), DB.username(), DB.password())
            .locations("classpath:db/migration")
            .outOfOrder(true);
    }

    private static void seedLegacyData() throws SQLException {

        try (var connection = connection(); var statement = connection.createStatement()) {

            // Shop legacy: tạo trước V6, không có dòng history nào.
            statement.execute("""
                INSERT INTO shop.shop (id, name, slug, status, status_reason)
                VALUES (gen_random_uuid(), 'Legacy Pending', 'v59-legacy-pending', 'PENDING', NULL),
                       (gen_random_uuid(), 'Legacy Rejected', 'v59-legacy-rejected', 'REJECTED', 'Vi phạm')
                """);

            // Shop đã có history (đi qua transition thật): backfill phải bỏ qua.
            statement.execute("""
                INSERT INTO shop.shop (id, name, slug, status)
                VALUES (gen_random_uuid(), 'Already Audited', 'v59-audited', 'APPROVED')
                """);
            statement.execute("""
                INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, reason)
                SELECT gen_random_uuid(), id, 'PENDING', 'APPROVED', 'duyet'
                FROM shop.shop WHERE slug = 'v59-audited'
                """);
        }
    }

    private static Connection connection() throws SQLException {

        return DriverManager.getConnection(
            DB.jdbcUrl(), DB.username(), DB.password());
    }

    @Test
    void statusColumnsAreDropped() throws SQLException {

        try (var connection = connection(); var statement = connection.createStatement();
            var rs = statement.executeQuery("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'shop' AND table_name = 'shop'
                  AND column_name IN ('status', 'status_reason')
                """)) {

            rs.next();
            assertThat(rs.getLong(1)).isZero();
        }
    }

    @Test
    void legacyShopsAreBackfilledFromCurrentState() throws SQLException {

        try (var connection = connection(); var ps = connection.prepareStatement("""
            SELECT h.from_status, h.to_status, h.reason
            FROM shop.shop s JOIN shop.shop_status_history h ON h.shop_id = s.id
            WHERE s.slug = ?
            """)) {

            ps.setString(1, "v59-legacy-pending");
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject("from_status")).isNull();
                assertThat(rs.getString("to_status")).isEqualTo("PENDING");
                assertThat(rs.getString("reason")).isEqualTo("");
            }

            ps.setString(1, "v59-legacy-rejected");
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("to_status")).isEqualTo("REJECTED");
                assertThat(rs.getString("reason")).isEqualTo("Vi phạm");
            }
        }
    }

    @Test
    void auditedShopIsNotDuplicated() throws SQLException {

        try (var connection = connection(); var ps = connection.prepareStatement("""
            SELECT count(*)
            FROM shop.shop s JOIN shop.shop_status_history h ON h.shop_id = s.id
            WHERE s.slug = 'v59-audited'
            """)) {

            try (var rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getLong(1)).isEqualTo(1L);
            }
        }
    }

    @Test
    void v57IsRecordedInFlywayHistory() throws SQLException {

        try (var connection = connection(); var ps = connection.prepareStatement(
            "SELECT count(*) FROM flyway_schema_history WHERE version = '57'")) {

            try (var rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getLong(1)).isEqualTo(1L);
            }
        }
    }
}
