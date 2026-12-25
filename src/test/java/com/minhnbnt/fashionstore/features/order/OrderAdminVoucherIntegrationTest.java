package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.cart.CartCheckoutRequest;
import com.minhnbnt.fashionstore.dto.cart.CartItemRequest;
import com.minhnbnt.fashionstore.dto.cart.CheckoutPreviewRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.order.ApproveReturnRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutItemRequest;
import com.minhnbnt.fashionstore.dto.order.CreateReturnRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutRequest;
import com.minhnbnt.fashionstore.dto.order.OrderResponse;
import com.minhnbnt.fashionstore.dto.voucher.CreateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.CreateShopVoucherRequest;
import com.minhnbnt.fashionstore.features.cart.CartService;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.order.repository.SellerSettlementRepository;
import com.minhnbnt.fashionstore.features.payment.PaymentFlowService;
import com.minhnbnt.fashionstore.features.payment.PaymentTransactionService;
import com.minhnbnt.fashionstore.features.payment.TransferOutcome;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.features.voucher.repository.AdminVoucherRepository;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import com.minhnbnt.fashionstore.features.voucher.service.VoucherService;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.SettlementStatus;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherProductScope;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import com.minhnbnt.fashionstore.test.ProductTestFixtures;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=OrderAdminVoucherIntegrationTest")
class OrderAdminVoucherIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private CartService cartService;

    @Autowired
    private PaymentTransactionService paymentTransactions;

    @Autowired
    private ReturnRequestService returnRequestService;

    @Autowired
    private PaymentFlowService paymentFlow;

    @Autowired
    private SellerSettlementRepository settlements;

    @Autowired
    private VoucherService voucherService;

    @Autowired
    private AdminVoucherService adminVoucherService;

    @Autowired
    private AdminVoucherRepository adminRepo;

    @Autowired
    private CatalogService catalogService;

    @Autowired
    private ShopService shopService;

    @Autowired
    private UserService userService;

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcConnectionDetails connectionDetails;

    private UUID createUser() {
        var id = UUID.randomUUID();
        userService.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "User " + id));
        return id;
    }

    private UUID createApprovedShop(UUID ownerId, String slugPrefix) {
        var adminId = createUser();
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var slug = slugPrefix + "-" + suffix;
        var shop = shopService.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shopService.approve(adminId, shop.id());
        shopService.setTrusted(adminId, shop.id(), true);
        return shop.id();
    }

    private UUID createVariant(UUID ownerId, UUID shopId, String slugPrefix, long price, int stock) {
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var slug = slugPrefix + "-" + suffix;
        var sku = "SKU-" + suffix.toUpperCase(Locale.ROOT);
        var created = catalogService.createProduct(
            ownerId,
            shopId,
            ProductTestFixtures.request(
                "Product " + slug,
                slug,
                null,
                null,
                List.of(new CreateVariantRequest(sku, "M", "Black", price, null, stock, true))
            )
        );
        var detail = catalogService.getDetail(created.id());
        return detail.variants().getFirst().id();
    }

    private String suffix() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private void createAdminVoucher(String code, long minOrderSubtotal) {
        createAdminVoucher(code, VoucherDiscountType.PERCENTAGE, 10L, minOrderSubtotal, null);
    }

    private void createAdminVoucher(
        String code,
        VoucherDiscountType type,
        long value,
        long minOrderSubtotal,
        @Nullable Integer usageLimit
    ) {
        var now = clock.instant();
        adminVoucherService.create(
            createUser(),
            new CreateAdminVoucherRequest(
                code,
                "Platform " + code,
                "",
                type,
                value,
                null,
                minOrderSubtotal,
                VoucherVisibility.PUBLIC,
                usageLimit,
                now.minusSeconds(300),
                now.plusSeconds(7200),
                true
            )
        );
    }

    private void createShopVoucher(UUID ownerId, UUID shopId, String code) {
        var now = clock.instant();
        voucherService.create(
            ownerId,
            shopId,
            new CreateShopVoucherRequest(
                code,
                "Shop " + code,
                "",
                VoucherDiscountType.FIXED_AMOUNT,
                50_000L,
                null,
                0L,
                VoucherProductScope.ALL_PRODUCTS,
                VoucherVisibility.PUBLIC,
                10,
                1,
                now.minusSeconds(300),
                now.plusSeconds(7200),
                true,
                null
            )
        );
    }

    private int usedCount(String code) {
        return adminRepo.findByCode(code).orElseThrow().getUsedCount();
    }

    private record Fixture(UUID ownerId, UUID buyerId, UUID shopId, UUID variantId) {
    }

    private Fixture fixture() {
        var owner = createUser();
        var buyer = createUser();
        var shop = createApprovedShop(owner, "adm-v");
        var variant = createVariant(owner, shop, "p", 250_000L, 10);
        return new Fixture(owner, buyer, shop, variant);
    }

    private OrderResponse placeStacked(Fixture f, String s) {
        createShopVoucher(f.ownerId(), f.shopId(), "SHOPV" + s);
        createAdminVoucher("ADM" + s, 0L);
        return orderService.checkout(
            f.buyerId(),
            new CheckoutRequest(
                f.shopId(),
                List.of(new CheckoutItemRequest(f.variantId(), 2)),
                "A",
                "0900000000",
                "HN",
                PaymentMethod.COD,
                "SHOPV" + s,
                "  adm" + s.toLowerCase(Locale.ROOT) + " "
            )
        );
    }

    @Test
    void singleShopCheckoutStacksShopThenAdminVoucher() {
        var f = fixture();
        var s = suffix();
        var order = placeStacked(f, s);

        assertThat(order.discountAmount()).isEqualTo(50_000L);
        assertThat(order.adminDiscountAmount()).isEqualTo(45_000L);
        assertThat(order.adminVoucherCode()).isEqualTo("ADM" + s);
        assertThat(order.total()).isEqualTo(500_000L + order.shippingFee() - 95_000L);
        assertThat(usedCount("ADM" + s)).isEqualTo(1);
    }

    @Test
    void directCheckoutUsesOwnSubtotalForMinimum() {
        var f = fixture();
        var s = suffix();
        createAdminVoucher("ADM" + s, 600_000L);

        var request = new CheckoutRequest(
            f.shopId(),
            List.of(new CheckoutItemRequest(f.variantId(), 2)),
            "A",
            "0900000000",
            "HN",
            PaymentMethod.COD,
            null,
            "ADM" + s
        );
        assertThatThrownBy(() -> orderService.checkout(f.buyerId(), request))
            .isInstanceOfSatisfying(
                ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)
            );
        assertThat(usedCount("ADM" + s)).isZero();
    }

    @Test
    void unknownAdminCodeIs404AndCreatesNoOrder() {
        var f = fixture();
        var request = new CheckoutRequest(
            f.shopId(),
            List.of(new CheckoutItemRequest(f.variantId(), 2)),
            "A",
            "0900000000",
            "HN",
            PaymentMethod.COD,
            null,
            "NOSUCH" + suffix()
        );
        assertThatThrownBy(() -> orderService.checkout(f.buyerId(), request))
            .isInstanceOfSatisfying(
                ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND)
            );
        assertThat(orderService.getMine(f.buyerId())).isEmpty();
        var stock = jdbc.sql("SELECT stock_quantity FROM catalog.product_variant WHERE id = :id")
            .param("id", f.variantId())
            .query(Integer.class)
            .single();
        assertThat(stock).isEqualTo(10);
    }

    @Test
    void cancelReleasesAdminVoucherUsage() {
        var f = fixture();
        var s = suffix();
        var order = placeStacked(f, s);
        assertThat(usedCount("ADM" + s)).isEqualTo(1);

        orderService.cancel(f.buyerId(), order.id());

        assertThat(usedCount("ADM" + s)).isZero();
    }

    @Test
    void dbTotalMathRejectsOverDiscount() {
        var f = fixture();
        var order = placeStacked(f, suffix());

        assertThatThrownBy(() -> jdbc.sql(
            "UPDATE orders.orders SET admin_discount_amount = subtotal, total = shipping_fee - discount_amount WHERE id = :id"
        ).param("id", order.id()).update())
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void adminOrderDetailExposesAdminVoucher() {
        var f = fixture();
        var order = placeStacked(f, suffix());

        var detail = orderService.getForAdmin(order.id());

        assertThat(detail.adminDiscountAmount()).isEqualTo(45_000L);
        assertThat(detail.adminVoucherCode()).isEqualTo(order.adminVoucherCode());
    }

    private record Delivered(Fixture f, OrderResponse order, String txnRef) {
    }

    private Delivered placePaidAndDelivered() {
        var f = fixture();
        var s = suffix();
        createShopVoucher(f.ownerId(), f.shopId(), "SHOPV" + s);
        createAdminVoucher("ADM" + s, 0L);
        var order = orderService.checkout(
            f.buyerId(),
            new CheckoutRequest(
                f.shopId(),
                List.of(new CheckoutItemRequest(f.variantId(), 2)),
                "A",
                "0900000000",
                "HN",
                PaymentMethod.VIETQR,
                "SHOPV" + s,
                "ADM" + s
            )
        );
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());
        var transfer = paymentFlow.processIncomingTransfer("CK " + txnRef, order.total(), "FT-" + txnRef, "{}");
        assertThat(transfer.outcome()).isEqualTo(TransferOutcome.SUCCESS);
        orderService.confirm(f.ownerId(), order.id());
        orderService.ship(f.ownerId(), order.id());
        orderService.deliver(f.ownerId(), order.id());
        return new Delivered(f, order, txnRef);
    }

    private UUID createReturn(Delivered d) {
        return returnRequestService.create(
            d.f().buyerId(),
            d.order().id(),
            new CreateReturnRequest("DAMAGED", "Loi duong may", List.of())
        ).id();
    }

    @Test
    void settlementGrossIgnoresAdminDiscount() {
        var d = placePaidAndDelivered();

        var settlement = settlements.findByOrderId(d.order().id()).orElseThrow();
        assertThat(settlement.getGrossAmount()).isEqualTo(450_000L);
    }

    @Test
    void refundCapIsAmountBuyerPaid() {
        var d = placePaidAndDelivered();
        var returnId = createReturn(d);

        assertThatThrownBy(() -> returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("REFUND", 405_001L, "too much")
        ))
            .isInstanceOfSatisfying(
                ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST)
            );

        var approved = returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("REFUND", 405_000L, "ok")
        );
        assertThat(approved.status()).isEqualTo("APPROVED");
    }

    @Test
    void fullRefundOfAdminVoucherOrderCancelsSettlement() {
        var d = placePaidAndDelivered();
        var returnId = createReturn(d);

        returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("REFUND", 405_000L, "full")
        );
        returnRequestService.complete(d.f().ownerId(), returnId, "received");

        var settlement = settlements.findByOrderId(d.order().id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.CANCELLED);
        var session = paymentFlow.getSessionForViewer(d.f().buyerId(), false, d.txnRef());
        assertThat(session.refundStatus()).isEqualTo("PENDING");
        assertThat(session.refundAmount()).isEqualTo(405_000L);
    }

    @Test
    void partialRefundDeductsRefundAmount() {
        var d = placePaidAndDelivered();
        var returnId = createReturn(d);

        returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("REFUND", 100_000L, "partial")
        );
        returnRequestService.complete(d.f().ownerId(), returnId, "received");

        var settlement = settlements.findByOrderId(d.order().id()).orElseThrow();
        assertThat(settlement.getGrossAmount()).isEqualTo(350_000L);
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.RELEASED);
    }

    @Test
    void refundWithoutAmountDefaultsToAmountBuyerPaid() {
        var d = placePaidAndDelivered();
        var returnId = createReturn(d);

        returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("REFUND", null, "default")
        );
        returnRequestService.complete(d.f().ownerId(), returnId, "received");

        var settlement = settlements.findByOrderId(d.order().id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.CANCELLED);
        var session = paymentFlow.getSessionForViewer(d.f().buyerId(), false, d.txnRef());
        assertThat(session.refundAmount()).isEqualTo(405_000L);
    }

    private Delivered placeFullyCoveredAndDelivered() {
        var f = fixture();
        var code = "FULL" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 250_000L, 0L, null);
        var order = orderService.checkout(
            f.buyerId(),
            new CheckoutRequest(
                f.shopId(),
                List.of(new CheckoutItemRequest(f.variantId(), 1)),
                "A",
                "0900000000",
                "HN",
                PaymentMethod.VIETQR,
                null,
                code
            )
        );
        assertThat(order.adminDiscountAmount()).isEqualTo(250_000L);
        var txnRef = Objects.requireNonNull(order.paymentTxnRef());
        var transfer = paymentFlow.processIncomingTransfer("CK " + txnRef, order.total(), "FT-" + txnRef, "{}");
        assertThat(transfer.outcome()).isEqualTo(TransferOutcome.SUCCESS);
        orderService.confirm(f.ownerId(), order.id());
        orderService.ship(f.ownerId(), order.id());
        orderService.deliver(f.ownerId(), order.id());
        return new Delivered(f, order, txnRef);
    }

    @Test
    void exchangeOnFullyPlatformFundedOrderReleasesSettlement() {
        var d = placeFullyCoveredAndDelivered();
        var returnId = createReturn(d);

        returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("EXCHANGE", null, "exchange")
        );
        returnRequestService.complete(d.f().ownerId(), returnId, "received");

        var settlement = settlements.findByOrderId(d.order().id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.RELEASED);
        assertThat(settlement.getGrossAmount()).isEqualTo(250_000L);
    }

    @Test
    void refundWithoutAmountOnFullyPlatformFundedOrderCancelsSettlementAndRefundsBuyerPaidTotal() {
        var d = placeFullyCoveredAndDelivered();
        var returnId = createReturn(d);

        returnRequestService.approve(
            d.f().ownerId(), returnId, new ApproveReturnRequest("REFUND", null, "full")
        );
        returnRequestService.complete(d.f().ownerId(), returnId, "received");

        var settlement = settlements.findByOrderId(d.order().id()).orElseThrow();
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.CANCELLED);
        var session = paymentFlow.getSessionForViewer(d.f().buyerId(), false, d.txnRef());
        // Admin voucher phủ toàn bộ tiền hàng (250_000) — buyer chỉ tự trả 30_000 phí ship,
        // refund mặc định = tổng đã trả nên hoàn đúng phần buyer đã trả.
        assertThat(session.refundAmount()).isEqualTo(30_000L);
    }

    private record Shops(UUID owner1, UUID shop1, UUID variant1, UUID owner2, UUID shop2, UUID variant2) {
    }

    private Shops twoShops() {
        var owner1 = createUser();
        var owner2 = createUser();
        var shop1 = createApprovedShop(owner1, "adm-c1");
        var shop2 = createApprovedShop(owner2, "adm-c2");
        var variant1 = createVariant(owner1, shop1, "c1", 150_000L, 20);
        var variant2 = createVariant(owner2, shop2, "c2", 200_000L, 20);
        return new Shops(owner1, shop1, variant1, owner2, shop2, variant2);
    }

    private void fillCart(UUID buyer, Shops s) {
        cartService.addItem(buyer, new CartItemRequest(s.variant1(), 2));
        cartService.addItem(buyer, new CartItemRequest(s.variant2(), 1));
    }

    private CartCheckoutRequest cartRequest(PaymentMethod method, Map<UUID, String> admin) {
        return new CartCheckoutRequest("An", "0901234567", "Ha Noi", null, method, null, admin);
    }

    private void placeSingleUse(String code) {
        var other = fixture();
        orderService.checkout(other.buyerId(), new CheckoutRequest(
            other.shopId(),
            List.of(new CheckoutItemRequest(other.variantId(), 1)),
            "A", "0900000000", "HN", PaymentMethod.COD, null, code
        ));
    }

    @Test
    void previewAppliesAdminVoucherPerShopAgainstCartSubtotal() {
        var s = twoShops();
        var buyer = createUser();
        fillCart(buyer, s);
        var code = "PRV" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 30_000L, 450_000L, null);

        var p = cartService.previewCheckout(
            buyer,
            new CheckoutPreviewRequest(null, null, Map.of(s.shop1(), code, s.shop2(), code))
        );

        assertThat(p.shops()).hasSize(2).allSatisfy(shop -> {
            assertThat(shop.adminDiscountAmount()).isEqualTo(30_000L);
            assertThat(shop.adminVoucherError()).isNull();
            assertThat(shop.adminVoucherCode()).isEqualTo(code);
        });
        assertThat(p.adminDiscountAmount()).isEqualTo(60_000L);
        assertThat(p.total()).isEqualTo(p.subtotal() + p.shippingFee() - p.discountAmount() - 60_000L);
    }

    @Test
    void previewFlagsShopsBeyondRemainingUses() {
        var s = twoShops();
        var code = "LIM" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, 2);
        placeSingleUse(code);
        assertThat(usedCount(code)).isEqualTo(1);

        var buyer = createUser();
        fillCart(buyer, s);
        var p = cartService.previewCheckout(
            buyer,
            new CheckoutPreviewRequest(null, null, Map.of(s.shop1(), code, s.shop2(), code))
        );

        assertThat(p.shops().get(0).adminVoucherError()).isNull();
        assertThat(p.shops().get(0).adminDiscountAmount()).isEqualTo(10_000L);
        assertThat(p.shops().get(1).adminVoucherError())
            .isEqualTo("Mã giảm giá sàn không còn đủ lượt cho đơn này");
        assertThat(p.shops().get(1).adminDiscountAmount()).isZero();
        assertThat(p.adminDiscountAmount()).isEqualTo(10_000L);
    }

    @Test
    void multiShopCheckoutConsumesOneUsePerOrder() {
        var s = twoShops();
        var buyer = createUser();
        fillCart(buyer, s);
        var code = "MUL" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);

        var placed = cartService.checkout(
            buyer,
            cartRequest(PaymentMethod.COD, Map.of(s.shop1(), code, s.shop2(), code.toLowerCase(Locale.ROOT)))
        );

        assertThat(placed).hasSize(2).allSatisfy(o -> {
            assertThat(o.adminVoucherCode()).isEqualTo(code);
            assertThat(o.adminDiscountAmount()).isEqualTo(10_000L);
        });
        assertThat(usedCount(code)).isEqualTo(2);
    }

    @Test
    void multiShopOverLimitRollsBackEverything() {
        var s = twoShops();
        var code = "OVR" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, 3);
        placeSingleUse(code);
        placeSingleUse(code);
        assertThat(usedCount(code)).isEqualTo(2);

        var buyer = createUser();
        fillCart(buyer, s);
        var request = cartRequest(PaymentMethod.COD, Map.of(s.shop1(), code, s.shop2(), code));

        assertThatThrownBy(() -> cartService.checkout(buyer, request))
            .isInstanceOfSatisfying(
                ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)
            );
        assertThat(orderService.getMine(buyer)).isEmpty();
        assertThat(usedCount(code)).isEqualTo(2);
        assertThat(cartService.getCart(buyer).items()).hasSize(2);
    }

    @Test
    void vietQrSessionAmountIncludesAdminDiscount() {
        var s = twoShops();
        var buyer = createUser();
        fillCart(buyer, s);
        var code = "QR" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);

        var placed = cartService.checkout(
            buyer,
            cartRequest(PaymentMethod.VIETQR, Map.of(s.shop1(), code, s.shop2(), code))
        );

        var sum = placed.stream().mapToLong(OrderResponse::total).sum();
        var txnRef = Objects.requireNonNull(placed.getFirst().paymentTxnRef());
        assertThat(paymentTransactions.findByTxnRef(txnRef).orElseThrow().getAmount()).isEqualTo(sum);
        assertThat(sum).isEqualTo(500_000L + 60_000L - 20_000L);
    }

    @Test
    void concurrentCheckoutsWithShopAndAdminVouchersDoNotDeadlock() throws Exception {
        var s = twoShops();
        var suffix = suffix();
        createShopVoucher(s.owner1(), s.shop1(), "CA" + suffix);
        createShopVoucher(s.owner2(), s.shop2(), "CB" + suffix);
        var code = "DL" + suffix;
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);

        var buyers = List.of(createUser(), createUser());
        for (var buyer : buyers) {
            fillCart(buyer, s);
        }

        var readyLatch = new CountDownLatch(2);
        var startLatch = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<?>>();
            for (var buyer : buyers) {
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    startLatch.await(10, TimeUnit.SECONDS);
                    return cartService.checkout(
                        buyer,
                        new CartCheckoutRequest(
                            "An", "0901234567", "Ha Noi", null, PaymentMethod.COD,
                            Map.of(s.shop1(), "CA" + suffix, s.shop2(), "CB" + suffix),
                            Map.of(s.shop1(), code, s.shop2(), code)
                        )
                    );
                }));
            }
            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            for (var future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
            assertThat(usedCount(code)).isEqualTo(4);
        } finally {
            executor.shutdownNow();
        }
    }

    @RepeatedTest(3)
    void concurrentCheckoutsWithCrossingAdminCodesDoNotDeadlock() throws Exception {
        var s = twoShops();
        var suffix = suffix();
        createShopVoucher(s.owner1(), s.shop1(), "XA" + suffix);
        createShopVoucher(s.owner2(), s.shop2(), "XB" + suffix);
        var codeX = "CX" + suffix;
        var codeY = "CY" + suffix;
        createAdminVoucher(codeX, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);
        createAdminVoucher(codeY, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);

        var buyer1 = createUser();
        var buyer2 = createUser();
        fillCart(buyer1, s);
        fillCart(buyer2, s);
        var shopVouchers = Map.of(s.shop1(), "XA" + suffix, s.shop2(), "XB" + suffix);
        var requests = List.of(
            Map.entry(buyer1, Map.of(s.shop1(), codeX, s.shop2(), codeY)),
            Map.entry(buyer2, Map.of(s.shop1(), codeY, s.shop2(), codeX))
        );

        var readyLatch = new CountDownLatch(2);
        var startLatch = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<?>>();
            for (var entry : requests) {
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    startLatch.await(10, TimeUnit.SECONDS);
                    return cartService.checkout(
                        entry.getKey(),
                        new CartCheckoutRequest(
                            "An", "0901234567", "Ha Noi", null, PaymentMethod.COD,
                            shopVouchers,
                            entry.getValue()
                        )
                    );
                }));
            }
            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            for (var future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
            assertThat(usedCount(codeX)).isEqualTo(2);
            assertThat(usedCount(codeY)).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Connection riêng ngoài pool Hikari (pool test chỉ có 2 connection, đã dành cho checkout và hủy đơn).
     */
    private Connection openDirectConnection() throws SQLException {
        return DriverManager.getConnection(
            connectionDetails.getJdbcUrl(),
            connectionDetails.getUsername(),
            connectionDetails.getPassword()
        );
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            result.next();
            return result.getInt(1);
        }
    }

    /**
     * Chờ tới khi có backend bị {@code blockerPid} chặn, trả về pid của backend đó.
     */
    private static int awaitBackendBlockedBy(Connection monitor, int blockerPid)
        throws SQLException, InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        try (var query = monitor.prepareStatement("""
                SELECT pid
                FROM pg_stat_activity
                WHERE ? = ANY(pg_blocking_pids(pid))
                ORDER BY pid
                LIMIT 1
                """)) {
            query.setInt(1, blockerPid);
            while (System.nanoTime() < deadline) {
                try (var result = query.executeQuery()) {
                    if (result.next()) {
                        return result.getInt(1);
                    }
                }
                Thread.sleep(20);
            }
        }
        throw new AssertionError("No backend became blocked by pid " + blockerPid);
    }

    /**
     * Ép đúng thứ tự chen ngang gây deadlock nếu hủy đơn nhả voucher shop trước voucher sàn:
     * checkout giữ khóa mã sàn X (khóa sẵn cho cả giỏ) rồi bị chặn ở tồn kho shop 1;
     * trong lúc đó đơn cũ (dùng voucher shop S của shop 2 + mã sàn X) bị hủy;
     * nhả chặn thì checkout đi tiếp sang shop 2 và cần khóa S.
     */
    @RepeatedTest(3)
    void checkoutAgainstCancelOfOrderSharingVouchersDoesNotDeadlock() throws Exception {
        var s = twoShops();
        var suffix = suffix();
        var shopCode = "DS" + suffix;
        createShopVoucher(s.owner2(), s.shop2(), shopCode);
        var adminCode = "DX" + suffix;
        createAdminVoucher(adminCode, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);

        var otherBuyer = createUser();
        var existing = orderService.checkout(
            otherBuyer,
            new CheckoutRequest(
                s.shop2(),
                List.of(new CheckoutItemRequest(s.variant2(), 1)),
                "A", "0900000000", "HN", PaymentMethod.COD,
                shopCode,
                adminCode
            )
        );
        assertThat(existing.voucherId()).isNotNull();
        assertThat(existing.adminVoucherId()).isNotNull();
        assertThat(usedCount(adminCode)).isEqualTo(1);

        var buyer = createUser();
        cartService.addItem(buyer, new CartItemRequest(s.variant1(), 1));
        cartService.addItem(buyer, new CartItemRequest(s.variant2(), 1));

        var executor = Executors.newFixedThreadPool(2);
        try (var gate = openDirectConnection(); var monitor = openDirectConnection()) {
            gate.setAutoCommit(false);
            var gatePid = backendPid(gate);
            try (var lock = gate.prepareStatement("SELECT id FROM catalog.product_variant WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, s.variant1());
                lock.executeQuery().close();
            }

            Future<List<OrderResponse>> checkout = executor.submit(() -> cartService.checkout(
                buyer,
                new CartCheckoutRequest(
                    "An", "0901234567", "Ha Noi", null, PaymentMethod.COD,
                    Map.of(s.shop2(), shopCode),
                    Map.of(s.shop1(), adminCode, s.shop2(), adminCode)
                )
            ));
            var checkoutPid = awaitBackendBlockedBy(monitor, gatePid);

            Future<OrderResponse> cancel = executor.submit(() -> orderService.cancel(otherBuyer, existing.id()));
            awaitBackendBlockedBy(monitor, checkoutPid);

            gate.rollback();

            var placed = checkout.get(30, TimeUnit.SECONDS);
            var cancelled = cancel.get(30, TimeUnit.SECONDS);
            assertThat(placed).hasSize(2);
            // Shop 1 phải được xử lý trước (giữ mã sàn, chưa giữ voucher shop) thì test mới ép được deadlock.
            assertThat(placed.getFirst().shopId()).isEqualTo(s.shop1());
            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            assertThat(usedCount(adminCode)).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void paymentExpiryReleasesAdminVoucherUsage() {
        var f = fixture();
        var code = "EXP" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);
        var order = orderService.checkout(
            f.buyerId(),
            new CheckoutRequest(
                f.shopId(),
                List.of(new CheckoutItemRequest(f.variantId(), 1)),
                "A", "0900000000", "HN", PaymentMethod.VIETQR,
                null,
                code
            )
        );
        assertThat(order.status()).isEqualTo("AWAITING_PAYMENT");
        assertThat(usedCount(code)).isEqualTo(1);

        var expired = orderService.systemExpireAwaitingPaymentOrder(order.id());

        assertThat(expired).isTrue();
        assertThat(orderService.getDetail(f.buyerId(), order.id()).status()).isEqualTo("CANCELLED");
        assertThat(usedCount(code)).isZero();
    }

    @Test
    void checkoutIgnoresNullAdminVoucherEntry() {
        var s = twoShops();
        var buyer = createUser();
        fillCart(buyer, s);
        var code = "NL" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, null);
        var admin = new HashMap<UUID, @Nullable String>();
        admin.put(s.shop1(), code);
        admin.put(s.shop2(), null);

        var placed = cartService.checkout(
            buyer,
            new CartCheckoutRequest(
                "An", "0901234567", "Ha Noi", null, PaymentMethod.COD,
                null, castAdmin(admin)
            )
        );

        assertThat(placed).hasSize(2);
        assertThat(usedCount(code)).isEqualTo(1);
    }

    @SuppressWarnings({"unchecked", "NullAway"})
    private static Map<UUID, String> castAdmin(Map<UUID, @Nullable String> m) {
        return (Map<UUID, String>) (Map<UUID, ?>) m;
    }

    @Test
    void concurrentLastUseOnlyOneBuyerWins() throws Exception {
        var f = fixture();
        var code = "LAST" + suffix();
        createAdminVoucher(code, VoucherDiscountType.FIXED_AMOUNT, 10_000L, 0L, 1);
        var buyers = List.of(createUser(), createUser());
        for (var buyer : buyers) {
            cartService.addItem(buyer, new CartItemRequest(f.variantId(), 1));
        }

        var readyLatch = new CountDownLatch(2);
        var startLatch = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<?>>();
            for (var buyer : buyers) {
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    startLatch.await(10, TimeUnit.SECONDS);
                    return cartService.checkout(
                        buyer,
                        cartRequest(PaymentMethod.COD, Map.of(f.shopId(), code))
                    );
                }));
            }
            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            var successes = 0;
            var failures = new ArrayList<Throwable>();
            for (var future : futures) {
                try {
                    future.get(30, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException ex) {
                    failures.add(ex.getCause());
                }
            }
            assertThat(successes).isEqualTo(1);
            assertThat(failures).hasSize(1);
            assertThat(failures.getFirst()).isInstanceOfSatisfying(
                ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)
            );
            assertThat(usedCount(code)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }
}
