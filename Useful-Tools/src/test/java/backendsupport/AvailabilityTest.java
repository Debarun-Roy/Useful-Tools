package backendsupport;
import org.junit.jupiter.api.Test;
import common.dao.ToolToggleDAO;
import java.sql.DriverManager;
import static org.junit.jupiter.api.Assertions.*;

class AvailabilityTest {
    @Test void guestFeatureAccessIsSampleOnlyAndNeverEnablesGenerationOrExport() {
        var guest = BackendSupportAccessPolicy.resolve(ToolToggleDAO.Availability.ENABLED, "Guest User", "guest");
        assertTrue(guest.enabled());
        assertTrue(guest.configured());
        assertFalse(guest.adminPreview());
        assertTrue(guest.sampleOnly());
        assertTrue(guest.canValidate());
        assertFalse(guest.canCustom());
        assertFalse(guest.canGenerate());
        assertFalse(guest.canExport());

        var registered = BackendSupportAccessPolicy.resolve(ToolToggleDAO.Availability.ENABLED, "registered", "user");
        assertTrue(registered.canValidate());
        assertTrue(registered.canCustom());
        assertTrue(registered.canGenerate());
        assertTrue(registered.canExport());

        var disabledGuest = BackendSupportAccessPolicy.resolve(ToolToggleDAO.Availability.DISABLED, "Guest User", "guest");
        assertFalse(disabledGuest.canValidate());
        assertFalse(disabledGuest.canGenerate());

        var adminPreview = BackendSupportAccessPolicy.resolve(ToolToggleDAO.Availability.DISABLED, "admin", "admin");
        assertTrue(adminPreview.adminPreview());
        assertTrue(adminPreview.canValidate());
        assertTrue(adminPreview.canCustom());
        assertTrue(adminPreview.canGenerate());
        assertTrue(adminPreview.canExport());
    }

    @Test void stagingProfileEnablesOnlyTheTwoStagingPreviewTools() throws Exception {
        try (var connection=DriverManager.getConnection("jdbc:sqlite::memory:")) {
            ToolToggleDAO.ensureSchema(connection);
            try(var statement=connection.createStatement()) {
                assertEquals(0, enabled(statement, "/emote-utils"));
                assertEquals(0, enabled(statement, "/backend-support"));
                assertEquals(1, enabled(statement, "/calculator"));
            }

            ToolToggleDAO.applyEnvironmentDefaults(connection, "staging");

            try(var statement=connection.createStatement()) {
                assertEquals(1, enabled(statement, "/emote-utils"));
                assertEquals(1, enabled(statement, "/backend-support"));
                assertEquals(1, enabled(statement, "/calculator"));
            }
        }
    }

    @Test void productionAndUnspecifiedProfilesRetainExistingFeatureDefaults() throws Exception {
        for (String profile : new String[]{"production", null, "local"}) {
            try (var connection=DriverManager.getConnection("jdbc:sqlite::memory:")) {
                ToolToggleDAO.ensureSchema(connection);
                ToolToggleDAO.applyEnvironmentDefaults(connection, profile);
                try(var statement=connection.createStatement()) {
                    assertEquals(0, enabled(statement, "/emote-utils"), profile);
                    assertEquals(0, enabled(statement, "/backend-support"), profile);
                }
            }
        }
    }

    @Test void initializationDisablesOnlyNewToolAndPreservesBothAdminChoices() throws Exception {
        try (var connection=DriverManager.getConnection("jdbc:sqlite::memory:")) {
            ToolToggleDAO.ensureSchema(connection);
            try(var statement=connection.createStatement()) {
                try(var rows=statement.executeQuery("select enabled from tool_toggles where tool_path='/backend-support'")) {assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
                statement.executeUpdate("update tool_toggles set enabled=1 where tool_path='/backend-support'");
                ToolToggleDAO.ensureSchema(connection);
                try(var rows=statement.executeQuery("select enabled from tool_toggles where tool_path='/backend-support'")) {assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
                statement.executeUpdate("update tool_toggles set enabled=0 where tool_path='/backend-support'");
                ToolToggleDAO.ensureSchema(connection);
                try(var rows=statement.executeQuery("select tool_path from tool_toggles where enabled=0 order by tool_path")) {
                    assertTrue(rows.next());assertEquals("/backend-support",rows.getString(1));
                    assertTrue(rows.next());assertEquals("/emote-utils",rows.getString(1));assertFalse(rows.next());
                }
            }
        }
    }

    private static int enabled(java.sql.Statement statement, String path) throws Exception {
        try(var rows=statement.executeQuery("select enabled from tool_toggles where tool_path='"+path+"'")) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }
}
