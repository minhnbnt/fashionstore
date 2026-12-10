package com.minhnbnt.fashionstore.model;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Trạng thái tài khoản ({@code ACTIVE}/{@code LOCKED}) KHÔNG nằm ở đây — derive từ dòng mới nhất
 * của {@code identity.user_status_history} (V57), không có dòng nào = ACTIVE. Đọc qua
 * {@code UserCurrentStatusRepository}.
 */
@Table(schema = "identity", name = "user_profile")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class UserProfile implements Persistable<UUID> {

    @Id
    private UUID id;

    private String email;

    private String displayName;

    private @Nullable UUID avatarUploadId;

    private UserRole role;

    private Instant createdAt;

    @Transient
    @Getter(AccessLevel.NONE)
    private boolean newRecord;

    public static UserProfile create(UUID id, String email, String displayName) {
        return new UserProfile(id, email, displayName, null, UserRole.CUSTOMER, Instant.now(), true);
    }

    public void rename(String displayName) {
        this.displayName = displayName;
    }

    public void changeEmail(String email) {
        this.email = email;
    }

    public void changeAvatar(@Nullable UUID avatarUploadId) {
        this.avatarUploadId = avatarUploadId;
    }

    /**
     * Chỉ nâng role (CUSTOMER → SHOP → ADMIN). Role thấp hơn hiện tại thì bỏ qua.
     */
    public void grantRole(UserRole granted) {
        if (granted.compareTo(role) > 0) {
            role = granted;
        }
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newRecord;
    }
}
