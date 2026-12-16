package com.minhnbnt.fashionstore.features.upload;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test hàm {@code upload.upload_is_referenced} (V69) — consumer GC phía Node
 * ({@code apps/upload-gc-worker}) hỏi hàm này trước khi xoá object: còn bất kỳ
 * FK nghiệp vụ nào trỏ tới upload là giữ file, không thì xoá. Riêng
 * {@code catalog.product_embedding.upload_id} cố ý KHÔNG tính (V46 đặt
 * ON DELETE SET NULL để consumer không bị chặn) — embedding là bản phái sinh
 * của product_image, không giữ file sống.
 */
class UploadGcFunctionMigrationTest {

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

    private static UUID insertUpload() throws SQLException {

        var id = UUID.randomUUID();

        try (var connection = connection();
            var statement = connection.prepareStatement(
                "INSERT INTO upload.upload (id, s3_key, content_type) VALUES (?, ?, 'image/png')")) {

            statement.setObject(1, id);
            statement.setString(2, id + ".png");
            statement.executeUpdate();
        }

        return id;
    }

    private static boolean isReferenced(UUID uploadId) throws SQLException {

        try (var connection = connection();
            var statement = connection.prepareStatement(
                "SELECT upload.upload_is_referenced(?)")) {

            statement.setObject(1, uploadId);

            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    @Test
    void unreferencedUploadIsNotReferenced() throws SQLException {

        assertThat(isReferenced(insertUpload())).isFalse();
    }

    @Test
    void nonexistentUploadIsNotReferenced() throws SQLException {

        // Consumer retry sau khi row đã bị xoá ở vòng trước: trả false để xoá tiếp object.
        assertThat(isReferenced(UUID.randomUUID())).isFalse();
    }

    @Test
    void uploadReferencedBySiteBannerIsReferencedUntilDetached() throws SQLException {

        var uploadId = insertUpload();
        var bannerId = UUID.randomUUID();

        try (var connection = connection();
            var statement = connection.prepareStatement(
                "INSERT INTO content.site_banner (id, placement, title, image_upload_id) VALUES (?, 'HOME_CAROUSEL', 'GC test', ?)")) {

            statement.setObject(1, bannerId);
            statement.setObject(2, uploadId);
            statement.executeUpdate();
        }

        assertThat(isReferenced(uploadId)).isTrue();

        // image_upload_id NOT NULL nên "detach" ở bảng này là xoá row banner.
        try (var connection = connection();
            var statement = connection.prepareStatement(
                "DELETE FROM content.site_banner WHERE id = ?")) {

            statement.setObject(1, bannerId);
            statement.executeUpdate();
        }

        assertThat(isReferenced(uploadId)).isFalse();
    }

    @Test
    void uploadReferencedByAvatarIsReferenced() throws SQLException {

        var uploadId = insertUpload();

        try (var connection = connection();
            var statement = connection.prepareStatement(
                "INSERT INTO identity.user_profile (id, email, display_name, avatar_upload_id) VALUES (?, ?, 'GC Test', ?)")) {

            statement.setObject(1, UUID.randomUUID());
            statement.setString(2, "gc-" + uploadId + "@t.local");
            statement.setObject(3, uploadId);
            statement.executeUpdate();
        }

        assertThat(isReferenced(uploadId)).isTrue();
    }

    /**
     * Chốt danh sách FK trỏ vào {@code upload.upload} trong catalog: thêm FK mới
     * mà quên thêm vào {@code upload_is_referenced} (hoặc ngược lại) là test này đỏ.
     * 19 FK: 18 tính vào hàm + {@code catalog.product_embedding.upload_id} bị loại cố ý.
     */
    @Test
    void foreignKeysToUploadMatchExpectedList() throws SQLException {

        var actual = new TreeSet<String>();

        try (var connection = connection();
            var statement = connection.createStatement();
            var rs = statement.executeQuery("""
                SELECT ns.nspname || '.' || child.relname || '.' || att.attname
                FROM pg_constraint con
                JOIN pg_class child ON child.oid = con.conrelid
                JOIN pg_namespace ns ON ns.oid = child.relnamespace
                JOIN LATERAL unnest(con.conkey) AS k(attnum) ON true
                JOIN pg_attribute att ON att.attrelid = child.oid AND att.attnum = k.attnum
                WHERE con.contype = 'f' AND con.confrelid = 'upload.upload'::regclass
                """)) {

            while (rs.next()) {
                actual.add(rs.getString(1));
            }
        }

        assertThat(actual).isEqualTo(expectedForeignKeys());
    }

    private static Set<String> expectedForeignKeys() {

        return Set.of(
            "identity.user_profile.avatar_upload_id",
            "shop.shop.logo_upload_id",
            "shop.shop.banner_upload_id",
            "shop.shop.id_doc_upload_id",
            "shop.shop.business_cert_upload_id",
            "shop.shop.id_front_upload_id",
            "shop.shop.id_back_upload_id",
            "shop.shop.id_selfie_upload_id",
            "catalog.product_image.upload_id",
            "catalog.product.video_upload_id",
            "catalog.product.garment_upload_id",
            "catalog.product_garment.upload_id",
            "catalog.product_embedding.upload_id",
            "content.site_banner.image_upload_id",
            "content.site_banner.mobile_image_upload_id",
            "content.site_popup.image_upload_id",
            "chat.chat_message.image_upload_id",
            "review.review_media.upload_id",
            "orders.return_evidence.upload_id");
    }
}
