# Drop `product.created_by` Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Xoá cột chết `catalog.product.created_by` khỏi DB và toàn bộ code (entity, service, test).

**Architecture:** Một migration Flyway mới `V57` drop cột; dọn field/tham số `createdBy` khỏi entity `Product` (cả 2 factory) và call site trong `CatalogService`; cập nhật các test gọi `Product.create`. Toàn bộ thay đổi code là một compile unit atomic với migration. Ghim bất biến bằng schema test dùng `information_schema` (pattern `DbAuditCleanupSchemaTest`).

**Tech Stack:** Spring Boot 4, Spring Data JDBC, Flyway, Postgres (Testcontainers), JUnit 5 + AssertJ, Gradle.

**Spec:** `docs/superpowers/specs/2026-12-09-drop-product-created-by-design.md`

## Global Constraints

- Cấm ternary (`? :`): dùng `if` + early return.
- Entity cấm `@Data`/`@Setter`/`@EqualsAndHashCode`.
- Exception/message tiếng Anh.
- Chỉ thêm migration mới, cấm sửa migration cũ. Migration kế tiếp là `V57` (hiện cao nhất `V56__db_index_cleanup.sql`).
- Testcontainers dùng image Postgres của project, không đổi sang stock image.
- `./gradlew test` xanh rồi mới xong.
- Nhánh đang có thay đổi chưa commit của user (`compose.yml`, `config/springboot.yml`, `docs/data.md`, `DbAuditYellowSchemaTest.java`) — **không đụng, không commit** các file đó; commit chỉ `git add` đúng file của task.

## Review Focus

- Môi trường DB đã có dữ liệu: `DROP COLUMN` mất data cũ vĩnh viễn — chấp nhận theo spec (không ai đọc). Migration phải chạy lại được trên DB sạch lẫn DB đầy.
- `products.save(...)` / `findById(...)` sau khi entity mất field nhưng schema còn (hoặc ngược lại) phải không âm thầm lệch cột — schema test Task 1 ghim phía DB, integration test có sẵn (`DbAuditCleanupSchemaTest`) ghim phía save/load.
- Các cột `created_by` **khác** (`shop_invitation`, `product_report`, `order_tracking_event`, `review_reply_template`, banned keyword) phải nguyên vẹn — không đổi gì ngoài `catalog.product`.

---

### Task 1: Schema test ghim "product không còn created_by" (đỏ)

**Files:**
- Test: `src/test/java/com/minhnbnt/fashionstore/features/catalog/ProductSchemaTest.java` (mới)

**Interfaces:**
- Consumes: pattern `@Import(TestcontainersConfiguration.class)` + `@SpringBootTest` + `JdbcClient` như `DbAuditCleanupSchemaTest`.
- Produces: test `productHasNoCreatedByColumn()` — Task 2 làm nó xanh.

- [ ] **Step 1: Viết test Schema**

```java
package com.minhnbnt.fashionstore.features.catalog;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V57 — {@code catalog.product.created_by} (V1) là dữ liệu ghi rồi chết: không DTO, không query
 * nào đọc. Ghim bất biến: cột đã bị drop và không được quay lại.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ProductSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void productHasNoCreatedByColumn() {
        var count = jdbc.sql("""
                SELECT count(*)
                FROM information_schema.columns
                WHERE table_schema = 'catalog'
                  AND table_name = 'product'
                  AND column_name = 'created_by'
                """)
            .query(Long.class)
            .single();

        assertThat(count).isZero();
    }
}
```

- [ ] **Step 2: Chạy test để thấy nó đỏ**

Run: `./gradlew test --tests "com.minhnbnt.fashionstore.features.catalog.ProductSchemaTest"`
Expected: FAIL — `expectation: isZero, actual: 1` (cột còn tồn tại từ V1).

### Task 2: Migration V57 + dọn entity/service/test (atomic)

**Files:**
- Create: `src/main/resources/db/migration/V57__drop_product_created_by.sql`
- Modify: `src/main/java/com/minhnbnt/fashionstore/model/Product.java`
- Modify: `src/main/java/com/minhnbnt/fashionstore/features/catalog/CatalogService.java:213-232`
- Modify (test, bỏ đối số `createdBy` cuối):
  - `src/test/java/com/minhnbnt/fashionstore/model/ProductTest.java:14-21` (factory ngắn)
  - `src/test/java/com/minhnbnt/fashionstore/features/catalog/ProductStockServiceUnitTest.java:97,111,125` (factory ngắn, đối số `null`)
  - `src/test/java/com/minhnbnt/fashionstore/features/wishlist/WishlistServiceTest.java:98`
  - `src/test/java/com/minhnbnt/fashionstore/features/cart/CartServiceTest.java:132`
  - `src/test/java/com/minhnbnt/fashionstore/features/order/RevenueServiceIntegrationTest.java:120-121,153-154`
  - `src/test/java/com/minhnbnt/fashionstore/features/shop/SellerPermissionEnforcementTest.java:156-163`
  - `src/test/java/com/minhnbnt/fashionstore/features/shop/DbAuditCleanupSchemaTest.java:63-70`
  - `src/test/java/com/minhnbnt/fashionstore/features/chat/ChatServiceUnitTest.java:400-404,427-431,453-457` (factory dài — bớt một `null` trong đuôi 12 đối số tuỳ chọn)

**Interfaces:**
- Consumes: test đỏ từ Task 1.
- Produces: `Product.create(...)` chỉ còn 2 overload:
  - dài: `create(UUID shopId, @Nullable UUID categoryId, String name, String slug, String description, ProductStatus initialStatus, @Nullable UUID videoUploadId, @Nullable UUID garmentUploadId, boolean tryOnEnabled, @Nullable String material, @Nullable String origin, @Nullable String careInstructions, @Nullable String sizeGuide, @Nullable Integer weightGrams, @Nullable Integer lengthCm, @Nullable Integer widthCm, @Nullable Integer heightCm)` (17 tham số)
  - ngắn: `create(UUID shopId, @Nullable UUID categoryId, String name, String slug, String description)` (5 tham số)

- [ ] **Step 1: Tạo migration `V57__drop_product_created_by.sql`**

```sql
-- product.created_by (V1) là dữ liệu ghi rồi chết: CatalogService gán userId khi tạo,
-- nhưng không có DTO/query/API nào đọc. Xoá cột + FK vô dụng.
-- Xem docs/superpowers/specs/2026-12-09-drop-product-created-by-design.md.
ALTER TABLE catalog.product DROP COLUMN created_by;
```

- [ ] **Step 2: Dọn `Product.java`**

- Xoá field `private @Nullable UUID createdBy;` (dòng 41).
- Factory dài: xoá tham số `@Nullable UUID createdBy` (dòng 90) và đối số `createdBy,` trong thân `new Product(...)` (dòng 103).
- Factory ngắn: xoá tham số `@Nullable UUID createdBy` (dòng 128), bỏ đối số cuối trong lời gọi `create(...)` delegate (dòng 134), đuôi `null, null, false, null×8` giảm từ 12 xuống 11 đối số.

- [ ] **Step 3: Dọn `CatalogService.java`**

Tại lời gọi `Product.create(...)` (dòng 213-232): xoá đối số `userId` (dòng 231). `userId` vẫn được dùng ở dòng 142 (permission) và 318 (audit) — giữ nguyên.

- [ ] **Step 4: Sửa các test gọi `Product.create`**

- Factory ngắn: bỏ đối số cuối (`ownerId` hoặc `null`) → 5 tham số. Áp dụng cho `ProductTest`, `ProductStockServiceUnitTest` (3 chỗ), `WishlistServiceTest`, `CartServiceTest`, `RevenueServiceIntegrationTest` (4 chỗ), `SellerPermissionEnforcementTest`, `DbAuditCleanupSchemaTest`.
- Factory dài (`ChatServiceUnitTest`, 3 chỗ): đuôi sau `ProductStatus.ACTIVE` giảm từ `null, null, false, null×9` (12) xuống 11 đối số.

- [ ] **Step 5: Chạy schema test thấy xanh**

Run: `./gradlew test --tests "com.minhnbnt.fashionstore.features.catalog.ProductSchemaTest"`
Expected: PASS.

- [ ] **Step 6: Chạy toàn bộ test suite**

Run: `./gradlew test`
Expected: BUILD SUCCESSFUL — toàn bộ xanh.

- [ ] **Step 7: Commit**

```bash
git add src/main/resources/db/migration/V57__drop_product_created_by.sql \
  src/main/java/com/minhnbnt/fashionstore/model/Product.java \
  src/main/java/com/minhnbnt/fashionstore/features/catalog/CatalogService.java \
  src/test/java/com/minhnbnt/fashionstore/features/catalog/ProductSchemaTest.java \
  src/test/java/com/minhnbnt/fashionstore/model/ProductTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/catalog/ProductStockServiceUnitTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/wishlist/WishlistServiceTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/cart/CartServiceTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/order/RevenueServiceIntegrationTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/shop/SellerPermissionEnforcementTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/shop/DbAuditCleanupSchemaTest.java \
  src/test/java/com/minhnbnt/fashionstore/features/chat/ChatServiceUnitTest.java \
  docs/superpowers/specs/2026-12-09-drop-product-created-by-design.md \
  docs/superpowers/plans/2026-12-09-drop-product-created-by.md
git commit -m "refactor: drop unused catalog.product.created_by column (V57)"
```
