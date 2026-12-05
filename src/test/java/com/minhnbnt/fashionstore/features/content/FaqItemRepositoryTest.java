package com.minhnbnt.fashionstore.features.content;

import com.minhnbnt.fashionstore.features.content.repository.FaqItemRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link FaqItemRepository} — method query chạy thật trên
 * schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class FaqItemRepositoryTest {

    @Autowired
    private FaqItemRepository faqs;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        insertFaq(UUID.randomUUID(), "Faq published", true, 1);
        insertFaq(UUID.randomUUID(), "Faq hidden", false, 2);
    }

    private void insertFaq(UUID id, String question, boolean published, int sortOrder) {
        jdbc.sql("""
            INSERT INTO content.faq_item (id, category, question, answer, sort_order, published, created_at, updated_at)
            VALUES (:id, 'SHIPPING', :question, 'Answer', :sortOrder, :published, now(), now())
            """)
            .param("id", id)
            .param("question", question)
            .param("sortOrder", sortOrder)
            .param("published", published)
            .update();
    }

    @Test
    void findPublishedOnlyReturnsPublished() {
        var published = faqs.findPublished();
        assertThat(published).extracting("question").contains("Faq published").doesNotContain("Faq hidden");
    }
}
