package com.minhnbnt.fashionstore.features.settings;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link SystemSettingRepository} — SQL tay chạy thật trên
 * schema domain (sau V54). Dùng key riêng có tiền tố test để không đụng seed.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SystemSettingRepositoryTest {

    private static final String KEY = "test.coverage." + UUID.randomUUID();

    @Autowired
    private SystemSettingRepository settings;

    @Autowired
    private JdbcClient jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM settings.system_setting WHERE \"key\" = :key")
            .param("key", KEY)
            .update();
    }

    @Test
    void findAllForUpdateSeesOwnKey() {
        jdbc.sql("INSERT INTO settings.system_setting (\"key\", value, updated_at) VALUES (:key, 'v1', now())")
            .param("key", KEY)
            .update();

        assertThat(settings.findAllForUpdate()).containsEntry(KEY, "v1");
        assertThat(settings.findAll()).containsEntry(KEY, "v1");
    }

    @Test
    void updateReplacesValueAndRecordsUpdater() {
        jdbc.sql("INSERT INTO settings.system_setting (\"key\", value, updated_at) VALUES (:key, 'v1', now())")
            .param("key", KEY)
            .update();

        var adminId = UUID.randomUUID();
        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Admin')")
            .param("id", adminId)
            .param("email", "settings-admin-" + adminId + "@test.local")
            .update();

        settings.update(KEY, "v2", adminId);

        assertThat(settings.findAll()).containsEntry(KEY, "v2");
        var updatedBy = jdbc.sql("SELECT updated_by FROM settings.system_setting WHERE \"key\" = :key")
            .param("key", KEY)
            .query(UUID.class)
            .single();
        assertThat(updatedBy).isEqualTo(adminId);
    }
}
