package com.minhnbnt.fashionstore.dto.voucher;

import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherStatus;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

public record AdminVoucherResponse(
    @Schema(description = "ID mã giảm giá sàn")
    UUID id,

    @Schema(description = "Mã giảm giá", example = "SUMMER15")
    String code,

    @Schema(description = "Tên chương trình")
    String name,

    @Schema(description = "Mô tả chi tiết")
    String description,

    @Schema(description = "Hình thức giảm giá: FIXED_AMOUNT hoặc PERCENTAGE")
    VoucherDiscountType discountType,

    @Schema(description = "Giá trị giảm (VND hoặc %)")
    long discountValue,

    @Schema(description = "Trần giảm tối đa (VND) cho loại PERCENTAGE", nullable = true)
    @Nullable
    Long maxDiscountAmount,

    @Schema(description = "Giá trị đơn hàng tối thiểu (VND)")
    long minOrderSubtotal,

    @Schema(description = "Chế độ hiển thị: PUBLIC hoặc PRIVATE")
    VoucherVisibility visibility,

    @Schema(description = "Tổng lượt dùng tối đa, null = không giới hạn", nullable = true)
    @Nullable
    Integer usageLimit,

    @Schema(description = "Số lượt đã dùng")
    int usedCount,

    @Schema(description = "Thời điểm bắt đầu hiệu lực")
    Instant startsAt,

    @Schema(description = "Thời điểm kết thúc hiệu lực")
    Instant endsAt,

    @Schema(description = "Cờ kích hoạt")
    boolean active,

    @Schema(description = "Trạng thái tính theo thời điểm hiện tại")
    VoucherStatus status,

    @Schema(description = "Thời điểm tạo")
    Instant createdAt,

    @Schema(description = "Thời điểm cập nhật")
    Instant updatedAt
) {
}
