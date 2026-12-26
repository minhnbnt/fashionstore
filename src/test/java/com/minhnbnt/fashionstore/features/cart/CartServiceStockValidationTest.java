package com.minhnbnt.fashionstore.features.cart;

import com.minhnbnt.fashionstore.dto.cart.CartItemRequest;
import com.minhnbnt.fashionstore.features.cart.repository.CartItemRepository;
import com.minhnbnt.fashionstore.features.cart.repository.CartRepository;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.payment.PaymentGatewayService;
import com.minhnbnt.fashionstore.features.payment.PaymentTransactionService;
import com.minhnbnt.fashionstore.features.shipping.ShippingFeeService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import com.minhnbnt.fashionstore.features.voucher.service.VoucherService;
import com.minhnbnt.fashionstore.model.Cart;
import com.minhnbnt.fashionstore.model.CartItem;
import com.minhnbnt.fashionstore.model.Product;
import com.minhnbnt.fashionstore.model.ProductVariant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartServiceStockValidationTest {

    @Mock
    private CartRepository carts;

    @Mock
    private CartItemRepository items;

    @Mock
    private CatalogService catalog;

    @Mock
    private ShopService shops;

    @Mock
    private OrderService orders;

    @Mock
    private UploadRepository uploads;

    @Mock
    private S3UrlService s3Urls;

    @Mock
    private ShippingFeeService shipping;

    @Mock
    private PaymentGatewayService paymentGateways;

    @Mock
    private PaymentTransactionService paymentTransactions;

    @Mock
    private VoucherService vouchers;

    @Mock
    private AdminVoucherService adminVouchers;

    private CartService service;

    @BeforeEach
    void setUp() {
        service = new CartService(
            carts,
            items,
            catalog,
            shops,
            orders,
            uploads,
            s3Urls,
            shipping,
            paymentGateways,
            paymentTransactions,
            vouchers,
            adminVouchers
        );
    }

    private static ProductVariant variant(UUID shopId, UUID productId, int stock) {
        return ProductVariant.create(shopId, productId, "SKU-1", "M", "Den", 100000L, null, stock, true);
    }

    @Test
    void addItemRejectsOutOfStockVariant() {
        var buyerId = UUID.randomUUID();
        var variant = variant(UUID.randomUUID(), UUID.randomUUID(), 0);
        when(catalog.findVariantById(variant.getId())).thenReturn(Optional.of(variant));

        assertThatThrownBy(() -> service.addItem(buyerId, new CartItemRequest(variant.getId(), 1)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(items, never()).upsertAddItem(any(), any(), any(), anyInt(), anyLong(), any());
    }

    @Test
    void addItemRejectsQuantityExceedingStock() {
        var buyerId = UUID.randomUUID();
        var variant = variant(UUID.randomUUID(), UUID.randomUUID(), 3);
        when(catalog.findVariantById(variant.getId())).thenReturn(Optional.of(variant));

        assertThatThrownBy(() -> service.addItem(buyerId, new CartItemRequest(variant.getId(), 4)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(items, never()).upsertAddItem(any(), any(), any(), anyInt(), anyLong(), any());
    }

    @Test
    void addItemRejectsMergedQuantityExceedingStock() {
        var buyerId = UUID.randomUUID();
        var cart = Cart.create(buyerId);
        var variant = variant(UUID.randomUUID(), UUID.randomUUID(), 3);
        var merged = CartItem.create(cart.getId(), variant.getId(), 4, 100000L);

        when(catalog.findVariantById(variant.getId())).thenReturn(Optional.of(variant));
        when(carts.findByBuyerId(buyerId)).thenReturn(Optional.of(cart));
        when(items.findByCartIdOrderByCreatedAtAsc(cart.getId())).thenReturn(List.of(merged));

        assertThatThrownBy(() -> service.addItem(buyerId, new CartItemRequest(variant.getId(), 2)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void updateQuantityRejectsQuantityExceedingStock() {
        var buyerId = UUID.randomUUID();
        var cart = Cart.create(buyerId);
        var variant = variant(UUID.randomUUID(), UUID.randomUUID(), 3);
        var existing = CartItem.create(cart.getId(), variant.getId(), 2, 100000L);

        when(carts.findByBuyerId(buyerId)).thenReturn(Optional.of(cart));
        when(items.findByCartIdAndVariantId(cart.getId(), variant.getId())).thenReturn(Optional.of(existing));
        when(catalog.findVariantById(variant.getId())).thenReturn(Optional.of(variant));

        assertThatThrownBy(() -> service.updateQuantity(buyerId, variant.getId(), 4))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(items, never()).save(any());
    }

    @Test
    void updateQuantityRejectsOutOfStockVariant() {
        var buyerId = UUID.randomUUID();
        var cart = Cart.create(buyerId);
        var variant = variant(UUID.randomUUID(), UUID.randomUUID(), 0);
        var existing = CartItem.create(cart.getId(), variant.getId(), 1, 100000L);

        when(carts.findByBuyerId(buyerId)).thenReturn(Optional.of(cart));
        when(items.findByCartIdAndVariantId(cart.getId(), variant.getId())).thenReturn(Optional.of(existing));
        when(catalog.findVariantById(variant.getId())).thenReturn(Optional.of(variant));

        assertThatThrownBy(() -> service.updateQuantity(buyerId, variant.getId(), 1))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(items, never()).save(any());
    }

    @Test
    void updateQuantityAllowsUpToStock() {
        var buyerId = UUID.randomUUID();
        var cart = Cart.create(buyerId);
        var shopId = UUID.randomUUID();
        var product = Product.create(shopId, null, "Ao thun", "ao-thun", "");
        var variant = variant(shopId, product.getId(), 3);
        var existing = CartItem.create(cart.getId(), variant.getId(), 1, 100000L);

        when(carts.findByBuyerId(buyerId)).thenReturn(Optional.of(cart));
        when(items.findByCartIdAndVariantId(cart.getId(), variant.getId())).thenReturn(Optional.of(existing));
        when(catalog.findVariantById(variant.getId())).thenReturn(Optional.of(variant));
        when(catalog.findProductById(product.getId())).thenReturn(Optional.of(product));
        when(shops.getShopName(shopId)).thenReturn("Shop A");
        when(catalog.findImagesByProductId(product.getId())).thenReturn(List.of());
        when(items.findByCartIdOrderByCreatedAtAsc(cart.getId())).thenReturn(List.of(existing));

        var res = service.updateQuantity(buyerId, variant.getId(), 3);

        assertThat(res.items()).hasSize(1);
        assertThat(res.items().getFirst().quantity()).isEqualTo(3);
        verify(items).save(existing);
    }
}
