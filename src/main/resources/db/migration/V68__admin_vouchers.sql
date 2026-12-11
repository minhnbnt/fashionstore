-- V68__admin_vouchers.sql (renumbered from V54 when porting feature/admin-voucher
-- onto master >= V67; schema-qualified per V54 domain layout)

CREATE TABLE shop.admin_voucher (
    id UUID PRIMARY KEY,
    code TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    discount_type TEXT NOT NULL CHECK (discount_type IN ('FIXED_AMOUNT','PERCENTAGE')),
    discount_value BIGINT NOT NULL CHECK (discount_value > 0),
    max_discount_amount BIGINT CHECK (max_discount_amount IS NULL OR max_discount_amount > 0),
    min_order_subtotal BIGINT NOT NULL DEFAULT 0 CHECK (min_order_subtotal >= 0),
    visibility TEXT NOT NULL DEFAULT 'PUBLIC' CHECK (visibility IN ('PUBLIC','PRIVATE')),
    usage_limit INT CHECK (usage_limit IS NULL OR usage_limit > 0),
    used_count INT NOT NULL DEFAULT 0 CHECK (
        used_count >= 0 AND (usage_limit IS NULL OR used_count <= usage_limit)
    ),
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by UUID REFERENCES identity.user_profile (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at),
    CHECK (discount_type <> 'PERCENTAGE' OR (discount_value BETWEEN 1 AND 99))
);

-- Backstop updated_at per V52 convention (guarded by DbAuditCleanupSchemaTest for shop schema).
CREATE TRIGGER trg_admin_voucher_updated BEFORE UPDATE ON shop.admin_voucher
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE orders.orders
    ADD COLUMN admin_voucher_id UUID REFERENCES shop.admin_voucher (id) ON DELETE SET NULL,
    ADD COLUMN admin_voucher_code TEXT,
    ADD COLUMN admin_discount_amount BIGINT NOT NULL DEFAULT 0 CHECK (admin_discount_amount >= 0);

ALTER TABLE orders.orders DROP CONSTRAINT IF EXISTS orders_total_math_check;
ALTER TABLE orders.orders ADD CONSTRAINT orders_total_math_check CHECK (
    discount_amount + admin_discount_amount <= subtotal
    AND total = subtotal + shipping_fee - discount_amount - admin_discount_amount
);

CREATE INDEX idx_orders_admin_voucher ON orders.orders (admin_voucher_id) WHERE admin_voucher_id IS NOT NULL;

ALTER TABLE settings.admin_config_audit DROP CONSTRAINT IF EXISTS admin_config_audit_entity_check;
ALTER TABLE settings.admin_config_audit ADD CONSTRAINT admin_config_audit_entity_check CHECK (
    entity IN ('CARRIER','SHIPPING_RATE','PAYMENT_GATEWAY','PAYMENT_TRANSACTION','SETTING','VOUCHER')
);
