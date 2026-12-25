package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Thông tin yêu cầu hoàn tiền trong hàng đợi quản trị")
public record RefundRequestResponse(
    @Schema(description = "ID yêu cầu hoàn tiền")
    UUID id,
    @Schema(description = "ID người mua")
    UUID buyerId,
    @Schema(description = "Email người mua")
    String buyerEmail,
    @Schema(description = "Tên người mua")
    String buyerName,
    @Schema(description = "Nguồn phát sinh hoàn tiền")
    String sourceType,
    @Schema(description = "ID đơn hàng liên quan")
    @Nullable UUID orderId,
    @Schema(description = "Mã đơn hàng liên quan")
    @Nullable String orderCode,
    @Schema(description = "ID yêu cầu trả hàng liên quan")
    @Nullable UUID returnRequestId,
    @Schema(description = "ID giao dịch thanh toán liên quan")
    @Nullable UUID transactionId,
    @Schema(description = "Mã tham chiếu giao dịch thanh toán")
    @Nullable String txnRef,
    @Schema(description = "Số tiền hoàn (VND)")
    long amount,
    @Schema(description = "Lý do hoàn tiền")
    String reason,
    @Schema(description = "Trạng thái yêu cầu hoàn tiền")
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
