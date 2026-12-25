package com.minhnbnt.fashionstore.features.payment;

import com.minhnbnt.fashionstore.dto.bank.BankResponse;
import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.wallet.AdminBuyerWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.wallet.BuyerWalletResponse;
import com.minhnbnt.fashionstore.dto.wallet.BuyerWithdrawalResponse;
import com.minhnbnt.fashionstore.dto.wallet.CreateBuyerWithdrawalRequest;
import com.minhnbnt.fashionstore.dto.wallet.UpdateWalletBankAccountRequest;
import com.minhnbnt.fashionstore.dto.wallet.WalletTransactionResponse;
import com.minhnbnt.fashionstore.features.bank.BankService;
import com.minhnbnt.fashionstore.features.identity.UserCurrentStatusRepository;
import com.minhnbnt.fashionstore.features.identity.UserProfileRepository;
import com.minhnbnt.fashionstore.features.notification.NotificationCategory;
import com.minhnbnt.fashionstore.features.notification.NotificationService;
import com.minhnbnt.fashionstore.features.payment.repository.BuyerWalletRepository;
import com.minhnbnt.fashionstore.features.payment.repository.BuyerWalletTransactionRepository;
import com.minhnbnt.fashionstore.features.payment.repository.BuyerWithdrawalRepository;
import com.minhnbnt.fashionstore.features.settings.ConfigAuditService;
import com.minhnbnt.fashionstore.model.BuyerWallet;
import com.minhnbnt.fashionstore.model.BuyerWalletTransaction;
import com.minhnbnt.fashionstore.model.BuyerWithdrawal;
import com.minhnbnt.fashionstore.model.BuyerWithdrawalStatus;
import com.minhnbnt.fashionstore.model.ConfigAuditEntity;
import com.minhnbnt.fashionstore.model.WalletTransactionType;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BuyerWalletService {

    private static final String WALLET_LINK = "/account/wallet";

    private final BuyerWalletRepository wallets;

    private final BuyerWalletTransactionRepository transactions;

    private final BuyerWithdrawalRepository withdrawals;

    private final BankService bankService;

    private final UserProfileRepository users;

    private final UserCurrentStatusRepository userStatuses;

    private final ConfigAuditService configAudit;

    private final NotificationService notifications;

    private final Clock clock;

    @Transactional
    public BuyerWalletResponse getWallet(UUID buyerId) {
        wallets.ensureExists(buyerId);
        var wallet = wallets.findByBuyerId(buyerId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer wallet not found"));
        return toWalletResponse(wallet);
    }

    @Transactional
    public BuyerWalletResponse updateBankAccount(UUID buyerId, UpdateWalletBankAccountRequest request) {
        var bin = request.bankBin().trim();
        var account = request.bankAccount().trim();
        var bank = requireSupportedBank(bin);
        var lookup = bankService.lookupAccount(bank.bin(), account);

        var now = clock.instant();
        wallets.ensureExists(buyerId);
        var wallet = wallets.findLockedByBuyerId(buyerId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer wallet not found"));
        wallet.updateVerifiedBankAccount(
            bank.bin(),
            bank.code(),
            bank.name(),
            account,
            lookup.accountName(),
            now
        );
        var saved = wallets.save(wallet);
        return toWalletResponse(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<WalletTransactionResponse> listTransactions(
        UUID buyerId,
        @Nullable WalletTransactionType type,
        int page,
        int size
    ) {
        var safePage = Math.max(0, page);
        var safeSize = Math.clamp(size, 1, 100);
        var items = transactions.findPageByBuyer(buyerId, type, safePage, safeSize).stream()
            .map(BuyerWalletService::toTransactionResponse)
            .toList();
        var total = transactions.countByBuyer(buyerId, type);
        return new PageResponse<>(items, total, safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public PageResponse<BuyerWithdrawalResponse> listWithdrawals(UUID buyerId, int page, int size) {
        var safePage = Math.max(0, page);
        var safeSize = Math.clamp(size, 1, 100);
        var items = withdrawals.findPageByBuyer(buyerId, safePage, safeSize).stream()
            .map(BuyerWalletService::toWithdrawalResponse)
            .toList();
        var total = withdrawals.countByBuyer(buyerId);
        return new PageResponse<>(items, total, safePage, safeSize);
    }

    @Transactional
    public BuyerWithdrawalResponse createWithdrawal(UUID buyerId, CreateBuyerWithdrawalRequest request) {
        if (request.amount() < BuyerWithdrawal.MIN_AMOUNT) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Minimum withdrawal amount is " + BuyerWithdrawal.MIN_AMOUNT + " VND"
            );
        }

        var reqBin = request.bankBin();
        var reqAccount = request.bankAccount();
        var hasBin = reqBin != null && !reqBin.isBlank();
        var hasAccount = reqAccount != null && !reqAccount.isBlank();
        if (hasBin != hasAccount) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Both bankBin and bankAccount must be provided together"
            );
        }

        ResolvedBank resolvedBank = null;
        if (hasBin) {
            var bin = Objects.requireNonNull(reqBin).trim();
            var account = Objects.requireNonNull(reqAccount).trim();
            var bank = requireSupportedBank(bin);
            var lookup = bankService.lookupAccount(bank.bin(), account);
            resolvedBank = new ResolvedBank(
                bank.bin(),
                bank.code(),
                bank.name(),
                account,
                lookup.accountName()
            );
        }

        wallets.ensureExists(buyerId);
        var wallet = wallets.findLockedByBuyerId(buyerId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer wallet not found"));

        if (resolvedBank == null) {
            if (!wallet.hasVerifiedBankAccount()) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verified bank account is required for withdrawal"
                );
            }
            resolvedBank = new ResolvedBank(
                Objects.requireNonNull(wallet.getBankBin()),
                wallet.getBankCode(),
                Objects.requireNonNull(wallet.getBankName()),
                Objects.requireNonNull(wallet.getBankAccount()),
                Objects.requireNonNull(wallet.getBankHolder())
            );
        }

        var now = clock.instant();
        wallet.debit(request.amount(), now);
        wallets.save(wallet);

        var withdrawal = BuyerWithdrawal.request(
            buyerId,
            request.amount(),
            resolvedBank.bankBin(),
            resolvedBank.bankCode(),
            resolvedBank.bankName(),
            resolvedBank.bankAccount(),
            resolvedBank.bankHolder(),
            now
        );
        var saved = withdrawals.save(withdrawal);

        var ledgerTx = BuyerWalletTransaction.create(
            buyerId,
            WalletTransactionType.WITHDRAWAL_HOLD,
            -saved.getAmount(),
            wallet.getBalance(),
            "WITHDRAWAL",
            saved.getId(),
            "withdraw:hold:" + saved.getId(),
            "Tạm giữ tiền cho yêu cầu rút #" + saved.getId(),
            buyerId,
            now
        );
        transactions.tryInsert(ledgerTx);

        return toWithdrawalResponse(saved);
    }

    @Transactional
    public BuyerWithdrawalResponse cancelWithdrawalByBuyer(UUID buyerId, UUID withdrawalId) {
        var existing = withdrawals.findById(withdrawalId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found"));
        if (!existing.getBuyerId().equals(buyerId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found");
        }

        wallets.ensureExists(buyerId);
        var wallet = wallets.findLockedByBuyerId(buyerId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer wallet not found"));
        var withdrawal = withdrawals.findLockedById(withdrawalId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found"));
        if (!withdrawal.getBuyerId().equals(buyerId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found");
        }

        var now = clock.instant();
        withdrawal.cancelByBuyer(now);
        wallet.credit(withdrawal.getAmount(), now);
        wallets.save(wallet);
        var saved = withdrawals.save(withdrawal);

        var releaseTx = BuyerWalletTransaction.create(
            buyerId,
            WalletTransactionType.WITHDRAWAL_RELEASE,
            saved.getAmount(),
            wallet.getBalance(),
            "WITHDRAWAL",
            saved.getId(),
            "withdraw:release:" + saved.getId(),
            "Hoàn trả số dư do hủy yêu cầu rút #" + saved.getId(),
            buyerId,
            now
        );
        transactions.tryInsert(releaseTx);

        return toWithdrawalResponse(saved);
    }

    @Transactional
    public boolean creditRefundInTx(
        UUID buyerId,
        WalletTransactionType type,
        long amount,
        UUID refId,
        String idempotencyKey,
        String description,
        UUID actorId
    ) {
        var now = clock.instant();
        wallets.ensureExists(buyerId);
        var wallet = wallets.findLockedByBuyerId(buyerId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer wallet not found"));

        var ledgerTx = BuyerWalletTransaction.create(
            buyerId,
            type,
            amount,
            wallet.getBalance() + amount,
            "REFUND_REQUEST",
            refId,
            idempotencyKey,
            description,
            actorId,
            now
        );
        var inserted = transactions.tryInsert(ledgerTx);
        if (inserted) {
            wallet.credit(amount, now);
            wallets.save(wallet);
        }
        return inserted;
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminBuyerWithdrawalResponse> listAdminWithdrawals(
        @Nullable BuyerWithdrawalStatus status,
        @Nullable String q,
        int page,
        int size
    ) {
        var safePage = Math.max(0, page);
        var safeSize = Math.clamp(size, 1, 100);
        var items = withdrawals.searchForAdmin(status, q, safePage, safeSize).stream()
            .map(this::toAdminWithdrawalResponse)
            .toList();
        var total = withdrawals.countForAdmin(status, q);
        return new PageResponse<>(items, total, safePage, safeSize);
    }

    @Transactional
    public AdminBuyerWithdrawalResponse approveWithdrawal(UUID adminId, UUID withdrawalId, String note) {
        var trimmedNote = requireLength(note, "Admin note");
        var withdrawal = withdrawals.findLockedById(withdrawalId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found"));

        var oldSnap = Map.of("status", withdrawal.getStatus().name(), "amount", withdrawal.getAmount());
        var now = clock.instant();
        withdrawal.complete(adminId, trimmedNote, now);
        var saved = withdrawals.save(withdrawal);
        var newSnap = Map.of(
            "status", saved.getStatus().name(),
            "amount", saved.getAmount(),
            "adminNote", trimmedNote
        );

        configAudit.record(
            ConfigAuditEntity.PAYMENT_TRANSACTION,
            saved.getId().toString(),
            "BUYER_WITHDRAWAL_APPROVE",
            oldSnap,
            newSnap,
            adminId
        );

        notifications.create(
            Set.of(saved.getBuyerId()),
            NotificationCategory.ORDER,
            "WALLET_WITHDRAWAL_APPROVED",
            "Yêu cầu rút tiền đã hoàn tất",
            "Yêu cầu rút " + formatVnd(saved.getAmount()) + " đã được xử lý: " + trimmedNote,
            WALLET_LINK,
            saved.getId()
        );

        return toAdminWithdrawalResponse(saved);
    }

    @Transactional
    public AdminBuyerWithdrawalResponse rejectWithdrawal(UUID adminId, UUID withdrawalId, String reason) {
        var trimmedReason = requireLength(reason, "Reject reason");
        var existing = withdrawals.findById(withdrawalId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found"));

        wallets.ensureExists(existing.getBuyerId());
        var wallet = wallets.findLockedByBuyerId(existing.getBuyerId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer wallet not found"));
        var withdrawal = withdrawals.findLockedById(withdrawalId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Withdrawal not found"));

        var oldSnap = Map.of("status", withdrawal.getStatus().name(), "amount", withdrawal.getAmount());
        var now = clock.instant();
        withdrawal.reject(adminId, trimmedReason, now);
        wallet.credit(withdrawal.getAmount(), now);
        wallets.save(wallet);
        var saved = withdrawals.save(withdrawal);

        var releaseTx = BuyerWalletTransaction.create(
            saved.getBuyerId(),
            WalletTransactionType.WITHDRAWAL_RELEASE,
            saved.getAmount(),
            wallet.getBalance(),
            "WITHDRAWAL",
            saved.getId(),
            "withdraw:release:" + saved.getId(),
            "Hoàn trả số dư do từ chối yêu cầu rút: " + trimmedReason,
            adminId,
            now
        );
        transactions.tryInsert(releaseTx);

        var newSnap = Map.of(
            "status", saved.getStatus().name(),
            "amount", saved.getAmount(),
            "rejectReason", trimmedReason
        );

        configAudit.record(
            ConfigAuditEntity.PAYMENT_TRANSACTION,
            saved.getId().toString(),
            "BUYER_WITHDRAWAL_REJECT",
            oldSnap,
            newSnap,
            adminId
        );

        notifications.create(
            Set.of(saved.getBuyerId()),
            NotificationCategory.ORDER,
            "WALLET_WITHDRAWAL_REJECTED",
            "Yêu cầu rút tiền bị từ chối",
            "Yêu cầu rút " + formatVnd(saved.getAmount()) + " đã bị từ chối và hoàn về ví: " + trimmedReason,
            WALLET_LINK,
            saved.getId()
        );

        return toAdminWithdrawalResponse(saved);
    }

    private BankResponse requireSupportedBank(String bin) {
        return bankService.listBanks().stream()
            .filter(b -> bin.equals(b.bin()))
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Unsupported bank BIN: " + bin
            ));
    }

    private BuyerWalletResponse toWalletResponse(BuyerWallet wallet) {
        var pendingWithdrawal = withdrawals.sumRequestedAmount(wallet.getBuyerId());
        var totalRefunded = transactions.sumTotalRefunded(wallet.getBuyerId());
        return new BuyerWalletResponse(
            wallet.getBalance(),
            pendingWithdrawal,
            totalRefunded,
            BuyerWithdrawal.MIN_AMOUNT,
            wallet.getBankBin(),
            wallet.getBankCode(),
            wallet.getBankName(),
            wallet.getBankAccount(),
            wallet.getBankHolder(),
            wallet.getBankVerifiedAt()
        );
    }

    private AdminBuyerWithdrawalResponse toAdminWithdrawalResponse(BuyerWithdrawal withdrawal) {
        var profile = users.findById(withdrawal.getBuyerId()).orElse(null);
        var buyerEmail = profile != null && profile.getEmail() != null ? profile.getEmail() : "";
        var buyerName = profile != null && profile.getDisplayName() != null ? profile.getDisplayName() : "";
        var buyerStatus = userStatuses.findCurrent(withdrawal.getBuyerId()).status().name();
        return new AdminBuyerWithdrawalResponse(
            withdrawal.getId(),
            withdrawal.getBuyerId(),
            buyerEmail,
            buyerName,
            buyerStatus,
            withdrawal.getAmount(),
            withdrawal.getBankBin(),
            withdrawal.getBankCode(),
            withdrawal.getBankName(),
            withdrawal.getBankAccount(),
            withdrawal.getBankHolder(),
            withdrawal.getStatus().name(),
            withdrawal.getAdminNote(),
            withdrawal.getRejectReason(),
            withdrawal.getCreatedAt(),
            withdrawal.getProcessedAt()
        );
    }

    private static WalletTransactionResponse toTransactionResponse(BuyerWalletTransaction tx) {
        return new WalletTransactionResponse(
            tx.getId(),
            tx.getType().name(),
            tx.getAmount(),
            tx.getBalanceAfter(),
            tx.getReferenceType(),
            tx.getReferenceId(),
            tx.getDescription(),
            tx.getCreatedAt()
        );
    }

    private static BuyerWithdrawalResponse toWithdrawalResponse(BuyerWithdrawal withdrawal) {
        return new BuyerWithdrawalResponse(
            withdrawal.getId(),
            withdrawal.getAmount(),
            withdrawal.getBankBin(),
            withdrawal.getBankCode(),
            withdrawal.getBankName(),
            withdrawal.getBankAccount(),
            withdrawal.getBankHolder(),
            withdrawal.getStatus().name(),
            withdrawal.getAdminNote(),
            withdrawal.getRejectReason(),
            withdrawal.getCreatedAt(),
            withdrawal.getProcessedAt()
        );
    }

    private static String requireLength(@Nullable String value, String fieldName) {
        var trimmed = value == null ? "" : value.trim();
        if (trimmed.length() < 5 || trimmed.length() > 500) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                fieldName + " must be between 5 and 500 characters"
            );
        }
        return trimmed;
    }

    private record ResolvedBank(
        String bankBin,
        @Nullable String bankCode,
        String bankName,
        String bankAccount,
        String bankHolder
    ) {
    }

    private static String formatVnd(long amount) {
        return String.format(Locale.ROOT, "%,d", amount).replace(',', '.') + " VND";
    }
}
