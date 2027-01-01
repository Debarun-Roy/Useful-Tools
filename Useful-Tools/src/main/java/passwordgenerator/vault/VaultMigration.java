package passwordgenerator.vault;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import emotes.EmoteDb;
import passwordgenerator.dao.UserPasswordDAO;
import passwordgenerator.utilities.DecryptionUtils;

/**
 * Moves vault entries and generated-password history to server-key encryption.
 *
 * Only an operator starts this; application startup never does. See
 * RAILWAY_STAGING.md for the commands. Output holds counts only, never
 * usernames, platforms or passwords.
 */
public final class VaultMigration {

    private VaultMigration() { }

    /** unreadable: entries nobody can open today. orphanKeys: old keys without a vault entry. */
    public record Report(int entries, int alreadyEncrypted, int unreadable, int orphanKeys, int generated) {
        boolean losesData() { return unreadable > 0 || orphanKeys > 0; }

        @Override public String toString() {
            return "Vault entries to encrypt: " + entries
                    + "\nVault entries already encrypted: " + alreadyEncrypted
                    + "\nVault entries that cannot be opened today: " + unreadable
                    + "\nOld key records with no vault entry: " + orphanKeys
                    + "\nGenerated passwords to encrypt: " + generated;
        }
    }

    public static final class RefusedException extends SQLException {
        private static final long serialVersionUID = 1L;
        RefusedException(Report report) {
            super("Nothing was changed, because some old records cannot be carried over.\n" + report
                    + "\nTo remove their old keys permanently, run: apply --discard-unreadable");
        }
    }

    /** Carries the dry-run result out of the transaction so that it rolls back. */
    private static final class Rollback extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient Report report;
        Rollback(Report report) { super(null, null, false, false); this.report = report; }
    }

    /** Does the whole migration, then undoes it. */
    public static Report dryRun(Connection conn, VaultCipher cipher) throws SQLException {
        EmoteDb.configure(conn);
        try {
            return EmoteDb.transaction(conn, true, () -> { throw new Rollback(migrate(conn, cipher)); });
        } catch (Rollback done) {
            return done.report;
        }
    }

    /** All or nothing. Safe to repeat; each run also compacts the file so old values leave its free space. */
    public static Report apply(Connection conn, VaultCipher cipher, boolean discardUnreadable) throws SQLException {
        EmoteDb.configure(conn);
        try (Statement st = conn.createStatement()) { st.execute("PRAGMA secure_delete=ON"); }
        Report report = EmoteDb.transaction(conn, true, () -> {
            Report result = migrate(conn, cipher);
            if (result.losesData() && !discardUnreadable) throw new RefusedException(result);
            return result;
        });
        try (Statement st = conn.createStatement()) {
            st.execute("VACUUM");
            st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
        } catch (SQLException busy) {
            throw new SQLException("Passwords are encrypted, but the file was not compacted, so old values may "
                    + "remain in its free space. Run apply again.", busy);
        }
        return report;
    }

    private static Report migrate(Connection conn, VaultCipher cipher) throws SQLException {
        UserPasswordDAO.ensureSchema(conn);
        int entries = 0, already = 0, unreadable = 0;

        for (long id : ids(conn, "SELECT rowid FROM password_table")) {
            String username, platform, stored, privateKey;
            try (PreparedStatement pst = conn.prepareStatement(
                    "SELECT pt.username, pt.platform, pt.encrypted_password, et.private_key FROM password_table pt "
                    + "LEFT JOIN encryption_table et ON et.username = pt.username AND et.platform = pt.platform "
                    + "WHERE pt.rowid = ?")) {
                pst.setLong(1, id);
                try (ResultSet rs = pst.executeQuery()) {
                    rs.next();
                    username = rs.getString(1);
                    platform = rs.getString(2);
                    stored = rs.getString(3);
                    privateKey = rs.getString(4);
                }
            }
            if (VaultCipher.isEncrypted(stored)) { already++; continue; }
            String password = DecryptionUtils.decryptEncryptedPassword(stored, privateKey);
            if (password == null) { unreadable++; continue; }

            VaultCipher.UserKey key = cipher.openOrCreateUserKey(conn, username);
            replace(conn, "password_table", "encrypted_password", id, key.encryptEntry(platform, password));
            requireSame(password, key.decryptEntry(platform, read(conn, "password_table", "encrypted_password", id)));
            entries++;
        }

        int orphans = count(conn, "SELECT COUNT(*) FROM encryption_table et WHERE NOT EXISTS (SELECT 1 FROM "
                + "password_table pt WHERE pt.username = et.username AND pt.platform = et.platform)");

        int generated = 0;
        for (long id : ids(conn, "SELECT id FROM generator_table WHERE encrypted = 0")) {
            String username = read(conn, "generator_table", "username", id);
            String password = read(conn, "generator_table", "password", id);
            VaultCipher.UserKey key = cipher.openOrCreateUserKey(conn, username);
            replace(conn, "generator_table", "password", id, key.encryptGenerated(password));
            requireSame(password, key.decryptGenerated(read(conn, "generator_table", "password", id)));
            generated++;
        }

        try (Statement st = conn.createStatement()) {
            st.executeUpdate("UPDATE generator_table SET encrypted = 1");
            st.executeUpdate("DELETE FROM encryption_table");
            // Nothing reads these hashes, and they let an attacker test guesses offline.
            st.executeUpdate("UPDATE password_table SET hashed_password = '' WHERE hashed_password <> ''");
        }
        return new Report(entries, already, unreadable, orphans, generated);
    }

    private static void requireSame(String expected, String actual) throws SQLException {
        if (!expected.equals(actual)) throw new SQLException("An encrypted password did not match its original");
    }

    private static List<Long> ids(Connection conn, String sql) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) ids.add(rs.getLong(1));
        }
        return ids;
    }

    private static int count(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static String read(Connection conn, String table, String column, long id) throws SQLException {
        try (PreparedStatement pst = conn.prepareStatement(
                "SELECT " + column + " FROM " + table + " WHERE rowid = ?")) {
            pst.setLong(1, id);
            try (ResultSet rs = pst.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static void replace(Connection conn, String table, String column, long id, String value)
            throws SQLException {
        try (PreparedStatement pst = conn.prepareStatement(
                "UPDATE " + table + " SET " + column + " = ? WHERE rowid = ?")) {
            pst.setString(1, value);
            pst.setLong(2, id);
            pst.executeUpdate();
        }
    }

    /** Writes a consistent copy that only the current system user can read. Refuses to overwrite. */
    static void backup(Connection conn, Path target) throws Exception {
        if (target.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(target, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(target);
        }
        EmoteDb.configure(conn);
        try (PreparedStatement pst = conn.prepareStatement("VACUUM INTO ?")) {
            pst.setString(1, target.toString());
            pst.execute();
        }
    }

    public static void main(String[] args) {
        String command = String.join(" ", args);
        boolean isBackup = args.length == 2 && args[0].equals("backup");
        if (!isBackup && !List.of("dry-run", "apply", "apply --discard-unreadable").contains(command)) {
            System.err.println("Usage: VaultMigration backup <new file> | dry-run | apply [--discard-unreadable]");
            System.exit(2);
        }
        try (Connection conn = EmoteDb.open()) {
            if (count(conn, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'user_table'") == 0) {
                throw new SQLException("This database has no accounts table; check SQLITE_DB_PATH");
            }
            if (isBackup) {
                backup(conn, Path.of(args[1]));
                System.out.println("Backup written. It still exposes the old passwords; destroy it after checking.");
            } else if (command.equals("dry-run")) {
                System.out.println(dryRun(conn, VaultCipher.fromEnvironment()));
                System.out.println("Dry run only. Nothing was changed.");
            } else {
                System.out.println(apply(conn, VaultCipher.fromEnvironment(), args.length == 2));
                System.out.println("Done. Passwords are encrypted and the file was compacted.");
            }
        } catch (Exception failure) {
            System.err.println("FAILED: " + failure.getMessage());
            System.exit(1);
        }
    }
}
