package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.test.DomainSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live-database invariant for the domain schema layout (V54), checked against
 * {@code information_schema} — never against a hand-maintained scan of the
 * migration files (the {@code product_review} lesson: V11 already dropped it).
 *
 * <ul>
 *   <li>every pinned table exists in exactly its pinned domain schema — a stale
 *       pin (table dropped by an old migration) fails here, not mid-migration;</li>
 *   <li>domain schemas hold nothing beyond the pinned set — a new table created
 *       outside its domain (or pinned nowhere) fails;</li>
 *   <li>no app table remains in {@code public}.</li>
 * </ul>
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DbDomainSchemaTest {

    private static final Set<String> SYSTEM_SCHEMAS = Set.of("pg_catalog", "information_schema");

    @Autowired
    private JdbcClient jdbc;

    private record TableRef(String schema, String name) {

        private String key() {
            return schema + "." + name;
        }
    }

    private Set<TableRef> allTables() {
        return jdbc.sql("""
                SELECT table_schema, table_name
                FROM information_schema.tables
                WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
                """)
            .query((rs, rowNum) -> new TableRef(rs.getString(1), rs.getString(2)))
            .set();
    }

    @Test
    void everyPinnedTableLivesInItsDomainSchema() {
        var actualKeys = allTables().stream()
            .map(TableRef::key)
            .collect(Collectors.toSet());

        var missing = DomainSchemas.TABLE_DOMAIN.entrySet().stream()
            .map(entry -> entry.getValue() + "." + entry.getKey())
            .filter(key -> !actualKeys.contains(key))
            .sorted()
            .toList();

        assertThat(missing)
            .as("pinned tables not found at their pinned schema")
            .isEmpty();
    }

    @Test
    void domainSchemasHoldNothingBeyondThePin() {
        var unexpected = allTables().stream()
            .filter(table -> DomainSchemas.DOMAINS.contains(table.schema()))
            .filter(table -> !DomainSchemas.TABLE_DOMAIN.containsKey(table.name())
                || !DomainSchemas.TABLE_DOMAIN.get(table.name()).equals(table.schema()))
            .map(TableRef::key)
            .sorted()
            .toList();

        assertThat(unexpected)
            .as("tables in domain schemas that are unpinned or pinned elsewhere")
            .isEmpty();
    }

    @Test
    void noAppTableRemainsInPublic() {
        var leftovers = allTables().stream()
            .filter(table -> table.schema().equals("public"))
            .filter(table -> DomainSchemas.TABLE_DOMAIN.containsKey(table.name()))
            .map(TableRef::key)
            .sorted()
            .toList();

        assertThat(leftovers)
            .as("app tables still living in public")
            .isEmpty();
    }
}
