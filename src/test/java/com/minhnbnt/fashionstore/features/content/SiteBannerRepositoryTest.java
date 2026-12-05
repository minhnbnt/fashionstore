package com.minhnbnt.fashionstore.features.content;

import com.minhnbnt.fashionstore.features.content.repository.SiteBannerRepository;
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
 * Coverage test cho {@link SiteBannerRepository} — mọi method query chạy thật trên
 * schema domain (sau V54); banner.image_upload_id NOT NULL FK → upload.upload
 * nên fixture phải có row upload.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SiteBannerRepositoryTest {

    @Autowired
    private SiteBannerRepository banners;

    @Autowired
    private JdbcClient jdbc;

    private UUID uploadId;
    private UUID runningId;
    private UUID idleId;

    @BeforeEach
    void setUp() {
        uploadId = UUID.randomUUID();
        runningId = UUID.randomUUID();
        idleId = UUID.randomUUID();
        var now = Instant.now();

        jdbc.sql("INSERT INTO upload.upload (id, s3_key, content_type) VALUES (:id, :key, 'image/png')")
            .param("id", uploadId)
            .param("key", "banners/" + uploadId + ".png")
            .update();

        insertBanner(runningId, "HOME_CAROUSEL", true, now.minusSeconds(3600), now.plusSeconds(3600), 1);
        insertBanner(idleId, "HOME_CAROUSEL", false, null, null, 2);
    }

    private void insertBanner(UUID id, String placement, boolean active, @Nullable Instant startsAt, @Nullable Instant endsAt, int sortOrder) {
        java.sql.Timestamp startsAtTs = null;
        if (startsAt != null) {
            startsAtTs = java.sql.Timestamp.from(startsAt);
        }
        java.sql.Timestamp endsAtTs = null;
        if (endsAt != null) {
            endsAtTs = java.sql.Timestamp.from(endsAt);
        }
        jdbc.sql("""
            INSERT INTO content.site_banner (id, placement, title, image_upload_id, link_url, sort_order,
                                             active, starts_at, ends_at, created_at, updated_at)
            VALUES (:id, :placement, 'Title', :uploadId, '/promo', :sortOrder,
                    :active, :startsAt, :endsAt, now(), now())
            """)
            .param("id", id)
            .param("placement", placement)
            .param("uploadId", uploadId)
            .param("sortOrder", sortOrder)
            .param("active", active)
            .param("startsAt", startsAtTs)
            .param("endsAt", endsAtTs)
            .update();
    }

    @Test
    void findAllForAdminReturnsBoth() {
        assertThat(banners.findAllForAdmin()).extracting("id").containsExactlyInAnyOrder(runningId, idleId);
    }

    @Test
    void findByPlacementForAdminFiltersPlacement() {
        assertThat(banners.findByPlacementForAdmin("HOME_CAROUSEL")).extracting("id")
            .contains(runningId, idleId);
        assertThat(banners.findByPlacementForAdmin("NOWHERE")).isEmpty();
    }

    @Test
    void findRunningOnlyReturnsActiveWithinWindow() {
        assertThat(banners.findRunning("HOME_CAROUSEL", Instant.now())).extracting("id").contains(runningId).doesNotContain(idleId);
    }
}
