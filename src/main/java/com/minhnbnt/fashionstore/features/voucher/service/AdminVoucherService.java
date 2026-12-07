package com.minhnbnt.fashionstore.features.voucher.service;

import com.minhnbnt.fashionstore.dto.common.PageResponse;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherResponse;
import com.minhnbnt.fashionstore.dto.voucher.AdminVoucherStatsResponse;
import com.minhnbnt.fashionstore.dto.voucher.AppliedVoucher;
import com.minhnbnt.fashionstore.dto.voucher.CreateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.PublicAdminVoucherResponse;
import com.minhnbnt.fashionstore.dto.voucher.UpdateAdminVoucherRequest;
import com.minhnbnt.fashionstore.dto.voucher.VoucherQuoteResult;
import com.minhnbnt.fashionstore.features.settings.ConfigAuditService;
import com.minhnbnt.fashionstore.features.voucher.repository.AdminVoucherRepository;
import com.minhnbnt.fashionstore.model.AdminVoucher;
import com.minhnbnt.fashionstore.model.ConfigAuditEntity;
import com.minhnbnt.fashionstore.model.VoucherStatus;
import com.minhnbnt.fashionstore.model.VoucherVisibility;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminVoucherService {

    private static final String CODE_EXISTS = "Voucher code already exists";

    private static final String NOT_FOUND = "Voucher not found";

    private final AdminVoucherRepository vouchers;

    private final ConfigAuditService audit;

    private final Clock clock;

    @Transactional(readOnly = true)
    public PageResponse<AdminVoucherResponse> list(
        @Nullable String status,
        @Nullable String q,
        int page,
        int size
    ) {
        var now = clock.instant();
        var filtered = new ArrayList<AdminVoucherResponse>();
        for (var voucher : vouchers.findAllOrderByCreatedAtDesc()) {
            var response = toResponse(voucher, now);
            if (!matchesStatusFilter(response.status(), status)) {
                continue;
            }
            if (!matchesSearchQuery(response, q)) {
                continue;
            }
            filtered.add(response);
        }

        var pageSize = Math.clamp(size, 1, 100);
        var pageIndex = Math.max(page, 0);
        var offset = (long) pageIndex * pageSize;
        var items = filtered.stream()
            .skip(offset)
            .limit(pageSize)
            .toList();

        return new PageResponse<>(items, filtered.size(), pageIndex, pageSize);
    }

    @Transactional(readOnly = true)
    public AdminVoucherStatsResponse stats() {
        var now = clock.instant();
        long total = 0;
        long ongoing = 0;
        long upcoming = 0;
        long paused = 0;
        long depleted = 0;
        long expired = 0;
        long totalUsed = 0;
        for (var voucher : vouchers.findAllOrderByCreatedAtDesc()) {
            total++;
            totalUsed += voucher.getUsedCount();
            var status = voucher.statusAt(now);
            if (status == VoucherStatus.ONGOING) {
                ongoing++;
            }
            if (status == VoucherStatus.UPCOMING) {
                upcoming++;
            }
            if (status == VoucherStatus.PAUSED) {
                paused++;
            }
            if (status == VoucherStatus.DEPLETED) {
                depleted++;
            }
            if (status == VoucherStatus.EXPIRED) {
                expired++;
            }
        }
        return new AdminVoucherStatsResponse(total, ongoing, upcoming, paused, depleted, expired, totalUsed);
    }

    @Transactional(readOnly = true)
    public AdminVoucherResponse get(@NonNull UUID id) {
        var voucher = vouchers.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
        return toResponse(voucher, clock.instant());
    }

    @Transactional
    public AdminVoucherResponse create(@NonNull UUID adminId, @NonNull CreateAdminVoucherRequest request) {
        var description = "";
        if (request.description() != null) {
            description = request.description();
        }
        var active = true;
        if (request.active() != null) {
            active = request.active();
        }
        var now = clock.instant();

        var voucher = AdminVoucher.create(
            request.code(),
            request.name(),
            description,
            request.discountType(),
            request.discountValue(),
            request.maxDiscountAmount(),
            request.minOrderSubtotal(),
            request.visibility(),
            request.usageLimit(),
            request.startsAt(),
            request.endsAt(),
            active,
            adminId,
            now
        );

        if (vouchers.findByCode(voucher.getCode()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, CODE_EXISTS);
        }
        try {
            vouchers.save(voucher);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, CODE_EXISTS);
        }

        var response = toResponse(voucher, now);
        audit.record(ConfigAuditEntity.VOUCHER, voucher.getCode(), "ADMIN_VOUCHER_CREATE", null, response, adminId);
        return response;
    }

    @Transactional
    public AdminVoucherResponse update(
        @NonNull UUID adminId,
        @NonNull UUID id,
        @NonNull UpdateAdminVoucherRequest request
    ) {
        var voucher = requireLocked(id);
        var now = clock.instant();
        var before = toResponse(voucher, now);

        var description = "";
        if (request.description() != null) {
            description = request.description();
        }
        var active = voucher.isActive();
        if (request.active() != null) {
            active = request.active();
        }

        voucher.update(
            request.code(),
            request.name(),
            description,
            request.discountType(),
            request.discountValue(),
            request.maxDiscountAmount(),
            request.minOrderSubtotal(),
            request.visibility(),
            request.usageLimit(),
            request.startsAt(),
            request.endsAt(),
            active,
            now
        );

        var existingWithCode = vouchers.findByCode(voucher.getCode()).orElse(null);
        if (existingWithCode != null && !existingWithCode.getId().equals(voucher.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, CODE_EXISTS);
        }
        try {
            vouchers.save(voucher);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, CODE_EXISTS);
        }

        var response = toResponse(voucher, now);
        audit.record(ConfigAuditEntity.VOUCHER, voucher.getCode(), "ADMIN_VOUCHER_UPDATE", before, response, adminId);
        return response;
    }

    @Transactional
    public AdminVoucherResponse toggleActive(@NonNull UUID adminId, @NonNull UUID id, boolean active) {
        var voucher = requireLocked(id);
        var now = clock.instant();
        var before = toResponse(voucher, now);

        voucher.setActive(active, now);
        vouchers.save(voucher);

        var response = toResponse(voucher, now);
        audit.record(ConfigAuditEntity.VOUCHER, voucher.getCode(), "ADMIN_VOUCHER_STATUS", before, response, adminId);
        return response;
    }

    @Transactional
    public void delete(@NonNull UUID adminId, @NonNull UUID id) {
        var voucher = requireLocked(id);

        if (voucher.getUsedCount() > 0) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Cannot delete a voucher that has already been used; deactivate it instead"
            );
        }

        var before = toResponse(voucher, clock.instant());
        vouchers.deleteById(voucher.getId());
        audit.record(ConfigAuditEntity.VOUCHER, voucher.getCode(), "ADMIN_VOUCHER_DELETE", before, null, adminId);
    }

    @Transactional(readOnly = true)
    public List<PublicAdminVoucherResponse> listPublic() {
        var now = clock.instant();

        var visible = new ArrayList<AdminVoucher>();
        for (var voucher : vouchers.findAllOrderByCreatedAtDesc()) {
            if (voucher.getVisibility() != VoucherVisibility.PUBLIC) {
                continue;
            }
            var status = voucher.statusAt(now);
            if (status == VoucherStatus.ONGOING || status == VoucherStatus.UPCOMING) {
                visible.add(voucher);
            }
        }

        visible.sort(
            Comparator.comparingInt((AdminVoucher v) -> publicStatusRank(v.statusAt(now)))
                .thenComparing(Comparator.comparingLong(AdminVoucher::getDiscountValue).reversed())
                .thenComparing(Comparator.comparing(AdminVoucher::getCreatedAt).reversed())
        );

        var responses = new ArrayList<PublicAdminVoucherResponse>(visible.size());
        for (var voucher : visible) {
            responses.add(new PublicAdminVoucherResponse(
                voucher.getId(),
                voucher.getCode(),
                voucher.getName(),
                voucher.getDescription(),
                voucher.getDiscountType(),
                voucher.getDiscountValue(),
                voucher.getMaxDiscountAmount(),
                voucher.getMinOrderSubtotal(),
                voucher.getUsageLimit(),
                voucher.getUsedCount(),
                voucher.getStartsAt(),
                voucher.getEndsAt(),
                voucher.statusAt(now)
            ));
        }
        return responses;
    }

    public static String normalizeCode(String raw) {
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    @Transactional
    public void lockByCodes(Collection<? extends @Nullable String> rawCodes) {
        var codes = new TreeSet<String>();
        for (var raw : rawCodes) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            var code = normalizeCode(raw);
            if (code.isEmpty()) {
                continue;
            }
            codes.add(code);
        }
        vouchers.lockByCodes(codes);
    }

    @Transactional(readOnly = true)
    public VoucherQuoteResult quoteForPreview(
        String rawCode,
        long cartSubtotal,
        long orderBase,
        int claimedEarlierInCart
    ) {
        var code = normalizeCode(rawCode);
        var voucher = vouchers.findByCode(code).orElse(null);
        if (voucher == null) {
            return new VoucherQuoteResult(null, code, 0L, "Mã giảm giá sàn không tồn tại");
        }

        var status = voucher.statusAt(clock.instant());
        if (status == VoucherStatus.PAUSED) {
            return rejected(voucher, "Mã giảm giá sàn đang tạm dừng");
        }
        if (status == VoucherStatus.EXPIRED) {
            return rejected(voucher, "Mã giảm giá sàn đã hết hạn");
        }
        if (status == VoucherStatus.DEPLETED) {
            return rejected(voucher, "Mã giảm giá sàn đã hết lượt sử dụng");
        }
        if (status == VoucherStatus.UPCOMING) {
            return rejected(voucher, "Mã giảm giá sàn chưa đến thời gian áp dụng");
        }
        if (!voucher.hasRemainingUses(claimedEarlierInCart)) {
            return rejected(voucher, "Mã giảm giá sàn không còn đủ lượt cho đơn này");
        }
        if (cartSubtotal < voucher.getMinOrderSubtotal()) {
            return rejected(voucher, "Tổng tiền hàng chưa đạt giá trị tối thiểu để dùng mã sàn");
        }

        var discount = voucher.calculateDiscount(Math.max(0L, orderBase));
        return new VoucherQuoteResult(voucher.getId(), voucher.getCode(), discount, null);
    }

    @Transactional
    public AppliedVoucher redeemForOrder(String rawCode, long cartSubtotal, long orderBase) {
        var code = normalizeCode(rawCode);
        var voucher = vouchers.findLockedByCode(code)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Platform voucher code not found"));

        var now = clock.instant();
        var status = voucher.statusAt(now);
        if (status == VoucherStatus.PAUSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Platform voucher is currently paused");
        }
        if (status == VoucherStatus.EXPIRED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Platform voucher has expired");
        }
        if (status == VoucherStatus.DEPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Platform voucher usage limit has been reached");
        }
        if (status == VoucherStatus.UPCOMING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Platform voucher is not active yet");
        }
        if (cartSubtotal < voucher.getMinOrderSubtotal()) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Order subtotal does not meet platform voucher minimum requirement"
            );
        }

        var discount = voucher.calculateDiscount(Math.max(0L, orderBase));
        voucher.incrementUsedCount(now);
        vouchers.save(voucher);
        return new AppliedVoucher(voucher.getId(), voucher.getCode(), discount);
    }

    @Transactional
    public void releaseUsage(@Nullable UUID voucherId) {
        if (voucherId == null) {
            return;
        }
        vouchers.decrementUsedCount(voucherId, clock.instant());
    }

    private static VoucherQuoteResult rejected(AdminVoucher voucher, String error) {
        return new VoucherQuoteResult(voucher.getId(), voucher.getCode(), 0L, error);
    }

    private AdminVoucher requireLocked(UUID id) {
        return vouchers.findLockedById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
    }

    private static AdminVoucherResponse toResponse(AdminVoucher voucher, Instant now) {
        return new AdminVoucherResponse(
            voucher.getId(),
            voucher.getCode(),
            voucher.getName(),
            voucher.getDescription(),
            voucher.getDiscountType(),
            voucher.getDiscountValue(),
            voucher.getMaxDiscountAmount(),
            voucher.getMinOrderSubtotal(),
            voucher.getVisibility(),
            voucher.getUsageLimit(),
            voucher.getUsedCount(),
            voucher.getStartsAt(),
            voucher.getEndsAt(),
            voucher.isActive(),
            voucher.statusAt(now),
            voucher.getCreatedAt(),
            voucher.getUpdatedAt()
        );
    }

    private static boolean matchesStatusFilter(VoucherStatus actual, @Nullable String filter) {
        if (filter == null || filter.isBlank() || "ALL".equalsIgnoreCase(filter.trim())) {
            return true;
        }
        return actual.name().equalsIgnoreCase(filter.trim());
    }

    private static boolean matchesSearchQuery(AdminVoucherResponse voucher, @Nullable String q) {
        if (q == null || q.isBlank()) {
            return true;
        }
        var needle = q.trim().toLowerCase(Locale.ROOT);
        if (voucher.code().toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        return voucher.name().toLowerCase(Locale.ROOT).contains(needle);
    }

    private static int publicStatusRank(VoucherStatus status) {
        if (status == VoucherStatus.ONGOING) {
            return 0;
        }
        return 1;
    }
}
