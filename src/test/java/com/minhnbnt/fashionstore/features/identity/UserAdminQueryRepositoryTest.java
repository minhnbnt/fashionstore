package com.minhnbnt.fashionstore.features.identity;

import com.minhnbnt.fashionstore.model.AccountStatus;
import com.minhnbnt.fashionstore.model.UserRole;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link UserAdminQueryRepository} — SQL tay màn admin người dùng
 * (search/count/history/countByStatus/countByRole/countCreatedPerDay) chạy thật trên
 * schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class UserAdminQueryRepositoryTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private UserAdminQueryRepository users;

    @Autowired
    private JdbcClient jdbc;

    private UUID userId;
    private String email;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        email = "admin-user-" + userId + "@test.local";

        jdbc.sql("""
            INSERT INTO identity.user_profile (id, email, display_name, role, status)
            VALUES (:id, :email, 'Admin User', 'CUSTOMER', 'ACTIVE')
            """)
            .param("id", userId)
            .param("email", email)
            .update();

        jdbc.sql("""
            INSERT INTO identity.user_status_history (id, user_id, from_status, to_status, reason, created_at)
            VALUES (:id, :userId, NULL, 'ACTIVE', 'khoi tao', now())
            """)
            .param("id", UUID.randomUUID())
            .param("userId", userId)
            .update();
    }

    @AfterEach
    void cleanUp() {
        jdbc.sql("DELETE FROM identity.user_status_history WHERE user_id = :u").param("u", userId).update();
        jdbc.sql("DELETE FROM identity.user_profile WHERE id = :u").param("u", userId).update();
    }

    @Test
    void searchFindsByEmailQuery() {
        var result = users.search(null, null, email, 0, 10);
        assertThat(result).extracting("id").contains(userId);
        assertThat(users.count(null, null, email)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void historyReturnsStatusChanges() {
        var history = users.history(userId);
        assertThat(history).hasSize(1);
        assertThat(history.get(0).toStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void statusAndRoleCountsIncludeFixtures() {
        assertThat(users.countByStatus()).containsKey(AccountStatus.ACTIVE);
        assertThat(users.countByRole()).containsKey(UserRole.CUSTOMER);
    }

    @Test
    void countCreatedPerDayBucketsToday() {
        var perDay = users.countCreatedPerDay(Instant.now().minusSeconds(3600), ZONE);
        assertThat(perDay).containsKey(java.time.LocalDate.now(ZONE));
    }
}
