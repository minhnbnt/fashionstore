package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.features.catalog.repository.BannedKeywordRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link BannedKeywordRepository} — SQL tay (đủ loại cũ nhất trước,
 * exists không phân biệt hoa thường) chạy thật trên schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class BannedKeywordRepositoryTest {

    @Autowired
    private BannedKeywordRepository keywords;

    @Autowired
    private JdbcClient jdbc;

    private final String keywordA = "fake-brand-" + UUID.randomUUID().toString().substring(0, 8);
    private final String keywordB = "knockoff-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM ai.banned_keyword WHERE keyword IN (:a, :b)")
            .param("a", keywordA)
            .param("b", keywordB)
            .update();
    }

    @Test
    void findOldestFirstAndCaseInsensitiveExists() {
        insert(keywordA, "PROHIBITED");
        insert(keywordB, "SPAM");

        var all = keywords.findAllOldestFirst();
        // keyword B chèn sau A: nếu xuất hiện cả hai thì A phải đứng trước B
        assertThat(all).extracting("keyword").containsSubsequence(keywordA, keywordB);

        assertThat(keywords.existsByKeywordIgnoringCase(keywordA.toUpperCase(Locale.ROOT))).isTrue();
        assertThat(keywords.existsByKeywordIgnoringCase("no-such-keyword-" + UUID.randomUUID())).isFalse();
    }

    private void insert(String keyword, String violationType) {
        jdbc.sql("""
            INSERT INTO ai.banned_keyword (id, keyword, violation_type, created_at)
            VALUES (:id, :keyword, :violationType, now())
            """)
            .param("id", UUID.randomUUID())
            .param("keyword", keyword)
            .param("violationType", violationType)
            .update();
    }
}
