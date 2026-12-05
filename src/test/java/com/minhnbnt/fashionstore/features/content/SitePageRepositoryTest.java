package com.minhnbnt.fashionstore.features.content;

import com.minhnbnt.fashionstore.features.content.repository.SitePageRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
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
 * Coverage test cho {@link SitePageRepository} — mọi method query chạy thật trên
 * schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SitePageRepositoryTest {

    @Autowired
    private SitePageRepository pages;

    @Autowired
    private JdbcClient jdbc;

    private UUID publishedId;
    private UUID draftId;

    @BeforeEach
    void setUp() {
        publishedId = UUID.randomUUID();
        draftId = UUID.randomUUID();
        var now = Instant.now();

        insertPage(publishedId, "about-us-" + publishedId, "PUBLISHED", now.minusSeconds(60));
        insertPage(draftId, "draft-page-" + draftId, "DRAFT", now);
    }

    private void insertPage(UUID id, String slug, String status, Instant updatedAt) {
        jdbc.sql("""
            INSERT INTO content.site_page (id, slug, title, content, footer_group, sort_order, status, created_at, updated_at)
            VALUES (:id, :slug, 'Title', '<p>body</p>', 'ABOUT', 1, :status, :created, :updated)
            """)
            .param("id", id)
            .param("slug", slug)
            .param("status", status)
            .param("created", java.sql.Timestamp.from(updatedAt))
            .param("updated", java.sql.Timestamp.from(updatedAt))
            .update();
    }

    @Test
    void findAllOrdersByUpdatedAtDesc() {
        var all = pages.findAllByOrderByUpdatedAtDesc();
        // seed V12 có sẵn trang chính sách: chỉ assert fixture của mình + thứ tự updated_at mới nhất lên đầu
        assertThat(all).extracting("id").contains(publishedId, draftId);
        var ids = all.stream().map(page -> page.getId()).toList();
        assertThat(ids.indexOf(draftId)).isLessThan(ids.indexOf(publishedId));
    }

    @Test
    void findPublishedOnlyReturnsPublished() {
        assertThat(pages.findPublished()).extracting("id").contains(publishedId).doesNotContain(draftId);
    }

    @Test
    void findPublishedBySlugIgnoresDraft() {
        assertThat(pages.findPublishedBySlug("about-us-" + publishedId)).isPresent();
        assertThat(pages.findPublishedBySlug("draft-page-" + draftId)).isEmpty();
    }

    @Test
    void existsBySlug() {
        assertThat(pages.existsBySlug("about-us-" + publishedId)).isTrue();
        assertThat(pages.existsBySlug("missing-" + UUID.randomUUID())).isFalse();
    }

    @Test
    void existsBySlugOnOtherPage() {
        var slug = "about-us-" + publishedId;
        assertThat(pages.existsBySlugOnOtherPage(slug, draftId)).isTrue();
        assertThat(pages.existsBySlugOnOtherPage(slug, publishedId)).isFalse();
    }
}
