package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = "test.isolation=BuyerWalletSchemaMigrationTest")
class BuyerWalletSchemaMigrationTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private UserService users;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("wallet-schema-" + id + "@t.local", "Wallet User"));
        return id;
    }

    private void createWallet(UUID buyerId) {
        jdbc.sql("INSERT INTO payment.buyer_wallet (buyer_id, balance) VALUES (:buyerId, 0)")
            .param("buyerId", buyerId)
            .update();
    }

    @Test
    void allFourTablesExistInPaymentSchema() {
        var tables = jdbc.sql("""
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'payment'
                  AND table_name IN (
                      'buyer_wallet',
                      'buyer_wallet_transaction',
                      'buyer_withdrawal',
                      'refund_request'
                  )
                ORDER BY table_name
                """)
            .query(String.class)
            .list();

        assertThat(tables).containsExactlyElementsOf(List.of(
            "buyer_wallet",
            "buyer_wallet_transaction",
            "buyer_withdrawal",
            "refund_request"
        ));
    }

    @Test
    void buyerWalletRejectsNegativeBalance() {
        var buyerId = mirroredUser();

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.buyer_wallet (buyer_id, balance)
                VALUES (:buyerId, -1)
                """)
            .param("buyerId", buyerId)
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void buyerWithdrawalEnforcesMinimumAmount() {
        var buyerId = mirroredUser();
        createWallet(buyerId);

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.buyer_withdrawal (
                    id, buyer_id, amount, bank_bin, bank_code, bank_name, bank_account, bank_holder
                ) VALUES (
                    :id, :buyerId, 49999, '970422', 'MB', 'MB Bank', '0900123456', 'NGUYEN VAN A'
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);

        var acceptedId = UUID.randomUUID();
        var inserted = jdbc.sql("""
                INSERT INTO payment.buyer_withdrawal (
                    id, buyer_id, amount, bank_bin, bank_code, bank_name, bank_account, bank_holder
                ) VALUES (
                    :id, :buyerId, 50000, '970422', 'MB', 'MB Bank', '0900123456', 'NGUYEN VAN A'
                )
                """)
            .param("id", acceptedId)
            .param("buyerId", buyerId)
            .update();

        assertThat(inserted).isEqualTo(1);
    }

    @Test
    void buyerWalletTransactionRejectsZeroAmountAndDuplicateIdempotencyKey() {
        var buyerId = mirroredUser();
        createWallet(buyerId);

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.buyer_wallet_transaction (
                    id, buyer_id, type, amount, balance_after,
                    reference_type, reference_id, idempotency_key, description
                ) VALUES (
                    :id, :buyerId, 'REFUND_ORDER_CANCEL', 0, 0,
                    'REFUND_REQUEST', :refId, :idemKey, 'Zero amount test'
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("refId", UUID.randomUUID())
            .param("idemKey", "bwt:zero:" + UUID.randomUUID())
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);

        var idemKey = "bwt:dup:" + UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO payment.buyer_wallet_transaction (
                    id, buyer_id, type, amount, balance_after,
                    reference_type, reference_id, idempotency_key, description
                ) VALUES (
                    :id, :buyerId, 'REFUND_ORDER_CANCEL', 10000, 10000,
                    'REFUND_REQUEST', :refId, :idemKey, 'First entry'
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("refId", UUID.randomUUID())
            .param("idemKey", idemKey)
            .update();

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.buyer_wallet_transaction (
                    id, buyer_id, type, amount, balance_after,
                    reference_type, reference_id, idempotency_key, description
                ) VALUES (
                    :id, :buyerId, 'REFUND_ORDER_CANCEL', 10000, 20000,
                    'REFUND_REQUEST', :refId, :idemKey, 'Duplicate entry'
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("refId", UUID.randomUUID())
            .param("idemKey", idemKey)
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void refundRequestEnforcesConstraints() {
        var buyerId = mirroredUser();

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.refund_request (
                    id, buyer_id, source_type, amount, reason, idempotency_key
                ) VALUES (
                    :id, :buyerId, 'ORDER_CANCEL', 0, 'Zero amount', :idemKey
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("idemKey", "rreq:zero:" + UUID.randomUUID())
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.refund_request (
                    id, buyer_id, source_type, amount, reason, idempotency_key
                ) VALUES (
                    :id, :buyerId, 'INVALID_SOURCE', 10000, 'Bad source', :idemKey
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("idemKey", "rreq:src:" + UUID.randomUUID())
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.refund_request (
                    id, buyer_id, source_type, amount, reason, status, idempotency_key
                ) VALUES (
                    :id, :buyerId, 'ORDER_CANCEL', 10000, 'Bad status', 'INVALID_STATUS', :idemKey
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("idemKey", "rreq:st:" + UUID.randomUUID())
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);

        var idemKey = "rreq:dup:" + UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO payment.refund_request (
                    id, buyer_id, source_type, amount, reason, idempotency_key
                ) VALUES (
                    :id, :buyerId, 'ORDER_CANCEL', 25000, 'First request', :idemKey
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("idemKey", idemKey)
            .update();

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payment.refund_request (
                    id, buyer_id, source_type, amount, reason, idempotency_key
                ) VALUES (
                    :id, :buyerId, 'ORDER_CANCEL', 25000, 'Duplicate request', :idemKey
                )
                """)
            .param("id", UUID.randomUUID())
            .param("buyerId", buyerId)
            .param("idemKey", idemKey)
            .update())
            .isInstanceOf(DataIntegrityViolationException.class);
    }
}
