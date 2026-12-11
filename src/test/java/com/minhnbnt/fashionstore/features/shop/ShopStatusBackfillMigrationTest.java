package com.minhnbnt.fashionstore.features.shop;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Migration test V57 (file gộp V57–V59): trạng thái shop về một nguồn chân lý duy nhất ở
 * {@code shop_status_history}. Seed ở trạng thái V54 (các cột {@code status}/{@code status_reason}/
 * {@code approved_by}/{@code approved_at}/{@code submitted_at} còn nguyên): shop legacy tạo trước
 * V6 KHÔNG có dòng history nào phải được dựng lại trail từ snapshot, giữ nguyên timestamp thật
 * (submitted_at/approved_at/approved_by) chứ không stamp {@code updated_at} — "lần cuối đụng" là
 * một thời điểm khác thời điểm sự kiện. Shop ĐÃ có history không bị nhân đôi; sau đó các cột bị drop.
 */
class ShopStatusBackfillMigrationTest {

    private static final UUID LEGACY_ADMIN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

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

            // Actor cho approved_by (FK sang user_profile).
            statement.execute("""
                INSERT INTO identity.user_profile (id, email, display_name, role, status)
                VALUES ('%s', 'legacy-admin@v59.test', 'Legacy Admin', 'ADMIN', 'ACTIVE')
                """.formatted(LEGACY_ADMIN_ID));

            // Shop legacy: tạo trước V6, không có dòng history nào. Timestamp tách bạch để bắt
            // lỗi backfill stamp updated_at: submitted < approved < updated_at (updated_at chỉ
            // là "lần cuối đụng vào row", không phải thời điểm của sự kiện nào).
            statement.execute("""
                INSERT INTO shop.shop (id, name, slug, status, status_reason, approved_by, approved_at, submitted_at, created_at, updated_at)
                VALUES
                  (gen_random_uuid(), 'Legacy Pending', 'v59-legacy-pending', 'PENDING', NULL, NULL,
                   NULL, '2025-01-05T10:00:00+00:00', '2025-01-01T10:00:00+00:00', '2025-06-01T10:00:00+00:00'),
                  (gen_random_uuid(), 'Legacy Rejected', 'v59-legacy-rejected', 'REJECTED', 'Vi phạm', NULL,
                   NULL, '2025-02-05T10:00:00+00:00', '2025-02-01T10:00:00+00:00', '2025-06-02T10:00:00+00:00'),
                  (gen_random_uuid(), 'Legacy Approved', 'v59-legacy-approved', 'APPROVED', NULL,
                   '%s', '2025-03-10T10:00:00+00:00', '2025-03-05T10:00:00+00:00',
                   '2025-03-01T10:00:00+00:00', '2025-06-03T10:00:00+00:00')
                """.formatted(LEGACY_ADMIN_ID));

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
                  AND column_name IN ('status', 'status_reason', 'approved_by', 'approved_at', 'submitted_at')
                """)) {

            rs.next();
            assertThat(rs.getLong(1)).isZero();
        }
    }

    @Test
    void legacyPendingShopBackfilledFromSubmittedAt() throws SQLException {

        try (var connection = connection(); var ps = connection.prepareStatement("""
            SELECT h.from_status, h.to_status, h.reason, h.created_at
            FROM shop.shop s JOIN shop.shop_status_history h ON h.shop_id = s.id
            WHERE s.slug = 'v59-legacy-pending'
            ORDER BY h.created_at
            """)) {

            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("from_status")).isNull();
                assertThat(rs.getString("to_status")).isEqualTo("PENDING");
                assertThat(rs.getString("reason")).isEqualTo("");
                assertThat(rs.getTimestamp("created_at").toInstant())
                    .isEqualTo(Instant.parse("2025-01-05T10:00:00Z"));
                assertThat(rs.next()).isFalse();
            }
        }
    }

    @Test
    void legacyRejectedShopBackfilledWithPendingThenRejected() throws SQLException {

        try (var connection = connection(); var ps = connection.prepareStatement("""
            SELECT h.from_status, h.to_status, h.reason, h.created_at
            FROM shop.shop s JOIN shop.shop_status_history h ON h.shop_id = s.id
            WHERE s.slug = 'v59-legacy-rejected'
            ORDER BY h.created_at
            """)) {

            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("from_status")).isNull();
                assertThat(rs.getString("to_status")).isEqualTo("PENDING");
                assertThat(rs.getTimestamp("created_at").toInstant())
                    .isEqualTo(Instant.parse("2025-02-05T10:00:00Z"));

                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("from_status")).isEqualTo("PENDING");
                assertThat(rs.getString("to_status")).isEqualTo("REJECTED");
                assertThat(rs.getString("reason")).isEqualTo("Vi phạm");
                assertThat(rs.next()).isFalse();
            }
        }
    }

    @Test
    void legacyApprovedShopKeepsRealApprovalTimestampAndActor() throws SQLException {

        // approved_at = 2025-03-10, approved_by = legacy admin — updated_at (2025-06-03)
        // là bẫy: backfill stamp theo updated_at là test đỏ ngay.
        try (var connection = connection(); var ps = connection.prepareStatement("""
            SELECT h.from_status, h.to_status, h.changed_by, h.created_at
            FROM shop.shop s JOIN shop.shop_status_history h ON h.shop_id = s.id
            WHERE s.slug = 'v59-legacy-approved'
            ORDER BY h.created_at
            """)) {

            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("from_status")).isNull();
                assertThat(rs.getString("to_status")).isEqualTo("PENDING");
                assertThat(rs.getTimestamp("created_at").toInstant())
                    .isEqualTo(Instant.parse("2025-03-05T10:00:00Z"));

                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("from_status")).isEqualTo("PENDING");
                assertThat(rs.getString("to_status")).isEqualTo("APPROVED");
                assertThat(rs.getObject("changed_by")).isEqualTo(LEGACY_ADMIN_ID);
                assertThat(rs.getTimestamp("created_at").toInstant())
                    .isEqualTo(Instant.parse("2025-03-10T10:00:00Z"));
                assertThat(rs.next()).isFalse();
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
