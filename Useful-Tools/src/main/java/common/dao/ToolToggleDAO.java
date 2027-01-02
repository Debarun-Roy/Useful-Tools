package common.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import common.DatabaseUtils;

/**
 * ToolToggleDAO — Sprint 17 RBAC, global tool enable/disable.
 *
 * ── Schema ────────────────────────────────────────────────────────────────
 *   tool_toggles (
 *     tool_path  TEXT PRIMARY KEY,   -- "/calculator", "/vault", etc.
 *     enabled    INTEGER NOT NULL DEFAULT 1,   -- 1 = on, 0 = off (SQLite bool)
 *     updated_at TEXT NOT NULL                 -- ISO-8601 instant
 *   )
 *
 * ── Default state ─────────────────────────────────────────────────────────
 * Backend Support and EmoteUtils are inserted disabled; staging and production
 * startup turn them on. Existing tools default enabled. If a new
 * tool is added to KNOWN_TOOLS later, it is also inserted on next startup
 * via ensureSchema().
 *
 * ── Granularity ───────────────────────────────────────────────────────────
 * V1 is global-only: one toggle per tool path, affects all users.
 * Admins are never blocked by a disabled toggle on their own account —
 * this is enforced by the frontend (Dashboard shows "disabled" badge but
 * admins can still navigate).
 */
public class ToolToggleDAO {

    /** Canonical set of tool paths that can be toggled. */
    public static final Set<String> KNOWN_TOOLS = Set.of(
            "/backend-support",
            "/emote-utils",
            "/calculator",
            "/analyser",
            "/vault",
            "/converter",
            "/text-utils",
            "/encoding",
            "/code-utils",
            "/web-dev",
            "/image-tools",
            "/dev-utils",
            "/time-utils",
            "/formatter",
            "/regex-builder",
            "/data-viz",
            "/markdown",
            "/color-tools",
            "/placeholder",
            "/sql-formatter",
            "/bulk-converter"
    );

    // ── Schema ─────────────────────────────────────────────────────────────

    public static void ensureSchema(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate(
                "CREATE TABLE IF NOT EXISTS tool_toggles ("
                + "tool_path  TEXT PRIMARY KEY, "
                + "enabled    INTEGER NOT NULL DEFAULT 1, "
                + "updated_at TEXT NOT NULL"
                + ")"
            );
        }

        // Insert missing tools; Backend Support requires explicit admin enablement.
        String now = Instant.now().toString();
        for (String path : KNOWN_TOOLS) {
            try (PreparedStatement pst = conn.prepareStatement(
                    "INSERT OR IGNORE INTO tool_toggles (tool_path, enabled, updated_at) "
                    + "VALUES (?, ?, ?)")) {
                pst.setString(1, path);
                pst.setInt(2, (path.equals("/backend-support") || path.equals("/emote-utils")) ? 0 : 1);
                pst.setString(3, now);
                pst.executeUpdate();
            }
        }
    }

    /**
     * Applies staging-only availability defaults once during application startup.
     * The dedicated staging database may already contain rows inserted while
     * these tools were disabled, so this intentionally updates those two rows.
     * Admins can still change the live database toggles until the next restart.
     * Production and local profiles leave the database's existing values alone.
     */
    public static void applyEnvironmentDefaults(Connection conn, String profile) throws SQLException {
        if (!"staging".equalsIgnoreCase(profile == null ? "" : profile.trim())) return;

        String now = Instant.now().toString();
        try (PreparedStatement pst = conn.prepareStatement(
                "UPDATE tool_toggles SET enabled = 1, updated_at = ? "
                + "WHERE tool_path IN (?, ?)")) {
            pst.setString(1, now);
            pst.setString(2, "/emote-utils");
            pst.setString(3, "/backend-support");
            pst.executeUpdate();
        }
    }

    /**
     * Turns a tool on the first time this release starts, for databases that
     * already hold it as disabled. The choice is recorded, so a later admin
     * change survives every restart.
     */
    public static void enableOnce(Connection conn, String toolPath) throws SQLException {
        emotes.EmoteDb.transaction(conn, true, () -> {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS tool_release_enablement ("
                        + "tool_path TEXT PRIMARY KEY, enabled_at TEXT NOT NULL)");
            }
            String now = Instant.now().toString();
            try (PreparedStatement mark = conn.prepareStatement(
                    "INSERT OR IGNORE INTO tool_release_enablement (tool_path, enabled_at) VALUES (?, ?)")) {
                mark.setString(1, toolPath);
                mark.setString(2, now);
                if (mark.executeUpdate() == 0) return null;
            }
            try (PreparedStatement enable = conn.prepareStatement(
                    "UPDATE tool_toggles SET enabled = 1, updated_at = ? WHERE tool_path = ?")) {
                enable.setString(1, now);
                enable.setString(2, toolPath);
                if (enable.executeUpdate() != 1) throw new SQLException("Unknown tool " + toolPath);
            }
            return null;
        });
    }

    // ── Reads ───────────────────────────────────────────────────────────────

    /**
     * Returns the enabled state of all tools.
     * Map key = tool_path, value = true (enabled) / false (disabled).
     */
    public static Map<String, Boolean> getAllStatuses() {
        Map<String, Boolean> result = new LinkedHashMap<>();

        // Pre-populate with defaults so we always return something even if
        // the DB call fails.
        for (String path : KNOWN_TOOLS) {
            result.put(path, !path.equals("/backend-support") && !path.equals("/emote-utils"));
        }

        try (Connection conn = DatabaseUtils.getSQLite3Connection()) {
            ensureSchema(conn);
            try (PreparedStatement pst = conn.prepareStatement(
                    "SELECT tool_path, enabled FROM tool_toggles ORDER BY tool_path")) {
                try (ResultSet rs = pst.executeQuery()) {
                    while (rs.next()) {
                        result.put(rs.getString("tool_path"), rs.getInt("enabled") == 1);
                    }
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return result;
    }

    /**
     * Returns true if the given tool_path is enabled (or unknown).
     */
    public static boolean isEnabled(String toolPath) {
        if ("/backend-support".equals(toolPath)) return backendSupportAvailability() == Availability.ENABLED;
        if ("/emote-utils".equals(toolPath)) return emoteAvailability() == Availability.ENABLED;
        if (toolPath == null) return true;
        if (!KNOWN_TOOLS.contains(toolPath)) return true; // unknown → allow

        try (Connection conn = DatabaseUtils.getSQLite3Connection()) {
            ensureSchema(conn);
            try (PreparedStatement pst = conn.prepareStatement(
                    "SELECT enabled FROM tool_toggles WHERE tool_path = ?")) {
                pst.setString(1, toolPath);
                try (ResultSet rs = pst.executeQuery()) {
                    if (rs.next()) return rs.getInt("enabled") == 1;
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return true; // fail-open: if we can't read the DB, allow access
    }

    public enum Availability { ENABLED, DISABLED, ABSENT, FAILED }

    /** Strict read: no schema creation and no fail-open fallback. */
    public static Availability backendSupportAvailability() {
        try (Connection conn = DatabaseUtils.getSQLite3Connection()) {
            if (conn == null) return Availability.FAILED;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT enabled FROM tool_toggles WHERE tool_path = '/backend-support'");
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Availability.ABSENT;
                String value = rs.getString(1);
                if (!"0".equals(value) && !"1".equals(value)) return Availability.FAILED;
                return "1".equals(value) ? Availability.ENABLED : Availability.DISABLED;
            }
        } catch (SQLException | RuntimeException ignored) {
            return Availability.FAILED;
        }
    }

    public static Availability emoteAvailability() {
        try (Connection c = emotes.EmoteDb.open(); PreparedStatement p = c.prepareStatement(
                "SELECT enabled FROM tool_toggles WHERE tool_path='/emote-utils'"); ResultSet rs = p.executeQuery()) {
            if (!rs.next()) return Availability.ABSENT;
            return "1".equals(rs.getString(1)) ? Availability.ENABLED : "0".equals(rs.getString(1)) ? Availability.DISABLED : Availability.FAILED;
        } catch (SQLException | RuntimeException e) { return Availability.FAILED; }
    }

    // ── Writes ──────────────────────────────────────────────────────────────

    /**
     * Updates the enabled state of a single tool.
     *
     * @return true if a row was updated (toolPath is in KNOWN_TOOLS).
     */
    public static boolean setEnabled(String toolPath, boolean enabled) {
        if (toolPath == null || !KNOWN_TOOLS.contains(toolPath)) return false;

        try (Connection conn = DatabaseUtils.getSQLite3Connection()) {
            ensureSchema(conn);
            try (PreparedStatement pst = conn.prepareStatement(
                    "INSERT INTO tool_toggles (tool_path, enabled, updated_at) "
                    + "VALUES (?, ?, ?) "
                    + "ON CONFLICT(tool_path) DO UPDATE SET "
                    + "enabled = excluded.enabled, updated_at = excluded.updated_at")) {
                pst.setString(1, toolPath);
                pst.setInt(2, enabled ? 1 : 0);
                pst.setString(3, Instant.now().toString());
                return pst.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return false;
    }
}
