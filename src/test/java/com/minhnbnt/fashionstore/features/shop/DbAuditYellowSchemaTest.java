package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Ghim các ràng buộc quan hệ do audit 2026-12-05 phát hiện (docs/issues/db-schema-audit-2026-12-05.md,
 * các mục vàng 3, 8b, 9 và mục 6): FK cart_item.variant_id, composite FK shop_member → shop_role
 * cùng shop, FK shop_visit_log.visitor_id + order_tracking_event.created_by, drop index trùng;
 * và FK cart.buyer_id do finding 2026-12-06 mục 1 (docs/issues/db-findings-2026-12-06.md).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbAuditYellowSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    private UUID insertShop(String slug) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO shop.shop (id, name, slug) VALUES (:id, :name, :slug)")
            .param("id", id)
            .param("name", "Shop " + slug)
            .param("slug", slug + "-" + id.toString().substring(0, 8))
            .update();
        return id;
    }

    private UUID insertUser() {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO identity.user_profile (id, email, display_name) VALUES (:id, :email, 'U')")
            .param("id", id)
            .param("email", "u-" + id + "@t.local")
            .update();
        return id;
    }

    private long constraintCount(String table, String name) {
        return jdbc.sql("""
                SELECT count(*) FROM pg_constraint
                WHERE conrelid = (:table)::regclass AND conname = :name
                """)
            .param("table", table)
            .param("name", name)
            .query(Long.class)
            .single();
    }

    @Test
    void cartItemVariantForeignKeyExists() {
        assertThat(constraintCount("cart.cart_item", "fk_cart_item_variant")).isEqualTo(1L);
    }

    @Test
    void cartItemRejectsUnknownVariant() {
        var cartId = UUID.randomUUID();
        jdbc.sql("INSERT INTO cart.cart (id, buyer_id) VALUES (:id, :buyerId)")
            .param("id", cartId)
            .param("buyerId", insertUser())
            .update();

        // Variant không tồn tại: FK phải chặn, không để row mồ côi nằm mãi trong giỏ.
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO cart.cart_item (id, cart_id, variant_id, quantity, price_at_added)
                VALUES (:id, :cartId, :variantId, 1, 0)
                """)
            .param("id", UUID.randomUUID())
            .param("cartId", cartId)
            .param("variantId", UUID.randomUUID())
            .update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shopRoleHasUniqueShopIdConstraint() {
        assertThat(constraintCount("shop.shop_role", "uq_shop_role_shop_id")).isEqualTo(1L);
    }

    @Test
    void shopMemberRejectsRoleFromOtherShop() {
        var shopA = insertShop("role-a");
        var shopB = insertShop("role-b");
        var userId = insertUser();

        var roleOfShopB = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO shop.shop_role (id, shop_id, name, permissions)
                VALUES (:id, :shopId, 'Role B', ARRAY['PRODUCT_READ'])
                """)
            .param("id", roleOfShopB)
            .param("shopId", shopB)
            .update();

        jdbc.sql("INSERT INTO shop.shop_member (shop_id, user_id, role) VALUES (:shopId, :userId, 'STAFF')")
            .param("shopId", shopA)
            .param("userId", userId)
            .update();

        // role_id của shop khác: DB phải chặn thay vì để code JOIN lọc lệch rồi mất quyền im lặng.
        assertThatThrownBy(() -> jdbc.sql("UPDATE shop.shop_member SET role_id = :roleId WHERE shop_id = :shopId")
            .param("roleId", roleOfShopB)
            .param("shopId", shopA)
            .update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shopVisitLogVisitorForeignKeyExists() {
        assertThat(constraintCount("shop.shop_visit_log", "fk_shop_visit_visitor")).isEqualTo(1L);
    }

    @Test
    void shopVisitLogAllowsNullVisitor() {
        var shopId = insertShop("visit-null");
        // NULL = khách vãng lai — phải vẫn hợp lệ sau khi thêm FK.
        jdbc.sql("INSERT INTO shop.shop_visit_log (id, shop_id, visitor_id) VALUES (:id, :shopId, NULL)")
            .param("id", UUID.randomUUID())
            .param("shopId", shopId)
            .update();
    }

    @Test
    void shopVisitLogRejectsUnknownVisitor() {
        var shopId = insertShop("visit-fk");

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO shop.shop_visit_log (id, shop_id, visitor_id)
                VALUES (:id, :shopId, :visitorId)
                """)
            .param("id", UUID.randomUUID())
            .param("shopId", shopId)
            .param("visitorId", UUID.randomUUID())
            .update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void orderTrackingEventCreatedByForeignKeyExists() {
        assertThat(constraintCount("orders.order_tracking_event", "fk_order_tracking_created_by")).isEqualTo(1L);
    }

    @Test
    void cartBuyerForeignKeyExists() {
        assertThat(constraintCount("cart.cart", "fk_cart_buyer")).isEqualTo(1L);
    }

    @Test
    void cartRejectsUnknownBuyer() {
        // UUID bất kỳ không được nhét vào cart.buyer_id — DB phải ép buyer tồn tại
        // (finding 2026-12-06 mục 1, docs/issues/db-findings-2026-12-06.md).
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO cart.cart (id, buyer_id) VALUES (:id, :buyerId)")
                .param("id", UUID.randomUUID())
                .param("buyerId", UUID.randomUUID())
                .update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void ordersShopIndexDroppedAsDuplicate() {
        // idx_orders_shop bị idx_orders_shop_status_created (V29) bao trọn — giữ lại chỉ tốn phí ghi.
        var count = jdbc.sql("""
                SELECT count(*) FROM pg_indexes
                WHERE tablename = 'orders' AND indexname = 'idx_orders_shop'
                """)
            .query(Long.class)
            .single();

        assertThat(count).isEqualTo(0L);
    }
}
