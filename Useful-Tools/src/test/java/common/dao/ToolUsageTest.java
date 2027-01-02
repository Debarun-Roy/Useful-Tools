package common.dao;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolUsageTest {
    private static final LocalDate TODAY = LocalDate.parse("2027-01-10");

    @Test
    void trendingCountsEveryUserOverTheLastSevenDaysOnly() throws Exception {
        try (Connection db = database()) {
            use(db, "synthetic-A", "/calculator", "2027-01-10T08:00:00Z", 1);
            use(db, "synthetic-B", "/calculator", "2027-01-04T00:00:00Z", 1);
            use(db, "Guest User", "/emote-utils", "2027-01-09T23:59:59Z", 3);
            // Heavy use from before the window must not count, even for a tool used again today.
            use(db, "synthetic-A", "/calculator", "2027-01-03T23:59:59Z", 9);
            use(db, "synthetic-A", "/vault", "2027-01-03T12:00:00Z", 9);

            assertEquals(List.of(
                    Map.of("toolPath", "/emote-utils", "trend", 3L),
                    Map.of("toolPath", "/calculator", "trend", 2L)),
                    FormatterDAO.getTrendingTools(db, 6, TODAY));
            assertEquals(1, FormatterDAO.getTrendingTools(db, 1, TODAY).size());
        }
    }

    @Test
    void oldDailyCountsAreRemovedAndNothingTrendsWithoutRecentUse() throws Exception {
        try (Connection db = database()) {
            use(db, "synthetic-A", "/vault", "2026-10-01T12:00:00Z", 1);
            assertTrue(FormatterDAO.getTrendingTools(db, 6, TODAY).isEmpty());
            use(db, "synthetic-A", "/calculator", "2027-01-10T12:00:00Z", 1);
            try (var rows = db.createStatement().executeQuery("SELECT count(*) FROM tool_usage_daily")) {
                assertEquals(1, rows.getInt(1));
            }
        }
    }

    private static void use(Connection db, String user, String path, String when, int times) throws Exception {
        for (int i = 0; i < times; i++) FormatterDAO.recordToolUsage(db, user, path, path, Instant.parse(when));
    }

    private static Connection database() throws Exception {
        Connection db = DriverManager.getConnection("jdbc:sqlite::memory:");
        common.startup.DatabaseInitializerAccess.initialize(db);
        return db;
    }
}
