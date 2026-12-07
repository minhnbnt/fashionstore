package com.minhnbnt.fashionstore.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Table;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Table("orders")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class Order implements Persistable<UUID> {

    @Id
    private UUID id;

    private String code;

    private UUID shopId;

    private UUID buyerId;

    private OrderStatus status;

    private String paymentMethod;

    private PaymentStatus paymentStatus;

    private long subtotal;

    private long shippingFee;

    private @Nullable UUID voucherId;

    private @Nullable String voucherCode;

    private long discountAmount;

    private @Nullable UUID adminVoucherId;

    private @Nullable String adminVoucherCode;

    private long adminDiscountAmount;

    private long total;

    private String shippingName;

    private String shippingPhone;

    private String shippingAddress;

    private String note;

    private @Nullable String shippingCarrier;

    private @Nullable String trackingCode;

    private @Nullable String cancelReason;

    private @Nullable String cancelNote;

    private @Nullable OrderCanceller cancelledBy;

    private @Nullable Instant paymentExpiresAt;

    private @Nullable Instant placedAt;

    private @Nullable Instant confirmedAt;

    private @Nullable Instant shippedAt;

    private @Nullable Instant deliveredAt;

    private @Nullable Instant receivedAt;

    private @Nullable Instant cancelledAt;

    private Instant createdAt;

    private Instant updatedAt;

    @Transient
    private boolean newRecord;

    public static Order create(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        String shippingName,
        String shippingPhone,
        String shippingAddress
    ) {
        return createCod(
            code,
            shopId,
            buyerId,
            subtotal,
            shippingFee,
            null,
            null,
            0L,
            shippingName,
            shippingPhone,
            shippingAddress
        );
    }

    public static Order createCod(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        String shippingName,
        String shippingPhone,
        String shippingAddress
    ) {
        return createCod(
            code,
            shopId,
            buyerId,
            subtotal,
            shippingFee,
            null,
            null,
            0L,
            shippingName,
            shippingPhone,
            shippingAddress
        );
    }

    public static Order createCod(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        @Nullable UUID voucherId,
        @Nullable String voucherCode,
        long discountAmount,
        String shippingName,
        String shippingPhone,
        String shippingAddress
    ) {
        return createCod(
            code,
            shopId,
            buyerId,
            subtotal,
            shippingFee,
            voucherId,
            voucherCode,
            discountAmount,
            null,
            null,
            0L,
            shippingName,
            shippingPhone,
            shippingAddress
        );
    }

    public static Order createCod(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        @Nullable UUID voucherId,
        @Nullable String voucherCode,
        long discountAmount,
        @Nullable UUID adminVoucherId,
        @Nullable String adminVoucherCode,
        long adminDiscountAmount,
        String shippingName,
        String shippingPhone,
        String shippingAddress
    ) {
        var now = Instant.now();
        return new Order(
            UUID.randomUUID(),
            code,
            shopId,
            buyerId,
            OrderStatus.PENDING,
            "COD",
            PaymentStatus.UNPAID,
            subtotal,
            shippingFee,
            voucherId,
            voucherCode,
            discountAmount,
            adminVoucherId,
            adminVoucherCode,
            adminDiscountAmount,
            subtotal + shippingFee - discountAmount - adminDiscountAmount,
            shippingName,
            shippingPhone,
            shippingAddress,
            "",
            null,
            null,
            null,
            null,
            null,
            null,
            now,
            null,
            null,
            null,
            null,
            null,
            now,
            now,
            true
        );
    }

    public static Order createVietQr(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        String shippingName,
        String shippingPhone,
        String shippingAddress,
        Instant paymentExpiresAt
    ) {
        return createVietQr(
            code,
            shopId,
            buyerId,
            subtotal,
            shippingFee,
            null,
            null,
            0L,
            shippingName,
            shippingPhone,
            shippingAddress,
            paymentExpiresAt
        );
    }

    public static Order createVietQr(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        @Nullable UUID voucherId,
        @Nullable String voucherCode,
        long discountAmount,
        String shippingName,
        String shippingPhone,
        String shippingAddress,
        Instant paymentExpiresAt
    ) {
        return createVietQr(
            code,
            shopId,
            buyerId,
            subtotal,
            shippingFee,
            voucherId,
            voucherCode,
            discountAmount,
            null,
            null,
            0L,
            shippingName,
            shippingPhone,
            shippingAddress,
            paymentExpiresAt
        );
    }

    public static Order createVietQr(
        String code,
        UUID shopId,
        UUID buyerId,
        long subtotal,
        long shippingFee,
        @Nullable UUID voucherId,
        @Nullable String voucherCode,
        long discountAmount,
        @Nullable UUID adminVoucherId,
        @Nullable String adminVoucherCode,
        long adminDiscountAmount,
        String shippingName,
        String shippingPhone,
        String shippingAddress,
        Instant paymentExpiresAt
    ) {
        var now = Instant.now();
        return new Order(
            UUID.randomUUID(),
            code,
            shopId,
            buyerId,
            OrderStatus.AWAITING_PAYMENT,
            "VIETQR",
            PaymentStatus.UNPAID,
            subtotal,
            shippingFee,
            voucherId,
            voucherCode,
            discountAmount,
            adminVoucherId,
            adminVoucherCode,
            adminDiscountAmount,
            subtotal + shippingFee - discountAmount - adminDiscountAmount,
            shippingName,
            shippingPhone,
            shippingAddress,
            "",
            null,
            null,
            null,
            null,
            null,
            paymentExpiresAt,
            null,
            null,
            null,
            null,
            null,
            null,
            now,
            now,
            true
        );
    }

    public long netMerchandiseTotal() {
        return Math.max(0L, subtotal - discountAmount);
    }

    public long netMerchandiseTotalPaid() {
        return Math.max(0L, subtotal - discountAmount - adminDiscountAmount);
    }

    public long settlementDeductionForRefund(long refundAmount) {
        if (refundAmount <= 0L) {
            return 0L;
        }
        if (refundAmount >= netMerchandiseTotalPaid()) {
            return netMerchandiseTotal();
        }
        return refundAmount;
    }

    public void markPaid() {
        markPaid(Instant.now());
    }

    public void markPaid(Instant now) {
        if (status != OrderStatus.AWAITING_PAYMENT) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Only awaiting payment orders can be marked paid"
            );
        }
        status = OrderStatus.PENDING;
        paymentStatus = PaymentStatus.PAID;
        placedAt = now;
        updatedAt = now;
    }

    public void expirePayment() {
        expirePayment(Instant.now());
    }

    public void expirePayment(Instant now) {
        if (status != OrderStatus.AWAITING_PAYMENT) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Only awaiting payment orders can expire"
            );
        }
        status = OrderStatus.CANCELLED;
        paymentStatus = PaymentStatus.FAILED;
        cancelReason = "PAYMENT_EXPIRED";
        cancelledBy = OrderCanceller.SYSTEM;
        cancelledAt = now;
        updatedAt = now;
    }

    public void markRefundPending() {
        paymentStatus = PaymentStatus.REFUND_PENDING;
        updatedAt = Instant.now();
    }

    public void markRefunded() {
        paymentStatus = PaymentStatus.REFUNDED;
        updatedAt = Instant.now();
    }

    public void confirm() {
        if (status != OrderStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending orders can be confirmed");
        }
        status = OrderStatus.CONFIRMED;
        confirmedAt = Instant.now();
        updatedAt = Instant.now();
    }

    public void ship() {
        ship(null, null);
    }

    public void ship(@Nullable String carrier, @Nullable String trackingCode) {
        if (status != OrderStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only confirmed orders can be shipped");
        }
        var resolvedCarrier = "GHN";
        if (carrier != null && !carrier.isBlank()) {
            resolvedCarrier = carrier.trim();
        }
        var resolvedCode = "VN-" + code;
        if (trackingCode != null && !trackingCode.isBlank()) {
            resolvedCode = trackingCode.trim();
        }
        status = OrderStatus.SHIPPING;
        this.shippingCarrier = resolvedCarrier;
        this.trackingCode = resolvedCode;
        var now = Instant.now();
        shippedAt = now;
        updatedAt = now;
    }

    public void deliver() {
        if (status != OrderStatus.SHIPPING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only shipping orders can be delivered");
        }
        status = OrderStatus.DELIVERED;
        if (paymentStatus != PaymentStatus.PAID) {
            paymentStatus = PaymentStatus.COLLECTED;
        }
        deliveredAt = Instant.now();
        updatedAt = Instant.now();
    }

    public void cancel() {
        cancel(null, null);
    }

    public void cancel(@Nullable String reason, @Nullable String note) {
        if (status != OrderStatus.PENDING && status != OrderStatus.AWAITING_PAYMENT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending orders can be cancelled");
        }
        if (status == OrderStatus.AWAITING_PAYMENT) {
            paymentStatus = PaymentStatus.FAILED;
        }
        status = OrderStatus.CANCELLED;
        cancelReason = reason;
        cancelNote = note;
        cancelledBy = OrderCanceller.BUYER;
        var now = Instant.now();
        cancelledAt = now;
        updatedAt = now;
    }

    public void cancelBySeller(String reason, @Nullable String note) {
        if (status != OrderStatus.PENDING && status != OrderStatus.CONFIRMED) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT, "Only pending or confirmed orders can be cancelled by seller");
        }
        status = OrderStatus.CANCELLED;
        cancelReason = reason;
        cancelNote = note;
        cancelledBy = OrderCanceller.SELLER;
        cancelledAt = Instant.now();
        updatedAt = Instant.now();
    }

    /**
     * Admin hủy can thiệp (gian lận, shop bỏ mặc đơn...). Như shop, chỉ hủy được khi chưa bàn giao vận chuyển.
     */
    public void cancelByAdmin(AdminCancelReason reason, String note) {
        if (status != OrderStatus.PENDING && status != OrderStatus.CONFIRMED) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT, "Only pending or confirmed orders can be cancelled by admin");
        }
        status = OrderStatus.CANCELLED;
        cancelReason = reason.name();
        cancelNote = note;
        cancelledBy = OrderCanceller.ADMIN;
        cancelledAt = Instant.now();
        updatedAt = Instant.now();
    }

    public void cancelBySystem(String reason, @Nullable String note) {
        if (status != OrderStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending orders can be cancelled by system");
        }
        status = OrderStatus.CANCELLED;
        cancelReason = reason;
        cancelNote = note;
        cancelledBy = OrderCanceller.SYSTEM;
        cancelledAt = Instant.now();
        updatedAt = Instant.now();
    }

    public void confirmReceipt() {
        if (status != OrderStatus.DELIVERED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only delivered orders can be confirmed");
        }
        if (receivedAt != null) {
            return;
        }
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        receivedAt = now;
        updatedAt = now;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newRecord;
    }
}
