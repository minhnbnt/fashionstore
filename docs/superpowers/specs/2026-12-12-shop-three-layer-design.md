# Thiết kế: gom nhóm `features/shop` theo 3 lớp

Ngày: 2026-12-12 · Trạng thái: đã chọn hướng B · Repo: `backend/`

## Intent / why

`features/shop` đang phẳng 23 file ở root, lẫn controller/service/repository.
`docs/structure.md` đã chốt shop là domain có luật nghiệp vụ nên chia 3 lớp,
nhưng thực tế chưa có thư mục `service/` và `repository/`. Gom nhóm để đúng
cấu trúc đã ghi và dễ tìm file.

## Goals

- Cấu trúc đích trong `features/shop/`:
  - `controller/` — 8 file: 7 controller sẵn có + `ShopController` (đang lạc ở root).
  - `service/` — 7 file: `ShopService`, `ShopAuditService`, `ShopCatalogService`,
    `ShopDecorationService`, `ShopOverviewStatsService`, `ShopStaffService`, `ShopStatsService`.
  - `repository/` — 15 file `Shop*Repository` / `Shop*QueryRepository` hiện ở root.
  - `excel/` — giữ nguyên 1 file `SellerExcelReportBuilder` (sub-package như `catalog/search`).
  - Root của `features/shop/` không còn file `.java` nào.
- Đổi package + mọi import trỏ tới các lớp trên trong `src/main` và `src/test`.
- Test mirror theo main với các test có chủ thể rõ ràng:
  - → `test/.../features/shop/service/` (8): `ShopServiceTest`,
    `ShopCatalogServiceUnitTest`, `ShopDecorationServiceUnitTest`,
    `ShopStaffServiceUnitTest`, `ShopStatsServiceTest`, `ShopOverviewStatsServiceTest`,
    `ShopAuditIntegrationTest`, `ShopStatsExportIntegrationTest`.
  - → `test/.../features/shop/repository/` (7): `ShopActivityQueryRepositoryTest`,
    `ShopAdminQueryRepositoryTest`, `ShopCatalogQueryRepositoryTest`,
    `ShopFollowerRepositoryTest`, `ShopMemberRepositoryIntegrationTest`,
    `ShopOverviewQueryRepositoryTest`, `ShopStatsRepositoryTest`.
  - → `test/.../features/shop/controller/` (2): `ShopControllerTest`,
    `SellerStaffControllerTest` (đang lạc ở test root).
  - Giữ ở test root (18): các `Db*SchemaTest`, migration, RBAC/permission và
    integration xuyên suốt — thêm import tường minh nếu cần.

## Non-goals / anti-goals

- Không đổi logic nghiệp vụ, API, DB schema, DTO/model, tên lớp hay chữ ký hàm.
- Không refactor các domain khác; không sửa `docs/structure.md` (đích này khớp doc).
- Anti-goal: sót import do các file cùng package cũ tham chiếu không cần import
  (compile + test phải bắt hết); diff lẫn thay đổi ngoài phạm vi.

## Approaches đã cân nhắc

- **A — Như các domain khác:** giữ service ở root như `catalog`/`order`, chỉ
  chuyển repository + `ShopController`. Ít xáo trộn nhất nhưng lệch
  `docs/structure.md` và root vẫn còn 7 file service.
- **B — 3 lớp đúng doc (đã chọn):** `controller/service/repository` + giữ
  `excel/`. Sạch nhất, khớp doc; đổi lại phải sửa ~74 import Service trong
  57 file và dời test mirror.
- **C — Theo sub-domain:** `stats/staff/decoration/catalog/core...`. Dễ tìm
  theo nghiệp vụ nhưng lệch pattern toàn codebase và churn lớn nhất.

## Constraints

- Luật backend (`AGENTS.md`): không đổi hành vi; `./gradlew test` xanh mới xong.
- Thứ tự làm: dời file bằng `git mv`, sửa `package`/import bằng script, để
  compiler bắt các tham chiếu same-package sót lại.

## Verification

- `grep` không còn import kiểu `features.shop.Shop*Service|Shop*Repository|ShopController`
  và root `features/shop/` không còn `.java`.
- `./gradlew compileJava compileTestJava` rồi `./gradlew test` toàn bộ.

## Phần để builder tự quyết

- Script sửa import/package và cách xử lý import tường minh cho test giữ ở root
  (chỉ là hệ quả cơ học của việc dời package).
