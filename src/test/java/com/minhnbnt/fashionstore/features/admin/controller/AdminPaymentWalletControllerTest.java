package com.minhnbnt.fashionstore.features.admin.controller;

import com.minhnbnt.fashionstore.config.SecurityConfig;
import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.wallet.AdminBuyerWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.wallet.RefundRequestResponse;
import com.minhnbnt.fashionstore.features.order.RevenueService;
import com.minhnbnt.fashionstore.features.payment.BuyerWalletService;
import com.minhnbnt.fashionstore.features.payment.PaymentFlowService;
import com.minhnbnt.fashionstore.features.payment.PaymentGatewayService;
import com.minhnbnt.fashionstore.features.payment.RefundRequestService;
import com.minhnbnt.fashionstore.model.BuyerWithdrawalStatus;
import com.minhnbnt.fashionstore.model.RefundRequestStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AdminPaymentController.class)
@Import(SecurityConfig.class)
class AdminPaymentWalletControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private PaymentGatewayService gateways;

    @MockitoBean
    private RevenueService revenue;

    @MockitoBean
    private PaymentFlowService paymentFlow;

    @MockitoBean
    private BuyerWalletService buyerWallets;

    @MockitoBean
    private RefundRequestService refundRequests;

    private static RequestPostProcessor admin(UUID adminId) {
        return jwt()
            .jwt(builder -> builder.subject(adminId.toString()))
            .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private static RequestPostProcessor customer() {
        return jwt()
            .jwt(builder -> builder.subject(UUID.randomUUID().toString()))
            .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    @Test
    void customerIsForbiddenFromAdminRefundAndBuyerWithdrawalQueues() throws Exception {
        mockMvc.perform(get("/api/admin/payments/refund-requests").with(customer()))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/payments/buyer-withdrawals").with(customer()))
            .andExpect(status().isForbidden());
    }

    @Test
    void approveAndRejectValidateNoteAndReasonLength() throws Exception {
        var adminId = UUID.randomUUID();
        var id = UUID.randomUUID();

        mockMvc.perform(patch("/api/admin/payments/refund-requests/{id}/approve", id)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "note": "abc"
                    }
                    """))
            .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/admin/payments/refund-requests/{id}/reject", id)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "reason": "no"
                    }
                    """))
            .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/admin/payments/buyer-withdrawals/{id}/approve", id)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "note": "abc"
                    }
                    """))
            .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/admin/payments/buyer-withdrawals/{id}/reject", id)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "reason": "no"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void listApproveAndRejectRefundRequestsDelegateToService() throws Exception {
        var adminId = UUID.randomUUID();
        var refundId = UUID.randomUUID();
        var buyerId = UUID.randomUUID();
        var orderId = UUID.randomUUID();

        var pending = new RefundRequestResponse(
            refundId,
            buyerId,
            "buyer@t.local",
            "Nguyen Van A",
            "ORDER_CANCEL",
            orderId,
            "ORD-100",
            null,
            null,
            null,
            150_000L,
            "Hủy đơn sau khi thanh toán",
            "PENDING",
            null,
            null,
            NOW,
            null
        );
        var credited = new RefundRequestResponse(
            refundId,
            buyerId,
            "buyer@t.local",
            "Nguyen Van A",
            "ORDER_CANCEL",
            orderId,
            "ORD-100",
            null,
            null,
            null,
            150_000L,
            "Hủy đơn sau khi thanh toán",
            "CREDITED_TO_WALLET",
            "Đã đối soát và cộng ví",
            null,
            NOW,
            NOW
        );
        var rejected = new RefundRequestResponse(
            refundId,
            buyerId,
            "buyer@t.local",
            "Nguyen Van A",
            "ORDER_CANCEL",
            orderId,
            "ORD-100",
            null,
            null,
            null,
            150_000L,
            "Hủy đơn sau khi thanh toán",
            "REJECTED",
            null,
            "Không hợp lệ theo đối soát",
            NOW,
            NOW
        );

        when(refundRequests.searchForAdmin(
            RefundRequestStatus.PENDING,
            RefundSourceType.ORDER_CANCEL,
            "ORD-100",
            0,
            20
        )).thenReturn(new PageResponse<>(List.of(pending), 1L, 0, 20));
        when(refundRequests.approveToWallet(adminId, refundId, "Đã đối soát và cộng ví"))
            .thenReturn(credited);
        when(refundRequests.reject(adminId, refundId, "Không hợp lệ theo đối soát"))
            .thenReturn(rejected);

        mockMvc.perform(get("/api/admin/payments/refund-requests")
                .param("status", "PENDING")
                .param("sourceType", "ORDER_CANCEL")
                .param("q", "ORD-100")
                .param("page", "0")
                .param("size", "20")
                .with(admin(adminId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(refundId.toString()))
            .andExpect(jsonPath("$.items[0].status").value("PENDING"));

        mockMvc.perform(patch("/api/admin/payments/refund-requests/{id}/approve", refundId)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "note": "Đã đối soát và cộng ví"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CREDITED_TO_WALLET"))
            .andExpect(jsonPath("$.adminNote").value("Đã đối soát và cộng ví"));

        mockMvc.perform(patch("/api/admin/payments/refund-requests/{id}/reject", refundId)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "reason": "Không hợp lệ theo đối soát"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.rejectReason").value("Không hợp lệ theo đối soát"));
    }

    @Test
    void listApproveAndRejectBuyerWithdrawalsDelegateToService() throws Exception {
        var adminId = UUID.randomUUID();
        var withdrawalId = UUID.randomUUID();
        var buyerId = UUID.randomUUID();

        var requested = new AdminBuyerWithdrawalResponse(
            withdrawalId,
            buyerId,
            "buyer@t.local",
            "Nguyen Van A",
            "ACTIVE",
            120_000L,
            "970436",
            "VCB",
            "Vietcombank",
            "0011001234567",
            "NGUYEN VAN A",
            "REQUESTED",
            null,
            null,
            NOW,
            null
        );
        var completed = new AdminBuyerWithdrawalResponse(
            withdrawalId,
            buyerId,
            "buyer@t.local",
            "Nguyen Van A",
            "ACTIVE",
            120_000L,
            "970436",
            "VCB",
            "Vietcombank",
            "0011001234567",
            "NGUYEN VAN A",
            "COMPLETED",
            "Đã chuyển khoản hoàn tất",
            null,
            NOW,
            NOW
        );
        var rejected = new AdminBuyerWithdrawalResponse(
            withdrawalId,
            buyerId,
            "buyer@t.local",
            "Nguyen Van A",
            "ACTIVE",
            120_000L,
            "970436",
            "VCB",
            "Vietcombank",
            "0011001234567",
            "NGUYEN VAN A",
            "REJECTED",
            null,
            "Sai thông tin thụ hưởng",
            NOW,
            NOW
        );

        when(buyerWallets.listAdminWithdrawals(BuyerWithdrawalStatus.REQUESTED, "buyer@t.local", 0, 20))
            .thenReturn(new PageResponse<>(List.of(requested), 1L, 0, 20));
        when(buyerWallets.approveWithdrawal(adminId, withdrawalId, "Đã chuyển khoản hoàn tất"))
            .thenReturn(completed);
        when(buyerWallets.rejectWithdrawal(adminId, withdrawalId, "Sai thông tin thụ hưởng"))
            .thenReturn(rejected);

        mockMvc.perform(get("/api/admin/payments/buyer-withdrawals")
                .param("status", "REQUESTED")
                .param("q", "buyer@t.local")
                .param("page", "0")
                .param("size", "20")
                .with(admin(adminId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(withdrawalId.toString()))
            .andExpect(jsonPath("$.items[0].status").value("REQUESTED"));

        mockMvc.perform(patch("/api/admin/payments/buyer-withdrawals/{id}/approve", withdrawalId)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "note": "Đã chuyển khoản hoàn tất"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.adminNote").value("Đã chuyển khoản hoàn tất"));

        mockMvc.perform(patch("/api/admin/payments/buyer-withdrawals/{id}/reject", withdrawalId)
                .with(admin(adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "reason": "Sai thông tin thụ hưởng"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.rejectReason").value("Sai thông tin thụ hưởng"));
    }
}
