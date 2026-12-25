package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

@Schema(description = "Yêu cầu rút tiền từ ví người mua")
public record CreateBuyerWithdrawalRequest(
    @Schema(description = "Số tiền cần rút (tối thiểu 50.000 VND)", example = "100000")
    @Min(50000)
    long amount,

    @Schema(description = "Mã BIN 6 số của ngân hàng (tùy chọn nếu đã lưu)", example = "970436")
    @Pattern(regexp = "^[0-9]{6}$")
    @Nullable String bankBin,

    @Schema(description = "Số tài khoản ngân hàng (tùy chọn nếu đã lưu)", example = "0011001234567")
    @Size(min = 6, max = 25)
    @Nullable String bankAccount
) {
}
