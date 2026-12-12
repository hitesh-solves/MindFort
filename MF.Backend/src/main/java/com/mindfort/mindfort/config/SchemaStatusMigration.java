package com.mindfort.mindfort.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.List;
import java.util.Locale;

/**
 * Repairs schema drift on the persisted H2 database.
 *
 * <p>Hibernate (6.2+/7.x) creates <em>native</em> {@code ENUM} columns for
 * {@code @Enumerated(EnumType.STRING)} attributes. H2 stores the allowed labels inside the
 * column type, and {@code ddl-auto=update} never extends an existing enum's label list. So
 * once a Java status enum gains a new constant (e.g. {@code CREATED}, {@code SENT},
 * {@code EXPIRED}, {@code REMOVAL_PENDING}), every write using that new value fails with
 * H2 error 22030 ("Value not permitted for column"), which Spring turns into
 * {@code DataIntegrityViolationException} and the API reports as an HTTP 409
 * "A conflicting record already exists." — exactly the re-invitation failure users hit.
 *
 * <p>This runner converts those legacy enum columns to plain {@code VARCHAR} once, keeping
 * every existing row (no data is deleted). New databases never create enum columns because
 * the entities pin {@code columnDefinition = "varchar(32)"}.
 *
 * <p>It also backfills columns that {@code ddl-auto=update} cannot add: Hibernate emits
 * {@code ALTER TABLE ... ADD COLUMN c BIGINT NOT NULL} with no default, and H2 rejects a
 * NOT NULL column on a table that already has rows (error 23502). Hibernate logs that failure
 * and keeps starting, so the field is silently unmapped and every read of the entity then
 * fails with {@code JdbcSQLSyntaxErrorException: Column "..." not found} (HTTP 500). Adding
 * those columns here with an explicit DEFAULT makes the alter succeed and backfills existing
 * rows, so the table converges without deleting data.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaStatusMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaStatusMigration.class);

    /** (table, column) pairs that carry a lifecycle status enum. */
    private static final List<String[]> TARGET_COLUMNS = List.of(
            new String[]{"email_invitations", "status"},
            new String[]{"friend_invitations", "status"},
            new String[]{"approval_requests", "status"}
    );

    /**
     * (table, column, column definition) triples for columns Hibernate cannot add on an
     * existing table because they are NOT NULL without a default. The DEFAULT both lets the
     * ALTER succeed and backfills pre-existing rows with a safe value.
     */
    private static final List<String[]> REQUIRED_COLUMNS = List.of(
            new String[]{"user_preferences", "rule_version", "BIGINT DEFAULT 1 NOT NULL"},
            new String[]{"user_preferences", "uninstall_disable_wait_minutes", "INT DEFAULT 1440 NOT NULL"}
    );

    private final JdbcTemplate jdbc;

    public SchemaStatusMigration(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String[] target : TARGET_COLUMNS) {
            migrate(target[0], target[1]);
        }
        for (String[] column : REQUIRED_COLUMNS) {
            ensureColumn(column[0], column[1], column[2]);
        }
    }

    private void ensureColumn(String table, String column, String definition) {
        if (!tableExists(table) || currentDataType(table, column) != null) {
            return;
        }
        try {
            jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
            log.warn("[MindFort Schema] Added missing column {}.{} ({}); existing rows were "
                    + "backfilled with the default value. Data was preserved.", table, column, definition);
        } catch (Exception ex) {
            log.error("[MindFort Schema] Could not add missing column {}.{} ({}). Reads of this "
                    + "entity will fail until the column exists.", table, column, ex.getClass().getSimpleName());
        }
    }

    private boolean tableExists(String table) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_NAME) = UPPER(?)",
                    Integer.class, table);
            return count != null && count > 0;
        } catch (Exception ex) {
            log.debug("[MindFort Schema] Could not check existence of table {} ({})", table, ex.getClass().getSimpleName());
            return false;
        }
    }

    private void migrate(String table, String column) {
        String dataType = currentDataType(table, column);
        if (dataType == null) {
            return; // table/column not present yet — nothing to repair
        }
        if (!dataType.toUpperCase(Locale.ROOT).contains("ENUM")) {
            return; // already a text column
        }
        try {
            jdbc.execute("ALTER TABLE " + table + " ALTER COLUMN " + column + " SET DATA TYPE VARCHAR(32)");
            log.warn("[MindFort Schema] Repaired drift: {}.{} was a native ENUM and is now VARCHAR(32), "
                    + "so newly added lifecycle states can be stored. Existing rows were preserved.", table, column);
        } catch (Exception ex) {
            log.error("[MindFort Schema] Could not convert {}.{} from ENUM to VARCHAR ({}). "
                    + "Writes using new status values will fail until this is fixed manually.",
                    table, column, ex.getClass().getSimpleName());
        }
    }

    private String currentDataType(String table, String column) {
        try {
            return jdbc.queryForObject(
                    "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS "
                            + "WHERE UPPER(TABLE_NAME) = UPPER(?) AND UPPER(COLUMN_NAME) = UPPER(?)",
                    String.class, table, column);
        } catch (EmptyResultDataAccessException ex) {
            return null;
        } catch (Exception ex) {
            log.debug("[MindFort Schema] Could not read type of {}.{} ({})", table, column, ex.getClass().getSimpleName());
            return null;
        }
    }
}
