# API Endpoints — Fashionstore Marketplace

Thứ tự triển khai theo luồng, luồng sau dựa luồng trước.
Base: `com.minhnbnt.fashionstore` — shop | catalog | order | identity (mỗi domain có `controller/` + `service/` + `repository/`), `model/` + `dto/` chung ở ngoài.

## Hợp đồng lỗi

- Mọi lỗi render theo RFC 9457 `ProblemDetail`, không DTO riêng (`ResponseStatusException` đã implement `ErrorResponse`).
- `OpenApiProblemCustomizer` tự gắn body `application/problem+json` cho 400/401/403/404/409 của mọi endpoint trong spec.
- 401/403 từ security filter body rỗng — UI chỉ dựa status code.

## Luồng upload tập trung (uploadId) — dùng chung mọi flow

1. Client gọi `POST /api/uploads/presign` `{contentType, purpose?: "media"|"kyc"}` → nhận `{uploadId, uploadUrl, publicUrl, expiresAt}`; hệ thống tạo row `upload` ngay tại presign, **không trả S3 key**. `purpose: kyc` đặt key dưới prefix riêng tư `kyc/` (Deny ẩn danh), còn lại ở gốc bucket public.
2. Client `PUT` file thẳng lên `uploadUrl`, rồi gửi `uploadId` vào request nghiệp vụ (avatar, logo/banner, sản phẩm, banner/popup, chat, review, đổi trả, KYC).
3. Response nghiệp vụ trả **URL hoàn chỉnh** (`*Url` public path-style; KYC trả presigned GET TTL 15 phút) + `uploadId` để client echo khi sửa.
4. Cập nhật field media là "always state intent": echo id cũ = giữ nguyên, id mới = thay, **null = xoá** (JSON không phân biệt absent/explicit null — absent cũng là xoá). Xoá garment khi try-on đang bật bị chặn 400.
5. File mồ côi (presign không PUT, media bị xoá) được queue pgmq `upload_gc` (delay 24h) chờ consumer dọn — chi tiết `docs/data.md` mục "S3 / file".

## Flow 1 — Identity

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 1 | POST | `/api/users` | Mirror GoTrue user vào `user_profile` (authenticated, id từ JWT sub) |
| [x] | 2 | GET | `/api/users/me` | Profile của user đang login |
| [x] | 2b | PUT | `/api/users/me/avatar` | Đổi ảnh đại diện (nhận `avatarUploadId` từ `/api/uploads/presign`; null/null-ish = xoá) |
| [x] | 2c | DELETE | `/api/users/me/avatar` | Xóa ảnh đại diện |

## Flow 2 — Shop (đăng ký + duyệt)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 3 | POST | `/api/shops` | Đăng ký shop → `PENDING` |
| [x] | 4 | GET | `/api/shops/mine` | Shop của tôi (dựa `shop_member`) |
| [x] | 5 | GET | `/api/shops/{slug}` | Public xem shop |
| [x] | 6 | GET | `/api/admin/shops?status=&q=&page=&size=` | Tìm/lọc shop; PENDING xếp FIFO theo lần nộp |
| [x] | 6b | GET | `/api/admin/shops/{id}` | Chi tiết shop + owner + số sản phẩm/đơn + audit trail |
| [x] | 7 | PATCH | `/api/admin/shops/{id}/approve` | Admin duyệt → `APPROVED` |
| [x] | 8 | PATCH | `/api/admin/shops/{id}/reject` | Admin từ chối kèm lý do → `REJECTED` |
| [x] | 9 | PUT | `/api/shops/{id}` | Sửa thông tin shop (OWNER/STAFF) |
| [x] | 9b | POST | `/api/shops/{id}/resubmit` | OWNER gửi duyệt lại `REJECTED` → `PENDING` |
| [x] | 9c | PATCH | `/api/admin/shops/{id}/suspend` | Admin tạm khóa kèm lý do `APPROVED` → `SUSPENDED` |
| [x] | 9d | PATCH | `/api/admin/shops/{id}/reinstate` | Admin mở lại `SUSPENDED` → `APPROVED` |

Admin được xác định từ GoTrue `app_metadata.role=admin`; `user_profile.role` mirror role để truy vấn vận hành. Migration V6 bổ sung trạng thái, lý do và audit trail cho tài khoản/shop.

## Flow 3 — Catalog (hàng hóa + search)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 10 | GET | `/api/categories` | Public danh mục (DemoSeeder seed sẵn, chưa cần CRUD) |
| [x] | 11 | POST | `/api/shops/{shopId}/products` | Tạo product kèm variants (OWNER/STAFF, shop đã `APPROVED`) |
| [x] | 12 | PUT | `/api/shops/{shopId}/products/{id}` | Sửa product / variant / tồn kho |
| [x] | 13 | POST | `/api/uploads/presign` | Xin `{uploadId, uploadUrl, publicUrl, expiresAt}` — tạo row `upload` ngay, không trả key; `purpose: media\|kyc` chọn prefix lưu trữ |
| [x] | 14 | POST | `/api/shops/{shopId}/products/{id}/images` | Gắn ảnh (theo `uploadId`) vào product |
| [x] | 15 | GET | `/api/products/{id}` | Public chi tiết sản phẩm |
| [x] | 15b | GET | `/api/products/batch?ids=id1,id2,…` | Public summary tối đa 20 product theo id, đúng thứ tự; chỉ `ACTIVE` của shop `APPROVED`, id không hiển thị được bị bỏ qua (phục vụ agent AI show sản phẩm) |
| [x] | 16 | GET | `/api/search/products?q=&category=&size=&color=&minPrice=&maxPrice=&sort=&page=` | Search BM25 + lọc danh mục/biến thể/giá + sắp xếp + phân trang (`idx_product_bm25`, bắt buộc `to_bm25query` + `status='ACTIVE'`) |
| [x] | 16b | GET | `/api/search/facets?q=&category=` | Size/màu/khoảng giá có sẵn để dựng bộ lọc |
| [x] | 16c | POST | `/api/search/products/by-image` | Search bằng ảnh: gRPC sang embed-worker lấy vector Fashion-CLIP, ANN top-N trên diskann, dedupe theo product. Multipart `file` ≤ 8MB, `limit` 1–100 |

Chi tiết luồng này xem `docs/catalog.md`.

## Flow 4 — Order COD (1 checkout 1 shop)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 17 | POST | `/api/orders` | Checkout, 1 đơn đúng 1 shop; phí ship server tính (xem `docs/cart.md` #85a) |
| [x] | 18 | GET | `/api/orders/mine` | Buyer xem đơn của mình |
| [x] | 19 | GET | `/api/orders/{id}` | Buyer xem chi tiết (chỉ khi `PENDING` mới cancel được) |
| [x] | 19b | PATCH | `/api/orders/{id}/cancel` | Buyer hủy đơn (chỉ khi `PENDING`), tùy chọn `{reason, note}` (`CHANGE_MIND`, `FOUND_CHEAPER`, `ORDERED_BY_MISTAKE`, `OTHER`) |
| [x] | 19c | GET | `/api/orders/{id}/timeline` | Buyer xem dòng thời gian trạng thái đơn (không lộ thông tin nội bộ shop) |
| [x] | 19d | GET | `/api/orders/{id}/tracking` | Buyer xem hành trình vận chuyển gói hàng (mã vận đơn, ĐVVC, lịch sử di chuyển) |
| [x] | 20 | GET | `/api/seller/orders` | Seller xem đơn mọi shop mình tham gia |
| [x] | 21 | PATCH | `/api/seller/orders/{id}/confirm` | Confirm đơn hàng (`PENDING -> CONFIRMED`) |
| [x] | 22 | PATCH | `/api/seller/orders/{id}/ship` | Chuyển sang `SHIPPING` (bàn giao ĐVVC; tùy chọn `{shippingCarrier, trackingCode}`, tạo mã `VN-...` nếu bỏ trống) |
| [x] | 23 | PATCH | `/api/seller/orders/{id}/deliver` | `DELIVERED` = thu COD (`payment_status='COLLECTED'`), đặt `auto_complete_at` sau 7 ngày |
| [x] | 23b | PATCH | `/api/seller/orders/{id}/cancel` | Seller hủy đơn kèm lý do + ghi chú, tự động hoàn trả tồn kho nguyên tử |
| [x] | 23c | POST | `/api/seller/orders/bulk-confirm` | Seller xác nhận hàng loạt đơn hàng PENDING → CONFIRMED, báo cáo chi tiết từng đơn (partial success) |
| [x] | 23d | GET | `/api/seller/orders/{id}/timeline` | Seller xem dòng thời gian (timeline) chuyển trạng thái của đơn hàng |
| [x] | 23e | GET | `/api/seller/orders/{id}/tracking` | Seller xem danh sách mốc hành trình vận chuyển của đơn hàng |
| [x] | 23f | POST | `/api/seller/orders/{id}/tracking` | Seller bổ sung mốc di chuyển gói hàng khi đơn đang `SHIPPING` |

*Chu trình tồn kho chuẩn hóa sàn TMĐT*: Trừ kho nguyên tử ngay lúc checkout (triệt tiêu race conditions overselling), lúc confirm chỉ chuyển trạng thái, hoàn trả tồn kho nguyên tử kèm nhật ký biến động kho khi đơn bị hủy ở mọi trạng thái trước giao (BUYER hủy, SELLER hủy, ADMIN hủy, hoặc SYSTEM tự động hủy sau 24 giờ).


## Flow 5 — Quản trị tài khoản

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 24 | GET | `/api/admin/stats` | Dashboard: tài khoản theo trạng thái/role, shop + đơn theo trạng thái, GMV, COD đã thu, xu hướng 14 ngày (giờ VN) |
| [x] | 25 | GET | `/api/admin/users?status=&role=&q=&page=&size=` | Tìm/lọc tài khoản phân trang |
| [x] | 26 | GET | `/api/admin/users/{id}` | Chi tiết + shop tham gia + số đơn + audit trail |
| [x] | 27 | PATCH | `/api/admin/users/{id}/lock` | Khóa kèm lý do; tạm khóa shop mà user làm OWNER |
| [x] | 28 | PATCH | `/api/admin/users/{id}/unlock` | Mở khóa tài khoản; không tự mở lại shop |

### Kiểm duyệt sản phẩm (gỡ sản phẩm vi phạm)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 28b | GET | `/api/admin/products?status=&shopId=&q=&page=&size=` | Tìm/lọc sản phẩm toàn sàn; `q` khớp tên/slug, tên shop, SKU |
| [x] | 28c | GET | `/api/admin/products/{id}` | Chi tiết + shop + biến thể + ảnh + lịch sử kiểm duyệt |
| [x] | 28d | PATCH | `/api/admin/products/{id}/ban` | Gỡ kèm `{violationType, reason}`: `ACTIVE`/`HIDDEN` → `BANNED` |
| [x] | 28e | PATCH | `/api/admin/products/{id}/restore` | Khôi phục `BANNED` → `HIDDEN`, shop tự đăng bán lại |
| [x] | 28f | POST | `/api/products/{id}/reports` | Người mua báo cáo sản phẩm `{reason, description}`; 1 báo cáo mở/người/sản phẩm |
| [x] | 28g | GET | `/api/admin/products?reported=true` | Hàng đợi báo cáo: nhiều báo cáo nhất trước, kèm lý do bị báo nhiều nhất, cờ hệ thống |
| [x] | 28h | PATCH | `/api/admin/products/{id}/reports/dismiss` | Bác bỏ (không vi phạm): đóng báo cáo đang mở, ghi chú tùy chọn |
| [x] | 28i | GET/POST | `/api/admin/banned-keywords` | Danh sách / thêm từ khóa cấm; thêm thì quét lại hàng đang bán/đang ẩn |
| [x] | 28j | DELETE | `/api/admin/banned-keywords/{id}` | Xóa từ khóa (không đóng cờ đã tạo) |

Sản phẩm `BANNED` biến mất khỏi search/PDP, checkout trả `409`; shop không `activate` được nhưng vẫn sửa/xóa mềm được, đơn đang xử lý vẫn tiếp tục. Nguồn vào hàng đợi: người mua báo cáo + hệ thống tự gắn cờ khi tên/mô tả chứa từ khóa cấm (chỉ gắn cờ, không tự gỡ). Gỡ thì báo cáo đang mở chuyển `ACTION_TAKEN`. Chi tiết xem `docs/superpowers/specs/2026-10-17-admin-product-moderation-design.md`.

### Nội dung sàn (banner, popup, trang tĩnh, FAQ)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 28f | GET/POST | `/api/admin/banners?placement=` | Danh sách (kèm `scheduleState`) / tạo banner theo vị trí |
| [x] | 28g | PUT/DELETE | `/api/admin/banners/{id}` | Sửa toàn bộ / xóa banner |
| [x] | 28h | GET/POST | `/api/admin/popups` | Danh sách theo ưu tiên / tạo popup |
| [x] | 28i | PUT/DELETE | `/api/admin/popups/{id}` | Sửa / xóa popup |
| [x] | 28j | GET/POST | `/api/admin/pages` | Danh sách trang (không kèm nội dung) / tạo nháp, slug trùng `409` |
| [x] | 28k | GET/PUT/DELETE | `/api/admin/pages/{id}` | Chi tiết / sửa / xóa (chỉ `DRAFT`, còn lại `409`) |
| [x] | 28l | PATCH | `/api/admin/pages/{id}/publish`, `/unpublish` | `DRAFT` ↔ `PUBLISHED` |
| [x] | 28m | GET/POST | `/api/admin/faqs` | Danh sách theo nhóm / thêm câu hỏi |
| [x] | 28n | PUT/DELETE | `/api/admin/faqs/{id}` | Sửa / xóa câu hỏi |
| [x] | 28o | GET | `/api/public/banners?placement=` | Banner đang chạy (bật + trong khung giờ) theo thứ tự |
| [x] | 28p | GET | `/api/public/popups` | Popup đang chạy theo ưu tiên; trình duyệt lọc đối tượng + tần suất, hiện tối đa 1 |
| [x] | 28q | GET | `/api/public/pages`, `/api/public/pages/{slug}` | Link footer / nội dung trang đã xuất bản (nháp `404`) |
| [x] | 28r | GET | `/api/public/faqs` | FAQ đang hiện theo nhóm rồi thứ tự |

Nội dung trang + câu trả lời FAQ lưu Markdown, frontend render không cho HTML thô. Link banner/popup chỉ nhận đường dẫn nội bộ hoặc `http(s)`. Chi tiết xem `docs/superpowers/specs/2026-10-18-admin-site-content-design.md`.

### Giám sát đơn hàng toàn sàn

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 28f | GET | `/api/admin/orders?status=&alert=&shopId=&buyerId=&q=&from=&to=&page=&size=` | Tìm/lọc đơn toàn sàn; `q` khớp mã đơn, tên/SĐT người nhận, tên shop, email người mua; lọc `alert` thì trễ lâu nhất lên đầu |
| [x] | 28g | GET | `/api/admin/orders/summary?shopId=&buyerId=&q=&from=&to=` | Đếm theo trạng thái + cảnh báo SLA, cùng bộ lọc với danh sách |
| [x] | 28h | GET | `/api/admin/orders/{id}` | Chi tiết + sản phẩm + dòng thời gian (vai trò người thao tác) + yêu cầu trả hàng |
| [x] | 28i | PATCH | `/api/admin/orders/{id}/cancel` | Hủy can thiệp `{reason, note}`: `PENDING`/`CONFIRMED` → `CANCELLED`, hoàn kho nếu đã xác nhận |

Cảnh báo SLA tính theo ngày làm việc (không tính Chủ nhật và ngày lễ trong bảng `public_holiday`): `CONFIRM_LATE` (chờ xác nhận > 1 ngày), `HANDOVER_LATE` (đã xác nhận, đặt > 2 ngày chưa bàn giao vận chuyển), `DELIVERY_LATE` (đang giao > 7 ngày), `RETURN_OPEN` (trả hàng chưa xong). `orders.cancelled_by` ghi ai hủy (`BUYER`/`SELLER`/`ADMIN`). Mọi chuyển trạng thái đơn của shop/admin khóa dòng `SELECT ... FOR UPDATE`. Chi tiết xem `docs/superpowers/specs/2026-10-18-admin-order-monitoring-design.md`.

### Lịch nghỉ lễ (SLA đơn hàng)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 28j | GET | `/api/admin/holidays?year=` | Ngày lễ của năm + lần đồng bộ gần nhất + đã cấu hình key chưa |
| [x] | 28k | PUT | `/api/admin/holidays/{day}` | Thêm/sửa tay `{name, kind}` (`HOLIDAY`/`WORKING_DAY`), đồng bộ không ghi đè |
| [x] | 28l | DELETE | `/api/admin/holidays/{day}` | Bỏ ngày (giữ dòng `enabled=false` để đồng bộ không thêm lại) |
| [x] | 28m | POST | `/api/admin/holidays/sync?year=` | Đồng bộ Calendarific ngay; `503` chưa có key, `502` Calendarific lỗi/hết lượt |

Tự động đồng bộ 03:00 ngày 1 hằng tháng (năm nay + năm sau). Key qua biến môi trường `CALENDARIFIC_API_KEY`. Chi tiết xem `docs/superpowers/specs/2026-10-18-holiday-calendar-design.md`.

### Voucher toàn sàn

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 28n | GET | `/api/admin/vouchers` | Danh sách voucher toàn sàn (`listAdminVouchers`) |
| [x] | 28o | GET | `/api/admin/vouchers/stats` | Thống kê voucher toàn sàn (`getAdminVoucherStats`) |
| [x] | 28p | GET | `/api/admin/vouchers/{id}` | Chi tiết voucher (`getAdminVoucher`) |
| [x] | 28q | POST | `/api/admin/vouchers` | Tạo voucher toàn sàn (`createAdminVoucher`) |
| [x] | 28r | PUT | `/api/admin/vouchers/{id}` | Sửa voucher (`updateAdminVoucher`) |
| [x] | 28s | PATCH | `/api/admin/vouchers/{id}/active` | Bật/tắt voucher (`toggleAdminVoucherActive`) |
| [x] | 28t | DELETE | `/api/admin/vouchers/{id}` | Xóa voucher (`deleteAdminVoucher`) |
| [x] | 28u | GET | `/api/vouchers` | Voucher toàn sàn đang dùng được cho người mua (`listPublicAdminVouchers`) |

Người mua áp voucher toàn sàn qua `adminVouchers` trong request preview/checkout (cạnh `shopVouchers`); response trả `adminDiscountAmount`.

Khóa tài khoản được thực thi hai lớp: `AccountFilter` chặn access token hiện tại ngay ở backend; `GoTrueAdminClient` ban/unban đăng nhập khi có cấu hình `gotrue.service-role-key`. Mọi chuyển trạng thái khóa dòng bằng `SELECT ... FOR UPDATE` và ghi lịch sử trong cùng transaction.

## Flow 6 — Seller Center: Quản lý hồ sơ Shop & Tương tác

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 29 | PATCH | `/api/shops/{id}/profile` | Cập nhật hồ sơ mở rộng (SĐT, địa chỉ kho, ngân hàng, tin nhắn tự động, giờ làm việc) |
| [x] | 30 | POST | `/api/shops/{id}/follow` | Buyer theo dõi shop (tăng followerCount) |
| [x] | 31 | DELETE | `/api/shops/{id}/follow` | Buyer bỏ theo dõi shop (giảm followerCount) |
| [x] | 32 | PATCH | `/api/admin/shops/{id}/suspend` | Admin tạm ngưng shop vi phạm |
| [x] | 33 | PATCH | `/api/admin/shops/{id}/reinstate` | Admin mở lại hoạt động cho shop |

## Flow 7 — Seller Center: Quản lý Sản phẩm, Biến thể & Tồn kho

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 34 | DELETE | `/api/shops/{shopId}/products/{id}` | Xóa mềm sản phẩm (chuyển sang `DELETED`, kiểm tra không có đơn PENDING/SHIPPING) |
| [x] | 35 | DELETE | `/api/shops/{shopId}/products/{productId}/images/{imageId}` | Xóa ảnh sản phẩm |
| [x] | 36 | GET | `/api/seller/shops/{shopId}/products` | Danh sách sản phẩm dạng bảng cho seller (lọc status, từ khóa, phân trang, thống kê tồn/bán) |
| [x] | 37 | GET | `/api/seller/shops/{shopId}/inventory` | Quản lý tồn kho đa biến thể, cảnh báo hết hàng / tồn kho thấp (`lowStockThreshold`) |
| [x] | 38 | PATCH | `/api/seller/shops/{shopId}/inventory/{variantId}` | Điều chỉnh tồn kho tức thời (RESTOCK, DAMAGE, RETURN, AUDIT, MANUAL) kèm ghi log |
| [x] | 39 | GET | `/api/seller/shops/{shopId}/inventory/movements` | Lịch sử biến động tồn kho (Stock Movement Audit Trail) |
| [x] | 40 | GET | `/api/seller/shops/{shopId}/products/export` | Xuất danh sách sản phẩm & tồn kho ra định dạng CSV |
| [x] | 41 | POST | `/api/seller/shops/{shopId}/products/bulk-import` | Nhập hàng loạt sản phẩm từ file CSV (multipart/form-data) |

## Flow 8 — Seller Center: Xử lý Đổi / Trả hàng (Return & Refund)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 42 | POST | `/api/orders/{id}/returns` | Buyer tạo yêu cầu trả hàng / hoàn tiền cho đơn đã `DELIVERED` (khóa xác nhận đã nhận và tự động hoàn thành khi còn mở) |
| [x] | 43 | GET | `/api/orders/returns/mine` | Buyer xem danh sách yêu cầu trả hàng của mình |
| [x] | 44 | GET | `/api/seller/returns` | Seller xem các yêu cầu đổi trả cần xử lý (lọc theo trạng thái) |
| [x] | 45 | PATCH | `/api/seller/returns/{id}/approve` | Seller phê duyệt phương án đổi/trả & hoàn tiền |
| [x] | 46 | PATCH | `/api/seller/returns/{id}/reject` | Seller từ chối yêu cầu kèm lý do |
| [x] | 47 | PATCH | `/api/seller/returns/{id}/complete` | Xác nhận đã nhận lại hàng, tự động hoàn trả tồn kho |

## Flow 9 — Seller Center: Quản lý Doanh thu & Ví Shop (Revenue)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 48 | GET | `/api/seller/shops/{shopId}/revenue/summary` | Tổng quan doanh thu, số đơn, giá trị trung bình đơn, số dư khả dụng & tạm giữ |
| [x] | 49 | GET | `/api/seller/shops/{shopId}/revenue/daily` | Biểu đồ doanh thu theo ngày |
| [x] | 50 | GET | `/api/seller/shops/{shopId}/revenue/top-products` | Top sản phẩm có doanh thu và sản lượng bán cao nhất |
| [x] | 51 | GET | `/api/seller/shops/{shopId}/revenue/settlements` | Danh sách phiên quyết toán đơn hàng (Holding sau 3 ngày hoàn tất) |
| [x] | 52 | POST | `/api/seller/shops/{shopId}/revenue/withdrawals` | Tạo lệnh rút tiền về tài khoản ngân hàng của shop |
| [x] | 53 | GET | `/api/seller/shops/{shopId}/revenue/withdrawals` | Lịch sử rút tiền và tiến độ xử lý |

## Flow 10 — Seller Center: Đánh giá & Phản hồi Khách hàng

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 56 | GET | `/api/seller/shops/{shopId}/reviews` | Seller xem toàn bộ đánh giá của shop (lọc đánh giá chưa phản hồi) |
| [x] | 57 | PATCH | `/api/seller/reviews/{id}/reply` | Seller phản hồi đánh giá của khách hàng |
| [x] | 58 | POST | `/api/seller/reviews/{id}/report` | Seller báo cáo đánh giá vi phạm tiêu chuẩn cộng đồng |

Buyer tạo/sửa/xóa đánh giá đã chuyển hẳn về Flow 14 (`review`, bảng `review` — gộp 1 hệ thống, `product_review` đã drop ở `V11`).

## Flow 11 — Seller Center: Tin nhắn & Chat trực tuyến (CSKH)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 59 | POST | `/api/chat/conversations` | Khởi tạo hội thoại chat giữa khách hàng và shop |
| [x] | 60 | GET | `/api/chat/conversations/buyer` | Danh sách hội thoại của khách hàng |
| [x] | 61 | GET | `/api/chat/conversations/seller` | Danh sách hội thoại tại Seller Center (kèm lọc tin chưa đọc) |
| [x] | 62 | GET | `/api/chat/conversations/{id}/messages` | Lấy lịch sử tin nhắn trong cuộc hội thoại |
| [x] | 63 | POST | `/api/chat/conversations/{id}/messages` | Gửi tin nhắn mới (tự kích hoạt Auto Reply nếu có) |
| [x] | 64 | PATCH | `/api/chat/conversations/{id}/read` | Đánh dấu đã đọc cuộc hội thoại |

## Flow 12 — Trang trí Gian hàng (Shop Decoration) & Quản lý Phân quyền Nhân viên

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 65 | GET | `/api/shops/{shopId}/decoration` | Public giao diện trang trí gian hàng hiển thị cho khách hàng |
| [x] | 66 | GET | `/api/seller/shops/{shopId}/decoration` | Seller xem giao diện gian hàng và bản nháp layout kéo-thả hiện tại |
| [x] | 67 | PUT | `/api/seller/shops/{shopId}/decoration/draft` | Lưu nháp các khối giao diện (Banner, Bộ sưu tập, Flash sale...) |
| [x] | 68 | POST | `/api/seller/shops/{shopId}/decoration/publish` | Xuất bản bố cục nháp thành giao diện chính thức |
| [x] | 69 | DELETE | `/api/seller/shops/{shopId}/decoration/draft` | Hủy bỏ các thay đổi nháp chưa xuất bản |
| [x] | 70 | GET | `/api/seller/shops/{shopId}/roles` | Danh sách các nhóm vai trò mặc định và tùy chỉnh của shop |
| [x] | 71 | POST | `/api/seller/shops/{shopId}/roles` | Chủ shop tạo vai trò mới và phân quyền chi tiết |
| [x] | 72 | PUT | `/api/seller/shops/{shopId}/roles/{roleId}` | Chỉnh sửa tên và quyền của vai trò tùy chỉnh |
| [x] | 73 | DELETE | `/api/seller/shops/{shopId}/roles/{roleId}` | Xóa vai trò tùy chỉnh |
| [x] | 74 | GET | `/api/seller/shops/{shopId}/members` | Danh sách nhân viên và quyền hạn hiện tại |
| [x] | 75 | POST | `/api/seller/shops/{shopId}/invitations` | Mời nhân viên qua email tài khoản kèm gán vai trò |
| [x] | 76 | GET | `/api/seller/shops/{shopId}/invitations` | Danh sách lời mời nhân viên đang chờ chấp thuận |
| [x] | 77 | DELETE | `/api/seller/shops/{shopId}/invitations/{invitationId}` | Chủ shop thu hồi lời mời nhân viên |
| [x] | 78 | GET | `/api/seller/invitations/{token}` | Xem chi tiết lời mời tham gia shop qua token |
| [x] | 79 | POST | `/api/seller/invitations/{token}/accept` | Nhân viên chấp nhận lời mời tham gia shop |
| [x] | 80 | PATCH | `/api/seller/shops/{shopId}/members/{memberId}/role` | Chủ shop thay đổi vai trò nhân viên |
| [x] | 81 | PATCH | `/api/seller/shops/{shopId}/members/{memberId}/status` | Vô hiệu hóa hoặc kích hoạt lại nhân viên (`ACTIVE`/`DEACTIVATED`) |
| [x] | 82 | DELETE | `/api/seller/shops/{shopId}/members/{memberId}` | Chủ shop thu hồi quyền và xóa nhân viên |
| [x] | 83 | GET | `/api/seller/shops/{shopId}/my-permissions` | Lấy danh sách quyền hạn và vai trò của user hiện tại trong shop |
| [x] | 84 | GET | `/api/seller/shops/{shopId}/audit-logs` | Nhật ký thao tác nhân sự & hoạt động nghiệp vụ shop (hỗ trợ lọc `action`, phân trang `page`, `size`) |

## Flow 13 — Cart (giỏ + checkout nhiều shop)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 80 | GET | `/api/cart` | Xem giỏ (giá/tồn live, chưa có thì giỏ rỗng) |
| [x] | 81 | POST | `/api/cart/items` | Thêm variant (trùng thì cộng dồn) |
| [x] | 82 | PUT | `/api/cart/items/{variantId}` | Đổi số lượng (tối thiểu 1) |
| [x] | 83 | DELETE | `/api/cart/items/{variantId}` | Xóa item |
| [x] | 84 | DELETE | `/api/cart` | Xóa sạch giỏ |
| [x] | 85a | POST | `/api/cart/checkout/preview` | Xem trước tiền từng đơn (mỗi shop 1 đơn): tiền hàng, phí ship server tính, freeship, tổng; không đặt đơn |
| [x] | 85 | POST | `/api/cart/checkout` | Kiểm tra hết rồi đặt, mỗi shop 1 đơn, phí ship server tính; `variantIds` tùy chọn để chỉ đặt item đã tick, hỏng thì 409 kèm từng item lỗi |
| [x] | 85b | POST | `/api/cart/reorder/{orderId}` | Mua lại đơn hàng cũ: thêm các món còn hợp lệ vào giỏ và báo cáo chi tiết món hết hàng/giảm số lượng |

Chi tiết luồng này xem `docs/cart.md`. Địa chỉ giao hàng vẫn là text thuần (cart chưa dùng tới sổ địa chỉ `V5__address_book`) — xem mục "Nâng cấp sau" trong đó.

## Flow 14 — Review (đánh giá sau khi nhận hàng)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 86 | PATCH | `/api/orders/{id}/received` | Buyer xác nhận đã nhận (chỉ đơn `DELIVERED` không có yêu cầu đổi/trả đang mở) |
| [x] | 87 | POST | `/api/products/{productId}/reviews` | Viết đánh giá (stars 1–5, đã nhận hàng mới viết được, tối đa 1 bài/sản phẩm) |
| [x] | 88 | GET | `/api/products/{productId}/reviews` | Public liệt kê, mới nhất trước |
| [x] | 89 | PUT | `/api/products/{productId}/reviews` | Sửa bài của mình (tối đa 1 lần chỉnh sửa, lần thứ 2 trả 409) |
| [x] | 90 | GET | `/api/reviews/mine` | Buyer xem danh sách đánh giá đã tạo (mới cập nhật trước) |

Chi tiết luồng này xem `docs/review.md`.

## Flow 15 — Wishlist (sản phẩm yêu thích)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 91 | GET | `/api/wishlist` | Liệt kê đã lưu, món tạm không mua được vẫn hiện kèm cờ |
| [x] | 92 | POST | `/api/wishlist/items` | Lưu/bỏ lưu (toggle), món ẩn → `404` |
| [x] | 93 | DELETE | `/api/wishlist/items/{productId}` | Xóa khỏi wishlist |

Chi tiết luồng này xem `docs/wishlist.md`.

## Flow 16 — Thông báo trong Website (In-App Notifications)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 94 | GET | `/api/notifications` | Danh sách thông báo phân trang của user hiện tại |
| [x] | 95 | GET | `/api/notifications/unread-count` | Số lượng thông báo chưa đọc (Unread Count) |
| [x] | 96 | PATCH | `/api/notifications/{id}/read` | Đánh dấu một thông báo đã đọc |
| [x] | 97 | POST | `/api/notifications/mark-all-read` | Đánh dấu tất cả thông báo của user đã đọc |

## Flow 17 — Thống kê & Báo cáo Shop (Seller Statistics & Reporting)

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 98 | GET | `/api/seller/shops/{shopId}/stats/dashboard` | Dashboard tổng quan: doanh thu hôm nay/hôm qua, đơn hàng, lượt truy cập |
| [x] | 99 | GET | `/api/seller/shops/{shopId}/stats/performance` | Hiệu suất shop: tỷ lệ phản hồi chat, hủy đơn, giao đúng hạn, rating |
| [x] | 100 | GET | `/api/seller/shops/{shopId}/stats/alerts` | Cảnh báo vận hành: đơn chờ, hết hàng, đổi trả |
| [x] | 101 | GET | `/api/seller/shops/{shopId}/stats/revenue/detail` | Chi tiết doanh thu theo chu kỳ (day, week, month, year) |
| [x] | 102 | GET | `/api/seller/shops/{shopId}/stats/revenue/comparison` | So sánh doanh thu chu kỳ hiện tại vs kỳ trước |
| [x] | 103 | GET | `/api/seller/shops/{shopId}/stats/revenue/by-category` | Doanh thu phân bổ theo danh mục sản phẩm |
| [x] | 104 | GET | `/api/seller/shops/{shopId}/stats/revenue/by-payment` | Doanh thu theo phương thức thanh toán (COD, VNPAY, MOMO) |
| [x] | 105 | GET | `/api/seller/shops/{shopId}/stats/revenue/order-status-summary` | Tổng hợp giá trị đơn hoàn thành, đơn hủy, đổi trả |
| [x] | 106 | GET | `/api/seller/shops/{shopId}/stats/revenue/export` | Xuất báo cáo doanh thu CSV/Excel |
| [x] | 107 | GET | `/api/seller/shops/{shopId}/stats/products/top-selling` | Top sản phẩm bán chạy nhất |
| [x] | 108 | GET | `/api/seller/shops/{shopId}/stats/products/low-conversion` | Sản phẩm xem nhiều mua ít (tỷ lệ chuyển đổi thấp) |
| [x] | 109 | GET | `/api/seller/shops/{shopId}/stats/products/out-of-stock` | Sản phẩm hết hàng |
| [x] | 110 | GET | `/api/seller/shops/{shopId}/stats/products/slow-moving` | Sản phẩm tồn kho lâu ngày không bán được |
| [x] | 111 | GET | `/api/seller/shops/{shopId}/stats/customers/overview` | Tổng quan khách hàng: mới, quay lại, retention rate, AOV |
| [x] | 112 | GET | `/api/seller/shops/{shopId}/stats/customers/top` | Top khách hàng chi tiêu nhiều nhất |
| [x] | 113 | GET | `/api/seller/shops/{shopId}/stats/customers/follower-trend` | Tăng trưởng người theo dõi shop |

## Flow 18 — Thanh toán Trực tuyến VietQR, Giữ tiền (Escrow) & Đối soát Hoàn tiền

| Xong | # | Method | Path | Mô tả |
|------|---|--------|------|-------|
| [x] | 114 | GET | `/api/public/payment-methods` | Danh sách cổng thanh toán đang bật (`COD`, `VIETQR`) kèm giới hạn COD và thời gian giữ đơn |
| [x] | 115 | GET | `/api/payments/vietqr/{txnRef}` | Buyer/Admin xem phiên thanh toán mã VietQR (ảnh QR, ngân hàng, số tiền, hạn thanh toán, các đơn gộp) |
| [x] | 116 | POST | `/api/admin/payments/transactions/{id}/confirm-transfer` | Admin đối soát thủ công sao kê hoặc giả lập đã nhận tiền chuyển khoản VietQR (nhận đủ / chuyển thiếu) |
| [x] | 117 | POST | `/api/orders/{id}/payments/vietqr` | Buyer tạo/lấy lại phiên thanh toán VietQR cho đơn `AWAITING_PAYMENT` còn hạn |
| [x] | 118 | POST | `/api/public/payments/vietqr/webhook` | Webhook biến động số dư (SePay/Casso) xác thực `webhookSecret` constant-time và đối chiếu số tiền |
| [x] | 119 | GET | `/api/admin/payment-gateways` | Admin xem cấu hình các cổng thanh toán (`webhookSecret` write-only) |
| [x] | 120 | PUT | `/api/admin/payment-gateways/{code}` | Admin cập nhật cấu hình cổng `COD`/`VIETQR` (kèm ghi `ConfigAuditService`) |
| [x] | 121 | GET | `/api/admin/payments/transactions` | Admin tra cứu/lọc giao dịch VietQR và danh sách giao dịch chờ hoàn tiền (`refundStatus = PENDING`) |
| [x] | 122 | PATCH | `/api/admin/payments/transactions/{id}/refunded` | Admin đánh dấu đã hoàn tiền cho khách (`REFUND_PENDING` → `REFUNDED`) kèm ghi chú đối soát |
| [x] | 123 | GET | `/api/admin/payments/withdrawals` | Admin xem danh sách yêu cầu rút tiền (`SellerWithdrawal`) của các Shop |
| [x] | 124 | PATCH | `/api/admin/payments/withdrawals/{id}/approve` | Admin duyệt đã chuyển khoản rút tiền cho Shop (`REQUESTED` → `COMPLETED`) |
| [x] | 125 | PATCH | `/api/admin/payments/withdrawals/{id}/reject` | Admin từ chối lệnh rút tiền của Shop (`REQUESTED` → `REJECTED`, hoàn lại số dư ví khả dụng) |
