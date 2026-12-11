package com.minhnbnt.fashionstore.dto.shop;

/**
 * Đánh giá trên sản phẩm của một shop; averageRating = 0 khi chưa có đánh giá nào.
 */
public record ShopReviewTotals(long count, double averageRating, long unreplied) {
}
