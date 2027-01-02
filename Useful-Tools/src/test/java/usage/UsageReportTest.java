package usage;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import common.dao.MetricsDAO;
import formatter.controller.SearchController;

@SuppressWarnings("unchecked")
class UsageReportTest {
    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z"); // a Sunday

    @Test
    void everyRecordedOperationBelongsToAKnownTool() {
        assertEquals(MetricsDAO.VALID_TOOL_NAMES, UsageReport.ACTIONS.keySet());
        UsageReport.ACTIONS.values().forEach(action ->
                assertTrue(SearchController.toolNames().containsKey(action.toolPath()), action.toolPath()));
    }

    @Test
    void countsOnlyTheRequestedUserAndPeriodAndComparesWithThePreviousOne() throws Exception {
        try (Connection db = database()) {
            opens(db, "synthetic-A", "/calculator", "2027-01-10", 3);
            opens(db, "synthetic-A", "/vault", "2027-01-04", 2);      // first day of the 7
            opens(db, "synthetic-A", "/calculator", "2027-01-03", 4); // last day of the previous 7
            opens(db, "synthetic-A", "/calculator", "2026-12-27", 9); // before both
            opens(db, "synthetic-B", "/calculator", "2027-01-10", 50);
            metric(db, "synthetic-A", "calculator.standard", "2027-01-10T08:00:00.123Z", 10, true);
            metric(db, "synthetic-A", "calculator.financial", "2027-01-10T08:00:30Z", 30, false);
            metric(db, "synthetic-B", "calculator.standard", "2027-01-10T08:00:00Z", 999, true);

            Map<String, Object> report = UsageReport.build(db, "synthetic-A", 7, ZoneOffset.UTC, NOW);
            Map<String, Object> totals = (Map<String, Object>) report.get("totals");
            assertEquals(5L, totals.get("opens"));
            assertEquals(2L, totals.get("actions"));
            assertEquals(1L, totals.get("failures"));
            assertEquals(20.0, totals.get("avgMs"));
            assertEquals(2L, totals.get("toolsUsed"));
            assertEquals(2L, totals.get("activeDays"));
            Map<String, Object> previous = (Map<String, Object>) report.get("previous");
            assertEquals(4L, previous.get("opens"));
            assertEquals(1L, previous.get("activeDays"));
            assertNull(previous.get("avgMs"));

            List<Map<String, Object>> daily = (List<Map<String, Object>>) report.get("daily");
            assertEquals(7, daily.size());
            assertEquals(Map.of("day", "2027-01-04", "opens", 2L, "actions", 0L), daily.get(0));
            assertEquals(Map.of("day", "2027-01-10", "opens", 3L, "actions", 2L), daily.get(6));
            List<Map<String, Object>> tools = (List<Map<String, Object>>) report.get("tools");
            assertEquals(List.of("/calculator", "/vault"), tools.stream().map(t -> t.get("path")).toList());
            assertEquals("2027-01-10T08:00:30Z", tools.get(0).get("lastUsed"));
            assertEquals(2, ((List<?>) report.get("recent")).size());
            // Two 90-day periods are never stored, so there is nothing to compare with.
            assertNull(UsageReport.build(db, "synthetic-A", 90, ZoneOffset.UTC, NOW).get("previous"));
        }
    }

    @Test
    void hoursFollowTheViewersTimeZone() throws Exception {
        try (Connection db = database()) {
            metric(db, "synthetic-A", "text.transform", "2027-01-09T18:45:00Z", 1, true);
            long[][] utc = (long[][]) UsageReport.build(db, "synthetic-A", 7, ZoneOffset.UTC, NOW).get("hours");
            long[][] india = (long[][]) UsageReport.build(db, "synthetic-A", 7, ZoneId.of("Asia/Kolkata"), NOW).get("hours");
            assertEquals(1, utc[5][18]);   // Saturday 18:45
            assertEquals(1, india[6][0]);  // Sunday 00:15
            assertEquals(0, india[5][18]);
        }
    }

    @Test
    void streakSurvivesUntilAWholeDayIsMissed() throws Exception {
        try (Connection db = database()) {
            for (String day : List.of("2026-12-01", "2026-12-02", "2026-12-03", "2027-01-08", "2027-01-09")) {
                opens(db, "synthetic-A", "/vault", day, 1);
            }
            assertEquals(Map.of("current", 2, "longest", 3),
                    UsageReport.build(db, "synthetic-A", 7, ZoneOffset.UTC, NOW).get("streak"));
            assertEquals(Map.of("current", 0, "longest", 3),
                    UsageReport.build(db, "synthetic-A", 7, ZoneOffset.UTC, NOW.plusSeconds(86_400)).get("streak"));
        }
    }

    @Test
    void anAccountWithoutUsageGetsAnEmptyReport() throws Exception {
        try (Connection db = database()) {
            Map<String, Object> report = UsageReport.build(db, "synthetic-new", 30, ZoneOffset.UTC, NOW);
            assertEquals(30, ((List<?>) report.get("daily")).size());
            assertTrue(((List<?>) report.get("tools")).isEmpty());
            assertEquals(0L, ((Map<String, Object>) report.get("totals")).get("opens"));
        }
    }

    private static void opens(Connection db, String user, String path, String day, int uses) throws Exception {
        try (var st = db.prepareStatement("INSERT INTO tool_usage_daily (username, tool_path, day, uses) VALUES (?,?,?,?)")) {
            st.setString(1, user); st.setString(2, path); st.setString(3, day); st.setInt(4, uses); st.executeUpdate();
        }
    }

    private static void metric(Connection db, String user, String name, String when, long ms, boolean ok) throws Exception {
        MetricsDAO.ensureSchema(db);
        try (var st = db.prepareStatement("INSERT INTO tool_metrics (username, tool_name, execution_time_ms, success, created_at) VALUES (?,?,?,?,?)")) {
            st.setString(1, user); st.setString(2, name); st.setLong(3, ms); st.setInt(4, ok ? 1 : 0); st.setString(5, when); st.executeUpdate();
        }
    }

    private static Connection database() throws Exception {
        Connection db = DriverManager.getConnection("jdbc:sqlite::memory:");
        common.startup.DatabaseInitializerAccess.initialize(db);
        return db;
    }
}
