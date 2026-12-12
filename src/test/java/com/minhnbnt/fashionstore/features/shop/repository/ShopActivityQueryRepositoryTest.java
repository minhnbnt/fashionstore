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
 * Coverage test cho {@link ShopActivityQueryRepository} — SQL tay (page + filter theo
 * action) chạy thật trên schema domain (sau V54), fixture tự chứa.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopActivityQueryRepositoryTest {

    @Autowired
    private ShopActivityQueryRepository activities;

    @Autowired
    private JdbcClient jdbc;

    private UUID shopId;
    private UUID memberId;

    @BeforeEach
    void setUp() {
        shopId = UUID.randomUUID();
        memberId = UUID.randomUUID();

        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'Staff')")
            .param("id", memberId)
            .param("email", "activity-staff-" + memberId + "@test.local")
            .update();

        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, 'Activity Shop', :slug)")
            .param("id", shopId)
            .param("slug", "activity-shop-" + shopId)
            .update();
        ShopTestFixtures.seedShopStatus(jdbc, shopId, "APPROVED");

        insertAudit("PRODUCT_UPDATE");
        insertAudit("PRODUCT_UPDATE");
        insertAudit("MEMBER_INVITE");
    }

    private void insertAudit(String action) {
        jdbc.sql("""
            INSERT INTO shop.shop_member_audit (id, shop_id, member_id, action, target_type, target_id, detail, created_at)
            VALUES (:id, :shopId, :memberId, :action, 'PRODUCT', :targetId, 'detail', now())
            """)
            .param("id", UUID.randomUUID())
            .param("shopId", shopId)
            .param("memberId", memberId)
            .param("action", action)
            .param("targetId", UUID.randomUUID())
            .update();
    }

    @Test
    void pageReturnsAllActionsWithMemberEmail() {
        var result = activities.page(shopId, null, 0, 10);
        assertThat(result.items()).hasSize(3);
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.items()).allMatch(item -> ("activity-staff-" + memberId + "@test.local").equals(item.actorEmail()));
    }

    @Test
    void pageFiltersByAction() {
        var result = activities.page(shopId, "MEMBER_INVITE", 0, 10);
        assertThat(result.items()).hasSize(1);
        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items().get(0).action()).isEqualTo("MEMBER_INVITE");
    }
}
