package com.minhnbnt.fashionstore.features.voucher;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.voucher.CreateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherResponse;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=AdminVoucherCheckoutOpsTest")
class AdminVoucherCheckoutOpsTest {

    @Autowired
    private AdminVoucherService service;

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock clock;

    @Autowired
    private TransactionTemplate tx;

    private UUID adminId;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        userService.upsert(adminId, new CreateUserRequest("admin-" + adminId + "@t.local", "Admin " + adminId));
    }

    private static String code() {
        return "OPS" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private AdminVoucherResponse create(String code, long minSubtotal, @Nullable Integer usageLimit) {
        var now = clock.instant();
        return service.create(adminId, new CreateAdminVoucherRequest(
            code, "Name " + code, null, VoucherDiscountType.PERCENTAGE, 10, null, minSubtotal,
            VoucherVisibility.PUBLIC, usageLimit, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(30)), true
        ));
    }

    private long usedCount(UUID id) {
        return jdbc.sql("SELECT used_count FROM shop.admin_voucher WHERE id = :id").param("id", id).query(Long.class).single();
    }

    private void setDates(UUID id, Instant starts, Instant ends) {
        jdbc.sql("UPDATE shop.admin_voucher SET starts_at = :s, ends_at = :e WHERE id = :id")
            .param("s", OffsetDateTime.ofInstant(starts, ZoneOffset.UTC))
            .param("e", OffsetDateTime.ofInstant(ends, ZoneOffset.UTC))
            .param("id", id)
            .update();
    }

    @Test
    void normalizeCodeTrimsAndUppercases() {
        assertThat(AdminVoucherService.normalizeCode("  ab-c1 ")).isEqualTo("AB-C1");
    }

    @Test
    void quoteNormalizesCode() {
        var code = code();
        create(code, 0L, null);
        var result = service.quoteForPreview("  " + code.toLowerCase(Locale.ROOT) + " ", 500_000L, 450_000L, 0);
        assertThat(result.error()).isNull();
        assertThat(result.voucherCode()).isEqualTo(code);
        assertThat(result.discountAmount()).isEqualTo(45_000L);
    }

    @Test
    void quoteReportsEachError() {
        var now = clock.instant();

        var missing = code();
        var r = service.quoteForPreview(missing, 500_000L, 500_000L, 0);
        assertThat(r.voucherId()).isNull();
        assertThat(r.discountAmount()).isZero();
        assertThat(r.error()).isEqualTo("Mã giảm giá sàn không tồn tại");

        var paused = create(code(), 0L, null);
        jdbc.sql("UPDATE shop.admin_voucher SET active = false WHERE id = :id").param("id", paused.id()).update();
        assertThat(service.quoteForPreview(paused.code(), 500_000L, 500_000L, 0).error())
            .isEqualTo("Mã giảm giá sàn đang tạm dừng");

        var expired = create(code(), 0L, null);
        setDates(expired.id(), now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1)));
        var expiredResult = service.quoteForPreview(expired.code(), 500_000L, 500_000L, 0);
        assertThat(expiredResult.error()).isEqualTo("Mã giảm giá sàn đã hết hạn");
        assertThat(expiredResult.discountAmount()).isZero();

        var depleted = create(code(), 0L, 1);
        jdbc.sql("UPDATE shop.admin_voucher SET used_count = 1 WHERE id = :id").param("id", depleted.id()).update();
        assertThat(service.quoteForPreview(depleted.code(), 500_000L, 500_000L, 0).error())
            .isEqualTo("Mã giảm giá sàn đã hết lượt sử dụng");

        var upcoming = create(code(), 0L, null);
        setDates(upcoming.id(), now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(5)));
        assertThat(service.quoteForPreview(upcoming.code(), 500_000L, 500_000L, 0).error())
            .isEqualTo("Mã giảm giá sàn chưa đến thời gian áp dụng");

        var minimum = create(code(), 300_000L, null);
        var minResult = service.quoteForPreview(minimum.code(), 299_999L, 299_999L, 0);
        assertThat(minResult.voucherId()).isEqualTo(minimum.id());
        assertThat(minResult.discountAmount()).isZero();
        assertThat(minResult.error()).isEqualTo("Tổng tiền hàng chưa đạt giá trị tối thiểu để dùng mã sàn");
    }

    @Test
    void quoteFlagsInsufficientRemainingUses() {
        var voucher = create(code(), 0L, 2);
        jdbc.sql("UPDATE shop.admin_voucher SET used_count = 1 WHERE id = :id").param("id", voucher.id()).update();
        var result = service.quoteForPreview(voucher.code(), 500_000L, 500_000L, 1);
        assertThat(result.error()).isEqualTo("Mã giảm giá sàn không còn đủ lượt cho đơn này");
        assertThat(result.discountAmount()).isZero();
        assertThat(service.quoteForPreview(voucher.code(), 500_000L, 500_000L, 0).error()).isNull();
    }

    @Test
    void quoteZeroBaseStillValid() {
        var voucher = create(code(), 0L, null);
        var result = service.quoteForPreview(voucher.code(), 500_000L, 0L, 0);
        assertThat(result.error()).isNull();
        assertThat(result.discountAmount()).isZero();
        assertThat(result.voucherId()).isNotNull();
    }

    @Test
    void quoteDoesNotChangeUsedCount() {
        var voucher = create(code(), 0L, 5);
        service.quoteForPreview(voucher.code(), 500_000L, 500_000L, 0);
        assertThat(usedCount(voucher.id())).isZero();
    }

    @Test
    void redeemIncrementsAndThrowsAtLimit() {
        var voucher = create(code(), 0L, 1);
        var applied = tx.execute(s -> service.redeemForOrder(voucher.code().toLowerCase(Locale.ROOT), 500_000L, 400_000L));
        assertThat(applied).isNotNull();
        assertThat(applied.voucherId()).isEqualTo(voucher.id());
        assertThat(applied.voucherCode()).isEqualTo(voucher.code());
        assertThat(applied.discountAmount()).isEqualTo(40_000L);
        assertThat(usedCount(voucher.id())).isEqualTo(1L);

        assertThatThrownBy(() -> tx.execute(s -> service.redeemForOrder(voucher.code(), 500_000L, 400_000L)))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(ex.getReason()).isEqualTo("Platform voucher usage limit has been reached");
            });
        assertThat(usedCount(voucher.id())).isEqualTo(1L);
    }

    @Test
    void redeemUnlimitedKeepsCounting() {
        var voucher = create(code(), 0L, null);
        for (int i = 0; i < 3; i++) {
            tx.execute(s -> service.redeemForOrder(voucher.code(), 500_000L, 500_000L));
        }
        assertThat(usedCount(voucher.id())).isEqualTo(3L);
    }

    @Test
    void redeemChecksCartSubtotalNotOrderBase() {
        var voucher = create(code(), 300_000L, null);
        var applied = tx.execute(s -> service.redeemForOrder(voucher.code(), 300_000L, 100_000L));
        assertThat(applied).isNotNull();
        assertThat(applied.discountAmount()).isEqualTo(10_000L);

        assertThatThrownBy(() -> tx.execute(s -> service.redeemForOrder(voucher.code(), 299_999L, 299_999L)))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(ex.getReason()).isEqualTo("Order subtotal does not meet platform voucher minimum requirement");
            });
    }

    @Test
    void redeemRejectsMissingAndInactiveStates() {
        var now = clock.instant();
        assertThatThrownBy(() -> tx.execute(s -> service.redeemForOrder(code(), 1L, 1L)))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(ex.getReason()).isEqualTo("Platform voucher code not found");
            });

        var paused = create(code(), 0L, null);
        jdbc.sql("UPDATE shop.admin_voucher SET active = false WHERE id = :id").param("id", paused.id()).update();
        assertConflict(paused.code(), "Platform voucher is currently paused");

        var expired = create(code(), 0L, null);
        setDates(expired.id(), now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1)));
        assertConflict(expired.code(), "Platform voucher has expired");

        var upcoming = create(code(), 0L, null);
        setDates(upcoming.id(), now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(5)));
        assertConflict(upcoming.code(), "Platform voucher is not active yet");
    }

    private void assertConflict(String code, String reason) {
        assertThatThrownBy(() -> tx.execute(s -> service.redeemForOrder(code, 500_000L, 500_000L)))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(ex.getReason()).isEqualTo(reason);
            });
    }

    @Test
    void lockByCodesNormalizesDedupesAndIgnoresBlank() {
        var a = create(code(), 0L, null);
        var b = create(code(), 0L, null);
        assertThatCode(() -> tx.executeWithoutResult(s ->
            service.lockByCodes(List.of(" " + b.code().toLowerCase(Locale.ROOT), a.code(), b.code(), "  ", ""))
        )).doesNotThrowAnyException();
        assertThatCode(() -> tx.executeWithoutResult(s -> service.lockByCodes(List.of(" ")))).doesNotThrowAnyException();
    }

    @Test
    void releaseUsageDecrementsAndIgnoresNull() {
        var voucher = create(code(), 0L, null);
        tx.execute(s -> service.redeemForOrder(voucher.code(), 500_000L, 500_000L));
        assertThat(usedCount(voucher.id())).isEqualTo(1L);

        service.releaseUsage(voucher.id());
        assertThat(usedCount(voucher.id())).isZero();

        service.releaseUsage(voucher.id());
        assertThat(usedCount(voucher.id())).isZero();

        assertThatCode(() -> service.releaseUsage(null)).doesNotThrowAnyException();
    }
}
