package com.minhnbnt.fashionstore.model;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Table;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Table("shop")
@Getter
public class Shop implements Persistable<UUID> {

    @Id
    private UUID id;

    private String name;

    private String slug;

    private String description;

    private @Nullable UUID logoUploadId;

    private @Nullable UUID bannerUploadId;

    private ShopStatus status;

    private @Nullable String statusReason;

    private @Nullable UUID approvedBy;

    private @Nullable Instant approvedAt;

    private Instant submittedAt;

    private @Nullable String phone;

    private @Nullable String address;

    private @Nullable String returnPolicy;

    private int processingDays;

    private String sellerType;

    private @Nullable String taxCode;

    private @Nullable String idNumber;

    private @Nullable UUID idDocUploadId;

    private @Nullable UUID businessCertUploadId;

    private @Nullable Double rating;

    private int ratingCount;

    private int followerCount;

    private @Nullable String bankName;

    private @Nullable String bankAccount;

    private @Nullable String bankHolder;

    private @Nullable String autoReplyText;

    private @Nullable String workingHours;

    private @Nullable String legalName;

    private @Nullable UUID idFrontUploadId;

    private @Nullable UUID idBackUploadId;

    private @Nullable UUID idSelfieUploadId;

    private @Nullable String idIssuedDate;

    private @Nullable String idIssuedPlace;

    private String kycStatus;

    private @Nullable String kycRejectionReason;

    private boolean isTrusted;

    private Instant createdAt;

    private Instant updatedAt;

    @Transient
    private boolean newRecord;

    @PersistenceCreator
    public Shop(
        UUID id,
        String name,
        String slug,
        String description,
        @Nullable UUID logoUploadId,
        @Nullable UUID bannerUploadId,
        ShopStatus status,
        @Nullable String statusReason,
        @Nullable UUID approvedBy,
        @Nullable Instant approvedAt,
        Instant submittedAt,
        @Nullable String phone,
        @Nullable String address,
        @Nullable String returnPolicy,
        int processingDays,
        String sellerType,
        @Nullable String taxCode,
        @Nullable String idNumber,
        @Nullable UUID idDocUploadId,
        @Nullable UUID businessCertUploadId,
        @Nullable Double rating,
        int ratingCount,
        int followerCount,
        @Nullable String bankName,
        @Nullable String bankAccount,
        @Nullable String bankHolder,
        @Nullable String autoReplyText,
        @Nullable String workingHours,
        @Nullable String legalName,
        @Nullable UUID idFrontUploadId,
        @Nullable UUID idBackUploadId,
        @Nullable UUID idSelfieUploadId,
        @Nullable String idIssuedDate,
        @Nullable String idIssuedPlace,
        @Nullable String kycStatus,
        @Nullable String kycRejectionReason,
        @Nullable Boolean isTrusted,
        Instant createdAt,
        Instant updatedAt) {
        this.id = id;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.logoUploadId = logoUploadId;
        this.bannerUploadId = bannerUploadId;
        this.status = status;
        this.statusReason = statusReason;
        this.approvedBy = approvedBy;
        this.approvedAt = approvedAt;
        if (submittedAt != null) {
            this.submittedAt = submittedAt;
        } else if (createdAt != null) {
            this.submittedAt = createdAt;
        } else {
            this.submittedAt = Instant.now();
        }
        this.phone = phone;
        this.address = address;
        this.returnPolicy = returnPolicy;
        if (processingDays <= 0) {
            this.processingDays = 2;
        } else {
            this.processingDays = processingDays;
        }
        if (sellerType == null) {
            this.sellerType = "INDIVIDUAL";
        } else {
            this.sellerType = sellerType;
        }
        this.taxCode = taxCode;
        this.idNumber = idNumber;
        this.idDocUploadId = idDocUploadId;
        this.businessCertUploadId = businessCertUploadId;
        this.rating = rating;
        this.ratingCount = ratingCount;
        this.followerCount = followerCount;
        this.bankName = bankName;
        this.bankAccount = bankAccount;
        this.bankHolder = bankHolder;
        this.autoReplyText = autoReplyText;
        this.workingHours = workingHours;
        this.legalName = legalName;
        this.idFrontUploadId = idFrontUploadId;
        this.idBackUploadId = idBackUploadId;
        this.idSelfieUploadId = idSelfieUploadId;
        this.idIssuedDate = idIssuedDate;
        this.idIssuedPlace = idIssuedPlace;
        if (kycStatus == null) {
            this.kycStatus = "PENDING_REVIEW";
        } else {
            this.kycStatus = kycStatus;
        }
        this.kycRejectionReason = kycRejectionReason;
        this.isTrusted = isTrusted != null && isTrusted;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.newRecord = false;
    }

    public boolean isTrusted() {
        return isTrusted || "VERIFIED".equalsIgnoreCase(kycStatus);
    }

    public void setTrusted(boolean trusted) {
        this.isTrusted = trusted;
        this.updatedAt = Instant.now();
    }


    public static Shop create(
        String name,
        String slug,
        String description,
        @Nullable UUID logoUploadId,
        @Nullable UUID bannerUploadId,
        @Nullable String phone,
        @Nullable String address,
        @Nullable String sellerType,
        @Nullable String legalName,
        @Nullable String idNumber,
        @Nullable String idIssuedDate,
        @Nullable String idIssuedPlace,
        @Nullable String taxCode,
        @Nullable UUID idFrontUploadId,
        @Nullable UUID idBackUploadId,
        @Nullable UUID idSelfieUploadId,
        @Nullable UUID businessCertUploadId,
        @Nullable String bankName,
        @Nullable String bankAccount,
        @Nullable String bankHolder) {
        var now = Instant.now();
        var effectiveSellerType = "INDIVIDUAL";
        if (sellerType != null) {
            effectiveSellerType = sellerType;
        }
        var shop = new Shop(
            UUID.randomUUID(), name, slug, description, logoUploadId, bannerUploadId,
            ShopStatus.PENDING, null, null, null, now,
            phone, address, null, 2, effectiveSellerType,
            taxCode, idNumber, idFrontUploadId, businessCertUploadId,
            null, 0, 0,
            bankName, bankAccount, bankHolder,
            null, null,
            legalName, idFrontUploadId, idBackUploadId, idSelfieUploadId, idIssuedDate, idIssuedPlace,
            "PENDING_REVIEW", null, false,
            now, now
        );
        shop.newRecord = true;
        return shop;
    }

    public void approve(UUID adminId) {
        if (status != ShopStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending shops can be approved");
        }
        status = ShopStatus.APPROVED;
        statusReason = null;
        kycStatus = "VERIFIED";
        approvedBy = adminId;
        approvedAt = Instant.now();
        updatedAt = Instant.now();
    }

    public void reject(@Nullable String reason) {
        if (status != ShopStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending shops can be rejected");
        }
        status = ShopStatus.REJECTED;
        statusReason = reason;
        kycStatus = "REJECTED";
        kycRejectionReason = reason;
        updatedAt = Instant.now();
    }

    public void reject() {
        reject(null);
    }

    /**
     * Cập nhật lại toàn bộ hồ sơ đăng ký & eKYC khi shop đang bị từ chối (giữ nguyên slug).
     */
    public void updateRegistration(
        String name,
        String description,
        UUID logoUploadId,
        UUID bannerUploadId,
        String phone,
        String address,
        @Nullable String sellerType,
        String legalName,
        String idNumber,
        String idIssuedDate,
        String idIssuedPlace,
        @Nullable String taxCode,
        UUID idFrontUploadId,
        UUID idBackUploadId,
        UUID idSelfieUploadId,
        @Nullable UUID businessCertUploadId,
        String bankName,
        String bankAccount,
        String bankHolder) {
        if (status != ShopStatus.REJECTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only rejected shops can update registration");
        }
        this.name = name;
        this.description = description;
        this.logoUploadId = logoUploadId;
        this.bannerUploadId = bannerUploadId;
        this.phone = phone;
        this.address = address;
        if (sellerType != null) {
            this.sellerType = sellerType;
        } else {
            this.sellerType = "INDIVIDUAL";
        }
        this.legalName = legalName;
        this.idNumber = idNumber;
        this.idIssuedDate = idIssuedDate;
        this.idIssuedPlace = idIssuedPlace;
        this.taxCode = taxCode;
        this.idDocUploadId = idFrontUploadId;
        this.idFrontUploadId = idFrontUploadId;
        this.idBackUploadId = idBackUploadId;
        this.idSelfieUploadId = idSelfieUploadId;
        this.businessCertUploadId = businessCertUploadId;
        this.bankName = bankName;
        this.bankAccount = bankAccount;
        this.bankHolder = bankHolder;
        this.updatedAt = Instant.now();
    }

    /**
     * Owner sửa hồ sơ xong gửi duyệt lại, xếp cuối hàng đợi theo submittedAt mới.
     */
    public void resubmit() {
        if (status != ShopStatus.REJECTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only rejected shops can be resubmitted");
        }
        status = ShopStatus.PENDING;
        statusReason = null;
        kycStatus = "PENDING_REVIEW";
        kycRejectionReason = null;
        submittedAt = Instant.now();
        updatedAt = Instant.now();
    }

    public void suspend(@Nullable String reason) {
        if (status != ShopStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only approved shops can be suspended");
        }
        status = ShopStatus.SUSPENDED;
        statusReason = reason;
        updatedAt = Instant.now();
    }

    public void suspend() {
        suspend(null);
    }

    public void reinstate() {
        if (status != ShopStatus.SUSPENDED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only suspended shops can be reinstated");
        }
        status = ShopStatus.APPROVED;
        statusReason = null;
        updatedAt = Instant.now();
    }

    public void unsuspend() {
        reinstate();
    }

    public void updateDetails(
        @Nullable String name,
        @Nullable String description,
        @Nullable UUID logoUploadId,
        @Nullable UUID bannerUploadId) {
        if (name != null) {
            this.name = name;
        }
        if (description != null) {
            this.description = description;
        }
        // Media: null = xoá (service quyết định), id = đặt/đổi. Giữ nguyên do service echo id cũ.
        this.logoUploadId = logoUploadId;
        this.bannerUploadId = bannerUploadId;
        updatedAt = Instant.now();
    }

    public void updateProfile(
        @Nullable String phone,
        @Nullable String address,
        @Nullable String returnPolicy,
        @Nullable Integer processingDays,
        @Nullable String bankName,
        @Nullable String bankAccount,
        @Nullable String bankHolder,
        @Nullable String autoReplyText,
        @Nullable String workingHours) {
        if (phone != null) {
            this.phone = phone;
        }
        if (address != null) {
            this.address = address;
        }
        if (returnPolicy != null) {
            this.returnPolicy = returnPolicy;
        }
        if (processingDays != null) {
            if (processingDays < 1 || processingDays > 3) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Processing days must be between 1 and 3 days"
                );
            }
            this.processingDays = processingDays;
        }
        if (bankName != null) {
            this.bankName = bankName;
        }
        if (bankAccount != null) {
            this.bankAccount = bankAccount;
        }
        if (bankHolder != null) {
            this.bankHolder = bankHolder;
        }
        if (autoReplyText != null) {
            this.autoReplyText = autoReplyText;
        }
        if (workingHours != null) {
            this.workingHours = workingHours;
        }
        updatedAt = Instant.now();
    }

    public void incrementFollowers() {
        this.followerCount++;
        this.updatedAt = Instant.now();
    }

    public void decrementFollowers() {
        if (this.followerCount > 0) {
            this.followerCount--;
            this.updatedAt = Instant.now();
        }
    }

    public void updateRating(double newRating, int newRatingCount) {
        this.rating = newRating;
        this.ratingCount = newRatingCount;
        this.updatedAt = Instant.now();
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
