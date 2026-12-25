package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.admin.AdminShopResponse;
import com.minhnbnt.fashionstore.dto.admin.StatusHistoryResponse;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.shop.CreateShopRequest;
import com.minhnbnt.fashionstore.dto.shop.ResubmitShopRequest;
import com.minhnbnt.fashionstore.dto.shop.UpdateShopProfileRequest;
import com.minhnbnt.fashionstore.dto.shop.UpdateShopRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.model.ShopMember;
import com.minhnbnt.fashionstore.model.ShopStatus;
import com.minhnbnt.fashionstore.model.Upload;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopServiceTest {

    @Autowired

    private UploadRepository uploads;


    @Autowired
    private ShopService shops;

    @Autowired
    private ShopMemberRepository members;

    @Autowired
    private UserService users;

    @Autowired
    private S3UrlService s3Urls;

    @Autowired
    private JdbcClient jdbc;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("u-" + id + "@t.local", "U"));
        return id;
    }

    /** Row upload thật trong DB để register/update validate qua DB, không phải mock. */
    private UUID uploadOf(String contentType) {
        var extension = ".webp";
        if (contentType.endsWith("pdf")) {
            extension = ".pdf";
        }
        return uploads.save(Upload.create(UUID.randomUUID() + extension, contentType)).getId();
    }

    private UUID uploadOfKyc(String contentType) {
        var extension = ".webp";
        if (contentType.endsWith("pdf")) {
            extension = ".pdf";
        }
        return uploads.save(Upload.create("kyc/" + UUID.randomUUID() + extension, contentType)).getId();
    }

    private ResubmitShopRequest validResubmitRequest(String name) {
        return new ResubmitShopRequest(
            name,
            "Mo ta cap nhat",
            uploadOf("image/webp"),
            uploadOf("image/webp"),
            "0901234567",
            "123 Pho Hue, Ha Noi",
            "INDIVIDUAL",
            "NGUYEN VAN A",
            "001202001234",
            "01/01/2021",
            "Cuc QLHC",
            null,
            uploadOfKyc("image/webp"),
            uploadOfKyc("image/webp"),
            uploadOfKyc("image/webp"),
            null,
            "Vietcombank",
            "0123456789",
            "NGUYEN VAN A"
        );
    }

    @Test
    void registerCreatesPendingShopWithOwnerMember() {
        var ownerId = mirroredUser();

        var created = shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Mot", "shop-mot-reg", "Mo ta")
        );

        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(shops.getMine(ownerId)).hasSize(1);
    }

    @Test
    void approveActivatesShop() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Hai", "shop-hai-appr")
        );

        var approved = shops.approve(adminId, created.id());

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.isTrusted()).isFalse();
        assertThat(shops.getBySlug("shop-hai-appr").id()).isEqualTo(created.id());
    }

    @Test
    void approveTwiceFails() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Ba", "shop-ba-twice")
        );
        shops.approve(adminId, created.id());

        assertThatThrownBy(() -> shops.approve(adminId, created.id()))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void updateByNonMemberFails() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Nam", "shop-nam-stranger")
        );

        assertThatThrownBy(() -> shops.update(
            UUID.randomUUID(),
            created.id(),
            new UpdateShopRequest("Ten moi", null, null, null)
        )).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void getBySlugHidesPendingShop() {
        var ownerId = mirroredUser();
        shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Sau", "shop-sau-hidden")
        );

        assertThatThrownBy(() -> shops.getBySlug("shop-sau-hidden"))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void searchPendingShowsOnlyPendingShops() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Cho Duyet", "cho-duyet"));
        var approved = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Da Duyet", "da-duyet"));
        shops.approve(adminId, approved.id());

        var pending = shops.searchForAdmin(ShopStatus.PENDING, "duyet", 0, 50);

        assertThat(pending.items()).extracting(AdminShopResponse::slug).contains("cho-duyet");
        assertThat(pending.items()).extracting(AdminShopResponse::slug).doesNotContain("da-duyet");
    }

    @Test
    void searchMatchesOwnerEmailAndReturnsOwnerInfo() {
        var ownerId = mirroredUser();
        shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop Email", "shop-email-search"));

        var page = shops.searchForAdmin(null, "u-" + ownerId, 0, 20);

        assertThat(page.total()).isEqualTo(1);
        var shop = page.items().getFirst();
        assertThat(shop.ownerId()).isEqualTo(ownerId);
        assertThat(shop.ownerEmail()).isEqualTo("u-" + ownerId + "@t.local");
        assertThat(shop.ownerStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void pendingQueueIsOldestSubmissionFirst() {
        var ownerId = mirroredUser();
        var token = "fifo-" + UUID.randomUUID().toString().substring(0, 8);
        var first = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "A", token + "-a"));
        var second = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "B", token + "-b"));

        var page = shops.searchForAdmin(ShopStatus.PENDING, token, 0, 20);

        assertThat(page.items()).extracting(AdminShopResponse::id).containsExactly(first.id(), second.id());
    }

    @Test
    void searchEscapesLikeWildcards() {
        var ownerId = mirroredUser();
        shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Wildcard", "wildcard-shop"));

        var page = shops.searchForAdmin(null, "wildcard%_", 0, 20);

        assertThat(page.total()).isZero();
    }

    @Test
    void rejectStoresReasonAndHistory() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Tu Choi", "tu-choi-reason"));

        var rejected = shops.reject(adminId, created.id(), "Thiếu mô tả và logo shop");

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.statusReason()).isEqualTo("Thiếu mô tả và logo shop");
        var history = shops.historyOf(created.id());
        assertThat(history).extracting(StatusHistoryResponse::toStatus).containsExactly("PENDING", "REJECTED");
        assertThat(history.get(1).fromStatus()).isEqualTo("PENDING");
        assertThat(history.get(1).changedBy()).isEqualTo(adminId);
        assertThat(history.get(1).changedByEmail()).isEqualTo("u-" + adminId + "@t.local");
        assertThat(history.get(1).reason()).isEqualTo("Thiếu mô tả và logo shop");
    }

    @Test
    void ownerResubmitsRejectedShop() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Gui Lai", "gui-lai-ok"));
        shops.reject(adminId, created.id(), "Thiếu mô tả shop");

        var resubmitted = shops.resubmit(ownerId, created.id(), validResubmitRequest("Gui Lai"));

        assertThat(resubmitted.status()).isEqualTo("PENDING");
        assertThat(resubmitted.statusReason()).isNull();
    }

    @Test
    void resubmitResetsKycStatusToPendingReview() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Gui Lai Kyc", "gui-lai-kyc"));
        shops.reject(adminId, created.id(), "Anh CCCD khong ro mat");

        var resubmitted = shops.resubmit(ownerId, created.id(), validResubmitRequest("Gui Lai Kyc"));

        assertThat(resubmitted.kycStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(resubmitted.kycRejectionReason()).isNull();
    }

    @Test
    void resubmitByNonOwnerFails() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Gui Lai", "gui-lai-stranger"));
        shops.reject(adminId, created.id(), "Thiếu mô tả shop");

        assertThatThrownBy(() -> shops.resubmit(mirroredUser(), created.id(), validResubmitRequest("Gui Lai")))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void suspendHidesShopAndReinstateRestoresIt() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Tam Khoa", "tam-khoa-shop"));
        shops.approve(adminId, created.id());

        var suspended = shops.suspend(adminId, created.id(), "Bán hàng giả nhãn hiệu");

        assertThat(suspended.status()).isEqualTo("SUSPENDED");
        assertThat(shops.isShopApproved(created.id())).isFalse();
        assertThatThrownBy(() -> shops.getBySlug("tam-khoa-shop")).isInstanceOf(ResponseStatusException.class);

        shops.reinstate(adminId, created.id());

        assertThat(shops.getBySlug("tam-khoa-shop").status()).isEqualTo("APPROVED");
    }

    @Test
    void suspendOwnedShopsTouchesOnlyApprovedShopsTheUserOwns() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var live = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Live", "owned-live"));
        var waiting = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Wait", "owned-wait"));
        shops.approve(adminId, live.id());

        var suspended = shops.suspendOwnedShops(ownerId, adminId, "Owner account locked: spam");

        assertThat(suspended).containsExactly(live.id());
        assertThat(shops.getForAdmin(live.id()).status()).isEqualTo("SUSPENDED");
        assertThat(shops.getForAdmin(waiting.id()).status()).isEqualTo("PENDING");
    }

    @Test
    void ownerOfReturnsOwner() {
        var ownerId = mirroredUser();
        var created = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Owner", "owner-of-shop"));

        assertThat(shops.ownerOf(created.id())).isEqualTo(ownerId);
    }

    @Test
    void countByStatusCountsEveryStatus() {
        var ownerId = mirroredUser();
        shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Count", "count-shop"));

        var counts = shops.countByStatus();

        assertThat(counts).containsKeys(ShopStatus.values());
        assertThat(counts.get(ShopStatus.PENDING)).isPositive();
    }

    @Test
    void registerRejectsMismatchedBankHolder() {
        var ownerId = mirroredUser();
        var req = new CreateShopRequest(
            "Name", "slug-test", "desc", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Hanoi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "CA", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "VCB", "123", "TRAN THI B"
        );
        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var code = ((ResponseStatusException) e).getStatusCode();
                assertThat(code).isEqualTo(HttpStatus.BAD_REQUEST);
            });
    }

    @Test
    void registerRejectsDuplicateSlug() {
        var ownerId = mirroredUser();
        shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop Truoc", "slug-trung"));

        var duplicateReq = ShopTestFixtures.createRequest(uploads, "Shop Sau", "slug-trung");
        assertThatThrownBy(() -> shops.register(mirroredUser(), duplicateReq))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void registerTrimsPaddedInputsAndNormalizesHolderName() {
        var ownerId = mirroredUser();
        var req = new CreateShopRequest(
            "  Shop Pad  ", "shop-pad", "  Mo ta pad  ", uploadOf("image/webp"), uploadOf("image/webp"),
            " 0901234567 ", " 123 Pho Hue ", "INDIVIDUAL",
            "  Nguyễn  Văn  Pad ", " 001202001234 ", " 01/01/2021 ", " Cục QLHC ",
            null, uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            " Vietcombank ", " 0123456789 ", " nguyen van pad "
        );

        var created = shops.register(ownerId, req);

        assertThat(created.name()).isEqualTo("Shop Pad");
        var page = shops.searchForAdmin(null, "shop-pad", 0, 20);
        assertThat(page.items().get(0).legalName()).isEqualTo("Nguyễn  Văn  Pad");
    }

    @Test
    void registerStoresBlankOptionalAsNull() {
        var ownerId = mirroredUser();
        var req = new CreateShopRequest(
            "Shop Blank", "shop-blank-opt", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "123 Pho Hue", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC",
            "   ", uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );

        shops.register(ownerId, req);

        var page = shops.searchForAdmin(null, "shop-blank-opt", 0, 20);
        assertThat(page.items().get(0).taxCode()).isNull();
        assertThat(page.items().get(0).businessCertUrl()).isNull();
    }

    @Test
    void helperMethodsReturnCorrectData() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId,
            ShopTestFixtures.createRequest(uploads, "Shop Helper", "shop-helper-1", "Mo ta")
        );

        var entity = shops.findEntityById(created.id());
        assertThat(entity).isPresent();
        assertThat(entity.get().getName()).isEqualTo("Shop Helper");

        var required = shops.requireShop(created.id());
        assertThat(required.getName()).isEqualTo("Shop Helper");

        assertThat(shops.getShopName(created.id())).isEqualTo("Shop Helper");
        assertThat(shops.getShopName(UUID.randomUUID())).isEqualTo("Cửa hàng");

        var userShopIds = shops.findShopIdsByUser(ownerId);
        assertThat(userShopIds).contains(created.id());

        var activeUsers = shops.findActiveUserIdsByShop(created.id());
        assertThat(activeUsers).contains(ownerId);
    }

    @Test
    void registerRejectsUnknownUpload() {
        var ownerId = mirroredUser();
        var req = new CreateShopRequest(
            "Shop Ghost", "shop-ghost-upload", "Mo ta", UUID.randomUUID(), uploadOf("image/webp"),
            "0901234567", "Hanoi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );

        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void registerRejectsVideoUploadForLogo() {
        var ownerId = mirroredUser();
        var req = new CreateShopRequest(
            "Shop Video", "shop-video-logo", "Mo ta", uploadOf("video/mp4"), uploadOf("image/webp"),
            "0901234567", "Hanoi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );

        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void registerRejectsSvgUpload() {
        var ownerId = mirroredUser();

        // Bucket public read: mở thẳng URL svg thì script trong file chạy được (như avatar).
        var req = new CreateShopRequest(
            "Shop Svg", "shop-svg-id", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Hanoi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            uploadOf("image/svg+xml"), uploadOf("image/webp"), uploadOf("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );

        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void registerReturnsPublicMediaUrls() {
        var ownerId = mirroredUser();
        var logoId = uploadOf("image/webp");
        var expectedLogoUrl = s3Urls.publicUrl(uploads.findById(logoId).orElseThrow().getS3Key());
        var req = new CreateShopRequest(
            "Shop Url", "shop-media-url", "Mo ta", logoId, uploadOf("image/webp"),
            "0901234567", "Hanoi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );

        var created = shops.register(ownerId, req);

        assertThat(created.logoUrl()).isEqualTo(expectedLogoUrl);
    }

    @Test
    void updateReplacesLogoUrlByUploadId() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Doi Logo", "shop-doi-logo"));

        var newLogoId = uploadOf("image/webp");
        var expectedUrl = s3Urls.publicUrl(uploads.findById(newLogoId).orElseThrow().getS3Key());
        // Echo bannerUploadId để giữ nguyên banner (null = xoá theo contract mới)
        var updated = shops.update(ownerId, created.id(),
            new UpdateShopRequest(null, null, newLogoId, created.bannerUploadId()));

        assertThat(updated.logoUrl()).isEqualTo(expectedUrl);
        assertThat(updated.logoUploadId()).isEqualTo(newLogoId);
        assertThat(updated.bannerUploadId()).isEqualTo(created.bannerUploadId());
    }

    @Test
    void updateNullLogoUploadIdDeletesLogo() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Xoa Logo", "shop-xoa-logo"));

        var updated = shops.update(ownerId, created.id(),
            new UpdateShopRequest(null, null, null, created.bannerUploadId()));

        assertThat(updated.logoUrl()).isNull();
        assertThat(updated.logoUploadId()).isNull();
        assertThat(updated.bannerUrl()).isNotNull();
    }

    // ==== V57: trạng thái shop derive từ shop_status_history — pin các behavior cốt lõi ====

    @Test
    void registerWritesFirstHistoryRow() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop History", "shop-history-reg"));

        var history = shops.historyOf(created.id());
        assertThat(history).hasSize(1);
        assertThat(history.getFirst().fromStatus()).isNull();
        assertThat(history.getFirst().toStatus()).isEqualTo("PENDING");
        assertThat(history.getFirst().changedBy()).isEqualTo(ownerId);
    }

    @Test
    void suspendOnlyFromApproved() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Tren Treo", "shop-treo-pending"));

        assertThatThrownBy(() -> shops.suspend(adminId, created.id(), "Vi phạm"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void reinstateOnlyFromSuspended() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Tai Duyet", "shop-tai-pending"));
        shops.approve(adminId, created.id());

        assertThatThrownBy(() -> shops.reinstate(adminId, created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void resubmitOnlyFromRejected() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Gui Lai", "shop-guilai-pending"));
        shops.approve(mirroredUser(), created.id());

        assertThatThrownBy(() -> shops.resubmit(ownerId, created.id(), validResubmitRequest("Shop Gui Lai")))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void suspendStoresReasonAndReinstateClearsIt() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Treo that", "shop-treo-that"));
        shops.approve(adminId, created.id());

        var suspended = shops.suspend(adminId, created.id(), "Bán hàng giả");
        assertThat(suspended.status()).isEqualTo("SUSPENDED");
        assertThat(suspended.statusReason()).isEqualTo("Bán hàng giả");

        var reinstated = shops.reinstate(adminId, created.id());
        assertThat(reinstated.status()).isEqualTo("APPROVED");
        assertThat(reinstated.statusReason()).isNull();
    }

    @Test
    void rejectWithoutReasonYieldsNullStatusReason() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Tu choi", "shop-tuchoi"));

        var rejected = shops.reject(adminId, created.id());

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.statusReason()).isNull();
    }

    @Test
    void resubmitMovesBackToPending() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Resubmit", "shop-resubmit"));
        shops.reject(adminId, created.id(), "Thiếu mô tả");

        var resubmitted = shops.resubmit(ownerId, created.id(), validResubmitRequest("Shop Resubmit"));

        assertThat(resubmitted.status()).isEqualTo("PENDING");
        assertThat(resubmitted.statusReason()).isNull();
        var history = shops.historyOf(created.id());
        assertThat(history).extracting(StatusHistoryResponse::toStatus)
            .containsExactly("PENDING", "REJECTED", "PENDING");
    }

    @Test
    void setTrustedWritesNoopHistoryRow() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Trusted", "shop-trusted"));
        shops.approve(adminId, created.id());

        shops.setTrusted(adminId, created.id(), true);

        var history = shops.historyOf(created.id());
        var last = history.getLast();
        assertThat(last.fromStatus()).isEqualTo("APPROVED");
        assertThat(last.toStatus()).isEqualTo("APPROVED");
    }

    @Test
    void transitionFailsLoudWhenHistoryMissing() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Mo Cot", "shop-mocot"));
        jdbc.sql("DELETE FROM shop.shop_status_history WHERE shop_id = :id")
            .param("id", created.id())
            .update();

        assertThatThrownBy(() -> shops.approve(adminId, created.id()))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Shop has no status history")
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @Test
    void updateRejectsUnknownOrNonImageLogoUpload() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Bad Logo", "shop-bad-logo"));

        assertThatThrownBy(() -> shops.update(ownerId, created.id(),
            new UpdateShopRequest(null, null, UUID.randomUUID(), created.bannerUploadId())))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> shops.update(ownerId, created.id(),
            new UpdateShopRequest(null, null, uploadOf("image/svg+xml"), created.bannerUploadId())))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void updateProfileRejectsBankHolderNotMatchingLegalName() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Bank Guard", "shop-bank-guard"));

        var mismatch = new UpdateShopProfileRequest(
            "0901234567", "123 Pho Hue", "Doi tra 7 ngay", 2,
            "Vietcombank", "0123456789", "TRAN THI KHAC", null, "08:00-21:00"
        );

        assertThatThrownBy(() -> shops.updateProfile(ownerId, created.id(), mismatch))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason()).isEqualTo("Bank account holder name must match ID card legal name");
            });
    }

    @Test
    void updateProfileAcceptsNormalizedMatchingBankHolderAndAllowsPartialUpdateWithoutBankHolder() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Bank Match", "shop-bank-match"));

        var matching = new UpdateShopProfileRequest(
            "0909888777", "456 Le Loi", "", 3,
            "Techcombank", "1903999888", "  nguyễn   văn  a ", null, "09:00-22:00"
        );
        var updated = shops.updateProfile(ownerId, created.id(), matching);
        assertThat(updated.phone()).isEqualTo("0909888777");
        assertThat(updated.returnPolicy()).isEqualTo("");
        assertThat(updated.logoUploadId()).isEqualTo(created.logoUploadId());
        assertThat(updated.bannerUploadId()).isEqualTo(created.bannerUploadId());

        var autoReply = new UpdateShopProfileRequest(
            null, null, null, null, null, null, null, "Xin chao!", null
        );
        var afterAutoReply = shops.updateProfile(ownerId, created.id(), autoReply);
        assertThat(afterAutoReply.autoReplyText()).isEqualTo("Xin chao!");
        assertThat(afterAutoReply.bankHolder()).isEqualTo("  nguyễn   văn  a ");
    }

    private CreateShopRequest registerRequest(UUID logoId, UUID idFrontId) {
        return new CreateShopRequest(
            "Shop Guard", "shop-guard-" + UUID.randomUUID().toString().substring(0, 8), "Mo ta",
            logoId, uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            idFrontId, uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );
    }

    @Test
    void registerRejectsNonKycUploadAsIdFront() {
        var ownerId = mirroredUser();
        var req = registerRequest(uploadOf("image/webp"), uploadOf("image/webp"));

        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason()).isEqualTo("ID front upload must be a KYC document upload");
            });
    }

    @Test
    void registerRejectsKycUploadAsShopLogo() {
        var ownerId = mirroredUser();
        var req = registerRequest(uploadOfKyc("image/webp"), uploadOfKyc("image/webp"));

        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason()).isEqualTo("Shop logo upload must not be a KYC document");
            });
    }

    @Test
    void registerRejectsIdUploadOwnedByAnotherUser() {
        var ownerId = mirroredUser();
        var otherId = mirroredUser();
        var foreignKycId = uploads.save(Upload.create(
            "kyc/" + otherId + "/" + UUID.randomUUID() + ".webp", "image/webp")).getId();
        var req = registerRequest(uploadOf("image/webp"), foreignKycId);

        assertThatThrownBy(() -> shops.register(ownerId, req))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason()).isEqualTo("ID front upload does not belong to current user");
            });
    }

    @Test
    void updateProfileRejectsBankHolderWhenLegalNameMissing() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop No Legal", "shop-no-legal"));

        jdbc.sql("UPDATE shop.shop SET legal_name = NULL WHERE id = :id")
            .param("id", created.id())
            .update();

        var withHolder = new UpdateShopProfileRequest(
            null, null, null, null, "Vietcombank", "0123456789", "TRAN THI KHAC", null, null
        );

        assertThatThrownBy(() -> shops.updateProfile(ownerId, created.id(), withHolder))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason())
                    .isEqualTo("Shop legal name is missing; cannot verify bank account holder");
            });
    }

    @Test
    void ownerReadsFullRegistrationWithPresignedKycUrlsAndReason() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var certId = uploadOfKyc("application/pdf");
        var req = new CreateShopRequest(
            "Shop Doc Kyc", "shop-doc-kyc", "Mo ta shop", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "123 Pho Hue, Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "15/08/2021", "Cuc QLHC", "8392019281",
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), certId,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );
        var created = shops.register(ownerId, req);
        shops.reject(adminId, created.id(), "Ảnh CCCD bị mờ");

        var reg = shops.getRegistration(ownerId, created.id());

        assertThat(reg.id()).isEqualTo(created.id());
        assertThat(reg.name()).isEqualTo("Shop Doc Kyc");
        assertThat(reg.slug()).isEqualTo("shop-doc-kyc");
        assertThat(reg.status()).isEqualTo("REJECTED");
        assertThat(reg.statusReason()).isEqualTo("Ảnh CCCD bị mờ");
        assertThat(reg.kycRejectionReason()).isEqualTo("Ảnh CCCD bị mờ");
        assertThat(reg.legalName()).isEqualTo("NGUYEN VAN A");
        assertThat(reg.idNumber()).isEqualTo("001202001234");
        assertThat(reg.idIssuedDate()).isEqualTo("15/08/2021");
        assertThat(reg.idIssuedPlace()).isEqualTo("Cuc QLHC");
        assertThat(reg.taxCode()).isEqualTo("8392019281");
        assertThat(reg.logoUploadId()).isEqualTo(req.logoUploadId());
        assertThat(reg.bannerUploadId()).isEqualTo(req.bannerUploadId());
        assertThat(reg.idFrontUploadId()).isEqualTo(req.idFrontUploadId());
        assertThat(reg.idBackUploadId()).isEqualTo(req.idBackUploadId());
        assertThat(reg.idSelfieUploadId()).isEqualTo(req.idSelfieUploadId());
        assertThat(reg.businessCertUploadId()).isEqualTo(certId);
        assertThat(reg.idFrontUrl()).isNotBlank().contains("X-Amz-Signature");
        assertThat(reg.idBackUrl()).isNotBlank().contains("X-Amz-Signature");
        assertThat(reg.idSelfieUrl()).isNotBlank().contains("X-Amz-Signature");
        assertThat(reg.businessCertUrl()).isNotBlank().contains("X-Amz-Signature");
    }

    @Test
    void nonOwnerAndStaffCannotReadRegistration() {
        var ownerId = mirroredUser();
        var staffId = mirroredUser();
        var strangerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Secret Kyc", "shop-secret-kyc"));
        members.add(ShopMember.staff(created.id(), staffId, null, ownerId));

        assertThatThrownBy(() -> shops.getRegistration(staffId, created.id()))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> shops.getRegistration(strangerId, created.id()))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void ownerResubmitsRejectedShopWithUpdatedRegistrationData() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Cu", "shop-cu-fixed"));
        shops.reject(adminId, created.id(), "Ảnh CCCD bị mờ");

        var newLogo = uploadOf("image/webp");
        var newBanner = uploadOf("image/webp");
        var newFront = uploadOfKyc("image/webp");
        var newBack = uploadOfKyc("image/webp");
        var newSelfie = uploadOfKyc("image/webp");
        var resubmitReq = new ResubmitShopRequest(
            "Shop Moi Da Sua",
            "Mo ta moi ro rang",
            newLogo,
            newBanner,
            "0988777666",
            "99 Nguyen Hue, TP.HCM",
            "INDIVIDUAL",
            "TRAN VAN B",
            "001202009999",
            "20/05/2022",
            "Cuc QLHC",
            "   ",
            newFront,
            newBack,
            newSelfie,
            null,
            "Techcombank",
            "1903999888",
            "TRAN VAN B"
        );

        var resubmitted = shops.resubmit(ownerId, created.id(), resubmitReq);

        assertThat(resubmitted.status()).isEqualTo("PENDING");
        assertThat(resubmitted.statusReason()).isNull();
        assertThat(resubmitted.kycStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(resubmitted.kycRejectionReason()).isNull();
        assertThat(resubmitted.slug()).isEqualTo("shop-cu-fixed");
        assertThat(resubmitted.name()).isEqualTo("Shop Moi Da Sua");
        assertThat(resubmitted.logoUploadId()).isEqualTo(newLogo);
        assertThat(resubmitted.bannerUploadId()).isEqualTo(newBanner);

        var reg = shops.getRegistration(ownerId, created.id());
        assertThat(reg.legalName()).isEqualTo("TRAN VAN B");
        assertThat(reg.idNumber()).isEqualTo("001202009999");
        assertThat(reg.taxCode()).isNull();
        assertThat(reg.idFrontUploadId()).isEqualTo(newFront);
        assertThat(reg.idBackUploadId()).isEqualTo(newBack);
        assertThat(reg.idSelfieUploadId()).isEqualTo(newSelfie);
        assertThat(reg.businessCertUploadId()).isNull();
        assertThat(reg.bankName()).isEqualTo("Techcombank");
        assertThat(reg.bankAccount()).isEqualTo("1903999888");
        assertThat(reg.bankHolder()).isEqualTo("TRAN VAN B");
    }

    @Test
    void resubmitWithPayloadRejectsMismatchedBankHolderNonRejectedStatusAndNonOwner() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var staffId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Resubmit Guard", "shop-resubmit-guard"));
        members.add(ShopMember.staff(created.id(), staffId, null, ownerId));

        var validPayload = new ResubmitShopRequest(
            "Shop Resubmit Guard", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );

        // PENDING shop -> 409 Conflict
        assertThatThrownBy(() -> shops.resubmit(ownerId, created.id(), validPayload))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        shops.reject(adminId, created.id(), "Thieu thong tin");

        // Mismatched bankHolder -> 400 Bad Request, shop stays REJECTED
        var mismatchPayload = new ResubmitShopRequest(
            "Shop Changed", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "LE THI KHAC"
        );
        assertThatThrownBy(() -> shops.resubmit(ownerId, created.id(), mismatchPayload))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(shops.getRegistration(ownerId, created.id()).name()).isEqualTo("Shop Resubmit Guard");

        // STAFF -> 403 Forbidden
        assertThatThrownBy(() -> shops.resubmit(staffId, created.id(), validPayload))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void registerRejectsInvalidCalendarFutureAndBeforeBirthIdIssuedDates() {
        var ownerId = mirroredUser();
        var tomorrow = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))
            .plusDays(1)
            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));

        var invalidCalendar = new CreateShopRequest(
            "Shop Bad Cal", "shop-bad-cal", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "31/02/2021", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );
        assertThatThrownBy(() -> shops.register(ownerId, invalidCalendar))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        var futureDate = new CreateShopRequest(
            "Shop Future Date", "shop-future-date", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", tomorrow, "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );
        assertThatThrownBy(() -> shops.register(ownerId, futureDate))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        var beforeBirth = new CreateShopRequest(
            "Shop Before Birth", "shop-before-birth", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2001", "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );
        assertThatThrownBy(() -> shops.register(ownerId, beforeBirth))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void resubmitRejectsFutureIdIssuedDate() {
        var ownerId = mirroredUser();
        var adminId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Resubmit Date", "shop-resubmit-date"));
        shops.reject(adminId, created.id(), "Sai ngay cap");

        var tomorrow = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))
            .plusDays(1)
            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        var badResubmit = new ResubmitShopRequest(
            "Shop Resubmit Date", "Mo ta", uploadOf("image/webp"), uploadOf("image/webp"),
            "0901234567", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", tomorrow, "Cuc QLHC", null,
            uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), uploadOfKyc("image/webp"), null,
            "Vietcombank", "0123456789", "NGUYEN VAN A"
        );
        assertThatThrownBy(() -> shops.resubmit(ownerId, created.id(), badResubmit))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void updateProfileVerifiesNapasWhenBankChanges() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Napas", "shop-napas-verify"));

        // Invalid account number rejected by BankService (simulated 0000000000)
        var invalidAccount = new UpdateShopProfileRequest(
            null, null, null, null, "Techcombank", "0000000000", "NGUYEN VAN A", null, null
        );
        assertThatThrownBy(() -> shops.updateProfile(ownerId, created.id(), invalidAccount))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Unknown bank rejected when resolving BIN
        var unknownBank = new UpdateShopProfileRequest(
            null, null, null, null, "Ngan hang Khong Ton Tai", "1903999888", "NGUYEN VAN A", null, null
        );
        assertThatThrownBy(() -> shops.updateProfile(ownerId, created.id(), unknownBank))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Spoofed bankHolder matching legalName must still fail when Napas returns a different owner name
        jdbc.sql("UPDATE shop.shop SET legal_name = 'TRAN THI KHAC' WHERE id = :id")
            .param("id", created.id())
            .update();
        var spoofedHolder = new UpdateShopProfileRequest(
            null, null, null, null, "Techcombank", "1903999888", "TRAN THI KHAC", null, null
        );
        assertThatThrownBy(() -> shops.updateProfile(ownerId, created.id(), spoofedHolder))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void updateProfileSkipsNapasWhenBankFieldsAreUnchanged() {
        var ownerId = mirroredUser();
        var created = shops.register(
            ownerId, ShopTestFixtures.createRequest(uploads, "Shop Same Bank", "shop-same-bank"));
        jdbc.sql("UPDATE shop.shop SET legal_name = 'TRAN THI KHAC' WHERE id = :id")
            .param("id", created.id())
            .update();

        var unchangedBank = new UpdateShopProfileRequest(
            "0909111222", null, null, null,
            created.bankName(), created.bankAccount(), created.bankHolder(), null, null
        );
        var updated = shops.updateProfile(ownerId, created.id(), unchangedBank);
        assertThat(updated.phone()).isEqualTo("0909111222");
    }
}

