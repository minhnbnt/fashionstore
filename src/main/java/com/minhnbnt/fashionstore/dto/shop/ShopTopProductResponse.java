package com.minhnbnt.fashionstore.dto.shop;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

public record ShopTopProductResponse(
    @Schema(description = "Id sản phẩm")
    UUID productId,

    @Schema(description = "Tên sản phẩm")
    String name,

    @Schema(description = "Số lượng bán trong đơn chưa hủy, 30 ngày gần nhất")
    long quantity,

    @Schema(description = "Doanh số dòng hàng (đơn giá x số lượng), 30 ngày gần nhất (VND)")
    long revenue
) {
}
