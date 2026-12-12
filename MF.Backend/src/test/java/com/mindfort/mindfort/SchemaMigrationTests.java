package com.mindfort.mindfort;

import com.mindfort.mindfort.config.SchemaStatusMigration;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reproduces the schema drift that produced HTTP 500 on the Accountability Partner status
 * endpoints: a pre-existing {@code user_preferences} table without the NOT NULL
 * {@code rule_version} column. {@code ddl-auto=update} cannot add a NOT NULL column to a
 * table that already has rows, so Hibernate silently leaves the field unmapped and every
 * read fails with {@code JdbcSQLSyntaxErrorException: Column "..." not found}. This test
 * proves the startup migration adds the column and backfills existing rows in place.
 */
class SchemaMigrationTests {

    @Test
    void addsMissingNotNullPrefsColumnsAndBackfillsExistingRows() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:drift-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");

        // Simulate the live database: a user_preferences row that predates the new columns.
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE user_preferences ("
                    + "user_id VARCHAR(36) PRIMARY KEY,"
                    + "partner_mode VARCHAR(32) NOT NULL,"
                    + "partner_email VARCHAR(255) NOT NULL)");
            s.execute("INSERT INTO user_preferences (user_id, partner_mode, partner_email) "
                    + "VALUES ('u1', '', '')");
        }

        new SchemaStatusMigration(ds).run(null);

        // The row survives and the previously-missing columns are readable with safe defaults.
        try (Connection c = ds.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT rule_version, uninstall_disable_wait_minutes "
                     + "FROM user_preferences WHERE user_id = 'u1'")) {
            assertTrue(rs.next(), "the migrated row must still be readable");
            assertEquals(1L, rs.getLong("rule_version"));
            assertEquals(1440, rs.getInt("uninstall_disable_wait_minutes"));
        }

        // Idempotent: running again must not fail or duplicate anything.
        new SchemaStatusMigration(ds).run(null);
        try (Connection c = ds.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM user_preferences")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1), "existing rows must not be duplicated or deleted");
        }
    }
}
