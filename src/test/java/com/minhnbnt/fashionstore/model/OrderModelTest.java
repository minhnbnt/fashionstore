package com.minhnbnt.fashionstore.model;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderModelTest {

    @Test
    void cancelBySystemSetsSystemCancellerAndReason() {
        var order = Order.create("ORD-TEST", UUID.randomUUID(), UUID.randomUUID(), 100000, 20000, "A", "090", "Hanoi");
        order.cancelBySystem("Quá thời hạn 24 giờ xác nhận", null);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getCancelledBy()).isEqualTo(OrderCanceller.SYSTEM);
        assertThat(order.getCancelReason()).isEqualTo("Quá thời hạn 24 giờ xác nhận");
        assertThat(order.getCancelledAt()).isNotNull();
    }

    @Test
    void orderSettlementDeductionUnit() {
        var order = Order.createCod(
            "ORD-ADM", UUID.randomUUID(), UUID.randomUUID(), 500_000L, 30_000L,
            null, null, 50_000L, null, "ADM", 45_000L, "A", "090", "Hanoi"
        );

        assertThat(order.netMerchandiseTotal()).isEqualTo(450_000L);
        assertThat(order.netMerchandiseTotalPaid()).isEqualTo(405_000L);
        assertThat(order.settlementDeductionForRefund(405_000L)).isEqualTo(450_000L);
        assertThat(order.settlementDeductionForRefund(100_000L)).isEqualTo(100_000L);
        assertThat(order.settlementDeductionForRefund(0L)).isEqualTo(0L);
    }

    @Test
    void cancelBySystemFailsWhenNotPending() {
        var order = Order.create("ORD-TEST", UUID.randomUUID(), UUID.randomUUID(), 100000, 20000, "A", "090", "Hanoi");
        order.confirm();

        assertThatThrownBy(() -> order.cancelBySystem("Expired", null))
            .isInstanceOf(ResponseStatusException.class);
    }
}
