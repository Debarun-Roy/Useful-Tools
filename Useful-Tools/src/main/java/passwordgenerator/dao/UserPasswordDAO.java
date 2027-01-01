package passwordgenerator.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Logger;

import common.UnifiedLogger;
import emotes.EmoteDb;
import passwordgenerator.models.PasswordModel;
import passwordgenerator.utilities.DecryptionUtils;
import passwordgenerator.vault.VaultCipher;

/**
 * Stores vault entries and generated-password history.
 *
 * Passwords are encrypted by {@link VaultCipher} before they reach the
 * database. Rows written by earlier versions (an RSA private key beside each
 * entry, and generated passwords in plain text) stay readable until an operator
 * runs {@link passwordgenerator.vault.VaultMigration}. New rows never use the
 * old format, and saving an entry again removes its old key.
 */
public class UserPasswordDAO {

    private static final Logger logger = new UnifiedLogger().writeLogs("dao");
    private static final String CREATE_GENERATOR_TABLE_SQL =
            "CREATE TABLE IF NOT EXISTS generator_table ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
            + "username TEXT NOT NULL, "
            + "password TEXT NOT NULL, "
            + "number_count INTEGER, "
            + "special_character_count INTEGER, "
            + "lowercase_count INTEGER, "
            + "uppercase_count INTEGER, "
            + "generated_timestamp TEXT NOT NULL, "
            + "encrypted INTEGER NOT NULL DEFAULT 0"
            + ");";

    private static final String CREATE_PASSWORD_TABLE_SQL =
            "CREATE TABLE IF NOT EXISTS password_table ("
            + "username TEXT NOT NULL, "
            + "platform TEXT NOT NULL, "
            + "encrypted_password TEXT, "
            + "hashed_password TEXT, "
            + "created_date TEXT, "
            + "PRIMARY KEY (username, platform)"
            + ");";
    
    private static final String CREATE_ENCRYPTION_TABLE_SQL =
            "CREATE TABLE IF NOT EXISTS encryption_table ("
            + "username TEXT NOT NULL, "
            + "platform TEXT NOT NULL, "
            + "encrypted_password TEXT, "
            + "private_key TEXT, "
            + "created_date TEXT, "
            + "PRIMARY KEY (username, platform)"
            + ");";

    /**
     * Sprint 9 introduced per-user generator history with the schema:
     *   id, username, password, ..., generated_timestamp
     *
     * Older deployed databases still have the legacy table created before this
     * sprint:
     *   password_id, password, ..., generate_date
     * and no username column.
     *
     * That mismatch causes INSERT/SELECT statements against the new column names
     * to fail, which is why generated-password history appears empty in upgraded
     * environments. This method upgrades the existing table in place before any
     * history read/write occurs.
     */
    private static void ensureGeneratorHistorySchema(Connection conn) throws SQLException {
        Set<String> columns = new HashSet<>();

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(generator_table)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }

        if (columns.isEmpty()) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate(CREATE_GENERATOR_TABLE_SQL);
            }
            logger.info("Created generator_table using Sprint 9 schema");
            return;
        }

        try (Statement st = conn.createStatement()) {
            if (columns.contains("password_id") && !columns.contains("id")) {
                st.executeUpdate("ALTER TABLE generator_table RENAME COLUMN password_id TO id;");
                logger.info("Migrated generator_table column password_id -> id");
            }
            if (columns.contains("generate_date") && !columns.contains("generated_timestamp")) {
                st.executeUpdate("ALTER TABLE generator_table RENAME COLUMN generate_date TO generated_timestamp;");
                logger.info("Migrated generator_table column generate_date -> generated_timestamp");
            }
            if (!columns.contains("username")) {
                st.executeUpdate("ALTER TABLE generator_table "
                        + "ADD COLUMN username TEXT NOT NULL DEFAULT '';");
                logger.info("Added username column to generator_table for per-user history");
            }
            if (!columns.contains("encrypted")) {
                st.executeUpdate("ALTER TABLE generator_table "
                        + "ADD COLUMN encrypted INTEGER NOT NULL DEFAULT 0;");
                logger.info("Added encrypted column to generator_table");
            }
        }
    }

    private static void ensurePasswordTableSchema(Connection conn) throws SQLException {
        Set<String> columns = new HashSet<>();

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(password_table)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }

        if (columns.isEmpty()) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate(CREATE_PASSWORD_TABLE_SQL);
            }
            logger.info("Created password_table using Sprint 9 schema");
            return;
        }

        try (Statement st = conn.createStatement()) {
            if (columns.contains("password_id") && !columns.contains("id")) {
                st.executeUpdate("ALTER TABLE password_table RENAME COLUMN password_id TO id;");
                logger.info("Migrated password_table column password_id -> id");
            }
            if (columns.contains("generate_date") && !columns.contains("generated_timestamp")) {
                st.executeUpdate("ALTER TABLE password_table RENAME COLUMN generate_date TO generated_timestamp;");
                logger.info("Migrated password_table column generate_date -> generated_timestamp");
            }
            if (!columns.contains("username")) {
                st.executeUpdate("ALTER TABLE password_table "
                        + "ADD COLUMN username TEXT NOT NULL DEFAULT '';");
                logger.info("Added username column to password_table for per-user history");
            }
        }
    }

    private static void ensureEncryptionTableSchema(Connection conn) throws SQLException {
        Set<String> columns = new HashSet<>();

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(encryption_table)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }

        if (columns.isEmpty()) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate(CREATE_ENCRYPTION_TABLE_SQL);
            }
            logger.info("Created encryption_table using Sprint 9 schema");
        }
    }
    
    /** Creates or upgrades every table that holds vault data. Changes no stored password. */
    public static void ensureSchema(Connection conn) throws SQLException {
        ensureGeneratorHistorySchema(conn);
        ensurePasswordTableSchema(conn);
        ensureEncryptionTableSchema(conn);
        VaultCipher.ensureSchema(conn);
    }

    /** Opens a connection with the schema in place. Callers close it. */
    private static Connection open() throws SQLException {
        Connection conn = EmoteDb.open();
        try {
            EmoteDb.transaction(conn, true, () -> { ensureSchema(conn); return null; });
            return conn;
        } catch (SQLException | RuntimeException e) {
            conn.close();
            throw e;
        }
    }

    public static void saveGeneratedPasswordDetails(PasswordModel pass) throws SQLException {
        VaultCipher cipher = VaultCipher.fromEnvironment();
        try (Connection conn = open()) {
            saveGenerated(conn, cipher, pass);
        }
    }

    static void saveGenerated(Connection conn, VaultCipher cipher, PasswordModel pass) throws SQLException {
        EmoteDb.transaction(conn, true, () -> {
            String encrypted = cipher.openOrCreateUserKey(conn, pass.getUsername())
                    .encryptGenerated(pass.getPassword());
            try (PreparedStatement pst = conn.prepareStatement("INSERT INTO generator_table "
                    + "(username, password, number_count, special_character_count, "
                    + "lowercase_count, uppercase_count, generated_timestamp, encrypted) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, 1)")) {
                pst.setString(1, pass.getUsername());
                pst.setString(2, encrypted);
                pst.setInt(3, pass.getNumberCount());
                pst.setInt(4, pass.getSpecialCharacterCount());
                pst.setInt(5, pass.getLowercaseCount());
                pst.setInt(6, pass.getUppercaseCount());
                pst.setTimestamp(7, pass.getGeneratedTimestamp());
                return pst.executeUpdate();
            }
        });
    }

    /** Creates or replaces the entry for this user and platform. */
    public static void saveVaultEntry(String username, String platform, String password) throws SQLException {
        VaultCipher cipher = VaultCipher.fromEnvironment();
        try (Connection conn = open()) {
            saveEntry(conn, cipher, username, platform, password);
        }
    }

    static void saveEntry(Connection conn, VaultCipher cipher, String username, String platform, String password)
            throws SQLException {
        EmoteDb.transaction(conn, true, () -> {
            String encrypted = cipher.openOrCreateUserKey(conn, username).encryptEntry(platform, password);
            try (PreparedStatement pst = conn.prepareStatement("INSERT INTO password_table "
                    + "(username, platform, encrypted_password, hashed_password, created_date) "
                    + "VALUES (?, ?, ?, '', ?) "
                    + "ON CONFLICT (username, platform) DO UPDATE SET "
                    + "encrypted_password = excluded.encrypted_password, "
                    + "hashed_password = excluded.hashed_password, "
                    + "created_date = excluded.created_date")) {
                pst.setString(1, username);
                pst.setString(2, platform);
                pst.setString(3, encrypted);
                pst.setTimestamp(4, Timestamp.from(Instant.now()));
                pst.executeUpdate();
            }
            deleteRow(conn, "encryption_table", username, platform);
            return null;
        });
    }

    public static LinkedHashMap<Integer, LinkedHashMap<String, String>> fetchUserPasswords(String username)
            throws SQLException {
        LinkedHashMap<Integer, LinkedHashMap<String, String>> result = new LinkedHashMap<>();
        try (Connection conn = open()) {
            for (Entry entry : readEntries(conn, VaultCipher::fromEnvironment, username, null)) {
                LinkedHashMap<String, String> map = new LinkedHashMap<>();
                map.put("platform", entry.platform());
                map.put("decrypted_password", entry.password());
                result.put(result.size() + 1, map);
            }
        }
        return result;
    }

    public static LinkedHashMap<String, String> fetchUserPlatformPassword(String username, String platform)
            throws SQLException {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        try (Connection conn = open()) {
            for (Entry entry : readEntries(conn, VaultCipher::fromEnvironment, username, platform)) {
                result.put("decrypted_password", entry.password());
            }
        }
        return result;
    }

    record Entry(String platform, String password) { }

    /**
     * Returns the user's entries by platform name, or one entry when platform is
     * given. A damaged entry has an empty password so that it does not hide the
     * others. The server key is needed only when an entry uses the new format.
     */
    static List<Entry> readEntries(Connection conn, Supplier<VaultCipher> cipher, String username, String platform)
            throws SQLException {
        List<Entry> entries = new ArrayList<>();
        VaultCipher.UserKey key = null;
        try (PreparedStatement pst = conn.prepareStatement(
                "SELECT pt.platform, pt.encrypted_password, et.private_key FROM password_table pt "
                + "LEFT JOIN encryption_table et ON et.username = pt.username AND et.platform = pt.platform "
                + "WHERE pt.username = ?1 AND (?2 IS NULL OR pt.platform = ?2) "
                + "ORDER BY pt.platform COLLATE NOCASE")) {
            pst.setString(1, username);
            pst.setString(2, platform);
            try (ResultSet rs = pst.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("platform");
                    String stored = rs.getString("encrypted_password");
                    String password;
                    if (VaultCipher.isEncrypted(stored)) {
                        if (key == null) key = cipher.get().openUserKey(conn, username);
                        password = key.decryptEntry(name, stored);
                    } else {
                        password = DecryptionUtils.decryptEncryptedPassword(stored, rs.getString("private_key"));
                    }
                    if (password == null) logger.warning("A vault entry could not be decrypted");
                    entries.add(new Entry(name, password == null ? "" : password));
                }
            }
        }
        return entries;
    }

    /** Returns one page of the user's generated passwords, newest first. */
    public static LinkedHashMap<String, Object> fetchGeneratedPasswordHistory(String username, int page, int size)
            throws SQLException {
        try (Connection conn = open()) {
            return readGenerated(conn, VaultCipher::fromEnvironment, username, page, size);
        }
    }

    static LinkedHashMap<String, Object> readGenerated(Connection conn, Supplier<VaultCipher> cipher,
            String username, int page, int size) throws SQLException {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        try (PreparedStatement pst = conn.prepareStatement(
                "SELECT COUNT(*) FROM generator_table WHERE username = ?")) {
            pst.setString(1, username);
            try (ResultSet rs = pst.executeQuery()) {
                result.put("total", rs.next() ? rs.getLong(1) : 0L);
            }
        }

        ArrayList<LinkedHashMap<String, Object>> entries = new ArrayList<>();
        VaultCipher.UserKey key = null;
        try (PreparedStatement pst = conn.prepareStatement(
                "SELECT id, password, encrypted, number_count, special_character_count, "
                + "lowercase_count, uppercase_count, generated_timestamp "
                + "FROM generator_table WHERE username = ? "
                + "ORDER BY generated_timestamp DESC, id DESC LIMIT ? OFFSET ?")) {
            pst.setString(1, username);
            pst.setInt(2, size);
            pst.setInt(3, page * size);
            try (ResultSet rs = pst.executeQuery()) {
                while (rs.next()) {
                    String password = rs.getString("password");
                    if (rs.getInt("encrypted") == 1) {
                        if (key == null) key = cipher.get().openUserKey(conn, username);
                        password = key.decryptGenerated(password);
                    }
                    LinkedHashMap<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id",                    rs.getLong("id"));
                    entry.put("password",              password == null ? "" : password);
                    entry.put("numberCount",           rs.getInt("number_count"));
                    entry.put("specialCharacterCount", rs.getInt("special_character_count"));
                    entry.put("lowercaseCount",        rs.getInt("lowercase_count"));
                    entry.put("uppercaseCount",        rs.getInt("uppercase_count"));
                    entry.put("generatedAt",           rs.getString("generated_timestamp"));
                    entries.add(entry);
                }
            }
        }
        result.put("entries", entries);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    /** Returns decrypted entries; the controller encrypts them before download. */
    public static ArrayList<LinkedHashMap<String, String>> fetchVaultEntriesForExport(String username)
            throws SQLException {
        ArrayList<LinkedHashMap<String, String>> result = new ArrayList<>();
        try (Connection conn = open()) {
            for (Entry entry : readEntries(conn, VaultCipher::fromEnvironment, username, null)) {
                LinkedHashMap<String, String> map = new LinkedHashMap<>();
                map.put("platform", entry.platform());
                map.put("password", entry.password());
                result.add(map);
            }
        }
        return result;
    }

    /** Deletes the entry and any old key. Returns false when there was no such entry. */
    public static boolean deleteVaultEntry(String username, String platform) throws SQLException {
        try (Connection conn = open()) {
            return EmoteDb.transaction(conn, true, () -> {
                deleteRow(conn, "encryption_table", username, platform);
                return deleteRow(conn, "password_table", username, platform) > 0;
            });
        }
    }

    private static int deleteRow(Connection conn, String table, String username, String platform)
            throws SQLException {
        try (PreparedStatement pst = conn.prepareStatement(
                "DELETE FROM " + table + " WHERE username = ? AND platform = ?")) {
            pst.setString(1, username);
            pst.setString(2, platform);
            return pst.executeUpdate();
        }
    }
}
