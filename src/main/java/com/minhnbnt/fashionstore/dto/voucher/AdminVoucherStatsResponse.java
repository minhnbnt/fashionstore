package com.minhnbnt.fashionstore.dto.voucher;

import io.swagger.v3.oas.annotations.media.Schema;

public record AdminVoucherStatsResponse(
    @Schema(description = "Tổng số mã giảm giá sàn")
    long total,

    @Schema(description = "Số mã đang diễn ra")
    long ongoing,

    @Schema(description = "Số mã sắp diễn ra")
    long upcoming,

    @Schema(description = "Số mã đang tạm dừng")
    long paused,

    @Schema(description = "Số mã đã hết lượt")
    long depleted,

    @Schema(description = "Số mã đã hết hạn")
    long expired,

    @Schema(description = "Tổng lượt đã dùng của mọi mã")
    long totalUsed
) {
}
