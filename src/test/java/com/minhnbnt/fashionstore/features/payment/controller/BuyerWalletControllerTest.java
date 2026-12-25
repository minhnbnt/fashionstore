package com.minhnbnt.fashionstore.features.payment.controller;

import com.minhnbnt.fashionstore.config.SecurityConfig;
import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.wallet.BuyerWalletResponse;
import com.minhnbnt.fashionstore.dto.wallet.BuyerWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.wallet.CreateBuyerWithdrawalRequest;
import com.minhnbnt.fashionstore.dto.wallet.WalletTransactionResponse;
import com.minhnbnt.fashionstore.features.identity.AccountProvisioner;
import com.minhnbnt.fashionstore.features.payment.BuyerWalletService;
import com.minhnbnt.fashionstore.model.AccountStatus;
import com.minhnbnt.fashionstore.model.WalletTransactionType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(BuyerWalletController.class)
@Import(SecurityConfig.class)
class BuyerWalletControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private AccountProvisioner provisioner;

    @MockitoBean
    private BuyerWalletService buyerWallets;

    private static RequestPostProcessor buyer(UUID buyerId) {
        return jwt().jwt(builder -> builder.subject(buyerId.toString()));
    }

    private void accountIs(UUID buyerId, AccountStatus status) {
        when(provisioner.ensureAccount(eq(buyerId), any(), any(), any())).thenReturn(status);
    }

    private static BuyerWalletResponse sampleWallet() {
        return new BuyerWalletResponse(
            200_000L,
            50_000L,
            250_000L,
            50_000L,
            "970436",
            "VCB",
            "Vietcombank",
            "0011001234567",
            "NGUYEN VAN A",
            NOW
        );
    }

    private static BuyerWithdrawalResponse sampleWithdrawal(UUID withdrawalId, String status) {
        return new BuyerWithdrawalResponse(
            withdrawalId,
            100_000L,
            "970436",
            "VCB",
            "Vietcombank",
            "0011001234567",
            "NGUYEN VAN A",
            status,
            null,
            null,
            NOW,
            "CANCELLED".equals(status) ? NOW : null
        );
    }

    @Test
    void getMyWalletRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/wallet"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void getMyWalletReturnsWalletForAuthenticatedBuyer() throws Exception {
        var buyerId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.ACTIVE);
        when(buyerWallets.getWallet(buyerId)).thenReturn(sampleWallet());

        mockMvc.perform(get("/api/wallet").with(buyer(buyerId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.balance").value(200_000))
            .andExpect(jsonPath("$.pendingWithdrawalAmount").value(50_000))
            .andExpect(jsonPath("$.minWithdrawAmount").value(50_000))
            .andExpect(jsonPath("$.bankBin").value("970436"));
    }

    @Test
    void createWithdrawalBelowMinimumReturnsBadRequest() throws Exception {
        var buyerId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.ACTIVE);

        mockMvc.perform(post("/api/wallet/withdrawals")
                .with(buyer(buyerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "amount": 49999
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void createWithdrawalReturnsCreated() throws Exception {
        var buyerId = UUID.randomUUID();
        var withdrawalId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.ACTIVE);
        when(buyerWallets.createWithdrawal(eq(buyerId), any(CreateBuyerWithdrawalRequest.class)))
            .thenReturn(sampleWithdrawal(withdrawalId, "REQUESTED"));

        mockMvc.perform(post("/api/wallet/withdrawals")
                .with(buyer(buyerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "amount": 100000
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(withdrawalId.toString()))
            .andExpect(jsonPath("$.status").value("REQUESTED"));
    }

    @Test
    void updateBankAccountWithInvalidBinReturnsBadRequest() throws Exception {
        var buyerId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.ACTIVE);

        mockMvc.perform(put("/api/wallet/bank-account")
                .with(buyer(buyerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "bankBin": "1234",
                      "bankAccount": "0011001234567"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void cancelWithdrawalReturnsOk() throws Exception {
        var buyerId = UUID.randomUUID();
        var withdrawalId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.ACTIVE);
        when(buyerWallets.cancelWithdrawalByBuyer(buyerId, withdrawalId))
            .thenReturn(sampleWithdrawal(withdrawalId, "CANCELLED"));

        mockMvc.perform(post("/api/wallet/withdrawals/{id}/cancel", withdrawalId)
                .with(buyer(buyerId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(withdrawalId.toString()))
            .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void lockedAccountCanReadWalletTransactionsAndWithdrawals() throws Exception {
        var buyerId = UUID.randomUUID();
        var txId = UUID.randomUUID();
        var refId = UUID.randomUUID();
        var withdrawalId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.LOCKED);

        when(buyerWallets.getWallet(buyerId)).thenReturn(sampleWallet());
        when(buyerWallets.listTransactions(buyerId, WalletTransactionType.REFUND_ORDER_CANCEL, 0, 20))
            .thenReturn(new PageResponse<>(
                List.of(new WalletTransactionResponse(
                    txId,
                    "REFUND_ORDER_CANCEL",
                    100_000L,
                    200_000L,
                    "REFUND_REQUEST",
                    refId,
                    "Hoàn tiền hủy đơn",
                    NOW
                )),
                1L,
                0,
                20
            ));
        when(buyerWallets.listWithdrawals(buyerId, 0, 20))
            .thenReturn(new PageResponse<>(List.of(sampleWithdrawal(withdrawalId, "REQUESTED")), 1L, 0, 20));

        mockMvc.perform(get("/api/wallet").with(buyer(buyerId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.balance").value(200_000));

        mockMvc.perform(get("/api/wallet/transactions")
                .param("type", "REFUND_ORDER_CANCEL")
                .param("page", "0")
                .param("size", "20")
                .with(buyer(buyerId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(txId.toString()));

        mockMvc.perform(get("/api/wallet/withdrawals")
                .param("page", "0")
                .param("size", "20")
                .with(buyer(buyerId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(withdrawalId.toString()));
    }

    @Test
    void lockedAccountIsBlockedFromAllWalletMutations() throws Exception {
        var buyerId = UUID.randomUUID();
        var withdrawalId = UUID.randomUUID();
        accountIs(buyerId, AccountStatus.LOCKED);

        mockMvc.perform(post("/api/wallet/withdrawals")
                .with(buyer(buyerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "amount": 100000
                    }
                    """))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        mockMvc.perform(put("/api/wallet/bank-account")
                .with(buyer(buyerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "bankBin": "970436",
                      "bankAccount": "0011001234567"
                    }
                    """))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        mockMvc.perform(post("/api/wallet/withdrawals/{id}/cancel", withdrawalId)
                .with(buyer(buyerId)))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
    }
}
