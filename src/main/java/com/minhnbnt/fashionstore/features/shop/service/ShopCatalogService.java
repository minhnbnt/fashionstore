package com.minhnbnt.fashionstore.features.shop.service;

import com.minhnbnt.fashionstore.features.shop.repository.ShopCatalogQueryRepository;
import com.minhnbnt.fashionstore.features.shop.repository.ShopCurrentStatusRepository;
import com.minhnbnt.fashionstore.features.shop.repository.ShopRepository;
import com.minhnbnt.fashionstore.dto.catalog.ProductResponse;
import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopCategorySummaryResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopProductQueryRequest;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.model.ShopStatus;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ShopCatalogService {

    private final ShopRepository shops;
    private final ShopCurrentStatusRepository currentStatuses;
    private final ShopCatalogQueryRepository catalogQueries;
    private final CatalogService catalogService;

    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> getShopProducts(
        @NonNull UUID shopId,
        @NonNull ShopProductQueryRequest request
    ) {
        var shop = shops.findById(shopId).orElse(null);
        var current = currentStatuses.findCurrent(shopId).orElse(null);
        if (shop == null || current == null || current.status() != ShopStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }

        var productIds = catalogQueries.findShopProductIds(shopId, request);
        var total = catalogQueries.countShopProducts(shopId, request);

        var items = catalogService.getDetails(productIds);

        int limit = request.limit();
        if (limit <= 0 || limit > 50) {
            limit = 12;
        }
        int page = request.page();
        if (page < 0) {
            page = 0;
        }

        return new PageResponse<>(items, total, page, limit);
    }

    @Transactional(readOnly = true)
    public List<ShopCategorySummaryResponse> getShopCategories(@NonNull UUID shopId) {
        var shop = shops.findById(shopId).orElse(null);
        var current = currentStatuses.findCurrent(shopId).orElse(null);
        if (shop == null || current == null || current.status() != ShopStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }

        return catalogQueries.findShopCategories(shopId);
    }
}
