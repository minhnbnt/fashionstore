package com.minhnbnt.fashionstore.features.address;

import com.minhnbnt.fashionstore.features.address.repository.AddressRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link AddressRepository} — SQL tay (clearDefaults) + derived
 * query chạy thật trên schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class AddressRepositoryTest {

    @Autowired
    private AddressRepository addresses;

    @Autowired
    private JdbcClient jdbc;

    private UUID userId;
    private UUID firstId;
    private UUID secondId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        firstId = UUID.randomUUID();
        secondId = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Buyer')")
            .param("id", userId)
            .param("email", "address-buyer-" + userId + "@test.local")
            .update();

        insertAddress(firstId, true);
        insertAddress(secondId, false);
    }

    private void insertAddress(UUID id, boolean isDefault) {
        jdbc.sql("""
            INSERT INTO identity.address (id, user_id, recipient_name, phone_number, full_address, label,
                                         is_default, created_at, updated_at)
            VALUES (:id, :userId, 'Nguyen Van A', '0901234567', '12 Nguyen Hue, Q.1, TP.HCM', 'HOME',
                    :isDefault, now(), now())
            """)
            .param("id", id)
            .param("userId", userId)
            .param("isDefault", isDefault)
            .update();
    }

    @Test
    void findByUserReturnsBothInCreationOrder() {
        var list = addresses.findByUserIdOrderByCreatedAtAsc(userId);
        assertThat(list).extracting("id").containsExactly(firstId, secondId);
        assertThat(addresses.countByUserId(userId)).isEqualTo(2);
    }

    @Test
    void findByIdAndUserIdScopesToOwner() {
        assertThat(addresses.findByIdAndUserId(firstId, userId)).isPresent();
        assertThat(addresses.findByIdAndUserId(firstId, UUID.randomUUID())).isEmpty();
    }

    @Test
    void clearDefaultsUnsetsEveryDefaultFlag() {
        jdbc.sql("UPDATE identity.address SET is_default = FALSE WHERE id = :id")
            .param("id", firstId)
            .update();
        jdbc.sql("UPDATE identity.address SET is_default = TRUE WHERE id = :id")
            .param("id", secondId)
            .update();

        addresses.clearDefaults(userId);
        var defaults = jdbc.sql("SELECT count(*) FROM identity.address WHERE user_id = :userId AND is_default")
            .param("userId", userId)
            .query(Long.class)
            .single();
        assertThat(defaults).isZero();
    }
}
