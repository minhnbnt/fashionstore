package com.minhnbnt.fashionstore.features.payment.controller;

import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.wallet.BuyerWalletResponse;
import com.minhnbnt.fashionstore.dto.wallet.BuyerWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.wallet.CreateBuyerWithdrawalRequest;
import com.minhnbnt.fashionstore.dto.wallet.UpdateWalletBankAccountRequest;
import com.minhnbnt.fashionstore.dto.wallet.WalletTransactionResponse;
import com.minhnbnt.fashionstore.features.payment.BuyerWalletService;
import com.minhnbnt.fashionstore.model.WalletTransactionType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/wallet")
@RequiredArgsConstructor
@Tag(
    name = "Buyer Wallet",
    description = "Ví hoàn tiền của người mua: xem số dư, quản lý tài khoản ngân hàng, "
        + "lịch sử biến động và yêu cầu rút tiền."
)
public class BuyerWalletController {

    private final BuyerWalletService buyerWallets;

    @GetMapping
    @Operation(
        operationId = "getMyWallet",
        summary = "Xem thông tin ví của tôi",
        description = "Trả về số dư khả dụng, số tiền đang chờ rút, tổng tiền đã hoàn "
            + "và tài khoản ngân hàng đã xác minh."
    )
    @ApiResponse(responseCode = "200", description = "Thông tin ví người mua")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @SecurityRequirement(name = "bearerAuth")
    public BuyerWalletResponse getMyWallet(@AuthenticationPrincipal Jwt jwt) {
        return buyerWallets.getWallet(buyerIdOf(jwt));
    }

    @PutMapping("/bank-account")
    @Operation(
        operationId = "updateWalletBankAccount",
        summary = "Cập nhật tài khoản ngân hàng nhận tiền",
        description = "Xác minh và lưu tài khoản ngân hàng mặc định dùng cho các yêu cầu rút tiền."
    )
    @ApiResponse(responseCode = "200", description = "Thông tin ví sau khi cập nhật ngân hàng")
    @ApiResponse(responseCode = "400", description = "Mã BIN hoặc số tài khoản không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Tài khoản đang bị khóa")
    @SecurityRequirement(name = "bearerAuth")
    public BuyerWalletResponse updateWalletBankAccount(
        @AuthenticationPrincipal Jwt jwt,
        @Valid @RequestBody UpdateWalletBankAccountRequest request
    ) {
        return buyerWallets.updateBankAccount(buyerIdOf(jwt), request);
    }

    @GetMapping("/transactions")
    @Operation(
        operationId = "listWalletTransactions",
        summary = "Lịch sử giao dịch ví",
        description = "Phân trang và lọc biến động sổ cái ví người mua theo loại giao dịch."
    )
    @ApiResponse(responseCode = "200", description = "Trang danh sách biến động ví")
    @ApiResponse(responseCode = "400", description = "Loại giao dịch không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<WalletTransactionResponse> listWalletTransactions(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "Lọc theo loại giao dịch ví")
        @RequestParam(required = false) @Nullable WalletTransactionType type,
        @Parameter(description = "Số trang (bắt đầu từ 0)")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số phần tử mỗi trang")
        @RequestParam(defaultValue = "20") int size
    ) {
        return buyerWallets.listTransactions(buyerIdOf(jwt), type, page, size);
    }

    @GetMapping("/withdrawals")
    @Operation(
        operationId = "listBuyerWithdrawals",
        summary = "Danh sách yêu cầu rút tiền của tôi",
        description = "Phân trang danh sách các lệnh rút tiền từ ví của người mua hiện tại."
    )
    @ApiResponse(responseCode = "200", description = "Trang danh sách lệnh rút tiền")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @SecurityRequirement(name = "bearerAuth")
    public PageResponse<BuyerWithdrawalResponse> listBuyerWithdrawals(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "Số trang (bắt đầu từ 0)")
        @RequestParam(defaultValue = "0") int page,
        @Parameter(description = "Số phần tử mỗi trang")
        @RequestParam(defaultValue = "20") int size
    ) {
        return buyerWallets.listWithdrawals(buyerIdOf(jwt), page, size);
    }

    @PostMapping("/withdrawals")
    @Operation(
        operationId = "createBuyerWithdrawal",
        summary = "Tạo yêu cầu rút tiền từ ví",
        description = "Tạm giữ số dư trong ví và tạo lệnh rút tiền về tài khoản ngân hàng đã lưu hoặc chỉ định."
    )
    @ApiResponse(responseCode = "201", description = "Yêu cầu rút tiền đã được tạo")
    @ApiResponse(responseCode = "400", description = "Số tiền, số dư hoặc thông tin ngân hàng không hợp lệ")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Tài khoản đang bị khóa")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<BuyerWithdrawalResponse> createBuyerWithdrawal(
        @AuthenticationPrincipal Jwt jwt,
        @Valid @RequestBody CreateBuyerWithdrawalRequest request
    ) {
        var created = buyerWallets.createWithdrawal(buyerIdOf(jwt), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/withdrawals/{id}/cancel")
    @Operation(
        operationId = "cancelBuyerWithdrawal",
        summary = "Hủy yêu cầu rút tiền",
        description = "Hủy lệnh rút tiền đang ở trạng thái REQUESTED và hoàn trả lại số dư khả dụng."
    )
    @ApiResponse(responseCode = "200", description = "Yêu cầu rút tiền đã được hủy")
    @ApiResponse(responseCode = "401", description = "Thiếu hoặc sai JWT")
    @ApiResponse(responseCode = "403", description = "Tài khoản đang bị khóa")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy yêu cầu rút tiền")
    @ApiResponse(responseCode = "409", description = "Yêu cầu rút tiền không ở trạng thái REQUESTED")
    @SecurityRequirement(name = "bearerAuth")
    public BuyerWithdrawalResponse cancelBuyerWithdrawal(
        @AuthenticationPrincipal Jwt jwt,
        @Parameter(description = "ID yêu cầu rút tiền")
        @PathVariable UUID id
    ) {
        return buyerWallets.cancelWithdrawalByBuyer(buyerIdOf(jwt), id);
    }

    private static UUID buyerIdOf(Jwt jwt) {
        var subject = Objects.requireNonNull(jwt.getSubject());
        return UUID.fromString(subject);
    }
}
