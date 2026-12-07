package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutItemRequest;
import com.minhnbnt.fashionstore.dto.order.CheckoutRequest;
import com.minhnbnt.fashionstore.dto.order.OrderResponse;
import com.minhnbnt.fashionstore.dto.voucher.CreateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.CreateShopVoucherRequest;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.features.voucher.repository.AdminVoucherRepository;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import com.minhnbnt.fashionstore.features.voucher.service.VoucherService;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherProductScope;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import com.minhnbnt.fashionstore.test.ProductTestFixtures;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=OrderAdminVoucherIntegrationTest")
class OrderAdminVoucherIntegrationTest {

    @Autowired
    private OrderService orderService;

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
        var now = clock.instant();
        adminVoucherService.create(
            createUser(),
            new CreateAdminVoucherRequest(
                code,
                "Platform " + code,
                "",
                VoucherDiscountType.PERCENTAGE,
                10L,
                null,
                minOrderSubtotal,
                VoucherVisibility.PUBLIC,
                null,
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
        var stock = jdbc.sql("SELECT stock_quantity FROM product_variant WHERE id = :id")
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
            "UPDATE orders SET admin_discount_amount = subtotal, total = shipping_fee - discount_amount WHERE id = :id"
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
}
