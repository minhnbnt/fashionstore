package com.minhnbnt.fashionstore.features.shop.repository;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link ShopFollowerRepository} — SQL tay (find/add/remove/count)
 * chạy thật trên schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopFollowerRepositoryTest {

    @Autowired
    private ShopFollowerRepository followers;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        shopId = UUID.randomUUID();
        userId = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Follower')")
            .param("id", userId)
            .param("email", "follower-" + userId + "@test.local")
            .update();

        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Shop', :slug)")
            .param("id", shopId)
            .param("slug", "follower-shop-" + shopId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, shopId, "APPROVED");
    }

    @Test
    void addFindRemoveRoundTrip() {
        assertThat(followers.find(shopId, userId)).isEmpty();
        assertThat(followers.add(shopId, userId)).isEqualTo(1);
        assertThat(followers.find(shopId, userId)).isPresent();
        assertThat(followers.countByShop(shopId)).isEqualTo(1);

        assertThat(followers.remove(shopId, userId)).isEqualTo(1);
        assertThat(followers.remove(shopId, userId)).isZero();
        assertThat(followers.find(shopId, userId)).isEmpty();
        assertThat(followers.countByShop(shopId)).isZero();
    }
}
