# Gom nhóm `features/shop` theo 3 lớp Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Dời 23 file phẳng ở root `features/shop/` vào `controller/` (1), `service/` (7), `repository/` (15) và mirror test tương ứng, đúng `docs/structure.md`, không đổi hành vi.

**Architecture:** Chỉ đổi vị trí file, dòng `package` và import. Làm theo từng lớp để sau mỗi task `compileJava compileTestJava` vẫn xanh: repository trước (service/controller chỉ thêm import), service sau (controller/excel thêm import), cuối cùng `ShopController`. `excel/` giữ nguyên vì là sub-package của stats như tiền lệ `catalog/search/`.

**Tech Stack:** Java / Spring Boot 4 / Gradle wrapper (`./gradlew`), JUnit 5 + Testcontainers (test hiện có đóng vai trò regression).

**Spec:** `docs/superpowers/specs/2026-12-12-shop-three-layer-design.md`

## Global Constraints

- Không đổi logic nghiệp vụ, API, DB schema, DTO/model, tên lớp hay chữ ký hàm.
- Không refactor domain khác; không sửa `docs/structure.md`.
- Mọi lệnh Gradle chạy trong `backend/`; `./gradlew test` xanh mới xong việc.
- Chỉ stage đúng các path của task hiện tại khi commit (worktree đang có thay đổi không liên quan ở `compose.yml`, `config/springboot.yml`, `src/test/resources/junit-platform.properties`, `data_bak/` — không đụng vào).

## Review Focus

- Tham chiếu same-package cũ (không có import) sót lại sau khi dời file — kỳ vọng: compile báo rõ từng chỗ, sửa bằng import tường minh; kiểm chứng bằng `compileJava compileTestJava` ở mọi task.
- Tên lớp viết dạng fully-qualified inline (không qua dòng `import`) — kỳ vọng: bị quét cùng đợt; kiểm chứng bằng `grep` pattern `features\.shop\.Shop` (không chỉ `^import`) ở cuối mỗi task.
- Tham chiếu bằng class literal trong annotation như `@WebMvcTest(ShopController.class)` và các test không import vì cùng package — kỳ vọng: vẫn compile và test controller chạy; kiểm chứng ở Task 3.
- Test giữ ở test root (schema/migration/RBAC/integration) tham chiếu service/repository đã dời — kỳ vọng: thêm import tường minh, không đổi câu truy vấn/assert; kiểm chứng bằng `compileTestJava`.
- Spring component-scan theo package gốc — kỳ vọng: sub-package `service/repository` vẫn được quét như `controller/` hiện tại; kiểm chứng bằng test Spring hiện có trong `./gradlew test` cuối Task 3.

## File Structure

- `src/main/java/com/minhnbnt/fashionstore/features/shop/controller/` — nhận thêm `ShopController.java` (8 file tổng).
- `src/main/java/com/minhnbnt/fashionstore/features/shop/service/` — tạo mới, 7 service.
- `src/main/java/com/minhnbnt/fashionstore/features/shop/repository/` — tạo mới, 15 repository.
- `src/main/java/com/minhnbnt/fashionstore/features/shop/excel/` — giữ nguyên.
- Test mirror: `src/test/java/com/minhnbnt/fashionstore/features/shop/{service,repository,controller}/`.
- Mọi file trong `src/main` và `src/test` có import/FQCN trỏ tới các lớp đã dời đều thuộc diện sửa import (script ở từng task, compiler chốt lại).

---

### Task 1: Chuyển repository vào `repository/`

**Files:**
- Move (15): `ShopActivityQueryRepository`, `ShopAdminQueryRepository`, `ShopCatalogQueryRepository`, `ShopCurrentStatusRepository`, `ShopDecorationRepository`, `ShopFollowerRepository`, `ShopInvitationRepository`, `ShopMemberAuditRepository`, `ShopMemberRepository`, `ShopOverviewQueryRepository`, `ShopRepository`, `ShopRoleRepository`, `ShopStatsRepository`, `ShopStatusHistoryRepository`, `ShopVisitLogRepository` (đều từ `features/shop/` sang `features/shop/repository/`)
- Move test (7): `ShopActivityQueryRepositoryTest`, `ShopAdminQueryRepositoryTest`, `ShopCatalogQueryRepositoryTest`, `ShopFollowerRepositoryTest`, `ShopMemberRepositoryIntegrationTest`, `ShopOverviewQueryRepositoryTest`, `ShopStatsRepositoryTest` (sang `features/shop/repository/`)
- Modify: dòng `package` của 22 file trên; mọi import trong `src/main` và `src/test`

**Interfaces:**
- Consumes: không phụ thuộc task trước.
- Produces: package `com.minhnbnt.fashionstore.features.shop.repository` cho 15 repository — các task sau thêm import từ package này.

- [ ] **Step 1: Kiểm chứng baseline xanh trước khi đụng file**

Run: `./gradlew compileJava compileTestJava`
Expected: BUILD SUCCESSFUL (baseline để biết lỗi sau này là do lần dời này).

- [ ] **Step 2: Dời file và sửa package**

```bash
mkdir -p src/main/java/com/minhnbnt/fashionstore/features/shop/repository src/test/java/com/minhnbnt/fashionstore/features/shop/repository
git mv src/main/java/com/minhnbnt/fashionstore/features/shop/Shop*Repository.java src/main/java/com/minhnbnt/fashionstore/features/shop/repository/
git mv src/test/java/com/minhnbnt/fashionstore/features/shop/Shop*Repository*Test.java src/test/java/com/minhnbnt/fashionstore/features/shop/repository/
sed -i 's/^package com\.minhnbnt\.fashionstore\.features\.shop;/package com.minhnbnt.fashionstore.features.shop.repository;/' src/main/java/com/minhnbnt/fashionstore/features/shop/repository/*.java src/test/java/com/minhnbnt/fashionstore/features/shop/repository/*.java
```

Lưu ý tên test move: `Shop*Repository*Test.java` phải khớp đúng 7 test đã liệt kê (kể cả `ShopOverviewQueryRepositoryTest`, `ShopCatalogQueryRepositoryTest`) — đối chiếu bằng `ls` trước khi `git mv`.

- [ ] **Step 3: Sửa import/FQCN toàn repo**

```bash
grep -rl 'features\.shop\.Shop[A-Za-z]*Repository' src --include='*.java' | xargs sed -i -E 's/features\.shop\.(Shop[A-Za-z]*Repository)/features.shop.repository.\1/g'
```

- [ ] **Step 4: Compile và sửa các tham chiếu same-package sót**

Run: `./gradlew compileJava compileTestJava`
Expected: BUILD SUCCESSFUL. Với mỗi lỗi `cannot find symbol` nhắc tới `Shop*Repository` trong file thuộc package cũ, thêm import `com.minhnbnt.fashionstore.features.shop.repository.<TênLớp>` rồi compile lại.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/minhnbnt/fashionstore/features/shop src/test/java/com/minhnbnt/fashionstore/features/shop
git commit -m "refactor(shop): chuyển repository vào features/shop/repository"
```

(chỉ commit nếu worktree không có thay đổi khác trong hai thư mục này; nếu có, dừng và báo lại.)

### Task 2: Chuyển service vào `service/`

**Files:**
- Move (7): `ShopService`, `ShopAuditService`, `ShopCatalogService`, `ShopDecorationService`, `ShopOverviewStatsService`, `ShopStaffService`, `ShopStatsService` (sang `features/shop/service/`)
- Move test (8): `ShopServiceTest`, `ShopCatalogServiceUnitTest`, `ShopDecorationServiceUnitTest`, `ShopStaffServiceUnitTest`, `ShopStatsServiceTest`, `ShopOverviewStatsServiceTest`, `ShopAuditIntegrationTest`, `ShopStatsExportIntegrationTest` (sang `features/shop/service/`)
- Modify: dòng `package` của 15 file trên; mọi import trong `src/main` và `src/test` (đặc biệt `ShopService`, `ShopAuditService` được nhiều domain khác import)

**Interfaces:**
- Consumes: package `...features.shop.repository` từ Task 1 (service thêm import này thay cho tham chiếu cùng package cũ).
- Produces: package `com.minhnbnt.fashionstore.features.shop.service` cho 7 service — Task 3 thêm import từ package này cho `ShopController`.

- [ ] **Step 1: Dời file và sửa package**

```bash
mkdir -p src/main/java/com/minhnbnt/fashionstore/features/shop/service src/test/java/com/minhnbnt/fashionstore/features/shop/service
git mv src/main/java/com/minhnbnt/fashionstore/features/shop/Shop*Service.java src/main/java/com/minhnbnt/fashionstore/features/shop/service/
git mv src/test/java/com/minhnbnt/fashionstore/features/shop/ShopAuditIntegrationTest.java src/test/java/com/minhnbnt/fashionstore/features/shop/ShopStatsExportIntegrationTest.java src/test/java/com/minhnbnt/fashionstore/features/shop/service/
git mv src/test/java/com/minhnbnt/fashionstore/features/shop/Shop*Service*Test.java src/test/java/com/minhnbnt/fashionstore/features/shop/service/
sed -i 's/^package com\.minhnbnt\.fashionstore\.features\.shop;/package com.minhnbnt.fashionstore.features.shop.service;/' src/main/java/com/minhnbnt/fashionstore/features/shop/service/*.java src/test/java/com/minhnbnt/fashionstore/features/shop/service/*.java
```

Đối chiếu `ls` sau `git mv`: đúng 7 file main và 8 file test, không sót `ShopOverviewStatsService`.

- [ ] **Step 2: Sửa import/FQCN toàn repo**

```bash
grep -rl 'features\.shop\.Shop[A-Za-z]*Service' src --include='*.java' | xargs sed -i -E 's/features\.shop\.(Shop[A-Za-z]*Service)/features.shop.service.\1/g'
```

- [ ] **Step 3: Compile và sửa tham chiếu same-package sót**

Run: `./gradlew compileJava compileTestJava`
Expected: BUILD SUCCESSFUL. Sửa như Task 1 Step 4: thêm import tường minh `...features.shop.service.<TênLớp>` hoặc `...features.shop.repository.<TênLớp>` tại đúng file compiler chỉ.

- [ ] **Step 4: Chạy test shop để bắt lỗi hành vi/package**

Run: `./gradlew test --tests "com.minhnbnt.fashionstore.features.shop.*"`
Expected: toàn bộ test shop PASS (gồm cả test import service từ domain khác như order/catalog/chat qua việc compile đã xanh).

- [ ] **Step 5: Commit**

```bash
git add src/main src/test
git commit -m "refactor(shop): chuyển service vào features/shop/service"
```

(chỉ stage các path thực sự đổi trong task này; nếu `src/main`/`src/test` có thay đổi không liên quan của người dùng, stage từng file đã sửa import thay vì `src/main src/test`.)

### Task 3: Chuyển `ShopController`, chốt toàn bộ

**Files:**
- Move: `ShopController.java` → `features/shop/controller/`
- Move test (2): `ShopControllerTest.java`, `SellerStaffControllerTest.java` → `features/shop/controller/`
- Modify: dòng `package` của 3 file trên; import trong `src/test/java/com/minhnbnt/fashionstore/security/AccountFilterTest.java` và mọi nơi trỏ `ShopController`

**Interfaces:**
- Consumes: package `...features.shop.service` từ Task 2 (`ShopController` thêm import `ShopService`).
- Produces: cấu trúc đích cuối cùng — root `features/shop/` không còn `.java`.

- [ ] **Step 1: Dời file và sửa package**

```bash
git mv src/main/java/com/minhnbnt/fashionstore/features/shop/ShopController.java src/main/java/com/minhnbnt/fashionstore/features/shop/controller/
git mv src/test/java/com/minhnbnt/fashionstore/features/shop/ShopControllerTest.java src/test/java/com/minhnbnt/fashionstore/features/shop/SellerStaffControllerTest.java src/test/java/com/minhnbnt/fashionstore/features/shop/controller/
sed -i 's/^package com\.minhnbnt\.fashionstore\.features\.shop;/package com.minhnbnt.fashionstore.features.shop.controller;/' src/main/java/com/minhnbnt/fashionstore/features/shop/controller/ShopController.java src/test/java/com/minhnbnt/fashionstore/features/shop/controller/ShopControllerTest.java src/test/java/com/minhnbnt/fashionstore/features/shop/controller/SellerStaffControllerTest.java
grep -rl 'features\.shop\.ShopController' src --include='*.java' | xargs sed -i 's/features\.shop\.ShopController/features.shop.controller.ShopController/g'
```

- [ ] **Step 2: Compile và sửa tham chiếu sót cho tới xanh**

Run: `./gradlew compileJava compileTestJava`
Expected: BUILD SUCCESSFUL. `ShopController` cần import `...features.shop.service.ShopService`; `AccountFilterTest` cần import `...features.shop.controller.ShopController` (đã thay ở Step 1 nếu còn dạng import cũ).

- [ ] **Step 3: Quét cấu trúc và import cũ**

Run: `ls src/main/java/com/minhnbnt/fashionstore/features/shop/ && grep -rn 'features\.shop\.Shop' src --include='*.java' | grep -v 'features\.shop\.\(controller\|service\|repository\|excel\)\.'`
Expected: root chỉ còn thư mục `controller excel repository service`; grep không còn kết quả nào.

- [ ] **Step 4: Chạy toàn bộ test**

Run: `./gradlew test`
Expected: BUILD SUCCESSFUL toàn bộ (theo `AGENTS.md`: test xanh rồi mới xong việc). Nếu lỗi, phân biệt lỗi do lần refactor này (sửa tiếp) với lỗi có sẵn từ baseline Task 1 Step 1.

- [ ] **Step 5: Commit**

```bash
git add src/main src/test docs/superpowers
git commit -m "refactor(shop): gom features/shop theo controller/service/repository"
```

(stage theo path đã đổi thật; xem Global Constraints về thay đổi không liên quan đang có sẵn trong worktree.)
