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
import com.minhnbnt.fashionstore.features.bank.BankService;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.MemberRole;
import com.minhnbnt.fashionstore.model.Shop;
import com.minhnbnt.fashionstore.model.ShopMember;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.model.ShopStatus;
import com.minhnbnt.fashionstore.model.ShopStatusHistory;
import com.minhnbnt.fashionstore.model.Upload;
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
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;

@Service
@RequiredArgsConstructor
public class ShopService {

    private final ShopRepository shops;

    private final ShopMemberRepository members;

    private final ShopStatusHistoryRepository histories;

    private final ShopCurrentStatusRepository currentStatuses;

    private final ShopAdminQueryRepository adminQueries;

    private final ShopFollowerRepository followers;

    private final ShopAccessChecker access;

    private final UploadRepository uploads;

    private final S3UrlService s3Urls;

    private final BankService bankService;

    @Transactional
    public ShopResponse register(@NonNull UUID ownerId, @NonNull CreateShopRequest request) {

        requireBankHolderMatchesLegalName(request.bankHolder(), request.legalName());

        validateImageUpload(request.logoUploadId(), "Shop logo");
        validateImageUpload(request.bannerUploadId(), "Shop banner");
        validateKycImageUpload(request.idFrontUploadId(), "ID front", ownerId);
        validateKycImageUpload(request.idBackUploadId(), "ID back", ownerId);
        validateKycImageUpload(request.idSelfieUploadId(), "ID selfie", ownerId);
        if (request.businessCertUploadId() != null) {
            validateBusinessCertUpload(request.businessCertUploadId(), ownerId);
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
            parseAndValidateIdIssuedDate(request.idIssuedDate(), request.idNumber()),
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
        histories.save(ShopStatusHistory.record(shop.getId(), null, ShopStatus.PENDING, ownerId, ""));
        return toResponse(shop);
    }

    public record ShopSummary(UUID id, String name, @Nullable String slug, boolean approved) {}

    @Transactional(readOnly = true)
    public Map<UUID, ShopSummary> findShopSummariesByIds(@NonNull Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return new LinkedHashMap<>();
        }
        var statuses = currentStatuses.findCurrentStatuses(ids);
        var map = new LinkedHashMap<UUID, ShopSummary>();
        shops.findAllById(ids).forEach(shop -> {
            boolean approved = statuses.get(shop.getId()) == ShopStatus.APPROVED;
            map.put(
                shop.getId(),
                new ShopSummary(
                    shop.getId(),
                    shop.getName(),
                    shop.getSlug(),
                    approved
                )
            );
        });
        return map;
    }

    @Transactional
    public ShopResponse approve(@NonNull UUID adminId, @NonNull UUID id) {
        return transition(adminId, id, "", (shop, from) -> {
            requireState(from == ShopStatus.PENDING, "Only pending shops can be approved");
            shop.markApproved();
            return ShopStatus.APPROVED;
        });
    }

    @Transactional
    public ShopResponse reject(@NonNull UUID adminId, @NonNull UUID id, @NonNull String reason) {
        return transition(adminId, id, reason, (shop, from) -> {
            requireState(from == ShopStatus.PENDING, "Only pending shops can be rejected");
            shop.markRejected(reason);
            return ShopStatus.REJECTED;
        });
    }

    @Transactional
    public ShopResponse reject(@NonNull UUID adminId, @NonNull UUID id) {
        return reject(adminId, id, "");
    }

    @Transactional
    public ShopResponse suspend(@NonNull UUID adminId, @NonNull UUID id, @NonNull String reason) {
        return transition(adminId, id, reason, (shop, from) -> {
            requireState(from == ShopStatus.APPROVED, "Only approved shops can be suspended");
            return ShopStatus.SUSPENDED;
        });
    }

    @Transactional
    public ShopResponse suspend(@NonNull UUID adminId, @NonNull UUID id) {
        return suspend(adminId, id, "");
    }

    @Transactional
    public ShopResponse reinstate(@NonNull UUID adminId, @NonNull UUID id) {
        return transition(adminId, id, "", (shop, from) -> {
            requireState(from == ShopStatus.SUSPENDED, "Only suspended shops can be reinstated");
            return ShopStatus.APPROVED;
        });
    }

    @Transactional
    public ShopResponse unsuspend(@NonNull UUID adminId, @NonNull UUID id) {
        return reinstate(adminId, id);
    }

    @Transactional
    public ShopResponse setTrusted(@NonNull UUID adminId, @NonNull UUID id, boolean trusted) {
        return transition(adminId, id, "", (shop, from) -> {
            shop.setTrusted(trusted);
            return from;
        });
    }

    @Transactional
    public ShopResponse resubmit(
        @NonNull UUID ownerId,
        @NonNull UUID id,
        @NonNull ResubmitShopRequest request
    ) {
        return transition(ownerId, id, "", (shop, from) -> {
            access.requireShopRole(ownerId, id, MemberRole.OWNER);
            requireState(from == ShopStatus.REJECTED, "Only rejected shops can be resubmitted");

            requireBankHolderMatchesLegalName(request.bankHolder(), request.legalName());

            validateImageUpload(request.logoUploadId(), "Shop logo");
            validateImageUpload(request.bannerUploadId(), "Shop banner");
            validateKycImageUpload(request.idFrontUploadId(), "ID front", ownerId);
            validateKycImageUpload(request.idBackUploadId(), "ID back", ownerId);
            validateKycImageUpload(request.idSelfieUploadId(), "ID selfie", ownerId);
            if (request.businessCertUploadId() != null) {
                validateBusinessCertUpload(request.businessCertUploadId(), ownerId);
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
                parseAndValidateIdIssuedDate(request.idIssuedDate(), request.idNumber()),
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

            shop.markResubmitted();
            return ShopStatus.PENDING;
        });
    }

    @Transactional(readOnly = true)
    public ShopRegistrationResponse getRegistration(@NonNull UUID ownerId, @NonNull UUID id) {
        var shop = shops.findById(id).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        access.requireShopRole(ownerId, id, MemberRole.OWNER);
        var current = currentStatuses.findCurrent(shop.getId()).orElse(null);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shop has no status history");
        }
        return toRegistrationResponse(shop, current);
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
        access.requireShopPermission(userId, id, ShopPermission.SHOP_WRITE);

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

        var bankNameChanged = request.bankName() != null
            && !Objects.equals(trimOrNull(request.bankName()), trimOrNull(shop.getBankName()));
        var bankAccountChanged = request.bankAccount() != null
            && !Objects.equals(trimOrNull(request.bankAccount()), trimOrNull(shop.getBankAccount()));
        var bankHolderChanged = request.bankHolder() != null
            && !Objects.equals(trimOrNull(request.bankHolder()), trimOrNull(shop.getBankHolder()));
        var bankChanged = bankNameChanged || bankAccountChanged || bankHolderChanged;

        var bankHolderToSave = request.bankHolder();
        if (bankChanged) {
            if (request.bankHolder() != null) {
                requireBankHolderMatchesLegalName(request.bankHolder(), shop.getLegalName());
            }

            var nextBankName = request.bankName() != null ? trimOrNull(request.bankName()) : trimOrNull(shop.getBankName());
            var nextBankAccount = request.bankAccount() != null ? trimOrNull(request.bankAccount()) : trimOrNull(shop.getBankAccount());
            if (nextBankName == null || nextBankAccount == null) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Bank name and account number are required to verify bank account"
                );
            }
            var bin = bankService.resolveBin(nextBankName);
            var verified = bankService.lookupAccount(bin, nextBankAccount);
            requireBankHolderMatchesLegalName(verified.accountName(), shop.getLegalName());
            if (request.bankHolder() != null
                && !normalizeName(request.bankHolder()).equalsIgnoreCase(normalizeName(verified.accountName()))) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Bank account holder name must match Napas verified account name"
                );
            }
            if (bankHolderToSave == null) {
                bankHolderToSave = verified.accountName();
            }
        }

        shop.updateProfile(
            request.phone(),
            request.address(),
            request.returnPolicy(),
            request.processingDays(),
            request.bankName(),
            request.bankAccount(),
            bankHolderToSave,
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
                // slug không parse được thành UUID → coi như không tìm thấy shop theo id
            }
        }
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        var current = currentStatuses.findCurrent(shop.getId()).orElse(null);
        if (current == null || current.status() != ShopStatus.APPROVED) {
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
        var current = currentStatuses.findCurrent(shopId).orElse(null);
        if (current == null) {
            return false;
        }
        return current.status() == ShopStatus.APPROVED;
    }

    /** Batch của isShopApproved: 1 query derive thay vì 1 query mỗi shop. */
    @Transactional(readOnly = true)
    public Set<UUID> findApprovedShopIds(@NonNull Collection<UUID> shopIds) {
        var statuses = currentStatuses.findCurrentStatuses(shopIds);
        var approved = new HashSet<UUID>();
        for (var shop : shops.findAllById(shopIds)) {
            if (statuses.get(shop.getId()) == ShopStatus.APPROVED) {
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
     * Khóa dòng shop, đọc trạng thái hiện tại (derive từ history trong cùng lock), đổi trạng
     * thái, ghi lịch sử — tất cả trong 1 transaction. Từ V57 trạng thái hiện tại KHÔNG còn nằm
     * trên bảng shop: dòng mới nhất của {@code shop_status_history} là nguồn chân lý duy nhất.
     */
    private ShopResponse transition(UUID actorId, UUID id, String reason, ShopMutation change) {
        var shop = lockedShop(id);
        var from = currentStatuses.findCurrent(id).orElse(null);
        if (from == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shop has no status history");
        }

        var to = change.apply(shop, from.status());
        shop.touchUpdatedAt();
        shops.save(shop);

        histories.save(ShopStatusHistory.record(id, from.status(), to, actorId, reason));
        return toResponse(shop);
    }

    @FunctionalInterface
    private interface ShopMutation {
        ShopStatus apply(Shop shop, ShopStatus from);
    }

    private static void requireState(boolean ok, String message) {
        if (!ok) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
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
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Shop legal name is missing; cannot verify bank account holder"
            );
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

    private static final DateTimeFormatter STRICT_DMY =
        DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /**
     * DTO đã validate định dạng dd/MM/yyyy (@Pattern). Parse STRICT để chặn ngày không tồn tại
     * (vd 31/02/2021), ngày ở tương lai, và với CCCD 12 số thì kiểm tra ngày cấp không trước năm sinh.
     */
    private static LocalDate parseAndValidateIdIssuedDate(String value, String idNumber) {
        LocalDate issuedDate;
        try {
            issuedDate = LocalDate.parse(value.trim(), STRICT_DMY);
        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid ID issued date");
        }

        var today = LocalDate.now(VN_ZONE);
        if (issuedDate.isAfter(today)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "ID issued date cannot be in the future"
            );
        }

        var birthYear = extractCccdBirthYear(idNumber);
        if (birthYear != null && issuedDate.getYear() < birthYear) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "ID issued date cannot be before birth year"
            );
        }
        return issuedDate;
    }

    private static @Nullable Integer extractCccdBirthYear(@Nullable String idNumber) {
        if (idNumber == null) {
            return null;
        }
        var clean = idNumber.trim();
        if (clean.length() != 12 || !clean.chars().allMatch(Character::isDigit)) {
            return null;
        }
        int centuryGender = clean.charAt(3) - '0';
        int century = 1900 + (centuryGender / 2) * 100;
        int yy = Integer.parseInt(clean.substring(4, 6));
        return century + yy;
    }

    /** Upload media: tồn tại, content-type ảnh hợp lệ và không nằm dưới prefix kyc/ riêng tư. */
    private void validateImageUpload(UUID uploadId, String field) {

        var upload = requireUploadRow(uploadId, field);

        if (!isSupportedImage(upload.getContentType())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload is not a supported image");
        }
        requireNotKycPrefix(upload, field);
    }

    /**
     * Giấy tờ eKYC: ảnh hợp lệ, key dưới prefix {@code kyc/} và segment owner trong key
     * (nếu có) phải là chính chủ shop đang gửi.
     */
    private void validateKycImageUpload(UUID uploadId, String field, UUID ownerId) {

        var upload = requireUploadRow(uploadId, field);

        if (!isSupportedImage(upload.getContentType())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload is not a supported image");
        }
        requireKycUpload(upload, field, ownerId);
    }

    /** Giấy chứng nhận ĐKKD: ảnh hoặc PDF, dưới prefix kyc/ và đúng owner như giấy tờ eKYC. */
    private void validateBusinessCertUpload(UUID uploadId, UUID ownerId) {

        var upload = requireUploadRow(uploadId, "Business certificate");

        var contentType = upload.getContentType();
        var supported = isSupportedImage(contentType) || contentType.equals("application/pdf");
        if (!supported) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Business certificate upload must be an image or PDF");
        }
        requireKycUpload(upload, "Business certificate", ownerId);
    }

    private Upload requireUploadRow(UUID uploadId, String field) {

        return uploads.findById(uploadId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload not found"));
    }

    // String.split("/") an toàn ở đây: "/" không phải regex metachar và S3 key
    // không kết thúc bằng "/" nên hành vi bỏ segment rỗng cuối không xảy ra.
    @SuppressWarnings("StringSplitter")
    private static void requireKycUpload(Upload upload, String field, UUID ownerId) {

        var key = upload.getS3Key();
        if (!key.startsWith("kyc/")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload must be a KYC document upload");
        }
        // Key mới do presign mint có dạng kyc/{ownerId}/...; segment owner khác chủ shop
        // hiện tại thì chặn. Key cũ/seeder dạng kyc/{file} (2 đoạn) giữ tương thích.
        var parts = key.split("/");
        if (parts.length > 2 && !parts[1].equals(ownerId.toString())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload does not belong to current user");
        }
    }

    private static void requireNotKycPrefix(Upload upload, String field) {

        if (upload.getS3Key().startsWith("kyc/")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, field + " upload must not be a KYC document");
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

        var upload = uploads.findById(uploadId).orElse(null);
        if (upload == null) {
            return null;
        }
        return s3Urls.publicUrl(upload.getS3Key());
    }

    /** Giấy tờ eKYC nằm dưới prefix riêng tư kyc/ nên cấp presigned GET ngắn hạn (~15 phút). */
    private @Nullable String kycPresignedUrlOf(@Nullable UUID uploadId) {

        if (uploadId == null) {
            return null;
        }

        var upload = uploads.findById(uploadId).orElse(null);
        if (upload == null) {
            return null;
        }
        return s3Urls.presignKycRead(upload.getS3Key()).url();
    }

    private ShopRegistrationResponse toRegistrationResponse(
        Shop shop, ShopCurrentStatusRepository.CurrentShopStatus current) {
        String idIssuedDate = null;
        if (shop.getIdIssuedDate() != null) {
            idIssuedDate = shop.getIdIssuedDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        }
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
            idIssuedDate,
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
            current.status().name(),
            current.reason(),
            shop.getKycStatus(),
            shop.getKycRejectionReason()
        );
    }

    public ShopResponse toResponse(Shop shop) {
        var current = currentStatuses.findCurrent(shop.getId()).orElse(null);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shop has no status history");
        }
        return new ShopResponse(
            shop.getId(),
            shop.getName(),
            shop.getSlug(),
            shop.getDescription(),
            mediaUrlOf(shop.getLogoUploadId()),
            shop.getLogoUploadId(),
            mediaUrlOf(shop.getBannerUploadId()),
            shop.getBannerUploadId(),
            current.status().name(),
            current.reason(),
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
