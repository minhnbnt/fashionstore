package com.minhnbnt.fashionstore.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class BankLookupClientTest {

    private static final String TEST_KEY = "test-api-key";
    private static final String TEST_SECRET = "test-api-secret";
    private static final String BASE_URL = "https://api.banklookup.net";

    @Test
    @DisplayName("lookup parses BankLookup response and normalizes owner name")
    void lookupParsesSuccessResponse() {
        var builder = RestClient.builder().baseUrl(BASE_URL);
        var mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo(BASE_URL + "/"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("x-api-key", TEST_KEY))
            .andExpect(header("x-api-secret", TEST_SECRET))
            .andRespond(withSuccess(
                """
                {
                  "code": 200,
                  "success": true,
                  "data": {
                    "ownerName": "  nguyen hoang hiep  ",
                    "bank": "MB",
                    "account": "0977930202"
                  },
                  "msg": "Success"
                }
                """,
                MediaType.APPLICATION_JSON
            ));

        var client = new BankLookupClient(TEST_KEY, TEST_SECRET, builder.build());
        var account = client.lookup("970422", "0977930202");

        mockServer.verify();
        assertThat(account.accountNumber()).isEqualTo("0977930202");
        assertThat(account.ownerName()).isEqualTo("NGUYEN HOANG HIEP");
        assertThat(account.bank()).isEqualTo("MB");
    }

    @Test
    @DisplayName("lookup throws 400 when account not found (422) on BankLookup API")
    void lookupThrowsOnNotFound422() {
        var builder = RestClient.builder().baseUrl(BASE_URL);
        var mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo(BASE_URL + "/"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.UNPROCESSABLE_ENTITY)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                {"code":422,"success":false,"data":[],"msg":"NOT_FOUND"}
                """));

        var client = new BankLookupClient(TEST_KEY, TEST_SECRET, builder.build());

        assertThatThrownBy(() -> client.lookup("970422", "0000000000"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var rse = (ResponseStatusException) e;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(rse.getReason()).contains("Bank account not found or invalid");
            });

        mockServer.verify();
    }

    @Test
    @DisplayName("lookup throws 402 PAYMENT_REQUIRED when BankLookup is out of credit")
    void lookupThrowsOnOutOfCredit402() {
        var builder = RestClient.builder().baseUrl(BASE_URL);
        var mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo(BASE_URL + "/"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.PAYMENT_REQUIRED)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                {"code":402,"success":false,"data":[],"msg":"OUT_OF_CREDIT"}
                """));

        var client = new BankLookupClient(TEST_KEY, TEST_SECRET, builder.build());

        assertThatThrownBy(() -> client.lookup("970422", "0977930202"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var rse = (ResponseStatusException) e;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                assertThat(rse.getReason()).contains("OUT_OF_CREDIT");
            });

        mockServer.verify();
    }

    @Test
    @DisplayName("lookup throws 400 with API msg when HTTP 200 but success is false")
    void lookupThrowsOnUnsuccessfulResponse() {
        var builder = RestClient.builder().baseUrl(BASE_URL);
        var mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo(BASE_URL + "/"))
            .andRespond(withSuccess(
                """
                {"code":200,"success":false,"data":{},"msg":"ACCOUNT_SUSPENDED"}
                """,
                MediaType.APPLICATION_JSON
            ));

        var client = new BankLookupClient(TEST_KEY, TEST_SECRET, builder.build());

        assertThatThrownBy(() -> client.lookup("970422", "0977930202"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var rse = (ResponseStatusException) e;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(rse.getReason()).contains("ACCOUNT_SUSPENDED");
            });

        mockServer.verify();
    }
}
