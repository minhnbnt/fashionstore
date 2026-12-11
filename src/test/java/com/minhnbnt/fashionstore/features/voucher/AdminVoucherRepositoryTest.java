package com.minhnbnt.fashionstore.features.voucher;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.features.voucher.repository.AdminVoucherRepository;
import com.minhnbnt.fashionstore.model.AdminVoucher;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=AdminVoucherRepositoryTest")
class AdminVoucherRepositoryTest {

    @Autowired
    private AdminVoucherRepository repository;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void roundTripsUnlimitedVoucher() {
        var code = "RT" + suffix();
        var saved = repository.save(newVoucher(code, null));

        var found = repository.findByCode(code).orElseThrow();

        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getUsageLimit()).isNull();
        assertThat(found.getMaxDiscountAmount()).isNull();
        assertThat(found.isNew()).isFalse();
        assertThat(repository.findById(saved.getId())).isPresent();
    }

    @Test
    void duplicateCodeViolatesUnique() {
        var code = "DUP" + suffix();
        repository.save(newVoucher(code, 5));

        assertThatThrownBy(() -> repository.save(newVoucher(code, 5)))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void dbRejectsUsedCountAboveLimit() {
        var saved = repository.save(newVoucher("LIM" + suffix(), 1));

        assertThatThrownBy(() -> jdbc.sql("UPDATE shop.admin_voucher SET used_count = 2 WHERE id = :id")
            .param("id", saved.getId())
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void decrementFloorsAtZero() {
        var saved = repository.save(newVoucher("DEC" + suffix(), 3));

        repository.decrementUsedCount(saved.getId(), Instant.now());

        assertThat(repository.findById(saved.getId()).orElseThrow().getUsedCount()).isZero();
    }

    @Test
    void lockByCodesReturnsSortedExistingOnly() {
        var suffix = suffix();
        var zz = "ZZ" + suffix;
        var aa = "AA" + suffix;
        repository.save(newVoucher(zz, null));
        repository.save(newVoucher(aa, null));

        var locked = repository.lockByCodes(List.of(zz, aa, "MISSING" + suffix));

        assertThat(locked).extracting(AdminVoucher::getCode).containsExactly(aa, zz);
        assertThat(repository.lockByCodes(List.of())).isEmpty();
    }

    private static AdminVoucher newVoucher(String code, @Nullable Integer usageLimit) {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return AdminVoucher.create(
            code,
            "Test voucher",
            "",
            VoucherDiscountType.FIXED_AMOUNT,
            10_000L,
            null,
            0L,
            VoucherVisibility.PUBLIC,
            usageLimit,
            now.minus(1, ChronoUnit.DAYS),
            now.plus(1, ChronoUnit.DAYS),
            true,
            null,
            now
        );
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
    }
}
