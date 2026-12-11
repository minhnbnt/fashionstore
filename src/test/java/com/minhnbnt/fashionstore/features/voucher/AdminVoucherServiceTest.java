package com.minhnbnt.fashionstore.features.voucher;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.voucher.CreateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.UpdateAdminVoucherRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.voucher.service.AdminVoucherService;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherStatus;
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
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=AdminVoucherServiceTest")
class AdminVoucherServiceTest {

    @Autowired
    private AdminVoucherService service;

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock clock;

    private UUID adminId;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        userService.upsert(adminId, new CreateUserRequest("admin-" + adminId + "@t.local", "Admin " + adminId));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private CreateAdminVoucherRequest req(
        String code,
        VoucherVisibility visibility,
        Instant startsAt,
        Instant endsAt,
        @Nullable Integer usageLimit,
        boolean active
    ) {
        return new CreateAdminVoucherRequest(
            code, "Name " + code, null, VoucherDiscountType.PERCENTAGE, 10, 30_000L, 0L,
            visibility, usageLimit, startsAt, endsAt, active
        );
    }

    private CreateAdminVoucherRequest ongoing(String code) {
        var now = clock.instant();
        return req(code, VoucherVisibility.PUBLIC, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(30)), null, true);
    }

    private long auditCount(String code, String action) {
        return jdbc.sql("SELECT count(*) FROM settings.admin_config_audit WHERE entity='VOUCHER' AND action=:a AND entity_key=:c")
            .param("a", action)
            .param("c", code)
            .query(Long.class)
            .single();
    }

    @Test
    void createPersistsAndAudits() {
        var suffix = suffix();
        var r = service.create(adminId, ongoing("  new10" + suffix + " "));
        assertThat(r.code()).isEqualTo("NEW10" + suffix);
        assertThat(r.usageLimit()).isNull();
        assertThat(r.status()).isEqualTo(VoucherStatus.ONGOING);
        assertThat(service.get(r.id()).code()).isEqualTo(r.code());
        assertThat(auditCount(r.code(), "ADMIN_VOUCHER_CREATE")).isEqualTo(1L);
    }

    @Test
    void duplicateCodeIs409() {
        var code = "DUP" + suffix();
        service.create(adminId, ongoing(code));
        assertThatThrownBy(() -> service.create(adminId, ongoing(code.toLowerCase(Locale.ROOT))))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(ex.getReason()).isEqualTo("Voucher code already exists");
            });
    }

    @Test
    void updateAuditsAndRejectsDuplicateCode() {
        var a = service.create(adminId, ongoing("UPA" + suffix()));
        var b = service.create(adminId, ongoing("UPB" + suffix()));
        var now = clock.instant();
        var ok = service.update(adminId, a.id(), new UpdateAdminVoucherRequest(
            a.code(), "Renamed", "desc", VoucherDiscountType.FIXED_AMOUNT, 5000, null, 0L,
            VoucherVisibility.PRIVATE, 5, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(5)), null
        ));
        assertThat(ok.name()).isEqualTo("Renamed");
        assertThat(ok.usageLimit()).isEqualTo(5);
        assertThat(auditCount(a.code(), "ADMIN_VOUCHER_UPDATE")).isEqualTo(1L);
        assertThatThrownBy(() -> service.update(adminId, a.id(), new UpdateAdminVoucherRequest(
            b.code(), "Renamed", "desc", VoucherDiscountType.FIXED_AMOUNT, 5000, null, 0L,
            VoucherVisibility.PRIVATE, 5, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(5)), null
        ))).isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(ex.getReason()).isEqualTo("Voucher code already exists");
        });
    }

    @Test
    void deleteUsedVoucherIs409AndUnusedIsRemoved() {
        var used = service.create(adminId, ongoing("USD" + suffix()));
        jdbc.sql("UPDATE shop.admin_voucher SET used_count = 1 WHERE id = :id").param("id", used.id()).update();
        assertThatThrownBy(() -> service.delete(adminId, used.id()))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(ex.getReason())
                    .isEqualTo("Cannot delete a voucher that has already been used; deactivate it instead");
            });

        var unused = service.create(adminId, ongoing("DEL" + suffix()));
        service.delete(adminId, unused.id());
        assertThatThrownBy(() -> service.get(unused.id()))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(ex.getReason()).isEqualTo("Voucher not found");
            });
        assertThat(auditCount(unused.code(), "ADMIN_VOUCHER_DELETE")).isEqualTo(1L);
    }

    @Test
    void listFiltersByStatusAndQueryAndPages() {
        var tag = suffix();
        var now = clock.instant();
        var on = service.create(adminId, ongoing("LSA" + tag));
        var off = service.create(adminId, req(
            "LSB" + tag, VoucherVisibility.PUBLIC, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), null, false
        ));

        var paused = service.list("PAUSED", tag.toLowerCase(Locale.ROOT), 0, 10);
        assertThat(paused.items()).extracting("code").containsExactly(off.code());

        var all = service.list(null, tag.toLowerCase(Locale.ROOT), 0, 10);
        assertThat(all.items()).extracting("code").containsExactlyInAnyOrder(on.code(), off.code());
        assertThat(all.total()).isEqualTo(2L);

        var byName = service.list("ALL", "name lsa" + tag.toLowerCase(Locale.ROOT), 0, 10);
        assertThat(byName.items()).extracting("code").containsExactly(on.code());

        var paged = service.list(null, tag, 1, 1);
        assertThat(paged.items()).hasSize(1);
        assertThat(paged.total()).isEqualTo(2L);
        assertThat(paged.page()).isEqualTo(1);

        assertThat(service.list(null, tag, 0, 1000).size()).isEqualTo(100);
        assertThat(service.list(null, tag, 0, 0).size()).isEqualTo(1);
    }

    @Test
    void statsCountsEachStatus() {
        var before = service.stats();
        var now = clock.instant();
        service.create(adminId, ongoing("STO" + suffix()));
        service.create(adminId, req(
            "STP" + suffix(), VoucherVisibility.PUBLIC, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), null, false
        ));
        service.create(adminId, req(
            "STU" + suffix(), VoucherVisibility.PUBLIC, now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), null, true
        ));
        var after = service.stats();
        assertThat(after.total() - before.total()).isEqualTo(3L);
        assertThat(after.ongoing() - before.ongoing()).isEqualTo(1L);
        assertThat(after.paused() - before.paused()).isEqualTo(1L);
        assertThat(after.upcoming() - before.upcoming()).isEqualTo(1L);
        assertThat(after.depleted() - before.depleted()).isZero();
        assertThat(after.expired() - before.expired()).isZero();
    }

    @Test
    void publicListHidesPrivateDepletedAndExpired() {
        var tag = suffix();
        var now = clock.instant();
        var upcoming = service.create(adminId, req(
            "PLU" + tag, VoucherVisibility.PUBLIC, now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), null, true
        ));
        var ongoing = service.create(adminId, ongoing("PLO" + tag));
        var priv = service.create(adminId, req(
            "PLR" + tag, VoucherVisibility.PRIVATE, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), null, true
        ));
        var depleted = service.create(adminId, req(
            "PLD" + tag, VoucherVisibility.PUBLIC, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), 1, true
        ));
        jdbc.sql("UPDATE shop.admin_voucher SET used_count = 1 WHERE id = :id").param("id", depleted.id()).update();
        var expired = service.create(adminId, req(
            "PLE" + tag, VoucherVisibility.PUBLIC, now.minus(Duration.ofDays(3)), now.plus(Duration.ofSeconds(1)), null, true
        ));
        jdbc.sql("UPDATE shop.admin_voucher SET ends_at = :e, starts_at = :s WHERE id = :id")
            .param("e", java.time.OffsetDateTime.ofInstant(now.minus(Duration.ofDays(1)), java.time.ZoneOffset.UTC))
            .param("s", java.time.OffsetDateTime.ofInstant(now.minus(Duration.ofDays(3)), java.time.ZoneOffset.UTC))
            .param("id", expired.id())
            .update();

        var codes = service.listPublic().stream().map(v -> v.code()).filter(c -> c.endsWith(tag)).toList();
        assertThat(codes).containsExactly(ongoing.code(), upcoming.code());
        assertThat(codes).doesNotContain(priv.code(), depleted.code(), expired.code());
    }

    @Test
    void toggleActiveAuditsStatus() {
        var v = service.create(adminId, ongoing("TGL" + suffix()));
        var paused = service.toggleActive(adminId, v.id(), false);
        assertThat(paused.active()).isFalse();
        assertThat(paused.status()).isEqualTo(VoucherStatus.PAUSED);
        var resumed = service.toggleActive(adminId, v.id(), true);
        assertThat(resumed.status()).isEqualTo(VoucherStatus.ONGOING);
        assertThat(auditCount(v.code(), "ADMIN_VOUCHER_STATUS")).isEqualTo(2L);
    }
}
