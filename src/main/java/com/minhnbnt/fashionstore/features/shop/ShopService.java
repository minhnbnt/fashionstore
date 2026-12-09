package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.dto.admin.AdminShopResponse;
import com.minhnbnt.fashionstore.dto.admin.StatusHistoryResponse;
import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.shop.CreateShopRequest;
import com.minhnbnt.fashionstore.dto.shop.ResubmitShopRequest;
import com.minhnbnt.fashionstore.dto.shop.ShopRegistrationResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopResponse;
import com.minhnbnt.fashionstore.dto.shop.UpdateShopProfileRequest;
import com.minhnbnt.fashionstore.dto.shop.UpdateShopRequest;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.MemberRole;
import com.minhnbnt.fashionstore.model.Shop;
import com.minhnbnt.fashionstore.model.ShopMember;
import com.minhnbnt.fashionstore.model.ShopStatus;
import com.minhnbnt.fashionstore.model.ShopStatusHistory;
import com.minhnbnt.fashionstore.security.ShopAccessChecker;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;

@Service
@RequiredArgsConstructor
public class ShopService {

    private final ShopRepository shops;

    private final ShopMemberRepository members;

    private final ShopStatusHistoryRepository histories;

    private final ShopAdminQueryRepository adminQueries;

    private final ShopFollowerRepository followers;

    private final ShopAccessChecker access;

    private final UploadRepository uploads;

    private final S3UrlService s3Urls;

    @Transactional
    public ShopResponse register(@NonNull UUID ownerId, @NonNull CreateShopRequest request) {

        requireBankHolderMatchesLegalName(request.bankHolder(), request.legalName());

        validateImageUpload(request.logoUploadId(), "Shop logo");
        validateImageUpload(request.bannerUploadId(), "Shop banner");
        validateImageUpload(request.idFrontUploadId(), "ID front");
        validateImageUpload(request.idBackUploadId(), "ID back");
        validateImageUpload(request.idSelfieUploadId(), "ID selfie");
        if (request.businessCertUploadId() != null) {
            validateBusinessCertUpload(request.businessCertUploadId());
        }

        var sellerType = trimOrNull(request.sellerType());
        if (sellerType == null) {
            sellerType = "INDIVIDUAL";
        }
        var shop = Shop.create(
            request.name().trim(),
            request.slug().trim(),
            request.description().trim(),
            request.logoUploadId(),
            request.bannerUploadId(),
            request.phone().trim(),
            request.address().trim(),
            sellerType,
            request.legalName().trim(),
            request.idNumber().trim(),
            request.idIssuedDate().trim(),
            request.idIssuedPlace().trim(),
            trimOrNull(request.taxCode()),
            request.idFrontUploadId(),
            request.idBackUploadId(),
            request.idSelfieUploadId(),
            request.businessCertUploadId(),
            request.bankName().trim(),
            request.bankAccount().trim(),
            request.bankHolder().trim()
        );
        try {
            shops.save(shop);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Slug already taken");
        }
        members.add(ShopMember.owner(shop.getId(), ownerId));
        histories.save(ShopStatusHistory.record(shop.getId(), null, shop.getStatus(), ownerId, ""));
        return toResponse(shop);
    }

    public record ShopSummary(UUID id, String name, @Nullable String slug, boolean approved) {}

    @Transactional(readOnly = true)
    public Map<UUID, ShopSummary> findShopSummariesByIds(@NonNull Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        var map = new LinkedHashMap<UUID, ShopSummary>();
        shops.findAllById(ids).forEach(shop -> map.put(
            shop.getId(),
            new ShopSummary(
                shop.getId(),
                shop.getName(),
                shop.getSlug(),
                shop.getStatus() == ShopStatus.APPROVED
            )
        ));
        return map;
    }

    @Transactional
    public ShopResponse approve(@NonNull UUID adminId, @NonNull UUID id) {
        return transition(adminId, id, "", shop -> shop.approve(adminId));
    }

    @Transactional
    public ShopResponse reject(@NonNull UUID adminId, @NonNull UUID id, @NonNull String reason) {
        return transition(adminId, id, reason, shop -> shop.reject(reason));
    }

    @Transactional
    public ShopResponse reject(@NonNull UUID adminId, @NonNull UUID id) {
        return reject(adminId, id, "");
    }

    @Transactional
    public ShopResponse suspend(@NonNull UUID adminId, @NonNull UUID id, @NonNull String reason) {
        return transition(adminId, id, reason, shop -> shop.suspend(reason));
    }

    @Transactional
    public ShopResponse suspend(@NonNull UUID adminId, @NonNull UUID id) {
        return suspend(adminId, id, "");
    }

    @Transactional
    public ShopResponse reinstate(@NonNull UUID adminId, @NonNull UUID id) {
        return transition(adminId, id, "", Shop::reinstate);
    }

    @Transactional
    public ShopResponse unsuspend(@NonNull UUID adminId, @NonNull UUID id) {
        return reinstate(adminId, id);
    }

    @Transactional
    public ShopResponse setTrusted(@NonNull UUID adminId, @NonNull UUID id, boolean trusted) {
        return transition(adminId, id, "", shop -> shop.setTrusted(trusted));
    }

    @Transactional
    public ShopResponse resubmit(@NonNull UUID ownerId, @NonNull UUID id) {
        return resubmit(ownerId, id, null);
    }

    @Transactional
    public ShopResponse resubmit(
        @NonNull UUID ownerId,
        @NonNull UUID id,
        @Nullable ResubmitShopRequest request
    ) {
        return transition(ownerId, id, "", shop -> {
            access.requireShopRole(ownerId, id, MemberRole.OWNER);

            if (request != null) {
                if (shop.getStatus() != ShopStatus.REJECTED) {
                    throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Only rejected shops can be resubmitted"
                    );
                }

                requireBankHolderMatchesLegalName(request.bankHolder(), request.legalName());

                validateImageUpload(request.logoUploadId(), "Shop logo");
                validateImageUpload(request.bannerUploadId(), "Shop banner");
                validateImageUpload(request.idFrontUploadId(), "ID front");
                validateImageUpload(request.idBackUploadId(), "ID back");
                validateImageUpload(request.idSelfieUploadId(), "ID selfie");
                if (request.businessCertUploadId() != null) {
                    validateBusinessCertUpload(request.businessCertUploadId());
                }

                var sellerType = trimOrNull(request.sellerType());
                if (sellerType == null) {
                    sellerType = "INDIVIDUAL";
                }
                shop.updateRegistration(
                    request.name().trim(),
                    request.description().trim(),
                    request.logoUploadId(),
                    request.bannerUploadId(),
                    request.phone().trim(),
                    request.address().trim(),
                    sellerType,
                    request.legalName().trim(),
                    request.idNumber().trim(),
                    request.idIssuedDate().trim(),
                    request.idIssuedPlace().trim(),
                    trimOrNull(request.taxCode()),
                    request.idFrontUploadId(),
                    request.idBackUploadId(),
                    request.idSelfieUploadId(),
                    request.businessCertUploadId(),
                    request.bankName().trim(),
                    request.bankAccount().trim(),
                    request.bankHolder().trim()
                );
            }

            shop.resubmit();
        });
    }

    @Transactional(readOnly = true)
    public ShopRegistrationResponse getRegistration(@NonNull UUID ownerId, @NonNull UUID id) {
        var shop = shops.findById(id).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        access.requireShopRole(ownerId, id, MemberRole.OWNER);
        return toRegistrationResponse(shop);
    }

    /**
     * Tạm khóa mọi shop APPROVED mà user làm OWNER, dùng khi khóa tài khoản owner.
     */
    @Transactional
    public List<UUID> suspendOwnedShops(@NonNull UUID ownerId, @NonNull UUID adminId, @NonNull String reason) {
        var ids = adminQueries.findApprovedShopIdsOwnedBy(ownerId);
        for (var id : ids) {
            suspend(adminId, id, reason);
        }
        return ids;
    }

    @Transactional
    public ShopResponse update(@NonNull UUID userId, @NonNull UUID id, @NonNull UpdateShopRequest request) {
        var shop = lockedShop(id);
        access.requireShopRole(userId, id, MemberRole.OWNER, MemberRole.STAFF);

        if (request.logoUploadId() != null) {
            validateImageUpload(request.logoUploadId(), "Shop logo");
        }
        if (request.bannerUploadId() != null) {
            validateImageUpload(request.bannerUploadId(), "Shop banner");
        }

        shop.updateDetails(request.name(), request.description(), request.logoUploadId(), request.bannerUploadId());
        return toResponse(shops.save(shop));
    }

    @Transactional
    public ShopResponse updateProfile(
        @NonNull UUID userId,
        @NonNull UUID id,
        @NonNull UpdateShopProfileRequest request
    ) {
        var shop = lockedShop(id);
        access.requireShopRole(userId, id, MemberRole.OWNER);

        if (request.bankHolder() != null) {
            requireBankHolderMatchesLegalName(request.bankHolder(), shop.getLegalName());
        }

        shop.updateProfile(
            request.phone(),
            request.address(),
            request.returnPolicy(),
            request.processingDays(),
            request.bankName(),
            request.bankAccount(),
            request.bankHolder(),
            request.autoReplyText(),
            request.workingHours()
        );
        return toResponse(shops.save(shop));
    }

    @Transactional
    public void follow(@NonNull UUID userId, @NonNull UUID shopId) {
        var shop = shops.findById(shopId).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        var inserted = followers.add(shopId, userId);
        if (inserted > 0) {
            shop.incrementFollowers();
            shops.save(shop);
        }
    }

    @Transactional
    public void unfollow(@NonNull UUID userId, @NonNull UUID shopId) {
        var shop = shops.findById(shopId).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        var deleted = followers.remove(shopId, userId);
        if (deleted > 0) {
            shop.decrementFollowers();
            shops.save(shop);
        }
    }

    @Transactional(readOnly = true)
    public List<ShopResponse> getMine(@NonNull UUID userId) {
        var ids = members.findShopIdsByUser(userId);
        return StreamSupport.stream(shops.findAllById(ids).spliterator(), false)
            .sorted(Comparator.comparing(Shop::getCreatedAt).reversed())
            .map(this::toResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public ShopResponse getBySlug(@NonNull String slug) {
        var shop = shops.findBySlug(slug).orElse(null);
        if (shop == null) {
            try {
                var id = UUID.fromString(slug);
                shop = shops.findById(id).orElse(null);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (shop == null || shop.getStatus() != ShopStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        return toResponse(shop);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminShopResponse> searchForAdmin(
        @Nullable ShopStatus status,
        @Nullable String query,
        int page,
        int size
    ) {
        var items = adminQueries.search(status, query, page, size);
        var total = adminQueries.count(status, query);
        return new PageResponse<>(items, total, page, size);
    }

    @Transactional(readOnly = true)
    public AdminShopResponse getForAdmin(@NonNull UUID id) {
        var shop = adminQueries.findById(id).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        return shop;
    }

    @Transactional(readOnly = true)
    public List<StatusHistoryResponse> historyOf(@NonNull UUID shopId) {
        return adminQueries.history(shopId);
    }

    @Transactional(readOnly = true)
    public Map<ShopStatus, Long> countByStatus() {
        return adminQueries.countByStatus();
    }

    @Transactional(readOnly = true)
    public Map<LocalDate, Long> countCreatedPerDay(@NonNull Instant from, @NonNull ZoneId zone) {
        return adminQueries.countCreatedPerDay(from, zone);
    }

    @Transactional(readOnly = true)
    public @Nullable UUID ownerOf(@NonNull UUID shopId) {
        return members.findOwner(shopId).orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean isMember(@NonNull UUID shopId, @NonNull UUID userId) {
        return members.findRole(shopId, userId).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean isShopApproved(@NonNull UUID shopId) {
        var shop = shops.findById(shopId).orElse(null);
        if (shop == null) {
            return false;
        }
        return shop.getStatus() == ShopStatus.APPROVED;
    }

    /** Batch của isShopApproved: 1 query findAllById thay vì 1 query mỗi shop. */
    @Transactional(readOnly = true)
    public Set<UUID> findApprovedShopIds(@NonNull Collection<UUID> shopIds) {
        var approved = new HashSet<UUID>();
        for (var shop : shops.findAllById(shopIds)) {
            if (shop.getStatus() == ShopStatus.APPROVED) {
                approved.add(shop.getId());
            }
        }
        return approved;
    }

    @Transactional(readOnly = true)
    public Optional<Shop> findEntityById(@NonNull UUID id) {
        return shops.findById(id);
    }

    @Transactional(readOnly = true)
    public Shop requireShop(@NonNull UUID id) {
        var shop = shops.findById(id).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        return shop;
    }

    @Transactional(readOnly = true)
    public String getShopName(@NonNull UUID id) {
        var shop = shops.findById(id).orElse(null);
        if (shop == null) {
            return "Cửa hàng";
        }
        return shop.getName();
    }

    @Transactional(readOnly = true)
    public List<UUID> findShopIdsByUser(@NonNull UUID userId) {
        return members.findShopIdsByUser(userId);
    }

    @Transactional(readOnly = true)
    public List<UUID> findActiveUserIdsByShop(@NonNull UUID shopId) {
        return members.findActiveUserIdsByShop(shopId);
    }

    /**
     * Khóa dòng shop, đổi trạng thái, ghi lịch sử, tất cả trong 1 transaction.
     */
    private ShopResponse transition(UUID actorId, UUID id, String reason, Consumer<Shop> change) {
        var shop = lockedShop(id);
        var from = shop.getStatus();

        change.accept(shop);
        shops.save(shop);

        histories.save(ShopStatusHistory.record(id, from, shop.getStatus(), actorId, reason));
        return toResponse(shop);
    }

    private Shop lockedShop(UUID id) {
        var shop = shops.findLockedById(id).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        return shop;
    }

    private static void requireBankHolderMatchesLegalName(String bankHolder, @Nullable String legalName) {
        if (legalName == null || legalName.isBlank()) {
            return;
        }
        var normHolder = normalizeName(bankHolder);
        var normLegal = normalizeName(legalName);
        if (!normHolder.equalsIgnoreCase(normLegal)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Bank account holder name must match ID card legal name"
            );
        }
    }

    private static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        String normalized = Normalizer.normalize(name.trim(), Normalizer.Form.NFD);
        return normalized.replaceAll("\\p{M}", "")
            .replaceAll("[đĐ]", "d")
            .replaceAll("\\s+", " ")
            .toUpperCase(Locale.ROOT);
    }

    private static @Nullable String trimOrNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        var trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed;
    }

    /** Upload phải tồn tại và content-type {@code image/*}. */
    private void validateImageUpload(UUID uploadId, String field) {

        var upload = uploads.findById(uploadId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload not found"));

        if (!isSupportedImage(upload.getContentType())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload is not a supported image");
        }
    }

    /** Giấy chứng nhận ĐKKD: ảnh hoặc PDF. */
    private void validateBusinessCertUpload(UUID uploadId) {

        var upload = uploads.findById(uploadId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Business certificate upload not found"));

        var contentType = upload.getContentType();
        var supported = isSupportedImage(contentType) || contentType.equals("application/pdf");
        if (!supported) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Business certificate upload must be an image or PDF");
        }
    }

    /**
     * Chỉ nhận ảnh trình duyệt render được. Bỏ {@code image/svg+xml}: bucket public read,
     * mở thẳng URL thì script trong file chạy được (cùng lý do với avatar).
     */
    private static boolean isSupportedImage(String contentType) {

        return contentType.startsWith("image/") && !contentType.equals("image/svg+xml");
    }

    private @Nullable String mediaUrlOf(@Nullable UUID uploadId) {

        if (uploadId == null) {
            return null;
        }

        // FK bảo đảm upload tồn tại; thiếu là lỗi dữ liệu, fail loud.
        return s3Urls.publicUrl(uploads.findById(uploadId).orElseThrow().getS3Key());
    }

    /** Giấy tờ eKYC nằm dưới prefix riêng tư kyc/ nên cấp presigned GET ngắn hạn (~15 phút). */
    private @Nullable String kycPresignedUrlOf(@Nullable UUID uploadId) {

        if (uploadId == null) {
            return null;
        }

        return s3Urls.presignKycRead(uploads.findById(uploadId).orElseThrow().getS3Key()).url();
    }

    private ShopRegistrationResponse toRegistrationResponse(Shop shop) {
        return new ShopRegistrationResponse(
            shop.getId(),
            shop.getName(),
            shop.getSlug(),
            shop.getDescription(),
            mediaUrlOf(shop.getLogoUploadId()),
            shop.getLogoUploadId(),
            mediaUrlOf(shop.getBannerUploadId()),
            shop.getBannerUploadId(),
            shop.getPhone(),
            shop.getAddress(),
            shop.getSellerType(),
            shop.getLegalName(),
            shop.getIdNumber(),
            shop.getIdIssuedDate(),
            shop.getIdIssuedPlace(),
            shop.getTaxCode(),
            kycPresignedUrlOf(shop.getIdFrontUploadId()),
            shop.getIdFrontUploadId(),
            kycPresignedUrlOf(shop.getIdBackUploadId()),
            shop.getIdBackUploadId(),
            kycPresignedUrlOf(shop.getIdSelfieUploadId()),
            shop.getIdSelfieUploadId(),
            kycPresignedUrlOf(shop.getBusinessCertUploadId()),
            shop.getBusinessCertUploadId(),
            shop.getBankName(),
            shop.getBankAccount(),
            shop.getBankHolder(),
            shop.getStatus().name(),
            shop.getStatusReason(),
            shop.getKycStatus(),
            shop.getKycRejectionReason()
        );
    }

    public ShopResponse toResponse(Shop shop) {
        return new ShopResponse(
            shop.getId(),
            shop.getName(),
            shop.getSlug(),
            shop.getDescription(),
            mediaUrlOf(shop.getLogoUploadId()),
            shop.getLogoUploadId(),
            mediaUrlOf(shop.getBannerUploadId()),
            shop.getBannerUploadId(),
            shop.getStatus().name(),
            shop.getStatusReason(),
            shop.getPhone(),
            shop.getAddress(),
            shop.getReturnPolicy(),
            shop.getProcessingDays(),
            shop.getSellerType(),
            shop.getRating(),
            shop.getRatingCount(),
            shop.getFollowerCount(),
            shop.getBankName(),
            shop.getBankAccount(),
            shop.getBankHolder(),
            shop.getAutoReplyText(),
            shop.getWorkingHours(),
            shop.getKycStatus(),
            shop.getKycRejectionReason(),
            shop.isTrusted(),
            shop.getCreatedAt()
        );
    }
}
