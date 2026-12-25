package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

@Schema(description = "Thông tin ví hoàn tiền của người mua")
public record BuyerWalletResponse(
    @Schema(description = "Số dư khả dụng trong ví (VND)")
    long balance,
    @Schema(description = "Tổng số tiền đang chờ xử lý rút (VND)")
    long pendingWithdrawalAmount,
    @Schema(description = "Tổng số tiền đã được hoàn vào ví (VND)")
    long totalRefunded,
    @Schema(description = "Số tiền rút tối thiểu (VND)")
    long minWithdrawAmount,
    @Schema(description = "Mã BIN 6 số của ngân hàng")
    @Nullable String bankBin,
    @Schema(description = "Mã viết tắt ngân hàng")
    @Nullable String bankCode,
    @Schema(description = "Tên ngân hàng")
    @Nullable String bankName,
    @Schema(description = "Số tài khoản ngân hàng")
    @Nullable String bankAccount,
    @Schema(description = "Tên chủ tài khoản đã xác minh")
    @Nullable String bankHolder,
    @Schema(description = "Thời điểm xác minh tài khoản ngân hàng")
    @Nullable Instant bankVerifiedAt
) {
}
