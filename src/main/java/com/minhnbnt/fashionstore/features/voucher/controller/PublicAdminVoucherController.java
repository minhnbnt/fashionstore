package com.minhnbnt.fashionstore.features.voucher.controller;

import com.minhnbnt.fashionstore.dto.voucher.PublicAdminVoucherResponse;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/vouchers")
@RequiredArgsConstructor
@Tag(name = "Platform Vouchers", description = "Danh sách mã giảm giá toàn sàn công khai")
public class PublicAdminVoucherController {

    private final AdminVoucherService vouchers;

    @GetMapping
    @Operation(
        operationId = "listPublicAdminVouchers",
        summary = "Danh sách mã giảm giá toàn sàn công khai",
        description = "Trả về các mã PUBLIC của sàn đang diễn ra hoặc sắp diễn ra. Không cần đăng nhập."
    )
    @ApiResponse(responseCode = "200", description = "Danh sách mã giảm giá công khai")
    public List<PublicAdminVoucherResponse> listPublicAdminVouchers() {
        return vouchers.listPublic();
    }
}
