package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.dto.admin.AdminProductDetailResponse;
import com.minhnbnt.fashionstore.dto.admin.AdminProductResponse;
import com.minhnbnt.fashionstore.dto.catalog.AttachImagesRequest;
import com.minhnbnt.fashionstore.dto.catalog.CategoryResponse;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.GarmentImageResponse;
import com.minhnbnt.fashionstore.dto.catalog.ImageItemRequest;
import com.minhnbnt.fashionstore.dto.catalog.ImageResponse;
import com.minhnbnt.fashionstore.dto.catalog.ProductAuditLogResponse;
import com.minhnbnt.fashionstore.dto.catalog.ProductResponse;
import com.minhnbnt.fashionstore.dto.catalog.ProductSearchRequest;
import com.minhnbnt.fashionstore.dto.catalog.ProductSearchResponse;
import com.minhnbnt.fashionstore.dto.catalog.ProductSort;
import com.minhnbnt.fashionstore.dto.catalog.ProductSummaryResponse;
import com.minhnbnt.fashionstore.dto.catalog.SearchFacetsResponse;
import com.minhnbnt.fashionstore.dto.catalog.UpdateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.UpdateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.AdjustStockRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkDeleteProductsRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkImportResult;
import com.minhnbnt.fashionstore.dto.catalog.BulkOperationResult;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdatePriceRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdateProductStatusRequest;
import com.minhnbnt.fashionstore.dto.catalog.BulkUpdateStockRequest;
import com.minhnbnt.fashionstore.dto.catalog.InventoryItemResponse;
import com.minhnbnt.fashionstore.dto.catalog.SellerProductResponse;
import com.minhnbnt.fashionstore.dto.catalog.StockMovementResponse;
import com.minhnbnt.fashionstore.dto.catalog.WishlistProductCard;
import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.review.RatingSummary;
import com.minhnbnt.fashionstore.features.catalog.repository.CategoryRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductAdminQueryRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductAuditLogRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductGarmentRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductImageRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductModerationHistoryRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductReportRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductSearchRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductVariantRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.StockMovementRepository;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.review.ReviewService;
import com.minhnbnt.fashionstore.features.shop.ShopAuditService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.infrastructure.media.VideoMetadataService;
import com.minhnbnt.fashionstore.model.Product;
import com.minhnbnt.fashionstore.model.ProductAuditLog;
import com.minhnbnt.fashionstore.model.ProductGarment;
import com.minhnbnt.fashionstore.model.ProductImage;
import com.minhnbnt.fashionstore.model.ProductModerationHistory;
import com.minhnbnt.fashionstore.model.ProductStatus;
import com.minhnbnt.fashionstore.model.ProductVariant;
import com.minhnbnt.fashionstore.model.ProductViolationType;
import com.minhnbnt.fashionstore.model.ReportStatus;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.model.StockMovement;
import com.minhnbnt.fashionstore.model.Upload;
import com.minhnbnt.fashionstore.security.ShopAccessChecker;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.StreamSupport;

@Service
@RequiredArgsConstructor
public class CatalogService {

    private static final Pattern UUID_STRING_PATTERN = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private final ProductRepository products;

    private final ProductVariantRepository variants;

    private final ProductImageRepository images;

    private final ProductGarmentRepository garments;

    private final CategoryRepository categories;

    private final ProductSearchRepository search;

    private final StockMovementRepository movements;

    private final ProductAdminQueryRepository adminQueries;

    private final ProductModerationHistoryRepository moderationHistories;

    private final ProductReportRepository productReports;

    private final KeywordScanner keywordScanner;

    private final OrderService orderService;

    private final ShopService shops;

    private final ReviewService reviews;

    private final ShopAccessChecker access;

    private final ShopAuditService audit;

    private final VideoMetadataService videoMetadataService;

    private final ProductAuditLogRepository auditLogs;

    private final ObjectMapper objectMapper;

    private final UploadRepository uploads;

    private final S3UrlService s3Urls;

    @Transactional
    public ProductResponse createProduct(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull CreateProductRequest request
    ) {
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);

        requireSingleDefault(request.variants());

        for (var variant : request.variants()) {
            requireValidPrice(variant.price(), variant.compareAtPrice());
        }

        requireCategoryExists(request.categoryId());

        var effectiveGarmentIds = resolveGarmentUploadIds(request.garmentUploadIds(), request.garmentUploadId());
        if (Boolean.TRUE.equals(request.tryOnEnabled())) {
            if (effectiveGarmentIds.isEmpty()) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Garment image is required when virtual try-on is enabled"
                );
            }
        }
        for (var garmentId : effectiveGarmentIds) {
            requireImageUpload(garmentId);
        }
        UUID primaryGarmentUploadId = null;
        if (!effectiveGarmentIds.isEmpty()) {
            primaryGarmentUploadId = effectiveGarmentIds.getFirst();
        }

        if (request.weightGrams() != null && request.weightGrams() <= 0) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Package weight must be greater than 0"
            );
        }
        if ((request.lengthCm() != null && request.lengthCm() <= 0)
            || (request.widthCm() != null && request.widthCm() <= 0)
            || (request.heightCm() != null && request.heightCm() <= 0)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Package dimensions must be greater than 0"
            );
        }

        if (request.videoUploadId() != null) {
            videoMetadataService.validateVideoDuration(requireVideoUpload(request.videoUploadId()).getS3Key());
        }

        var shop = shops.requireShop(shopId);

        ProductStatus initialStatus;
        if (shop.isTrusted()) {
            if ("HIDDEN".equalsIgnoreCase(request.status())) {
                initialStatus = ProductStatus.HIDDEN;
            } else {
                initialStatus = ProductStatus.ACTIVE;
            }
        } else {
            initialStatus = ProductStatus.PENDING;
        }

        var skuList = request.variants().stream()
            .map(CreateVariantRequest::sku)
            .map(String::trim)
            .toList();
        var uniqueSkuSet = new HashSet<>(skuList);
        if (uniqueSkuSet.size() < skuList.size()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Variant SKUs must be unique within the product"
            );
        }

        var candidateSlug = request.slug();
        if (candidateSlug == null || candidateSlug.isBlank()) {
            candidateSlug = request.name().trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", "-")
                .replaceAll("[^a-z0-9-]", "");
        }
        var finalSlug = resolveUniqueSlug(shopId, candidateSlug);

        var product = Product.create(
            shopId,
            request.categoryId(),
            request.name(),
            finalSlug,
            Objects.requireNonNullElse(request.description(), ""),
            initialStatus,
            request.videoUploadId(),
            primaryGarmentUploadId,
            Boolean.TRUE.equals(request.tryOnEnabled()),
            request.material(),
            request.origin(),
            request.careInstructions(),
            request.sizeGuide(),
            request.weightGrams(),
            request.lengthCm(),
            request.widthCm(),
            request.heightCm()
        );
        try {
            products.save(product);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Slug already taken");
        }

        // V64: anchor cho trail kiểm duyệt — from = to = trạng thái khởi tạo.
        moderationHistories.save(ProductModerationHistory.record(
            product.getId(),
            initialStatus,
            initialStatus,
            null,
            userId,
            "Product created"
        ));

        var createdVariants = request.variants().stream()
            .map(variant -> ProductVariant.create(
                shopId,
                product.getId(),
                variant.sku(),
                variant.size(),
                variant.color(),
                variant.price(),
                variant.compareAtPrice(),
                variant.stockQuantity(),
                variant.defaultVariant()
            ))
            .toList();

        try {
            variants.saveAll(createdVariants);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SKU already taken");
        }

        if (request.images() != null && !request.images().isEmpty()) {
            for (var img : request.images()) {
                requireImageUpload(img.uploadId());
            }
            var imageEntities = request.images().stream()
                .map(img -> ProductImage.create(
                    product.getId(),
                    img.variantId(),
                    img.uploadId(),
                    img.sortOrder()
                ))
                .toList();
            images.saveAll(imageEntities);
        }

        var variantImages = new ArrayList<ProductImage>();
        for (int i = 0; i < request.variants().size(); i++) {
            var reqVar = request.variants().get(i);
            var createdVar = createdVariants.get(i);
            if (reqVar.imageUploadId() != null) {
                requireImageUpload(reqVar.imageUploadId());
                variantImages.add(ProductImage.create(
                    product.getId(),
                    createdVar.getId(),
                    reqVar.imageUploadId(),
                    0
                ));
            }
        }
        if (!variantImages.isEmpty()) {
            images.saveAll(variantImages);
        }

        if (!effectiveGarmentIds.isEmpty()) {
            var garmentEntities = new ArrayList<ProductGarment>();
            for (int i = 0; i < effectiveGarmentIds.size(); i++) {
                garmentEntities.add(ProductGarment.create(product.getId(), effectiveGarmentIds.get(i), i));
            }
            garments.saveAll(garmentEntities);
        }

        keywordScanner.scan(product.getId(), product.getName(), product.getDescription());

        var totalStock = 0;
        var minPrice = Long.MAX_VALUE;
        for (var reqVar : request.variants()) {
            totalStock = totalStock + reqVar.stockQuantity();
            if (reqVar.price() < minPrice) {
                minPrice = reqVar.price();
            }
        }
        if (minPrice == Long.MAX_VALUE) {
            minPrice = 0L;
        }

        var catName = "Không phân loại";
        if (request.categoryId() != null) {
            var cat = categories.findById(request.categoryId()).orElse(null);
            if (cat != null) {
                catName = cat.getName();
            }
        }

        var createDetail = "Tạo sản phẩm: \"" + product.getName() + "\" | Danh mục: " + catName
            + " | Giá từ: " + minPrice + "₫ | Tồn kho ban đầu: " + totalStock
            + " (" + request.variants().size() + " phân loại)";

        audit.record(product.getShopId(), userId, "PRODUCT_CREATE", "PRODUCT", product.getId(), createDetail);

        return toResponse(product);
    }

    @Transactional
    public ProductResponse updateProduct(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID productId,
        @NonNull UpdateProductRequest request
    ) {
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }

        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);

        if (product.getStatus() == ProductStatus.DELETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Deleted product cannot be modified");
        }

        if (request.categoryId() != null) {
            requireCategoryExists(request.categoryId());
        }

        // Media: null = xoá, id = đặt/đổi (echo id cũ = không đổi)
        if (request.videoUploadId() != null
            && !request.videoUploadId().equals(product.getVideoUploadId())) {
            videoMetadataService.validateVideoDuration(requireVideoUpload(request.videoUploadId()).getS3Key());
        }

        var effectiveTryOn = product.isTryOnEnabled();
        if (request.tryOnEnabled() != null) {
            effectiveTryOn = request.tryOnEnabled();
        }
        var effectiveGarmentIds = resolveGarmentUploadIds(request.garmentUploadIds(), request.garmentUploadId());
        UUID primaryGarmentUploadId = null;
        if (!effectiveGarmentIds.isEmpty()) {
            primaryGarmentUploadId = effectiveGarmentIds.getFirst();
        }
        if (effectiveTryOn && primaryGarmentUploadId == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Garment image is required when virtual try-on is enabled"
            );
        }
        for (var garmentId : effectiveGarmentIds) {
            requireImageUpload(garmentId);
        }

        var changes = new ArrayList<String>();
        var oldValues = new LinkedHashMap<String, Object>();
        var newValues = new LinkedHashMap<String, Object>();

        if (request.name() != null && !request.name().equals(product.getName())) {
            changes.add("Đổi tên: " + product.getName() + " -> " + request.name());
            oldValues.put("name", product.getName());
            newValues.put("name", request.name());
        }
        if (request.categoryId() != null && !request.categoryId().equals(product.getCategoryId())) {
            var oldCatName = "Chưa phân loại";
            if (product.getCategoryId() != null) {
                var oldCat = categories.findById(product.getCategoryId()).orElse(null);
                if (oldCat != null) {
                    oldCatName = oldCat.getName();
                }
            }
            var newCatName = "Chưa phân loại";
            var newCat = categories.findById(request.categoryId()).orElse(null);
            if (newCat != null) {
                newCatName = newCat.getName();
            }
            changes.add("Đổi danh mục: [" + oldCatName + "] -> [" + newCatName + "]");
            oldValues.put("categoryId", product.getCategoryId());
            newValues.put("categoryId", request.categoryId());
        }
        if (request.description() != null && !request.description().equals(product.getDescription())) {
            changes.add("Cập nhật mô tả sản phẩm");
            oldValues.put("description", product.getDescription());
            newValues.put("description", request.description());
        }
        if (!Objects.equals(request.videoUploadId(), product.getVideoUploadId())) {
            if (request.videoUploadId() == null) {
                changes.add("Xoá video sản phẩm");
            } else {
                changes.add("Cập nhật video sản phẩm");
            }
            oldValues.put("videoUploadId", product.getVideoUploadId());
            newValues.put("videoUploadId", request.videoUploadId());
        }
        if (!Objects.equals(primaryGarmentUploadId, product.getGarmentUploadId())) {
            if (primaryGarmentUploadId == null) {
                changes.add("Xoá ảnh garment thử đồ ảo");
            } else {
                changes.add("Cập nhật ảnh garment thử đồ ảo");
            }
            oldValues.put("garmentUploadId", product.getGarmentUploadId());
            newValues.put("garmentUploadId", primaryGarmentUploadId);
        }
        if (request.tryOnEnabled() != null && request.tryOnEnabled() != product.isTryOnEnabled()) {
            if (request.tryOnEnabled()) {
                changes.add("Bật thử đồ ảo");
            } else {
                changes.add("Tắt thử đồ ảo");
            }
            oldValues.put("tryOnEnabled", product.isTryOnEnabled());
            newValues.put("tryOnEnabled", request.tryOnEnabled());
        }
        if (request.material() != null && !request.material().equals(product.getMaterial())) {
            var oldMat = "Chưa có";
            if (product.getMaterial() != null) {
                oldMat = product.getMaterial();
            }
            changes.add("Chất liệu: " + oldMat + " -> " + request.material());
            oldValues.put("material", product.getMaterial());
            newValues.put("material", request.material());
        }
        if (request.origin() != null && !request.origin().equals(product.getOrigin())) {
            var oldOri = "Chưa có";
            if (product.getOrigin() != null) {
                oldOri = product.getOrigin();
            }
            changes.add("Xuất xứ: " + oldOri + " -> " + request.origin());
            oldValues.put("origin", product.getOrigin());
            newValues.put("origin", request.origin());
        }
        if (request.weightGrams() != null && !request.weightGrams().equals(product.getWeightGrams())) {
            var oldW = "Chưa có";
            if (product.getWeightGrams() != null) {
                oldW = product.getWeightGrams() + "g";
            }
            changes.add("Khối lượng: " + oldW + " -> " + request.weightGrams() + "g");
            oldValues.put("weightGrams", product.getWeightGrams());
            newValues.put("weightGrams", request.weightGrams());
        }
        var dimChanged = false;
        if (request.lengthCm() != null && !request.lengthCm().equals(product.getLengthCm())) {
            dimChanged = true;
        }
        if (request.widthCm() != null && !request.widthCm().equals(product.getWidthCm())) {
            dimChanged = true;
        }
        if (request.heightCm() != null && !request.heightCm().equals(product.getHeightCm())) {
            dimChanged = true;
        }
        if (dimChanged) {
            var oldDim = product.getLengthCm() + "x" + product.getWidthCm() + "x" + product.getHeightCm() + "cm";
            var newL = product.getLengthCm();
            if (request.lengthCm() != null) {
                newL = request.lengthCm();
            }
            var newW = product.getWidthCm();
            if (request.widthCm() != null) {
                newW = request.widthCm();
            }
            var newH = product.getHeightCm();
            if (request.heightCm() != null) {
                newH = request.heightCm();
            }
            var newDim = newL + "x" + newW + "x" + newH + "cm";
            changes.add("Kích thước đóng gói: " + oldDim + " -> " + newDim);
            oldValues.put("dimensions", oldDim);
            newValues.put("dimensions", newDim);
        }
        if (request.status() != null && !request.status().equalsIgnoreCase(product.getStatus().name())) {
            changes.add("Đổi trạng thái: " + product.getStatus().name() + " -> " + request.status());
            oldValues.put("status", product.getStatus().name());
            newValues.put("status", request.status());
        }

        var contentChanged = changesReviewedContent(product, request, effectiveGarmentIds);

        product.updateAll(
            request.name(),
            request.description(),
            request.categoryId(),
            request.videoUploadId(),
            primaryGarmentUploadId,
            request.tryOnEnabled(),
            request.material(),
            request.origin(),
            request.careInstructions(),
            request.sizeGuide(),
            request.weightGrams(),
            request.lengthCm(),
            request.widthCm(),
            request.heightCm()
        );

        garments.deleteByProductId(product.getId());
        if (!effectiveGarmentIds.isEmpty()) {
            var garmentEntities = new ArrayList<ProductGarment>();
            for (int i = 0; i < effectiveGarmentIds.size(); i++) {
                garmentEntities.add(ProductGarment.create(product.getId(), effectiveGarmentIds.get(i), i));
            }
            garments.saveAll(garmentEntities);
        }

        if (request.status() != null) {
            applyStatus(product, request.status());
        }

        if (request.images() != null) {
            var oldCount = images.findByProductIdOrderBySortOrderAsc(product.getId()).size();
            images.deleteByProductId(product.getId());
            var newImages = request.images().stream()
                .map(img -> {
                    requireImageUpload(img.uploadId());
                    return ProductImage.create(
                        product.getId(),
                        img.variantId(),
                        img.uploadId(),
                        img.sortOrder()
                    );
                })
                .toList();
            images.saveAll(newImages);
            changes.add("Cập nhật bộ ảnh: " + oldCount + " ảnh cũ -> " + newImages.size() + " ảnh mới");
            oldValues.put("imageCount", oldCount);
            newValues.put("imageCount", newImages.size());
        }

        if (request.variants() != null) {
            applyVariantUpdates(product, request.variants(), changes, oldValues, newValues);
        }

        if (contentChanged && returnToReview(product, userId)) {
            changes.add("Chuyển về chờ duyệt lại do thay đổi nội dung");
        }

        var saved = products.save(product);
        keywordScanner.scan(saved.getId(), saved.getName(), saved.getDescription());

        var summary = String.join(" | ", changes);
        if (summary.isBlank()) {
            summary = "Cập nhật sản phẩm";
        }
        auditLogs.save(ProductAuditLog.record(
            saved.getId(),
            userId,
            "UPDATE_PRODUCT",
            summary,
            toJson(oldValues),
            toJson(newValues)
        ));

        var updateDetail = "Cập nhật sản phẩm: \"" + saved.getName() + "\" | " + summary;
        audit.record(saved.getShopId(), userId, "PRODUCT_UPDATE", "PRODUCT", saved.getId(), updateDetail);

        return toResponse(saved);
    }

    @Transactional
    public List<ImageResponse> attachImages(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID productId,
        @NonNull AttachImagesRequest request
    ) {
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }

        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);

        for (var item : request.images()) {
            if (item.variantId() != null) {
                requireVariantInProduct(product.getId(), item.variantId());
            }
            requireImageUpload(item.uploadId());
        }

        var attachedUploadIds = request.images().stream().map(ImageItemRequest::uploadId).toList();
        if (addsNewUpload(imageUploadIdsOf(productId), attachedUploadIds) && returnToReview(product, userId)) {
            products.save(product);
        }

        var created = request.images().stream()
            .map(item -> ProductImage.create(
                product.getId(),
                item.variantId(),
                item.uploadId(),
                item.sortOrder()
            ))
            .toList();

        var savedImages = new ArrayList<ProductImage>();
        images.saveAll(created).forEach(savedImages::add);

        var urls = publicUrlsByUploadId(
            savedImages.stream().map(ProductImage::getUploadId).toList()
        );

        var responses = new ArrayList<ImageResponse>(savedImages.size());
        for (var img : savedImages) {
            responses.add(CatalogMapper.toImageResponse(img, urls.get(img.getUploadId())));
        }
        return responses;
    }

    @Transactional(readOnly = true)
    public long countProductsByShop(@NonNull UUID shopId) {
        return products.countByShopId(shopId);
    }

    @Transactional(readOnly = true)
    public Map<ProductStatus, Long> countProductsByStatus() {
        return adminQueries.countByStatus();
    }

    @Transactional(readOnly = true)
    public ProductResponse getDetail(@NonNull UUID productId) {
        var product = products.findById(productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        if (product.getStatus() != ProductStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        if (!shops.isShopApproved(product.getShopId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }

        return toResponse(product);
    }

    @Transactional(readOnly = true)
    public ProductResponse getDetailByIdentifier(@NonNull String idOrSlug) {
        var trimmed = idOrSlug.trim();
        if (trimmed.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        if (UUID_STRING_PATTERN.matcher(trimmed).matches()) {
            return getDetail(UUID.fromString(trimmed));
        }

        var matches = products.findBySlug(trimmed).stream()
            .filter(p -> p.getStatus() == ProductStatus.ACTIVE && shops.isShopApproved(p.getShopId()))
            .sorted(Comparator.comparing(Product::getCreatedAt).thenComparing(Product::getId))
            .toList();
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        return toResponse(matches.getFirst());
    }

    /**
     * Batch của getDetail cho một trang sản phẩm: cố định ~5 query thay vì
     * 5 query mỗi sản phẩm. Thứ tự đầu vào được giữ nguyên; id không tìm thấy,
     * không ACTIVE hoặc thuộc shop chưa duyệt bị bỏ qua (đúng ngữ nghĩa skip
     * của getDetail).
     */
    @Transactional(readOnly = true)
    public List<ProductResponse> getDetails(@NonNull List<UUID> productIds) {
        if (productIds.isEmpty()) {
            return new ArrayList<>();
        }

        var productsById = new LinkedHashMap<UUID, Product>();
        for (var product : products.findAllById(productIds)) {
            if (product.getStatus() == ProductStatus.ACTIVE) {
                productsById.put(product.getId(), product);
            }
        }

        var approvedShopIds = shops.findApprovedShopIds(
            productsById.values().stream().map(Product::getShopId).distinct().toList()
        );

        var visibleProducts = new LinkedHashMap<UUID, Product>();
        for (var id : productIds) {
            var product = productsById.get(id);
            if (product != null && approvedShopIds.contains(product.getShopId())) {
                visibleProducts.put(id, product);
            }
        }
        if (visibleProducts.isEmpty()) {
            return new ArrayList<>();
        }

        var variantsByProduct = new HashMap<UUID, List<ProductVariant>>();
        for (var variant : variants.findByProductIdInOrderByCreatedAtAsc(visibleProducts.keySet())) {
            variantsByProduct.computeIfAbsent(variant.getProductId(), k -> new ArrayList<>()).add(variant);
        }

        var imagesByProduct = new HashMap<UUID, List<ProductImage>>();
        for (var image : images.findByProductIdInOrderBySortOrderAsc(visibleProducts.keySet())) {
            imagesByProduct.computeIfAbsent(image.getProductId(), k -> new ArrayList<>()).add(image);
        }

        var garmentsByProduct = new HashMap<UUID, List<ProductGarment>>();
        for (var garment : garments.findByProductIdInOrderBySortOrderAsc(visibleProducts.keySet())) {
            garmentsByProduct.computeIfAbsent(garment.getProductId(), k -> new ArrayList<>()).add(garment);
        }

        var ratings = reviews.ratingSummaries(visibleProducts.keySet());

        var imageIds = new HashSet<UUID>();
        for (var product : visibleProducts.values()) {
            if (product.getVideoUploadId() != null) {
                imageIds.add(product.getVideoUploadId());
            }
            if (product.getGarmentUploadId() != null) {
                imageIds.add(product.getGarmentUploadId());
            }
        }
        for (var image : imagesByProduct.values()) {
            for (var img : image) {
                imageIds.add(img.getUploadId());
            }
        }
        for (var garmentList : garmentsByProduct.values()) {
            for (var g : garmentList) {
                imageIds.add(g.getUploadId());
            }
        }
        var urls = publicUrlsByUploadId(imageIds);

        var responses = new ArrayList<ProductResponse>();
        for (var entry : visibleProducts.entrySet()) {
            var id = entry.getKey();
            var summary = ratings.getOrDefault(id, new RatingSummary(0, null));
            var product = entry.getValue();
            var productGarments = garmentsByProduct.getOrDefault(id, List.of()).stream()
                .map(g -> CatalogMapper.toGarmentImageResponse(g, urls.get(g.getUploadId())))
                .toList();
            responses.add(CatalogMapper.toResponse(
                product,
                variantsByProduct.getOrDefault(id, List.of()).stream()
                    .map(CatalogMapper::toVariantResponse)
                    .toList(),
                imagesByProduct.getOrDefault(id, List.of()).stream()
                    .map(img -> CatalogMapper.toImageResponse(img, urls.get(img.getUploadId())))
                    .toList(),
                summary.averageRating(),
                summary.reviewCount(),
                urls.get(product.getVideoUploadId()),
                urls.get(product.getGarmentUploadId()),
                productGarments
            ));
        }
        return responses;
    }

    @Transactional(readOnly = true)
    public List<ProductSummaryResponse> getSummaries(@NonNull List<UUID> productIds) {
        return getDetails(productIds).stream()
            .map(CatalogMapper::toSummary)
            .toList();
    }

    @Transactional(readOnly = true)
    public ProductSearchResponse search(@NonNull ProductSearchRequest request) {
        var criteria = toCriteria(request);

        var items = search.search(criteria).stream()
            .map(CatalogMapper::toSummary)
            .toList();
        var total = search.count(criteria);

        var page = Math.max(request.page(), 0);
        return new ProductSearchResponse(items, total, page, criteria.limit());
    }

    @Transactional(readOnly = true)
    public SearchFacetsResponse facets(@Nullable String query, @Nullable String categorySlug) {
        var criteria = toCriteria(new ProductSearchRequest(
            query,
            categorySlug,
            null,
            null,
            null,
            null,
            null,
            0,
            1
        ));

        var priceRange = search.priceRange(criteria);

        return new SearchFacetsResponse(
            search.sizes(criteria),
            search.colors(criteria),
            priceRange.min(),
            priceRange.max()
        );
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> listCategories() {
        return categories.findAllByOrderBySortOrderAsc().stream()
            .map(CatalogMapper::toCategoryResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminProductResponse> searchForAdmin(
        @Nullable ProductStatus status,
        @Nullable UUID shopId,
        @Nullable String query,
        boolean reported,
        int page,
        int size
    ) {
        var items = adminQueries.search(status, shopId, query, reported, page, size);
        var total = adminQueries.count(status, shopId, query, reported);
        return new PageResponse<>(items, total, page, size);
    }

    @Transactional(readOnly = true)
    public AdminProductDetailResponse getForAdmin(@NonNull UUID productId) {
        var summary = requireAdminProduct(productId);
        var product = products.findById(productId).orElseThrow();

        var variantResponses = variants.findByProductIdOrderByCreatedAtAsc(productId).stream()
            .map(CatalogMapper::toVariantResponse)
            .toList();
        var imageList = images.findByProductIdOrderBySortOrderAsc(productId);
        var imageUrls = publicUrlsByUploadId(imageList.stream().map(ProductImage::getUploadId).toList());
        var imageResponses = imageList.stream()
            .map(img -> CatalogMapper.toImageResponse(img, imageUrls.get(img.getUploadId())))
            .toList();

        return new AdminProductDetailResponse(
            summary,
            product.getDescription(),
            variantResponses,
            imageResponses,
            adminQueries.history(productId),
            adminQueries.reports(productId),
            mediaUrlOf(product.getVideoUploadId()),
            mediaUrlOf(product.getGarmentUploadId()),
            product.isTryOnEnabled(),
            product.getMaterial(),
            product.getOrigin(),
            product.getCareInstructions(),
            product.getSizeGuide(),
            product.getWeightGrams(),
            product.getLengthCm(),
            product.getWidthCm(),
            product.getHeightCm()
        );
    }

    /**
     * Admin gỡ sản phẩm vi phạm: biến mất khỏi search/PDP/checkout ngay, đơn đang xử lý vẫn tiếp tục.
     * Mọi báo cáo đang mở của sản phẩm được đóng là ACTION_TAKEN với lý do gỡ.
     */
    @Transactional
    public AdminProductResponse banProduct(
        @NonNull UUID adminId,
        @NonNull UUID productId,
        @NonNull ProductViolationType violationType,
        @NonNull String reason
    ) {
        var product = lockedProduct(productId);
        var from = product.getStatus();

        product.ban(violationType, reason);
        products.save(product);

        moderationHistories.save(ProductModerationHistory.record(
            productId, from, product.getStatus(), violationType, adminId, reason
        ));
        productReports.resolveOpen(productId, ReportStatus.ACTION_TAKEN.name(), adminId, reason);
        return requireAdminProduct(productId);
    }

    @Transactional
    public AdminProductResponse restoreProduct(@NonNull UUID adminId, @NonNull UUID productId) {
        var product = lockedProduct(productId);
        var from = product.getStatus();

        product.restore();
        products.save(product);

        moderationHistories.save(ProductModerationHistory.record(
            productId, from, product.getStatus(), null, adminId, ""
        ));
        return requireAdminProduct(productId);
    }

    @Transactional
    public AdminProductResponse approveProduct(@NonNull UUID adminId, @NonNull UUID productId) {
        var product = lockedProduct(productId);
        var from = product.getStatus();

        product.approve();
        products.save(product);

        moderationHistories.save(ProductModerationHistory.record(
            productId, from, product.getStatus(), null, adminId, ""
        ));
        return requireAdminProduct(productId);
    }

    @Transactional
    public AdminProductResponse rejectProduct(@NonNull UUID adminId, @NonNull UUID productId, @NonNull String reason) {
        var product = lockedProduct(productId);
        var from = product.getStatus();

        product.reject(reason);
        products.save(product);

        moderationHistories.save(ProductModerationHistory.record(
            productId, from, product.getStatus(), ProductViolationType.OTHER, adminId, reason
        ));
        return requireAdminProduct(productId);
    }

    private Product lockedProduct(UUID productId) {
        var product = products.findLockedById(productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        return product;
    }

    private AdminProductResponse requireAdminProduct(UUID productId) {
        var product = adminQueries.findById(productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        return product;
    }

    /**
     * Nội dung admin đã duyệt có bị đổi không: chữ hiển thị cho người mua, danh mục, ảnh/video mới.
     * Giá, tồn kho, biến thể, kích thước đóng gói, đổi thứ tự hoặc bớt ảnh không cần duyệt lại.
     */
    private boolean changesReviewedContent(
        Product product,
        UpdateProductRequest request,
        List<UUID> garmentUploadIds
    ) {
        if (textChanged(request.name(), product.getName())
            || textChanged(request.description(), product.getDescription())
            || textChanged(request.material(), product.getMaterial())
            || textChanged(request.origin(), product.getOrigin())
            || textChanged(request.careInstructions(), product.getCareInstructions())
            || textChanged(request.sizeGuide(), product.getSizeGuide())) {
            return true;
        }

        if (request.categoryId() != null && !request.categoryId().equals(product.getCategoryId())) {
            return true;
        }

        if (request.videoUploadId() != null && !request.videoUploadId().equals(product.getVideoUploadId())) {
            return true;
        }

        var currentGarmentIds = new HashSet<UUID>();
        for (var garment : garments.findByProductIdOrderBySortOrderAsc(product.getId())) {
            currentGarmentIds.add(garment.getUploadId());
        }
        if (product.getGarmentUploadId() != null) {
            currentGarmentIds.add(product.getGarmentUploadId());
        }
        if (addsNewUpload(currentGarmentIds, garmentUploadIds)) {
            return true;
        }

        if (request.images() == null) {
            return false;
        }
        var requestedImageIds = request.images().stream().map(ImageItemRequest::uploadId).toList();
        return addsNewUpload(imageUploadIdsOf(product.getId()), requestedImageIds);
    }

    /**
     * null = giữ nguyên. Form gửi chuỗi rỗng cho trường chưa có và cắt khoảng trắng nên hai trường hợp đó không tính.
     */
    private static boolean textChanged(@Nullable String requested, @Nullable String current) {
        if (requested == null) {
            return false;
        }
        return !requested.strip().equals(Objects.requireNonNullElse(current, "").strip());
    }

    private static boolean addsNewUpload(Collection<UUID> currentIds, List<UUID> requestedIds) {
        return requestedIds.stream().anyMatch(id -> !currentIds.contains(id));
    }

    private Set<UUID> imageUploadIdsOf(UUID productId) {
        var ids = new HashSet<UUID>();
        for (var image : images.findByProductIdOrderBySortOrderAsc(productId)) {
            ids.add(image.getUploadId());
        }
        return ids;
    }

    /**
     * Shop uy tín được miễn duyệt nên giữ nguyên trạng thái. Caller tự save product.
     */
    private boolean returnToReview(Product product, UUID userId) {
        if (shops.requireShop(product.getShopId()).isTrusted()) {
            return false;
        }

        var from = product.getStatus();
        if (!product.returnToReview()) {
            return false;
        }

        moderationHistories.save(ProductModerationHistory.record(
            product.getId(), from, product.getStatus(), null, userId, "Content edited, needs review again"
        ));
        return true;
    }

    private void applyStatus(Product product, String status) {
        if (status.equalsIgnoreCase(product.getStatus().name())) {
            return;
        }

        if ("HIDDEN".equalsIgnoreCase(status)) {
            product.hide();
            return;
        }

        if ("ACTIVE".equalsIgnoreCase(status)) {
            product.activate();
        }
    }

    private void applyVariantUpdates(
        Product product,
        List<UpdateVariantRequest> updates,
        List<String> changes,
        Map<String, Object> oldValues,
        Map<String, Object> newValues
    ) {
        for (var update : updates) {
            if (update.id() != null) {
                var variant = requireVariantInProduct(product.getId(), update.id());

                var price = update.price();
                if (price == null) {
                    price = variant.getPrice();
                }
                var compareAtPrice = update.compareAtPrice();
                if (compareAtPrice == null) {
                    compareAtPrice = variant.getCompareAtPrice();
                }
                requireValidPrice(price, compareAtPrice);

                if (Boolean.TRUE.equals(update.defaultVariant()) && !variant.isDefaultVariant()) {
                    unsetCurrentDefault(product.getId(), variant.getId());
                }

                if (Boolean.FALSE.equals(update.defaultVariant()) && variant.isDefaultVariant()) {
                    throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Cannot unset the only default variant"
                    );
                }

                if (update.stockQuantity() != null && update.stockQuantity() != variant.getStockQuantity()) {
                    var delta = update.stockQuantity() - variant.getStockQuantity();
                    var deltaSign = "";
                    if (delta > 0) {
                        deltaSign = "+";
                    }
                    changes.add("Tồn kho " + variant.getSize() + "/" + variant.getColor()
                        + " (SKU: " + variant.getSku() + "): "
                        + variant.getStockQuantity() + " -> " + update.stockQuantity()
                        + " (" + deltaSign + delta + ")");
                    oldValues.put("stock_" + variant.getId(), variant.getStockQuantity());
                    newValues.put("stock_" + variant.getId(), update.stockQuantity());
                }

                if (update.price() != null && !update.price().equals(variant.getPrice())) {
                    changes.add("Giá bán " + variant.getSize() + "/" + variant.getColor() + ": "
                        + variant.getPrice() + "₫ -> " + update.price() + "₫");
                    oldValues.put("price_" + variant.getId(), variant.getPrice());
                    newValues.put("price_" + variant.getId(), update.price());
                }

                if (update.compareAtPrice() != null && !update.compareAtPrice().equals(variant.getCompareAtPrice())) {
                    var oldCap = "Chưa có";
                    if (variant.getCompareAtPrice() != null) {
                        oldCap = variant.getCompareAtPrice() + "₫";
                    }
                    changes.add("Giá niêm yết " + variant.getSize() + "/" + variant.getColor() + ": "
                        + oldCap + " -> " + update.compareAtPrice() + "₫");
                    oldValues.put("compareAtPrice_" + variant.getId(), variant.getCompareAtPrice());
                    newValues.put("compareAtPrice_" + variant.getId(), update.compareAtPrice());
                }

                if (update.size() != null && !update.size().trim().equals(variant.getSize())) {
                    changes.add("Đổi kích cỡ biến thể (SKU: " + variant.getSku() + "): "
                        + variant.getSize() + " -> " + update.size().trim());
                    oldValues.put("size_" + variant.getId(), variant.getSize());
                    newValues.put("size_" + variant.getId(), update.size().trim());
                }

                if (update.color() != null && !update.color().trim().equals(variant.getColor())) {
                    changes.add("Đổi màu sắc biến thể (SKU: " + variant.getSku() + "): "
                        + variant.getColor() + " -> " + update.color().trim());
                    oldValues.put("color_" + variant.getId(), variant.getColor());
                    newValues.put("color_" + variant.getId(), update.color().trim());
                }

                if (update.sku() != null && !update.sku().trim().equals(variant.getSku())) {
                    changes.add("Đổi mã SKU: " + variant.getSku() + " -> " + update.sku().trim());
                    oldValues.put("sku_" + variant.getId(), variant.getSku());
                    newValues.put("sku_" + variant.getId(), update.sku().trim());
                }

                variant.updateDetails(
                    update.sku(),
                    update.size(),
                    update.color(),
                    update.price(),
                    update.compareAtPrice(),
                    update.stockQuantity(),
                    update.defaultVariant()
                );

                variants.save(variant);
            } else {
                if (update.sku() == null || update.sku().isBlank()
                    || update.size() == null || update.size().isBlank()
                    || update.color() == null || update.color().isBlank()
                    || update.price() == null) {
                    throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "New variant requires sku, size, color and price"
                    );
                }
                var existingSku = variants.findByShopIdAndSku(product.getShopId(), update.sku().trim()).orElse(null);
                if (existingSku != null) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "SKU already taken");
                }
                int stock = 0;
                if (update.stockQuantity() != null) {
                    stock = update.stockQuantity();
                }
                var newVar = ProductVariant.create(
                    product.getShopId(),
                    product.getId(),
                    update.sku().trim(),
                    update.size().trim(),
                    update.color().trim(),
                    update.price(),
                    update.compareAtPrice(),
                    stock,
                    Boolean.TRUE.equals(update.defaultVariant())
                );
                if (Boolean.TRUE.equals(update.defaultVariant())) {
                    unsetCurrentDefault(product.getId(), newVar.getId());
                }
                variants.save(newVar);
                changes.add("Thêm phân loại mới: Size " + newVar.getSize() + ", Màu " + newVar.getColor()
                    + " (SKU: " + newVar.getSku() + ", Giá: " + newVar.getPrice() + "₫, Tồn kho: " + stock + ")");
                newValues.put("new_variant_" + newVar.getSku(), newVar.getSize() + "/" + newVar.getColor());
            }
        }
    }

    private @Nullable String toJson(@Nullable Object value) {
        if (value == null) {
            return null;
        }

        return objectMapper.writeValueAsString(value);
    }

    @Transactional(readOnly = true)
    public ProductResponse getSellerProductDetail(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID productId
    ) {
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_READ);

        return toResponse(product);
    }

    @Transactional(readOnly = true)
    public List<ProductAuditLogResponse> getAuditLogs(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID productId
    ) {
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_READ);

        return auditLogs.findByProductIdOrderByCreatedAtDesc(productId).stream()
            .map(log -> new ProductAuditLogResponse(
                log.getId(),
                log.getProductId(),
                // V58: shop_id của log derive từ product (bảng log không còn cột này).
                product.getShopId(),
                log.getChangedBy(),
                log.getAction(),
                log.getChangesSummary(),
                log.getOldValues(),
                log.getNewValues(),
                log.getCreatedAt()
            ))
            .toList();
    }

    @Transactional
    public ProductResponse toggleProductStatus(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID productId
    ) {
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);

        var oldStatus = product.getStatus().name();
        String newStatus;
        if (product.getStatus() == ProductStatus.ACTIVE) {
            product.hide();
            newStatus = "HIDDEN";
        } else if (product.getStatus() == ProductStatus.HIDDEN) {
            product.activate();
            newStatus = "ACTIVE";
        } else {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Cannot toggle status of " + product.getStatus() + " product"
            );
        }
        var saved = products.save(product);

        // V64: seller toggle cũng phải có dòng history (trước đây chỉ path admin ghi).
        moderationHistories.save(ProductModerationHistory.record(
            productId,
            ProductStatus.valueOf(oldStatus),
            saved.getStatus(),
            null,
            userId,
            ""
        ));

        auditLogs.save(ProductAuditLog.record(
            productId,
            userId,
            "TOGGLE_STATUS",
            "Chuyển trạng thái sản phẩm từ " + oldStatus + " sang " + newStatus,
            toJson(Map.of("status", oldStatus)),
            toJson(Map.of("status", newStatus))
        ));

        var statusDetail = "Đổi trạng thái sản phẩm \"" + product.getName()
            + "\": [" + oldStatus + "] -> [" + newStatus + "]";
        audit.record(product.getShopId(), userId, "PRODUCT_STATUS", "PRODUCT", productId, statusDetail);

        return toResponse(saved);
    }

    private void unsetCurrentDefault(UUID productId, UUID exceptVariantId) {
        for (var variant : variants.findByProductIdOrderByCreatedAtAsc(productId)) {
            if (variant.isDefaultVariant() && !exceptVariantId.equals(variant.getId())) {
                variant.unsetDefault();
                variants.save(variant);
            }
        }
    }

    private ProductVariant requireVariantInProduct(UUID productId, UUID variantId) {
        var variant = variants.findById(variantId).orElse(null);
        if (variant == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Variant not found");
        }
        if (!variant.getProductId().equals(productId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Variant not found");
        }

        return variant;
    }

    private static ProductSearchRepository.Criteria toCriteria(ProductSearchRequest request) {
        var minPrice = request.minPrice();
        var maxPrice = request.maxPrice();
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "minPrice must not be greater than maxPrice"
            );
        }

        var query = blankToNull(request.q());
        var limit = Math.clamp(request.limit(), 1, 100);
        var page = Math.max(request.page(), 0);

        return new ProductSearchRepository.Criteria(
            query,
            blankToNull(request.category()),
            minPrice,
            maxPrice,
            blankToNull(request.size()),
            blankToNull(request.color()),
            resolveSort(request.sort(), query),
            (long) page * limit,
            limit
        );
    }

    private static ProductSort resolveSort(@Nullable ProductSort requested, @Nullable String query) {
        if (requested == null && query != null) {
            return ProductSort.RELEVANCE;
        }
        if (requested == null) {
            return ProductSort.NEWEST;
        }
        // Không có từ khóa thì không có điểm để xếp theo độ khớp.
        if (requested == ProductSort.RELEVANCE && query == null) {
            return ProductSort.NEWEST;
        }

        return requested;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        if (value.isBlank()) {
            return null;
        }

        return value.strip();
    }

    private void requireCategoryExists(@Nullable UUID categoryId) {
        if (categoryId == null) {
            return;
        }
        if (!categories.existsById(categoryId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Category does not exist");
        }
    }

    private static void requireSingleDefault(List<CreateVariantRequest> variants) {

        var count = variants.stream()
            .filter(CreateVariantRequest::defaultVariant)
            .count();

        if (count != 1) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Exactly one default variant is required"
            );
        }
    }

    private static void requireValidPrice(long price, @Nullable Long compareAtPrice) {
        if (price < 0) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Price must not be negative"
            );
        }
        if (compareAtPrice != null && compareAtPrice < 0) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Compare-at price must not be negative"
            );
        }
    }

    private static List<UUID> resolveGarmentUploadIds(
        @Nullable List<UUID> garmentUploadIds,
        @Nullable UUID singleGarmentUploadId
    ) {
        var result = new ArrayList<UUID>();
        if (garmentUploadIds != null && !garmentUploadIds.isEmpty()) {
            for (var id : garmentUploadIds) {
                if (id != null) {
                    result.add(id);
                }
            }
            return result;
        }
        if (singleGarmentUploadId != null) {
            result.add(singleGarmentUploadId);
        }
        return result;
    }

    private ProductResponse toResponse(Product product) {

        var variantResponses = variants.findByProductIdOrderByCreatedAtAsc(product.getId()).stream()
            .map(CatalogMapper::toVariantResponse)
            .toList();

        var imageList = images.findByProductIdOrderBySortOrderAsc(product.getId());
        var urls = publicUrlsByUploadId(imageList.stream().map(ProductImage::getUploadId).toList());
        var imageResponses = imageList.stream()
            .map(img -> CatalogMapper.toImageResponse(img, urls.get(img.getUploadId())))
            .toList();

        var garmentList = garments.findByProductIdOrderBySortOrderAsc(product.getId());
        var garmentUrls = publicUrlsByUploadId(garmentList.stream().map(ProductGarment::getUploadId).toList());
        var garmentResponses = garmentList.stream()
            .map(g -> CatalogMapper.toGarmentImageResponse(g, garmentUrls.get(g.getUploadId())))
            .toList();

        var summary = reviews.ratingSummary(product.getId());

        return CatalogMapper.toResponse(
            product,
            variantResponses,
            imageResponses,
            summary.averageRating(),
            summary.reviewCount(),
            mediaUrlOf(product.getVideoUploadId()),
            mediaUrlOf(product.getGarmentUploadId()),
            garmentResponses
        );
    }

    /**
     * Chỉ nhận ảnh trình duyệt render được. Bỏ {@code image/svg+xml}: bucket public read,
     * mở thẳng URL thì script trong file chạy được (cùng lý do với avatar, logo shop).
     */
    private static boolean isSupportedImage(String contentType) {

        return contentType.startsWith("image/") && !contentType.equals("image/svg+xml");
    }

    private Upload requireImageUpload(UUID uploadId) {

        return requireUpload(uploadId, "Product image");
    }

    private Upload requireVideoUpload(UUID uploadId) {

        var upload = requireUpload(uploadId, "Product video");
        if (!upload.getContentType().startsWith("video/")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Product video upload must be a video");
        }
        return upload;
    }

    private Upload requireUpload(UUID uploadId, String purpose) {

        var upload = uploads.findById(uploadId).orElse(null);
        if (upload == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, purpose + " upload not found");
        }
        if (purpose.equals("Product image") && !isSupportedImage(upload.getContentType())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, purpose + " upload must be a supported image");
        }
        if (upload.getS3Key().startsWith("kyc/")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, purpose + " upload must not be a KYC document");
        }
        return upload;
    }

    private @Nullable String mediaUrlOf(@Nullable UUID uploadId) {

        if (uploadId == null) {
            return null;
        }

        var upload = uploads.findById(uploadId).orElse(null);
        if (upload == null) {
            return null;
        }
        return s3Urls.publicUrl(upload.getS3Key());
    }

    /** Batch uploadId -> URL public cho danh sách ảnh sản phẩm. */
    private Map<UUID, String> publicUrlsByUploadId(@NonNull Collection<UUID> uploadIds) {

        var urls = new HashMap<UUID, String>();
        for (var upload : uploads.findAllById(uploadIds)) {
            urls.put(upload.getId(), s3Urls.publicUrl(upload.getS3Key()));
        }
        return urls;
    }

    @Transactional
    public void deleteProduct(@NonNull UUID userId, @NonNull UUID shopId, @NonNull UUID productId) {
        access.requireShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        if (orderService.hasActiveOrdersForProduct(productId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot delete product with active orders");
        }
        var oldStatus = product.getStatus();
        product.delete();
        products.save(product);

        // V64: soft delete là transition (→ DELETED) nên ghi history.
        moderationHistories.save(ProductModerationHistory.record(
            productId,
            oldStatus,
            ProductStatus.DELETED,
            null,
            userId,
            ""
        ));

        var variantList = variants.findByProductIdOrderByCreatedAtAsc(productId);
        var delSuffix = "-del-" + UUID.randomUUID().toString().substring(0, 8);
        for (var v : variantList) {
            v.archiveSku(delSuffix);
        }
        variants.saveAll(variantList);

        auditLogs.save(ProductAuditLog.record(
            productId,
            userId,
            "DELETE",
            "Xóa mềm sản phẩm",
            toJson(Map.of("status", oldStatus)),
            toJson(Map.of("status", "DELETED"))
        ));
        var deleteDetail = "Xóa sản phẩm: \"" + product.getName() + "\" (Mã ID: " + productId + ")";
        audit.record(product.getShopId(), userId, "PRODUCT_DELETE", "PRODUCT", productId, deleteDetail);
    }

    @Transactional
    public void deleteProductImage(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID productId,
        @NonNull UUID imageId
    ) {
        access.requireShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);
        var product = products.findByShopIdAndId(shopId, productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        var image = images.findByProductIdAndId(productId, imageId).orElse(null);
        if (image == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        }
        images.delete(image);

        var imageDetail = "Xóa ảnh của sản phẩm: \"" + product.getName() + "\" (Thứ tự: "
                + image.getSortOrder() + ")";
        audit.record(product.getShopId(), userId, "PRODUCT_IMAGE_DELETE", "PRODUCT", productId, imageDetail);
    }

    @Transactional(readOnly = true)
    public List<SellerProductResponse> listSellerProducts(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @Nullable String statusFilter,
        @Nullable String q,
        int page,
        int limit
    ) {
        var status = "ALL";
        if (statusFilter != null) {
            status = statusFilter;
        }
        var search = "";
        if (q != null) {
            search = q;
        }
        return listSellerProducts(
            userId, shopId, status, null, "ALL", 0L, 0L, search, "createdAt", "desc", page, limit
        );
    }

    @Transactional(readOnly = true)
    public List<SellerProductResponse> listSellerProducts(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull String statusFilter,
        @Nullable UUID categoryId,
        @NonNull String stockLevel,
        long minPrice,
        long maxPrice,
        @NonNull String q,
        @NonNull String sortBy,
        @NonNull String sortDir,
        int page,
        int limit
    ) {
        access.requireShopPermission(userId, shopId, ShopPermission.PRODUCT_READ);
        List<Product> all;
        var statusNeedsLookup = !statusFilter.isBlank()
            && !"ALL".equalsIgnoreCase(statusFilter)
            && !"OUT_OF_STOCK".equalsIgnoreCase(statusFilter);
        if (statusNeedsLookup) {
            try {
                var targetStatus = ProductStatus.valueOf(statusFilter.toUpperCase(Locale.ROOT));
                all = products.findByShopIdAndStatusOrderByCreatedAtDesc(shopId, targetStatus);
            } catch (IllegalArgumentException e) {
                all = products.findByShopIdOrderByCreatedAtDesc(shopId);
            }
        } else {
            all = products.findByShopIdOrderByCreatedAtDesc(shopId);
        }

        if (!statusFilter.equalsIgnoreCase("DELETED")) {
            all = all.stream()
                .filter(p -> p.getStatus() != ProductStatus.DELETED)
                .toList();
        }

        if (categoryId != null) {
            all = all.stream()
                .filter(p -> p.getCategoryId() != null && p.getCategoryId().equals(categoryId))
                .toList();
        }

        var responses = all.stream()
            .map(this::toSellerResponse)
            .toList();

        if (!q.isBlank()) {
            var lower = q.toLowerCase(Locale.ROOT).strip();
            responses = responses.stream()
                .filter(p -> {
                    if (p.name().toLowerCase(Locale.ROOT).contains(lower)) {
                        return true;
                    }
                    if (p.slug().toLowerCase(Locale.ROOT).contains(lower)) {
                        return true;
                    }
                    if (p.variants() != null) {
                        for (var v : p.variants()) {
                            if (v.sku() != null && v.sku().toLowerCase(Locale.ROOT).contains(lower)) {
                                return true;
                            }
                        }
                    }
                    return false;
                })
                .toList();
        }

        if ("OUT_OF_STOCK".equalsIgnoreCase(statusFilter)) {
            responses = responses.stream()
                .filter(p -> p.totalStock() == 0)
                .toList();
        }

        if ("OUT_OF_STOCK".equalsIgnoreCase(stockLevel)) {
            responses = responses.stream()
                .filter(p -> p.totalStock() == 0)
                .toList();
        } else if ("LOW_STOCK".equalsIgnoreCase(stockLevel)) {
            responses = responses.stream()
                .filter(p -> p.totalStock() <= 15)
                .toList();
        }

        if (minPrice > 0) {
            responses = responses.stream()
                .filter(p -> p.maxPrice() >= minPrice)
                .toList();
        }

        if (maxPrice > 0) {
            responses = responses.stream()
                .filter(p -> p.minPrice() <= maxPrice)
                .toList();
        }

        Comparator<SellerProductResponse> comparator;
        if ("stock".equalsIgnoreCase(sortBy)) {
            comparator = Comparator.comparingInt(SellerProductResponse::totalStock);
        } else if ("sold".equalsIgnoreCase(sortBy)) {
            comparator = Comparator.comparingInt(SellerProductResponse::soldCount);
        } else if ("price".equalsIgnoreCase(sortBy)) {
            comparator = Comparator.comparingLong(SellerProductResponse::minPrice);
        } else {
            comparator = Comparator.comparing(SellerProductResponse::createdAt);
        }

        if ("asc".equalsIgnoreCase(sortDir)) {
            responses = responses.stream().sorted(comparator).toList();
        } else {
            responses = responses.stream().sorted(comparator.reversed()).toList();
        }

        var pageSize = Math.clamp(limit, 1, 100);
        var offset = (long) Math.max(page, 0) * pageSize;
        return responses.stream()
            .skip(offset)
            .limit(pageSize)
            .toList();
    }

    @Transactional
    public BulkOperationResult bulkUpdateProductStatus(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull BulkUpdateProductStatusRequest request
    ) {
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);
        var targetStatus = ProductStatus.valueOf(request.status());
        var successCount = 0;
        var failedCount = 0;
        var messages = new ArrayList<String>();

        for (var productId : request.productIds()) {
            var product = products.findByShopIdAndId(shopId, productId).orElse(null);
            if (product == null) {
                failedCount++;
                messages.add("Sản phẩm ID " + productId + " không tồn tại");
                continue;
            }
            if (product.getStatus() == ProductStatus.DELETED) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' đã bị xóa, không thể cập nhật");
                continue;
            }
            if (product.getStatus() == ProductStatus.BANNED) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName()
                    + "' bị cấm vi phạm chính sách, chỉ Admin mới có quyền mở");
                continue;
            }

            if (product.getStatus() == targetStatus) {
                successCount++;
                continue;
            }

            var oldStatus = product.getStatus().name();
            if (targetStatus == ProductStatus.ACTIVE) {
                if (product.getStatus() == ProductStatus.HIDDEN) {
                    product.activate();
                } else {
                    failedCount++;
                    messages.add("Sản phẩm '" + product.getName()
                        + "' ở trạng thái " + oldStatus + ", không thể bật bán");
                    continue;
                }
            } else if (targetStatus == ProductStatus.HIDDEN) {
                if (product.getStatus() == ProductStatus.ACTIVE) {
                    product.hide();
                } else {
                    failedCount++;
                    messages.add("Sản phẩm '" + product.getName() + "' ở trạng thái " + oldStatus + ", không thể ẩn");
                    continue;
                }
            }

            products.save(product);

            // V64: bulk toggle ghi history từng sản phẩm.
            moderationHistories.save(ProductModerationHistory.record(
                product.getId(),
                ProductStatus.valueOf(oldStatus),
                targetStatus,
                null,
                userId,
                ""
            ));
            auditLogs.save(ProductAuditLog.record(
                product.getId(),
                userId,
                "BULK_UPDATE_STATUS",
                "Cập nhật hàng loạt trạng thái: " + oldStatus + " -> " + targetStatus.name(),
                "{\"status\":\"" + oldStatus + "\"}",
                "{\"status\":\"" + targetStatus.name() + "\"}"
            ));
            var bulkStatusDetail = "Đổi trạng thái sản phẩm \"" + product.getName()
                + "\": [" + oldStatus + "] -> [" + targetStatus.name() + "] (Hàng loạt)";
            audit.record(
                product.getShopId(),
                userId,
                "PRODUCT_STATUS_BULK",
                "PRODUCT",
                product.getId(),
                bulkStatusDetail
            );
            successCount++;
        }

        return new BulkOperationResult(successCount, failedCount, messages);
    }

    @Transactional
    public BulkOperationResult bulkDeleteProducts(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull BulkDeleteProductsRequest request
    ) {
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);
        var successCount = 0;
        var failedCount = 0;
        var messages = new ArrayList<String>();

        for (var productId : request.productIds()) {
            var product = products.findByShopIdAndId(shopId, productId).orElse(null);
            if (product == null) {
                failedCount++;
                messages.add("Sản phẩm ID " + productId + " không tồn tại");
                continue;
            }
            if (product.getStatus() == ProductStatus.DELETED) {
                successCount++;
                continue;
            }
            if (orderService.hasActiveOrdersForProduct(productId)) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' đang có đơn hàng xử lý, không thể xóa");
                continue;
            }

            var oldStatus = product.getStatus();
            product.delete();
            products.save(product);

            // V64: bulk delete cũng là transition (→ DELETED).
            moderationHistories.save(ProductModerationHistory.record(
                product.getId(),
                oldStatus,
                ProductStatus.DELETED,
                null,
                userId,
                ""
            ));

            var variantList = variants.findByProductIdOrderByCreatedAtAsc(productId);
            var delSuffix = "-del-" + UUID.randomUUID().toString().substring(0, 8);
            for (var v : variantList) {
                v.archiveSku(delSuffix);
            }
            variants.saveAll(variantList);

            auditLogs.save(ProductAuditLog.record(
                productId,
                userId,
                "BULK_DELETE",
                "Xóa mềm sản phẩm hàng loạt",
                null,
                null
            ));
            var bulkDeleteDetail = "Xóa sản phẩm: \"" + product.getName() + "\" (Xóa hàng loạt)";
            audit.record(
                product.getShopId(),
                userId,
                "PRODUCT_DELETE_BULK",
                "PRODUCT",
                productId,
                bulkDeleteDetail
            );
            successCount++;
        }

        return new BulkOperationResult(successCount, failedCount, messages);
    }

    @Transactional
    public BulkOperationResult bulkUpdatePrices(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull BulkUpdatePriceRequest request
    ) {
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);
        var successCount = 0;
        var failedCount = 0;
        var messages = new ArrayList<String>();

        for (var productId : request.productIds()) {
            var product = products.findByShopIdAndId(shopId, productId).orElse(null);
            if (product == null) {
                failedCount++;
                messages.add("Sản phẩm ID " + productId + " không tồn tại");
                continue;
            }
            if (product.getStatus() == ProductStatus.DELETED) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' đã bị xóa");
                continue;
            }
            if (product.getStatus() == ProductStatus.BANNED) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' bị cấm vi phạm chính sách");
                continue;
            }

            var variantList = variants.findByProductIdOrderByCreatedAtAsc(productId);
            if (variantList.isEmpty()) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' không có biến thể");
                continue;
            }

            for (var v : variantList) {
                long newPrice;
                if ("FIXED".equalsIgnoreCase(request.mode())) {
                    newPrice = Math.max(1000L, Math.round(request.value()));
                } else {
                    var factor = 1.0 + (request.value() / 100.0);
                    newPrice = Math.max(1000L, Math.round(v.getPrice() * factor));
                }
                v.setPrice(newPrice);
            }
            variants.saveAll(variantList);

            var summary = "Cập nhật giá hàng loạt: ";
            if ("FIXED".equalsIgnoreCase(request.mode())) {
                summary = summary + "giá cố định " + Math.round(request.value()) + " VND";
            } else {
                summary = summary + "thay đổi " + request.value() + "%";
            }
            auditLogs.save(ProductAuditLog.record(
                productId,
                userId,
                "BULK_UPDATE_PRICE",
                summary,
                null,
                null
            ));
            var bulkPriceDetail = "Cập nhật giá sản phẩm \"" + product.getName() + "\": " + summary;
            audit.record(
                product.getShopId(),
                userId,
                "PRODUCT_PRICE_BULK",
                "PRODUCT",
                productId,
                bulkPriceDetail
            );
            successCount++;
        }

        return new BulkOperationResult(successCount, failedCount, messages);
    }

    @Transactional
    public BulkOperationResult bulkUpdateStocks(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull BulkUpdateStockRequest request
    ) {
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.INVENTORY_WRITE);
        var successCount = 0;
        var failedCount = 0;
        var messages = new ArrayList<String>();

        for (var productId : request.productIds()) {
            var product = products.findByShopIdAndId(shopId, productId).orElse(null);
            if (product == null) {
                failedCount++;
                messages.add("Sản phẩm ID " + productId + " không tồn tại");
                continue;
            }
            if (product.getStatus() == ProductStatus.DELETED) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' đã bị xóa");
                continue;
            }

            var variantList = variants.findByProductIdOrderByCreatedAtAsc(productId);
            if (variantList.isEmpty()) {
                failedCount++;
                messages.add("Sản phẩm '" + product.getName() + "' không có biến thể");
                continue;
            }

            for (var v : variantList) {
                int newStock;
                if ("FIXED".equalsIgnoreCase(request.mode())) {
                    newStock = Math.max(0, request.quantity());
                } else {
                    newStock = Math.max(0, v.getStockQuantity() + request.quantity());
                }
                var delta = newStock - v.getStockQuantity();
                v.setStockQuantity(newStock);
                movements.save(StockMovement.record(v.getId(), delta, "BULK_ADJUST", null));
            }
            variants.saveAll(variantList);

            var summary = "Cập nhật tồn kho hàng loạt: ";
            if ("FIXED".equalsIgnoreCase(request.mode())) {
                summary = summary + "tồn cố định " + request.quantity();
            } else {
                summary = summary + "thay đổi " + request.quantity();
            }
            auditLogs.save(ProductAuditLog.record(
                productId,
                userId,
                "BULK_UPDATE_STOCK",
                summary,
                null,
                null
            ));
            var bulkStockDetail = "Cập nhật tồn kho sản phẩm \"" + product.getName() + "\": " + summary;
            audit.record(
                product.getShopId(),
                userId,
                "INVENTORY_ADJUST_BULK",
                "PRODUCT",
                productId,
                bulkStockDetail
            );
            successCount++;
        }

        return new BulkOperationResult(successCount, failedCount, messages);
    }

    @Transactional(readOnly = true)
    public List<InventoryItemResponse> listInventory(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        boolean onlyLowStock
    ) {
        access.requireShopPermission(userId, shopId, ShopPermission.INVENTORY_READ);
        var variantsList = variants.findByShopId(shopId);
        var result = new ArrayList<InventoryItemResponse>();
        for (var v : variantsList) {
            var isLow = v.getStockQuantity() <= v.getLowStockThreshold();
            if (onlyLowStock && !isLow) {
                continue;
            }
            var prod = products.findById(v.getProductId()).orElse(null);
            var prodName = "Unknown";
            if (prod != null) {
                prodName = prod.getName();
            }
            result.add(new InventoryItemResponse(
                v.getId(),
                v.getProductId(),
                prodName,
                v.getSku(),
                v.getSize(),
                v.getColor(),
                v.getPrice(),
                v.getStockQuantity(),
                v.getLowStockThreshold(),
                isLow
            ));
        }
        return result;
    }

    @Transactional
    public InventoryItemResponse adjustStock(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID variantId,
        @NonNull AdjustStockRequest request
    ) {
        access.requireShopPermission(userId, shopId, ShopPermission.INVENTORY_WRITE);
        var variant = variants.findByShopIdAndId(shopId, variantId).orElse(null);
        if (variant == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Variant not found");
        }
        if (request.newStock() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Stock cannot be negative");
        }

        var oldStock = variant.getStockQuantity();
        var delta = request.newStock() - oldStock;
        variant.setStockQuantity(request.newStock());
        variants.save(variant);

        var reason = "MANUAL_ADJUST";
        if (request.reason() != null && !request.reason().isBlank()) {
            reason = request.reason();
        }
        movements.save(StockMovement.record(variant.getId(), delta, reason, null));

        var prod = products.findById(variant.getProductId()).orElse(null);
        var prodName = "Unknown";
        if (prod != null) {
            prodName = prod.getName();
        }
        var isLow = variant.getStockQuantity() <= variant.getLowStockThreshold();

        var deltaStr = String.valueOf(delta);
        if (delta > 0) {
            deltaStr = "+" + delta;
        }
        var adjustDetail = "Điều chỉnh tồn kho sản phẩm: \"" + prodName + "\" | Phân loại: Size "
                + variant.getSize()
                + ", Màu " + variant.getColor() + " (SKU: " + variant.getSku() + ") | Tồn kho: "
            + oldStock + " -> " + request.newStock() + " (" + deltaStr + ") | Lý do: " + reason;

        audit.record(
            variant.getShopId(),
            userId,
            "INVENTORY_ADJUST",
            "PRODUCT",
            variant.getProductId(),
            adjustDetail
        );

        return new InventoryItemResponse(
            variant.getId(),
            variant.getProductId(),
            prodName,
            variant.getSku(),
            variant.getSize(),
            variant.getColor(),
            variant.getPrice(),
            variant.getStockQuantity(),
            variant.getLowStockThreshold(),
            isLow
        );
    }

    @Transactional(readOnly = true)
    public List<StockMovementResponse> listStockMovements(
        @NonNull UUID userId,
        @NonNull UUID shopId,
        @NonNull UUID variantId
    ) {
        access.requireShopPermission(userId, shopId, ShopPermission.INVENTORY_READ);
        var variant = variants.findByShopIdAndId(shopId, variantId).orElse(null);
        if (variant == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Variant not found");
        }
        return movements.findByVariantId(variantId).stream()
            .map(m -> new StockMovementResponse(
                m.getId(),
                m.getVariantId(),
                // V58: shop_id của movement derive từ variant (bảng movement không còn cột này).
                variant.getShopId(),
                m.getDelta(),
                m.getReason(),
                m.getReferenceId(),
                m.getCreatedAt()
            ))
            .toList();
    }

    @Transactional
    @SuppressWarnings("StringSplitter")
    public BulkImportResult bulkImport(@NonNull UUID userId, @NonNull UUID shopId, byte[] csvBytes) {
        access.requireApprovedShopPermission(userId, shopId, ShopPermission.PRODUCT_WRITE);
        var content = new String(csvBytes, StandardCharsets.UTF_8);
        var lines = Pattern.compile("\\r?\\n").split(content);
        var success = 0;
        var failed = 0;
        var errors = new ArrayList<String>();

        for (var i = 1; i < lines.length; i++) {
            var line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            var parts = Pattern.compile(",").split(line);
            if (parts.length < 8) {
                failed++;
                errors.add("Row " + (i + 1) + ": Not enough columns (required 8)");
                continue;
            }
            try {
                var name = parts[0].trim();
                var slug = parts[1].trim();
                var desc = parts[2].trim();
                var sku = parts[3].trim();
                var size = parts[4].trim();
                var color = parts[5].trim();
                var price = Long.parseLong(parts[6].trim());
                var stock = Integer.parseInt(parts[7].trim());

                var createReq = new CreateProductRequest(
                    name,
                    slug,
                    desc,
                    null,
                    List.of(new CreateVariantRequest(sku, size, color, price, null, stock, true)),
                    List.of(),
                    null, null, null,
                    null, null, null, null,
                    null, null, null, null,
                    null
                );
                createProduct(userId, shopId, createReq);
                success++;
            } catch (Exception ex) {
                failed++;
                errors.add("Row " + (i + 1) + ": " + ex.getMessage());
            }
        }

        if (success > 0) {
            audit.record(
                shopId,
                userId,
                "PRODUCT_IMPORT",
                "PRODUCT",
                null,
                "Nhập khẩu thành công " + success + " sản phẩm từ file CSV"
            );
        }

        return new BulkImportResult(success, failed, errors);
    }

    @Transactional(readOnly = true)
    public String exportCsv(@NonNull UUID userId, @NonNull UUID shopId) {
        access.requireShopPermission(userId, shopId, ShopPermission.PRODUCT_READ);
        var allProducts = products.findByShopIdOrderByCreatedAtDesc(shopId);
        var sb = new StringBuilder("name,slug,description,sku,size,color,price,stockQuantity,status\n");
        for (var p : allProducts) {
            var varList = variants.findByProductIdOrderByCreatedAtAsc(p.getId());
            for (var v : varList) {
                sb.append('"').append(p.getName().replace("\"", "\"\"")).append("\",");
                sb.append('"').append(p.getSlug().replace("\"", "\"\"")).append("\",");
                sb.append('"').append(p.getDescription().replace("\"", "\"\"")).append("\",");
                sb.append('"').append(v.getSku().replace("\"", "\"\"")).append("\",");
                sb.append('"').append(v.getSize().replace("\"", "\"\"")).append("\",");
                sb.append('"').append(v.getColor().replace("\"", "\"\"")).append("\",");
                sb.append(v.getPrice()).append(",");
                sb.append(v.getStockQuantity()).append(",");
                sb.append(p.getStatus().name()).append("\n");
            }
        }
        return sb.toString();
    }

    private SellerProductResponse toSellerResponse(Product product) {
        var varList = variants.findByProductIdOrderByCreatedAtAsc(product.getId());
        var totalStock = varList.stream().mapToInt(ProductVariant::getStockQuantity).sum();
        var minPrice = varList.stream().mapToLong(ProductVariant::getPrice).min().orElse(0L);
        var maxPrice = varList.stream().mapToLong(ProductVariant::getPrice).max().orElse(0L);
        var imgList = images.findByProductIdOrderBySortOrderAsc(product.getId());
        String defaultImg = null;
        if (!imgList.isEmpty()) {
            defaultImg = mediaUrlOf(imgList.getFirst().getUploadId());
        }
        var variantResponses = varList.stream().map(CatalogMapper::toVariantResponse).toList();
        var soldCount = orderService.getSoldQuantityForProduct(product.getId());

        return new SellerProductResponse(
            product.getId(),
            product.getShopId(),
            product.getCategoryId(),
            product.getName(),
            product.getSlug(),
            product.getDescription(),
            product.getStatus().name(),
            violationNameOf(product),
            product.getStatusReason(),
            totalStock,
            minPrice,
            maxPrice,
            defaultImg,
            variantResponses,
            product.getCreatedAt(),
            product.getUpdatedAt(),
            soldCount
        );
    }

    private String resolveUniqueSlug(UUID shopId, String baseSlug) {
        var cleanBase = baseSlug.trim().toLowerCase(Locale.ROOT);
        if (cleanBase.isBlank()) {
            cleanBase = "product";
        }
        var candidate = cleanBase;
        var counter = 1;
        while (products.findByShopIdAndSlug(shopId, candidate).isPresent()) {
            candidate = cleanBase + "-" + counter;
            counter++;
        }
        return candidate;
    }

    private static @Nullable String violationNameOf(Product product) {
        var violationType = product.getViolationType();
        if (violationType == null) {
            return null;
        }
        return violationType.name();
    }

    @Transactional(readOnly = true)
    public Optional<ProductVariant> findVariantById(@NonNull UUID variantId) {
        return variants.findById(variantId);
    }

    @Transactional(readOnly = true)
    public Map<UUID, ProductVariant> findVariantsByIds(@NonNull Collection<UUID> variantIds) {
        if (variantIds.isEmpty()) {
            return new LinkedHashMap<>();
        }
        var result = new LinkedHashMap<UUID, ProductVariant>();
        for (var variant : variants.findAllById(variantIds)) {
            result.put(variant.getId(), variant);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Optional<Product> findProductById(@NonNull UUID productId) {
        return products.findById(productId);
    }

    @Transactional(readOnly = true)
    public List<ProductImage> findImagesByProductId(@NonNull UUID productId) {
        return images.findByProductIdOrderBySortOrderAsc(productId);
    }

    @Transactional(readOnly = true)
    public Product requireActiveProduct(@NonNull UUID productId) {
        var product = products.findById(productId).orElse(null);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        if (product.getStatus() != ProductStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        if (!shops.isShopApproved(product.getShopId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        return product;
    }

    @Transactional(readOnly = true)
    public ProductVariant requireVariant(@NonNull UUID variantId) {
        var variant = variants.findById(variantId).orElse(null);
        if (variant == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Variant not found");
        }
        return variant;
    }

    @Transactional
    public boolean decrementVariantStock(@NonNull UUID variantId, int quantity) {
        return variants.decrementStock(variantId, quantity);
    }

    @Transactional
    public void incrementVariantStock(@NonNull UUID variantId, int quantity) {
        variants.incrementStock(variantId, quantity);
    }

    @Transactional(readOnly = true)
    public WishlistProductCard getWishlistProductCard(@NonNull UUID productId) {
        var product = products.findById(productId).orElse(null);
        if (product == null) {
            return new WishlistProductCard(productId, null, null, null, null, false, "Product no longer exists");
        }

        String reason = null;
        if (product.getStatus() != ProductStatus.ACTIVE) {
            reason = "Product is hidden";
        } else if (!shops.isShopApproved(product.getShopId())) {
            reason = "Shop is not approved for selling";
        }

        if (reason != null) {
            return new WishlistProductCard(
                productId,
                product.getName(),
                product.getSlug(),
                null,
                null,
                false,
                reason
            );
        }

        Long minPrice = null;
        for (var variant : variants.findByProductIdOrderByCreatedAtAsc(productId)) {
            if (minPrice == null || variant.getPrice() < minPrice) {
                minPrice = variant.getPrice();
            }
        }

        String defaultImageUrl = null;
        var productImages = images.findByProductIdOrderBySortOrderAsc(productId);
        if (!productImages.isEmpty()) {
            defaultImageUrl = mediaUrlOf(productImages.get(0).getUploadId());
        }

        return new WishlistProductCard(
            productId,
            product.getName(),
            product.getSlug(),
            minPrice,
            defaultImageUrl,
            true,
            null
        );
    }
}
