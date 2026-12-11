# Drop `shop.approved_by` — Design (small change)

> 2026-12-09 (sau review): V57/V58/V59 đã gộp thành một file duy nhất
> `V57__drop_dead_columns.sql` — version trong tài liệu này đọc là V57.

Date: 2026-12-09

## Intent & why

`shop.shop.approved_by` (V1) cùng pattern "ghi rồi chết" với `product.created_by` (V57):
`Shop.approve(adminId)` gán adminId, nhưng `getApprovedBy()` không có caller nào — không DTO,
không query, không API trả ra ngoài. Thông tin "ai duyệt shop" vẫn đầy đủ ở
`shop_status_history` (với duyệt): `transition()` gọi `ShopStatusHistory.record(..., actorId, ...)`
kèm actorId của người bấm duyệt.

## Goals / non-goals

- **Goal:** drop cột `shop.shop.approved_by`; `Shop.approve()` thành no-arg; dọn constructor.
- **Non-goal:** giữ nguyên `approved_at` (mốc thời gian duyệt, chỉ yêu cầu bỏ approved_by).
- **Non-goal:** không đụng `shop_status_history` hay các cột audit khác.

## Approach

Cùng pattern V57: migration `V58` drop cột + schema test ghim (`ShopSchemaTest`) + xoá
field/param khỏi `Shop` (field, @PersistenceCreator param + assignment, `Shop.create`
positional), đổi 2 caller (`ShopService` lambda → `Shop::approve`, `ShopTest`).

Service signature `ShopService.approve(adminId, id)` giữ nguyên — adminId vẫn dùng cho
`transition` (khóa dòng, ghi history).

## Constraints

- Flyway chỉ thêm mới (`V58`), không sửa migration cũ. Data cũ trong cột mất vĩnh viễn — chấp nhận.
- `./gradlew test` xanh trước khi xong.
