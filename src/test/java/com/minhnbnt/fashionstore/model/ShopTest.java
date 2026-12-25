package com.minhnbnt.fashionstore.model;

import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Từ V57, trạng thái shop và 2 mốc thời gian ({@code approved_at}/{@code submitted_at}) nằm ở
 * {@code shop_status_history} — entity chỉ còn các side-effect KYC kèm theo khi đổi trạng thái.
 * Guard state do {@code ShopService.transition()} đảm nhiệm dựa trên trạng thái derive,
 * nên không test guard ở đây.
 */
class ShopTest {

    private static Shop pending() {
        return ShopTestFixtures.shop("Shop", "shop", "");
    }

    @Test
    void newShopHasPendingReviewKyc() {
        var shop = pending();

        assertThat(shop.getKycStatus()).isEqualTo("PENDING_REVIEW");
    }

    @Test
    void markApprovedSetsKycVerified() {
        var shop = pending();

        shop.markApproved();

        assertThat(shop.getKycStatus()).isEqualTo("VERIFIED");
    }

    @Test
    void markApprovedDoesNotSetTrusted() {
        var shop = pending();

        shop.markApproved();

        assertThat(shop.isTrusted()).isFalse();

        shop.setTrusted(true);

        assertThat(shop.isTrusted()).isTrue();
    }

    @Test
    void markRejectedStoresKycRejectionReason() {
        var shop = pending();

        shop.markRejected("Thiếu thông tin liên hệ");

        assertThat(shop.getKycStatus()).isEqualTo("REJECTED");
        assertThat(shop.getKycRejectionReason()).isEqualTo("Thiếu thông tin liên hệ");
    }

    @Test
    void markResubmittedResetsKyc() {
        var shop = pending();
        shop.markRejected("Logo không hợp lệ");

        shop.markResubmitted();

        assertThat(shop.getKycStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(shop.getKycRejectionReason()).isNull();
    }

    @Test
    void updateRegistrationUpdatesFields() {
        var shop = pending();
        shop.markRejected("Ảnh CCCD bị mờ");
        var logoId = UUID.randomUUID();
        var bannerId = UUID.randomUUID();
        var frontId = UUID.randomUUID();
        var backId = UUID.randomUUID();
        var selfieId = UUID.randomUUID();
        var certId = UUID.randomUUID();

        shop.updateRegistration(
            "Shop Cap Nhat",
            "Mo ta moi",
            logoId,
            bannerId,
            "0909111222",
            "100 Le Loi, Ha Noi",
            "INDIVIDUAL",
            "TRAN VAN B",
            "001202009999",
            java.time.LocalDate.of(2022, 5, 20),
            "Cuc QLHC",
            "8392019281",
            frontId,
            backId,
            selfieId,
            certId,
            "Techcombank",
            "1903111222",
            "TRAN VAN B"
        );

        assertThat(shop.getSlug()).isEqualTo("shop");
        assertThat(shop.getName()).isEqualTo("Shop Cap Nhat");
        assertThat(shop.getDescription()).isEqualTo("Mo ta moi");
        assertThat(shop.getLogoUploadId()).isEqualTo(logoId);
        assertThat(shop.getBannerUploadId()).isEqualTo(bannerId);
        assertThat(shop.getPhone()).isEqualTo("0909111222");
        assertThat(shop.getAddress()).isEqualTo("100 Le Loi, Ha Noi");
        assertThat(shop.getLegalName()).isEqualTo("TRAN VAN B");
        assertThat(shop.getIdNumber()).isEqualTo("001202009999");
        assertThat(shop.getIdIssuedDate()).isEqualTo(java.time.LocalDate.of(2022, 5, 20));
        assertThat(shop.getIdIssuedPlace()).isEqualTo("Cuc QLHC");
        assertThat(shop.getTaxCode()).isEqualTo("8392019281");
        assertThat(shop.getIdDocUploadId()).isEqualTo(frontId);
        assertThat(shop.getIdFrontUploadId()).isEqualTo(frontId);
        assertThat(shop.getIdBackUploadId()).isEqualTo(backId);
        assertThat(shop.getIdSelfieUploadId()).isEqualTo(selfieId);
        assertThat(shop.getBusinessCertUploadId()).isEqualTo(certId);
        assertThat(shop.getBankName()).isEqualTo("Techcombank");
        assertThat(shop.getBankAccount()).isEqualTo("1903111222");
        assertThat(shop.getBankHolder()).isEqualTo("TRAN VAN B");
    }
}
