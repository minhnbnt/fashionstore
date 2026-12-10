package com.minhnbnt.fashionstore.model;

import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;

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
}
