package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Lý do từ chối của quản trị viên")
public record AdminRejectReasonRequest(
    @Schema(description = "Lý do từ chối (5 đến 500 ký tự)", example = "Không đủ điều kiện hoàn tiền theo chính sách")
    @NotBlank
    @Size(min = 5, max = 500)
    String reason
) {
}
