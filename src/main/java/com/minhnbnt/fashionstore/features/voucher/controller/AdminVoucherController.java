package com.minhnbnt.fashionstore.features.voucher.controller;

import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherResponse;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherStatsResponse;
import com.minhnbnt.fashionstore.dto.voucher.CreateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.ToggleVoucherActiveRequest;
import com.minhnbnt.fashionstore.dto.voucher.UpdateAdminVoucherRequest;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/vouchers")
@RequiredArgsConstructor
@Tag(
    name = "Admin - Vouchers",
    description = "Quản lý mã giảm giá toàn sàn do admin tạo. Cần role admin."
)
public class AdminVoucherController {

    private final AdminVoucherService vouchers;

    @GetMapping
    @Operation(
        operationId = "listAdminVouchers", summary = "Danh sách mã giảm giá toàn sàn",
        description = "Lọc theo trạng thái và tìm theo mã hoặc tên, có phân trang."
    )
    @ApiResponse(responseCode = "200", description = "Trang mã giảm giá")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<AdminVoucherResponse> list(
        @Parameter(description = "Trạng thái: ALL, ONGOING, UPCOMING, PAUSED, DEPLETED, EXPIRED", example = "ONGOING")
        @RequestParam(required = false) @Nullable String status,
        @Parameter(description = "Từ khóa tìm theo mã hoặc tên", example = "SUMMER")
        @RequestParam(required = false) @Nullable String q,
        @Parameter(description = "Trang, bắt đầu từ 0", example = "0")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số mục mỗi trang", example = "20")
        @RequestParam(defaultValue = "20") int size
    ) {
        return vouchers.list(status, q, page, size);
    }

    @GetMapping("/stats")
    @Operation(
        operationId = "getAdminVoucherStats", summary = "Thống kê mã giảm giá toàn sàn",
        description = "Số mã theo từng trạng thái và tổng lượt đã dùng."
    )
    @ApiResponse(responseCode = "200", description = "Thống kê")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public AdminVoucherStatsResponse stats() {
        return vouchers.stats();
    }

    @GetMapping("/{id}")
    @Operation(
        operationId = "getAdminVoucher", summary = "Chi tiết mã giảm giá toàn sàn",
        description = "Trả về một mã giảm giá theo ID."
    )
    @ApiResponse(responseCode = "200", description = "Chi tiết mã giảm giá")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy mã giảm giá")
    @SecurityRequirement(name = "bearerAuth")
    public AdminVoucherResponse get(
        @Parameter(description = "ID mã giảm giá") @PathVariable UUID id
    ) {
        return vouchers.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "createAdminVoucher", summary = "Tạo mã giảm giá toàn sàn",
        description = "Tạo mã giảm giá áp dụng cho toàn sàn, ghi nhật ký kiểm toán."
    )
    @ApiResponse(responseCode = "201", description = "Mã giảm giá đã tạo")
    @ApiResponse(responseCode = "400", description = "Dữ liệu không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "409", description = "Mã giảm giá đã tồn tại")
    @SecurityRequirement(name = "bearerAuth")
    public AdminVoucherResponse create(
        @AuthenticationPrincipal Jwt jwt,
        @Valid @RequestBody CreateAdminVoucherRequest request
    ) {
        return vouchers.create(adminIdOf(jwt), request);
    }

    @PutMapping("/{id}")
    @Operation(
        operationId = "updateAdminVoucher", summary = "Cập nhật mã giảm giá toàn sàn",
        description = "Thay toàn bộ thông tin của mã giảm giá, ghi nhật ký kiểm toán."
    )
    @ApiResponse(responseCode = "200", description = "Mã giảm giá đã cập nhật")
    @ApiResponse(responseCode = "400", description = "Dữ liệu không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy mã giảm giá")
    @ApiResponse(responseCode = "409", description = "Mã giảm giá đã tồn tại")
    @SecurityRequirement(name = "bearerAuth")
    public AdminVoucherResponse update(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID mã giảm giá") @PathVariable UUID id,
        @Valid @RequestBody UpdateAdminVoucherRequest request
    ) {
        return vouchers.update(adminIdOf(jwt), id, request);
    }

    @PatchMapping("/{id}/active")
    @Operation(
        operationId = "toggleAdminVoucherActive", summary = "Bật/tắt mã giảm giá toàn sàn",
        description = "Tạm dừng hoặc kích hoạt lại mã giảm giá."
    )
    @ApiResponse(responseCode = "200", description = "Trạng thái đã đổi")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy mã giảm giá")
    @SecurityRequirement(name = "bearerAuth")
    public AdminVoucherResponse toggleActive(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID mã giảm giá") @PathVariable UUID id,
        @Valid @RequestBody ToggleVoucherActiveRequest request
    ) {
        return vouchers.toggleActive(adminIdOf(jwt), id, request.active());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
        operationId = "deleteAdminVoucher", summary = "Xóa mã giảm giá toàn sàn",
        description = "Chỉ xóa được mã chưa có lượt dùng nào; mã đã dùng thì tắt kích hoạt thay vì xóa."
    )
    @ApiResponse(responseCode = "204", description = "Đã xóa")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy mã giảm giá")
    @ApiResponse(responseCode = "409", description = "Mã đã được dùng, không thể xóa")
    @SecurityRequirement(name = "bearerAuth")
    public void delete(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID mã giảm giá") @PathVariable UUID id
    ) {
        vouchers.delete(adminIdOf(jwt), id);
    }

    private static UUID adminIdOf(Jwt jwt) {
        var subject = Objects.requireNonNull(jwt.getSubject());
        return UUID.fromString(subject);
    }
}
