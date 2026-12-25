-- V70__buyer_wallet.sql
-- Ví người mua (buyer wallet), sổ cái giao dịch ví, yêu cầu rút tiền và hàng đợi hoàn tiền.
-- Schema-qualified theo quy ước domain schema (V54).
-- Backfill idempotent: KHÔNG tự động cộng tiền vào ví, chỉ tạo yêu cầu refund_request ở trạng thái PENDING.

CREATE TABLE payment.buyer_wallet (
    buyer_id UUID PRIMARY KEY REFERENCES identity.user_profile (id),
    balance BIGINT NOT NULL DEFAULT 0 CHECK (balance >= 0),
    bank_bin TEXT,
    bank_code TEXT,
    bank_name TEXT,
    bank_account TEXT,
    bank_holder TEXT,
    bank_verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TRIGGER trg_buyer_wallet_updated BEFORE UPDATE ON payment.buyer_wallet
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE payment.refund_request (
    id UUID PRIMARY KEY,
    buyer_id UUID NOT NULL REFERENCES identity.user_profile (id),
    source_type TEXT NOT NULL
        CHECK (source_type IN ('ORDER_CANCEL', 'RETURN_VIETQR', 'RETURN_COD', 'OVERPAYMENT', 'UNDERPAYMENT')),
    order_id UUID REFERENCES orders.orders (id),
    return_request_id UUID REFERENCES orders.return_request (id),
    transaction_id UUID REFERENCES payment.payment_transaction (id),
    amount BIGINT NOT NULL CHECK (amount > 0),
    reason TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'CREDITED_TO_WALLET', 'REJECTED', 'CANCELLED')),
    idempotency_key TEXT NOT NULL UNIQUE,
    admin_note TEXT,
    reject_reason TEXT,
    processed_by UUID REFERENCES identity.user_profile (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ
);

CREATE INDEX idx_refund_req_status_created
    ON payment.refund_request (status, created_at DESC);
CREATE INDEX idx_refund_req_buyer_created
    ON payment.refund_request (buyer_id, created_at DESC);
CREATE INDEX idx_refund_req_tx_pending
    ON payment.refund_request (transaction_id) WHERE status = 'PENDING';

CREATE TABLE payment.buyer_wallet_transaction (
    id UUID PRIMARY KEY,
    buyer_id UUID NOT NULL REFERENCES payment.buyer_wallet (buyer_id),
    type TEXT NOT NULL
        CHECK (type IN (
            'REFUND_ORDER_CANCEL',
            'REFUND_RETURN',
            'REFUND_OVERPAYMENT',
            'REFUND_UNDERPAYMENT',
            'WITHDRAWAL_HOLD',
            'WITHDRAWAL_RELEASE'
        )),
    amount BIGINT NOT NULL CHECK (amount <> 0),
    balance_after BIGINT NOT NULL CHECK (balance_after >= 0),
    reference_type TEXT NOT NULL,
    reference_id UUID NOT NULL,
    idempotency_key TEXT NOT NULL UNIQUE,
    description TEXT NOT NULL,
    created_by UUID REFERENCES identity.user_profile (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_bwt_buyer_created
    ON payment.buyer_wallet_transaction (buyer_id, created_at DESC);

CREATE TABLE payment.buyer_withdrawal (
    id UUID PRIMARY KEY,
    buyer_id UUID NOT NULL REFERENCES payment.buyer_wallet (buyer_id),
    amount BIGINT NOT NULL CHECK (amount >= 50000),
    bank_bin TEXT NOT NULL,
    bank_code TEXT,
    bank_name TEXT NOT NULL,
    bank_account TEXT NOT NULL,
    bank_holder TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'REQUESTED'
        CHECK (status IN ('REQUESTED', 'COMPLETED', 'REJECTED', 'CANCELLED')),
    admin_note TEXT,
    reject_reason TEXT,
    processed_by UUID REFERENCES identity.user_profile (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ
);

CREATE INDEX idx_bwd_buyer_created
    ON payment.buyer_withdrawal (buyer_id, created_at DESC);
CREATE INDEX idx_bwd_status_created
    ON payment.buyer_withdrawal (status, created_at DESC);

-- Backfill (a1): giao dịch UNDERPAID đang chờ hoàn -> order_id để NULL giống luồng runtime
INSERT INTO payment.refund_request (
    id,
    buyer_id,
    source_type,
    order_id,
    return_request_id,
    transaction_id,
    amount,
    reason,
    status,
    idempotency_key,
    created_at
)
SELECT
    gen_random_uuid(),
    pt.buyer_id,
    'UNDERPAYMENT',
    NULL,
    NULL,
    pt.id,
    pt.refund_amount,
    COALESCE(NULLIF(trim(pt.refund_reason), ''), 'Yêu cầu hoàn tiền chuyển thiếu tồn đọng'),
    'PENDING',
    'rreq:legacy:tx:' || pt.id::text,
    COALESCE(pt.updated_at, pt.created_at)
FROM payment.payment_transaction pt
WHERE pt.refund_status = 'PENDING'
  AND pt.refund_amount > 0
  AND pt.status = 'UNDERPAID'
ON CONFLICT (idempotency_key) DO NOTHING;

-- Backfill (a2): giao dịch VietQR khác đang chờ hoàn tiền -> tách từng đơn REFUND_PENDING (nếu có)
INSERT INTO payment.refund_request (
    id,
    buyer_id,
    source_type,
    order_id,
    return_request_id,
    transaction_id,
    amount,
    reason,
    status,
    idempotency_key,
    created_at
)
SELECT
    gen_random_uuid(),
    o.buyer_id,
    'ORDER_CANCEL',
    o.id,
    NULL,
    pt.id,
    o.total,
    COALESCE(NULLIF(trim(pt.refund_reason), ''), 'Hoàn tiền đơn #' || o.code || ' tồn đọng'),
    'PENDING',
    'rreq:legacy:order:' || o.id::text,
    COALESCE(pt.updated_at, pt.created_at)
FROM payment.payment_transaction pt
JOIN payment.payment_transaction_order pto ON pto.transaction_id = pt.id
JOIN orders.orders o ON o.id = pto.order_id
WHERE pt.refund_status = 'PENDING'
  AND pt.refund_amount > 0
  AND pt.status <> 'UNDERPAID'
  AND o.payment_status = 'REFUND_PENDING'
  AND o.total > 0
ON CONFLICT (idempotency_key) DO NOTHING;

-- Backfill (a3): fallback nếu giao dịch VietQR khác đang chờ hoàn nhưng không còn đơn REFUND_PENDING
INSERT INTO payment.refund_request (
    id,
    buyer_id,
    source_type,
    order_id,
    return_request_id,
    transaction_id,
    amount,
    reason,
    status,
    idempotency_key,
    created_at
)
SELECT
    gen_random_uuid(),
    pt.buyer_id,
    'ORDER_CANCEL',
    NULL,
    NULL,
    pt.id,
    pt.refund_amount,
    COALESCE(NULLIF(trim(pt.refund_reason), ''), 'Yêu cầu hoàn tiền tồn đọng'),
    'PENDING',
    'rreq:legacy:tx:' || pt.id::text,
    COALESCE(pt.updated_at, pt.created_at)
FROM payment.payment_transaction pt
WHERE pt.refund_status = 'PENDING'
  AND pt.refund_amount > 0
  AND pt.status <> 'UNDERPAID'
  AND NOT EXISTS (
      SELECT 1
      FROM payment.payment_transaction_order pto
      JOIN orders.orders o ON o.id = pto.order_id
      WHERE pto.transaction_id = pt.id
        AND o.payment_status = 'REFUND_PENDING'
  )
ON CONFLICT (idempotency_key) DO NOTHING;

-- Backfill (b): các đơn COD đang chờ hoàn tiền (không có bản ghi payment_transaction_order)
-- nối với yêu cầu trả hàng COMPLETED mới nhất có refund_amount > 0
INSERT INTO payment.refund_request (
    id,
    buyer_id,
    source_type,
    order_id,
    return_request_id,
    transaction_id,
    amount,
    reason,
    status,
    idempotency_key,
    created_at
)
SELECT
    gen_random_uuid(),
    o.buyer_id,
    'RETURN_COD',
    o.id,
    rr.id,
    NULL,
    rr.refund_amount,
    COALESCE(NULLIF(trim(rr.reason), ''), 'Hoàn tiền đổi trả COD đơn #' || o.code),
    'PENDING',
    'rreq:legacy:ret:' || rr.id::text,
    COALESCE(rr.updated_at, rr.created_at)
FROM orders.orders o
JOIN LATERAL (
    SELECT r.id, r.refund_amount, r.reason, r.updated_at, r.created_at
    FROM orders.return_request r
    WHERE r.order_id = o.id
      AND r.status = 'COMPLETED'
      AND r.refund_amount > 0
    ORDER BY r.updated_at DESC, r.created_at DESC, r.id DESC
    LIMIT 1
) rr ON TRUE
WHERE o.payment_status = 'REFUND_PENDING'
  AND NOT EXISTS (
      SELECT 1
      FROM payment.payment_transaction_order pto
      WHERE pto.order_id = o.id
  )
ON CONFLICT (idempotency_key) DO NOTHING;
