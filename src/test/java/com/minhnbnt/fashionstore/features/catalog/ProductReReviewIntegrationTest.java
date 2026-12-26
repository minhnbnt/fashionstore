package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.AttachImagesRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.ImageItemRequest;
import com.minhnbnt.fashionstore.dto.catalog.ProductResponse;
import com.minhnbnt.fashionstore.dto.catalog.UpdateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.UpdateVariantRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.Upload;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shop chưa uy tín đổi nội dung sản phẩm đã duyệt thì sản phẩm phải về hàng chờ duyệt.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ProductReReviewIntegrationTest {

    @Autowired
    private CatalogService catalog;

    @Autowired
    private UserService users;

    @Autowired
    private ShopService shops;

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    private UUID ownerId;

    private UUID adminId;

    private UUID shopId;

    private ProductResponse product;

    @BeforeEach
    void createApprovedProductOfUntrustedShop() {
        ownerId = mirroredUser();
        adminId = mirroredUser();
        var slug = "re-review-" + UUID.randomUUID().toString().substring(0, 8);
        shopId = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug)).id();
        shops.approve(adminId, shopId);

        var categoryId = jdbc.sql("SELECT id FROM catalog.category ORDER BY sort_order ASC LIMIT 1")
            .query(UUID.class)
            .single();
        product = catalog.createProduct(ownerId, shopId, new CreateProductRequest(
            "Áo thun trơn", slug, "Mô tả gốc", categoryId,
            List.of(new CreateVariantRequest("SKU-" + slug, "M", "Đen", 100000L, null, 10, true)),
            List.of(
                new ImageItemRequest(newImage(), null, 0),
                new ImageItemRequest(newImage(), null, 1),
                new ImageItemRequest(newImage(), null, 2)
            ),
            null, null, null, null, null, null, null, null, null, null, null, "ACTIVE"
        ));
        catalog.approveProduct(adminId, product.id());
    }

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "U"));
        return id;
    }

    private UUID newImage() {
        return uploads.save(Upload.create("re-review-" + UUID.randomUUID() + ".webp", "image/webp")).getId();
    }

    private List<ImageItemRequest> currentImages() {
        return product.images().stream()
            .map(image -> new ImageItemRequest(image.uploadId(), null, image.sortOrder()))
            .toList();
    }

    private String update(@Nullable String name, @Nullable String status, @Nullable List<ImageItemRequest> images) {
        return catalog.updateProduct(ownerId, shopId, product.id(), new UpdateProductRequest(
            name, null, null, status, null, images,
            null, null, null, null, null, null, null, null, null, null, null
        )).status();
    }

    private String statusInDb() {
        return jdbc.sql("SELECT status FROM catalog.product WHERE id = :id")
            .param("id", product.id())
            .query(String.class)
            .single();
    }

    @Test
    void renameReturnsProductToReviewAndWritesHistory() {
        assertThat(update("Tên khác hẳn", "ACTIVE", null)).isEqualTo("PENDING");
        assertThat(statusInDb()).isEqualTo("PENDING");

        var transitions = jdbc.sql("""
                SELECT from_status || '>' || to_status FROM catalog.product_moderation_history
                WHERE product_id = :id AND changed_by = :owner
                """)
            .param("id", product.id())
            .param("owner", ownerId)
            .query(String.class)
            .list();
        assertThat(transitions).contains("ACTIVE>PENDING");
    }

    @Test
    void editingWhileHiddenCannotBypassReview() {
        assertThat(update(null, "HIDDEN", null)).isEqualTo("HIDDEN");
        assertThat(update("Tên khác hẳn", "ACTIVE", null)).isEqualTo("PENDING");
    }

    @Test
    void newImageNeedsReviewOnBothImagePaths() {
        assertThat(update(null, null, List.of(new ImageItemRequest(newImage(), null, 0)))).isEqualTo("PENDING");

        catalog.approveProduct(adminId, product.id());
        catalog.attachImages(ownerId, shopId, product.id(),
            new AttachImagesRequest(List.of(new ImageItemRequest(newImage(), null, 3))));
        assertThat(statusInDb()).isEqualTo("PENDING");
    }

    @Test
    void resendingSameContentWithNewPriceAndStockKeepsProductOnSale() {
        var variant = product.variants().getFirst();
        var updated = catalog.updateProduct(ownerId, shopId, product.id(), new UpdateProductRequest(
            product.name(), product.description(), product.categoryId(), "ACTIVE",
            List.of(new UpdateVariantRequest(variant.id(), null, null, null, 120000L, null, 50, null)),
            currentImages(),
            null, null, false, "", "", "", "", 300, 20, 15, 5
        ));

        assertThat(updated.status()).isEqualTo("ACTIVE");
    }

    @Test
    void removingImageKeepsProductOnSale() {
        assertThat(update(null, null, currentImages().subList(0, 2))).isEqualTo("ACTIVE");
    }

    @Test
    void trustedShopSkipsReview() {
        shops.setTrusted(adminId, shopId, true);

        assertThat(update("Tên khác hẳn", null, null)).isEqualTo("ACTIVE");
    }
}
