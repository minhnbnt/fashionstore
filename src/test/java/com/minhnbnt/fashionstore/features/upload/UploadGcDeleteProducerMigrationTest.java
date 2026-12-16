package com.minhnbnt.fashionstore.features.upload;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test producer GC thứ hai (trigger trg_upload_gc_delete trong migration V69): xoá row {@code upload.upload} phải bắn ngay một
 * message {@code upload_gc} mang {@code s3_key} của row cũ, để consumer
 * ({@code apps/upload-gc-worker}) dọn object S3 kể cả khi message hẹn 24h lúc
 * INSERT đã bị ack/archive từ trước (lúc đó row còn được tham chiếu).
 */
class UploadGcDeleteProducerMigrationTest {

    private static final TestcontainersConfiguration.IsolatedDatabase DB =
        TestcontainersConfiguration.isolatedDatabase();

    @BeforeAll
    static void migrateToLatest() {

        Flyway.configure()
            .dataSource(DB.jdbcUrl(), DB.username(), DB.password())
            .locations("classpath:db/migration")
            .outOfOrder(true)
            .load()
            .migrate();
    }

    private static Connection connection() throws SQLException {

        return DriverManager.getConnection(DB.jdbcUrl(), DB.username(), DB.password());
    }

    private static void insertUpload(UUID id, String s3Key) throws SQLException {

        try (var connection = connection();
            var statement = connection.prepareStatement(
                "INSERT INTO upload.upload (id, s3_key, content_type) VALUES (?, ?, 'image/png')")) {

            statement.setObject(1, id);
            statement.setString(2, s3Key);
            statement.executeUpdate();
        }
    }

    private static void deleteUpload(UUID id) throws SQLException {

        try (var connection = connection();
            var statement = connection.prepareStatement("DELETE FROM upload.upload WHERE id = ?")) {

            statement.setObject(1, id);
            statement.executeUpdate();
        }
    }

    private static long scalar(String sql, Object param) throws SQLException {

        try (var connection = connection();
            var statement = connection.prepareStatement(sql)) {

            statement.setObject(1, param);

            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @Test
    void deletingUploadEnqueuesImmediateGcMessage() throws SQLException {

        var id = UUID.randomUUID();
        var s3Key = id + ".png";
        insertUpload(id, s3Key);
        deleteUpload(id);

        assertThat(scalar("SELECT count(*) FROM upload.upload WHERE id = ?", id)).isZero();

        var immediate = 0;
        var delayed = 0;

        try (var connection = connection();
            var statement = connection.prepareStatement("""
                SELECT message ->> 'upload_id', vt <= now() AS immediate
                FROM pgmq.q_upload_gc WHERE message ->> 's3_key' = ?
                """)) {

            statement.setString(1, s3Key);

            try (var rs = statement.executeQuery()) {
                while (rs.next()) {
                    // Cả message lúc INSERT (hẹn 24h) lẫn message lúc DELETE đều mang cùng upload_id.
                    assertThat(UUID.fromString(rs.getString(1))).isEqualTo(id);
                    if (rs.getBoolean(2)) {
                        immediate++;
                    } else {
                        delayed++;
                    }
                }
            }
        }

        // 1 message DELETE sẵn sàng chạy ngay, 1 message INSERT còn hẹn giờ.
        assertThat(immediate).isEqualTo(1);
        assertThat(delayed).isEqualTo(1);
    }

    @Test
    void deletingMissingUploadEnqueuesNothing() throws SQLException {

        var id = UUID.randomUUID();

        deleteUpload(id);

        assertThat(scalar(
            "SELECT count(*) FROM pgmq.q_upload_gc WHERE message ->> 's3_key' = ?", id + ".png"))
            .isZero();
    }
}
