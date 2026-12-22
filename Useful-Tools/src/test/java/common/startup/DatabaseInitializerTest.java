package common.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.sql.DriverManager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseInitializerTest {
    @TempDir java.nio.file.Path directory;

    @Test
    void initializesMissingDatabaseAndPreservesExistingDataOnRepeat() throws Exception {
        var file = directory.resolve("UsefulTools.db");
        assertFalse(Files.exists(file));

        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            assertTrue(Files.exists(file));
            DatabaseInitializer.initializeDatabase(connection);
            int seededUnits;
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT COUNT(*) FROM units")) {
                assertTrue(rows.next());
                seededUnits = rows.getInt(1);
                assertTrue(seededUnits > 100);
            }
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE units SET factor=2 WHERE unit_id='m' AND unit_type='Length'");
            }

            DatabaseInitializer.initializeDatabase(connection);

            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT factor FROM units WHERE unit_id='m' AND unit_type='Length'")) {
                assertTrue(rows.next());
                assertEquals(2.0, rows.getDouble(1));
            }
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT COUNT(*) FROM units")) {
                assertTrue(rows.next());
                assertEquals(seededUnits, rows.getInt(1));
            }
        }
    }
}
