# Thiết kế: Sửa lỗi Hồ sơ shop & Mở lại modal cập nhật gian hàng bị từ chối

## 1. Mục tiêu & Bối cảnh
- **Phần 1 (Sửa lỗi Hồ sơ shop):** Khắc phục các lỗi khiến cập nhật hồ sơ gian hàng bị mất ảnh logo/banner, ghi đè mất dữ liệu giữa 2 API song song, hoặc hiển thị form trống khi tải trực tiếp trang `/shop?tab=profile`.
- **Phần 2 (Cập nhật lại hồ sơ gian hàng bị từ chối):** Khi yêu cầu đăng ký gian hàng bị admin từ chối (`REJECTED`), cho phép chủ gian hàng mở lại modal đăng ký eKYC với đầy đủ thông tin & ảnh đã điền trước đó, xem rõ lý do bị từ chối, chỉnh sửa theo yêu cầu rồi nộp lại duyệt.

## 2. Phạm vi & Ràng buộc
- **Trong phạm vi:** Backend (`Shop`, `ShopService`, `ShopController`, `ShopMemberRepository`, `ShopStaffService`, DTOs), đồng bộ OpenAPI + Orval codegen, Frontend (`ShopDashboard`, `SellerProfileTab`, `sellerAdapters`, `Account`, `MyShopsTab`, `ShopKycRegistrationModal`), unit & integration tests cho cả BE và FE.
- **Không trong phạm vi:** Không thay đổi schema DB (mọi cột eKYC và `status_reason` đã có sẵn); không thêm nút "Lưu nháp" riêng cho hồ sơ bị từ chối; không thay đổi quyền hạn nhân viên (chỉ `OWNER` sửa hồ sơ và nộp lại gian hàng bị từ chối).
- **Ràng buộc kỹ thuật:**
  - BE: Spring Boot 4 + Spring Data JDBC, NullAway nghiêm ngặt, cấm ternary (`? :`), exception tiếng Anh, đủ springdoc annotations, `./gradlew test` xanh.
  - FE: React 19 + Tailwind v4, `pnpm`, cấm ternary (`? :`), không sửa tay `generated/` (sinh lại qua `openapi.json` + `pnpm codegen`), `pnpm format`, `pnpm lint`, `pnpm build`, `pnpm test` xanh.
  - Bảo mật: `GET /api/shops/{slug}` và `GET /api/shops/mine` tiếp tục **không** trả dữ liệu/ảnh eKYC; ảnh eKYC chỉ trả bằng presigned GET URL ngắn hạn (15 phút) ở endpoint chỉ dành cho `OWNER`.

## 3. Các hướng tiếp cận đã cân nhắc (Phần 2)
1. **Hướng 1 — Cập nhật & nộp lại nguyên tử qua `GET /api/shops/{id}/registration` + `POST /api/shops/{id}/resubmit` (Đã chọn):**
   - Tách endpoint đọc riêng cho `OWNER` trả đủ dữ liệu đăng ký + presigned URL ảnh eKYC + lý do từ chối; bổ sung `statusReason` vào `SellerShopMembershipResponse` để hiện ngay trên thẻ shop.
   - Mở rộng `POST /api/shops/{id}/resubmit` nhận body tùy chọn `ResubmitShopRequest` (đủ trường như đăng ký mới trừ `slug`): trong 1 transaction khóa dòng sẽ validate, cập nhật hồ sơ, rồi chuyển `REJECTED → PENDING`.
   - *Đánh đổi:* Không có trạng thái "lưu nháp chưa nộp", đổi lại giao dịch nguyên tử (không bao giờ lỗi nửa chừng) và tương thích ngược với caller cũ gọi `resubmit` không body.
2. **Hướng 2 — Tách `PUT /api/shops/{id}/registration` và `POST /api/shops/{id}/resubmit`:**
   - Cho phép lưu nháp riêng trước khi nộp lại, nhưng khi nộp ở Bước 4 phải gọi tuần tự 2 API và tự xử lý trường hợp bước 1 thành công còn bước 2 thất bại.

Người dùng đã chọn **Hướng 1**.

## 4. Chi tiết thiết kế đã thống nhất

### Phần 1 — Sửa lỗi chức năng Hồ sơ shop
- **Backend:**
  - `ShopService.updateProfile(...)`: dùng `lockedShop(id)` (`SELECT ... FOR UPDATE`) thay cho `shops.findById(id)` để loại bỏ lost update khi 2 request cập nhật đồng thời; kiểm tra nếu `request.bankHolder() != null` và `shop.getLegalName()` không rỗng thì `normalizeName(request.bankHolder())` **bắt buộc** trùng `normalizeName(shop.getLegalName())`, sai trả `400 Bad Request` (`"Bank account holder name must match ID card legal name"`). Cập nhật `DemoShopOpsSeeder` dùng `"NGUYEN HOANG HIEP"` khớp `DemoSeeder`.
  - `ShopService.update(...)`: kiểm tra `validateImageUpload` cho `logoUploadId` và `bannerUploadId` khi khác `null` (trả `400` thay vì lỗi FK `500`).
- **Frontend:**
  - `ShopProfileData` & `sellerAdapters.shopProfile(...)`: bổ sung `logoUploadId?: string | null`, `bannerUploadId?: string | null`; khi `logoUrl`/`bannerUrl` là `null` trả `''` (không bọc `PLACEHOLDER_IMAGE` để `ImageUploadField` nhận diện đúng trạng thái chưa có ảnh); map cả `CORPORATE` và `BUSINESS` sang `'BUSINESS'`; clamp `daysToShip` về `[1, 3]`.
  - `ShopDashboard.tsx`: ở tab `PROFILE`, hiển thị `<TabLoading />` khi `mineQuery.isPending` và `<ShopError />` khi `mineQuery.isError`; chỉ mount `SellerProfileTab` khi `currentShop !== null` (gắn `key` theo `shopId` + trạng thái đã có dữ liệu).
  - `SellerProfileTab.tsx`:
    - Quản lý `logoUploadId: string | null` và `bannerUploadId: string | null` khởi tạo từ `profile`. Giữ nguyên ảnh → echo ID cũ; tải ảnh mới → gửi ID mới; bấm "Bỏ ảnh" → gửi `null`.
    - Gọi `GET /api/shops/{id}/registration` (vì tab Hồ sơ shop chỉ `OWNER` truy cập) để lấy `legalName` trên CCCD; hiển thị đối chiếu trực tiếp dưới ô `Tên chủ tài khoản` (dùng cùng chuẩn hóa bỏ dấu/khoảng trắng/hoa thường), chặn submit khi không khớp và hiển thị lỗi rõ ràng nếu BE trả lỗi không khớp CCCD.
    - Thực thi tuần tự `await updateShopMutation.mutateAsync(...)` rồi `await updateProfileMutation.mutateAsync(...)` (thay `Promise.all`), invalidate cả `getMineQueryKey()` và `getGetMyShopsQueryKey()`.
    - Gửi `returnPolicy: next.returnPolicy ?? ''` để cho phép xóa trắng chính sách đổi trả.
    - Dùng functional state update khi upload ảnh, khóa nút lưu trong lúc ảnh đang tải lên (`onUploadingChange`), và xử lý rejection sau `notify.promise`.

### Phần 2 — Mở lại modal cập nhật gian hàng bị từ chối
- **Backend:**
  - `ShopMemberRepository` + `ShopStaffService` + `SellerShopMembershipResponse`: trả thêm `@Nullable String statusReason` từ cột `s.status_reason`.
  - `ShopRegistrationResponse`: DTO mới chứa `id`, `name`, `slug`, `description`, `logoUploadId`/`logoUrl`, `bannerUploadId`/`bannerUrl`, `phone`, `address`, `sellerType`, `legalName`, `idNumber`, `idIssuedDate`, `idIssuedPlace`, `taxCode`, `idFrontUploadId`/`idFrontUrl`, `idBackUploadId`/`idBackUrl`, `idSelfieUploadId`/`idSelfieUrl`, `businessCertUploadId`/`businessCertUrl`, `bankName`, `bankAccount`, `bankHolder`, `status`, `statusReason`, `kycStatus`, `kycRejectionReason`. Ảnh eKYC trả presigned GET URL qua `S3UrlService.presignKycRead`.
  - `GET /api/shops/{id}/registration`: chỉ `OWNER` gọi được (`403` với `STAFF`/người ngoài, `404` nếu shop không tồn tại).
  - `ResubmitShopRequest`: tương tự `CreateShopRequest` nhưng **không có `slug`** (giữ cố định slug cũ).
  - `Shop.updateRegistration(...)`: chỉ cho cập nhật khi `status == ShopStatus.REJECTED` (ngược lại `409 Conflict`), cập nhật toàn bộ trường shop, eKYC (gồm `idDocUploadId = idFrontUploadId`), ngân hàng.
  - `POST /api/shops/{id}/resubmit`: nhận `@RequestBody(required = false) @Valid @Nullable ResubmitShopRequest request`. Khi `request != null`, trong 1 transaction `lockedShop`: kiểm tra `OWNER`, kiểm tra `status == REJECTED`, kiểm tra khớp `bankHolder` vs `legalName`, validate 5 ảnh bắt buộc + `businessCertUploadId` (nếu có), gọi `shop.updateRegistration(...)` rồi `shop.resubmit()`, ghi `ShopStatusHistory`. Khi `request == null` giữ nguyên hành vi cũ.
- **Frontend:**
  - `MyShopsTab.tsx` & `Account.tsx`:
    - Thẻ shop `REJECTED` hiển thị trực tiếp `shop.statusReason` (nếu có).
    - Với `OWNER`, nút hành động mở `ShopKycRegistrationModal` ở chế độ chỉnh sửa cho `shop.shopId` (thay vì gọi `resubmit` trực tiếp ngay lập tức). Với `STAFF`, chỉ hiện thông báo bị từ chối.
  - `ShopKycRegistrationModal.tsx`:
    - Nhận thêm `editShopId?: string | null` (mount với `key` riêng theo mode/shopId để state luôn sạch).
    - Khi có `editShopId`: gọi `GET /api/shops/{id}/registration` để nạp dữ liệu (có trạng thái loading & lỗi + thử lại); hiển thị banner **Lý do từ chối** của admin; pre-fill toàn bộ 4 bước gồm ảnh logo/banner và ảnh eKYC cũ.
    - **Bước 1:** Giữ cố định `slug` cũ (không tự đổi theo `name`, có ghi chú cố định).
    - **Bước 2:** Cho sửa toàn bộ thông tin CCCD, mã số thuế, tải lại từng ảnh hoặc giữ ảnh cũ; cho phép xóa ảnh Giấy phép kinh doanh tùy chọn nếu muốn.
    - **Bước 3:** Lưu snapshot `(initialBankName, initialBankAccount)` khi nạp hồ sơ cũ. Nếu người dùng **không đổi ngân hàng và không đổi STK** → giữ trạng thái đã xác thực Napas để đi tiếp luôn (vẫn bắt buộc `bankHolder` khớp `legalName`). Nếu **đổi ngân hàng hoặc sửa STK** → reset `bankHolder` + `isNapasVerified = false`, bắt buộc tra cứu Napas lại.
    - **Bước 4:** Hiển thị tóm tắt, yêu cầu xác nhận 3 cam kết, gửi `POST /api/shops/{id}/resubmit` kèm `ResubmitShopRequest`, thông báo thành công và invalidate `getMyShops` + `mine`.

## 5. Phần để lại cho bước triển khai
- Tên cụ thể các helper nội bộ, cách tách nhỏ component phụ trong `ShopKycRegistrationModal` nếu cần để giữ sạch lint/complexity, và dữ liệu fixture trong các unit/integration test mới.
