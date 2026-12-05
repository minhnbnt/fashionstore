package com.minhnbnt.fashionstore.features.holiday;

import com.minhnbnt.fashionstore.model.HolidayKind;
import com.minhnbnt.fashionstore.model.HolidaySource;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link HolidayRepository} — SQL tay (đồng bộ lịch lễ, advisory
 * lock theo năm) chạy thật trên schema domain (sau V54). Dùng năm xa (2099) để
 * không đụng seed 2026–2027 của V16.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class HolidayRepositoryTest {

    private static final int YEAR = 2099;
    private static final LocalDate DAY = LocalDate.of(YEAR, 2, 14);

    @Autowired
    private HolidayRepository holidays;

    @Autowired
    private JdbcClient jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM holiday.holiday_sync WHERE year = :year").param("year", YEAR).update();
        jdbc.sql("DELETE FROM holiday.public_holiday WHERE day >= :from AND day < :to")
            .param("from", LocalDate.of(YEAR, 1, 1))
            .param("to", LocalDate.of(YEAR + 1, 1, 1))
            .update();
    }

    @Test
    void syncedHolidayRoundTrip() {
        holidays.insertSynced(DAY, "Tet 2099", HolidayKind.HOLIDAY);

        assertThat(holidays.findByDay(DAY)).isPresent();
        assertThat(holidays.findByYear(YEAR)).extracting("day").contains(DAY);
        assertThat(holidays.enabledBetween(DAY.minusDays(1), DAY.plusDays(1)))
            .extracting("day").contains(DAY);
        assertThat(holidays.sourcesOfYear(YEAR)).containsEntry(DAY, HolidaySource.CALENDARIFIC);

        holidays.updateSynced(DAY, "Tet 2099 (revised)", HolidayKind.HOLIDAY);
        assertThat(holidays.findByDay(DAY)).isPresent();
        assertThat(holidays.findByDay(DAY).get().name()).isEqualTo("Tet 2099 (revised)");

        holidays.delete(DAY);
        assertThat(holidays.findByDay(DAY)).isEmpty();
    }

    @Test
    void manualUpsertAndDisable() {
        var adminId = UUID.randomUUID();
        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Admin')")
            .param("id", adminId)
            .param("email", "holiday-admin-" + adminId + "@test.local")
            .update();

        var otherDay = DAY.plusDays(1);
        holidays.upsertManual(otherDay, "Company Day", HolidayKind.HOLIDAY, adminId);
        assertThat(holidays.findByDay(otherDay)).isPresent();

        assertThat(holidays.disable(otherDay, adminId)).isEqualTo(1);
        var disabled = holidays.findByDay(otherDay).orElseThrow();
        assertThat(disabled.enabled()).isFalse();
    }

    @Test
    void lockYearAcquiresAdvisoryLock() {
        holidays.lockYear(YEAR);
    }

    @Test
    void syncLogRoundTrip() {
        holidays.recordSync(YEAR, "SUCCESS", "42 ngày", 42);

        var last = holidays.lastSync(YEAR);
        assertThat(last).isPresent();
        assertThat(last.get().status()).isEqualTo("SUCCESS");
    }
}
