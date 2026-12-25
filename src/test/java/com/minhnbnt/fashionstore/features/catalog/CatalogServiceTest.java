package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.AttachImagesRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkDeleteProductsRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkOperationResult;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdatePriceRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdateProductStatusRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdateStockRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.ImageItemRequest;
import com.minhnbnt.fashionstore.dto.catalog.ProductSearchRequest;
import com.minhnbnt.fashionstore.dto.catalog.ProductSort;
import com.minhnbnt.fashionstore.dto.catalog.SellerProductResponse;
import com.minhnbnt.fashionstore.dto.catalog.UpdateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.UpdateVariantRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutItemRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutRequest;
import com.minhnbnt.fashionstore.dto.shop.CreateShopRequest;
import com.minhnbnt.fashionstore.features.catalog.repository.CategoryRepository;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.shop.ShopRepository;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.model.Category;
import com.minhnbnt.fashionstore.model.ProductStatus;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.Upload;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class CatalogServiceTest {

    @Autowired

    private UploadRepository uploads;

    @Autowired
    private S3UrlService s3Urls;

    @Autowired
    private S3Client s3Client;

    @Value("${s3.bucket}")
    private String s3Bucket;

    /** Key ảnh đã tạo cho từng productRequest(slug) — dùng cho assertion URL ảnh đầu. */
    private final Map<String, List<String>> productImageKeysBySlug = new HashMap<>();

    /** PUT object rỗng vào MinIO — video validate chỉ cần head/get, parse fail thì bỏ qua. */
    private void putS3Object(String key, String contentType) {
        s3Client.putObject(
            PutObjectRequest.builder()
                .bucket(s3Bucket)
                .key(key)
                .contentType(contentType)
                .build(),
            RequestBody.fromBytes(new byte[] {0, 0, 0, 0}));
    }


    @Autowired
    private CatalogService catalog;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private OrderService orders;

    @Autowired
    private CategoryRepository categories;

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

    private UUID testCategory() {
        return categories.findAllByOrderBySortOrderAsc().stream()
            .findFirst()
            .map(Category::getId)
            .orElseGet(() -> categories.save(Category.seed("Áo Nam", "ao-nam", 0)).getId());
    }

    private CreateProductRequest productRequest(String slug) {
        var imageIds = new ArrayList<UUID>();
        var imageKeys = new ArrayList<String>();
        for (int i = 1; i <= 3; i++) {
            var key = uniqueKey("img" + i);
            imageKeys.add(key);
            imageIds.add(uploads.save(Upload.create(key, "image/webp")).getId());
        }
        productImageKeysBySlug.put(slug, imageKeys);
        return new CreateProductRequest(
            "Áo Thun " + slug,
            slug,
            "Mô tả chi tiết " + slug,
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

    /** Key unique mỗi lần gọi — s3_key UNIQUE của upload sẽ đụng nếu tái dùng key cố định. */
    private String uniqueKey(String base) {
        return base + "-" + UUID.randomUUID().toString().substring(0, 8) + ".webp";
    }

    /** Row upload MỚI (không lookup) cho request test — trả id để gắn vào ImageItemRequest. */
    private UUID newImageUpload(String base) {
        return uploads.save(Upload.create(uniqueKey(base), "image/webp")).getId();
    }

    private static void assertStatus(ResponseStatusException e, HttpStatus status) {
        assertThat(e.getStatusCode()).isEqualTo(status);
    }

    @Test
    void createOnPendingShopIsForbidden() {
        var ownerId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop Pend", "shop-pend-cat"));

        assertThatThrownBy(() -> catalog.createProduct(ownerId, shop.id(), productRequest("ao-pend")))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.FORBIDDEN));
    }

    @Test
    void updateAcrossShopsIsNotFound() {
        var ownerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cross-a");
        var shopB = approvedShop(ownerId, "shop-cross-b");
        var created = catalog.createProduct(ownerId, shopA, productRequest("ao-cross"));

        assertThatThrownBy(() -> catalog.updateProduct(
            ownerId,
            shopB,
            created.id(),
            new UpdateProductRequest("Ten lac", null, null, null, null)
        )).isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.NOT_FOUND));
    }

    @Test
    void detailHidesHiddenProduct() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-hide-p");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-hide"));
        var hideReq = new UpdateProductRequest(null, null, null, "HIDDEN", null);
        catalog.updateProduct(ownerId, shopId, created.id(), hideReq);

        assertThatThrownBy(() -> catalog.getDetail(created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.NOT_FOUND));
    }

    @Test
    void attachImagesAcrossShopsIsNotFound() {
        var ownerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-img-a");
        var shopB = approvedShop(ownerId, "shop-img-b");
        var created = catalog.createProduct(ownerId, shopA, productRequest("ao-img"));

        assertThatThrownBy(() -> catalog.attachImages(
            ownerId,
            shopB,
            created.id(),
            new AttachImagesRequest(List.of(new ImageItemRequest(newImageUpload("k1.jpg"), null, 0)))
        )).isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.NOT_FOUND));
    }

    @Test
    void searchHidesHiddenProduct() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-search-h");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-search-hide-xyz"));
        var hideReq = new UpdateProductRequest(null, null, null, "HIDDEN", null);
        catalog.updateProduct(ownerId, shopId, created.id(), hideReq);

        var hits = catalog.search(keyword("ao-search-hide-xyz"));

        assertThat(hits.items()).extracting(h -> h.id()).doesNotContain(created.id());
    }

    private UUID seededCategory(String slug) {
        return categories.save(Category.seed("Cat " + slug, slug, 99)).getId();
    }

    private static CreateVariantRequest variant(String sku, String size, String color, long price) {
        return new CreateVariantRequest(sku, size, color, price, null, 5, false);
    }

    private CreateProductRequest productIn(
        String slug,
        String name,
        @Nullable UUID categoryId,
        List<CreateVariantRequest> variants
    ) {
        var withDefault = new ArrayList<CreateVariantRequest>();
        for (int i = 0; i < variants.size(); i++) {
            var v = variants.get(i);
            withDefault.add(new CreateVariantRequest(
                v.sku(),
                v.size(),
                v.color(),
                v.price(),
                v.compareAtPrice(),
                v.stockQuantity(),
                i == 0
            ));
        }
        var catId = testCategory();
        if (categoryId != null) {
            catId = categoryId;
        }
        return new CreateProductRequest(
            name,
            slug,
            "Mô tả chi tiết " + name,
            catId,
            withDefault,
            List.of(
                new ImageItemRequest(newImageUpload("img1.jpg"), null, 0),
                new ImageItemRequest(newImageUpload("img2.jpg"), null, 1),
                new ImageItemRequest(newImageUpload("img3.jpg"), null, 2)
            ),
            null, null, null, null, null, null, null, null, null, null, null, "ACTIVE"
        );
    }

    private static ProductSearchRequest keyword(String q) {
        return new ProductSearchRequest(q, null, null, null, null, null, null, 0, 20);
    }

    private static ProductSearchRequest inCategory(String category) {
        return new ProductSearchRequest(null, category, null, null, null, null, null, 0, 20);
    }

    @Test
    void keywordSearchReturnsOnlyMatches() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-kw-only");
        var hit = catalog.createProduct(ownerId, shopId, productIn(
            "kw-hit", "Quylmatch", null, List.of(variant("KW-HIT", "M", "Den", 100000))
        ));
        var miss = catalog.createProduct(ownerId, shopId, productIn(
            "kw-miss", "Quylother", null, List.of(variant("KW-MISS", "M", "Den", 100000))
        ));

        var result = catalog.search(keyword("quylmatch"));

        assertThat(result.items()).extracting(h -> h.id()).contains(hit.id());
        assertThat(result.items()).extracting(h -> h.id()).doesNotContain(miss.id());
        assertThat(result.items().getFirst().rank()).isNotNull();
    }

    @Test
    void browseFiltersByCategoryWithoutKeyword() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-browse-cat");
        var categoryId = seededCategory("cat-browse");
        var inside = catalog.createProduct(ownerId, shopId, productIn(
            "browse-in", "Ao trong", categoryId, List.of(variant("BR-IN", "M", "Den", 100000))
        ));
        catalog.createProduct(ownerId, shopId, productIn(
            "browse-out", "Ao ngoai", null, List.of(variant("BR-OUT", "M", "Den", 100000))
        ));

        var result = catalog.search(inCategory("cat-browse"));

        assertThat(result.total()).isEqualTo(1L);
        assertThat(result.items()).extracting(h -> h.id()).containsExactly(inside.id());
        assertThat(result.items().getFirst().rank()).isNull();
    }

    @Test
    void sizeColorAndPriceMustMatchTheSameVariant() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-variant-f");
        var categoryId = seededCategory("cat-variant");
        var created = catalog.createProduct(ownerId, shopId, productIn(
            "variant-f", "Ao bien the", categoryId, List.of(
                variant("VF-S-DEN", "S", "Den", 100000),
                variant("VF-L-TRANG", "L", "Trang", 300000)
            )
        ));

        var sameVariant = catalog.search(new ProductSearchRequest(
            null, "cat-variant", 200000L, null, "L", "Trang", null, 0, 20
        ));
        var mixedVariant = catalog.search(new ProductSearchRequest(
            null, "cat-variant", null, null, "L", "Den", null, 0, 20
        ));
        var tooCheap = catalog.search(new ProductSearchRequest(
            null, "cat-variant", null, 50000L, null, null, null, 0, 20
        ));

        assertThat(sameVariant.items()).extracting(h -> h.id()).containsExactly(created.id());
        assertThat(mixedVariant.items()).isEmpty();
        assertThat(tooCheap.items()).isEmpty();
    }

    @Test
    void sortsByPriceAndPaginates() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-sort-p");
        var categoryId = seededCategory("cat-sort");
        var mid = catalog.createProduct(ownerId, shopId, productIn(
            "sort-mid", "Ao mid", categoryId, List.of(variant("SORT-MID", "M", "Den", 200000))
        ));
        var cheap = catalog.createProduct(ownerId, shopId, productIn(
            "sort-cheap", "Ao cheap", categoryId, List.of(variant("SORT-CHEAP", "M", "Den", 100000))
        ));
        var pricey = catalog.createProduct(ownerId, shopId, productIn(
            "sort-pricey", "Ao pricey", categoryId, List.of(variant("SORT-PRICEY", "M", "Den", 300000))
        ));

        var ascending = catalog.search(new ProductSearchRequest(
            null, "cat-sort", null, null, null, null, ProductSort.PRICE_ASC, 0, 20
        ));
        var descendingSecondPage = catalog.search(new ProductSearchRequest(
            null, "cat-sort", null, null, null, null, ProductSort.PRICE_DESC, 1, 2
        ));

        assertThat(ascending.items()).extracting(h -> h.id())
            .containsExactly(cheap.id(), mid.id(), pricey.id());
        assertThat(descendingSecondPage.total()).isEqualTo(3L);
        assertThat(descendingSecondPage.items()).extracting(h -> h.id()).containsExactly(cheap.id());
    }

    @Test
    void searchWithInvertedPriceRangeIsBadRequest() {
        var request = new ProductSearchRequest(null, null, 500000L, 100000L, null, null, null, 0, 20);

        assertThatThrownBy(() -> catalog.search(request))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.BAD_REQUEST));
    }

    @Test
    void facetsListSizesColorsAndPriceBounds() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-facets");
        var categoryId = seededCategory("cat-facets");
        catalog.createProduct(ownerId, shopId, productIn(
            "facet-a", "Ao facet a", categoryId, List.of(
                variant("FA-XL", "XL", "Trang", 300000),
                variant("FA-S", "S", "Den", 100000)
            )
        ));
        catalog.createProduct(ownerId, shopId, productIn(
            "facet-b", "Ao facet b", categoryId, List.of(variant("FB-M", "M", "Den", 150000))
        ));

        var facets = catalog.facets(null, "cat-facets");

        assertThat(facets.sizes()).containsExactly("S", "M", "XL");
        assertThat(facets.colors()).containsExactly("Den", "Trang");
        assertThat(facets.minPrice()).isEqualTo(100000L);
        assertThat(facets.maxPrice()).isEqualTo(300000L);
    }

    @Test
    void injectionPayloadsAreTreatedAsPlainValues() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-inj");
        var categoryId = seededCategory("cat-inj");
        var guard = catalog.createProduct(ownerId, shopId, productIn(
            "inj-guard", "Ao injguard", categoryId, List.of(variant("INJ-M", "M", "Den", 100000))
        ));
        var tautology = "x' OR '1'='1";
        var dropTable = "x'); DROP TABLE product; --";

        var byCategory = catalog.search(inCategory(tautology));
        var byKeyword = catalog.search(new ProductSearchRequest(
            "' OR 1=1 --", "cat-inj", null, null, null, null, null, 0, 20
        ));
        var bySize = catalog.search(new ProductSearchRequest(
            null, "cat-inj", null, null, tautology, null, null, 0, 20
        ));
        var byColor = catalog.search(new ProductSearchRequest(
            null, "cat-inj", null, null, null, dropTable, null, 0, 20
        ));
        var keywordDrop = catalog.search(keyword(dropTable));
        var operators = catalog.search(keyword("áo & | ! ( ) :* \\ ' \" ;"));
        var facets = catalog.facets(dropTable, tautology);

        assertThat(byCategory.items()).isEmpty();
        assertThat(byKeyword.items()).isEmpty();
        assertThat(bySize.items()).isEmpty();
        assertThat(byColor.items()).isEmpty();
        assertThat(keywordDrop.items()).extracting(h -> h.id()).doesNotContain(guard.id());
        assertThat(operators.items()).extracting(h -> h.id()).doesNotContain(guard.id());
        assertThat(facets.sizes()).isEmpty();
        assertThat(catalog.search(inCategory("cat-inj")).items()).extracting(h -> h.id())
            .containsExactly(guard.id());
    }

    @Test
    void detailExposesCategory() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-detail-cat");
        var categoryId = seededCategory("cat-detail");
        var created = catalog.createProduct(ownerId, shopId, productIn(
            "detail-cat", "Ao detail", categoryId, List.of(variant("DC-M", "M", "Den", 100000))
        ));

        var detail = catalog.getDetail(created.id());

        assertThat(detail.categoryId()).isEqualTo(categoryId);
    }

    @Test
    void productCreationStatusDependsOnShopTrust() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var req = com.minhnbnt.fashionstore.test.ShopTestFixtures.createRequest(uploads, "Shop Trust", "shop-trust-test");
        var shop = shops.register(ownerId, req);
        shops.approve(adminId, shop.id());

        // Newly approved shop is NOT trusted by default -> product starts as PENDING
        var pendingOnApprove = catalog.createProduct(ownerId, shop.id(), productRequest("ao-approved-untrusted"));
        assertThat(pendingOnApprove.status()).isEqualTo("PENDING");

        // Admin explicitly marks shop as trusted -> default status is ACTIVE
        shops.setTrusted(adminId, shop.id(), true);
        var activeProd = catalog.createProduct(ownerId, shop.id(), productRequest("ao-trusted-active"));
        assertThat(activeProd.status()).isEqualTo("ACTIVE");

        // When trusted shop explicitly sets status = HIDDEN:
        var hiddenReq = new CreateProductRequest(
            "Ao Hidden Shop", "ao-hidden-shop", "Desc", testCategory(),
            List.of(new CreateVariantRequest("SKU-HIDDEN", "M", "Den", 100000L, null, 10, true)),
            List.of(
                new ImageItemRequest(newImageUpload("img1.jpg"), null, 0),
                new ImageItemRequest(newImageUpload("img2.jpg"), null, 1),
                new ImageItemRequest(newImageUpload("img3.jpg"), null, 2)
            ),
            null, null, null, null, null, null, null, null, null, null, null, "HIDDEN"
        );
        var hiddenProd = catalog.createProduct(ownerId, shop.id(), hiddenReq);
        assertThat(hiddenProd.status()).isEqualTo("HIDDEN");

        // Admin revokes trusted flag -> product starts as PENDING again
        shops.setTrusted(adminId, shop.id(), false);
        var pendingProd = catalog.createProduct(ownerId, shop.id(), productRequest("ao-untrusted-pending"));
        assertThat(pendingProd.status()).isEqualTo("PENDING");
    }

    @Test
    void tryOnRequiresGarmentImage() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-try-on");

        var tryOnReqWithoutGarment = new CreateProductRequest(
            "Ao Thuc Te Ao", "ao-thuc-te-ao", "Mo ta", testCategory(),
            List.of(new CreateVariantRequest("SKU-TRY-ON", "M", "Trang", 120000L, null, 10, true)),
            List.of(
                new ImageItemRequest(newImageUpload("img1.jpg"), null, 0),
                new ImageItemRequest(newImageUpload("img2.jpg"), null, 1),
                new ImageItemRequest(newImageUpload("img3.jpg"), null, 2)
            ),
            null, null, true, null, null, null, null, null, null, null, null, "ACTIVE"
        );

        assertThatThrownBy(() -> catalog.createProduct(ownerId, shopId, tryOnReqWithoutGarment))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var ex = (ResponseStatusException) e;
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(ex.getReason()).contains("Garment image is required");
            });
    }

    @Test
    void createProductRejectsNonExistentCategory() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-val-cat");

        var req = new CreateProductRequest(
            "Áo Thun Nam", "ao-thun-nam-cat", "Mo ta", UUID.randomUUID(),
            List.of(new CreateVariantRequest("SKU-CAT", "M", "Den", 100000L, null, 10, true)),
            List.of(
                new ImageItemRequest(newImageUpload("img1.jpg"), null, 0),
                new ImageItemRequest(newImageUpload("img2.jpg"), null, 1),
                new ImageItemRequest(newImageUpload("img3.jpg"), null, 2)
            ),
            null, null, null, null, null, null, null, null, null, null, null, "ACTIVE"
        );

        assertThatThrownBy(() -> catalog.createProduct(ownerId, shopId, req))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var ex = (ResponseStatusException) e;
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(ex.getReason()).contains("Category does not exist");
            });
    }

    @Test
    void createProductRejectsInvalidPackaging() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-val-pkg");

        var req = new CreateProductRequest(
            "Áo Thun Nam", "ao-thun-nam-pkg", "Mo ta", testCategory(),
            List.of(new CreateVariantRequest("SKU-PKG", "M", "Den", 100000L, null, 10, true)),
            List.of(
                new ImageItemRequest(newImageUpload("img1.jpg"), null, 0),
                new ImageItemRequest(newImageUpload("img2.jpg"), null, 1),
                new ImageItemRequest(newImageUpload("img3.jpg"), null, 2)
            ),
            null, null, null, null, null, null, null,
            -10, 20, 10, 5, "ACTIVE"
        );

        assertThatThrownBy(() -> catalog.createProduct(ownerId, shopId, req))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var ex = (ResponseStatusException) e;
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(ex.getReason()).contains("Package weight must be greater than 0");
            });
    }

    @Test
    void adminCanApproveAndRejectPendingProduct() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var req = com.minhnbnt.fashionstore.test.ShopTestFixtures.createRequest(uploads, 
            "Shop Moderation", "shop-moderation"
        );
        var shop = shops.register(ownerId, req);
        shops.approve(adminId, shop.id());

        var prodToApprove = catalog.createProduct(ownerId, shop.id(), productRequest("ao-mod-approve"));
        assertThat(prodToApprove.status()).isEqualTo("PENDING");

        var approved = catalog.approveProduct(adminId, prodToApprove.id());
        assertThat(approved.status()).isEqualTo("ACTIVE");

        var prodToReject = catalog.createProduct(ownerId, shop.id(), productRequest("ao-mod-reject"));
        assertThat(prodToReject.status()).isEqualTo("PENDING");

        var rejected = catalog.rejectProduct(adminId, prodToReject.id(), "Ảnh sản phẩm không đạt chuẩn");
        assertThat(rejected.status()).isEqualTo("BANNED");
        assertThat(rejected.statusReason()).isEqualTo("Ảnh sản phẩm không đạt chuẩn");
    }

    @Test
    void sellerCanUpdateProductAndTrackAuditLogs() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-edit-audit");

        var garmentKey = uniqueKey("garment-new");
        var garmentUploadId = uploads.save(Upload.create(garmentKey, "image/webp")).getId();

        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-edit-test"));
        var initialVariant = created.variants().getFirst();

        // 1. Update product info, stock, price and add a new variant
        var updateReq = new UpdateProductRequest(
            "Áo Thun Cập Nhật",
            "Mô tả mới đã cập nhật",
            created.categoryId(),
            "ACTIVE",
            List.of(
                new UpdateVariantRequest(
                    initialVariant.id(),
                    initialVariant.sku(),
                    "M",
                    "Trắng",
                    150000L,
                    180000L,
                    25,
                    true
                ),
                new UpdateVariantRequest(
                    null,
                    "SKU-NEW-VAR-" + UUID.randomUUID().toString().substring(0, 6),
                    "L",
                    "Đen",
                    160000L,
                    190000L,
                    40,
                    false
                )
            ),
            List.of(
                new ImageItemRequest(newImageUpload("img-new-1.jpg"), null, 0),
                new ImageItemRequest(newImageUpload("img-new-2.jpg"), null, 1)
            ),
            null,
            garmentUploadId,
            true,
            "100% Linen",
            "Việt Nam",
            "Giặt tay nhẹ nhàng",
            "Size M: 50-60kg",
            300, 30, 20, 5
        );

        var updated = catalog.updateProduct(ownerId, shopId, created.id(), updateReq);
        assertThat(updated.name()).isEqualTo("Áo Thun Cập Nhật");
        assertThat(updated.description()).isEqualTo("Mô tả mới đã cập nhật");
        assertThat(updated.videoUrl()).isNull();
        assertThat(updated.garmentUrl()).isEqualTo(s3Urls.publicUrl(garmentKey));
        assertThat(updated.tryOnEnabled()).isTrue();
        assertThat(updated.material()).isEqualTo("100% Linen");
        assertThat(updated.weightGrams()).isEqualTo(300);
        assertThat(updated.images()).hasSize(2);
        assertThat(updated.variants()).hasSize(2);

        // 2. Check seller product detail
        var detail = catalog.getSellerProductDetail(ownerId, shopId, created.id());
        assertThat(detail.name()).isEqualTo("Áo Thun Cập Nhật");

        // 3. Check audit logs
        var auditLogs = catalog.getAuditLogs(ownerId, shopId, created.id());
        assertThat(auditLogs).isNotEmpty();
        var firstLog = auditLogs.getFirst();
        assertThat(firstLog.action()).isEqualTo("UPDATE_PRODUCT");
        assertThat(firstLog.changesSummary()).contains("Tồn kho");

        // 4. Toggle status
        var toggled = catalog.toggleProductStatus(ownerId, shopId, created.id());
        assertThat(toggled.status()).isEqualTo("HIDDEN");

        var toggledAgain = catalog.toggleProductStatus(ownerId, shopId, created.id());
        assertThat(toggledAgain.status()).isEqualTo("ACTIVE");

        var logsAfterToggle = catalog.getAuditLogs(ownerId, shopId, created.id());
        assertThat(logsAfterToggle).hasSizeGreaterThanOrEqualTo(3);
        assertThat(logsAfterToggle.getFirst().action()).isEqualTo("TOGGLE_STATUS");
    }

    @Test
    void deleteProductSoftDeletesSuccessfullyWhenNoActiveOrders() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-del-ok");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-soft-delete-ok"));

        catalog.deleteProduct(ownerId, shopId, created.id());

        // Verify product status is DELETED in seller view
        var sellerList = catalog.listSellerProducts(ownerId, shopId, "DELETED", null, 0, 10);
        assertThat(sellerList).extracting(SellerProductResponse::id).contains(created.id());

        // Verify buyer cannot see deleted product
        assertThatThrownBy(() -> catalog.getDetail(created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void deleteProductThrowsConflictWhenActiveOrdersExist() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-del-active");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-soft-delete-conflict"));
        var variantId = created.variants().getFirst().id();

        // Create an order in PENDING status for this product
        var buyerId = mirroredUser();
        orders.checkout(
            buyerId,
            new CheckoutRequest(shopId, List.of(new CheckoutItemRequest(variantId, 1)), "An", "0901234567", "Hanoi")
        );

        // Attempting to delete product with active order must fail with 409
        assertThatThrownBy(() -> catalog.deleteProduct(ownerId, shopId, created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var ex = (ResponseStatusException) e;
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(ex.getReason()).contains("Cannot delete product with active orders");
            });
    }

    @Test
    void deleteProductWritesAuditLog() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-del-audit");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-soft-delete-audit"));

        catalog.deleteProduct(ownerId, shopId, created.id());

        var auditLogs = catalog.getAuditLogs(ownerId, shopId, created.id());
        assertThat(auditLogs).anySatisfy(log -> {
            assertThat(log.action()).isEqualTo("DELETE");
            assertThat(log.changesSummary()).contains("Xóa mềm");
            assertThat(log.oldValues()).contains("status");
        });
    }

    @Test
    void updateVideoEchoKeepsAndNullDeletes() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-video-echo");
        var videoKey = uniqueKey("video-1");
        var videoUploadId = uploads.save(Upload.create(videoKey, "video/mp4")).getId();
        putS3Object(videoKey, "video/mp4");

        var withVideo = new CreateProductRequest(
            "Áo Có Video",
            "ao-co-video",
            "Mô tả",
            testCategory(),
            List.of(new CreateVariantRequest("SKU-VID", "M", "Den", 100000L, null, 10, true)),
            List.of(new ImageItemRequest(newImageUpload("vid-img-1"), null, 0)),
            videoUploadId,
            null, null, null, null, null, null, null, null, null, null, "ACTIVE"
        );
        var created = catalog.createProduct(ownerId, shopId, withVideo);
        assertThat(created.videoUrl()).isEqualTo(s3Urls.publicUrl(videoKey));
        assertThat(created.videoUploadId()).isEqualTo(videoUploadId);

        // Echo id cũ = giữ nguyên
        var kept = catalog.updateProduct(
            ownerId, shopId, created.id(),
            new UpdateProductRequest(null, null, null, null, null, null, videoUploadId, null,
                null, null, null, null, null, null, null, null, null));
        assertThat(kept.videoUrl()).isEqualTo(s3Urls.publicUrl(videoKey));

        // null = xoá video
        var cleared = catalog.updateProduct(
            ownerId, shopId, created.id(),
            new UpdateProductRequest(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null));
        assertThat(cleared.videoUrl()).isNull();
        assertThat(cleared.videoUploadId()).isNull();
    }

    @Test
    void updateDeletingGarmentWhileTryOnEnabledIsRejected() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-garment-del");
        var garmentKey = uniqueKey("garment-del");
        var garmentUploadId = uploads.save(Upload.create(garmentKey, "image/webp")).getId();

        var withGarment = new CreateProductRequest(
            "Áo Try-On",
            "ao-try-on",
            "Mô tả",
            testCategory(),
            List.of(new CreateVariantRequest("SKU-TRY", "M", "Den", 100000L, null, 10, true)),
            List.of(new ImageItemRequest(newImageUpload("try-img-1"), null, 0)),
            null,
            garmentUploadId,
            true, null, null, null, null, null, null, null, null, "ACTIVE"
        );
        var created = catalog.createProduct(ownerId, shopId, withGarment);

        // null = xoá garment nhưng tryOn vẫn bật -> 400
        assertThatThrownBy(() -> catalog.updateProduct(
            ownerId,
            shopId,
            created.id(),
            new UpdateProductRequest(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null))
        ).isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.BAD_REQUEST));

        // Tắt tryOn rồi xoá garment thì hợp lệ
        var ok = catalog.updateProduct(
            ownerId, shopId, created.id(),
            new UpdateProductRequest(null, null, null, null, null, null, null, null, false,
                null, null, null, null, null, null, null, null));
        assertThat(ok.tryOnEnabled()).isFalse();
        assertThat(ok.garmentUrl()).isNull();
    }

    @Test
    void sellerCanCreateAndUpdateProductWithMultipleGarments() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-multi-garment");
        var gKey1 = uniqueKey("garment-1");
        var gKey2 = uniqueKey("garment-2");
        var gKey3 = uniqueKey("garment-3");
        var gId1 = uploads.save(Upload.create(gKey1, "image/webp")).getId();
        var gId2 = uploads.save(Upload.create(gKey2, "image/webp")).getId();
        var gId3 = uploads.save(Upload.create(gKey3, "image/webp")).getId();

        var createReq = new CreateProductRequest(
            "Áo Sơ Mi Nhiều Màu Garment",
            "ao-so-mi-multi-garment",
            "Mô tả nhiều garment",
            testCategory(),
            List.of(new CreateVariantRequest("SKU-MG-1", "M", "Trắng", 250000L, null, 15, true)),
            List.of(new ImageItemRequest(newImageUpload("mg-img-1"), null, 0)),
            null,
            gId1,
            true,
            null, null, null, null, null, null, null, null,
            "ACTIVE",
            List.of(gId1, gId2)
        );

        var created = catalog.createProduct(ownerId, shopId, createReq);
        assertThat(created.tryOnEnabled()).isTrue();
        assertThat(created.garmentUploadId()).isEqualTo(gId1);
        assertThat(created.garmentUrl()).isEqualTo(s3Urls.publicUrl(gKey1));
        assertThat(created.garments()).hasSize(2);
        assertThat(created.garments().get(0).uploadId()).isEqualTo(gId1);
        assertThat(created.garments().get(0).url()).isEqualTo(s3Urls.publicUrl(gKey1));
        assertThat(created.garments().get(1).uploadId()).isEqualTo(gId2);
        assertThat(created.garments().get(1).url()).isEqualTo(s3Urls.publicUrl(gKey2));

        var updateReq = new UpdateProductRequest(
            null, null, null, null, null, null, null,
            gId2,
            true,
            null, null, null, null, null, null, null, null,
            List.of(gId2, gId3, gId1)
        );
        var updated = catalog.updateProduct(ownerId, shopId, created.id(), updateReq);
        assertThat(updated.garmentUploadId()).isEqualTo(gId2);
        assertThat(updated.garmentUrl()).isEqualTo(s3Urls.publicUrl(gKey2));
        assertThat(updated.garments()).hasSize(3);
        assertThat(updated.garments().get(0).uploadId()).isEqualTo(gId2);
        assertThat(updated.garments().get(1).uploadId()).isEqualTo(gId3);
        assertThat(updated.garments().get(2).uploadId()).isEqualTo(gId1);
    }

    @Test
    void createProductRejectsKycUploadAsProductImage() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-kyc-img");
        var kycUploadId = uploads.save(Upload.create("kyc/" + uniqueKey("kyc-product-img"), "image/webp")).getId();

        var req = new CreateProductRequest(
            "Áo Kyc Img",
            "ao-kyc-img",
            "Mô tả",
            testCategory(),
            List.of(new CreateVariantRequest("SKU-KYC-1", "M", "Trắng", 100000L, null, 5, true)),
            List.of(new ImageItemRequest(kycUploadId, null, 0)),
            null,
            null,
            false,
            null, null, null, null, null, null, null, null,
            "ACTIVE",
            null
        );

        assertThatThrownBy(() -> catalog.createProduct(ownerId, shopId, req))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.BAD_REQUEST));
    }

    @Test
    void updateProductRejectsDeletedProduct() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-upd-del");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-upd-deleted"));

        catalog.deleteProduct(ownerId, shopId, created.id());

        assertThatThrownBy(() -> catalog.updateProduct(
            ownerId,
            shopId,
            created.id(),
            new UpdateProductRequest("Ten moi", null, null, null, null)
        )).isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));
    }

    @Test
    void toggleProductStatusRejectsDeletedProduct() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-tgl-del");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-toggle-deleted"));

        catalog.deleteProduct(ownerId, shopId, created.id());

        assertThatThrownBy(() -> catalog.toggleProductStatus(ownerId, shopId, created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));
    }

    @Test
    void toggleProductStatusHideAndActivate() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-hide-act");
        var created = catalog.createProduct(ownerId, shopId, productRequest("ao-toggle-hide"));

        // Hide product
        var hideReq = new UpdateProductRequest(null, null, null, "HIDDEN", null);
        var hidden = catalog.updateProduct(ownerId, shopId, created.id(), hideReq);
        assertThat(hidden.status()).isEqualTo("HIDDEN");

        // Buyer cannot see hidden product
        assertThatThrownBy(() -> catalog.getDetail(created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        // Reactivate product
        var activeReq = new UpdateProductRequest(null, null, null, "ACTIVE", null);
        var reactivated = catalog.updateProduct(ownerId, shopId, created.id(), activeReq);
        assertThat(reactivated.status()).isEqualTo("ACTIVE");

        // Buyer can see active product again
        var detail = catalog.getDetail(created.id());
        assertThat(detail.status()).isEqualTo("ACTIVE");
    }

    @Test
    void bulkUpdateProductStatusSuccess() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-status");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-status-1"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("bulk-status-2"));

        var hideResult = catalog.bulkUpdateProductStatus(
            ownerId,
            shopId,
            new BulkUpdateProductStatusRequest(List.of(p1.id(), p2.id()), "HIDDEN")
        );
        assertThat(hideResult.successCount()).isEqualTo(2);
        assertThat(hideResult.failedCount()).isEqualTo(0);

        var sellerList = catalog.listSellerProducts(ownerId, shopId, "HIDDEN", null, 0, 10);
        assertThat(sellerList).extracting(SellerProductResponse::id).contains(p1.id(), p2.id());

        var activateResult = catalog.bulkUpdateProductStatus(
            ownerId,
            shopId,
            new BulkUpdateProductStatusRequest(List.of(p1.id(), p2.id()), "ACTIVE")
        );
        assertThat(activateResult.successCount()).isEqualTo(2);
        assertThat(activateResult.failedCount()).isEqualTo(0);
    }

    @Test
    void bulkDeleteProductsProtectsActiveOrders() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-del");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-del-safe"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("bulk-del-active"));
        var p2VariantId = p2.variants().getFirst().id();

        var buyerId = mirroredUser();
        orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(p2VariantId, 1)),
                "Bình", "0912345678", "Hanoi"
            )
        );

        var delResult = catalog.bulkDeleteProducts(
            ownerId,
            shopId,
            new BulkDeleteProductsRequest(List.of(p1.id(), p2.id()))
        );
        assertThat(delResult.successCount()).isEqualTo(1);
        assertThat(delResult.failedCount()).isEqualTo(1);
        assertThat(delResult.messages()).isNotEmpty();

        var activeList = catalog.listSellerProducts(ownerId, shopId, "ACTIVE", null, 0, 10);
        assertThat(activeList).extracting(SellerProductResponse::id).contains(p2.id());
        assertThat(activeList).extracting(SellerProductResponse::id).doesNotContain(p1.id());
    }

    @Test
    void bulkUpdatePricesFixedAndPercent() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-price");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-price-1"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("bulk-price-2"));

        var fixedResult = catalog.bulkUpdatePrices(
            ownerId,
            shopId,
            new BulkUpdatePriceRequest(List.of(p1.id(), p2.id()), "FIXED", 250000.0)
        );
        assertThat(fixedResult.successCount()).isEqualTo(2);
        assertThat(fixedResult.failedCount()).isEqualTo(0);

        var listAfterFixed = catalog.listSellerProducts(ownerId, shopId, "ACTIVE", null, 0, 10);
        for (var item : listAfterFixed) {
            assertThat(item.minPrice()).isEqualTo(250000L);
        }

        var percentResult = catalog.bulkUpdatePrices(
            ownerId,
            shopId,
            new BulkUpdatePriceRequest(List.of(p1.id(), p2.id()), "PERCENT", -20.0)
        );
        assertThat(percentResult.successCount()).isEqualTo(2);
        assertThat(percentResult.failedCount()).isEqualTo(0);

        var listAfterPercent = catalog.listSellerProducts(ownerId, shopId, "ACTIVE", null, 0, 10);
        for (var item : listAfterPercent) {
            assertThat(item.minPrice()).isEqualTo(200000L);
        }
    }

    @Test
    void bulkUpdateStocksFixedAndDelta() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-stock");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-stock-1"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("bulk-stock-2"));

        var fixedResult = catalog.bulkUpdateStocks(
            ownerId,
            shopId,
            new BulkUpdateStockRequest(List.of(p1.id(), p2.id()), "FIXED", 80)
        );
        assertThat(fixedResult.successCount()).isEqualTo(2);

        var listAfterFixed = catalog.listSellerProducts(ownerId, shopId, "ACTIVE", null, 0, 10);
        for (var item : listAfterFixed) {
            assertThat(item.totalStock()).isEqualTo(80);
        }

        var deltaResult = catalog.bulkUpdateStocks(
            ownerId,
            shopId,
            new BulkUpdateStockRequest(List.of(p1.id(), p2.id()), "DELTA", -10)
        );
        assertThat(deltaResult.successCount()).isEqualTo(2);

        var listAfterDelta = catalog.listSellerProducts(ownerId, shopId, "ACTIVE", null, 0, 10);
        for (var item : listAfterDelta) {
            assertThat(item.totalStock()).isEqualTo(70);
        }
    }

    @Test
    void listSellerProductsMultiFilterAndSorting() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-filter-sort");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("filter-alpha"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("filter-beta"));

        catalog.bulkUpdateStocks(ownerId, shopId, new BulkUpdateStockRequest(List.of(p1.id()), "FIXED", 5));
        catalog.bulkUpdateStocks(ownerId, shopId, new BulkUpdateStockRequest(List.of(p2.id()), "FIXED", 100));

        var lowStockList = catalog.listSellerProducts(
            ownerId, shopId, "ALL", null, "LOW_STOCK", 0L, 0L, "", "stock", "asc", 0, 20
        );
        assertThat(lowStockList).extracting(SellerProductResponse::id).contains(p1.id());
        assertThat(lowStockList).extracting(SellerProductResponse::id).doesNotContain(p2.id());

        var searchBySku = catalog.listSellerProducts(
            ownerId, shopId, "ALL", null, "ALL", 0L, 0L, "filter-beta", "createdAt", "desc", 0, 20
        );
        assertThat(searchBySku).extracting(SellerProductResponse::id).contains(p2.id());
        assertThat(searchBySku).extracting(SellerProductResponse::id).doesNotContain(p1.id());
    }

    @Test
    void bulkUpdateProductStatusSkipsInvalidTransitions() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-status-guard");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-guard-active"));

        // Untrusted shop → products created afterwards start as PENDING
        jdbc.sql("UPDATE shop.shop SET is_trusted = false, kyc_status = 'PENDING_REVIEW' WHERE id = :id")
            .param("id", shopId)
            .update();
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("bulk-guard-pending"));
        assertThat(p2.status()).isEqualTo("PENDING");

        var result = catalog.bulkUpdateProductStatus(
            ownerId,
            shopId,
            new BulkUpdateProductStatusRequest(List.of(p1.id(), p2.id(), UUID.randomUUID()), "ACTIVE")
        );
        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failedCount()).isEqualTo(2);
        assertThat(result.messages()).anyMatch(m -> m.contains("không thể bật bán"));
        assertThat(result.messages()).anyMatch(m -> m.contains("không tồn tại"));

        // Deleted products cannot be toggled either
        catalog.bulkDeleteProducts(ownerId, shopId, new BulkDeleteProductsRequest(List.of(p1.id())));
        var delResult = catalog.bulkUpdateProductStatus(
            ownerId, shopId, new BulkUpdateProductStatusRequest(List.of(p1.id()), "HIDDEN")
        );
        assertThat(delResult.failedCount()).isEqualTo(1);
        assertThat(delResult.messages()).anyMatch(m -> m.contains("đã bị xóa, không thể cập nhật"));
    }

    @Test
    void bulkDeleteProductsIsIdempotentAndListsDeletedTab() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-del-idem");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-del-idem"));

        var first = catalog.bulkDeleteProducts(ownerId, shopId, new BulkDeleteProductsRequest(List.of(p1.id())));
        assertThat(first.successCount()).isEqualTo(1);
        assertThat(first.failedCount()).isEqualTo(0);

        // Deleting again is a no-op for the deleted product, unknown IDs still fail
        var second = catalog.bulkDeleteProducts(
            ownerId, shopId, new BulkDeleteProductsRequest(List.of(p1.id(), UUID.randomUUID()))
        );
        assertThat(second.successCount()).isEqualTo(1);
        assertThat(second.failedCount()).isEqualTo(1);
        assertThat(second.messages()).anyMatch(m -> m.contains("không tồn tại"));

        var deletedTab = catalog.listSellerProducts(ownerId, shopId, "DELETED", null, 0, 10);
        assertThat(deletedTab).extracting(SellerProductResponse::id).contains(p1.id());

        var activeTab = catalog.listSellerProducts(ownerId, shopId, "ACTIVE", null, 0, 10);
        assertThat(activeTab).extracting(SellerProductResponse::id).doesNotContain(p1.id());
    }

    @Test
    void bulkUpdatesRejectDeletedAndVariantlessProducts() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-bulk-guard-nv");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("bulk-guard-deleted"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("bulk-guard-novariant"));

        jdbc.sql("DELETE FROM catalog.product_variant WHERE product_id = :id")
            .param("id", p2.id())
            .update();

        catalog.bulkDeleteProducts(ownerId, shopId, new BulkDeleteProductsRequest(List.of(p1.id())));

        var priceResult = catalog.bulkUpdatePrices(
            ownerId, shopId, new BulkUpdatePriceRequest(List.of(p1.id(), p2.id()), "FIXED", 150000.0)
        );
        assertThat(priceResult.successCount()).isEqualTo(0);
        assertThat(priceResult.failedCount()).isEqualTo(2);
        assertThat(priceResult.messages()).anyMatch(m -> m.contains("đã bị xóa"));
        assertThat(priceResult.messages()).anyMatch(m -> m.contains("không có biến thể"));

        var stockResult = catalog.bulkUpdateStocks(
            ownerId, shopId, new BulkUpdateStockRequest(List.of(p1.id(), p2.id()), "FIXED", 42)
        );
        assertThat(stockResult.successCount()).isEqualTo(0);
        assertThat(stockResult.failedCount()).isEqualTo(2);
        assertThat(stockResult.messages()).anyMatch(m -> m.contains("đã bị xóa"));
        assertThat(stockResult.messages()).anyMatch(m -> m.contains("không có biến thể"));
    }

    @Test
    void listSellerProductsSoldCountPriceFilterAndPagination() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-sold-count");
        var p1 = catalog.createProduct(ownerId, shopId, productRequest("sold-expensive"));
        var p2 = catalog.createProduct(ownerId, shopId, productRequest("sold-cheap"));

        catalog.bulkUpdatePrices(ownerId, shopId, new BulkUpdatePriceRequest(List.of(p1.id()), "FIXED", 250000.0));

        var buyerId = mirroredUser();
        var order = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(p1.variants().getFirst().id(), 2)),
                "Bình", "0912345678", "Hanoi"
            )
        );
        orders.confirm(ownerId, order.id());

        var bySoldDesc = catalog.listSellerProducts(
            ownerId, shopId, "ALL", null, "ALL", 0L, 0L, "", "sold", "desc", 0, 10
        );
        assertThat(bySoldDesc.getFirst().id()).isEqualTo(p1.id());
        assertThat(bySoldDesc.getFirst().soldCount()).isEqualTo(2);
        assertThat(bySoldDesc).extracting(SellerProductResponse::soldCount).contains(0);

        var onlyExpensive = catalog.listSellerProducts(
            ownerId, shopId, "ALL", null, "ALL", 150000L, 0L, "", "createdAt", "desc", 0, 10
        );
        assertThat(onlyExpensive).extracting(SellerProductResponse::id).contains(p1.id());
        assertThat(onlyExpensive).extracting(SellerProductResponse::id).doesNotContain(p2.id());

        var page0 = catalog.listSellerProducts(
            ownerId, shopId, "ALL", null, "ALL", 0L, 0L, "", "createdAt", "desc", 0, 1
        );
        var page1 = catalog.listSellerProducts(
            ownerId, shopId, "ALL", null, "ALL", 0L, 0L, "", "createdAt", "desc", 1, 1
        );
        assertThat(page0).hasSize(1);
        assertThat(page1).hasSize(1);
        assertThat(page0.getFirst().id()).isNotEqualTo(page1.getFirst().id());
    }

    @Test
    void getSummariesPreservesOrderComputesMinPriceAndSkipsHidden() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-batch-summary");
        var pendingOwnerId = mirroredUser();
        var pendingShop = shops.register(
            pendingOwnerId,
            ShopTestFixtures.createRequest(uploads, "Shop Pending Batch", "shop-pending-batch")
        );

        var active1 = catalog.createProduct(ownerId, shopId, productRequest("batch-p1"));
        var active2 = catalog.createProduct(ownerId, shopId, productRequest("batch-p2"));
        catalog.bulkUpdatePrices(ownerId, shopId, new BulkUpdatePriceRequest(List.of(active2.id()), "FIXED", 275000.0));

        var hiddenDraft = catalog.createProduct(ownerId, shopId, productRequest("batch-hidden"));
        catalog.bulkUpdateProductStatus(
            ownerId, shopId, new BulkUpdateProductStatusRequest(List.of(hiddenDraft.id()), "HIDDEN")
        );

        var missingId = UUID.randomUUID();

        var summaries = catalog.getSummaries(List.of(active2.id(), hiddenDraft.id(), missingId, active1.id()));

        assertThat(summaries).hasSize(2);
        assertThat(summaries.get(0).id()).isEqualTo(active2.id());
        assertThat(summaries.get(0).shopId()).isEqualTo(shopId);
        assertThat(summaries.get(0).minPrice()).isEqualTo(275000L);
        var batchP2ImageKeys = Objects.requireNonNull(productImageKeysBySlug.get("batch-p2"));
        assertThat(summaries.get(0).defaultImageUrl()).isEqualTo(s3Urls.publicUrl(batchP2ImageKeys.get(0)));
        assertThat(summaries.get(0).rank()).isNull();
        assertThat(summaries.get(1).id()).isEqualTo(active1.id());
        assertThat(summaries.get(1).minPrice()).isEqualTo(100000L);
        assertThat(catalog.getSummaries(List.of(missingId, pendingShop.id()))).isEmpty();
        assertThat(catalog.getSummaries(List.<UUID>of())).isEmpty();
    }

    @Test
    void getDetailByIdentifierResolvesUuidAndSlugAndHidesHiddenOrUnapproved() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-detail-ident");
        var active = catalog.createProduct(ownerId, shopId, productRequest("ao-parka-ident"));
        var hidden = catalog.createProduct(ownerId, shopId, productRequest("ao-hidden-ident"));
        catalog.bulkUpdateProductStatus(
            ownerId, shopId, new BulkUpdateProductStatusRequest(List.of(hidden.id()), "HIDDEN")
        );

        var adminId = mirroredUser();
        var suspendedOwner = mirroredUser();
        var suspendedShopId = approvedShop(suspendedOwner, "shop-suspend-ident");
        var unapproved = catalog.createProduct(suspendedOwner, suspendedShopId, productRequest("ao-suspend-ident"));
        shops.suspend(adminId, suspendedShopId, "tam khoa kiem tra");

        assertThat(catalog.getDetailByIdentifier(active.id().toString()).id()).isEqualTo(active.id());
        assertThat(catalog.getDetailByIdentifier(" " + active.slug() + " ").id()).isEqualTo(active.id());

        assertThatThrownBy(() -> catalog.getDetailByIdentifier(hidden.slug()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> catalog.getDetailByIdentifier(unapproved.slug()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> catalog.getDetailByIdentifier("khong-ton-tai"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
