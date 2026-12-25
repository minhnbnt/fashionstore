package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Yêu cầu cập nhật tài khoản ngân hàng nhận tiền của ví người mua")
public record UpdateWalletBankAccountRequest(
    @Schema(description = "Mã BIN 6 số của ngân hàng", example = "970436")
    @NotBlank
    @Pattern(regexp = "^[0-9]{6}$")
    String bankBin,

    @Schema(description = "Số tài khoản ngân hàng", example = "0011001234567")
    @NotBlank
    @Size(min = 6, max = 25)
    String bankAccount
) {
}
