package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.order.ApproveReturnRequest;
import com.minhnbnt.fashionstore.dto.order.BuyerCancelOrderRequest;
import com.minhnbnt.fashionstore.dto.order.CancelOrderRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutItemRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutRequest;
import com.minhnbnt.fashionstore.dto.order.CreateReturnRequest;
import com.minhnbnt.fashionstore.dto.order.OrderResponse;
import com.minhnbnt.fashionstore.features.admin.service.AdminOrderService;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.notification.NotificationRepository;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.order.ReturnRequestService;
import com.minhnbnt.fashionstore.features.order.RevenueService;
import com.minhnbnt.fashionstore.features.order.repository.SellerSettlementRepository;
import com.minhnbnt.fashionstore.features.settings.ConfigAuditService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.AdminCancelReason;
import com.minhnbnt.fashionstore.model.ConfigAuditEntity;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.PaymentTransactionStatus;
import com.minhnbnt.fashionstore.model.RefundRequestStatus;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.RefundStatus;
import com.minhnbnt.fashionstore.model.SettlementStatus;
import com.minhnbnt.fashionstore.test.ProductTestFixtures;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=PaymentRefundFlowTest")
class PaymentRefundFlowTest {

    @Autowired
    private PaymentFlowService paymentFlow;

    @Autowired
    private PaymentTransactionService paymentTransactions;

    @Autowired
    private RefundRequestService refundRequests;

    @Autowired
    private BuyerWalletService buyerWallets;

    @Autowired
    private OrderService orders;

    @Autowired
    private ReturnRequestService returnRequests;

    @Autowired
    private RevenueService revenue;

    @Autowired
    private CatalogService catalog;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private SellerSettlementRepository settlements;

    @Autowired
    private NotificationRepository notifications;

    @Autowired
    private ConfigAuditService configAudit;

    @Autowired
    private AdminOrderService adminOrders;

    @Autowired
    private JdbcClient jdbc;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "User " + id));
        return id;
    }

    private UUID approvedShop(UUID ownerId, String slug) {
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        shops.setTrusted(adminId, shop.id(), true);
        return shop.id();
    }

    private UUID variantInShop(UUID ownerId, UUID shopId, String slug, String sku, int stock) {
        var created = catalog.createProduct(
            ownerId,
            shopId,
            ProductTestFixtures.request(
                "Ao " + slug,
                slug,
                null,
                null,
                List.of(new CreateVariantRequest(sku, "M", "Den", 100_000L, null, stock, true))
            )
        );
        var detail = catalog.getDetail(created.id());
        return detail.variants().getFirst().id();
    }

    private OrderResponse createPaidVietQrOrder(UUID buyerId, UUID shopId, UUID variantId, int quantity) {
        var created = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, quantity)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.VIETQR
            )
        );
        var txnRef = Objects.requireNonNull(created.paymentTxnRef());
        var result = paymentFlow.processIncomingTransfer(
            "CK " + txnRef,
            created.total(),
            "FT-" + txnRef,
            "{}"
        );
        assertThat(result.outcome()).isEqualTo(TransferOutcome.SUCCESS);
        return orders.getDetail(buyerId, created.id())
            .withPaymentSession(created.paymentTxnRef(), created.paymentQrUrl(), created.paymentExpiresAt());
    }

    @Test
    void cancellingPaidVietQrOrderCancelsHoldingSettlementAndMovesToRefundPending() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-cancel-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-rc-" + suffix, "SKU-RC-" + suffix, 20);

        // 1. Buyer cancels PAID order in PENDING
        var buyerOrder = createPaidVietQrOrder(buyerId, shopId, variantId, 2);
        var buyerTxnRef = Objects.requireNonNull(buyerOrder.paymentTxnRef());
        assertThat(settlements.findByOrderId(buyerOrder.id()).orElseThrow().getStatus())
            .isEqualTo(SettlementStatus.HOLDING);

        var afterBuyerCancel = orders.cancel(
            buyerId,
            buyerOrder.id(),
            new BuyerCancelOrderRequest("CHANGE_MIND", "Khong mua nua")
        );
        assertThat(afterBuyerCancel.status()).isEqualTo("CANCELLED");
        assertThat(afterBuyerCancel.paymentStatus()).isEqualTo("REFUND_PENDING");
        assertThat(settlements.findByOrderId(buyerOrder.id()).orElseThrow().getStatus())
            .isEqualTo(SettlementStatus.CANCELLED);
        var buyerSession = paymentFlow.getSessionForViewer(buyerId, false, buyerTxnRef);
        assertThat(buyerSession.refundStatus()).isEqualTo("PENDING");
        assertThat(buyerSession.refundAmount()).isEqualTo(buyerOrder.total());
        assertThat(buyerSession.refundReason())
            .contains("Đơn hàng #" + buyerOrder.code() + " bị hủy sau khi đã thanh toán");

        // 2. Seller cancels PAID order in CONFIRMED
        var sellerOrder = createPaidVietQrOrder(buyerId, shopId, variantId, 1);
        var sellerTxnRef = Objects.requireNonNull(sellerOrder.paymentTxnRef());
        orders.confirm(ownerId, sellerOrder.id());

        var afterSellerCancel = orders.sellerCancel(
            ownerId,
            sellerOrder.id(),
            new CancelOrderRequest("Hết hàng", "Kho hết mẫu này")
        );
        assertThat(afterSellerCancel.status()).isEqualTo("CANCELLED");
        assertThat(afterSellerCancel.paymentStatus()).isEqualTo("REFUND_PENDING");
        assertThat(settlements.findByOrderId(sellerOrder.id()).orElseThrow().getStatus())
            .isEqualTo(SettlementStatus.CANCELLED);
        var sellerSession = paymentFlow.getSessionForViewer(buyerId, false, sellerTxnRef);
        assertThat(sellerSession.refundStatus()).isEqualTo("PENDING");
        assertThat(sellerSession.refundAmount()).isEqualTo(sellerOrder.total());

        // 3. Admin cancels PAID order in CONFIRMED
        var adminOrder = createPaidVietQrOrder(buyerId, shopId, variantId, 1);
        var adminTxnRef = Objects.requireNonNull(adminOrder.paymentTxnRef());
        orders.confirm(ownerId, adminOrder.id());

        var afterAdminCancel = orders.cancelByAdmin(
            adminId,
            adminOrder.id(),
            AdminCancelReason.BUYER_REQUEST,
            "Khach yeu cau admin huy"
        );
        assertThat(afterAdminCancel.status()).isEqualTo("CANCELLED");
        assertThat(afterAdminCancel.paymentStatus()).isEqualTo("REFUND_PENDING");
        assertThat(settlements.findByOrderId(adminOrder.id()).orElseThrow().getStatus())
            .isEqualTo(SettlementStatus.CANCELLED);
        var adminSession = paymentFlow.getSessionForViewer(buyerId, false, adminTxnRef);
        assertThat(adminSession.refundStatus()).isEqualTo("PENDING");
        assertThat(adminSession.refundAmount()).isEqualTo(adminOrder.total());

        // 4. System auto-cancels expired PAID order in PENDING
        var sysOrder = createPaidVietQrOrder(buyerId, shopId, variantId, 1);
        var sysTxnRef = Objects.requireNonNull(sysOrder.paymentTxnRef());

        orders.systemCancelExpiredOrder(sysOrder.id());

        var afterSysCancel = orders.getDetail(buyerId, sysOrder.id());
        assertThat(afterSysCancel.status()).isEqualTo("CANCELLED");
        assertThat(afterSysCancel.paymentStatus()).isEqualTo("REFUND_PENDING");
        assertThat(settlements.findByOrderId(sysOrder.id()).orElseThrow().getStatus())
            .isEqualTo(SettlementStatus.CANCELLED);
        var sysSession = paymentFlow.getSessionForViewer(buyerId, false, sysTxnRef);
        assertThat(sysSession.refundStatus()).isEqualTo("PENDING");
        assertThat(sysSession.refundAmount()).isEqualTo(sysOrder.total());

        // All 4 cancelled orders restocked variant back to 20 and holding balance is 0
        assertThat(catalog.findVariantById(variantId).orElseThrow().getStockQuantity()).isEqualTo(20);
        assertThat(revenue.getSummary(ownerId, shopId).holdingBalance()).isZero();

        // Each cancelled paid VietQR order enqueued exactly 1 PENDING ORDER_CANCEL refund request
        for (var cancelledOrder : List.of(buyerOrder, sellerOrder, adminOrder, sysOrder)) {
            var reqs = refundRequests.listByOrderId(cancelledOrder.id());
            assertThat(reqs).hasSize(1);
            var req = reqs.getFirst();
            assertThat(req.sourceType()).isEqualTo(RefundSourceType.ORDER_CANCEL.name());
            assertThat(req.status()).isEqualTo(RefundRequestStatus.PENDING.name());
            assertThat(req.amount()).isEqualTo(cancelledOrder.total());
            assertThat(req.transactionId()).isNotNull();
        }
    }

    @Test
    void completingFullReturnRestocksInventoryCancelsSettlementAndFlagsRefundPending() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-fullret-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-fr-" + suffix, "SKU-FR-" + suffix, 10);

        var order = createPaidVietQrOrder(buyerId, shopId, variantId, 2);
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());
        assertThat(catalog.findVariantById(variantId).orElseThrow().getStockQuantity()).isEqualTo(8);

        orders.confirm(ownerId, order.id());
        orders.ship(ownerId, order.id());
        orders.deliver(ownerId, order.id());

        var createdRet = returnRequests.create(
            buyerId,
            order.id(),
            new CreateReturnRequest("DAMAGED", "Sản phẩm bị lỗi đường may", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", order.subtotal(), "Kho HN nhận hàng hoàn")
        );
        var completedRet = returnRequests.complete(ownerId, createdRet.id(), "Đã nhận đủ hàng hoàn");

        assertThat(completedRet.status()).isEqualTo("COMPLETED");
        assertThat(catalog.findVariantById(variantId).orElseThrow().getStockQuantity()).isEqualTo(10);

        var returnMovements = jdbc.sql("""
                SELECT COUNT(*)
                FROM catalog.stock_movement
                WHERE variant_id = :variantId
                  AND reason = 'ORDER_RETURN'
                  AND reference_id = :orderId
                  AND delta = 2
                """)
            .param("variantId", variantId)
            .param("orderId", order.id())
            .query(Long.class)
            .single();
        assertThat(returnMovements).isEqualTo(1L);

        var settlement = settlements.findByOrderId(order.id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.CANCELLED);
        assertThat(revenue.getSummary(ownerId, shopId).holdingBalance()).isZero();
        assertThat(revenue.getSummary(ownerId, shopId).walletBalance()).isZero();

        var reloadedOrder = orders.getDetail(buyerId, order.id());
        assertThat(reloadedOrder.paymentStatus()).isEqualTo("REFUND_PENDING");

        var session = paymentFlow.getSessionForViewer(buyerId, false, txnRef);
        assertThat(session.refundStatus()).isEqualTo("PENDING");
        assertThat(session.refundAmount()).isEqualTo(order.subtotal());
        assertThat(session.refundReason()).contains("Hoàn tiền đổi trả đơn #" + order.code());
    }

    @Test
    void completingPartialReturnAdjustsSettlementWith5PercentFeeOnRemainderAndReleasesToShop() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-partret-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-pr-" + suffix, "SKU-PR-" + suffix, 10);

        // subtotal = 200_000, shippingFee = 30_000, total = 230_000
        var order = createPaidVietQrOrder(buyerId, shopId, variantId, 2);
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());

        orders.confirm(ownerId, order.id());
        orders.ship(ownerId, order.id());
        orders.deliver(ownerId, order.id());

        var createdRet = returnRequests.create(
            buyerId,
            order.id(),
            new CreateReturnRequest("NOT_AS_DESCRIBED", "Thiếu phụ kiện đi kèm", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("PARTIAL_REFUND", 50_000L, "Hoàn 50.000đ giữ hàng")
        );
        var completedRet = returnRequests.complete(ownerId, createdRet.id(), "Chấp nhận hoàn 50k");

        assertThat(completedRet.status()).isEqualTo("COMPLETED");
        // Customer keeps physical goods on PARTIAL_REFUND -> stock remains 8
        assertThat(catalog.findVariantById(variantId).orElseThrow().getStockQuantity()).isEqualTo(8);

        var settlement = settlements.findByOrderId(order.id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.RELEASED);
        assertThat(settlement.getGrossAmount()).isEqualTo(150_000L);
        assertThat(settlement.getPlatformFee()).isEqualTo(7_500L);
        assertThat(settlement.getNetAmount()).isEqualTo(142_500L);
        assertThat(settlement.getReleasedAt()).isNotNull();

        var summary = revenue.getSummary(ownerId, shopId);
        assertThat(summary.holdingBalance()).isZero();
        assertThat(summary.walletBalance()).isEqualTo(142_500L);

        var reloadedOrder = orders.getDetail(buyerId, order.id());
        assertThat(reloadedOrder.paymentStatus()).isEqualTo("REFUND_PENDING");

        var session = paymentFlow.getSessionForViewer(buyerId, false, txnRef);
        assertThat(session.refundStatus()).isEqualTo("PENDING");
        assertThat(session.refundAmount()).isEqualTo(50_000L);
    }

    @Test
    void adminMarkTransactionRefundedTransitionsTransactionAndOrderToRefunded() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-admin-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-ar-" + suffix, "SKU-AR-" + suffix, 10);

        var order = createPaidVietQrOrder(buyerId, shopId, variantId, 1);
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());

        orders.cancel(buyerId, order.id(), new BuyerCancelOrderRequest("CHANGE_MIND", "Hủy đơn"));

        var page = paymentFlow.searchTransactionsForAdmin(
            PaymentTransactionStatus.SUCCESS,
            RefundStatus.PENDING,
            order.code(),
            0,
            20
        );
        assertThat(page.total()).isEqualTo(1L);
        var pendingTx = page.items().getFirst();
        assertThat(pendingTx.txnRef()).isEqualTo(txnRef);
        assertThat(pendingTx.buyerId()).isEqualTo(buyerId);
        assertThat(pendingTx.buyerEmail()).isEqualTo("u-" + buyerId + "@t.local");
        assertThat(pendingTx.refundStatus()).isEqualTo("PENDING");
        assertThat(pendingTx.refundAmount()).isEqualTo(order.total());

        var pendingRequests = refundRequests.searchForAdmin(
            RefundRequestStatus.PENDING,
            RefundSourceType.ORDER_CANCEL,
            order.code(),
            0,
            20
        );
        assertThat(pendingRequests.total()).isEqualTo(1L);
        var pendingReq = pendingRequests.items().getFirst();

        // Legacy direct refund endpoint MUST reject with 409 while a pending refund_request exists.
        assertThatThrownBy(() -> paymentFlow.markTransactionRefunded(adminId, pendingTx.id(), "Thử hoàn tay cũ"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));

        var note = "Đã duyệt hoàn về ví khách hàng";
        refundRequests.approveToWallet(adminId, pendingReq.id(), note);

        var reloadedTx = paymentTransactions.findByTxnRef(txnRef).orElseThrow();
        assertThat(reloadedTx.getRefundStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(reloadedTx.getRefundNote()).isEqualTo(note);
        assertThat(reloadedTx.getRefundedAt()).isNotNull();

        var reloadedOrder = orders.getDetail(buyerId, order.id());
        assertThat(reloadedOrder.paymentStatus()).isEqualTo("REFUNDED");
        assertThat(buyerWallets.getWallet(buyerId).balance()).isEqualTo(order.total());

        var buyerNotifs = notifications.findPage(buyerId, null, 0, 10);
        assertThat(buyerNotifs)
            .anySatisfy(n -> assertThat(n.type()).isEqualTo("WALLET_REFUNDED"));

        var audits = configAudit.page(ConfigAuditEntity.PAYMENT_TRANSACTION, 0, 10);
        assertThat(audits.items())
            .anySatisfy(a -> {
                assertThat(a.entityKey()).isEqualTo(pendingReq.id().toString());
                assertThat(a.action()).isEqualTo("BUYER_REFUND_APPROVE");
            });

        assertThatThrownBy(() -> paymentFlow.markTransactionRefunded(adminId, pendingTx.id(), "Hoàn tiền lần 2"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void completingReturnAfterBuyerConfirmedReceiptReversesReleasedSettlementSoShopAndBuyerAreNotPaidTwice() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-afterrec-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-nr-" + suffix, "SKU-NR-" + suffix, 10);

        var order = createPaidVietQrOrder(buyerId, shopId, variantId, 2);
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());
        orders.confirm(ownerId, order.id());
        orders.ship(ownerId, order.id());
        orders.deliver(ownerId, order.id());
        orders.confirmReceipt(buyerId, order.id());

        assertThat(settlements.findByOrderId(order.id()).orElseThrow().getStatus())
            .isEqualTo(SettlementStatus.RELEASED);
        assertThat(revenue.getSummary(ownerId, shopId).walletBalance()).isEqualTo(190_000L);

        var createdRet = returnRequests.create(
            buyerId,
            order.id(),
            new CreateReturnRequest("DAMAGED", "Trả hàng sau khi đã bấm nhận hàng", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", order.subtotal(), "Chấp nhận hoàn 100%")
        );
        returnRequests.complete(ownerId, createdRet.id(), "Shop đã nhận lại hàng hoàn");

        var settlementAfterReturn = settlements.findByOrderId(order.id()).orElseThrow();
        assertThat(settlementAfterReturn.getStatus()).isEqualTo(SettlementStatus.CANCELLED);
        assertThat(revenue.getSummary(ownerId, shopId).walletBalance()).isZero();

        var session = paymentFlow.getSessionForViewer(buyerId, false, txnRef);
        assertThat(session.refundStatus()).isEqualTo("PENDING");
        assertThat(session.refundAmount()).isEqualTo(order.subtotal());
    }

    @Test
    void codOrderReturnCompletionCanBeSettledViaAdminOrderRefundEndpoint() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-cod-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-cod-" + suffix, "SKU-COD-" + suffix, 10);

        var codOrder = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, 1)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.COD
            )
        );
        orders.confirm(ownerId, codOrder.id());
        orders.ship(ownerId, codOrder.id());
        orders.deliver(ownerId, codOrder.id());

        var createdRet = returnRequests.create(
            buyerId,
            codOrder.id(),
            new CreateReturnRequest("DAMAGED", "Lỗi khóa kéo", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", codOrder.subtotal(), "Đồng ý hoàn tiền COD")
        );
        returnRequests.complete(ownerId, createdRet.id(), "Shop đã nhận lại hàng COD");

        var afterReturn = orders.getDetail(buyerId, codOrder.id());
        assertThat(afterReturn.paymentStatus()).isEqualTo("REFUND_PENDING");

        // Legacy direct order refund endpoint MUST reject with 409 while a pending refund_request exists.
        assertThatThrownBy(() -> adminOrders.settleRefund(adminId, codOrder.id(), "Thử hoàn tay COD"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));

        var codReq = refundRequests.listByOrderId(codOrder.id()).getFirst();
        assertThat(codReq.sourceType()).isEqualTo(RefundSourceType.RETURN_COD.name());
        refundRequests.approveToWallet(adminId, codReq.id(), "Duyệt hoàn tiền COD về ví khách");

        var afterSettled = orders.getDetail(buyerId, codOrder.id());
        assertThat(afterSettled.paymentStatus()).isEqualTo("REFUNDED");
        assertThat(buyerWallets.getWallet(buyerId).balance()).isEqualTo(codOrder.subtotal());

        assertThatThrownBy(() -> adminOrders.settleRefund(adminId, codOrder.id(), "Hoàn lần 2"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void concurrentReturnCompleteOnlyExecutesOnce() throws Exception {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-concret-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-cr-" + suffix, "SKU-CR-" + suffix, 10);

        var order = createPaidVietQrOrder(buyerId, shopId, variantId, 2);
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());
        assertThat(catalog.findVariantById(variantId).orElseThrow().getStockQuantity()).isEqualTo(8);

        orders.confirm(ownerId, order.id());
        orders.ship(ownerId, order.id());
        orders.deliver(ownerId, order.id());

        var createdRet = returnRequests.create(
            buyerId,
            order.id(),
            new CreateReturnRequest("DAMAGED", "Rách cổ áo", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", order.subtotal(), "Hoàn đủ")
        );

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return returnRequests.complete(ownerId, createdRet.id(), "Hoàn tất luồng 1");
            });
            var f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return returnRequests.complete(ownerId, createdRet.id(), "Hoàn tất luồng 2");
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            var successCount = 0;
            var conflictCount = 0;
            for (var future : List.of(f1, f2)) {
                try {
                    var res = future.get(10, TimeUnit.SECONDS);
                    assertThat(res.status()).isEqualTo("COMPLETED");
                    successCount++;
                } catch (ExecutionException ex) {
                    var cause = Objects.requireNonNull(ex.getCause());
                    assertThat(cause).isInstanceOf(ResponseStatusException.class);
                    var rse = (ResponseStatusException) cause;
                    assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    conflictCount++;
                }
            }

            assertThat(successCount).isEqualTo(1);
            assertThat(conflictCount).isEqualTo(1);
            assertThat(catalog.findVariantById(variantId).orElseThrow().getStockQuantity()).isEqualTo(10);

            var session = paymentFlow.getSessionForViewer(buyerId, false, txnRef);
            assertThat(session.refundStatus()).isEqualTo("PENDING");
            assertThat(session.refundAmount()).isEqualTo(order.subtotal());
        }
    }

    @Test
    void codReturnCompletionCreatesReturnCodRefundRequestAndAdminApprovesToWallet() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-cod-wallet-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-cw-" + suffix, "SKU-CW-" + suffix, 10);

        var codOrder = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, 1)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.COD
            )
        );
        orders.confirm(ownerId, codOrder.id());
        orders.ship(ownerId, codOrder.id());
        orders.deliver(ownerId, codOrder.id());

        var createdRet = returnRequests.create(
            buyerId,
            codOrder.id(),
            new CreateReturnRequest("DAMAGED", "Lỗi đường may COD", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", codOrder.subtotal(), "Hoàn tiền COD vào ví")
        );
        returnRequests.complete(ownerId, createdRet.id(), "Shop đã nhận hàng COD");

        var reqs = refundRequests.listByOrderId(codOrder.id());
        assertThat(reqs).hasSize(1);
        var req = reqs.getFirst();
        assertThat(req.sourceType()).isEqualTo(RefundSourceType.RETURN_COD.name());
        assertThat(req.status()).isEqualTo(RefundRequestStatus.PENDING.name());
        assertThat(req.amount()).isEqualTo(codOrder.subtotal());
        assertThat(req.transactionId()).isNull();

        var approved = refundRequests.approveToWallet(adminId, req.id(), "Hoàn tiền đổi trả COD về ví");
        assertThat(approved.status()).isEqualTo(RefundRequestStatus.CREDITED_TO_WALLET.name());

        assertThat(buyerWallets.getWallet(buyerId).balance()).isEqualTo(codOrder.subtotal());
        assertThat(orders.getDetail(buyerId, codOrder.id()).paymentStatus()).isEqualTo("REFUNDED");
    }

    @Test
    void underpaidTransferCreatesRefundRequestWhichAutoCancelsOnTopUp() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-underpay-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-up-" + suffix, "SKU-UP-" + suffix, 10);

        var created = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, 1)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.VIETQR
            )
        );
        var txnRef = Objects.requireNonNull(created.paymentTxnRef());
        assertThat(created.total()).isEqualTo(130_000L);

        var first = paymentFlow.processIncomingTransfer("CK " + txnRef, 50_000L, "FT-UP1-" + txnRef, "{}");
        assertThat(first.outcome()).isEqualTo(TransferOutcome.UNDERPAID);

        var pendingUnderpays = refundRequests.searchForAdmin(
            RefundRequestStatus.PENDING,
            RefundSourceType.UNDERPAYMENT,
            txnRef,
            0,
            20
        );
        assertThat(pendingUnderpays.total()).isEqualTo(1L);
        var underpayReq = pendingUnderpays.items().getFirst();
        assertThat(underpayReq.amount()).isEqualTo(50_000L);

        var second = paymentFlow.processIncomingTransfer("CK " + txnRef, 80_000L, "FT-UP2-" + txnRef, "{}");
        assertThat(second.outcome()).isEqualTo(TransferOutcome.SUCCESS);

        var tx = paymentTransactions.findByTxnRef(txnRef).orElseThrow();
        assertThat(tx.getStatus()).isEqualTo(PaymentTransactionStatus.SUCCESS);

        var cancelledUnderpays = refundRequests.searchForAdmin(
            RefundRequestStatus.CANCELLED,
            RefundSourceType.UNDERPAYMENT,
            txnRef,
            0,
            20
        );
        assertThat(cancelledUnderpays.total()).isEqualTo(1L);
        assertThat(cancelledUnderpays.items().getFirst().id()).isEqualTo(underpayReq.id());

        assertThatThrownBy(() -> refundRequests.approveToWallet(adminId, underpayReq.id(), "Thử duyệt lại"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void multipleRefundsOnSingleVietQrTransactionSettleIndependently() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-multi-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-mr-" + suffix, "SKU-MR-" + suffix, 10);

        var created = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, 1)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.VIETQR
            )
        );
        var txnRef = Objects.requireNonNull(created.paymentTxnRef());
        assertThat(created.total()).isEqualTo(130_000L);

        var transfer = paymentFlow.processIncomingTransfer("CK " + txnRef, 160_000L, "FT-MR-" + txnRef, "{}");
        assertThat(transfer.outcome()).isEqualTo(TransferOutcome.SUCCESS);

        orders.cancel(buyerId, created.id(), new BuyerCancelOrderRequest("CHANGE_MIND", "Hủy đơn dư tiền"));

        var pending = refundRequests.searchForAdmin(RefundRequestStatus.PENDING, null, txnRef, 0, 20);
        assertThat(pending.total()).isEqualTo(2L);

        var overpayReq = pending.items().stream()
            .filter(r -> RefundSourceType.OVERPAYMENT.name().equals(r.sourceType()))
            .findFirst()
            .orElseThrow();
        var cancelReq = pending.items().stream()
            .filter(r -> RefundSourceType.ORDER_CANCEL.name().equals(r.sourceType()))
            .findFirst()
            .orElseThrow();
        assertThat(overpayReq.amount()).isEqualTo(30_000L);
        assertThat(cancelReq.amount()).isEqualTo(130_000L);

        refundRequests.approveToWallet(adminId, overpayReq.id(), "Hoàn tiền chuyển dư 30k");
        assertThat(buyerWallets.getWallet(buyerId).balance()).isEqualTo(30_000L);
        var txAfterOverpay = paymentTransactions.findByTxnRef(txnRef).orElseThrow();
        assertThat(txAfterOverpay.getRefundAmount()).isEqualTo(130_000L);
        assertThat(txAfterOverpay.getRefundStatus()).isEqualTo(RefundStatus.PENDING);

        refundRequests.approveToWallet(adminId, cancelReq.id(), "Hoàn tiền hủy đơn 130k");
        assertThat(buyerWallets.getWallet(buyerId).balance()).isEqualTo(160_000L);
        var txAfterCancel = paymentTransactions.findByTxnRef(txnRef).orElseThrow();
        assertThat(txAfterCancel.getRefundStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(orders.getDetail(buyerId, created.id()).paymentStatus()).isEqualTo("REFUNDED");
    }

    @Test
    void rejectedUnderpaymentFollowedByPartialTransferDoesNotDriftTxRefundAmount() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-undrift-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-ud-" + suffix, "SKU-UD-" + suffix, 10);

        var created = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, 1)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.VIETQR
            )
        );
        var txnRef = Objects.requireNonNull(created.paymentTxnRef());

        // Transfer #1: 50_000 (underpaid) -> reject rreq#1
        paymentFlow.processIncomingTransfer("CK " + txnRef, 50_000L, "FT-UD1-" + txnRef, "{}");
        var firstReq = refundRequests.searchForAdmin(
            RefundRequestStatus.PENDING, RefundSourceType.UNDERPAYMENT, txnRef, 0, 20
        ).items().getFirst();
        refundRequests.reject(adminId, firstReq.id(), "Yêu cầu đầu bị từ chối kiểm tra");

        // Transfer #2: 30_000 (still underpaid) -> tx.refundAmount must be ONLY 30_000, not 80_000
        paymentFlow.processIncomingTransfer("CK " + txnRef, 30_000L, "FT-UD2-" + txnRef, "{}");
        var txMid = paymentTransactions.findByTxnRef(txnRef).orElseThrow();
        assertThat(txMid.getRefundAmount()).isEqualTo(30_000L);

        var secondReq = refundRequests.searchForAdmin(
            RefundRequestStatus.PENDING, RefundSourceType.UNDERPAYMENT, txnRef, 0, 20
        ).items().getFirst();
        assertThat(secondReq.amount()).isEqualTo(30_000L);

        refundRequests.approveToWallet(adminId, secondReq.id(), "Duyệt hoàn khoản thứ 2");
        var txAfter = paymentTransactions.findByTxnRef(txnRef).orElseThrow();
        assertThat(txAfter.getRefundAmount()).isZero();
        assertThat(txAfter.getRefundStatus()).isEqualTo(RefundStatus.REFUNDED);
    }

    @Test
    void rejectingSoleCodReturnRefundRequestRevertsOrderPaymentStatusToCollected() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-codrej-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-crj-" + suffix, "SKU-CRJ-" + suffix, 10);

        var codOrder = orders.checkout(
            buyerId,
            new CheckoutRequest(
                shopId,
                List.of(new CheckoutItemRequest(variantId, 1)),
                "An",
                "0901234567",
                "Ha Noi",
                PaymentMethod.COD
            )
        );
        orders.confirm(ownerId, codOrder.id());
        orders.ship(ownerId, codOrder.id());
        orders.deliver(ownerId, codOrder.id());

        var createdRet = returnRequests.create(
            buyerId,
            codOrder.id(),
            new CreateReturnRequest("DAMAGED", "Lỗi vải", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", codOrder.subtotal(), "Đồng ý hoàn tiền")
        );
        returnRequests.complete(ownerId, createdRet.id(), "Đã nhận hàng hoàn");
        assertThat(orders.getDetail(buyerId, codOrder.id()).paymentStatus()).isEqualTo("REFUND_PENDING");

        var req = refundRequests.listByOrderId(codOrder.id()).getFirst();
        refundRequests.reject(adminId, req.id(), "Yêu cầu hoàn trùng lặp cần kiểm tra lại");

        assertThat(orders.getDetail(buyerId, codOrder.id()).paymentStatus()).isEqualTo("COLLECTED");
    }

    @Test
    void fullReturnRefundsTotalAmountPaidByBuyerIncludingShippingAndCancelsShopSettlement() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var adminId = mirroredUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var shopId = approvedShop(ownerId, "refund-totpaid-" + suffix);
        var variantId = variantInShop(ownerId, shopId, "ao-tp-" + suffix, "SKU-TP-" + suffix, 10);

        // subtotal = 100_000, shippingFee = 30_000, total = 130_000
        var order = createPaidVietQrOrder(buyerId, shopId, variantId, 1);
        assertThat(order.total()).isEqualTo(130_000L);
        orders.confirm(ownerId, order.id());
        orders.ship(ownerId, order.id());
        orders.deliver(ownerId, order.id());

        var createdRet = returnRequests.create(
            buyerId,
            order.id(),
            new CreateReturnRequest("DAMAGED", "Sản phẩm lỗi", List.of())
        );
        returnRequests.approve(
            ownerId,
            createdRet.id(),
            new ApproveReturnRequest("REFUND", order.total(), "Hoàn đúng tổng tiền khách đã trả")
        );
        returnRequests.complete(ownerId, createdRet.id(), "Đã nhận lại hàng hoàn");

        var settlement = settlements.findByOrderId(order.id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.CANCELLED);

        var req = refundRequests.listByOrderId(order.id()).getFirst();
        assertThat(req.amount()).isEqualTo(130_000L);

        refundRequests.approveToWallet(adminId, req.id(), "Duyệt hoàn đủ 130k về ví khách");
        assertThat(buyerWallets.getWallet(buyerId).balance()).isEqualTo(130_000L);
        assertThat(orders.getDetail(buyerId, order.id()).paymentStatus()).isEqualTo("REFUNDED");
    }
}
