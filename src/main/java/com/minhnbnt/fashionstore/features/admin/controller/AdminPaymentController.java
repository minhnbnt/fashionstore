package com.minhnbnt.fashionstore.features.admin.controller;

import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.payment.AdminWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.payment.MarkRefundedRequest;
import com.minhnbnt.fashionstore.dto.payment.PaymentGatewayResponse;
import com.minhnbnt.fashionstore.dto.payment.PaymentTransactionResponse;
import com.minhnbnt.fashionstore.dto.payment.UpdatePaymentGatewayRequest;
import com.minhnbnt.fashionstore.dto.wallet.AdminBuyerWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.wallet.AdminRefundNoteRequest;
import com.minhnbnt.fashionstore.dto.wallet.AdminRejectReasonRequest;
import com.minhnbnt.fashionstore.dto.wallet.RefundRequestResponse;
import com.minhnbnt.fashionstore.features.order.RevenueService;
import com.minhnbnt.fashionstore.features.payment.BuyerWalletService;
import com.minhnbnt.fashionstore.features.payment.PaymentFlowService;
import com.minhnbnt.fashionstore.features.payment.PaymentGatewayService;
import com.minhnbnt.fashionstore.features.payment.RefundRequestService;
import com.minhnbnt.fashionstore.model.BuyerWithdrawalStatus;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.PaymentTransactionStatus;
import com.minhnbnt.fashionstore.model.RefundRequestStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.RefundStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(
    name = "Admin - Payments",
    description = "Quản trị cấu hình cổng thanh toán (COD, VietQR), đối soát hoàn tiền và duyệt rút tiền của Shop."
)
public class AdminPaymentController {

    private final PaymentGatewayService gateways;

    private final RevenueService revenue;

    private final PaymentFlowService paymentFlow;

    private final BuyerWalletService buyerWallets;

    private final RefundRequestService refundRequests;

    @GetMapping("/payment-gateways")
    @Operation(
        operationId = "listPaymentGateways",
        summary = "Danh sách cấu hình cổng thanh toán",
        description = "Trả về cấu hình hiện hành của COD và VIETQR. Trường webhookSecret chỉ báo đã đặt hay chưa."
    )
    @ApiResponse(responseCode = "200", description = "Danh sách cấu hình cổng thanh toán")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public List<PaymentGatewayResponse> listPaymentGateways() {
        return gateways.list();
    }

    @PutMapping("/payment-gateways/{code}")
    @Operation(
        operationId = "updatePaymentGateway",
        summary = "Cập nhật cấu hình cổng thanh toán",
        description = "Bật/tắt cổng COD hoặc VIETQR, cập nhật tài khoản ngân hàng nhận tiền của sàn, "
            + "khóa bí mật Webhook và chế độ Demo Sandbox. Không cho phép tắt cổng cuối cùng đang bật."
    )
    @ApiResponse(responseCode = "200", description = "Cấu hình cổng thanh toán sau cập nhật")
    @ApiResponse(responseCode = "400", description = "Mã BIN ngân hàng không hợp lệ hoặc dữ liệu sai định dạng")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "409", description = "Tắt cổng cuối cùng hoặc bật VIETQR khi thiếu cấu hình ngân hàng")
    @SecurityRequirement(name = "bearerAuth")
    public PaymentGatewayResponse updatePaymentGateway(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "Mã cổng thanh toán (COD hoặc VIETQR)", example = "VIETQR")
        @PathVariable PaymentMethod code,
        @Valid @RequestBody UpdatePaymentGatewayRequest request
    ) {
        return gateways.update(adminIdOf(jwt), code, request);
    }

    @GetMapping("/payments/withdrawals")
    @Operation(
        operationId = "listAdminWithdrawals",
        summary = "Danh sách yêu cầu rút tiền của các Shop",
        description = "Phân trang và lọc danh sách lệnh rút tiền của các Shop theo trạng thái."
    )
    @ApiResponse(responseCode = "200", description = "Trang danh sách lệnh rút tiền của Shop")
    @ApiResponse(responseCode = "400", description = "Trạng thái lọc không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<AdminWithdrawalResponse> listAdminWithdrawals(
        @Parameter(description = "Lọc theo trạng thái lệnh rút (REQUESTED, PROCESSING, COMPLETED, REJECTED)")
        @RequestParam(required = false) @Nullable String status,
        @Parameter(description = "Số trang (bắt đầu từ 0)")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số phần tử mỗi trang")
        @RequestParam(defaultValue = "20") int size
    ) {
        return revenue.listAdminWithdrawals(status, page, size);
    }

    @PatchMapping("/payments/withdrawals/{id}/approve")
    @Operation(
        operationId = "approveWithdrawal",
        summary = "Duyệt lệnh rút tiền của Shop",
        description = "Chuyển lệnh rút tiền từ REQUESTED sang COMPLETED và ghi lịch sử đối soát."
    )
    @ApiResponse(responseCode = "200", description = "Lệnh rút tiền đã được duyệt")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy lệnh rút tiền")
    @ApiResponse(responseCode = "409", description = "Lệnh rút tiền không ở trạng thái REQUESTED")
    @SecurityRequirement(name = "bearerAuth")
    public AdminWithdrawalResponse approveWithdrawal(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID lệnh rút tiền")
        @PathVariable UUID id
    ) {
        return revenue.approveWithdrawal(adminIdOf(jwt), id);
    }

    @PatchMapping("/payments/withdrawals/{id}/reject")
    @Operation(
        operationId = "rejectWithdrawal",
        summary = "Từ chối lệnh rút tiền của Shop",
        description = "Chuyển lệnh rút tiền từ REQUESTED sang REJECTED và hoàn trả lại số dư khả dụng cho Shop."
    )
    @ApiResponse(responseCode = "200", description = "Lệnh rút tiền đã bị từ chối")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy lệnh rút tiền")
    @ApiResponse(responseCode = "409", description = "Lệnh rút tiền không ở trạng thái REQUESTED")
    @SecurityRequirement(name = "bearerAuth")
    public AdminWithdrawalResponse rejectWithdrawal(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID lệnh rút tiền")
        @PathVariable UUID id
    ) {
        return revenue.rejectWithdrawal(adminIdOf(jwt), id);
    }

    @GetMapping("/payments/transactions")
    @Operation(
        operationId = "listPaymentTransactions",
        summary = "Danh sách giao dịch thanh toán VietQR và đối soát hoàn tiền",
        description = "Phân trang, lọc theo trạng thái giao dịch, trạng thái hoàn tiền "
            + "và tìm kiếm theo mã giao dịch hoặc mã đơn hàng."
    )
    @ApiResponse(responseCode = "200", description = "Trang danh sách giao dịch thanh toán")
    @ApiResponse(responseCode = "400", description = "Tham số lọc không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<PaymentTransactionResponse> listPaymentTransactions(
        @Parameter(description = "Lọc theo trạng thái giao dịch (PENDING, SUCCESS, UNDERPAID, FAILED, EXPIRED)")
        @RequestParam(required = false) @Nullable PaymentTransactionStatus status,
        @Parameter(description = "Lọc theo trạng thái hoàn tiền (NONE, PENDING, REFUNDED)")
        @RequestParam(required = false) @Nullable RefundStatus refundStatus,
        @Parameter(description = "Tìm theo mã giao dịch (txnRef), mã ngân hàng hoặc mã đơn hàng")
        @RequestParam(required = false) @Nullable String q,
        @Parameter(description = "Số trang (bắt đầu từ 0)")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số phần tử mỗi trang")
        @RequestParam(defaultValue = "20") int size
    ) {
        return paymentFlow.searchTransactionsForAdmin(status, refundStatus, q, page, size);
    }

    @PatchMapping("/payments/transactions/{id}/refunded")
    @Operation(
        operationId = "markTransactionRefunded",
        summary = "Xác nhận đã hoàn tiền cho giao dịch",
        description = "Chuyển trạng thái hoàn tiền của giao dịch từ PENDING sang REFUNDED, "
            + "đồng thời cập nhật trạng thái thanh toán của các đơn liên quan sang REFUNDED."
    )
    @ApiResponse(responseCode = "200", description = "Giao dịch đã được đánh dấu hoàn tiền")
    @ApiResponse(responseCode = "400", description = "Ghi chú đối soát không hợp lệ (5-500 ký tự)")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy giao dịch")
    @ApiResponse(responseCode = "409", description = "Giao dịch không ở trạng thái chờ hoàn tiền (PENDING)")
    @SecurityRequirement(name = "bearerAuth")
    public PaymentTransactionResponse markTransactionRefunded(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID giao dịch thanh toán")
        @PathVariable UUID id,
        @Valid @RequestBody MarkRefundedRequest request
    ) {
        return paymentFlow.markTransactionRefunded(adminIdOf(jwt), id, request.note());
    }

    @GetMapping("/payments/refund-requests")
    @Operation(
        operationId = "listRefundRequests",
        summary = "Danh sách yêu cầu hoàn tiền cho người mua",
        description = "Phân trang, lọc theo trạng thái, nguồn hoàn tiền và tìm kiếm theo mã đơn/giao dịch."
    )
    @ApiResponse(responseCode = "200", description = "Trang danh sách yêu cầu hoàn tiền")
    @ApiResponse(responseCode = "400", description = "Tham số lọc không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<RefundRequestResponse> listRefundRequests(
        @Parameter(description = "Lọc theo trạng thái yêu cầu hoàn tiền")
        @RequestParam(required = false) @Nullable RefundRequestStatus status,
        @Parameter(description = "Lọc theo nguồn phát sinh hoàn tiền")
        @RequestParam(required = false) @Nullable RefundSourceType sourceType,
        @Parameter(description = "Tìm kiếm theo email, mã đơn hàng hoặc mã giao dịch")
        @RequestParam(required = false) @Nullable String q,
        @Parameter(description = "Số trang (bắt đầu từ 0)")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số phần tử mỗi trang")
        @RequestParam(defaultValue = "20") int size
    ) {
        return refundRequests.searchForAdmin(status, sourceType, q, page, size);
    }

    @PatchMapping("/payments/refund-requests/{id}/approve")
    @Operation(
        operationId = "approveRefundRequest",
        summary = "Duyệt hoàn tiền vào ví người mua",
        description = "Cộng tiền vào ví người mua và đánh dấu yêu cầu hoàn tiền đã hoàn tất."
    )
    @ApiResponse(responseCode = "200", description = "Yêu cầu hoàn tiền đã được duyệt")
    @ApiResponse(responseCode = "400", description = "Ghi chú không hợp lệ (5-500 ký tự)")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy yêu cầu hoàn tiền")
    @ApiResponse(responseCode = "409", description = "Yêu cầu hoàn tiền không ở trạng thái PENDING")
    @SecurityRequirement(name = "bearerAuth")
    public RefundRequestResponse approveRefundRequest(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID yêu cầu hoàn tiền")
        @PathVariable UUID id,
        @Valid @RequestBody AdminRefundNoteRequest request
    ) {
        return refundRequests.approveToWallet(adminIdOf(jwt), id, request.note());
    }

    @PatchMapping("/payments/refund-requests/{id}/reject")
    @Operation(
        operationId = "rejectRefundRequest",
        summary = "Từ chối yêu cầu hoàn tiền",
        description = "Từ chối yêu cầu hoàn tiền đang chờ và giải phóng số tiền hoàn chờ trên giao dịch."
    )
    @ApiResponse(responseCode = "200", description = "Yêu cầu hoàn tiền đã bị từ chối")
    @ApiResponse(responseCode = "400", description = "Lý do từ chối không hợp lệ (5-500 ký tự)")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy yêu cầu hoàn tiền")
    @ApiResponse(responseCode = "409", description = "Yêu cầu hoàn tiền không ở trạng thái PENDING")
    @SecurityRequirement(name = "bearerAuth")
    public RefundRequestResponse rejectRefundRequest(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID yêu cầu hoàn tiền")
        @PathVariable UUID id,
        @Valid @RequestBody AdminRejectReasonRequest request
    ) {
        return refundRequests.reject(adminIdOf(jwt), id, request.reason());
    }

    @GetMapping("/payments/buyer-withdrawals")
    @Operation(
        operationId = "listAdminBuyerWithdrawals",
        summary = "Danh sách yêu cầu rút tiền ví người mua",
        description = "Phân trang, lọc theo trạng thái và tìm kiếm yêu cầu rút tiền của người mua."
    )
    @ApiResponse(responseCode = "200", description = "Trang danh sách lệnh rút tiền của người mua")
    @ApiResponse(responseCode = "400", description = "Tham số lọc không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<AdminBuyerWithdrawalResponse> listAdminBuyerWithdrawals(
        @Parameter(description = "Lọc theo trạng thái lệnh rút")
        @RequestParam(required = false) @Nullable BuyerWithdrawalStatus status,
        @Parameter(description = "Tìm kiếm theo email, tên người mua hoặc số tài khoản")
        @RequestParam(required = false) @Nullable String q,
        @Parameter(description = "Số trang (bắt đầu từ 0)")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số phần tử mỗi trang")
        @RequestParam(defaultValue = "20") int size
    ) {
        return buyerWallets.listAdminWithdrawals(status, q, page, size);
    }

    @PatchMapping("/payments/buyer-withdrawals/{id}/approve")
    @Operation(
        operationId = "approveBuyerWithdrawal",
        summary = "Duyệt lệnh rút tiền ví người mua",
        description = "Xác nhận đã chuyển khoản và chuyển lệnh rút tiền của người mua sang COMPLETED."
    )
    @ApiResponse(responseCode = "200", description = "Lệnh rút tiền đã được duyệt")
    @ApiResponse(responseCode = "400", description = "Ghi chú không hợp lệ (5-500 ký tự)")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy lệnh rút tiền")
    @ApiResponse(responseCode = "409", description = "Lệnh rút tiền không ở trạng thái REQUESTED")
    @SecurityRequirement(name = "bearerAuth")
    public AdminBuyerWithdrawalResponse approveBuyerWithdrawal(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID lệnh rút tiền")
        @PathVariable UUID id,
        @Valid @RequestBody AdminRefundNoteRequest request
    ) {
        return buyerWallets.approveWithdrawal(adminIdOf(jwt), id, request.note());
    }

    @PatchMapping("/payments/buyer-withdrawals/{id}/reject")
    @Operation(
        operationId = "rejectBuyerWithdrawal",
        summary = "Từ chối lệnh rút tiền ví người mua",
        description = "Từ chối lệnh rút tiền và hoàn trả lại số dư khả dụng vào ví người mua."
    )
    @ApiResponse(responseCode = "200", description = "Lệnh rút tiền đã bị từ chối")
    @ApiResponse(responseCode = "400", description = "Lý do từ chối không hợp lệ (5-500 ký tự)")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Không phải admin")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy lệnh rút tiền")
    @ApiResponse(responseCode = "409", description = "Lệnh rút tiền không ở trạng thái REQUESTED")
    @SecurityRequirement(name = "bearerAuth")
    public AdminBuyerWithdrawalResponse rejectBuyerWithdrawal(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID lệnh rút tiền")
        @PathVariable UUID id,
        @Valid @RequestBody AdminRejectReasonRequest request
    ) {
        return buyerWallets.rejectWithdrawal(adminIdOf(jwt), id, request.reason());
    }

    private static UUID adminIdOf(Jwt jwt) {
        var subject = Objects.requireNonNull(jwt.getSubject());
        return UUID.fromString(subject);
    }
}
