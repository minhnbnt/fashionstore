package com.minhnbnt.fashionstore.features.identity;

import com.minhnbnt.fashionstore.model.AccountStatus;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Trạng thái hiện tại của tài khoản, derive từ dòng mới nhất của
 * {@code identity.user_status_history} — nguồn chân lý duy nhất kể từ V57 (cột
 * {@code user_profile.status}/{@code status_reason} đã bị drop). Register không ghi history
 * nên <b>không có dòng nào = ACTIVE</b>.
 *
 * <p>Fragment SQL dưới đây nhét vào query khác và <b>giả định alias ngoài của bảng
 * {@code identity.user_profile} là {@code u}</b>. "Mới nhất" là
 * {@code ORDER BY created_at DESC, id DESC} — {@code id DESC} chỉ để tie-break deterministic.
 */
@Repository
@RequiredArgsConstructor
public class UserCurrentStatusRepository {

    /** Trạng thái hiện tại của user {@code u} (alias ngoài) — dùng trong SELECT/WHERE/GROUP BY. */
    public static final String CURRENT_STATUS_SQL = """
            COALESCE((SELECT h.to_status FROM identity.user_status_history h
             WHERE h.user_id = u.id
             ORDER BY h.created_at DESC, h.id DESC
             LIMIT 1), 'ACTIVE')""";

    /** Lý do hiện tại: reason của dòng mới nhất, rỗng/không có dòng → NULL. */
    public static final String CURRENT_REASON_SQL = """
            (SELECT NULLIF(h.reason, '') FROM identity.user_status_history h
             WHERE h.user_id = u.id
             ORDER BY h.created_at DESC, h.id DESC
             LIMIT 1)""";

    private final JdbcClient jdbc;

    public record CurrentUserStatus(AccountStatus status, @Nullable String reason) {
    }

    /** Trạng thái + lý do hiện tại của một user. Không có dòng history → ACTIVE, reason NULL. */
    public CurrentUserStatus findCurrent(UUID userId) {
        return jdbc.sql("""
                SELECT COALESCE(
                           (SELECT h.to_status FROM identity.user_status_history h
                            WHERE h.user_id = :userId
                            ORDER BY h.created_at DESC, h.id DESC
                            LIMIT 1), 'ACTIVE') AS status,
                       (SELECT NULLIF(h.reason, '') FROM identity.user_status_history h
                        WHERE h.user_id = :userId
                        ORDER BY h.created_at DESC, h.id DESC
                        LIMIT 1) AS reason
                """)
            .param("userId", userId)
            .query((rs, rowNum) -> new CurrentUserStatus(
                AccountStatus.valueOf(rs.getString("status")),
                rs.getString("reason")
            ))
            .single();
    }
}
