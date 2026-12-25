package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Biến động sổ cái ví người mua")
public record WalletTransactionResponse(
    @Schema(description = "ID giao dịch ví")
    UUID id,
    @Schema(description = "Loại giao dịch ví")
    String type,
    @Schema(description = "Số tiền biến động (VND)")
    long amount,
    @Schema(description = "Số dư sau giao dịch (VND)")
    long balanceAfter,
    @Schema(description = "Loại chứng từ tham chiếu")
    String referenceType,
    @Schema(description = "ID chứng từ tham chiếu")
    UUID referenceId,
    @Schema(description = "Mô tả giao dịch")
    String description,
    @Schema(description = "Thời điểm tạo giao dịch")
    Instant createdAt
) {
}
