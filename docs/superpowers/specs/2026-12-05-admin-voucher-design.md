# Thiết kế Voucher toàn sàn do Admin tạo (Platform Voucher)

## 1. Mục đích & Động lực

Sàn đã có Shop Voucher (`V50__shop_vouchers.sql`, `features/voucher/`) do từng gian hàng phát hành và tài trợ. Thiết kế này bổ sung **mã giảm giá toàn sàn do Admin tạo và quản lý**, cho phép người mua dùng đồng thời voucher sàn và voucher shop trong cùng một lần đặt hàng, kèm màn hình quản trị để Admin thao tác mà không cần gọi API tay.

## 2. Quyết định đã chốt với người dùng

1. **Phạm vi:** voucher admin áp dụng cho **mọi sản phẩm**. Không có phạm vi theo category, shop hay sản phẩm chỉ định.
2. **Cách áp dụng:** voucher admin áp **cho từng đơn shop** do checkout tạo ra. Không có thực thể "checkout cấp giỏ", không phân bổ một mã giảm cho cả giỏ. Mỗi `orders` mang tối đa **một** voucher admin, nên luật "mỗi đơn chỉ dùng voucher 1 lần" được bảo đảm bởi chính cấu trúc dữ liệu.
3. **Số lượng:** `usage_limit` là tùy chọn — để trống (`NULL`) nghĩa là **không giới hạn tổng lượt**; có số nghĩa là giới hạn. `used_count` vẫn được đếm để hiển thị thống kê cho Admin. **Không có giới hạn số lần dùng của mỗi người mua**, nên không có cột `per_buyer_limit` và không có khóa theo `(voucher, buyer)`.
4. **Hệ quả của (2) và (3):** giỏ 3 shop cùng chọn một mã tiêu 3 lượt trong cùng một lần checkout. Nếu số lượt còn lại nhỏ hơn số đơn, các đơn đầu đổi được, đơn vượt lượt báo lỗi và vì `CartService.checkout` là `@Transactional` nên toàn bộ checkout rollback — không tạo đơn nào, mọi lượt đã tăng được hoàn lại, giỏ không bị xóa. Giữ nguyên hành vi rollback này (lựa chọn của người viết bản này, xem mục 5).
5. **Cộng dồn:** được dùng đồng thời voucher admin và voucher shop. Tính **voucher shop trước**, rồi tính voucher admin trên **số tiền còn lại sau voucher shop của chính đơn đó**.
6. **Điều kiện đơn tối thiểu (`minOrderSubtotal`) của voucher admin** được kiểm tra trên **tổng tiền hàng gốc của cả giỏ**, theo quy tắc đã chốt. Vì `OrderService.prepareCheckout` chỉ thấy một shop, `CartService` truyền `cartSubtotal` xuống mỗi `CheckoutRequest` — lựa chọn của người viết để giữ nguyên quy tắc cũ, xem mục 5.
7. **Hoàn tiền:** trần hoàn là **số tiền khách thực trả cho hàng hóa** (`subtotal - voucher shop - voucher admin` của từng đơn), không làm thay đổi doanh thu quyết toán của shop.
8. **Có màn hình Admin** tạo/sửa/bật/tắt/xóa voucher trong đợt này.

Ví dụ: `subtotal = 500.000`, voucher shop giảm `50.000`, voucher admin `PERCENTAGE 10%` → admin giảm `45.000`; tổng đơn `= subtotal + shipping_fee - 50.000 - 45.000`.

## 3. Mục tiêu / Ngoài phạm vi / Điều cấm kỵ

### Mục tiêu
- Bảng/domain riêng cho voucher admin; API quản trị theo role `ADMIN`; endpoint public cho buyer.
- Tích hợp preview/checkout: hiển thị trước số tiền giảm, lưu snapshot lên từng `orders`, hoàn lượt khi hủy đơn.
- Màn hình Admin quản lý voucher; checkout và chi tiết đơn hiển thị dòng giảm riêng.

### Ngoài phạm vi
- Không voucher theo category/shop/sản phẩm, không freeship, không quà tặng.
- Không nhiều voucher admin trên cùng một đơn; không voucher admin áp chung cho cả giỏ rồi phân bổ.
- Không giới hạn lượt dùng theo người mua; không thực thể `checkout` cấp giỏ.
- Không thay đổi schema/API/hành vi của Shop Voucher đang có.

### Điều cấm kỵ
- `discountAmount + adminDiscountAmount > subtotal` hoặc `total < 0`.
- Vượt `usage_limit` khi có giới hạn, kể cả khi nhiều request đặt hàng đồng thời.
- Tính `SellerSettlement.grossAmount` trên số tiền đã trừ voucher admin (sàn tài trợ, không phải shop).
- Xóa cứng voucher đã có lượt dùng.

## 4. Thiết kế chi tiết

### 4.1. Schema — `V52__admin_vouchers.sql`

Bảng riêng vì `shop_voucher.shop_id` là `NOT NULL`. Rule giữ tương tự `shop_voucher`, trừ `usage_limit` nullable và bỏ hẳn `per_buyer_limit`:

```sql
CREATE TABLE admin_voucher (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    discount_type TEXT NOT NULL CHECK (discount_type IN ('FIXED_AMOUNT','PERCENTAGE')),
    discount_value BIGINT NOT NULL CHECK (discount_value > 0),
    max_discount_amount BIGINT CHECK (max_discount_amount IS NULL OR max_discount_amount > 0),
    min_order_subtotal BIGINT NOT NULL DEFAULT 0 CHECK (min_order_subtotal >= 0),
    visibility TEXT NOT NULL DEFAULT 'PUBLIC' CHECK (visibility IN ('PUBLIC','PRIVATE')),
    usage_limit INT CHECK (usage_limit IS NULL OR usage_limit > 0),
    used_count INT NOT NULL DEFAULT 0 CHECK (
        used_count >= 0 AND (usage_limit IS NULL OR used_count <= usage_limit)
    ),
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by UUID REFERENCES user_profile (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at),
    CHECK (discount_type <> 'PERCENTAGE' OR (discount_value BETWEEN 1 AND 99))
);

ALTER TABLE orders
    ADD COLUMN admin_voucher_id UUID REFERENCES admin_voucher (id) ON DELETE SET NULL,
    ADD COLUMN admin_voucher_code TEXT,
    ADD COLUMN admin_discount_amount BIGINT NOT NULL DEFAULT 0 CHECK (admin_discount_amount >= 0);

ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_total_math_check;
ALTER TABLE orders ADD CONSTRAINT orders_total_math_check CHECK (
    discount_amount + admin_discount_amount <= subtotal
    AND total = subtotal + shipping_fee - discount_amount - admin_discount_amount
);

CREATE INDEX idx_orders_buyer_admin_voucher
    ON orders (buyer_id, admin_voucher_id)
    WHERE admin_voucher_id IS NOT NULL AND status <> 'CANCELLED';
```

### 4.2. Domain & dependency

- `model/AdminVoucher` implements `Persistable<UUID>`; id sinh ở Java trong `create(...)`; enum trạng thái gồm `PAUSED`, `EXPIRED`, `DEPLETED`, `UPCOMING`, `ONGOING` (voucher không giới hạn thì không bao giờ `DEPLETED`) và method `calculateDiscount(long base)`.
- `features/voucher/service/AdminVoucherService` tách khỏi `VoucherService` của teammate; **không inject `OrderService`**. Mọi kiểm tra lượt dùng nằm trong service/repository voucher, dựa trên `used_count` của dòng voucher đã khóa.
- DAG: `CartService` → `OrderService` → (`VoucherService`, `AdminVoucherService`) → repository.

### 4.3. Luật nghiệp vụ & công thức

- `code`: `trim().toUpperCase(Locale.ROOT)`, regex `^[A-Z0-9]{4,20}$`; trùng → `409` `"Voucher code already exists"`.
- `PERCENTAGE`: `1–99`, có `maxDiscountAmount`; `FIXED_AMOUNT`: `maxDiscountAmount` về `null`.
- Voucher đã có `usedCount > 0`: khóa `code`, `discountType`, `discountValue`, `maxDiscountAmount`, `minOrderSubtotal`; cho đổi tên/mô tả/visibility/thời hạn/`usageLimit` (nếu có, không nhỏ hơn `usedCount`)/`active`. Xóa cứng chỉ khi `usedCount == 0`, nếu không → `409`.
- `OrderService.prepareCheckout(buyerId, shopId, ..., cartSubtotal, adminVoucherCode)`:
  1. Tính voucher shop trước như hiện tại → `discountAmount` của đơn.
  2. Nếu có `adminVoucherCode`: khóa dòng voucher `SELECT ... FOR UPDATE`, đọc lại `used_count` **sau khi có khóa**; kiểm tra `ONGOING`; nếu `usage_limit != null` thì `used_count < usage_limit`; kiểm tra `cartSubtotal >= minOrderSubtotal`.
  3. `adminBase = order.subtotal - discountAmount`; nếu `<= 0` → `adminDiscountAmount = 0` nhưng vẫn gắn mã nếu các bước trên hợp lệ.
  4. `raw = FIXED ? discountValue : (adminBase * discountValue / 100L)`; áp trần `maxDiscountAmount`; `adminDiscountAmount = min(raw, adminBase)`.
  5. `incrementUsedCount()` (bỏ qua khi `usage_limit IS NULL` hoặc vẫn đếm để thống kê — xem mục 5) cùng transaction với tạo đơn; lưu snapshot vào `orders`; `total = subtotal + shippingFee - discountAmount - adminDiscountAmount`.
- Preview (`POST /api/cart/checkout/preview`): không fail cả request; `CartService` biết sẵn `subtotal` giỏ và tổng voucher shop, gọi `quoteForPreview` ở cấp giỏ, trả `adminVoucherCode`, `adminDiscountAmount`, `adminVoucherError` trên response. Preview không khóa lượt, nên có thể lạc hậu so với thực tế lúc đặt hàng.
- Đặt hàng: mã không tồn tại → `404`; hết hạn/hết lượt/không đủ đơn tối thiểu → `409`; không tạo đơn. Lỗi ở một đơn rollback toàn checkout.
- Hủy đơn: trong hàm dùng chung `restockOrderItems`, nếu `adminVoucherId != null` gọi `releaseAdminVoucherUsage` (`used_count = GREATEST(0, used_count - 1)`) cạnh `releaseVoucherUsage` của shop.
- Đồng thời: `SELECT ... FOR UPDATE` trên dòng voucher đảm bảo hai buyer không cả hai cùng vượt `usage_limit`. Không cần advisory lock theo buyer vì không có giới hạn mỗi buyer.

### 4.4. API

**Admin (`AdminVoucherController`, `/api/admin/vouchers`, role ADMIN):**
- `GET /api/admin/vouchers?status=&q=&page=&size=` (`listAdminVouchers`)
- `GET /api/admin/vouchers/{id}` (`getAdminVoucher`)
- `POST /api/admin/vouchers` (`createAdminVoucher`)
- `PUT /api/admin/vouchers/{id}` (`updateAdminVoucher`)
- `PATCH /api/admin/vouchers/{id}/active` (`toggleAdminVoucherActive`, body `ToggleVoucherActiveRequest`)
- `DELETE /api/admin/vouchers/{id}` (`deleteAdminVoucher`, chỉ khi `usedCount == 0`)

Ghi audit action `ADMIN_VOUCHER_CREATE/UPDATE/STATUS/DELETE`.

**Public (`PublicAdminVoucherController`):**
- `GET /api/vouchers` (`listPublicAdminVouchers`): chỉ `PUBLIC`, còn hiệu lực/sắp diễn ra, chưa hết `usage_limit` (nếu có). Không còn cờ `exhaustedByBuyer`.

**DTO mở rộng (giữ constructor cũ làm alias):**
- `CheckoutPreviewRequest`, `CartCheckoutRequest`, `CheckoutRequest`: thêm `@Nullable String adminVoucherCode`; `CheckoutRequest` thêm `long cartSubtotal` để giữ rule đơn tối thiểu theo giỏ.
- `CheckoutPreviewResponse`: `adminVoucherCode`, `adminDiscountAmount`, `adminVoucherError`.
- `OrderResponse`: `adminVoucherId`, `adminVoucherCode`, `adminDiscountAmount`.

Sau khi đổi API: cập nhật `docs/openapi.json` rồi `pnpm codegen` trong `fashionstore-ui`.

### 4.5. Giao diện `fashionstore-ui`

- **Admin:** mục nav "Mã giảm giá" trong `AdminShell`; `pages/admin/AdminVouchers.tsx` + `components/admin/dialogs/AdminVoucherFormDialog.tsx`. Thẻ thống kê, lọc trạng thái, tìm kiếm, tiến độ `usedCount / usageLimit` (hiện "Không giới hạn" nếu để trống), nút bật/tắt/sửa/xóa. Form có ô "Số lượt dùng tối đa" — để trống là vô hạn. Không có ô giới hạn mỗi người mua.
- **Checkout:** ô chọn voucher admin đặt trong mỗi khối shop, cạnh ô voucher shop; cột tổng có dòng "Voucher sàn: -XX.XXX ₫" riêng. Khi voucher sắp hết lượt, nhiều đơn trong cùng checkout có thể vượt quá số lượt — lỗi hiển thị tại đơn vượt và toàn checkout rollback.
- **Chi tiết đơn:** buyer/seller/admin hiển thị `Voucher sàn (MÃ): -XX.XXX ₫` khi `adminDiscountAmount > 0`.
- Không sửa `SellerVouchersTab`, `ShopVoucherModal`, `ShopVoucherStrip` của teammate.

### 4.6. Tài chính

Thêm method mới, **giữ nguyên** `netMerchandiseTotal()`:
- `Settlement`: vẫn `subtotal - discountAmount` → không ảnh hưởng ví shop.
- `ReturnRequestService` dùng `netMerchandiseTotalPaid()` = `subtotal - discountAmount - adminDiscountAmount` làm trần hoàn tiền; `approve` cũng dùng hàm này.

## 5. Phần người viết tự quyết định (cần người dùng check khi đọc)

- `usage_limit` để trống → không giới hạn; `used_count` vẫn tăng mỗi lần đổi để Admin xem lịch sử dùng, kể cả khi không có giới hạn.
- Giữ rollback toàn checkout khi một đơn vượt lượt voucher (hành vi `@Transactional` hiện có, không cần code mới).
- `minOrderSubtotal` vẫn so với tổng tiền giỏ bằng `cartSubtotal` truyền nội bộ qua `CheckoutRequest`; có thể đổi sang tiền từng đơn bằng cách bỏ field này.
- Ô chọn voucher admin đặt trong từng khối shop; chi tiết component Admin, copy tiếng Việt và bố cục dòng giảm giá.

## 6. Kiểm chứng

- Backend: TDD cho rule tính toán, voucher có/không có `usage_limit`, multi-shop vượt lượt → rollback, concurrency, hoàn lượt khi hủy, total math constraint; `./gradlew test` xanh.
- UI: test admin form, checkout selector + tính lại tiền, order detail; `pnpm format`, `pnpm lint`, `pnpm build`, `pnpm test`.
- Không commit `dist/`, không sửa tay file `generated/`.
