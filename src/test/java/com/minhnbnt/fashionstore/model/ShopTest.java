package com.minhnbnt.fashionstore.model;

import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Từ V57, trạng thái shop nằm ở dòng mới nhất của {@code shop_status_history} — entity chỉ còn
 * các side-effect kèm theo khi đổi trạng thái (KYC, mốc thời gian). Guard state do
 * {@code ShopService.transition()} đảm nhiệm dựa trên trạng thái derive, nên không test guard ở đây.
 */
class ShopTest {

    private static Shop pending() {
        return ShopTestFixtures.shop("Shop", "shop", "");
    }

    @Test
    void newShopHasPendingReviewKycAndSubmittedNow() {
        var shop = pending();

        assertThat(shop.getKycStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(shop.getSubmittedAt()).isNotNull();
        assertThat(shop.getApprovedAt()).isNull();
    }

    @Test
    void markApprovedSetsKycVerifiedAndApprovedAt() {
        var shop = pending();

        shop.markApproved();

        assertThat(shop.getKycStatus()).isEqualTo("VERIFIED");
        assertThat(shop.getApprovedAt()).isNotNull();
    }

    @Test
    void markRejectedStoresKycRejectionReason() {
        var shop = pending();

        shop.markRejected("Thiếu thông tin liên hệ");

        assertThat(shop.getKycStatus()).isEqualTo("REJECTED");
        assertThat(shop.getKycRejectionReason()).isEqualTo("Thiếu thông tin liên hệ");
    }

    @Test
    void markResubmittedResetsKycAndBumpsSubmittedAt() {
        var shop = pending();
        shop.markRejected("Logo không hợp lệ");
        var firstSubmit = shop.getSubmittedAt();

        shop.markResubmitted();

        assertThat(shop.getKycStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(shop.getKycRejectionReason()).isNull();
        assertThat(shop.getSubmittedAt()).isAfterOrEqualTo(firstSubmit);
    }
}
