package com.nova.todomanager.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * One-time schema fix for databases created by earlier versions.
 *
 * Hibernate generated a CHECK constraint on enum columns (for example
 * activity_logs.action) listing the enum values that existed when the
 * table was first created. When new enum values are added later
 * (USERNAME_CHANGED, ROLE_CHANGED, GUEST_DATA_CLAIMED, ...), inserts
 * with those values fail on the old constraint. Dropping the generated
 * enum check constraints lets the Java enum stay the single source of
 * truth. Safe to run on every startup: missing constraints are skipped.
 *
 * Notes encryption also needs notes.title to accept NULL (an
 * encrypted note stores ciphertext instead of a plain title);
 * older databases created that column as NOT NULL and Hibernate's
 * ddl-auto=update never relaxes it, so it is dropped here.
 */
@Component
public class SchemaFixRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaFixRunner.class);

    private final DataSource dataSource;

    public SchemaFixRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            List<String> drops = new ArrayList<>();
            if (product != null && product.toLowerCase().contains("postgresql")) {
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery(
                             "select conrelid::regclass::text, conname from pg_constraint "
                                     + "where contype = 'c' and conname like '%\\_check' "
                                     + "and connamespace = 'public'::regnamespace")) {
                    while (rs.next()) {
                        drops.add("ALTER TABLE " + rs.getString(1)
                                + " DROP CONSTRAINT IF EXISTS " + rs.getString(2));
                    }
                }
                // Encrypted notes store NULL in the legacy title column.
                drops.add("ALTER TABLE notes ALTER COLUMN title DROP NOT NULL");
            } else {
                // H2 and others: drop the known generated enum checks by name.
                drops.add("ALTER TABLE activity_logs DROP CONSTRAINT IF EXISTS activity_logs_action_check");
                drops.add("ALTER TABLE notes ALTER COLUMN title DROP NOT NULL");
                drops.add("ALTER TABLE notes ALTER COLUMN title SET NULL");
            }
            try (Statement st = conn.createStatement()) {
                for (String sql : drops) {
                    try {
                        st.execute(sql);
                        log.info("Schema fix applied: {}", sql);
                    } catch (Exception e) {
                        log.debug("Schema fix skipped ({}): {}", sql, e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Schema fix could not run: {}", e.getMessage());
        }
    }
}
