package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.order.repository.OrderRepository;
import com.minhnbnt.fashionstore.features.payment.repository.BuyerWalletRepository;
import com.minhnbnt.fashionstore.features.payment.repository.BuyerWalletTransactionRepository;
import com.minhnbnt.fashionstore.features.payment.repository.BuyerWithdrawalRepository;
import com.minhnbnt.fashionstore.features.payment.repository.PaymentTransactionRepository;
import com.minhnbnt.fashionstore.features.payment.repository.RefundRequestRepository;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.BuyerWalletTransaction;
import com.minhnbnt.fashionstore.model.BuyerWithdrawal;
import com.minhnbnt.fashionstore.model.BuyerWithdrawalStatus;
import com.minhnbnt.fashionstore.model.Order;
import com.minhnbnt.fashionstore.model.PaymentTransaction;
import com.minhnbnt.fashionstore.model.RefundRequest;
import com.minhnbnt.fashionstore.model.RefundRequestStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.WalletTransactionType;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=BuyerWalletRepositoryTest")
class BuyerWalletRepositoryTest {

    @Autowired
    private BuyerWalletRepository wallets;

    @Autowired
    private BuyerWalletTransactionRepository walletTxs;

    @Autowired
    private RefundRequestRepository refundRequests;

    @Autowired
    private BuyerWithdrawalRepository withdrawals;

    @Autowired
    private PaymentTransactionRepository paymentTxs;

    @Autowired
    private OrderRepository orders;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private UploadRepository uploads;

    private UUID mirroredUser(String emailPrefix, String displayName) {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest(emailPrefix + "-" + id + "@t.local", displayName));
        return id;
    }

    private UUID approvedShop(String suffix) {
        var adminId = mirroredUser("admin", "Admin");
        var ownerId = mirroredUser("owner", "Owner");
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + suffix, "shop-" + suffix));
        shops.approve(adminId, shop.id());
        return shop.id();
    }

    private PaymentTransaction createPaymentTx(UUID buyerId, String txnRef, long amount) {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return paymentTxs.save(PaymentTransaction.create(
            buyerId,
            txnRef,
            amount,
            "970422",
            "MB",
            "0123456789",
            "FASHION STORE",
            "https://img.vietqr.io/test/" + txnRef,
            now.plus(15, ChronoUnit.MINUTES)
        ));
    }

    @Test
    @Transactional
    void ensureExistsTwiceIsSafeAndFindLockedReturnsWallet() {
        var buyerId = mirroredUser("wallet-ensure", "Wallet Buyer");

        wallets.ensureExists(buyerId);
        wallets.ensureExists(buyerId);

        var locked = wallets.findLockedByBuyerId(buyerId);
        assertThat(locked).isPresent();
        assertThat(locked.get().getBuyerId()).isEqualTo(buyerId);
        assertThat(locked.get().getBalance()).isZero();
        assertThat(locked.get().isNew()).isFalse();

        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var wallet = locked.get();
        wallet.credit(120_000L, now);
        wallet.updateVerifiedBankAccount("970422", "MB", "MB Bank", "0900123456", "NGUYEN VAN A", now);
        wallets.save(wallet);

        var reloaded = wallets.findByBuyerId(buyerId).orElseThrow();
        assertThat(reloaded.getBalance()).isEqualTo(120_000L);
        assertThat(reloaded.hasVerifiedBankAccount()).isTrue();
        assertThat(reloaded.getBankAccount()).isEqualTo("0900123456");
    }

    @Test
    @Transactional
    void tryInsertDuplicateIdempotencyKeyReturnsFalse() {
        var buyerId = mirroredUser("wallet-idem", "Idem Buyer");
        wallets.ensureExists(buyerId);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var key = "bwt:dup:" + UUID.randomUUID();
        var refId = UUID.randomUUID();

        var first = BuyerWalletTransaction.create(
            buyerId,
            WalletTransactionType.REFUND_ORDER_CANCEL,
            50_000L,
            50_000L,
            "REFUND_REQUEST",
            refId,
            key,
            "First refund",
            null,
            now
        );
        var second = BuyerWalletTransaction.create(
            buyerId,
            WalletTransactionType.REFUND_ORDER_CANCEL,
            50_000L,
            100_000L,
            "REFUND_REQUEST",
            refId,
            key,
            "Duplicate refund",
            null,
            now.plusSeconds(1)
        );

        assertThat(walletTxs.tryInsert(first)).isTrue();
        assertThat(first.isNew()).isFalse();
        assertThat(walletTxs.tryInsert(second)).isFalse();
        assertThat(walletTxs.countByBuyer(buyerId, null)).isEqualTo(1L);
    }

    @Test
    @Transactional
    void sumTotalRefundedSumsOnlyRefundTypes() {
        var buyerId = mirroredUser("wallet-sum", "Sum Buyer");
        wallets.ensureExists(buyerId);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);

        var entries = new BuyerWalletTransaction[] {
            BuyerWalletTransaction.create(buyerId, WalletTransactionType.REFUND_ORDER_CANCEL, 10_000L, 10_000L, "REFUND_REQUEST", UUID.randomUUID(), "k1:" + buyerId, "cancel", null, now),
            BuyerWalletTransaction.create(buyerId, WalletTransactionType.REFUND_RETURN, 20_000L, 30_000L, "REFUND_REQUEST", UUID.randomUUID(), "k2:" + buyerId, "return", null, now.plusSeconds(1)),
            BuyerWalletTransaction.create(buyerId, WalletTransactionType.REFUND_OVERPAYMENT, 30_000L, 60_000L, "REFUND_REQUEST", UUID.randomUUID(), "k3:" + buyerId, "over", null, now.plusSeconds(2)),
            BuyerWalletTransaction.create(buyerId, WalletTransactionType.REFUND_UNDERPAYMENT, 40_000L, 100_000L, "REFUND_REQUEST", UUID.randomUUID(), "k4:" + buyerId, "under", null, now.plusSeconds(3)),
            BuyerWalletTransaction.create(buyerId, WalletTransactionType.WITHDRAWAL_HOLD, -50_000L, 50_000L, "BUYER_WITHDRAWAL", UUID.randomUUID(), "k5:" + buyerId, "hold", null, now.plusSeconds(4)),
            BuyerWalletTransaction.create(buyerId, WalletTransactionType.WITHDRAWAL_RELEASE, 50_000L, 100_000L, "BUYER_WITHDRAWAL", UUID.randomUUID(), "k6:" + buyerId, "release", null, now.plusSeconds(5))
        };
        for (var entry : entries) {
            assertThat(walletTxs.tryInsert(entry)).isTrue();
        }

        assertThat(walletTxs.sumTotalRefunded(buyerId)).isEqualTo(100_000L);
        assertThat(walletTxs.findPageByBuyer(buyerId, WalletTransactionType.REFUND_RETURN, 0, 10))
            .hasSize(1)
            .first()
            .extracting(BuyerWalletTransaction::getAmount)
            .isEqualTo(20_000L);
        assertThat(walletTxs.countByBuyer(buyerId, WalletTransactionType.WITHDRAWAL_HOLD)).isEqualTo(1L);
    }

    @Test
    @Transactional
    void sumRequestedAmountSumsOnlyRequestedWithdrawals() {
        var buyerId = mirroredUser("wd-sum", "WD Buyer");
        var adminId = mirroredUser("wd-admin", "WD Admin");
        wallets.ensureExists(buyerId);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);

        var requested1 = BuyerWithdrawal.request(buyerId, 50_000L, "970422", "MB", "MB Bank", "111", "A", now);
        var requested2 = BuyerWithdrawal.request(buyerId, 75_000L, "970422", "MB", "MB Bank", "111", "A", now.plusSeconds(1));
        var completed = BuyerWithdrawal.request(buyerId, 60_000L, "970422", "MB", "MB Bank", "111", "A", now.plusSeconds(2));
        completed.complete(adminId, "Transferred", now.plusSeconds(3));
        var rejected = BuyerWithdrawal.request(buyerId, 80_000L, "970422", "MB", "MB Bank", "111", "A", now.plusSeconds(4));
        rejected.reject(adminId, "Invalid account", now.plusSeconds(5));
        var cancelled = BuyerWithdrawal.request(buyerId, 90_000L, "970422", "MB", "MB Bank", "111", "A", now.plusSeconds(6));
        cancelled.cancelByBuyer(now.plusSeconds(7));

        withdrawals.save(requested1);
        withdrawals.save(requested2);
        withdrawals.save(completed);
        withdrawals.save(rejected);
        withdrawals.save(cancelled);

        assertThat(withdrawals.sumRequestedAmount(buyerId)).isEqualTo(125_000L);
        assertThat(withdrawals.countByBuyer(buyerId)).isEqualTo(5L);
        assertThat(withdrawals.findPageByBuyer(buyerId, 0, 2))
            .extracting(BuyerWithdrawal::getId)
            .containsExactly(cancelled.getId(), rejected.getId());
    }

    @Test
    @Transactional
    void findLockedPendingUnderpaymentsByTxIdFiltersStrictly() {
        var buyerId = mirroredUser("rr-under", "Underpay Buyer");
        var adminId = mirroredUser("rr-admin", "RR Admin");
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

        var tx1 = createPaymentTx(buyerId, "TXU1" + suffix, 200_000L);
        var tx2 = createPaymentTx(buyerId, "TXU2" + suffix, 200_000L);

        var target = RefundRequest.create(
            buyerId, RefundSourceType.UNDERPAYMENT, null, null, tx1.getId(),
            50_000L, "Underpaid once", "rr:u1:" + suffix, now
        );
        var rejectedUnder = RefundRequest.create(
            buyerId, RefundSourceType.UNDERPAYMENT, null, null, tx1.getId(),
            20_000L, "Already rejected", "rr:u2:" + suffix, now
        );
        rejectedUnder.reject(adminId, "No longer valid", now);
        var pendingOver = RefundRequest.create(
            buyerId, RefundSourceType.OVERPAYMENT, null, null, tx1.getId(),
            10_000L, "Overpaid", "rr:o1:" + suffix, now
        );
        var otherTxUnder = RefundRequest.create(
            buyerId, RefundSourceType.UNDERPAYMENT, null, null, tx2.getId(),
            30_000L, "Other tx", "rr:u3:" + suffix, now
        );

        assertThat(refundRequests.tryInsert(target)).isTrue();
        assertThat(refundRequests.tryInsert(rejectedUnder)).isTrue();
        assertThat(refundRequests.tryInsert(pendingOver)).isTrue();
        assertThat(refundRequests.tryInsert(otherTxUnder)).isTrue();

        var found = refundRequests.findLockedPendingUnderpaymentsByTxId(tx1.getId());
        assertThat(found)
            .extracting(RefundRequest::getId)
            .containsExactly(target.getId());
    }

    @Test
    @Transactional
    void adminSearchFiltersAndEscapesLikeMetacharacters() {
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var buyerSpecial = mirroredUser("spec", "Alice 100%_VIP " + suffix);
        var buyerOther = mirroredUser("other", "Alice 1000XVIP " + suffix);
        var shopId = approvedShop(suffix);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);

        var orderSpecial = orders.save(Order.create(
            "ORD-SPEC-" + suffix, shopId, buyerSpecial, 100_000L, 0L, "Alice", "0901112222", "HN"
        ));
        var txSpecial = createPaymentTx(buyerSpecial, "TXSPEC" + suffix.toUpperCase(Locale.ROOT), 100_000L);

        var rrSpecial = RefundRequest.create(
            buyerSpecial, RefundSourceType.ORDER_CANCEL, orderSpecial.getId(), null, txSpecial.getId(),
            40_000L, "Discount 100%_off " + suffix, "rr:spec:" + suffix, now
        );
        var rrOther = RefundRequest.create(
            buyerOther, RefundSourceType.OVERPAYMENT, null, null, null,
            30_000L, "Discount 1000Xoff " + suffix, "rr:other:" + suffix, now.plusSeconds(1)
        );
        assertThat(refundRequests.tryInsert(rrSpecial)).isTrue();
        assertThat(refundRequests.tryInsert(rrOther)).isTrue();
        // Duplicate idempotency key is rejected cleanly.
        assertThat(refundRequests.tryInsert(RefundRequest.create(
            buyerSpecial, RefundSourceType.ORDER_CANCEL, orderSpecial.getId(), null, txSpecial.getId(),
            40_000L, "Dup", "rr:spec:" + suffix, now
        ))).isFalse();

        assertThat(refundRequests.searchForAdmin(RefundRequestStatus.PENDING, RefundSourceType.ORDER_CANCEL, "ORD-SPEC-" + suffix, 0, 10))
            .extracting(RefundRequest::getId)
            .containsExactly(rrSpecial.getId());
        assertThat(refundRequests.searchForAdmin(null, null, "TXSPEC" + suffix.toUpperCase(Locale.ROOT), 0, 10))
            .extracting(RefundRequest::getId)
            .containsExactly(rrSpecial.getId());
        assertThat(refundRequests.searchForAdmin(null, null, "100%_off " + suffix, 0, 10))
            .extracting(RefundRequest::getId)
            .containsExactly(rrSpecial.getId());
        assertThat(refundRequests.countForAdmin(null, null, "100%_off " + suffix)).isEqualTo(1L);
        assertThat(refundRequests.findByOrderId(orderSpecial.getId()))
            .extracting(RefundRequest::getId)
            .containsExactly(rrSpecial.getId());

        var wdSpecial = BuyerWithdrawal.request(
            buyerSpecial, 50_000L, "970422", "MB", "MB_Bank% " + suffix, "9900%_" + suffix, "HOLDER_" + suffix, now
        );
        var wdOther = BuyerWithdrawal.request(
            buyerOther, 50_000L, "970422", "MB", "MBXBankX " + suffix, "9900XX" + suffix, "HOLDERX" + suffix, now.plusSeconds(1)
        );
        wallets.ensureExists(buyerSpecial);
        wallets.ensureExists(buyerOther);
        withdrawals.save(wdSpecial);
        withdrawals.save(wdOther);

        assertThat(withdrawals.searchForAdmin(BuyerWithdrawalStatus.REQUESTED, "100%_VIP " + suffix, 0, 10))
            .extracting(BuyerWithdrawal::getId)
            .containsExactly(wdSpecial.getId());
        assertThat(withdrawals.searchForAdmin(null, "9900%_" + suffix, 0, 10))
            .extracting(BuyerWithdrawal::getId)
            .containsExactly(wdSpecial.getId());
        assertThat(withdrawals.countForAdmin(BuyerWithdrawalStatus.REQUESTED, "MB_Bank% " + suffix)).isEqualTo(1L);
        assertThat(withdrawals.searchForAdmin(BuyerWithdrawalStatus.COMPLETED, "9900%_" + suffix, 0, 10)).isEmpty();
    }
}
