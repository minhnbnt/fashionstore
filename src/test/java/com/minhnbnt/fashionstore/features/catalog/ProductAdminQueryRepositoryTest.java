package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.features.catalog.repository.ProductAdminQueryRepository;
import com.minhnbnt.fashionstore.model.ProductStatus;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link ProductAdminQueryRepository} — SQL tay màn admin sản phẩm
 * (search/count/findById/history/reports/keywords/scanCandidates) chạy thật trên
 * schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@ResourceLock(value = "qna.open_product_reports", mode = ResourceAccessMode.READ_WRITE)
@SpringBootTest
class ProductAdminQueryRepositoryTest {

    @Autowired
    private ProductAdminQueryRepository adminProducts;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;
    private UUID ownerId;
    private UUID categoryId;
    private UUID productId;
    private UUID keywordId;
    private final String productName = "Suspicious Ao Thun";

    @BeforeEach
    void setUp() {
        shopId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        categoryId = UUID.randomUUID();
        productId = UUID.randomUUID();
        keywordId = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Owner')")
            .param("id", ownerId)
            .param("email", "admin-product-owner-" + ownerId + "@test.local")
            .update();

        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Product Admin Shop', :slug)")
            .param("id", shopId)
            .param("slug", "admin-product-shop-" + shopId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, shopId, "APPROVED");

        jdbc.sql("INSERT INTO catalog.category (id, name, slug, sort_order) VALUES (:id, 'Ao Nam', :slug, 9999)")
            .param("id", categoryId)
            .param("slug", "ao-nam-" + categoryId)
            .update();

        jdbc.sql("""
            INSERT INTO catalog.product (id, shop_id, category_id, name, slug, status, description)
            VALUES (:id, :shopId, :catId, :name, :slug, 'ACTIVE', 'hang dep gia re')
            """)
            .param("id", productId)
            .param("shopId", shopId)
            .param("catId", categoryId)
            .param("name", productName)
            .param("slug", "suspicious-" + productId)
            .update();

        jdbc.sql("""
            INSERT INTO catalog.product_moderation_history (id, product_id, from_status, to_status, violation_type, reason, created_at)
            VALUES (:id, :productId, 'ACTIVE', 'BANNED', 'IP_INFRINGEMENT', 'vi pham', now())
            """)
            .param("id", UUID.randomUUID())
            .param("productId", productId)
            .update();

        jdbc.sql("""
            INSERT INTO qna.product_report (id, product_id, reporter_id, source, reason, description, status, created_at)
            VALUES (:id, :productId, :reporter, 'USER', 'COUNTERFEIT', 'mô tả', 'OPEN', now())
            """)
            .param("id", UUID.randomUUID())
            .param("productId", productId)
            .param("reporter", ownerId)
            .update();

        jdbc.sql("""
            INSERT INTO ai.banned_keyword (id, keyword, violation_type, created_by, created_at)
            VALUES (:id, :keyword, 'SPAM', :by, now())
            """)
            .param("id", keywordId)
            .param("keyword", "admin-kw-" + keywordId)
            .param("by", ownerId)
            .update();
    }

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM qna.product_report WHERE product_id = :p").param("p", productId).update();
        jdbc.sql("DELETE FROM catalog.product_moderation_history WHERE product_id = :p").param("p", productId).update();
        jdbc.sql("DELETE FROM catalog.product WHERE id = :p").param("p", productId).update();
        jdbc.sql("DELETE FROM ai.banned_keyword WHERE id = :k").param("k", keywordId).update();
        jdbc.sql("DELETE FROM catalog.category WHERE id = :c").param("c", categoryId).update();
        jdbc.sql("DELETE FROM shop.shop WHERE id = :s").param("s", shopId).update();
    }

    @Test
    void searchFindsByShopAndQuery() {
        assertThat(adminProducts.search(null, shopId, null, false, 0, 10)).extracting("id").contains(productId);
        assertThat(adminProducts.search(null, shopId, productName, false, 0, 10)).extracting("id").contains(productId);
        assertThat(adminProducts.count(null, shopId, null, false)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void countByStatusHasActiveKey() {
        assertThat(adminProducts.countByStatus()).containsKey(ProductStatus.ACTIVE);
    }

    @Test
    void findByIdReturnsProduct() {
        assertThat(adminProducts.findById(productId)).isPresent();
        assertThat(adminProducts.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void historyAndReportsReturnFixtureRows() {
        assertThat(adminProducts.history(productId)).hasSize(1);
        assertThat(adminProducts.history(productId).get(0).toStatus()).isEqualTo("BANNED");

        var productReports = adminProducts.reports(productId);
        assertThat(productReports).hasSize(1);
        assertThat(productReports.get(0).source()).isEqualTo("USER");
    }

    @Test
    void keywordsRoundTrip() {
        assertThat(adminProducts.keywords()).extracting("id").contains(keywordId);
        assertThat(adminProducts.findKeyword(keywordId)).isPresent();
        assertThat(adminProducts.findKeyword(UUID.randomUUID())).isEmpty();
    }

    @Test
    void scanCandidatesMatchesProductByName() {
        var candidates = adminProducts.scanCandidates(new UUID(0L, 0L), 10_000);
        assertThat(candidates).extracting("id").contains(productId);
    }
}
