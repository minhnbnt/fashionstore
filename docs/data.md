# Data — model, DB, search, storage

## Spring Data JDBC aggregate

- 1 aggregate root = 1 repository: `Shop`, `Product`, `Category`, `Order`. Thành viên (`Variant`, `Image`, `Item`, `History`, `Member`) đi qua root, trừ 2 ngoại lệ có repo riêng vì query độc lập: `ShopMember` ("shop của tôi"), `OrderStatusHistory` (audit).
- Reference xuyên aggregate là **UUID trần**, không object. Không join lén qua object graph.
- Entity implement `Persistable<UUID>`, id sinh ở Java trong factory `create(...)` (`UUID.randomUUID()`), không trông chờ DB default trả về.
- Trạng thái dùng Java enum, tên trùng chữ hoa với CHECK constraint trong SQL. Đổi enum = sửa migration.
- Tiền VND: `BIGINT` (Java `Long`). Thời gian: `Instant`. `createdAt/updatedAt` set ở Java, trigger DB là backstop phủ mọi bảng có `updated_at` (từ V52; trước đây chỉ 4 bảng V1).
- Hành vi kiểm tra được bằng unit test thuần thì để trong entity (`order.confirm()`, `shop.approve()`). Cạnh tranh đồng thời (trừ kho) thì bằng SQL nguyên tử (`UPDATE ... WHERE stock >= qty`), không check in-memory.
- Multi-shop: mọi bảng product/order đều có `shop_id`, query luôn filter theo shop.
- ON DELETE một luật chung (V53): bảng tiền/chứng cứ (`seller_settlement`, `seller_withdrawal`, `return_request`) FK lên cha = `RESTRICT` — xoá shop/order không được cuốn sổ tiền và chứng cứ đi theo; member của aggregate (`order_item`, `order_status_history`, variant, image...) = `CASCADE` theo thiết kế (root là đơn vị xoá); actor ref nullable (`created_by`, `changed_by`...) = `SET NULL`; FK sang `upload` không ON DELETE ("vệ sĩ" cho consumer GC). Invariant ghim ở `DbAuditOnDeleteSchemaTest`.

## Schema đã chốt

- `V1__marketplace.sql`: user, shop (duyệt `PENDING` → `APPROVED`), catalog full variant (SKU unique theo shop), order COD 1-checkout-1-shop, CHECK toán học (`total = subtotal + shipping`), partial unique (1 OWNER/shop, 1 default variant).
- `V2__product_search.sql`: index BM25 (`idx_product_bm25`, xem Search).
- `V13__product_moderation.sql`: product thêm `BANNED` + `violation_type`/`status_reason` (lần gỡ gần nhất), bảng `product_moderation_history` (audit gỡ/khôi phục). Ban đầu merge về với version V10, đã đánh số lại thành V13 do trùng với `V10__wishlist.sql`.
- `V14__product_reports.sql`: `product_report` (USER/SYSTEM, OPEN → ACTION_TAKEN/DISMISSED; partial unique 1 báo cáo mở/người/sản phẩm, 1 cờ hệ thống mở/sản phẩm), `banned_keyword` (unique `lower(keyword)`).
- `V12__site_content.sql`: `site_banner`, `site_popup` (lịch chạy `starts_at`/`ends_at`, CHECK kết thúc sau bắt đầu), `site_page` (slug unique, `DRAFT`/`PUBLISHED`), `faq_item`; seed 5 trang chính sách + vài FAQ.
- `V15__admin_order_monitoring.sql`: ghi nhận bên hủy đơn (`BUYER`/`SELLER`/`ADMIN`) và index phục vụ màn giám sát toàn sàn.
- `V16__public_holiday.sql`: lịch nghỉ/ngày làm bù cho SLA đơn hàng + trạng thái đồng bộ Calendarific; seed lịch 2026–2027.
- `V28__seller_staff_management.sql`: `shop_invitation` thêm `invitee_id`/`revoked_at` + partial unique index `(shop_id, lower(email))` khi lời mời còn chờ; bảng `user_notification`; index audit. (Bảng `shop_invitation` + `shop_member.status` được tạo từ V8: `status TEXT DEFAULT 'ACTIVE'` với CHECK `status IN ('PENDING', 'ACTIVE', 'DEACTIVATED')`.)
- `V8__seller_center.sql` + `V9__shop_kyc.sql`: `shop_role` (permissions `TEXT[]`, `is_system`), `shop_member` (`role_id`, `status`), `shop_invitation`, `shop_member_audit`; KYC trên `shop`: `legal_name`, `id_number`, `id_issued_date`, `id_issued_place` + 5 cột giấy tờ. Cột key `*_key` (TEXT) được V37–V44 thay bằng 7 cột `*_upload_id` FK → `upload` (V39 drop key).
- `V51__rbac_permissions_enforce.sql`: thêm permission `SHOP_WRITE`, cấp cho role hệ thống "Quản lý (Manager)" — sửa chi tiết shop (tên/mô tả/logo/banner) chuyển từ check coarse OWNER/STAFF sang `requireShopPermission` (xem Authz).
- `V52__db_audit_cleanup.sql`: backstop trigger `set_updated_at` cho mọi bảng có cột `updated_at` (trước đây chỉ 4 bảng V1; `review.helpful_count` cập nhật raw SQL đã bị lệch); `shop.id_issued_date` `TEXT` → `DATE` (format API giữ dd/MM/yyyy, parse/format ở biên).
- `V53__db_audit_on_delete_policy.sql`: 6 FK từ bảng tiền/chứng cứ (`seller_settlement`, `seller_withdrawal`, `return_request`) đổi `CASCADE` → `RESTRICT` — xoá shop/order không mất sổ rút tiền và chứng cứ đổi trả. Luật đầy đủ xem bullet ON DELETE ở section aggregate.
- `V54__domain_schemas.sql`: 55 bảng app rời `public` vào 16 schema theo domain (xem section Domain schemas); tạo lại `enqueue_embed_job` với body qualified.
- `V55__cart_buyer_fk.sql`: `cart.buyer_id` (V4 chỉ có `UNIQUE`) bổ sung FK còn thiếu sang `user_profile` — finding 2026-12-06 mục 1: dọn giỏ mồ côi rồi thêm `fk_cart_buyer` `ON DELETE CASCADE` (cùng nhánh dữ liệu tạm với `wishlist_item`/`address`). Ghim ở `DbAuditYellowSchemaTest`.
- `V56__db_index_cleanup.sql`: rà index 2026-12-06 mục 3 — thêm `idx_review_buyer (buyer_id, updated_at DESC, created_at DESC)` cho "đánh giá của tôi" (trước đây seq scan vì không index nào dẫn đầu `buyer_id`), drop 7 index bị bao trọn prefix (`idx_review_product`, `idx_shop_audit_shop`, `idx_cart_item_cart`, `idx_wishlist_buyer`, `idx_variant_product`, `idx_chat_conversation_shop`, `idx_shop_role_shop`) theo cùng luật V31/V50. Ghim ở `DbIndexCleanupSchemaTest`.
- `V57__drop_dead_columns.sql`: gộp 3 lần dọn "ghi rồi chết" — drop `product.created_by` (không ai đọc), `shop.approved_by` (actor đã lưu trong `shop_status_history`), `shop.status`/`status_reason` (trùng dòng mới nhất của `shop_status_history`). Backfill cho shop cũ trước V6 (chưa có dòng history nào) dựng trail với timestamp thật đọc từ chính các cột sắp drop: dòng PENDING `created_at = COALESCE(submitted_at, created_at)`, dòng APPROVED `created_at = approved_at, changed_by = approved_by` (drop approved_at/submitted_at/approved_by sau cùng trong cùng file để backfill kịp đọc); `updated_at` chỉ best-effort cho mốc chưa từng có cột riêng (REJECTED/SUSPENDED) — ghim ở `ShopStatusBackfillMigrationTest` bằng seed 3 mốc tách bạch. Trạng thái shop hiện tại = dòng mới nhất của history, đọc qua `ShopCurrentStatusRepository`.
- `V57` (bổ sung 2026-12-10, cùng file): drop `identity.user_profile.status`/`status_reason` — derive từ `user_status_history` (không có dòng = ACTIVE; register không ghi history), đọc qua `UserCurrentStatusRepository`; guard lock/unlock chuyển từ entity `UserProfile` xuống `UserService`. Drop `shop.approved_at`/`submitted_at` — derive từ dòng APPROVED/PENDING mới nhất của `shop_status_history` (fragment `APPROVED_AT_SQL`/`SUBMITTED_AT_SQL`, `submitted_at` fallback `s.created_at` cho shop cũ trước V6); FIFO hàng đợi duyệt shop sort theo biểu thức derive.
- `V58__drop_transitive_fk_columns.sql`: drop 4 cột transitive-FK — `return_request.shop_id`/`buyer_id` (JOIN `orders.orders`; `order_id` FK RESTRICT nên order luôn tồn tại; 3 derived query của `ReturnRequestRepository` đổi sang `@Query` JOIN), `stock_movement.shop_id` (JOIN `product_variant`, cột `product_variant.shop_id` được giữ), `product_audit_log.shop_id` (JOIN `product`; response derive từ product). Ghim ở `DbTransitiveFkColumnsSchemaTest` (kể cả FK RESTRICT của `return_request.order_id`).
- `V60__drop_product_question_shop_id.sql`: drop `qna.product_question.shop_id` (transitive-FK của `catalog.product.shop_id`, product không đổi shop). Composite FK `(shop_id, product_id)` chết cùng cột mà nó là neo DUY NHẤT của `product_id`, nên migration dựng lại FK riêng `product_id → catalog.product(id) ON DELETE CASCADE`. Seller QNA derive shop qua JOIN `catalog.product` (`SellerQuestionRow.shopId`, `findShopIdByQuestionId`). Ghim ở `DbProductQuestionShopIdSchemaTest`.
- `V61__drop_order_milestone_columns.sql`: drop 4 mốc `orders.confirmed_at/shipped_at/delivered_at/cancelled_at` — derive từ `created_at` dòng `order_status_history` tương ứng (mọi transition kể cả auto-cancel/auto-complete đều ghi history). Đọc qua `OrderHistoryQueryRepository` (DTO) và CTE/EXISTS trong SQL stats + scheduler; partial index `idx_orders_delivered_unreceived` (V35) mất theo cột, scheduler vẫn đi `idx_orders_status_created`. GIỮ: `status`, `received_at`, bộ `cancel_*` (không derive được). Ghim ở `DbOrderMilestoneColumnsSchemaTest`.
- `V64__product_moderation_history_backfill.sql`: chỉ backfill, không drop — 5 path đổi `product.status` trước đây không ghi `product_moderation_history` (create, seller toggle, soft delete, bulk toggle, bulk delete) đã được vá ghi đủ (create ghi dòng anchor `from = to`); backfill 1 dòng anchor cho sản phẩm chưa có dòng nào. `product.status`/`status_reason`/`violation_type` GIỮ (14 chỗ SQL filter + BM25/image search). Coverage test ở `ProductModerationHistoryCoverageTest`.
- `V37__upload_centralization.sql` + `V38`–`V44`: tập trung file vào bảng `upload` — backfill dedupe key từ 16 cột/mảng của 12 bảng, thay cột key bằng `*_upload_id` FK (avatar, KYC, product media/video/garment, banner/popup, chat, review, return evidence); queue pgmq `upload_gc` + trigger producer (chi tiết mục S3 / file).
- `V48__shipping_fee_settings.sql`: thêm key `shipping.base_fee` (30000) + `shipping.extra_item_fee` (0) vào `system_setting`. Từ đây `orders.shipping_fee` do server tính (`ShippingFeeService`, công thức ở `docs/cart.md` #85a), client không gửi phí ship nữa.
- `V65__vietqr_escrow_payment.sql`: thêm schema `payment` với cấu hình cổng thanh toán `payment_gateway` (`COD`, `VIETQR`), phiên giao dịch `payment_transaction` + bảng liên kết `payment_transaction_order` hỗ trợ thanh toán gộp nhiều shop 1 mã VietQR, mở rộng `orders` (`AWAITING_PAYMENT`, `VIETQR`, `PAID`/`REFUND_PENDING`/`REFUNDED`, `payment_expires_at`, `placed_at`), và mở rộng `seller_settlement.status` thêm `CANCELLED` (cơ chế Escrow thu 5% phí sàn khi khách xác nhận nhận hàng). Unique `(order_id)` của `seller_settlement` đã có từ V49 của master (`uq_seller_settlement_order`) nên không tạo lại.
- `V66__shop_vouchers.sql`: thêm `shop.shop_voucher` + `shop.shop_voucher_product` (mã giảm giá theo shop, PUBLIC/PRIVATE, giới hạn lượt dùng toàn cục/theo buyer), mở rộng `orders` (`voucher_id`, `voucher_code`, `discount_amount` + CHECK `orders_total_math_check`). Ghim ở `DbDomainSchemaTest`/`DbSchemaQualificationTest` (pin trong `DomainSchemas`).
- `V70__buyer_wallet.sql`: thêm `payment.buyer_wallet`, `payment.refund_request`, `payment.buyer_wallet_transaction`, `payment.buyer_withdrawal` (ví người mua, sổ cái, rút tiền tối thiểu 50.000đ, hàng đợi hoàn tiền); backfill idempotent `refund_request` trạng thái `PENDING` từ giao dịch `refund_status = 'PENDING'` và đơn COD `REFUND_PENDING` có `return_request` `COMPLETED` (không tự động cộng tiền ví).
- Repository Spring Data JDBC: derived query sắp nhiều cột (`OrderByAAscBAsc`) làm AOT repository sinh code không compile được → viết `@Query` SQL tay.

## Domain schemas (V54)

67 bảng app nằm trong 17 schema theo domain, khớp 1:1 với packages `features/*` và `dto/*`. Bản đồ pin một nguồn ở `DomainSchemas` (test), guard bởi 2 test:

| Schema | Bảng |
|---|---|
| identity | address, user_profile, user_status_history |
| shop | shop, shop_decoration, shop_follower, shop_invitation, shop_member, shop_member_audit, shop_role, shop_status_history, shop_visit_log, seller_settlement, seller_withdrawal, shop_voucher, shop_voucher_product, admin_voucher |
| payment | payment_gateway, payment_transaction, payment_transaction_order, payment_transfer, buyer_wallet, buyer_wallet_transaction, buyer_withdrawal, refund_request |
| catalog | category, product, product_audit_log, product_embedding, product_image, product_moderation_history, product_variant, stock_movement |
| orders | orders, order_item, order_status_history, order_tracking_event, return_request, return_evidence |
| review | review, review_helpful, review_media, review_reply_template |
| qna | product_question, product_answer, product_report |
| cart | cart, cart_item |
| wishlist | wishlist_item |
| chat | chat_conversation, chat_message |
| ai | ai_conversation, ai_message, banned_keyword |
| notification | user_notification |
| upload | upload |
| location | province, ward |
| holiday | public_holiday, holiday_sync |
| content | site_banner, site_page, site_popup, faq_item |
| settings | system_setting, admin_config_audit |

Luật qualification (từ V54):

- Mọi SQL tham chiếu bảng app phải schema-qualified — runtime query lẫn DDL. V55+ tạo bảng viết `CREATE TABLE <domain>.<t> ...`. Không dùng `search_path` — SQL tự đọc tự hiểu, không phụ thuộc session config.
- Ngoài 17 domain: `flyway_schema_history` (`public`), extension `vector`/`pg_textsearch` (`public`), `pgmq` + các queue (schema riêng) — extension gắn database, không theo bảng.
- V1..V53 bất khả xâm: bảng sinh ra ở `public`, V54 dời. Body plpgsql resolve tên bảng lúc **fire** — hàm `enqueue_embed_job` (V46) đọc `upload` unqualified nên được V54 tạo lại với body qualified; `set_updated_at` (V1) chỉ đụng `NEW`, `enqueue_upload_gc` (V37) chỉ gọi `pgmq` nên giữ nguyên.
- Guard kép: `DbSchemaQualificationTest` quét mã nguồn (cấm SQL thiếu prefix; seed của 9 migration-replay test được phép `public.` vì chúng cố ý thao tác trạng thái pre-V54) + `DbDomainSchemaTest` đối chiếu `information_schema` (đủ 61 bảng đúng schema, `public` không còn bảng app — bắt luôn pin stale kiểu `product_review` đã bị V11 drop).

## Authz seller — luật phân quyền

Một nguồn sự thật, enforce tập trung ở `ShopAccessChecker` (design seller-staff-management 2026-10-24 §3.2, rbac-fixes 2026-10-25 §2.1.4):

- **Capability** — "được làm việc X": `requireShopPermission(...)` dựa trên `shop_role.permissions` (`V51` thêm `SHOP_WRITE` cho sửa chi tiết shop). OWNER được mọi quyền, STAFF fail closed (`role_id` NULL → 0 quyền).
- **Structural** — "việc của chủ shop, không cấp cho nhân viên được": `requireShopRole(userId, shopId, OWNER)` (quản trị nhân sự, vai trò, lời mời, audit log, KYC, đóng shop).
- **Membership** — "member ACTIVE của shop": `requireShopMember(...)` cho việc mọi thành viên xem được (`my-permissions`, `listRoles`, `listMembers`, xem trang trí).
- Cấm dùng `requireShopRole(OWNER, STAFF)` làm cổng capability — nó chỉ đọc cột `shop_member.role` nên cho mọi STAFF qua bất kể vai trò được gán.
- Message phân biệt nguyên nhân: member ACTIVE mà role không cấp quyền → `"Insufficient shop permission"`; không phải member / đã `DEACTIVATED` → `"Not a member of this shop"`.

## Search BM25 (pg_textsearch)

- Index partial `WHERE status = 'ACTIVE'`, `text_config = 'simple'` (stock PG không có stemmer tiếng Việt).
- Query bắt buộc `to_bm25query('...', 'idx_product_bm25')` với tên index tường minh + `WHERE status = 'ACTIVE'`, không thì planner bỏ qua index.
- Lọc boolean kết hợp xếp hạng thì `SET LOCAL default_text_search_config = 'simple'` trước.
- `simple` không unaccent: gõ "ao" không ra "áo". Search trả đủ kết quả xếp hạng, **không ngưỡng cắt** — frontend hiện theo đúng thứ tự rank.
- Liệt kê sản phẩm trang chủ: chưa có endpoint list, UI dùng `search` với từ khóa mặc định.

## S3 / file

- **File tập trung vào entity `upload`** (từ `V37__upload_centralization.sql` + FK V38–V44): bảng nghiệp vụ KHÔNG còn cột key — mọi cột media là `*_upload_id` UUID FK → `upload(id, s3_key UNIQUE, content_type, created_at)`. `upload.s3_key` là chỗ duy nhất chứa key; DB không lưu URL.
- Presign upload: `POST /api/uploads/presign` tạo row `upload` ngay, trả `{uploadId, uploadUrl, publicUrl, expiresAt}` — **không trả key**. `purpose` (`media` mặc định | `kyc`) quyết định prefix: `kyc` đặt key dưới `kyc/` riêng tư; `media` ở gốc bucket. `S3Storage.presign` dùng `S3Presigner` (PUT).
- **Presigner ký theo `s3.public-base-url`** (`S3_PUBLIC_BASE_URL`), không phải `s3.endpoint`: cả `uploadUrl` (PUT) lẫn presigned GET KYC là URL browser gọi trực tiếp. `s3.endpoint` chỉ dành cho thao tác server-side của `S3Client` — hai property trỏ cùng gateway versitygw, khác đường đi (internal vs public). Ghim bởi `S3PresignEndpointConfigTest`.
- Bucket policy: đọc ẩn danh chỉ áp gốc bucket; **Deny ẩn danh trên `kyc/*`** (`S3Config` put idempotent lúc boot, kiểm chứng bởi `S3KycPolicyIntegrationTest` trên versitygw thật). `headBucket` → thiếu thì tạo bucket.
- Response nghiệp vụ trả **URL hoàn chỉnh** do `S3UrlService` build — media public path-style `http://localhost:9000/fashionstore/{key}`, giấy tờ KYC trả presigned GET TTL 15 phút (`s3.kyc-url-ttl`, mặc định `PT15M`). Frontend không ghép URL tay, không nhìn thấy key.
- Cập nhật field media = "always state intent": echo `uploadId` cũ = giữ nguyên, id mới = thay, **null = xoá** (JSON không phân biệt absent/explicit null). Xoá garment khi try-on đang bật bị chặn 400.
- SDK gửi checksum mặc định bị một số S3-compatible gateway từ chối (`Invalid payload signature`): `S3Client` cấu hình `requestChecksumCalculation(WHEN_REQUIRED)` — xem `S3Config.java`.
- GC rác upload — **producer** (`V37__upload_centralization.sql`): trigger `trg_upload_gc` sau mỗi INSERT vào `upload` đẩy message `{upload_id, s3_key}` vào pgmq queue `upload_gc` với delay 24h (`pgmq.send(..., 86400)` — row presign mà client không PUT, hoặc media bị null = xoá là rác có chủ đích). Backfill V37 cũng bắn message cho cả row cũ — vô hại, message nằm chờ. Message mang cả `s3_key` để consumer xoá được object kể cả khi row `upload` đã bị xoá trước đó.
- **Consumer GC**: Node worker `apps/upload-gc-worker` (fashionstore-node) đọc `upload_gc`: với message đã visible, gọi `upload.upload_is_referenced(upload_id)` (V69, check FK từ mọi bảng nghiệp vụ) → còn tham chiếu thì chỉ ack; không thì xoá row `upload.upload` trước → xoá object S3 theo `s3_key` trong message → `pgmq.delete('upload_gc', msg_id)` ack. FK thật là "vệ sĩ": DELETE row đang bị tham chiếu nổ constraint (23503 → worker coi như còn tham chiếu, không xoá S3), không xoá nhầm file đang dùng. Ngoại lệ cố ý: `catalog.product_embedding.upload_id` (V46, ON DELETE SET NULL) không tính là tham chiếu. Hạn chế v1: message chỉ bắn lúc INSERT — media bị detach sau khi message đã ack (referenced ở mốc +24h) thì không có message mới, orphan nằm lại tới sweep job sau này.

## Demo seed (dev-only)

- `infrastructure/DemoSeeder` chạy lúc boot khi `app.demo-seed=true` (bật trong `config/springboot.yml` local, mặc định tắt nên production không dính).
- Idempotent: skip khi shop slug `net-lab` đã tồn tại. Reset: `DELETE FROM shop WHERE slug = 'net-lab';` (cascade kéo product/variant/image).
- Nội dung: 1 shop APPROVED, 5 category, 9 product ACTIVE (giá/tồn thật, 1 món hết hàng demo), ảnh picsum tự tải + up S3 (lỗi thì warn + bỏ qua, UI rớt placeholder).
- Search test tay gõ **có dấu** ("áo" là keyword mặc định của Home).

## Test DB

- Testcontainers dùng image Postgres của project (`ghcr.io/minhnbnt/postgresql:latest`, có sẵn `pg_textsearch`), khai `asCompatibleSubstituteFor("postgres")` — xem `TestcontainersConfiguration.java`. Không đổi về `postgres:*-alpine`, migration V2 sẽ nổ.
