package com.minhnbnt.fashionstore.model;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Từ V57, trạng thái tài khoản ({@code ACTIVE}/{@code LOCKED}) derive từ
 * {@code user_status_history} — guard lock/unlock chuyển xuống {@code UserService}
 * (test ở {@code UserServiceTest}), entity chỉ còn profile + role.
 */
class UserProfileTest {

    @Test
    void newProfileIsCustomer() {
        var profile = UserProfile.create(UUID.randomUUID(), "an@t.local", "An");

        assertThat(profile.getRole()).isEqualTo(UserRole.CUSTOMER);
        assertThat(profile.getEmail()).isEqualTo("an@t.local");
        assertThat(profile.getDisplayName()).isEqualTo("An");
    }

    @Test
    void grantRoleOnlyPromotes() {
        var profile = UserProfile.create(UUID.randomUUID(), "an@t.local", "An");

        profile.grantRole(UserRole.ADMIN);
        profile.grantRole(UserRole.SHOP);

        assertThat(profile.getRole()).isEqualTo(UserRole.ADMIN);
    }
}
