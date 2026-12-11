package com.minhnbnt.fashionstore.features.content;

import com.minhnbnt.fashionstore.features.content.repository.SitePopupRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link SitePopupRepository} — mọi method query chạy thật trên
 * schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SitePopupRepositoryTest {

    @Autowired
    private SitePopupRepository popups;

    @Autowired
    private JdbcClient jdbc;

    private UUID runningId;
    private UUID idleId;

    @BeforeEach
    void setUp() {
        runningId = UUID.randomUUID();
        idleId = UUID.randomUUID();
        var now = Instant.now();

        insertPopup(runningId, "popup-running-" + runningId, true, now.minusSeconds(3600), now.plusSeconds(3600), 5);
        insertPopup(idleId, "popup-idle-" + idleId, false, null, null, 1);
    }

    private void insertPopup(UUID id, String name, boolean active, @Nullable Instant startsAt, @Nullable Instant endsAt, int priority) {
        java.sql.Timestamp startsAtTs = null;
        if (startsAt != null) {
            startsAtTs = java.sql.Timestamp.from(startsAt);
        }
        java.sql.Timestamp endsAtTs = null;
        if (endsAt != null) {
            endsAtTs = java.sql.Timestamp.from(endsAt);
        }
        jdbc.sql("""
            INSERT INTO content.site_popup (id, name, title, body, audience, frequency, delay_seconds, priority,
                                            active, starts_at, ends_at, created_at, updated_at)
            VALUES (:id, :name, 'Title', 'Body', 'ALL', 'EVERY_VISIT', 0, :priority,
                    :active, :startsAt, :endsAt, now(), now())
            """)
            .param("id", id)
            .param("name", name)
            .param("priority", priority)
            .param("active", active)
            .param("startsAt", startsAtTs)
            .param("endsAt", endsAtTs)
            .update();
    }

    @Test
    void findAllForAdminReturnsBoth() {
        // DB shared, test chạy parallel: class khác (SiteContentServiceTest) có thể vừa tạo popup
        // — chỉ khẳng định 2 popup của test này có mặt, không khẳng định số dòng toàn bảng.
        assertThat(popups.findAllForAdmin()).extracting("id").contains(runningId, idleId);
    }

    @Test
    void findRunningOnlyReturnsActiveWithinWindow() {
        assertThat(popups.findRunning(Instant.now())).extracting("id").contains(runningId).doesNotContain(idleId);
    }
}
