package com.minhnbnt.fashionstore.dto.shop;

/**
 * Sản phẩm đang bán chia theo mức tồn kho. Sắp hết = còn hàng nhưng có phân loại chạm ngưỡng cảnh báo.
 */
public record ShopStockLevels(long inStock, long lowStock, long outOfStock) {
}
