package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.features.shop.service.ShopDecorationService;
import com.minhnbnt.fashionstore.features.shop.service.ShopService;
import com.minhnbnt.fashionstore.features.shop.service.ShopStaffService;
import com.minhnbnt.fashionstore.features.shop.repository.ShopMemberRepository;
import com.minhnbnt.fashionstore.features.shop.repository.ShopRoleRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.shop.UpdateShopRequest;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.model.ShopMember;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.model.ShopRole;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Ghim luật authz một nguồn sự thật theo design đã chốt:
 * seller-staff-management 2026-10-24 §3.2 (permissions là mô hình enforce, OWNER bypass,
 * STAFF role_id null fail closed) và seller-staff-multi-shop-and-rbac-fixes 2026-10-25 §2.1.4
 * (thu hồi các check coarse OWNER/STAFF còn sót).
 *
 * <p>Ba loại check hợp lệ:
 * <ul>
 *   <li>capability — {@code requireShopPermission} dựa trên {@code shop_role.permissions};</li>
 *   <li>structural — {@code requireShopRole(OWNER)} cho việc của chủ shop (quản trị nhân sự, KYC);</li>
 *   <li>membership — {@code requireShopMember} cho việc mọi member ACTIVE xem được (my-permissions,
 *       roles, members, decoration).</li>
 * </ul>
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RbacPermissionsEnforceTest {

    @Autowired
    private UploadRepository uploads;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ShopService shops;

    @Autowired
    private ShopStaffService staff;

    @Autowired
    private ShopDecorationService decoration;

    @Autowired
    private UserService users;

    @Autowired
    private ShopMemberRepository members;

    @Autowired
    private ShopRoleRepository roles;

    private UUID mirroredUser() {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest("rbac-" + id + "@t.local", "Rbac User"));
        return id;
    }

    private UUID approvedShop(UUID ownerId, String slug) {
        var adminId = mirroredUser();
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        return shop.id();
    }

    private void grant(UUID staffId, UUID ownerId, UUID shopId, ShopPermission... granted) {
        var permissions = Arrays.stream(granted).map(Enum::name).toArray(String[]::new);
        var role = ShopRole.create(shopId, "Staff " + UUID.randomUUID(), permissions, false);
        roles.save(role);
        members.add(ShopMember.staff(shopId, staffId, role.getId(), ownerId));
    }

    private UUID staffWith(UUID ownerId, UUID shopId, ShopPermission... granted) {
        var staffId = mirroredUser();
        grant(staffId, ownerId, shopId, granted);

        return staffId;
    }

    private static void assertPermissionDenied(ResponseStatusException e) {
        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(e.getReason()).isEqualTo("Insufficient shop permission");
    }

    private UpdateShopRequest renameRequest() {
        return new UpdateShopRequest("Ten moi " + UUID.randomUUID(), null, null, null);
    }

    // --- capability: cập nhật chi tiết shop (tên/mô tả/logo/banner) qua SHOP_WRITE ---

    @Test
    void staffWithShopWriteCanUpdateShopDetails() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-shopwrite-allow-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId, ShopPermission.SHOP_WRITE);
        var request = renameRequest();

        var updated = shops.update(staffId, shopId, request);

        assertThat(updated.name()).isEqualTo(request.name());
    }

    @Test
    void staffWithoutShopWriteCannotUpdateShopDetails() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-shopwrite-deny-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId, ShopPermission.ORDER_READ);

        assertThatThrownBy(() -> shops.update(staffId, shopId, renameRequest()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertPermissionDenied((ResponseStatusException) e));
    }

    @Test
    void staffWithEmptyRoleCannotUpdateShopDetails() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-shopwrite-empty-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId);

        assertThatThrownBy(() -> shops.update(staffId, shopId, renameRequest()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertPermissionDenied((ResponseStatusException) e));
    }

    @Test
    void ownerCanUpdateShopDetails() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-shopwrite-owner-" + UUID.randomUUID());
        var request = renameRequest();

        var updated = shops.update(ownerId, shopId, request);

        assertThat(updated.name()).isEqualTo(request.name());
    }

    // --- migration: role hệ thống "Quản lý (Manager)" phải cấp SHOP_WRITE ---

    @Test
    void managerSystemRoleGrantsShopWrite() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-manager-role-" + UUID.randomUUID());
        staff.listRoles(ownerId, shopId);

        var permissions = jdbc.sql(
                "SELECT permissions FROM shop.shop_role WHERE shop_id = :shop AND is_system = TRUE AND name = 'Quản lý (Manager)'"
            )
            .param("shop", shopId)
            .query((rs, rowNum) -> (String[]) rs.getArray("permissions").getArray())
            .single();

        assertThat(permissions).contains("SHOP_WRITE");
    }

    // --- membership: mọi member ACTIVE xem được metadata của mình ---

    @Test
    void anyActiveStaffCanViewOwnPermissions() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-member-perm-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId, ShopPermission.ORDER_READ);

        var response = staff.myPermissions(staffId, shopId);

        assertThat(response.isOwner()).isFalse();
        assertThat(response.permissions()).containsExactly("ORDER_READ");
    }

    @Test
    void anyActiveStaffCanListRolesAndMembers() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-member-list-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId, ShopPermission.ORDER_READ);

        assertThat(staff.listRoles(staffId, shopId)).isNotEmpty();
        assertThat(staff.listMembers(staffId, shopId)).hasSize(2);
    }

    @Test
    void anyActiveStaffCanViewSellerDecoration() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-member-deco-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId, ShopPermission.ORDER_READ);

        assertThat(decoration.getSellerDecoration(staffId, shopId)).isNotNull();
    }

    @Test
    void deactivatedStaffCannotViewOwnPermissions() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-member-deactivated-" + UUID.randomUUID());
        var staffId = staffWith(ownerId, shopId, ShopPermission.ORDER_READ);
        jdbc.sql("UPDATE shop.shop_member SET status = 'DEACTIVATED' WHERE shop_id = :shop AND user_id = :member")
            .param("shop", shopId)
            .param("member", staffId)
            .update();

        assertThatThrownBy(() -> staff.myPermissions(staffId, shopId))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void nonMemberCannotListRoles() {
        var ownerId = mirroredUser();
        var shopId = approvedShop(ownerId, "rbac-member-outsider-" + UUID.randomUUID());
        var outsiderId = mirroredUser();

        assertThatThrownBy(() -> staff.listRoles(outsiderId, shopId))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> {
                var rse = (ResponseStatusException) e;
                assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(rse.getReason()).isEqualTo("Not a member of this shop");
            });
    }
}
