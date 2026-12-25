package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Thông tin lệnh rút tiền từ ví người mua trên trang quản trị")
public record AdminBuyerWithdrawalResponse(
    @Schema(description = "ID lệnh rút tiền")
    UUID id,
    @Schema(description = "ID người mua")
    UUID buyerId,
    @Schema(description = "Email người mua")
    String buyerEmail,
    @Schema(description = "Tên người mua")
    String buyerName,
    @Schema(description = "Trạng thái tài khoản người mua")
    String buyerStatus,
    @Schema(description = "Số tiền rút (VND)")
    long amount,
    @Schema(description = "Mã BIN ngân hàng")
    String bankBin,
    @Schema(description = "Mã viết tắt ngân hàng")
    @Nullable String bankCode,
    @Schema(description = "Tên ngân hàng")
    String bankName,
    @Schema(description = "Số tài khoản ngân hàng")
    String bankAccount,
    @Schema(description = "Tên chủ tài khoản")
    String bankHolder,
    @Schema(description = "Trạng thái lệnh rút: REQUESTED, COMPLETED, REJECTED, CANCELLED")
    String status,
    @Schema(description = "Ghi chú của quản trị viên")
    @Nullable String adminNote,
    @Schema(description = "Lý do từ chối")
    @Nullable String rejectReason,
    @Schema(description = "Thời điểm tạo yêu cầu")
    Instant createdAt,
    @Schema(description = "Thời điểm xử lý yêu cầu")
    @Nullable Instant processedAt
) {
}
