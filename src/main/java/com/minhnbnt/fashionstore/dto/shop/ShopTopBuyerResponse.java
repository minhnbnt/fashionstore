package com.minhnbnt.fashionstore.dto.shop;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

public record ShopTopBuyerResponse(
    @Schema(description = "Id người mua")
    UUID buyerId,

    @Schema(description = "Tên hiển thị người mua")
    String name,

    @Schema(description = "Số đơn chưa hủy trong 30 ngày gần nhất")
    long orders,

    @Schema(description = "Tổng giá trị đơn chưa hủy trong 30 ngày gần nhất (VND)")
    long spent
) {
}
