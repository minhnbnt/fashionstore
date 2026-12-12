package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.features.shop.service.ShopService;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.review.repository.ReviewRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductRepository;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.Product;
import com.minhnbnt.fashionstore.model.Review;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Audit 2026-12-05 mục 6 — đợt quét rác V52:
 * <ul>
 *   <li>Mọi bảng có cột {@code updated_at} đều phải có trigger {@code set_updated_at} làm backstop
 *       — trước đây chỉ 4 bảng của V1 được gắn, {@code review.helpful_count} cập nhật bằng raw SQL
 *       nên {@code updated_at} đứng im.</li>
 *   <li>{@code shop.id_issued_date} chuyển {@code TEXT} → {@code DATE} (controller đã validate
 *       dd/MM/yyyy từ trước; format API giữ nguyên).</li>
 * </ul>
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbAuditCleanupSchemaTest {

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private ProductRepository products;

    @Autowired
    private ReviewRepository reviews;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("cleanup-" + id + "@t.local", "Cleanup User"));
        return id;
    }

    private UUID reviewFor(UUID shopId, UUID ownerId) {
        var product = products.save(Product.create(
            shopId,
            null,
            "Ao Cleanup",
            "cleanup-review-" + UUID.randomUUID(),
            ""
        ));
        var review = Review.create(
            product.getId(),
            mirroredUser(),
            null,
            "Buyer",
            null,
            5,
            "San pham dung mo ta va dep",
            new String[0],
            false
        );

        return reviews.save(review).getId();
    }

    private OffsetDateTime updatedAtOf(UUID reviewId) {
        return jdbc.sql("SELECT updated_at FROM review.review WHERE id = :id")
            .param("id", reviewId)
            .query((rs, rowNum) -> rs.getObject("updated_at", OffsetDateTime.class))
            .single();
    }

    @Test
    void everyTableWithUpdatedAtHasTrigger() {
        var missing = jdbc.sql("""
            SELECT c.table_name
            FROM information_schema.columns c
            WHERE c.table_schema = 'shop'
              AND c.column_name = 'updated_at'
              AND NOT EXISTS (
                  SELECT 1
                  FROM information_schema.triggers t
                  WHERE t.event_object_table = c.table_name
                    AND t.action_statement LIKE '%set_updated_at()%'
              )
            ORDER BY c.table_name
            """)
            .query((rs, rowNum) -> rs.getString(1))
            .list();

        assertThat(missing).isEmpty();
    }

    @Test
    void reviewUpdatedAtAdvancesOnHelpfulCountUpdate() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop Cleanup Trigger", "cleanup-trigger-" + UUID.randomUUID()));
        shops.approve(adminId, shop.id());
        var reviewId = reviewFor(shop.id(), ownerId);
        jdbc.sql("UPDATE review.review SET updated_at = now() - interval '1 hour' WHERE id = :id")
            .param("id", reviewId)
            .update();
        var before = updatedAtOf(reviewId);

        reviews.incrementHelpfulCount(reviewId);

        assertThat(updatedAtOf(reviewId)).isAfter(before);
    }

    @Test
    void idIssuedDateColumnIsDate() {
        var dataType = jdbc.sql("""
            SELECT data_type
            FROM information_schema.columns
            WHERE table_schema = 'shop' AND table_name = 'shop' AND column_name = 'id_issued_date'
            """)
            .query((rs, rowNum) -> rs.getString(1))
            .single();

        assertThat(dataType).isEqualTo("date");
    }

    @Test
    void registerShopStoresIdIssuedDateAsDate() {
        var ownerId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop Cleanup Date", "cleanup-date-" + UUID.randomUUID()));

        var stored = jdbc.sql("SELECT id_issued_date FROM shop.shop WHERE id = :id")
            .param("id", shop.id())
            .query((rs, rowNum) -> rs.getObject("id_issued_date", LocalDate.class))
            .single();

        assertThat(stored).isEqualTo(LocalDate.of(2021, 1, 1));
    }
}
