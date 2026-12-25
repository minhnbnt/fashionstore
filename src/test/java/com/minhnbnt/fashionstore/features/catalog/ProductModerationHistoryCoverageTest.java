package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.BulkDeleteProductsRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdateProductStatusRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.ImageItemRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.Upload;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V64 — coverage lịch sử kiểm duyệt: mọi đường đổi {@code product.status} đều ghi dòng
 * {@code catalog.product_moderation_history}. Trước V64 chỉ 4 path admin
 * (ban/restore/approve/reject) ghi history, còn 5 path bị hở: create, seller toggle,
 * soft delete, bulk toggle, bulk delete → trail không đầy đủ.
 *
 * <p>Cột {@code product.status} được GIỮ làm hot path (14 chỗ SQL filter + BM25/image search),
 * history là audit trail song song; dòng đầu tiên của mỗi product là anchor
 * {@code from_status = to_status} (tạo mới) hoặc do backfill V64 ghi.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ProductModerationHistoryCoverageTest {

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

    private record HistoryRow(String fromStatus, String toStatus, String reason, UUID changedBy) {
    }

    private List<HistoryRow> rowsOf(UUID productId) {
        return jdbc.sql("""
                SELECT from_status, to_status, reason, changed_by
                FROM catalog.product_moderation_history
                WHERE product_id = :id
                ORDER BY created_at ASC, id ASC
                """)
            .param("id", productId)
            .query((rs, n) -> new HistoryRow(
                rs.getString("from_status"),
                rs.getString("to_status"),
                rs.getString("reason"),
                rs.getObject("changed_by", UUID.class)
            ))
            .list();
    }

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "U"));
        return id;
    }

    private UUID approvedShop(UUID ownerId) {
        var slug = "mod-cov-" + UUID.randomUUID().toString().substring(0, 8);
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        shops.setTrusted(adminId, shop.id(), true);
        return shop.id();
    }

    private CreateProductRequest productRequest(String slug) {
        var imageIds = new ArrayList<UUID>();
        for (int i = 1; i <= 3; i++) {
            imageIds.add(uploads.save(Upload.create(slug + "-img" + i + "-" + UUID.randomUUID() + ".webp",
                "image/webp")).getId());
        }
        return new CreateProductRequest(
            "Áo Thun " + slug,
            slug,
            "Mô tả " + slug,
            testCategory(),
            List.of(new CreateVariantRequest("SKU-" + slug, "M", "Den", 100000L, null, 10, true)),
            List.of(
                new ImageItemRequest(imageIds.get(0), null, 0),
                new ImageItemRequest(imageIds.get(1), null, 1),
                new ImageItemRequest(imageIds.get(2), null, 2)
            ),
            null, null, null, null, null, null, null, null, null, null, null, "ACTIVE"
        );
    }

    private UUID testCategory() {
        return jdbc.sql("SELECT id FROM catalog.category ORDER BY sort_order ASC LIMIT 1")
            .query(UUID.class)
            .single();
    }

    private UUID createProduct(UUID ownerId, UUID shopId, String slug) {
        return catalog.createProduct(ownerId, shopId, productRequest(slug)).id();
    }

    @Test
    void createProductWritesAnchorHistoryRow() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId);
        var slug = "mod-create-" + UUID.randomUUID().toString().substring(0, 8);

        var productId = createProduct(ownerId, shopId, slug);

        var rows = rowsOf(productId);
        assertThat(rows).isNotEmpty();
        var anchor = rows.getFirst();
        // Shop đã duyệt → trusted → tạo thẳng ACTIVE; anchor ghi rõ trạng thái khởi tạo.
        assertThat(anchor.fromStatus()).isEqualTo("ACTIVE");
        assertThat(anchor.toStatus()).isEqualTo("ACTIVE");
        assertThat(anchor.changedBy()).isEqualTo(ownerId);
    }

    @Test
    void sellerToggleWritesTransitionRows() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId);
        var slug = "mod-toggle-" + UUID.randomUUID().toString().substring(0, 8);
        var productId = createProduct(ownerId, shopId, slug);

        catalog.toggleProductStatus(ownerId, shopId, productId);
        catalog.toggleProductStatus(ownerId, shopId, productId);

        var rows = rowsOf(productId);
        assertThat(rows).hasSizeGreaterThanOrEqualTo(3);
        assertThat(rows.get(1).fromStatus()).isEqualTo("ACTIVE");
        assertThat(rows.get(1).toStatus()).isEqualTo("HIDDEN");
        assertThat(rows.get(2).fromStatus()).isEqualTo("HIDDEN");
        assertThat(rows.get(2).toStatus()).isEqualTo("ACTIVE");
        assertThat(rows.get(2).changedBy()).isEqualTo(ownerId);
    }

    @Test
    void softDeleteWritesTransitionRow() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId);
        var slug = "mod-del-" + UUID.randomUUID().toString().substring(0, 8);
        var productId = createProduct(ownerId, shopId, slug);

        catalog.deleteProduct(ownerId, shopId, productId);

        var rows = rowsOf(productId);
        var last = rows.getLast();
        assertThat(last.fromStatus()).isEqualTo("ACTIVE");
        assertThat(last.toStatus()).isEqualTo("DELETED");
        assertThat(last.changedBy()).isEqualTo(ownerId);
    }

    @Test
    void bulkToggleWritesRowsPerProduct() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId);
        var first = createProduct(ownerId, shopId, "mod-bulk1-" + UUID.randomUUID().toString().substring(0, 8));
        var second = createProduct(ownerId, shopId, "mod-bulk2-" + UUID.randomUUID().toString().substring(0, 8));

        catalog.bulkUpdateProductStatus(ownerId, shopId,
            new BulkUpdateProductStatusRequest(List.of(first, second), "HIDDEN"));

        for (var productId : List.of(first, second)) {
            var rows = rowsOf(productId);
            var last = rows.getLast();
            assertThat(last.fromStatus()).isEqualTo("ACTIVE");
            assertThat(last.toStatus()).isEqualTo("HIDDEN");
            assertThat(last.changedBy()).isEqualTo(ownerId);
        }
    }

    @Test
    void bulkDeleteWritesRowsPerProduct() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId);
        var first = createProduct(ownerId, shopId, "mod-bd1-" + UUID.randomUUID().toString().substring(0, 8));
        var second = createProduct(ownerId, shopId, "mod-bd2-" + UUID.randomUUID().toString().substring(0, 8));

        catalog.bulkDeleteProducts(ownerId, shopId, new BulkDeleteProductsRequest(List.of(first, second)));

        for (var productId : List.of(first, second)) {
            var rows = rowsOf(productId);
            var last = rows.getLast();
            assertThat(last.toStatus()).isEqualTo("DELETED");
            assertThat(last.changedBy()).isEqualTo(ownerId);
        }
    }
}
