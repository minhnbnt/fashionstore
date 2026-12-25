package com.minhnbnt.fashionstore.features.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minhnbnt.fashionstore.dto.bank.LookupAccountResponse;
import com.minhnbnt.fashionstore.infrastructure.BankLookupClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class BankServiceTest {

    @Test
    @DisplayName("listBanks returns banks list with major Vietnamese banks from fallback")
    void listBanksReturnsFallbackBanks() {
        var service = new BankService();
        var banks = service.listBanks();

        assertThat(banks).isNotEmpty();
        assertThat(banks).anyMatch(b -> "VCB".equals(b.code()) && "970436".equals(b.bin()));
        assertThat(banks).anyMatch(b -> "MB".equals(b.code()) && "970422".equals(b.bin()));
    }

    @Test
    @DisplayName("lookupAccount returns mock valid account when API key is not configured")
    void lookupAccountReturnsMockWhenKeyNotConfigured() {
        var service = new BankService();
        LookupAccountResponse response = service.lookupAccount("970436", "0011001234567");

        assertThat(response).isNotNull();
        assertThat(response.accountNumber()).isEqualTo("0011001234567");
        assertThat(response.accountName()).isNotEmpty();
    }

    @Test
    @DisplayName("lookupAccount throws 400 Bad Request when bin is invalid")
    void lookupAccountThrowsWhenBinInvalid() {
        var service = new BankService();
        assertThatThrownBy(() -> service.lookupAccount("123", "0011001234567"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var rse = (ResponseStatusException) e;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(rse.getReason()).contains("Bank BIN");
            });
    }

    @Test
    @DisplayName("lookupAccount throws 400 Bad Request when account number is invalid")
    void lookupAccountThrowsWhenAccountInvalid() {
        var service = new BankService();
        assertThatThrownBy(() -> service.lookupAccount("970436", "123"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var rse = (ResponseStatusException) e;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(rse.getReason()).contains("Bank account number");
            });
    }

    @Test
    @DisplayName("lookupAccount fills bank code from VietQR list when BankLookup returns blank bank")
    void lookupAccountFallsBackToResolvedBankCode() {
        var client = mock(BankLookupClient.class);
        when(client.isConfigured()).thenReturn(true);
        when(client.lookup("970422", "0977930202"))
            .thenReturn(new BankLookupClient.BankAccount(null, "0977930202", "NGUYEN HOANG HIEP"));

        var service = new BankService(client, "");
        var response = service.lookupAccount("970422", "0977930202");

        assertThat(response.bankCode()).isEqualTo("MB");
        assertThat(response.accountName()).isEqualTo("NGUYEN HOANG HIEP");
    }

    @Test
    @DisplayName("resolveBin matches bank by bin, code, shortName, or name case-insensitively")
    void resolveBinMatchesSupportedFormats() {
        var service = new BankService();

        assertThat(service.resolveBin("970436")).isEqualTo("970436");
        assertThat(service.resolveBin("vcb")).isEqualTo("970436");
        assertThat(service.resolveBin("Vietcombank")).isEqualTo("970436");
        assertThat(service.resolveBin("techcombank")).isEqualTo("970407");
    }

    @Test
    @DisplayName("resolveBin throws 400 when bank is unknown")
    void resolveBinThrowsWhenUnknown() {
        var service = new BankService();

        assertThatThrownBy(() -> service.resolveBin("Khong Ton Tai"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
