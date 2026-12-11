# DB Domain Schemas Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (native, đã chốt với user "bạn làm nhé"). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Gom 55 bảng từ `public` vào 16 PG schema theo domain + qualification toàn bộ SQL (explicit, không search_path) + gom package `model/` phẳng theo domain.

**Architecture:** 3 PR độc lập, mỗi PR suite xanh: (1) qualification no-op sang `public.<table>` + lint test quét mã nguồn; (2) V54 dời bảng + `@Table(schema=...)` + retarget prefix + invariant test đối chiếu DB sống; (3) `git mv` model → `model/<domain>`.

**Tech Stack:** Flyway V54, Spring Data JDBC `@Table(schema=...)` (attribute chuẩn, verified), JUnit source-scan lint (không Spring), Testcontainers (image project `ghcr.io/minhnbnt/postgresql:latest` — KHÔNG đổi).

**Spec:** hội thoại 2026-12-05 — user chốt approach B (explicit qualification), bản đồ 55 bảng/16 schema, V11 đã drop `product_review` (stale duy nhất, không rename/view/sequence/SERIAL, không SQL ngoài .java).

## Global Constraints

- AGENTS.md: cấm ternary; entity cấm `@Data`/`@Setter`/`@EqualsAndHashCode`; exception/message tiếng Anh; Testcontainers dùng image Postgres của project; `./gradlew test` xanh mới xong việc.
- CẤM sửa migration V1–V53 (checksum Flyway). V54+ DDL luôn schema-qualified.
- CẤM commit: `compose.yml`, `config/springboot.yml`, `src/test/resources/junit-platform.properties`, `data_bak/`, plan file này (giữ untracked).
- 3 extension `vector`, `pg_textsearch` (public) + `pgmq` (schema riêng) KHÔNG đụng. `flyway_schema_history` ở lại `public`.
- Commit chỉ file agent sửa. PR per batch, user merge.

## Bản đồ 55 bảng → 16 schema (dữ liệu chốt, pin trong test)

| Schema | Bảng |
|---|---|
| identity (3) | address, user_profile, user_status_history |
| shop (11) | shop, shop_decoration, shop_follower, shop_invitation, shop_member, shop_member_audit, shop_role, shop_status_history, shop_visit_log, seller_settlement, seller_withdrawal |
| catalog (8) | category, product, product_audit_log, product_embedding, product_image, product_moderation_history, product_variant, stock_movement |
| orders (6) | order_item, order_status_history, order_tracking_event, orders, return_evidence, return_request |
| review (4) | review, review_helpful, review_media, review_reply_template |
| qna (3) | product_answer, product_question, product_report |
| cart (2) | cart, cart_item |
| wishlist (1) | wishlist_item |
| chat (2) | chat_conversation, chat_message |
| ai (3) | ai_conversation, ai_message, banned_keyword |
| notification (1) | user_notification |
| upload (1) | upload |
| location (2) | province, ward |
| holiday (2) | holiday_sync, public_holiday |
| content (4) | faq_item, site_banner, site_page, site_popup |
| settings (2) | admin_config_audit, system_setting |

## Review Focus

- Sót ref unqualified không có test phủ → runtime `relation does not exist` ở endpoint nào đó. Ghim: lint test (PR1) + full suite.
- Bảng pin nhưng DB không có (stale kiểu product_review) → V54 nổ trên DB mới. Ghim: `DbDomainSchemaTest` assert DB set == pin set (PR2).
- `@Table` sót schema → CRUD entity im lặng sai schema. Ghim: lint check `@Table` phải có `schema=` (PR2).
- V1–V53 bị đụng → checksum mismatch DB đang sống. Ghim: bước verify diff cuối PR2 chỉ thêm V54 mới.
- Prose/comment gây false positive lint → nhiễu che violation thật. Ghim: pattern chỉ bắt khi identifier ∈ 55 bảng; allowlist (nếu cần) là constant có lý do trong test.

---

## PR 1 — Qualification no-op (nhánh `feature/db-qualify-table-refs`)

### Task 1: Lint test `DbSchemaQualificationTest` (RED)

**Files:**
- Test: `src/test/java/com/minhnbnt/fashionstore/features/shop/DbSchemaQualificationTest.java` (đặt cạnh các `DbAudit*SchemaTest`)

**Interfaces:**
- Produces: plain JUnit (không Spring/Testcontainers), constant `TABLES` = 55 tên bảng. Hàm scan `src/main/java` + `src/test/java` (walk từ `user.dir`), regex:
  - SQL ref: `\b(FROM|JOIN|INTO|UPDATE)\s+([a-z_][a-z0-9_]*(\.[a-z_][a-z0-9_]*)?)` — capture có dấu chấm → hợp lệ; không chấm và ∈ TABLES → violation.
  - regclass: `'([a-z_][a-z0-9_]*)'::regclass` không chứa `.` → violation.
  - Report violation: `file:line: <text>`, assert empty.

- [ ] Step 1: viết test theo spec trên
- [ ] Step 2: chạy → FAIL, liệt kê ~700 violation (khoảng 42 file main + 38 file test)
- [ ] Step 3: đọc danh sách violation, xác nhận không pattern lạ ngoài dự kiến (nếu có, chặn lại bàn trước khi transform)

### Task 2: Transform `public.<table>` (lint GREEN)

**Files:**
- Modify: toàn bộ file bị lint chỉ điểm (không đụng `db/migration/`)
- Script: python3 transform dùng CÙNG regex với lint (thay `<t>` → `public.<t>` khi identifier ∈ TABLES), chạy xong xoá script

- [ ] Step 1: transform, chạy lint → PASS
- [ ] Step 2: spot-check 5 file: `ShopStatsRepository`, `ProductSearchRepository`, `DemoSeeder`, `OrderAdminQueryRepository`, 1 test có regclass
- [ ] Step 3: `./gradlew test` full → BUILD SUCCESSFUL (~2.5 phút)
- [ ] Step 4: commit (chỉ file đã sửa; plan file KHÔNG commit) → push → `gh pr create` base master

## PR 2 — V54 dời schema (nhánh `feature/db-domain-schemas`, từ master sau merge PR1)

### Task 3: Invariant DB sống `DbDomainSchemaTest` (RED)

**Files:**
- Test: `src/test/java/com/minhnbnt/fashionstore/features/shop/DbDomainSchemaTest.java` (`@SpringBootTest` + `@Import(TestcontainersConfiguration.class)`, pattern `DbAuditOnDeleteSchemaTest`)

**Assertions:**
- Pin map 55 bảng → schema (bảng trên); query `information_schema.tables` (loại trừ `pg_catalog`, `information_schema`):
  1. mỗi bảng pin phải tồn tại đúng schema pin (bắt stale: bảng pin mà DB không có → RED)
  2. trong 16 domain schema không được có bảng nào ngoài pin
  3. `public` chỉ được chứa `flyway_schema_history`

- [ ] Step 1: viết test → chạy → FAIL (mọi bảng đang ở `public`)

### Task 4: V54 + retarget (GREEN)

**Files:**
- Create: `src/main/resources/db/migration/V54__domain_schemas.sql` — 16 `CREATE SCHEMA IF NOT EXISTS` + 55 `ALTER TABLE public.<t> SET SCHEMA <domain>;` + comment luật (extensions/public/flyway không đụng; V55+ DDL qualified)
- Modify: 47 entity `@Table("x")` → `@Table(schema = "<domain>", name = "x")` (domain theo bản đồ)
- Modify: retarget toàn bộ `public.<t>` → `<domain>.<t>` (script cùng regex; regclass `'public.x'` → `'<domain>.x'` — 6 chỗ)
- Modify: lint test — prefix `public.` cho 55 bảng thành violation; thêm check `@Table(` không có `schema =` → violation
- Modify: `docs/data.md` — section mới: bản đồ domain, luật qualification (runtime SQL + DDL V55+ qualified; V1–V53 bất khả xâm; extensions/flyway_history ở public)

- [ ] Step 1: viết V54 + docs; chạy `DbDomainSchemaTest` → PASS
- [ ] Step 2: retarget code + `@Table` + update lint; lint → PASS
- [ ] Step 3: `./gradlew test` full → BUILD SUCCESSFUL
- [ ] Step 4: verify `git diff master` không đụng file nào trong `db/migration/` ngoài V54 mới
- [ ] Step 5: commit → push → PR

## PR 3 — Gom `model/` (nhánh `feature/model-domain-packages`, từ master sau merge PR2)

### Task 5: model/<domain> (84 file)

**Files:**
- Modify: `src/main/java/com/minhnbnt/fashionstore/model/**` → `model/<domain>/**` (16 package khớp bản đồ); domain của entity lấy trực tiếp từ `@Table(schema=...)` của PR2; enum/helper theo feature sử dụng nó (grep usage nếu không rõ)

- [ ] Step 1: `git mv` từng file + sửa `package` + cập nhật import ở mọi nơi tham chiếu (script python cho import)
- [ ] Step 2: `./gradlew test` full → BUILD SUCCESSFUL
- [ ] Step 3: commit → push → PR
