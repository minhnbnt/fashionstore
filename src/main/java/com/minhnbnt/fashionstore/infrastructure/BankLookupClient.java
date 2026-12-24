package com.minhnbnt.fashionstore.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Gọi BankLookup (POST /) tra cứu tên chủ tài khoản Napas 24/7. Chỉ làm biên hệ thống ngoài:
 * gọi API, đổi status lỗi của nó sang HTTP, chuẩn hoá dữ liệu trả về — không chứa luật nghiệp vụ.
 */
@Component
public class BankLookupClient {

    private static final Logger log = LoggerFactory.getLogger(BankLookupClient.class);
    private static final String DEFAULT_BASE_URL = "https://api.banklookup.net";

    private final String apiKey;
    private final String apiSecret;
    private final RestClient rest;

    @Autowired
    public BankLookupClient(
        @Value("${banklookup.api-key:}") String apiKey,
        @Value("${banklookup.api-secret:}") String apiSecret,
        @Value("${banklookup.base-url:https://api.banklookup.net}") String baseUrl
    ) {
        this(cleanString(apiKey), cleanString(apiSecret), createDefaultClient(resolveUrl(baseUrl, DEFAULT_BASE_URL)));
    }

    /** Client chưa cấu hình key — mọi lookup sẽ do tầng service quyết định fallback. */
    public BankLookupClient() {
        this("", "", createDefaultClient(DEFAULT_BASE_URL));
    }

    BankLookupClient(String apiKey, String apiSecret, RestClient rest) {
        this.apiKey = apiKey;
        this.apiSecret = apiSecret;
        this.rest = rest;
    }

    /** Tên chủ tài khoản từ BankLookup; {@code bank} có thể rỗng nếu API không trả mã ngân hàng. */
    public record BankAccount(@Nullable String bank, String accountNumber, String ownerName) {
    }

    public boolean isConfigured() {
        return !apiKey.isBlank() && !apiSecret.isBlank();
    }

    /**
     * Tra cứu chủ tài khoản; trả dữ liệu đã chuẩn hoá (owner name trim + UPPER) hoặc ném
     * ResponseStatusException khi hệ thống ngoài báo lỗi / không tìm thấy.
     */
    public BankAccount lookup(String bin, String accountNumber) {
        try {
            var body = Map.of(
                "bank", bin,
                "account", accountNumber
            );

            var response = rest.post()
                .uri("/")
                .header("x-api-key", apiKey)
                .header("x-api-secret", apiSecret)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .onStatus(status -> status.value() == 422, (req, resp) -> {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bank account not found or invalid");
                })
                .body(ApiResponse.class);

            if (response != null && response.success()
                && response.data() != null
                && StringUtils.hasText(response.data().ownerName())) {
                return new BankAccount(
                    response.data().bank(),
                    accountNumber,
                    response.data().ownerName().trim().toUpperCase(Locale.ROOT)
                );
            }

            var msg = "Bank account information not found";
            if (response != null && StringUtils.hasText(response.msg())) {
                msg = response.msg();
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
        } catch (ResponseStatusException rse) {
            throw rse;
        } catch (RestClientResponseException rcre) {
            log.warn("BankLookup returned HTTP status {}: {}", rcre.getStatusCode(), rcre.getResponseBodyAsString());
            if (rcre.getStatusCode().value() == 422) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bank account not found or invalid");
            }
            if (rcre.getStatusCode().value() == 402) {
                throw new ResponseStatusException(
                    HttpStatus.PAYMENT_REQUIRED,
                    "Bank account lookup service is out of credit (OUT_OF_CREDIT). Please top up credits."
                );
            }
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Bank lookup service error: " + rcre.getStatusCode()
            );
        } catch (Exception ex) {
            log.error("Error while calling BankLookup API: {}", ex.getMessage());
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Failed to connect to Napas banking system: " + ex.getMessage()
            );
        }
    }

    private static String cleanString(@Nullable String value) {
        if (value == null) {
            return "";
        }
        return value.trim();
    }

    private static String resolveUrl(@Nullable String url, String defaultUrl) {
        if (url != null && !url.isBlank()) {
            return url.trim();
        }
        return defaultUrl;
    }

    private static RestClient createDefaultClient(String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(8));
        return RestClient.builder()
            .requestFactory(factory)
            .baseUrl(baseUrl)
            .build();
    }

    /** Body trả về của BankLookup API: {@code data} là object khi success, mảng rỗng khi lỗi. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiResponse(boolean success, @Nullable String msg, @Nullable Data data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Data(@Nullable String ownerName, @Nullable String bank) {
    }
}
