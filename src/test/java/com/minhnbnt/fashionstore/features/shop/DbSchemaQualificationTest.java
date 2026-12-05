package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.test.DomainSchemas;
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
 * Source-scan invariant: every SQL reference to an app table must name its
 * domain schema explicitly (V54 layout, map pinned in {@link DomainSchemas}).
 * Plain JUnit — no Spring context, walks {@code src/main/java} and
 * {@code src/test/java} relative to the Gradle project directory.
 *
 * <p>Rules:
 * <ul>
 *   <li>keyword-prefixed table references must be dotted with a domain schema
 *       (system schemas of extensions are the only other legal prefix);</li>
 *   <li>regclass casts must be qualified the same way;</li>
 *   <li>every {@code @Table} annotation must carry a {@code schema} attribute
 *       (checked on a single line — keep the annotation on one line).</li>
 * </ul>
 *
 * <p>Keywords are matched case-sensitively (uppercase, as SQL is written in this
 * repo) so prose in comments does not trigger false positives; a captured
 * identifier must be one of the 55 app tables to count as a violation.
 * Migration files are immutable history and out of scope.
 */
class DbSchemaQualificationTest {

    /**
     * Schemas owned by extensions/system — legal prefixes that are not domains.
     * {@code pgmq} holds its queues; the others hold extension objects.
     */
    private static final Set<String> SYSTEM_SCHEMAS = Set.of("pg_catalog", "information_schema", "pgmq");

    /** Keyword-prefixed table reference; the target may be dotted (schema.table) or bare. */
    private static final Pattern SQL_REF = Pattern.compile(
        "\\b(FROM|JOIN|INTO|UPDATE)\\s+([a-z_][a-z0-9_]*(?:\\.[a-z_][a-z0-9_]*)?)"
    );

    /** Unqualified {@code '<table>'::regclass} cast (never matches a dotted one). */
    private static final Pattern REGCLASS = Pattern.compile(
        "'\\s*([a-z_][a-z0-9_]*)\\s*'::regclass"
    );

    /** Qualified cast {@code '<schema>.<table>'::regclass}. */
    private static final Pattern REGCLASS_QUALIFIED = Pattern.compile(
        "'\\s*([a-z_][a-z0-9_]*)\\.([a-z_][a-z0-9_]*)\\s*'::regclass"
    );

    /** Entity-to-table mapping annotation; its arguments are checked for a schema attribute. */
    private static final Pattern TABLE_ANNOTATION = Pattern.compile(
        "@Table\\s*\\(([^)]*)\\)"
    );

    /**
     * Migration-replay tests deliberately address the pre-V54 state (migrate to an
     * old version, seed, migrate to latest): their seed SQL runs while the app tables
     * still live in the public schema, so a public prefix is correct there. Everything
     * else in these files (post-migrate assertions) must use domain schemas — a public
     * reference against the migrated state fails at runtime anyway.
     */
    private static final Set<String> PRE_V54_STATE_TESTS = Set.of(
        "UploadCentralizationMigrationTest.java", "ProductUploadMigrationTest.java",
        "ProductEmbeddingMigrationTest.java", "ReviewMediaUploadMigrationTest.java",
        "ReturnEvidenceUploadMigrationTest.java", "SiteContentUploadMigrationTest.java",
        "ChatMessageUploadMigrationTest.java", "UserProfileAvatarMigrationTest.java",
        "ShopKycUploadMigrationTest.java"
    );

    @Test
    void everyTableReferenceIsSchemaQualified() throws IOException {
        var violations = new ArrayList<String>();
        scan(Path.of("src", "main", "java"), violations);
        scan(Path.of("src", "test", "java"), violations);

        assertThat(violations)
            .as("unqualified or wrongly-schema-qualified app-table references (%d found)".formatted(violations.size()))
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
            var lineNo = i + 1;
            var line = lines.get(i);
            checkSqlRef(file, lineNo, line, violations);
            checkRegclass(file, lineNo, line, violations);
            checkTableAnnotation(file, lineNo, line, violations);
        }
    }

    private void checkSqlRef(Path file, int lineNo, String line, List<String> violations) {
        var matcher = SQL_REF.matcher(line);
        while (matcher.find()) {
            var target = matcher.group(2);
            if (target.contains(".")) {
                requireLegalPrefix(file, lineNo, line, target, violations);
            } else if (DomainSchemas.TABLE_DOMAIN.containsKey(target)) {
                violations.add(file + ":" + lineNo + ": " + line.strip());
            }
        }
    }

    private void checkRegclass(Path file, int lineNo, String line, List<String> violations) {
        var bare = REGCLASS.matcher(line);
        while (bare.find()) {
            violations.add(file + ":" + lineNo + ": " + line.strip());
        }
        var qualified = REGCLASS_QUALIFIED.matcher(line);
        while (qualified.find()) {
            var table = qualified.group(2);
            if (DomainSchemas.TABLE_DOMAIN.containsKey(table)) {
                requireLegalPrefix(file, lineNo, line, qualified.group(1) + "." + table, violations);
            }
        }
    }

    private void checkTableAnnotation(Path file, int lineNo, String line, List<String> violations) {
        var matcher = TABLE_ANNOTATION.matcher(line);
        while (matcher.find()) {
            if (!matcher.group(1).contains("schema")) {
                violations.add(file + ":" + lineNo + ": " + line.strip());
            }
        }
    }

    private void requireLegalPrefix(Path file, int lineNo, String line, String target, List<String> violations) {
        var prefix = target.substring(0, target.indexOf('.'));
        if (prefix.equals("public") && PRE_V54_STATE_TESTS.contains(file.getFileName().toString())) {
            return;
        }
        if (!DomainSchemas.DOMAINS.contains(prefix) && !SYSTEM_SCHEMAS.contains(prefix)) {
            violations.add(file + ":" + lineNo + ": " + line.strip());
        }
    }
}
