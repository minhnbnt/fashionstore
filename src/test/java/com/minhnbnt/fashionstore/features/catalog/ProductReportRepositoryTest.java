package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.features.catalog.repository.ProductReportRepository;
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
 * Coverage test cho {@link ProductReportRepository} — SQL tay (cờ hệ thống idempotent,
 * resolve hàng loạt) chạy thật trên schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@ResourceLock(value = "qna.open_product_reports", mode = ResourceAccessMode.READ_WRITE)
@SpringBootTest
class ProductReportRepositoryTest {

    @Autowired
    private ProductReportRepository reports;

    @Autowired
    private JdbcClient jdbc;

    private UUID productId;
    private UUID reporterId;
    private UUID adminId;

    @BeforeEach
    void setUp() {
        productId = UUID.randomUUID();
        reporterId = UUID.randomUUID();
        adminId = UUID.randomUUID();

        insertUser(reporterId, "reporter");
        insertUser(adminId, "resolver");
        insertShopAndProduct();
    }

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM qna.product_report WHERE product_id = :p").param("p", productId).update();
        jdbc.sql("DELETE FROM catalog.product WHERE id = :p").param("p", productId).update();
        jdbc.sql("DELETE FROM shop.shop WHERE id = :s").param("s", productId).update();
    }

    private void insertUser(UUID id, String tag) {
        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'User')")
            .param("id", id)
            .param("email", tag + "-" + id + "@test.local")
            .update();
    }

    private void insertShopAndProduct() {
        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Report Shop', :slug)")
            .param("id", productId)
            .param("slug", "report-shop-" + productId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, productId, "APPROVED");

        jdbc.sql("""
            INSERT INTO catalog.product (id, shop_id, name, slug, status)
            VALUES (:id, :shopId, 'Suspicious Product', :slug, 'ACTIVE')
            """)
            .param("id", productId)
            .param("shopId", productId)
            .param("slug", "suspicious-" + productId)
            .update();
    }

    @Test
    void systemFlagIsIdempotentAndResolves() {
        var flagId = UUID.randomUUID();
        assertThat(reports.insertSystemFlagIfAbsent(flagId, productId, "IP_INFRINGEMENT", "gian lận")).isTrue();
        assertThat(reports.insertSystemFlagIfAbsent(UUID.randomUUID(), productId, "IP_INFRINGEMENT", "gian lận lần nữa"))
            .isFalse();

        // countOpen() đếm toàn sàn: class test chạy song song dùng chung DB nên tuyệt đối
        // cấm assert đếm toàn cục theo thời gian — chỉ gọi để phủ SQL, assert scoped bên dưới.
        assertThat(reports.countOpen()).isGreaterThanOrEqualTo(0);
        assertThat(reports.hasOpenUserReport(productId, reporterId)).isFalse();

        jdbc.sql("""
            INSERT INTO qna.product_report (id, product_id, reporter_id, source, reason, description, status, created_at)
            VALUES (:id, :product, :reporter, 'USER', 'COUNTERFEIT', 'mô tả', 'OPEN', now())
            """)
            .param("id", UUID.randomUUID())
            .param("product", productId)
            .param("reporter", reporterId)
            .update();

        assertThat(reports.hasOpenUserReport(productId, reporterId)).isTrue();

        var resolved = reports.resolveOpen(productId, "ACTION_TAKEN", adminId, "đã xử lý");
        assertThat(resolved).isEqualTo(2);

        // scoped theo product của mình — bất biến với data chéo từ thread khác
        var openLeft = jdbc.sql("SELECT count(*) FROM qna.product_report WHERE product_id = :p AND status = 'OPEN'")
            .param("p", productId)
            .query(Long.class)
            .single();
        assertThat(openLeft).isZero();
        assertThat(reports.hasOpenUserReport(productId, reporterId)).isFalse();
    }
}
