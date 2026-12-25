package com.minhnbnt.fashionstore.features.bank;

import com.minhnbnt.fashionstore.dto.bank.BankResponse;
import com.minhnbnt.fashionstore.dto.bank.LookupAccountResponse;
import com.minhnbnt.fashionstore.infrastructure.BankLookupClient;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

/**
 * Nghiệp vụ danh mục ngân hàng: list ngân hàng (fallback VietQR) và tra cứu chủ tài khoản.
 * Đã cấu hình key thì tra cứu thật qua {@link BankLookupClient}; chưa thì trả tài khoản mô phỏng.
 */
@Service
public class BankService {

    private static final Logger log = LoggerFactory.getLogger(BankService.class);

    private final BankLookupClient bankLookup;
    private final String mockAccountName;

    @Autowired
    public BankService(
        BankLookupClient bankLookup,
        @Value("${banklookup.mock-account-name:}") String mockAccountName
    ) {
        this.bankLookup = bankLookup;
        this.mockAccountName = normalizeMockName(mockAccountName);
    }

    public BankService() {
        this(new BankLookupClient(), "");
    }

    private static String normalizeMockName(@Nullable String mockAccountName) {
        if (mockAccountName == null) {
            return "";
        }
        return mockAccountName.trim().toUpperCase(Locale.ROOT);
    }

    public List<BankResponse> listBanks() {
        return VietQrBanksData.DEFAULT_BANKS;
    }

    public String resolveBin(@Nullable String bankNameOrBin) {
        if (bankNameOrBin == null || bankNameOrBin.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bank name is required");
        }
        var normalized = bankNameOrBin.trim().toLowerCase(Locale.ROOT);
        return listBanks().stream()
            .filter(b ->
                normalized.equals(b.bin().toLowerCase(Locale.ROOT))
                    || normalized.equals(b.code().toLowerCase(Locale.ROOT))
                    || normalized.equals(b.shortName().toLowerCase(Locale.ROOT))
                    || normalized.equals(b.name().toLowerCase(Locale.ROOT)))
            .map(BankResponse::bin)
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Unsupported bank: " + bankNameOrBin.trim()
            ));
    }

    public LookupAccountResponse lookupAccount(String bin, String accountNumber) {
        if (bin == null || bin.isBlank() || !bin.matches("^[0-9]{6}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bank BIN must be 6 digits");
        }
        if (accountNumber == null || accountNumber.isBlank()
            || accountNumber.length() < 6 || accountNumber.length() > 25) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Bank account number must be between 6 and 25 characters"
            );
        }

        var cleanBin = bin.trim();
        var cleanAccount = accountNumber.trim();

        if (bankLookup.isConfigured()) {
            return lookupViaBankLookup(cleanBin, cleanAccount);
        }

        if ("0000000000".equals(cleanAccount)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bank account not found or invalid");
        }

        var accountName = "NGUYEN VAN A";
        if (!mockAccountName.isBlank()) {
            accountName = mockAccountName;
        }

        log.info(
            "BankLookup API key not configured. Returning simulated account ({}) for: {}",
            accountName,
            cleanAccount
        );
        return new LookupAccountResponse(resolveBankCode(cleanBin), cleanAccount, accountName);
    }

    private LookupAccountResponse lookupViaBankLookup(String bin, String accountNumber) {
        var account = bankLookup.lookup(bin, accountNumber);

        var bankCode = "";
        if (StringUtils.hasText(account.bank())) {
            bankCode = account.bank();
        } else {
            bankCode = resolveBankCode(bin);
        }
        return new LookupAccountResponse(bankCode, accountNumber, account.ownerName());
    }

    private String resolveBankCode(String bin) {
        return listBanks().stream()
            .filter(b -> bin.equals(b.bin()))
            .findFirst()
            .map(BankResponse::code)
            .orElse("BANK");
    }
}
