package usage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import common.dao.MetricsDAO;
import formatter.controller.SearchController;

/**
 * One user's usage numbers, built from data the site already records:
 *   opens   — tool_usage_daily, one count each time a tool is opened
 *   actions — tool_metrics, one row per operation run inside a tool
 *
 * Days are UTC days, because opens are only stored per UTC day. The
 * hour-of-week grid uses the viewer's time zone. Metric names, error codes and
 * timings are read; no tool input or output is stored in these tables.
 */
final class UsageReport {

    private static final int RECENT = 6;

    /** Which tool each recorded operation belongs to, and what to call it. */
    record Action(String toolPath, String label) { }

    static final Map<String, Action> ACTIONS = Map.ofEntries(
            action("analyzer.classify", "/analyser", "Classified a number"),
            action("analyzer.base", "/analyser", "Worked with number bases"),
            action("analyzer.series", "/analyser", "Generated a number series"),
            action("converter.convert", "/converter", "Converted a unit"),
            action("text.transform", "/text-utils", "Transformed text"),
            action("encoding.transform", "/encoding", "Encoded or decoded text"),
            action("code.format", "/code-utils", "Formatted code"),
            action("webdev.generate", "/web-dev", "Generated web code"),
            action("webdev.headers", "/web-dev", "Inspected request headers"),
            action("image.process", "/image-tools", "Processed an image"),
            action("hash.identify", "/dev-utils", "Identified a hash"),
            action("key.generate", "/dev-utils", "Generated an API key"),
            action("qrcode.generate", "/dev-utils", "Generated a QR code"),
            action("cron.build", "/dev-utils", "Built a cron expression"),
            action("time.convert", "/time-utils", "Converted a time zone"),
            action("time.timestamp", "/time-utils", "Converted a timestamp"),
            action("formatter.format", "/formatter", "Formatted an API response"),
            action("regex.build", "/regex-builder", "Built a regex"),
            action("regex.test", "/regex-builder", "Tested a regex"),
            action("regex.save", "/regex-builder", "Saved a regex"),
            action("chart.build", "/data-viz", "Built a chart"),
            action("chart.import", "/data-viz", "Imported chart data"),
            action("chart.export", "/data-viz", "Exported a chart"),
            action("markdown.convert", "/markdown", "Converted Markdown"),
            action("markdown.table", "/markdown", "Built a Markdown table"),
            action("color.convert", "/color-tools", "Converted a color"),
            action("color.palette", "/color-tools", "Generated a palette"),
            action("color.gradient", "/color-tools", "Built a gradient"),
            action("color.accessibility", "/color-tools", "Checked color contrast"),
            action("placeholder.text", "/placeholder", "Generated placeholder text"),
            action("placeholder.data", "/placeholder", "Generated sample records"),
            action("placeholder.image", "/placeholder", "Generated a placeholder image"),
            action("placeholder.json", "/placeholder", "Generated sample JSON"),
            action("sql.format", "/sql-formatter", "Formatted SQL"),
            action("sql.analyze", "/sql-formatter", "Analysed SQL"),
            action("sql.crud", "/sql-formatter", "Generated CRUD queries"),
            action("bulk.data", "/bulk-converter", "Converted a data file"),
            action("bulk.image", "/bulk-converter", "Converted images"),
            action("password.generate", "/vault", "Generated a password"),
            action("password.save", "/vault", "Saved a vault entry"),
            action("password.fetch", "/vault", "Opened vault entries"),
            action("calculator.standard", "/calculator", "Ran a calculation"),
            action("calculator.financial", "/calculator", "Ran a financial calculation"),
            action("calculator.probability", "/calculator", "Ran a probability calculation"));

    private static Map.Entry<String, Action> action(String name, String path, String label) {
        return Map.entry(name, new Action(path, label));
    }

    /** Opens and actions of one tool, one day or one whole period. */
    private static final class Tally {
        long opens, actions, failures, totalMs;
        String lastUsed;

        void add(Tally other) {
            opens += other.opens;
            actions += other.actions;
            failures += other.failures;
            totalMs += other.totalMs;
        }

        boolean used() { return opens + actions > 0; }
    }

    private UsageReport() { }

    /** @param days length of the period, counting today; at most the 90 days that are kept */
    static Map<String, Object> build(Connection db, String username, int days, ZoneId zone, Instant now)
            throws SQLException {
        MetricsDAO.ensureSchema(db);
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate start = today.minusDays(days - 1L);
        LocalDate oldest = today.minusDays(MetricsDAO.RETENTION_DAYS - 1);
        // Comparing needs a full earlier period that is still stored.
        boolean comparable = days * 2L <= MetricsDAO.RETENTION_DAYS;
        LocalDate previousStart = start.minusDays(days);

        Map<String, String> names = SearchController.toolNames();
        Map<String, Tally> tools = new LinkedHashMap<>();
        names.keySet().forEach(path -> tools.put(path, new Tally()));
        Map<String, Tally> previousTools = new HashMap<>();
        Map<LocalDate, Tally> byDay = new HashMap<>();
        long[][] hours = new long[7][24];

        try (PreparedStatement query = db.prepareStatement(
                "SELECT tool_path, day, uses FROM tool_usage_daily WHERE username = ? AND day >= ? AND day <= ?")) {
            query.setString(1, username);
            query.setString(2, oldest.toString());
            query.setString(3, today.toString());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Tally tally = new Tally();
                    tally.opens = rows.getLong("uses");
                    count(rows.getString("tool_path"), LocalDate.parse(rows.getString("day")), tally,
                            start, previousStart, tools, previousTools, byDay);
                }
            }
        }
        // Grouped by minute: enough for any time-zone offset without reading every row.
        try (PreparedStatement query = db.prepareStatement(
                "SELECT tool_name, substr(created_at, 1, 16) AS minute, COUNT(*) AS actions, "
                + "SUM(success = 0) AS failures, SUM(execution_time_ms) AS total_ms "
                + "FROM tool_metrics WHERE username = ? AND created_at >= ? AND created_at < ? GROUP BY tool_name, minute")) {
            query.setString(1, username);
            query.setString(2, oldest.toString());
            query.setString(3, today.plusDays(1).toString());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Action action = ACTIONS.get(rows.getString("tool_name"));
                    if (action == null) continue;
                    Tally tally = new Tally();
                    tally.actions = rows.getLong("actions");
                    tally.failures = rows.getLong("failures");
                    tally.totalMs = rows.getLong("total_ms");
                    Instant minute = Instant.parse(rows.getString("minute") + ":00Z");
                    LocalDate day = minute.atZone(ZoneOffset.UTC).toLocalDate();
                    count(action.toolPath(), day, tally, start, previousStart, tools, previousTools, byDay);
                    if (!day.isBefore(start)) {
                        var local = minute.atZone(zone);
                        hours[local.getDayOfWeek().getValue() - 1][local.getHour()] += tally.actions;
                    }
                }
            }
        }
        readLastUsed(db, username, tools);

        List<Map<String, Object>> daily = new ArrayList<>();
        for (LocalDate day = start; !day.isAfter(today); day = day.plusDays(1)) {
            Tally tally = byDay.getOrDefault(day, new Tally());
            daily.add(row("day", day.toString(), "opens", tally.opens, "actions", tally.actions));
        }

        List<Map<String, Object>> breakdown = new ArrayList<>();
        tools.forEach((path, tally) -> {
            if (!tally.used()) return;
            breakdown.add(row("path", path, "name", names.get(path), "opens", tally.opens,
                    "actions", tally.actions, "failures", tally.failures,
                    "avgMs", average(tally), "lastUsed", tally.lastUsed));
        });
        breakdown.sort((a, b) -> {
            int byOpens = Long.compare((long) b.get("opens"), (long) a.get("opens"));
            return byOpens != 0 ? byOpens : Long.compare((long) b.get("actions"), (long) a.get("actions"));
        });

        return row("generatedAt", now.toString(), "windowDays", days, "toolCount", names.size(),
                "totals", totals(tools, byDay, start, today),
                "previous", comparable ? totals(previousTools, byDay, previousStart, start.minusDays(1)) : null,
                "streak", streak(byDay, today),
                "daily", daily, "tools", breakdown, "hours", hours, "recent", recent(db, username, names));
    }

    private static void count(String path, LocalDate day, Tally tally, LocalDate start, LocalDate previousStart,
                              Map<String, Tally> tools, Map<String, Tally> previousTools, Map<LocalDate, Tally> byDay) {
        if (!tools.containsKey(path)) return;
        byDay.computeIfAbsent(day, k -> new Tally()).add(tally);
        if (!day.isBefore(start)) tools.get(path).add(tally);
        else if (!day.isBefore(previousStart)) previousTools.computeIfAbsent(path, k -> new Tally()).add(tally);
    }

    private static Map<String, Object> totals(Map<String, Tally> tools, Map<LocalDate, Tally> byDay,
                                              LocalDate from, LocalDate to) {
        Tally sum = new Tally();
        tools.values().forEach(sum::add);
        return row("opens", sum.opens, "actions", sum.actions, "failures", sum.failures, "avgMs", average(sum),
                "toolsUsed", tools.values().stream().filter(Tally::used).count(),
                "activeDays", byDay.entrySet().stream().filter(day -> day.getValue().used()
                        && !day.getKey().isBefore(from) && !day.getKey().isAfter(to)).count());
    }

    /** Null when nothing was timed, which is different from taking 0 ms. */
    private static Double average(Tally tally) {
        return tally.actions == 0 ? null : (double) tally.totalMs / tally.actions;
    }

    /** Runs of active days. Today does not break the current run until it is over. */
    private static Map<String, Object> streak(Map<LocalDate, Tally> byDay, LocalDate today) {
        int longest = 0, run = 0;
        LocalDate last = null;
        TreeSet<LocalDate> active = new TreeSet<>();
        byDay.forEach((day, tally) -> { if (tally.used()) active.add(day); });
        for (LocalDate day : active) {
            run = last != null && last.plusDays(1).equals(day) ? run + 1 : 1;
            longest = Math.max(longest, run);
            last = day;
        }
        int current = last != null && !last.isBefore(today.minusDays(1)) ? run : 0;
        return row("current", current, "longest", longest);
    }

    private static void readLastUsed(Connection db, String username, Map<String, Tally> tools) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT tool_path, last_used_at FROM tool_recommendations WHERE username = ?")) {
            query.setString(1, username);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) later(tools.get(rows.getString(1)), rows.getString(2));
            }
        }
        try (PreparedStatement query = db.prepareStatement(
                "SELECT tool_name, MAX(created_at) FROM tool_metrics WHERE username = ? GROUP BY tool_name")) {
            query.setString(1, username);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Action action = ACTIONS.get(rows.getString(1));
                    if (action != null) later(tools.get(action.toolPath()), rows.getString(2));
                }
            }
        }
    }

    private static void later(Tally tally, String when) {
        if (tally != null && when != null && (tally.lastUsed == null || when.compareTo(tally.lastUsed) > 0)) {
            tally.lastUsed = when;
        }
    }

    private static List<Map<String, Object>> recent(Connection db, String username, Map<String, String> names)
            throws SQLException {
        List<Map<String, Object>> recent = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT id, tool_name, success, execution_time_ms, created_at FROM tool_metrics "
                + "WHERE username = ? ORDER BY created_at DESC, id DESC LIMIT " + RECENT)) {
            query.setString(1, username);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Action action = ACTIONS.get(rows.getString("tool_name"));
                    if (action == null) continue;
                    recent.add(row("id", rows.getLong("id"), "label", action.label(), "tool", names.get(action.toolPath()),
                            "success", rows.getInt("success") != 0, "ms", rows.getLong("execution_time_ms"),
                            "at", rows.getString("created_at")));
                }
            }
        }
        return recent;
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) row.put((String) pairs[i], pairs[i + 1]);
        return row;
    }
}
