package com.minhnbnt.fashionstore.dto.shop;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record ShopOverviewStatsResponse(
    @Schema(description = "Tổng đơn của shop từ trước tới nay")
    long totalOrders,

    @Schema(description = "Đơn chờ shop xác nhận (PENDING)")
    long pendingOrders,

    @Schema(description = "Đơn đã xác nhận, chờ gửi hàng (CONFIRMED)")
    long confirmedOrders,

    @Schema(description = "Đơn đang giao (SHIPPING)")
    long shippingOrders,

    @Schema(description = "Đơn đã giao (DELIVERED)")
    long deliveredOrders,

    @Schema(description = "Đơn đã hủy (CANCELLED)")
    long cancelledOrders,

    @Schema(description = "Tổng giá trị đơn chưa hủy từ trước tới nay (VND)")
    long grossMerchandiseValue,

    @Schema(description = "Thời gian trung bình từ lúc đặt tới lúc shop xác nhận, 30 ngày gần nhất (giờ)")
    double avgConfirmHours,

    @Schema(description = "Thời gian trung bình từ lúc đặt tới lúc giao thành công, 30 ngày gần nhất (giờ)")
    double avgDeliveryHours,

    @Schema(description = "Số người mua có ít nhất 1 đơn chưa hủy trong 30 ngày gần nhất")
    long activeBuyers,

    @Schema(description = "Số người mua có từ 2 đơn chưa hủy trở lên trong 30 ngày gần nhất")
    long repeatBuyers,

    @Schema(description = "Tổng đánh giá trên sản phẩm của shop")
    long totalReviews,

    @Schema(description = "Điểm đánh giá trung bình (1-5), 0 khi chưa có đánh giá")
    double averageRating,

    @Schema(description = "Đánh giá shop chưa phản hồi")
    long unrepliedReviews,

    @Schema(description = "Tổng sản phẩm của shop (trừ sản phẩm đã xóa)")
    long totalProducts,

    @Schema(description = "Sản phẩm đang bán (ACTIVE)")
    long activeProducts,

    @Schema(description = "Sản phẩm chờ admin duyệt (PENDING)")
    long pendingProducts,

    @Schema(description = "Sản phẩm shop tự ẩn (HIDDEN)")
    long hiddenProducts,

    @Schema(description = "Sản phẩm bị admin gỡ do vi phạm (BANNED)")
    long bannedProducts,

    @Schema(description = "Sản phẩm đang bán còn đủ hàng")
    long inStockProducts,

    @Schema(description = "Sản phẩm đang bán có phân loại chạm ngưỡng sắp hết")
    long lowStockProducts,

    @Schema(description = "Sản phẩm đang bán đã hết sạch hàng")
    long outOfStockProducts,

    @Schema(description = "Tổng người theo dõi shop")
    long totalFollowers,

    @Schema(description = "Top 5 sản phẩm theo số lượng bán 30 ngày gần nhất, cao trước")
    List<ShopTopProductResponse> topProducts,

    @Schema(description = "Top 5 danh mục theo doanh số 30 ngày gần nhất, cao trước")
    List<ShopTopCategoryResponse> topCategories,

    @Schema(description = "Top 5 người mua theo giá trị đơn 30 ngày gần nhất, cao trước")
    List<ShopTopBuyerResponse> topBuyers,

    @Schema(description = "Số liệu theo ngày (giờ Việt Nam), 60 ngày gần nhất, cũ trước mới sau, ngày cuối là hôm nay")
    List<ShopDailyStatResponse> dailyTrend
) {
}
