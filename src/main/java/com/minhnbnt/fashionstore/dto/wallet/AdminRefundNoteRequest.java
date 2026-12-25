package com.minhnbnt.fashionstore.dto.wallet;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Ghi chú xử lý của quản trị viên")
public record AdminRefundNoteRequest(
    @Schema(description = "Ghi chú đối soát (5 đến 500 ký tự)", example = "Đã kiểm tra chứng từ và cộng vào ví")
    @NotBlank
    @Size(min = 5, max = 500)
    String note
) {
}
