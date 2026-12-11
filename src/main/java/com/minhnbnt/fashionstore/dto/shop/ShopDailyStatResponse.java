package com.minhnbnt.fashionstore.dto.shop;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

public record ShopDailyStatResponse(
    @Schema(description = "Ngày (giờ Việt Nam)", example = "2026-11-27")
    LocalDate date,

    @Schema(description = "Đơn đặt trong ngày (kể cả đơn đã hủy)")
    long orders,

    @Schema(description = "Tổng giá trị đơn chưa hủy đặt trong ngày (VND)")
    long orderValue,

    @Schema(description = "Lượt truy cập trang gian hàng trong ngày")
    long visits,

    @Schema(description = "Người theo dõi mới trong ngày")
    long newFollowers
) {
}
