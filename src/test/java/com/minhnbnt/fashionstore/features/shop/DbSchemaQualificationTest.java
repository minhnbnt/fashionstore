package com.minhnbnt.fashionstore.features.shop;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Source-scan invariant: every SQL reference to an app table must be schema-qualified.
 * Plain JUnit — no Spring context, walks {@code src/main/java} and {@code src/test/java}
 * relative to the Gradle project directory.
 *
 * <p>Scope: raw SQL in {@code JdbcClient} calls and {@code @Query} annotations, plus
 * {@code ::regclass} casts. Migration files are immutable history and out of scope;
 * {@code @Table} is checked separately once entities carry a schema.
 *
 * <p>Keywords are matched case-sensitively (uppercase, as SQL is written in this repo)
 * so prose in comments does not trigger false positives; a captured identifier must be
 * one of the 55 app tables to count as a violation.
 */
class DbSchemaQualificationTest {

    /**
     * The 55 app tables — source of truth: CREATE TABLE across V1..V53 minus
     * {@code product_review}, which V11 dropped. Must stay in sync with the
     * domain map in {@code docs/data.md}.
     */
    private static final Set<String> TABLES = Set.of(
        "address", "admin_config_audit", "ai_conversation", "ai_message", "banned_keyword",
        "cart", "cart_item", "category", "chat_conversation", "chat_message",
        "faq_item", "holiday_sync", "order_item", "orders", "order_status_history",
        "order_tracking_event", "product", "product_answer", "product_audit_log",
        "product_embedding", "product_image", "product_moderation_history",
        "product_question", "product_report", "product_variant",
        "province", "public_holiday", "return_evidence", "return_request",
        "review", "review_helpful", "review_media", "review_reply_template",
        "seller_settlement", "seller_withdrawal", "shop", "shop_decoration",
        "shop_follower", "shop_invitation", "shop_member", "shop_member_audit",
        "shop_role", "shop_status_history", "shop_visit_log",
        "site_banner", "site_page", "site_popup", "stock_movement", "system_setting",
        "upload", "user_notification", "user_profile", "user_status_history",
        "ward", "wishlist_item"
    );

    /** Keyword-prefixed table reference; a dotted target is already qualified. */
    private static final Pattern SQL_REF = Pattern.compile(
        "\\b(FROM|JOIN|INTO|UPDATE)\\s+([a-z_][a-z0-9_]*(?:\\.[a-z_][a-z0-9_]*)?)"
    );

    /** Unqualified {@code '<table>'::regclass} cast (a qualified one contains a dot and never matches). */
    private static final Pattern REGCLASS = Pattern.compile(
        "'\\s*([a-z_][a-z0-9_]*)\\s*'::regclass"
    );

    @Test
    void everyTableReferenceIsSchemaQualified() throws IOException {
        var violations = new ArrayList<String>();
        scan(Path.of("src", "main", "java"), violations);
        scan(Path.of("src", "test", "java"), violations);

        assertThat(violations)
            .as("unqualified app-table references (%d found)".formatted(violations.size()))
            .isEmpty();
    }

    private void scan(Path root, List<String> violations) throws IOException {
        if (Files.notExists(root)) {
            return;
        }
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(path -> path.toString().endsWith(".java"))
                .forEach(path -> scanFile(path, violations));
        }
    }

    private void scanFile(Path file, List<String> violations) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        for (var i = 0; i < lines.size(); i++) {
            checkSqlRef(file, i + 1, lines.get(i), violations);
            checkRegclass(file, i + 1, lines.get(i), violations);
        }
    }

    private void checkSqlRef(Path file, int lineNo, String line, List<String> violations) {
        var matcher = SQL_REF.matcher(line);
        while (matcher.find()) {
            var target = matcher.group(2);
            if (!target.contains(".") && TABLES.contains(target)) {
                violations.add(file + ":" + lineNo + ": " + line.strip());
            }
        }
    }

    private void checkRegclass(Path file, int lineNo, String line, List<String> violations) {
        var matcher = REGCLASS.matcher(line);
        while (matcher.find()) {
            violations.add(file + ":" + lineNo + ": " + line.strip());
        }
    }
}
