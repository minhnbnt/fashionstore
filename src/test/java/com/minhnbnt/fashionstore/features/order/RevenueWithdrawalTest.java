package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.order.CreateWithdrawalRequest;
import com.minhnbnt.fashionstore.dto.order.RevenueSummaryResponse;
import com.minhnbnt.fashionstore.dto.order.WithdrawalResponse;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.order.repository.SellerSettlementRepository;
import com.minhnbnt.fashionstore.features.order.repository.SellerWithdrawalRepository;
import com.minhnbnt.fashionstore.features.shop.service.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.SellerSettlement;
import com.minhnbnt.fashionstore.model.SellerWithdrawal;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Hành vi ví tiền shop theo audit 2026-12-05 (mục đỏ): số dư khả dụng = RELEASED − các withdrawal
 * chưa bị REJECTED, và withdrawal phải "khóa" số dư trong cùng transaction nên không thể rút
 * vượt số dư dù gọi đồng thời. Settlement unique theo order_id để không nhân đôi.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RevenueWithdrawalTest {

    @Autowired
    private RevenueService revenue;

    @Autowired
    private SellerSettlementRepository settlements;

    @Autowired
    private SellerWithdrawalRepository withdrawals;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "U"));
        return id;
    }

    private UUID approvedShop(UUID ownerId, String slug) {
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        return shop.id();
    }

    /** Row orders thật (FK seller_settlement.order_id → orders) với tổng = total. */
    private UUID insertOrder(UUID shopId, UUID buyerId, long total) {
        var orderId = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO orders.orders (id, code, shop_id, buyer_id, status, subtotal, shipping_fee, total,
                                shipping_name, shipping_phone, shipping_address)
            VALUES (:id, :code, :shopId, :buyerId, 'PENDING', :total, 0, :total,
                    'Test Buyer', '0901234567', '123 Test St')
            """)
            .param("id", orderId)
            .param("code", "ORD-" + orderId.toString().substring(0, 8))
            .param("shopId", shopId)
            .param("buyerId", buyerId)
            .param("total", total)
            .update();
        return orderId;
    }

    /** 1 settlement RELEASED với net_amount = amount, kèm row orders thật cho FK. */
    private UUID releasedSettlement(UUID shopId, long amount) {
        var orderId = insertOrder(shopId, mirroredUser(), amount);
        var settlement = SellerSettlement.create(shopId, orderId, amount, 0);
        settlement.release();
        settlements.save(settlement);
        return settlement.getOrderId();
    }

    private CreateWithdrawalRequest withdrawRequest(UUID shopId, long amount) {
        return new CreateWithdrawalRequest(shopId, amount, "Vietcombank", "0123456789", "NGUYEN VAN A");
    }

    private long walletBalance(UUID ownerId, UUID shopId) {
        RevenueSummaryResponse summary = revenue.getSummary(ownerId, shopId);
        return summary.walletBalance();
    }

    @Test
    void withdrawalReducesAvailableBalance() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "revenue-wd-drop");
        releasedSettlement(shopId, 150_000);

        assertThat(walletBalance(ownerId, shopId)).isEqualTo(150_000);

        revenue.createWithdrawal(ownerId, withdrawRequest(shopId, 100_000));

        assertThat(walletBalance(ownerId, shopId)).isEqualTo(50_000);
    }

    @Test
    void cannotWithdrawBeyondRemainingBalance() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "revenue-wd-over");
        releasedSettlement(shopId, 100_000);

        revenue.createWithdrawal(ownerId, withdrawRequest(shopId, 60_000));

        assertThatThrownBy(() -> revenue.createWithdrawal(ownerId, withdrawRequest(shopId, 60_000)))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(walletBalance(ownerId, shopId)).isEqualTo(40_000);
    }

    @Test
    void rejectedWithdrawalReturnsMoneyToBalance() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "revenue-wd-reject");
        releasedSettlement(shopId, 100_000);

        var withdrawal = revenue.createWithdrawal(ownerId, withdrawRequest(shopId, 100_000));
        assertThat(walletBalance(ownerId, shopId)).isEqualTo(0);

        var saved = withdrawals.findById(withdrawal.id()).orElseThrow();
        saved.reject();
        withdrawals.save(saved);

        assertThat(walletBalance(ownerId, shopId)).isEqualTo(100_000);
    }

    @Test
    void concurrentWithdrawalsCannotOverdraw() throws Exception {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "revenue-wd-race");
        releasedSettlement(shopId, 100_000);

        int threads = 2;
        var barrier = new CyclicBarrier(threads);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit((Callable<Boolean>) () -> {
                    barrier.await();
                    try {
                        revenue.createWithdrawal(ownerId, withdrawRequest(shopId, 100_000));
                        return true;
                    } catch (ResponseStatusException e) {
                        return false;
                    }
                }));
            }

            int successes = 0;
            for (Future<Boolean> future : futures) {
                if (future.get()) {
                    successes++;
                }
            }

            assertThat(successes).isEqualTo(1);
            assertThat(walletBalance(ownerId, shopId)).isEqualTo(0);
        }
    }

    @Test
    void duplicateSettlementForSameOrderRejected() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "revenue-wd-dup");
        var orderId = insertOrder(shopId, ownerId, 100_000);

        settlements.save(SellerSettlement.create(shopId, orderId, 100_000, 0));

        assertThatThrownBy(() -> settlements.save(SellerSettlement.create(shopId, orderId, 100_000, 0)))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void createSettlementForOrderIsIdempotentPerOrder() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "revenue-wd-idem");
        var orderId = insertOrder(shopId, ownerId, 100_000);

        revenue.createSettlementForOrder(shopId, orderId, 100_000);
        revenue.createSettlementForOrder(shopId, orderId, 100_000);

        assertThat(settlements.findByShopIdOrderByCreatedAtDesc(shopId))
            .hasSize(1);
    }
}
