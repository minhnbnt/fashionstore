package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.model.ShopStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link ShopAdminQueryRepository} — SQL tay màn admin shop
 * (search/count/findById/history/countByStatus/countCreatedPerDay/findApprovedShopIdsOwnedBy)
 * chạy thật trên schema domain (sau V54).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopAdminQueryRepositoryTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private ShopAdminQueryRepository shops;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;
    private UUID ownerId;
    private String slug;

    @BeforeEach
    void setUp() {
        shopId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        slug = "admin-shop-" + shopId;

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Owner')")
            .param("id", ownerId)
            .param("email", "admin-shop-owner-" + ownerId + "@test.local")
            .update();

        jdbc.sql("""
            INSERT INTO shop.shop (id, name, slug)
            VALUES (:id, 'Admin Visible Shop', :slug)
            """)
            .param("id", shopId)
            .param("slug", slug)
            .update();

        jdbc.sql("""
            INSERT INTO shop.shop_member (shop_id, user_id, role)
            VALUES (:shopId, :userId, 'OWNER')
            """)
            .param("shopId", shopId)
            .param("userId", ownerId)
            .update();

        jdbc.sql("""
            INSERT INTO shop.shop_status_history (id, shop_id, from_status, to_status, reason, created_at)
            VALUES (:id, :shopId, 'PENDING', 'APPROVED', 'duyet', now())
            """)
            .param("id", UUID.randomUUID())
            .param("shopId", shopId)
            .update();
    }

    @Test
    void searchFindsShopBySlugQuery() {
        var result = shops.search(null, slug, 0, 10);
        assertThat(result).extracting("id").contains(shopId);
    }

    @Test
    void countSeesShop() {
        assertThat(shops.count(null, slug)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void findByIdReturnsShopWithOwner() {
        var found = shops.findById(shopId).orElseThrow();
        assertThat(found.isTrusted()).isFalse();

        jdbc.sql("UPDATE shop.shop SET is_trusted = true WHERE id = :id")
            .param("id", shopId)
            .update();
        assertThat(shops.findById(shopId).orElseThrow().isTrusted()).isTrue();

        assertThat(shops.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void historyReturnsStatusChanges() {
        var history = shops.history(shopId);
        assertThat(history).hasSize(1);
        assertThat(history.get(0).toStatus()).isEqualTo("APPROVED");
    }

    @Test
    void statusCountsPerDayAndOwnedShops() {
        // DB shared: shop APPROVED của test khác có thể còn sót — chỉ cần key tồn tại và >= 1
        assertThat(shops.countByStatus()).containsKey(ShopStatus.APPROVED)
            .containsKeys(ShopStatus.values());
        assertThat(shops.countByStatus().get(ShopStatus.APPROVED)).isGreaterThanOrEqualTo(1);

        var perDay = shops.countCreatedPerDay(Instant.now().minusSeconds(86400), ZONE);
        assertThat(perDay).containsKey(LocalDate.now(ZONE));

        assertThat(shops.findApprovedShopIdsOwnedBy(ownerId)).containsExactly(shopId);
        assertThat(shops.findApprovedShopIdsOwnedBy(UUID.randomUUID())).isEmpty();
    }
}
