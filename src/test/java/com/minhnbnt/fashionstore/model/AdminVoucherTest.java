package com.minhnbnt.fashionstore.model;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

import static com.minhnbnt.fashionstore.model.VoucherDiscountType.FIXED_AMOUNT;
import static com.minhnbnt.fashionstore.model.VoucherDiscountType.PERCENTAGE;
import static com.minhnbnt.fashionstore.model.VoucherVisibility.PRIVATE;
import static com.minhnbnt.fashionstore.model.VoucherVisibility.PUBLIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminVoucherTest {

    private final Instant now = Instant.parse("2026-12-06T00:00:00Z");

    private AdminVoucher create(String code) {
        return AdminVoucher.create(
            code, "Sale", "", FIXED_AMOUNT, 50_000L, null, 0L, PUBLIC, null,
            now.minusSeconds(60), now.plusSeconds(3600), true, null, now
        );
    }

    private AdminVoucher percent(long value, @Nullable Long max) {
        return AdminVoucher.create(
            "PCT10", "Pct", "", PERCENTAGE, value, max, 0L, PUBLIC, null,
            now.minusSeconds(60), now.plusSeconds(3600), true, null, now
        );
    }

    private AdminVoucher fixed(long value) {
        return AdminVoucher.create(
            "FIX50", "Fix", "", FIXED_AMOUNT, value, null, 0L, PUBLIC, null,
            now.minusSeconds(60), now.plusSeconds(3600), true, null, now
        );
    }

    private AdminVoucher limited(@Nullable Integer usageLimit) {
        return AdminVoucher.create(
            "LIMIT1", "Lim", "", FIXED_AMOUNT, 10_000L, null, 0L, PUBLIC, usageLimit,
            now.minusSeconds(60), now.plusSeconds(3600), true, null, now
        );
    }

    private void assertStatus(Runnable action, HttpStatus status) {
        assertThatThrownBy(action::run)
            .isInstanceOf(ResponseStatusException.class)
            .extracting(e -> ((ResponseStatusException) e).getStatusCode())
            .isEqualTo(status);
    }

    @Test
    void createNormalizesCodeAndDropsMaxForFixed() {
        var v = AdminVoucher.create(
            "  sale10 ", "Sale", "", FIXED_AMOUNT, 50_000L, 99_000L, 0L, PUBLIC, null,
            now.minusSeconds(60), now.plusSeconds(3600), true, null, now
        );
        assertThat(v.getCode()).isEqualTo("SALE10");
        assertThat(v.getMaxDiscountAmount()).isNull();
        assertThat(v.getUsedCount()).isZero();
        assertThat(v.isNew()).isTrue();
    }

    @Test
    void createRejectsBadCodePercentAndLimit() {
        assertStatus(() -> create("AB"), HttpStatus.BAD_REQUEST);
        assertStatus(() -> create("SALE-10"), HttpStatus.BAD_REQUEST);
        assertStatus(() -> percent(0, null), HttpStatus.BAD_REQUEST);
        assertStatus(() -> percent(100, null), HttpStatus.BAD_REQUEST);
        assertStatus(() -> limited(0), HttpStatus.BAD_REQUEST);
        assertStatus(
            () -> AdminVoucher.create(
                "SAME10", "Sale", "", FIXED_AMOUNT, 1_000L, null, 0L, PUBLIC, null,
                now, now, true, null, now
            ),
            HttpStatus.BAD_REQUEST
        );
    }

    @Test
    void calculateDiscountRules() {
        assertThat(percent(10, null).calculateDiscount(450_000L)).isEqualTo(45_000L);
        assertThat(percent(10, 30_000L).calculateDiscount(450_000L)).isEqualTo(30_000L);
        assertThat(fixed(50_000L).calculateDiscount(20_000L)).isEqualTo(20_000L);
        assertThat(fixed(50_000L).calculateDiscount(0L)).isZero();
    }

    @Test
    void unlimitedVoucherNeverDepletesButCountsUsage() {
        var v = limited(null);
        for (int i = 0; i < 5; i++) {
            v.incrementUsedCount(now);
        }
        assertThat(v.getUsedCount()).isEqualTo(5);
        assertThat(v.statusAt(now)).isEqualTo(VoucherStatus.ONGOING);
        assertThat(v.hasRemainingUses(1_000)).isTrue();
    }

    @Test
    void limitedVoucherDepletesAndIncrementThrows409() {
        var v = limited(2);
        v.incrementUsedCount(now);
        assertThat(v.hasRemainingUses(1)).isFalse();
        v.incrementUsedCount(now);
        assertThat(v.statusAt(now)).isEqualTo(VoucherStatus.DEPLETED);
        assertThatThrownBy(() -> v.incrementUsedCount(now)).hasMessageContaining("409");
    }

    @Test
    void statusOrder() {
        var v = create("STATUS1");
        assertThat(v.statusAt(now)).isEqualTo(VoucherStatus.ONGOING);
        assertThat(v.statusAt(now.minusSeconds(3600))).isEqualTo(VoucherStatus.UPCOMING);
        assertThat(v.statusAt(now.plusSeconds(3600))).isEqualTo(VoucherStatus.EXPIRED);
        v.setActive(false, now);
        assertThat(v.statusAt(now)).isEqualTo(VoucherStatus.PAUSED);
        assertThat(v.statusAt(now.plusSeconds(7200))).isEqualTo(VoucherStatus.PAUSED);
    }

    @Test
    void updateAfterUseLocksCoreTermsOnly() {
        var v = AdminVoucher.create(
            "LOCK10", "Lock", "", PERCENTAGE, 10L, 30_000L, 100_000L, PUBLIC, 5,
            now.minusSeconds(60), now.plusSeconds(3600), true, null, now
        );
        v.incrementUsedCount(now);
        var start = v.getStartsAt();
        var end = v.getEndsAt();

        assertStatus(() -> v.update("LOCK11", "Lock", "", PERCENTAGE, 10L, 30_000L, 100_000L, PUBLIC, 5, start, end, true, now), HttpStatus.CONFLICT);
        assertStatus(() -> v.update("LOCK10", "Lock", "", FIXED_AMOUNT, 10L, null, 100_000L, PUBLIC, 5, start, end, true, now), HttpStatus.CONFLICT);
        assertStatus(() -> v.update("LOCK10", "Lock", "", PERCENTAGE, 11L, 30_000L, 100_000L, PUBLIC, 5, start, end, true, now), HttpStatus.CONFLICT);
        assertStatus(() -> v.update("LOCK10", "Lock", "", PERCENTAGE, 10L, 40_000L, 100_000L, PUBLIC, 5, start, end, true, now), HttpStatus.CONFLICT);
        assertStatus(() -> v.update("LOCK10", "Lock", "", PERCENTAGE, 10L, 30_000L, 200_000L, PUBLIC, 5, start, end, true, now), HttpStatus.CONFLICT);

        v.incrementUsedCount(now);
        assertStatus(() -> v.update("LOCK10", "Lock", "", PERCENTAGE, 10L, 30_000L, 100_000L, PUBLIC, 1, start, end, true, now), HttpStatus.CONFLICT);

        var newStart = start.minusSeconds(120);
        var newEnd = end.plusSeconds(60);
        v.update("LOCK10", "New name", "desc", PERCENTAGE, 10L, 30_000L, 100_000L, PRIVATE, null, newStart, newEnd, false, now);
        assertThat(v.getName()).isEqualTo("New name");
        assertThat(v.getVisibility()).isEqualTo(PRIVATE);
        assertThat(v.getUsageLimit()).isNull();
        assertThat(v.getStartsAt()).isEqualTo(newStart);
        assertThat(v.isActive()).isFalse();
    }
}
