package common.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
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

    @Test
    void stagingStartupInstallsCatalogAndEnablesOnlyTheStagingFeatures() throws Exception {
        var file = directory.resolve("staging.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            DatabaseInitializer.initializeDatabase(connection, "staging");
            DatabaseInitializer.initializeDatabase(connection, "staging");
            assertTrue(emotes.CatalogImport.isInstalledAndActive(connection));

            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT tool_path, enabled FROM tool_toggles")) {
                var toggles = new java.util.HashMap<String, Integer>();
                while (rows.next()) toggles.put(rows.getString(1), rows.getInt(2));
                assertEquals(1, toggles.get("/emote-utils"));
                assertEquals(1, toggles.get("/backend-support"));
                assertEquals(1, toggles.get("/calculator"));
            }
        }

        var result = new emotes.EmoteService(() -> DriverManager.getConnection("jdbc:sqlite:" + file))
                .read("Guest User", "guest", "type=all", true);
        assertInstanceOf(Map.class, result);
        Map<?, ?> categories = (Map<?, ?>) result;
        assertEquals(emotes.CatalogSeed.VERSION, categories.get("catalogVersion"));
        assertInstanceOf(List.class, categories.get("categories"));
        assertFalse(((List<?>) categories.get("categories")).isEmpty());
    }

    @Test
    void productionStartupKeepsFeatureDefaultsDisabledAndDoesNotInstallEmoteData() throws Exception {
        var file = directory.resolve("production.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            DatabaseInitializer.initializeDatabase(connection, "production");
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT tool_path, enabled FROM tool_toggles WHERE tool_path IN ('/emote-utils','/backend-support')")) {
                var toggles = new java.util.HashMap<String, Integer>();
                while (rows.next()) toggles.put(rows.getString(1), rows.getInt(2));
                assertEquals(0, toggles.get("/emote-utils"));
                assertEquals(0, toggles.get("/backend-support"));
            }
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='emote_catalog_active'")) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
            assertFalse(emotes.CatalogImport.isInstalledAndActive(connection));
        }
    }
}
