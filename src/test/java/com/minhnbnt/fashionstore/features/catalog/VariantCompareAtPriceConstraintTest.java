package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.test.ProductTestFixtures;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Audit 2026-12-05 mục 4: V26 nới lỏng CHECK thành compare_at_price >= 0, mất invariant
 * "giá gốc phải >= giá bán" → badge giảm giá âm trên UI. Trả lại đúng semantics:
 * compare_at_price IS NULL OR compare_at_price >= price.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class VariantCompareAtPriceConstraintTest {

    @Autowired
    private CatalogService catalog;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "U"));
        return id;
    }

    private UUID approvedShop(UUID ownerId, String slug) {
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        shops.setTrusted(adminId, shop.id(), true);
        return shop.id();
    }

    /** Variant giá bán 100.000đ, giá gốc 120.000đ — hợp lệ. */
    private UUID variantWithCompareAt(UUID ownerId, UUID shopId, String slug) {
        var created = catalog.createProduct(
            ownerId,
            shopId,
            ProductTestFixtures.request(
                "Ao " + slug,
                slug,
                null,
                null,
                List.of(new CreateVariantRequest("SKU-" + slug, "M", "Den", 100_000L, 120_000L, 10, true))
            )
        );
        return catalog.getDetail(created.id()).variants().get(0).id();
    }

    private void setCompareAtPrice(UUID variantId, @Nullable Long compareAtPrice) {
        jdbc.sql("UPDATE catalog.product_variant SET compare_at_price = :compareAtPrice WHERE id = :id")
            .param("compareAtPrice", compareAtPrice)
            .param("id", variantId)
            .update();
    }

    @Test
    void compareAtPriceBelowPriceRejected() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "cap-below");
        var variantId = variantWithCompareAt(ownerId, shopId, "ao-cap-below");

        assertThatThrownBy(() -> setCompareAtPrice(variantId, 50_000L))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void compareAtPriceEqualPriceAllowed() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "cap-equal");
        var variantId = variantWithCompareAt(ownerId, shopId, "ao-cap-equal");

        assertThatCode(() -> setCompareAtPrice(variantId, 100_000L)).doesNotThrowAnyException();
    }

    @Test
    void compareAtPriceNullAllowed() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "cap-null");
        var variantId = variantWithCompareAt(ownerId, shopId, "ao-cap-null");

        assertThatCode(() -> setCompareAtPrice(variantId, null)).doesNotThrowAnyException();
    }
}
