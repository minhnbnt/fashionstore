package com.minhnbnt.fashionstore.model;

import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShopTest {

    private static Shop pending() {
        return ShopTestFixtures.shop("Shop", "shop", "");
    }

    private static Shop approved() {
        var shop = pending();
        shop.approve(UUID.randomUUID());
        return shop;
    }

    @Test
    void newShopIsPendingAndSubmittedNow() {
        var shop = pending();

        assertThat(shop.getStatus()).isEqualTo(ShopStatus.PENDING);
        assertThat(shop.getSubmittedAt()).isNotNull();
        assertThat(shop.getStatusReason()).isNull();
    }

    @Test
    void rejectStoresReason() {
        var shop = pending();

        shop.reject("Thiếu thông tin liên hệ");

        assertThat(shop.getStatus()).isEqualTo(ShopStatus.REJECTED);
        assertThat(shop.getStatusReason()).isEqualTo("Thiếu thông tin liên hệ");
    }

    @Test
    void resubmitMovesRejectedBackToPendingAndClearsReason() {
        var shop = pending();
        shop.reject("Logo không hợp lệ");
        var firstSubmit = shop.getSubmittedAt();

        shop.resubmit();

        assertThat(shop.getStatus()).isEqualTo(ShopStatus.PENDING);
        assertThat(shop.getStatusReason()).isNull();
        assertThat(shop.getSubmittedAt()).isAfterOrEqualTo(firstSubmit);
    }

    @Test
    void resubmitOnlyFromRejected() {
        var shop = approved();

        assertThatThrownBy(shop::resubmit).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void suspendApprovedShopStoresReason() {
        var shop = approved();

        shop.suspend("Bán hàng giả");

        assertThat(shop.getStatus()).isEqualTo(ShopStatus.SUSPENDED);
        assertThat(shop.getStatusReason()).isEqualTo("Bán hàng giả");
    }

    @Test
    void suspendOnlyFromApproved() {
        var shop = pending();

        assertThatThrownBy(() -> shop.suspend("Vi phạm")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void reinstateSuspendedShopClearsReason() {
        var shop = approved();
        shop.suspend("Bán hàng giả");

        shop.reinstate();

        assertThat(shop.getStatus()).isEqualTo(ShopStatus.APPROVED);
        assertThat(shop.getStatusReason()).isNull();
    }

    @Test
    void reinstateOnlyFromSuspended() {
        var shop = approved();

        assertThatThrownBy(shop::reinstate).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void updateRegistrationUpdatesFieldsOnlyWhenRejected() {
        var shop = pending();
        shop.reject("Ảnh CCCD bị mờ");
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
            "20/05/2022",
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
        assertThat(shop.getIdIssuedDate()).isEqualTo("20/05/2022");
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

        var approvedShop = approved();
        assertThatThrownBy(() -> approvedShop.updateRegistration(
            "X", "Y", logoId, bannerId, "0901", "HN", "INDIVIDUAL",
            "A", "001202001234", "01/01/2021", "CA", null,
            frontId, backId, selfieId, null, "VCB", "123", "A"
        ))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT));
    }
}
