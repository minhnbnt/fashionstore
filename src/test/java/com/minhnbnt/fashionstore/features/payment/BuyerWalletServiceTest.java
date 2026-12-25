package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.wallet.CreateBuyerWithdrawalRequest;
import com.minhnbnt.fashionstore.dto.wallet.UpdateWalletBankAccountRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.notification.NotificationRepository;
import com.minhnbnt.fashionstore.features.settings.ConfigAuditService;
import com.minhnbnt.fashionstore.model.ConfigAuditEntity;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.WalletTransactionType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=BuyerWalletServiceTest")
class BuyerWalletServiceTest {

    private static final String VCB_BIN = "970436";
    private static final String MB_BIN = "970422";

    @Autowired
    private BuyerWalletService buyerWalletService;

    @Autowired
    private RefundRequestService refundRequestService;

    @Autowired
    private UserService users;

    @Autowired
    private ConfigAuditService configAudit;

    @Autowired
    private NotificationRepository notifications;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "Buyer " + id));
        return id;
    }

    private void creditBalance(UUID buyerId, long amount) {
        var inserted = buyerWalletService.creditRefundInTx(
            buyerId,
            WalletTransactionType.REFUND_ORDER_CANCEL,
            amount,
            UUID.randomUUID(),
            "test:credit:" + UUID.randomUUID(),
            "Test seed credit",
            buyerId
        );
        assertThat(inserted).isTrue();
    }

    @Test
    void updateBankAccountRequiresValidNapasLookup() {
        var buyerId = mirroredUser();

        assertThatThrownBy(() -> buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0000000000")
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var updated = buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0011001234567")
        );

        assertThat(updated.bankBin()).isEqualTo(VCB_BIN);
        assertThat(updated.bankCode()).isEqualTo("VCB");
        assertThat(updated.bankAccount()).isEqualTo("0011001234567");
        assertThat(updated.bankHolder()).isEqualTo("NGUYEN VAN A");
        assertThat(updated.bankVerifiedAt()).isNotNull();
    }

    @Test
    void createWithdrawalValidatesBankMinAmountAndSnapshotsBankInfo() {
        var buyerId = mirroredUser();
        creditBalance(buyerId, 200_000L);

        assertThatThrownBy(() -> buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(50_000L, null, null)
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0011001234567")
        );

        assertThatThrownBy(() -> buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(49_999L, null, null)
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var withdrawal = buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(50_000L, null, null)
        );
        assertThat(withdrawal.status()).isEqualTo("REQUESTED");
        assertThat(withdrawal.bankBin()).isEqualTo(VCB_BIN);
        assertThat(withdrawal.bankAccount()).isEqualTo("0011001234567");
        assertThat(withdrawal.bankHolder()).isEqualTo("NGUYEN VAN A");
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(150_000L);

        // Changing wallet bank account must not mutate already-created withdrawal snapshot
        buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(MB_BIN, "0987654321000")
        );
        var reloaded = buyerWalletService.listWithdrawals(buyerId, 0, 10).items().getFirst();
        assertThat(reloaded.bankBin()).isEqualTo(VCB_BIN);
        assertThat(reloaded.bankAccount()).isEqualTo("0011001234567");
    }

    @Test
    void createWithdrawalSupportsInlineBankVerificationAndRejectsPartialPair() {
        var buyerId = mirroredUser();
        creditBalance(buyerId, 150_000L);

        assertThatThrownBy(() -> buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(50_000L, VCB_BIN, null)
        ))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var withdrawal = buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(60_000L, MB_BIN, "0123456789")
        );
        assertThat(withdrawal.bankBin()).isEqualTo(MB_BIN);
        assertThat(withdrawal.bankCode()).isEqualTo("MB");
        assertThat(withdrawal.bankAccount()).isEqualTo("0123456789");
        assertThat(withdrawal.bankHolder()).isEqualTo("NGUYEN VAN A");
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(90_000L);
    }

    @Test
    void parallelWithdrawalsAgainstLimitedBalanceAllowOnlyOne() throws Exception {
        var buyerId = mirroredUser();
        creditBalance(buyerId, 150_000L);
        buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0011001234567")
        );

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            Callable<String> attempt = () -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    buyerWalletService.createWithdrawal(
                        buyerId,
                        new CreateBuyerWithdrawalRequest(100_000L, null, null)
                    );
                    return "OK";
                } catch (ResponseStatusException ex) {
                    return "ERR:" + ex.getStatusCode().value();
                }
            };

            List<Future<String>> futures = List.of(executor.submit(attempt), executor.submit(attempt));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var results = List.of(
                futures.get(0).get(10, TimeUnit.SECONDS),
                futures.get(1).get(10, TimeUnit.SECONDS)
            );
            assertThat(results).containsExactlyInAnyOrder("OK", "ERR:400");
            assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(50_000L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancelWithdrawalByBuyerChecksOwnerStatusAndRestoresBalance() {
        var buyerId = mirroredUser();
        var otherBuyerId = mirroredUser();
        var adminId = mirroredUser();
        creditBalance(buyerId, 200_000L);
        buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0011001234567")
        );

        var w1 = buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(80_000L, null, null)
        );
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(120_000L);

        assertThatThrownBy(() -> buyerWalletService.cancelWithdrawalByBuyer(otherBuyerId, w1.id()))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        var cancelled = buyerWalletService.cancelWithdrawalByBuyer(buyerId, w1.id());
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(200_000L);

        var w2 = buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(70_000L, null, null)
        );
        buyerWalletService.approveWithdrawal(adminId, w2.id(), "Chuyển khoản thành công");

        assertThatThrownBy(() -> buyerWalletService.cancelWithdrawalByBuyer(buyerId, w2.id()))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void approveWithdrawalValidatesNoteAuditsAndNotifies() {
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        creditBalance(buyerId, 100_000L);
        buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0011001234567")
        );
        var w = buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(60_000L, null, null)
        );

        assertThatThrownBy(() -> buyerWalletService.approveWithdrawal(adminId, w.id(), "ok"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var approved = buyerWalletService.approveWithdrawal(adminId, w.id(), "Đã chuyển khoản Napas");
        assertThat(approved.status()).isEqualTo("COMPLETED");

        var auditPage = configAudit.page(ConfigAuditEntity.PAYMENT_TRANSACTION, 0, 50);
        assertThat(auditPage.items()).anySatisfy(a -> {
            assertThat(a.entityKey()).isEqualTo(w.id().toString());
            assertThat(a.action()).isEqualTo("BUYER_WITHDRAWAL_APPROVE");
        });

        var notifs = notifications.findPage(buyerId, 0, 10);
        assertThat(notifs).anySatisfy(n -> assertThat(n.type()).isEqualTo("WALLET_WITHDRAWAL_APPROVED"));
    }

    @Test
    void rejectWithdrawalValidatesReasonRestoresBalanceAuditsAndNotifies() {
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        creditBalance(buyerId, 100_000L);
        buyerWalletService.updateBankAccount(
            buyerId,
            new UpdateWalletBankAccountRequest(VCB_BIN, "0011001234567")
        );
        var w = buyerWalletService.createWithdrawal(
            buyerId,
            new CreateBuyerWithdrawalRequest(60_000L, null, null)
        );
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(40_000L);

        assertThatThrownBy(() -> buyerWalletService.rejectWithdrawal(adminId, w.id(), "no"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        var rejected = buyerWalletService.rejectWithdrawal(adminId, w.id(), "Sai thông tin tài khoản");
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(100_000L);

        var auditPage = configAudit.page(ConfigAuditEntity.PAYMENT_TRANSACTION, 0, 50);
        assertThat(auditPage.items()).anySatisfy(a -> {
            assertThat(a.entityKey()).isEqualTo(w.id().toString());
            assertThat(a.action()).isEqualTo("BUYER_WITHDRAWAL_REJECT");
        });

        var notifs = notifications.findPage(buyerId, 0, 10);
        assertThat(notifs).anySatisfy(n -> assertThat(n.type()).isEqualTo("WALLET_WITHDRAWAL_REJECTED"));
    }

    @Test
    void approveToWalletCreditsOnceAuditsAndNotifies() {
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var idempotencyKey = "test:rreq:" + UUID.randomUUID();
        var enqueued = refundRequestService.enqueue(
            buyerId,
            RefundSourceType.ORDER_CANCEL,
            null,
            null,
            null,
            120_000L,
            "Hủy đơn hoàn tiền test",
            idempotencyKey
        );
        assertThat(enqueued).isTrue();

        var req = refundRequestService.searchForAdmin(null, null, null, 0, 50).items().stream()
            .filter(r -> r.buyerId().equals(buyerId))
            .findFirst()
            .orElseThrow();

        var approved = refundRequestService.approveToWallet(adminId, req.id(), "Đối soát hợp lệ");
        assertThat(approved.status()).isEqualTo("CREDITED_TO_WALLET");
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(120_000L);

        var auditPage = configAudit.page(ConfigAuditEntity.PAYMENT_TRANSACTION, 0, 50);
        assertThat(auditPage.items()).anySatisfy(a -> {
            assertThat(a.entityKey()).isEqualTo(req.id().toString());
            assertThat(a.action()).isEqualTo("BUYER_REFUND_APPROVE");
        });

        var notifs = notifications.findPage(buyerId, 0, 10);
        assertThat(notifs).anySatisfy(n -> assertThat(n.type()).isEqualTo("WALLET_REFUNDED"));

        assertThatThrownBy(() -> refundRequestService.approveToWallet(adminId, req.id(), "Gọi lặp lại"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(buyerWalletService.getWallet(buyerId).balance()).isEqualTo(120_000L);
    }
}
