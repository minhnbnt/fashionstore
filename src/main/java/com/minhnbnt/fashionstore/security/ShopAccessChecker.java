package com.minhnbnt.fashionstore.security;

import com.minhnbnt.fashionstore.features.shop.ShopCurrentStatusRepository;
import com.minhnbnt.fashionstore.features.shop.ShopMemberRepository;
import com.minhnbnt.fashionstore.features.shop.ShopRepository;
import com.minhnbnt.fashionstore.model.MemberRole;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.model.ShopStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Kiểm tra quyền truy cập seller. Luật authz một nguồn sự thật (design seller-staff-management
 * 2026-10-24 §3.2 + seller-staff-multi-shop-and-rbac-fixes 2026-10-25 §2.1.4):
 * <ul>
 *   <li><strong>Capability</strong> — "được làm việc X": {@link #requireShopPermission} dựa trên
 *       {@code shop_role.permissions}. OWNER được mọi quyền, STAFF fail closed.</li>
 *   <li><strong>Structural</strong> — "việc của chủ shop, không cấp cho nhân viên": {@link #requireShopRole}
 *       với {@code OWNER} (quản trị nhân sự, vai trò, KYC, audit log).</li>
 *   <li><strong>Membership</strong> — "member ACTIVE của shop": {@link #requireShopMember} cho việc mọi
 *       thành viên xem được (my-permissions, danh sách vai trò/members, trang trí).</li>
 * </ul>
 * Không dùng {@code requireShopRole(OWNER, STAFF)} làm cổng capability — cổng coarse chỉ xét
 * cột {@code shop_member.role} nên cho mọi STAFF qua bất kể vai trò được gán.
 */
@Component
@RequiredArgsConstructor
public class ShopAccessChecker {

    private static final String ACTIVE_STATUS = "ACTIVE";

    private final ShopMemberRepository members;

    private final ShopRepository shops;

    private final ShopCurrentStatusRepository currentStatuses;

    public void requireShopRole(UUID userId, UUID shopId, MemberRole... roles) {

        var actual = members.findRole(shopId, userId).orElse(null);
        if (actual == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this shop");
        }

        for (var role : roles) {
            if (actual == role) {
                return;
            }
        }

        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient shop role");
    }

    /**
     * Membership check: user phải là member ACTIVE của shop. Dùng cho việc mọi thành viên
     * xem được (metadata của chính mình), không phải kiểm quyền.
     */
    public void requireShopMember(UUID userId, UUID shopId) {
        var member = members.findRole(shopId, userId).orElse(null);
        if (member == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this shop");
        }
    }

    public void requireApprovedShopRole(UUID userId, UUID shopId, MemberRole... roles) {
        requireShopApproved(shopId);

        requireShopRole(userId, shopId, roles);
    }

    public Set<ShopPermission> permissionsOf(UUID userId, UUID shopId) {
        var memberAccess = members.findAccess(shopId, userId).orElse(null);
        if (memberAccess == null) {
            return EnumSet.noneOf(ShopPermission.class);
        }

        if (!ACTIVE_STATUS.equals(memberAccess.status())) {
            return EnumSet.noneOf(ShopPermission.class);
        }

        if (memberAccess.role() == MemberRole.OWNER) {
            return EnumSet.allOf(ShopPermission.class);
        }

        var granted = EnumSet.noneOf(ShopPermission.class);
        for (var raw : memberAccess.permissions()) {
            ShopPermission.parse(raw).ifPresent(granted::add);
        }

        return granted;
    }

    public boolean isOwner(UUID userId, UUID shopId) {
        var memberAccess = members.findAccess(shopId, userId).orElse(null);
        if (memberAccess == null) {
            return false;
        }

        if (!ACTIVE_STATUS.equals(memberAccess.status())) {
            return false;
        }

        return memberAccess.role() == MemberRole.OWNER;
    }

    public void requireShopPermission(UUID userId, UUID shopId, ShopPermission... required) {
        var granted = permissionsOf(userId, shopId);
        if (granted.isEmpty()) {
            denyEmptyPermissions(userId, shopId);
        }

        for (var permission : required) {
            if (granted.contains(permission)) {
                return;
            }
        }

        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient shop permission");
    }

    /**
     * Member ACTIVE nhưng role không cấp quyền nào → thiếu quyền; người không phải member
     * (hoặc đã bị vô hiệu hoá) → không phải member. Hai message khác nhau vì hai nguyên nhân.
     */
    private void denyEmptyPermissions(UUID userId, UUID shopId) {
        if (members.findRole(shopId, userId).isPresent()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient shop permission");
        }

        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this shop");
    }

    public void requireApprovedShopPermission(UUID userId, UUID shopId, ShopPermission... required) {
        requireShopApproved(shopId);

        requireShopPermission(userId, shopId, required);
    }

    public void requireShopApproved(UUID shopId) {
        var shop = shops.findById(shopId).orElse(null);
        if (shop == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found");
        }
        var current = currentStatuses.findCurrent(shopId).orElse(null);
        if (current == null || current.status() != ShopStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Shop is not approved for selling");
        }
    }
}
