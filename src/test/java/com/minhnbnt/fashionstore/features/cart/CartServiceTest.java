package com.minhnbnt.fashionstore.features.cart;

import com.minhnbnt.fashionstore.test.ProductTestFixtures;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.cart.CartCheckoutRequest;
import com.minhnbnt.fashionstore.dto.cart.CartItemRequest;
import com.minhnbnt.fashionstore.dto.cart.CartItemResponse;
import com.minhnbnt.fashionstore.dto.cart.CheckoutBlockedItem;
import com.minhnbnt.fashionstore.dto.cart.CheckoutPreviewRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.UpdateProductRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.shop.CreateShopRequest;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductRepository;
import com.minhnbnt.fashionstore.features.catalog.repository.ProductVariantRepository;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.Product;
import com.minhnbnt.fashionstore.model.ProductVariant;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=CartServiceTest")
class CartServiceTest {

    @Autowired

    private UploadRepository uploads;


    @Autowired
    private CartService carts;

    @Autowired
    private OrderService orders;

    @Autowired
    private CatalogService catalog;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private ProductRepository products;

    @Autowired
    private ProductVariantRepository variants;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "U"));
        return id;
    }

    private UUID approvedShop(UUID ownerId, String slug) {
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        shops.setTrusted(adminId, shop.id(), true);
        return shop.id();
    }

    private UUID pendingShop(UUID ownerId, String slug) {
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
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
                List.of(new CreateVariantRequest(sku, "M", "Den", 100000L, null, stock, true))
            )
        );
        var detail = catalog.getDetail(created.id());
        return detail.variants().get(0).id();
    }

    private UUID hiddenVariantInShop(UUID ownerId, UUID shopId, String slug, String sku) {
        var created = catalog.createProduct(
            ownerId,
            shopId,
            ProductTestFixtures.request(
                "Ao " + slug,
                slug,
                null,
                null,
                List.of(new CreateVariantRequest(sku, "M", "Den", 100000L, null, 10, true))
            )
        );
        catalog.updateProduct(
            ownerId, shopId, created.id(), new UpdateProductRequest(null, null, null, "HIDDEN", null)
        );
        return variants.findByProductIdOrderByCreatedAtAsc(created.id()).get(0).getId();
    }

    private UUID variantInPendingShop(UUID shopId, String slug, String sku) {
        var product = products.save(Product.create(shopId, null, "Ao " + slug, slug, ""));
        var variant = variants.save(
            ProductVariant.create(shopId, product.getId(), sku, "M", "Den", 100000L, null, 10, true)
        );
        return variant.getId();
    }

    private static void assertStatus(ResponseStatusException e, HttpStatus status) {
        assertThat(e.getStatusCode()).isEqualTo(status);
    }

    private static CartCheckoutRequest shipping() {
        return new CartCheckoutRequest("An", "0901", "Ha Noi", null);
    }

    private static CartCheckoutRequest shipping(List<UUID> variantIds) {
        return new CartCheckoutRequest("An", "0901", "Ha Noi", variantIds);
    }

    @Test
    void addItemCreatesCartAndMergesQuantity() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-a");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-a", "SKU-CART-A", 10);

        carts.addItem(buyerId, new CartItemRequest(variantId, 2));
        var cart = carts.addItem(buyerId, new CartItemRequest(variantId, 3));

        assertThat(cart.items()).hasSize(1);
        assertThat(cart.items().get(0).quantity()).isEqualTo(5);
        assertThat(cart.subtotal()).isEqualTo(500000L);
    }

    @Test
    void addItemRejectsOutOfStockVariant() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-oos");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-oos", "SKU-CART-OOS", 0);

        assertThatThrownBy(() -> carts.addItem(buyerId, new CartItemRequest(variantId, 1)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));

        assertThat(carts.getCart(buyerId).items()).isEmpty();
    }

    @Test
    void addItemRejectsQuantityExceedingStock() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-over1");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-over1", "SKU-CART-OVER1", 3);

        assertThatThrownBy(() -> carts.addItem(buyerId, new CartItemRequest(variantId, 4)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));

        assertThat(carts.getCart(buyerId).items()).isEmpty();
    }

    @Test
    void addItemRejectsMergedQuantityExceedingStock() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-over2");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-over2", "SKU-CART-OVER2", 3);
        carts.addItem(buyerId, new CartItemRequest(variantId, 2));

        assertThatThrownBy(() -> carts.addItem(buyerId, new CartItemRequest(variantId, 2)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));

        var cart = carts.getCart(buyerId);
        assertThat(cart.items()).hasSize(1);
        assertThat(cart.items().get(0).quantity()).isEqualTo(2);
    }

    @Test
    void updateQuantityRejectsQuantityExceedingStock() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-upd-over");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-upd-over", "SKU-CART-UPD-OVER", 3);
        carts.addItem(buyerId, new CartItemRequest(variantId, 2));

        assertThatThrownBy(() -> carts.updateQuantity(buyerId, variantId, 4))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));

        assertThat(carts.getCart(buyerId).items().get(0).quantity()).isEqualTo(2);
    }

    @Test
    void updateQuantityRejectsOutOfStockVariant() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-upd-oos");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-upd-oos", "SKU-CART-UPD-OOS", 2);
        carts.addItem(buyerId, new CartItemRequest(variantId, 2));
        jdbc.sql("UPDATE catalog.product_variant SET stock_quantity = 0 WHERE id = :id")
            .param("id", variantId)
            .update();

        assertThatThrownBy(() -> carts.updateQuantity(buyerId, variantId, 1))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));
    }

    @Test
    void addUnknownVariantFails() {
        var buyerId = mirroredUser();

        assertThatThrownBy(() -> carts.addItem(buyerId, new CartItemRequest(UUID.randomUUID(), 1)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.NOT_FOUND));
    }

    @Test
    void updateQuantityAndRemoveAndClear() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-b");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-b", "SKU-CART-B", 10);
        carts.addItem(buyerId, new CartItemRequest(variantId, 2));

        var updated = carts.updateQuantity(buyerId, variantId, 4);
        assertThat(updated.items().get(0).quantity()).isEqualTo(4);

        var removed = carts.removeItem(buyerId, variantId);
        assertThat(removed.items()).isEmpty();

        carts.addItem(buyerId, new CartItemRequest(variantId, 1));
        var cleared = carts.clear(buyerId);
        assertThat(cleared.items()).isEmpty();
    }

    @Test
    void updateMissingItemFails() {
        var buyerId = mirroredUser();

        assertThatThrownBy(() -> carts.updateQuantity(buyerId, UUID.randomUUID(), 2))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.NOT_FOUND));
    }

    @Test
    void checkoutSplitsPerShopAndEmptiesCart() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-c1");
        var shopB = approvedShop(ownerId, "shop-cart-c2");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-c1", "SKU-CART-C1", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-c2", "SKU-CART-C2", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));

        var placed = carts.checkout(buyerId, shipping());

        assertThat(placed).hasSize(2);
        assertThat(placed).extracting(order -> order.shopId()).containsExactlyInAnyOrder(shopA, shopB);
        assertThat(placed).extracting(order -> order.status()).containsOnly("PENDING");
        assertThat(carts.getCart(buyerId).items()).isEmpty();
    }

    @Test
    void checkoutChargesShippingPerShopOrder() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-fee1");
        var shopB = approvedShop(ownerId, "shop-cart-fee2");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-fee1", "SKU-CART-FEE1", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-fee2", "SKU-CART-FEE2", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 5));

        var placed = carts.checkout(buyerId, shipping());

        var feeByShop = placed.stream()
            .collect(java.util.stream.Collectors.toMap(order -> order.shopId(), order -> order.shippingFee()));
        assertThat(feeByShop).containsEntry(shopA, 30000L).containsEntry(shopB, 0L);
    }

    @Test
    void previewQuotesShippingPerShopWithoutPlacingOrders() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-pv1");
        var shopB = approvedShop(ownerId, "shop-cart-pv2");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-pv1", "SKU-CART-PV1", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-pv2", "SKU-CART-PV2", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 5));

        var preview = carts.previewCheckout(buyerId, new CheckoutPreviewRequest(null));

        assertThat(preview.shops()).hasSize(2);
        var quoteA = preview.shops().stream().filter(s -> s.shopId().equals(shopA)).findFirst().orElseThrow();
        assertThat(quoteA.itemCount()).isEqualTo(1);
        assertThat(quoteA.subtotal()).isEqualTo(100000L);
        assertThat(quoteA.shippingFee()).isEqualTo(30000L);
        assertThat(quoteA.freeShipApplied()).isFalse();
        assertThat(quoteA.amountToFreeShip()).isEqualTo(400000L);
        assertThat(quoteA.total()).isEqualTo(130000L);

        var quoteB = preview.shops().stream().filter(s -> s.shopId().equals(shopB)).findFirst().orElseThrow();
        assertThat(quoteB.shippingFee()).isZero();
        assertThat(quoteB.originalShippingFee()).isEqualTo(30000L);
        assertThat(quoteB.freeShipApplied()).isTrue();

        assertThat(preview.subtotal()).isEqualTo(600000L);
        assertThat(preview.shippingFee()).isEqualTo(30000L);
        assertThat(preview.total()).isEqualTo(630000L);
        assertThat(carts.getCart(buyerId).items()).hasSize(2);
    }

    @Test
    void previewOnlyQuotesSelectedItems() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-pv3");
        var shopB = approvedShop(ownerId, "shop-cart-pv4");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-pv3", "SKU-CART-PV3", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-pv4", "SKU-CART-PV4", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 2));
        carts.addItem(buyerId, new CartItemRequest(variantB, 1));

        var preview = carts.previewCheckout(buyerId, new CheckoutPreviewRequest(List.of(variantA)));

        assertThat(preview.shops()).extracting(s -> s.shopId()).containsExactly(shopA);
        assertThat(preview.subtotal()).isEqualTo(200000L);
        assertThat(preview.total()).isEqualTo(230000L);
    }

    @Test
    void checkoutBlockedOnSoldOutPlacesNothing() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-d");
        var soldOut = variantInShop(ownerId, shopId, "ao-cart-d1", "SKU-CART-D1", 1);
        var fine = variantInShop(ownerId, shopId, "ao-cart-d2", "SKU-CART-D2", 10);
        carts.addItem(buyerId, new CartItemRequest(soldOut, 1));
        carts.addItem(buyerId, new CartItemRequest(fine, 1));
        jdbc.sql("UPDATE catalog.product_variant SET stock_quantity = 0 WHERE id = :id")
            .param("id", soldOut)
            .update();

        assertThatThrownBy(() -> carts.checkout(buyerId, shipping()))
            .isInstanceOf(CartCheckoutBlockedException.class)
            .satisfies(e -> assertThat(((CartCheckoutBlockedException) e).getItems())
                .extracting(CheckoutBlockedItem::variantId)
                .containsExactly(soldOut));

        assertThat(orders.getMine(buyerId)).isEmpty();
        assertThat(carts.getCart(buyerId).items()).hasSize(2);
    }

    @Test
    void checkoutSelectedItemsOnlyKeepsRestInCart() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-g1");
        var shopB = approvedShop(ownerId, "shop-cart-g2");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-g1", "SKU-CART-G1", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-g2", "SKU-CART-G2", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));

        var placed = carts.checkout(buyerId, shipping(List.of(variantA)));

        assertThat(placed).hasSize(1);
        assertThat(placed.get(0).shopId()).isEqualTo(shopA);
        var remaining = carts.getCart(buyerId);
        assertThat(remaining.items()).extracting(CartItemResponse::variantId).containsExactly(variantB);
        assertThat(remaining.subtotal()).isEqualTo(200000L);
    }

    @Test
    void checkoutWithVariantNotInCartFails() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-h");
        var variantId = variantInShop(ownerId, shopId, "ao-cart-h", "SKU-CART-H", 10);
        carts.addItem(buyerId, new CartItemRequest(variantId, 1));

        assertThatThrownBy(() -> carts.checkout(buyerId, shipping(List.of(variantId, UUID.randomUUID()))))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.BAD_REQUEST));

        assertThat(orders.getMine(buyerId)).isEmpty();
        assertThat(carts.getCart(buyerId).items()).hasSize(1);
    }

    @Test
    void checkoutSelectedAcrossShopsSplitsAndKeepsRest() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-i1");
        var shopB = approvedShop(ownerId, "shop-cart-i2");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-i1", "SKU-CART-I1", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-i2", "SKU-CART-I2", 10);
        var leftOut = variantInShop(ownerId, shopA, "ao-cart-i3", "SKU-CART-I3", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));
        carts.addItem(buyerId, new CartItemRequest(leftOut, 1));

        var placed = carts.checkout(buyerId, shipping(List.of(variantA, variantB)));

        assertThat(placed).hasSize(2);
        assertThat(placed).extracting(order -> order.shopId()).containsExactlyInAnyOrder(shopA, shopB);
        assertThat(carts.getCart(buyerId).items())
            .extracting(CartItemResponse::variantId)
            .containsExactly(leftOut);
    }

    @Test
    void checkoutSelectedBlockedOnSoldOutPlacesNothing() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-j");
        var soldOut = variantInShop(ownerId, shopId, "ao-cart-j1", "SKU-CART-J1", 1);
        var fine = variantInShop(ownerId, shopId, "ao-cart-j2", "SKU-CART-J2", 10);
        var leftOut = variantInShop(ownerId, shopId, "ao-cart-j3", "SKU-CART-J3", 10);
        carts.addItem(buyerId, new CartItemRequest(soldOut, 1));
        carts.addItem(buyerId, new CartItemRequest(fine, 1));
        carts.addItem(buyerId, new CartItemRequest(leftOut, 1));
        jdbc.sql("UPDATE catalog.product_variant SET stock_quantity = 0 WHERE id = :id")
            .param("id", soldOut)
            .update();

        assertThatThrownBy(() -> carts.checkout(buyerId, shipping(List.of(soldOut, fine))))
            .isInstanceOf(CartCheckoutBlockedException.class)
            .satisfies(e -> assertThat(((CartCheckoutBlockedException) e).getItems())
                .extracting(CheckoutBlockedItem::variantId)
                .containsExactly(soldOut));

        assertThat(orders.getMine(buyerId)).isEmpty();
        assertThat(carts.getCart(buyerId).items()).hasSize(3);
    }

    @Test
    void checkoutWithEmptySelectionChecksEverything() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-k1");
        var shopB = approvedShop(ownerId, "shop-cart-k2");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-k1", "SKU-CART-K1", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-k2", "SKU-CART-K2", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));

        var placed = carts.checkout(buyerId, shipping(List.of()));

        assertThat(placed).hasSize(2);
        assertThat(placed).extracting(order -> order.shopId()).containsExactlyInAnyOrder(shopA, shopB);
        assertThat(carts.getCart(buyerId).items()).isEmpty();
    }

    @Test
    void checkoutWithDuplicateSelectionChecksItemOnce() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-l");
        var variantA = variantInShop(ownerId, shopId, "ao-cart-l1", "SKU-CART-L1", 10);
        var variantB = variantInShop(ownerId, shopId, "ao-cart-l2", "SKU-CART-L2", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));

        var placed = carts.checkout(buyerId, shipping(List.of(variantA, variantA)));

        assertThat(placed).hasSize(1);
        assertThat(carts.getCart(buyerId).items())
            .extracting(CartItemResponse::variantId)
            .containsExactly(variantB);
        assertThat(carts.getCart(buyerId).subtotal()).isEqualTo(200000L);
    }

    @Test
    void checkoutEmptyCartFails() {
        var buyerId = mirroredUser();

        assertThatThrownBy(() -> carts.checkout(buyerId, shipping()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.BAD_REQUEST));
    }

    @Test
    void checkoutBlockedForUnapprovedShop() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = pendingShop(ownerId, "shop-cart-e");
        var variantId = variantInPendingShop(shopId, "ao-cart-e", "SKU-CART-E");
        carts.addItem(buyerId, new CartItemRequest(variantId, 1));

        assertThatThrownBy(() -> carts.checkout(buyerId, shipping()))
            .isInstanceOf(CartCheckoutBlockedException.class)
            .satisfies(e -> assertThat(((CartCheckoutBlockedException) e).getItems())
                .extracting(CheckoutBlockedItem::variantId)
                .containsExactly(variantId));

        assertThat(orders.getMine(buyerId)).isEmpty();
    }

    @Test
    void checkoutBlockedForHiddenProduct() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-f");
        var variantId = hiddenVariantInShop(ownerId, shopId, "ao-cart-f", "SKU-CART-F");
        carts.addItem(buyerId, new CartItemRequest(variantId, 1));

        assertThatThrownBy(() -> carts.checkout(buyerId, shipping()))
            .isInstanceOf(CartCheckoutBlockedException.class)
            .satisfies(e -> assertThat(((CartCheckoutBlockedException) e).getItems())
                .extracting(CheckoutBlockedItem::variantId)
                .containsExactly(variantId));

        assertThat(orders.getMine(buyerId)).isEmpty();
    }

    @Test
    void cartCheckoutWithVietQrCreatesAwaitingPaymentOrdersAndSingleSharedQrSession() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-vqr-a");
        var shopB = approvedShop(ownerId, "shop-cart-vqr-b");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-vqr-a", "SKU-CART-VQR-A", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-vqr-b", "SKU-CART-VQR-B", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));

        var placed = carts.checkout(
            buyerId,
            new CartCheckoutRequest("An", "0901234567", "Ha Noi", null, PaymentMethod.VIETQR)
        );

        assertThat(placed).hasSize(2);
        assertThat(placed).extracting(order -> order.status()).containsOnly("AWAITING_PAYMENT");
        assertThat(placed).extracting(order -> order.paymentMethod()).containsOnly("VIETQR");
        assertThat(placed).extracting(order -> order.paymentStatus()).containsOnly("UNPAID");

        var txnRef = placed.get(0).paymentTxnRef();
        assertThat(txnRef).matches("^DHMQ[A-Z0-9]{10}$");
        assertThat(placed.get(1).paymentTxnRef()).isEqualTo(txnRef);

        var qrUrl = placed.get(0).paymentQrUrl();
        assertThat(qrUrl).contains("amount=360000").contains("addInfo=" + txnRef);
        assertThat(placed.get(1).paymentQrUrl()).isEqualTo(qrUrl);
        assertThat(placed.get(0).paymentExpiresAt()).isNotNull();
        assertThat(placed.get(1).paymentExpiresAt()).isEqualTo(placed.get(0).paymentExpiresAt());

        assertThat(catalog.findVariantById(variantA).orElseThrow().getStockQuantity()).isEqualTo(9);
        assertThat(catalog.findVariantById(variantB).orElseThrow().getStockQuantity()).isEqualTo(8);
        assertThat(carts.getCart(buyerId).items()).isEmpty();

        assertThat(orders.listSellerOrders(ownerId)).isEmpty();
        assertThat(orders.countByShop(shopA)).isZero();
        assertThat(orders.countByShop(shopB)).isZero();
    }

    @Test
    void cartCodCheckoutEnforcesCombinedCodMaxTotalLimit() {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopA = approvedShop(ownerId, "shop-cart-codlim-a");
        var shopB = approvedShop(ownerId, "shop-cart-codlim-b");
        var variantA = variantInShop(ownerId, shopA, "ao-cart-codlim-a", "SKU-CART-CODLIM-A", 10);
        var variantB = variantInShop(ownerId, shopB, "ao-cart-codlim-b", "SKU-CART-CODLIM-B", 10);
        carts.addItem(buyerId, new CartItemRequest(variantA, 1));
        carts.addItem(buyerId, new CartItemRequest(variantB, 2));

        jdbc.sql("UPDATE settings.system_setting SET value = '300000' WHERE key = 'order.cod_max_total'").update();
        try {
            assertThatThrownBy(() -> carts.checkout(
                buyerId,
                new CartCheckoutRequest("An", "0901234567", "Ha Noi", null, PaymentMethod.COD)
            ))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertStatus((ResponseStatusException) e, HttpStatus.CONFLICT));
        } finally {
            jdbc.sql("UPDATE settings.system_setting SET value = '10000000' WHERE key = 'order.cod_max_total'").update();
        }
    }

    /**
     * Audit 2026-12-05 mục đỏ: addItem phải xử lý được World thật — một transaction khác
     * giữ dòng (cart_id, variant_id) chưa commit khiến SELECT không thấy, INSERT của mình
     * bị chặn trên unique index. Code cũ (check-then-insert) nổ DataIntegrityViolation;
     * upsert nguyên tử thì gộp quantity. Kết thúc phải còn MỘT dòng, quantity = tổng.
     */
    @Test
    void addItemMergesWhenConflictingRowCommitsMidFlight() throws Exception {
        var ownerId = mirroredUser();
        var buyerId = mirroredUser();
        var shopId = approvedShop(ownerId, "shop-cart-race");
        // variant phụ chỉ để tạo giỏ (không đụng khóa đang xét), variant đích do holder giữ khóa.
        var otherVariantId = variantInShop(ownerId, shopId, "ao-cart-race-0", "SKU-CART-RACE-0", 10);
        var variantId = variantInShop(ownerId, shopId, "ao-cart-race", "SKU-CART-RACE", 10);

        carts.addItem(buyerId, new CartItemRequest(otherVariantId, 1));
        var cartId = jdbc.sql("SELECT id FROM cart.cart WHERE buyer_id = :buyerId")
            .param("buyerId", buyerId)
            .query(UUID.class)
            .single();

        var holderReady = new CountDownLatch(1);
        var releaseHolder = new CountDownLatch(1);
        var addItemError = new AtomicReference<Exception>();

        // Thread giữ khoá: INSERT dòng (cart, variant) chưa commit — findBy của addItem không thấy nó.
        // Virtual thread: thread gần như cả đời chỉ chặn DB/latch — đúng việc của nó.
        var txTemplate = new TransactionTemplate(transactionManager);
        var holder = Thread.ofVirtual().name("cart-holder").start(() -> txTemplate.executeWithoutResult(status -> {
            jdbc.sql("""
                INSERT INTO cart.cart_item (id, cart_id, variant_id, quantity, price_at_added)
                VALUES (:id, :cartId, :variantId, 5, 100000)
                """)
                .param("id", UUID.randomUUID())
                .param("cartId", cartId)
                .param("variantId", variantId)
                .update();
            holderReady.countDown();
            try {
                releaseHolder.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        assertThat(holderReady.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        // addItem chạy trong lúc khoá đang giữ: đọc không thấy dòng chưa commit → INSERT
        // bị chặn trên unique index cho đến khi holder commit → code cũ nổ conflict, upsert thì gộp.
        var adder = Thread.ofVirtual().name("cart-adder").start(() -> {
            try {
                carts.addItem(buyerId, new CartItemRequest(variantId, 2));
            } catch (Exception e) {
                addItemError.set(e);
            }
        });
        Thread.sleep(500); // cho addItem kịp qua findBy rồi chặn ở INSERT trước khi holder commit
        releaseHolder.countDown();
        holder.join(10_000);
        adder.join(10_000);

        assertThat(addItemError.get()).isNull();

        var rows = jdbc.sql("SELECT quantity FROM cart.cart_item WHERE cart_id = :cartId AND variant_id = :variantId")
            .param("cartId", cartId)
            .param("variantId", variantId)
            .query(Integer.class)
            .list();

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).isEqualTo(7); // 5 (holder) + 2 (addItem)
    }
}
