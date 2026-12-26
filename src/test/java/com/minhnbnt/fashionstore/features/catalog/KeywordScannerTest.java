package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.model.BannedKeyword;
import com.minhnbnt.fashionstore.model.ProductViolationType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.text.Normalizer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class KeywordScannerTest {

    private static BannedKeyword keyword(String text) {
        return BannedKeyword.create(text, ProductViolationType.COUNTERFEIT, UUID.randomUUID());
    }

    @Test
    void matchesWholeWordIgnoringCase() {
        var fake = keyword("fake");

        var matched = KeywordScanner.matching("Áo thun FAKE 1:1 cực đẹp", List.of(fake));

        assertThat(matched).containsExactly(fake);
    }

    @Test
    void doesNotMatchInsideAnotherWord() {
        var matched = KeywordScanner.matching("Áo in chữ fakebook", List.of(keyword("fake")));

        assertThat(matched).isEmpty();
    }

    @Test
    void matchesVietnamesePhraseWithDiacritics() {
        var phrase = keyword("hàng nhái");

        var matched = KeywordScanner.matching("Túi xách HÀNG NHÁI cao cấp", List.of(phrase));

        assertThat(matched).containsExactly(phrase);
    }

    @Test
    void normalizesDecomposedUnicode() {
        var phrase = keyword("hàng nhái");
        var decomposed = Normalizer.normalize("hàng nhái loại 1", Normalizer.Form.NFD);

        var matched = KeywordScanner.matching(decomposed, List.of(phrase));

        assertThat(matched).containsExactly(phrase);
    }

    @Test
    void returnsEveryMatchedKeywordInListOrder() {
        var fake = keyword("fake");
        var replica = keyword("replica");
        var auth = keyword("like auth");

        var matched = KeywordScanner.matching("Giày replica like auth, không phải fake", List.of(fake, replica, auth));

        assertThat(matched).containsExactly(fake, replica, auth);
    }

    @Test
    void treatsRegexCharactersLiterally() {
        var matched = KeywordScanner.matching("Áo size XL", List.of(keyword(".*")));

        assertThat(matched).isEmpty();
    }

    private static boolean matches(String keyword, String text) {
        return !KeywordScanner.matching(text, List.of(keyword(keyword))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Túi hang nhai loại 1",
        "TUI HANG NHAI",
        "Túi h.à.n.g n.h.á.i",
        "Túi h.a.n.g n.h.a.i",
        "Túi h à n g n h á i",
        "Túi hà-ng nh*ái",
        "Túi h**à**ng nhái",
        "Túi hàng-nhái",
        "Túi hàng  nhái",
        "Túi hàngnhái",
        "Túi hàng nháiii",
        "Túi h4ng nh@i",
        "Túi hàng\u200B nh\u200Bái",
        "Túi ｈàng ｎhái"
    })
    void catchesEvasionsOfAccentedKeyword(String text) {
        assertThat(matches("hàng nhái", text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Túi hàng nhái", "Túi hang nhai", "Túi h.à.n.g n.h.á.i"})
    void unaccentedKeywordCatchesAccentedText(String text) {
        assertThat(matches("hang nhai", text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Mặt hàng giá rẻ",
        "Nhiều mặt hàng, giá tốt",
        "Đồ hàng gia dụng",
        "Hàng. Giá niêm yết"
    })
    void differentAccentsAreDifferentWords(String text) {
        assertThat(matches("hàng giả", text)).isFalse();
    }

    @Test
    void singleAccentedWordIgnoresUnaccentedWordInsideAccentedText() {
        assertThat(matches("giả", "Áo cho gia đình")).isFalse();
        assertThat(matches("giả", "Tui xach gia loai 1")).isTrue();
        assertThat(matches("giả", "Túi giả da")).isTrue();
    }

    @Test
    void tonePlacementAndLetterDAreHandled() {
        assertThat(matches("hoà", "Áo hòa sắc")).isTrue();
        assertThat(matches("đồ cấm", "Ban do cam gia tot")).isTrue();
    }

    @Test
    void symbolsAndShortKeywordsStayLiteral() {
        assertThat(matches("1:1", "Giày 1:1 chuẩn")).isTrue();
        assertThat(matches("1:1", "Giày 1-1 chuẩn")).isFalse();
        assertThat(matches("xl", "Size X-L")).isFalse();
    }

    @Test
    void longRepetitiveTextIsScannedQuickly() {
        var text = "a".repeat(20_000) + " " + "a.".repeat(5_000) + " " + "a ".repeat(5_000);

        assertTimeout(Duration.ofSeconds(5), () -> assertThat(matches("aaaaaaaab", text)).isFalse());
    }
}
