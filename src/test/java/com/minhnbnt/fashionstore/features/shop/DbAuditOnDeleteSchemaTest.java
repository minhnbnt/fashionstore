package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.features.shop.service.ShopService;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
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
 * Audit 2026-12-05 mục 10 — chính sách ON DELETE một luật chung (V53):
 * <ul>
 *   <li>Bảng tiền/chứng cứ ({@code seller_settlement}, {@code seller_withdrawal},
 *       {@code return_request}) không được CASCADE theo cha — xoá shop/order không được
 *       cuốn sổ sách tiền và chứng cứ đổi trả đi theo. Policy là RESTRICT.</li>
 *   <li>Member của aggregate ({@code order_item}, {@code order_status_history}...) giữ
 *       CASCADE theo thiết kế — root là đơn vị xoá.</li>
 *   <li>Actor ref nullable → SET NULL; FK sang {@code upload} không ON DELETE ("vệ sĩ").</li>
 * </ul>
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbAuditOnDeleteSchemaTest {

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("ondelete-" + id + "@t.local", "OnDelete User"));
        return id;
    }

    @Test
    void moneyAndEvidenceTablesNeverCascadeDeletes() {
        record Fk(String table, String definition) {}

        var cascading = jdbc.sql("""
            SELECT conrelid::regclass::text AS tbl, pg_get_constraintdef(oid) AS def
            FROM pg_constraint
            WHERE contype = 'f'
              AND conrelid IN (
                  'shop.seller_settlement'::regclass,
                  'shop.seller_withdrawal'::regclass,
                  'orders.return_request'::regclass
              )
              AND pg_get_constraintdef(oid) LIKE '%ON DELETE CASCADE%'
            ORDER BY 1, 2
            """)
            .query((rs, rowNum) -> new Fk(rs.getString(1), rs.getString(2)))
            .list();

        assertThat(cascading).isEmpty();
    }

    @Test
    void deletingShopWithWithdrawalsIsBlocked() {
        var ownerId = mirroredUser();
        var shop = shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Withdraw Block", "withdraw-block-" + UUID.randomUUID())
        );
        jdbc.sql("""
            INSERT INTO shop.seller_withdrawal (id, shop_id, amount, bank_name, bank_account, bank_holder)
            VALUES (:id, :shop, 100000, 'Vietcombank', '0123456789', 'NGUYEN VAN A')
            """)
            .param("id", UUID.randomUUID())
            .param("shop", shop.id())
            .update();

        assertThatThrownBy(() -> jdbc.sql("DELETE FROM shop.shop WHERE id = :id")
            .param("id", shop.id())
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.sql("SELECT count(*) FROM shop.seller_withdrawal WHERE shop_id = :shop")
            .param("shop", shop.id())
            .query((rs, rowNum) -> rs.getLong(1))
            .single()).isEqualTo(1);
    }
}
