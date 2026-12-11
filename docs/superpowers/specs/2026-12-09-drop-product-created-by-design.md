# Drop `product.created_by` — Design (small change)

> 2026-12-09 (sau review): V57/V58/V59 đã gộp thành một file duy nhất
> `V57__drop_dead_columns.sql` — version trong tài liệu này đọc là V57.

Date: 2026-12-09

## Intent & why

`catalog.product.created_by` (V1) là dữ liệu "ghi rồi chết": `CatalogService.createProduct`
truyền `userId` vào khi tạo product, nhưng **không có bất kỳ code nào đọc nó** — không DTO,
không query, không API trả ra ngoài. Cột chỉ thêm payload khi ghi và một FK vô dụng.

Yêu cầu: xoá hẳn cột này khỏi DB và khỏi entity.

## Goals / non-goals

- **Goal:** drop cột `catalog.product.created_by`; dọn sạch field/tham số tương ứng trong
  entity, service, test.
- **Non-goal:** không đụng tới các `created_by` khác (`shop_invitation`, `product_report`,
  `order_tracking_event`, `review_reply_template`, banned keyword...) — chúng có người dùng.
- **Non-goal:** không thêm cơ chế audit "ai tạo product" mới (nếu cần sau này sẽ làm change riêng).

## Approaches considered

1. **Drop cột + dọn code** (chọn): một migration `V57`, xoá field khỏi `Product`, sửa call
   sites và test. Sạch sẽ, đúng mục đích dọn rác.
2. **Chỉ ngừng ghi, giữ cột**: không xoá được gì trong DB, cột vẫn chết — mâu thuẫn với yêu cầu.
3. **Chuyển thông tin "ai tạo" sang `product_audit_log`**: thêm tính năng mới, ngoài phạm vi.

## Constraints

- Flyway migration chỉ thêm mới (V57), không sửa migration cũ.
- Data cũ trong cột bị mất vĩnh viễn khi drop — chấp nhận vì không ai đọc.
- `./gradlew test` phải xanh trước khi xong.

## Scope (files)

- `src/main/resources/db/migration/V57__drop_product_created_by.sql` (mới): `DROP COLUMN`.
- `src/main/java/com/minhnbnt/fashionstore/model/Product.java`: xoá field `createdBy` + tham số
  ở cả 2 factory `create(...)`.
- `src/main/java/com/minhnbnt/fashionstore/features/catalog/CatalogService.java`: bỏ đối số
  `userId` khi gọi `Product.create(...)`.
- Test gọi `Product.create` truyền `createdBy`: `ProductTest`, `WishlistServiceTest`,
  `CartServiceTest`, `RevenueServiceIntegrationTest`, `ChatServiceUnitTest`,
  `SellerPermissionEnforcementTest`, `DbAuditCleanupSchemaTest`, `ProductStockServiceUnitTest`.
- Docs: `docs/data.md` chỉ nhắc `created_by` như chính sách chung — giữ nguyên.

## What's left to the builder

- Nếu trong lúc sửa phát hiện thêm chỗ tham chiếu `product.created_by` (ví dụ schema test ghim
  FK), dọn luôn và ghi lại trong PR.
