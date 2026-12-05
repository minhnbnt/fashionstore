package com.minhnbnt.fashionstore.features.location;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage test cho {@link LocationRepository} — SQL tay chạy thật trên schema
 * domain (sau V54). Dữ liệu dựa vào seed hành chính của V20 (Hà Nội = '01').
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class LocationRepositoryTest {

    private static final String HANOI = "01";

    @Autowired
    private LocationRepository locations;

    @Test
    void provincesSeedPresent() {
        var provinces = locations.findProvinces();
        assertThat(provinces).isNotEmpty();
        assertThat(provinces).anyMatch(p -> HANOI.equals(p.code()));
    }

    @Test
    void provinceLookup() {
        assertThat(locations.findProvince(HANOI)).isPresent();
        assertThat(locations.provinceExists(HANOI)).isTrue();
        assertThat(locations.provinceExists("ZZ")).isFalse();
    }

    @Test
    void wardsOfProvince() {
        var wards = locations.findWards(HANOI);
        assertThat(wards).isNotEmpty();

        var wardCode = wards.get(0).code();
        assertThat(locations.findWardInProvince(HANOI, wardCode)).isPresent();
    }
}
