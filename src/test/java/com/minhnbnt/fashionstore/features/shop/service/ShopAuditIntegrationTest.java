package com.minhnbnt.fashionstore.features.shop.service;

import com.minhnbnt.fashionstore.features.shop.repository.ShopMemberRepository;
import com.minhnbnt.fashionstore.features.shop.repository.ShopRoleRepository;
import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.catalog.CreateProductRequest;
import com.minhnbnt.fashionstore.dto.catalog.CreateVariantRequest;
import com.minhnbnt.fashionstore.dto.catalog.ImageItemRequest;
import com.minhnbnt.fashionstore.dto.catalog.UpdateProductRequest;
import com.minhnbnt.fashionstore.dto.identity.CreateUserRequest;
import com.minhnbnt.fashionstore.dto.order.CancelOrderRequest;
import com.minhnbnt.fashionstore.dto.order.CreateWithdrawalRequest;
import com.minhnbnt.fashionstore.dto.shop.ChangeMemberRoleRequest;
import com.minhnbnt.fashionstore.dto.shop.CreateShopRoleRequest;
import com.minhnbnt.fashionstore.dto.shop.InviteStaffRequest;
import com.minhnbnt.fashionstore.features.catalog.CatalogService;
import com.minhnbnt.fashionstore.features.catalog.repository.CategoryRepository;
import com.minhnbnt.fashionstore.features.identity.UserService;
import com.minhnbnt.fashionstore.features.order.OrderService;
import com.minhnbnt.fashionstore.features.order.RevenueService;
import com.minhnbnt.fashionstore.features.order.repository.OrderRepository;
import com.minhnbnt.fashionstore.features.order.repository.SellerSettlementRepository;
import com.minhnbnt.fashionstore.model.Category;
import com.minhnbnt.fashionstore.model.Order;
import com.minhnbnt.fashionstore.model.SellerSettlement;
import com.minhnbnt.fashionstore.model.ShopMember;
import com.minhnbnt.fashionstore.model.ShopRole;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.Upload;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Ghim nhật ký hoạt động dùng chung: thao tác nghiệp vụ của shop được ghi kèm actor,
 * lọc theo action và trả email/tên thật từ user_profile.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ShopAuditIntegrationTest {

    @Autowired

    private UploadRepository uploads;


    @Autowired
    private CatalogService catalog;

    @Autowired
    private OrderService orders;

    @Autowired
    private RevenueService revenue;

    @Autowired
    private ShopStaffService staff;

    @Autowired
    private ShopService shops;

    @Autowired
    private UserService users;

    @Autowired
    private ShopMemberRepository members;

    @Autowired
    private ShopRoleRepository roles;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private SellerSettlementRepository settlements;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ShopAuditService audit;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void auditFailureDoesNotAbortBusinessTransaction() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-savepoint");
        var unknownActor = UUID.randomUUID();
        var category = Category.seed("Audit Savepoint", "audit-savepoint-" + UUID.randomUUID(), 0);

        transactions.executeWithoutResult(status -> {
            audit.record(shopId, unknownActor, "PRODUCT_CREATE", "PRODUCT", null, null);
            categories.save(category);
        });

        assertThat(categories.findById(category.getId())).isPresent();
    }

    @Test
    void staffCannotListAuditLogs() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-forbidden");
        var staffId = staffWith(ownerId, shopId, "ORDER_READ");

        assertThatThrownBy(() -> staff.listAuditLogs(staffId, shopId, null, 0, 50))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void auditPageSizeIsClamped() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-clamp");
        catalog.createProduct(ownerId, shopId, productRequest("audit-clamp"));

        assertThat(staff.listAuditLogs(ownerId, shopId, null, 0, 0).size()).isEqualTo(1);
        assertThat(staff.listAuditLogs(ownerId, shopId, null, 0, 500).size()).isEqualTo(100);
    }

    @Test
    void productCreateIsRecorded() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-product");

        var product = catalog.createProduct(ownerId, shopId, productRequest("audit-product"));

        var page = staff.listAuditLogs(ownerId, shopId, null, 0, 50);
        var row = page.items().stream()
            .filter(item -> "PRODUCT_CREATE".equals(item.action()))
            .findFirst()
            .orElseThrow();

        assertThat(row.actorId()).isEqualTo(ownerId);
        assertThat(row.actorEmail()).isEqualTo(users.getById(ownerId).email());
        assertThat(row.targetType()).isEqualTo("PRODUCT");
        assertThat(row.targetId()).isEqualTo(product.id());
        assertThat(row.detail())
            .contains("Tạo sản phẩm:")
            .contains("Áo Thun audit-product")
            .contains("phân loại");
    }

    @Test
    void productUpdateAndStatusAreRecordedWithDetails() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-prod-upd");
        var product = catalog.createProduct(ownerId, shopId, productRequest("audit-prod-upd"));

        catalog.updateProduct(ownerId, shopId, product.id(), new UpdateProductRequest(
            "Áo Thun Cập Nhật",
            "Mô tả mới",
            null,
            null,
            null,
            null,
            null, null, null, null, null, null, null, null, null, null, null
        ));

        catalog.toggleProductStatus(ownerId, shopId, product.id());

        var page = staff.listAuditLogs(ownerId, shopId, null, 0, 50);

        var updateRow = page.items().stream()
            .filter(item -> "PRODUCT_UPDATE".equals(item.action()))
            .findFirst()
            .orElseThrow();
        assertThat(updateRow.detail())
            .contains("Cập nhật sản phẩm:")
            .contains("Đổi tên:");

        var statusRow = page.items().stream()
            .filter(item -> "PRODUCT_STATUS".equals(item.action()))
            .findFirst()
            .orElseThrow();
        assertThat(statusRow.detail())
            .contains("Đổi trạng thái sản phẩm")
            .contains("[ACTIVE] -> [HIDDEN]");
    }

    @Test
    void orderConfirmIsRecorded() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-order");
        var staffId = staffWith(ownerId, shopId, "ORDER_PROCESS");
        var orderId = pendingOrder(shopId, user("buyer", "Buyer"));

        orders.confirm(staffId, orderId);

        var page = staff.listAuditLogs(ownerId, shopId, "ORDER_CONFIRM", 0, 50);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().actorId()).isEqualTo(staffId);
        assertThat(page.items().getFirst().targetType()).isEqualTo("ORDER");
        assertThat(page.items().getFirst().targetId()).isEqualTo(orderId);
    }

    @Test
    void withdrawalIsRecorded() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-withdrawal");
        var orderId = pendingOrder(shopId, user("buyer", "Buyer"));
        var settlement = SellerSettlement.create(shopId, orderId, 200000L, 0L);
        settlement.release();
        settlements.save(settlement);

        revenue.createWithdrawal(
            ownerId,
            new CreateWithdrawalRequest(shopId, 100000L, "Vietcombank", "0123456789", "NGUYEN VAN A")
        );

        var page = staff.listAuditLogs(ownerId, shopId, "WITHDRAWAL_CREATE", 0, 50);
        var row = page.items().getFirst();

        assertThat(page.items()).hasSize(1);
        assertThat(row.targetType()).isEqualTo("WITHDRAWAL");
        assertThat(row.detail()).contains("100000");
    }

    @Test
    void auditPageFiltersByAction() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-filter");
        catalog.createProduct(ownerId, shopId, productRequest("audit-filter-a"));
        catalog.createProduct(ownerId, shopId, productRequest("audit-filter-b"));
        var orderId = pendingOrder(shopId, user("buyer", "Buyer"));
        orders.confirm(ownerId, orderId);

        var page = staff.listAuditLogs(ownerId, shopId, "PRODUCT_CREATE", 0, 1);

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items()).allMatch(item -> "PRODUCT_CREATE".equals(item.action()));
    }

    @Test
    void auditReturnsActorEmailAndName() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-actor");
        catalog.createProduct(ownerId, shopId, productRequest("audit-actor"));

        var page = staff.listAuditLogs(ownerId, shopId, null, 0, 50);
        var row = page.items().getFirst();

        assertThat(row.actorId()).isEqualTo(ownerId);
        assertThat(row.actorEmail()).isEqualTo(users.getById(ownerId).email());
        assertThat(row.actorName()).isEqualTo("Audit Owner");
    }

    private UUID user(String prefix, String displayName) {
        var id = UUID.randomUUID();
        users.upsert(id, new CreateUserRequest(prefix + "-" + id + "@t.local", displayName));
        return id;
    }

    private UUID approvedShop(UUID ownerId, String slug) {
        var adminId = user("admin", "Admin");
        var shop = shops.register(ownerId, ShopTestFixtures.createRequest(uploads, "Shop " + slug, slug));
        shops.approve(adminId, shop.id());
        return shop.id();
    }

    private UUID staffWith(UUID ownerId, UUID shopId, String permission) {
        var staffId = user("staff", "Staff");
        var role = ShopRole.create(shopId, "Audit " + UUID.randomUUID(), new String[]{permission}, false);
        roles.save(role);
        members.add(ShopMember.staff(shopId, staffId, role.getId(), ownerId));
        return staffId;
    }

    private UUID pendingOrder(UUID shopId, UUID buyerId) {
        var order = Order.create(
            "ORD-AUDIT-" + UUID.randomUUID(),
            shopId,
            buyerId,
            100000L,
            0L,
            "An",
            "0901",
            "Ha Noi"
        );

        return orderRepository.save(order).getId();
    }

    private UUID testCategory() {
        return categories.findAllByOrderBySortOrderAsc().stream()
            .findFirst()
            .map(Category::getId)
            .orElseGet(() -> categories.save(Category.seed("Áo Nam", "ao-nam", 0)).getId());
    }

    private CreateProductRequest productRequest(String slug) {
        var imageIds = new ArrayList<UUID>();
        for (int i = 1; i <= 3; i++) {
            var key = "img" + i + "-" + UUID.randomUUID().toString().substring(0, 8) + ".webp";
            imageIds.add(uploads.save(Upload.create(key, "image/webp")).getId());
        }
        return new CreateProductRequest(
            "Áo Thun " + slug,
            slug,
            "Mô tả chi tiết " + slug,
            testCategory(),
            List.of(new CreateVariantRequest("SKU-" + slug, "M", "Den", 100000L, null, 10, true)),
            List.of(
                new ImageItemRequest(imageIds.get(0), null, 0),
                new ImageItemRequest(imageIds.get(1), null, 1),
                new ImageItemRequest(imageIds.get(2), null, 2)
            ),
            null, null, null, null, null, null, null, null, null, null, null, "ACTIVE"
        );
    }

    @Test
    void auditInviteStaffRecordsDetailedContext() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-invite");
        var inviteeId = user("invitee", "Invitee User");
        var inviteeEmail = users.getById(inviteeId).email();
        var role = roles.save(ShopRole.create(shopId, "Ke toan", new String[]{"REVENUE_READ"}, false));

        staff.inviteStaff(ownerId, shopId, new InviteStaffRequest(inviteeEmail, role.getId()));

        var page = staff.listAuditLogs(ownerId, shopId, "INVITE_STAFF", 0, 10);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().detail()).isEqualTo("Mời " + inviteeEmail + " vào vai trò Ke toan");
    }

    @Test
    void auditChangeMemberRoleRecordsStaffEmailAndNewRole() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-change-role");
        var staffId = staffWith(ownerId, shopId, "PRODUCT_WRITE");
        var staffEmail = users.getById(staffId).email();
        var newRole = roles.save(ShopRole.create(shopId, "Truong kho", new String[]{"ORDER_READ"}, false));

        staff.changeMemberRole(ownerId, shopId, staffId, new ChangeMemberRoleRequest(newRole.getId()));

        var page = staff.listAuditLogs(ownerId, shopId, "CHANGE_MEMBER_ROLE", 0, 10);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().detail())
            .contains("Đổi vai trò của " + staffEmail)
            .contains("-> Vai trò mới: [Truong kho]");
    }

    @Test
    void auditDeactivateMemberRecordsStaffEmail() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-deactivate");
        var staffId = staffWith(ownerId, shopId, "PRODUCT_WRITE");
        var staffEmail = users.getById(staffId).email();

        staff.updateMemberStatus(ownerId, shopId, staffId, "DEACTIVATED");

        var page = staff.listAuditLogs(ownerId, shopId, "DEACTIVATE_MEMBER", 0, 10);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().detail()).isEqualTo("Vô hiệu hóa thành viên " + staffEmail);
    }

    @Test
    void roleUpdateAndOrderCancelRecordDetailedChanges() {
        var ownerId = user("owner", "Audit Owner");
        var shopId = approvedShop(ownerId, "audit-role-order");

        var createdRole = staff.createRole(ownerId, shopId, new CreateShopRoleRequest(
            "Quan ly kho",
            List.of("ORDER_READ", "PRODUCT_READ")
        ));

        staff.updateRole(ownerId, shopId, createdRole.id(), new CreateShopRoleRequest(
            "Truong phong kho",
            List.of("ORDER_READ", "INVENTORY_WRITE")
        ));

        var buyerId = user("buyer", "Buyer User");
        var orderId = pendingOrder(shopId, buyerId);
        orders.sellerCancel(ownerId, orderId, new CancelOrderRequest("Hết hàng", "Kho tạm hết size"));

        var page = staff.listAuditLogs(ownerId, shopId, null, 0, 50);

        var roleCreateRow = page.items().stream()
            .filter(item -> "CREATE_ROLE".equals(item.action()))
            .findFirst()
            .orElseThrow();
        assertThat(roleCreateRow.detail())
            .contains("Quan ly kho")
            .contains("ORDER_READ");

        var roleUpdateRow = page.items().stream()
            .filter(item -> "UPDATE_ROLE".equals(item.action()))
            .findFirst()
            .orElseThrow();
        assertThat(roleUpdateRow.detail())
            .contains("Truong phong kho")
            .contains("+INVENTORY_WRITE")
            .contains("-PRODUCT_READ");

        var cancelRow = page.items().stream()
            .filter(item -> "ORDER_CANCEL".equals(item.action()))
            .findFirst()
            .orElseThrow();
        assertThat(cancelRow.detail())
            .contains("Hết hàng")
            .contains("Kho tạm hết size");
    }
}

