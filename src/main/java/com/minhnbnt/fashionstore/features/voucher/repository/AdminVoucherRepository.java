package com.minhnbnt.fashionstore.features.voucher.repository;

import com.minhnbnt.fashionstore.model.AdminVoucher;
import com.minhnbnt.fashionstore.model.VoucherDiscountType;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AdminVoucherRepository {

    private final JdbcClient jdbc;

    public AdminVoucher save(AdminVoucher voucher) {
        var sql = """
            INSERT INTO shop.admin_voucher (
                id, code, name, description, discount_type, discount_value,
                max_discount_amount, min_order_subtotal, visibility,
                usage_limit, used_count, starts_at, ends_at,
                active, created_by, created_at, updated_at
            ) VALUES (
                :id, :code, :name, :description, :discountType, :discountValue,
                :maxDiscountAmount, :minOrderSubtotal, :visibility,
                :usageLimit, :usedCount, :startsAt, :endsAt,
                :active, :createdBy, :createdAt, :updatedAt
            )
            ON CONFLICT (id) DO UPDATE SET
                code = EXCLUDED.code,
                name = EXCLUDED.name,
                description = EXCLUDED.description,
                discount_type = EXCLUDED.discount_type,
                discount_value = EXCLUDED.discount_value,
                max_discount_amount = EXCLUDED.max_discount_amount,
                min_order_subtotal = EXCLUDED.min_order_subtotal,
                visibility = EXCLUDED.visibility,
                usage_limit = EXCLUDED.usage_limit,
                used_count = EXCLUDED.used_count,
                starts_at = EXCLUDED.starts_at,
                ends_at = EXCLUDED.ends_at,
                active = EXCLUDED.active,
                created_by = EXCLUDED.created_by,
                updated_at = EXCLUDED.updated_at
            """;

        jdbc.sql(sql)
            .param("id", voucher.getId())
            .param("code", voucher.getCode())
            .param("name", voucher.getName())
            .param("description", voucher.getDescription())
            .param("discountType", voucher.getDiscountType().name())
            .param("discountValue", voucher.getDiscountValue())
            .param("maxDiscountAmount", voucher.getMaxDiscountAmount())
            .param("minOrderSubtotal", voucher.getMinOrderSubtotal())
            .param("visibility", voucher.getVisibility().name())
            .param("usageLimit", voucher.getUsageLimit())
            .param("usedCount", voucher.getUsedCount())
            .param("startsAt", utcOf(voucher.getStartsAt()))
            .param("endsAt", utcOf(voucher.getEndsAt()))
            .param("active", voucher.isActive())
            .param("createdBy", voucher.getCreatedBy())
            .param("createdAt", utcOf(voucher.getCreatedAt()))
            .param("updatedAt", utcOf(voucher.getUpdatedAt()))
            .update();

        voucher.markPersisted();
        return voucher;
    }

    public Optional<AdminVoucher> findById(UUID id) {
        return jdbc.sql("SELECT * FROM shop.admin_voucher WHERE id = :id")
            .param("id", id)
            .query(AdminVoucherRepository::mapRow)
            .optional();
    }

    public Optional<AdminVoucher> findByCode(String code) {
        return jdbc.sql("SELECT * FROM shop.admin_voucher WHERE code = :code")
            .param("code", code)
            .query(AdminVoucherRepository::mapRow)
            .optional();
    }

    public Optional<AdminVoucher> findLockedById(UUID id) {
        return jdbc.sql("SELECT * FROM shop.admin_voucher WHERE id = :id FOR UPDATE")
            .param("id", id)
            .query(AdminVoucherRepository::mapRow)
            .optional();
    }

    public Optional<AdminVoucher> findLockedByCode(String code) {
        return jdbc.sql("SELECT * FROM shop.admin_voucher WHERE code = :code FOR UPDATE")
            .param("code", code)
            .query(AdminVoucherRepository::mapRow)
            .optional();
    }

    public List<AdminVoucher> lockByCodes(Collection<String> codes) {
        if (codes.isEmpty()) {
            return List.of();
        }
        var sql = "SELECT * FROM shop.admin_voucher WHERE code IN (:codes) ORDER BY code FOR UPDATE";
        return jdbc.sql(sql)
            .param("codes", codes)
            .query(AdminVoucherRepository::mapRow)
            .list();
    }

    public List<AdminVoucher> findAllOrderByCreatedAtDesc() {
        var sql = """
            SELECT *
            FROM shop.admin_voucher
            ORDER BY created_at DESC, id DESC
            """;
        return jdbc.sql(sql)
            .query(AdminVoucherRepository::mapRow)
            .list();
    }

    public void deleteById(UUID id) {
        jdbc.sql("DELETE FROM shop.admin_voucher WHERE id = :id")
            .param("id", id)
            .update();
    }

    public void decrementUsedCount(UUID id, Instant now) {
        var sql = """
            UPDATE shop.admin_voucher
            SET used_count = GREATEST(0, used_count - 1),
                updated_at = :now
            WHERE id = :id
            """;
        jdbc.sql(sql)
            .param("id", id)
            .param("now", utcOf(now))
            .update();
    }

    private static AdminVoucher mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminVoucher(
            Objects.requireNonNull(rs.getObject("id", UUID.class)),
            Objects.requireNonNull(rs.getString("code")),
            Objects.requireNonNull(rs.getString("name")),
            Objects.requireNonNull(rs.getString("description")),
            VoucherDiscountType.valueOf(Objects.requireNonNull(rs.getString("discount_type"))),
            rs.getLong("discount_value"),
            nullableLongOf(rs, "max_discount_amount"),
            rs.getLong("min_order_subtotal"),
            VoucherVisibility.valueOf(Objects.requireNonNull(rs.getString("visibility"))),
            nullableIntOf(rs, "usage_limit"),
            rs.getInt("used_count"),
            instantOf(rs, "starts_at"),
            instantOf(rs, "ends_at"),
            rs.getBoolean("active"),
            rs.getObject("created_by", UUID.class),
            instantOf(rs, "created_at"),
            instantOf(rs, "updated_at"),
            false
        );
    }

    private static @Nullable Long nullableLongOf(ResultSet rs, String column) throws SQLException {
        var value = rs.getLong(column);
        if (rs.wasNull()) {
            return null;
        }
        return value;
    }

    private static @Nullable Integer nullableIntOf(ResultSet rs, String column) throws SQLException {
        var value = rs.getInt(column);
        if (rs.wasNull()) {
            return null;
        }
        return value;
    }

    private static Instant instantOf(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class)).toInstant();
    }

    private static OffsetDateTime utcOf(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
