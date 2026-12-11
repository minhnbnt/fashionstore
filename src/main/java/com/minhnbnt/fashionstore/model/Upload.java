package com.minhnbnt.fashionstore.model;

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

@Table(schema = "upload", name = "upload")
@Getter
@AllArgsConstructor(onConstructor_ = @PersistenceCreator)
public class Upload implements Persistable<UUID> {

    @Id
    private UUID id;

    private String s3Key;

    private String contentType;

    /** Người tạo upload qua presign (JWT subject); NULL với hàng cũ/seeder/importer. */
    private @Nullable UUID ownerId;

    private Instant createdAt;

    @Transient
    private boolean newRecord;

    public static Upload create(String s3Key, String contentType) {
        return create(s3Key, contentType, null);
    }

    public static Upload create(String s3Key, String contentType, @Nullable UUID ownerId) {
        return new Upload(UUID.randomUUID(), s3Key, contentType, ownerId, Instant.now(), true);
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
