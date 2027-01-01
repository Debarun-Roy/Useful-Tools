package passwordgenerator.vault;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VaultMigrationTest {
    private static final VaultCipher CIPHER = new VaultCipher(filled(7));
    private static final String MAIL = "Entry-Secret-Mail-1!";
    private static final String BANK = "Entry-Secret-Bänk-2!";
    private static final String GENERATED = "v1:Generated-Secret-3!"; // Looks like the new format on purpose.

    @TempDir Path directory;
    private Path file;
    private String privateKey;

    private static byte[] filled(int value) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) value);
        return key;
    }

    private Connection open() throws SQLException { return DriverManager.getConnection("jdbc:sqlite:" + file); }

    @BeforeEach
    void legacyDatabase() throws Exception {
        file = directory.resolve("vault.db");
        try (Connection conn = open()) {
            LegacyVault.createTables(conn);
            privateKey = LegacyVault.entry(conn, "asha", "mail", MAIL);
            LegacyVault.entry(conn, "ben", "bank", BANK);
            LegacyVault.generated(conn, "asha", GENERATED);
            LegacyVault.generated(conn, "", "Ownerless-Secret-4!");
        }
    }

    private String value(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private void assertReadable(Connection conn) throws SQLException {
        assertEquals(MAIL, CIPHER.openUserKey(conn, "asha").decryptEntry("mail",
                value(conn, "SELECT encrypted_password FROM password_table WHERE username='asha'")));
        assertEquals(BANK, CIPHER.openUserKey(conn, "ben").decryptEntry("bank",
                value(conn, "SELECT encrypted_password FROM password_table WHERE username='ben'")));
        assertEquals(GENERATED, CIPHER.openUserKey(conn, "asha").decryptGenerated(
                value(conn, "SELECT password FROM generator_table WHERE username='asha'")));
    }

    private boolean fileContains(String text) throws Exception {
        String bytes = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        return bytes.contains(new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1));
    }

    @Test
    void applyLeavesNothingInTheFileThatOpensAPassword() throws Exception {
        assertTrue(fileContains(GENERATED));
        assertTrue(fileContains(privateKey.substring(0, 60)));

        try (Connection conn = open()) {
            assertEquals(new VaultMigration.Report(2, 0, 0, 0, 2), VaultMigration.apply(conn, CIPHER, false));
            assertReadable(conn);
            assertNull(value(conn, "SELECT 1 FROM encryption_table"));
            assertNull(value(conn, "SELECT 1 FROM generator_table WHERE encrypted <> 1"));
        }
        for (String secret : new String[]{MAIL, BANK, GENERATED, "Ownerless-Secret-4!",
                privateKey.substring(0, 60), privateKey.substring(600, 660), "legacy-hash-of-entry",
                new String(filled(7), StandardCharsets.US_ASCII)}) {
            assertFalse(fileContains(secret), "An old secret is still in the database file");
        }
    }

    @Test
    void dryRunReportsTheSameCountsAndChangesNothing() throws Exception {
        byte[] before = Files.readAllBytes(file);
        try (Connection conn = open()) {
            assertEquals(new VaultMigration.Report(2, 0, 0, 0, 2), VaultMigration.dryRun(conn, CIPHER));
        }
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void repeatingApplyKeepsEveryPassword() throws Exception {
        try (Connection conn = open()) {
            VaultMigration.apply(conn, CIPHER, false);
            assertEquals(new VaultMigration.Report(0, 2, 0, 0, 0), VaultMigration.apply(conn, CIPHER, false));
            assertReadable(conn);
        }
    }

    @Test
    void failurePartWayUndoesEverything() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            st.execute("CREATE TRIGGER fail BEFORE DELETE ON encryption_table BEGIN SELECT RAISE(ABORT, 'made up'); END");
            assertThrows(SQLException.class, () -> VaultMigration.apply(conn, CIPHER, false));
            assertEquals("2", value(conn, "SELECT COUNT(*) FROM encryption_table"));
            assertEquals(GENERATED, value(conn, "SELECT password FROM generator_table WHERE username='asha'"));
            assertNull(value(conn, "SELECT 1 FROM sqlite_master WHERE name='user_vault_key'"));
        }
    }

    @Test
    void recordsThatCannotBeOpenedStopTheMigrationUnlessDiscarded() throws Exception {
        try (Connection conn = open()) {
            try (Statement st = conn.createStatement()) {
                st.execute("UPDATE encryption_table SET private_key='damaged' WHERE username='ben'");
                st.execute("INSERT INTO encryption_table(username, platform, private_key) VALUES('asha', 'gone', 'x')");
            }

            assertThrows(VaultMigration.RefusedException.class, () -> VaultMigration.apply(conn, CIPHER, false));
            assertEquals("3", value(conn, "SELECT COUNT(*) FROM encryption_table"));
            assertEquals(GENERATED, value(conn, "SELECT password FROM generator_table WHERE username='asha'"));

            assertEquals(new VaultMigration.Report(1, 0, 1, 1, 2), VaultMigration.apply(conn, CIPHER, true));
            assertNull(value(conn, "SELECT 1 FROM encryption_table"));
            assertEquals("2", value(conn, "SELECT COUNT(*) FROM password_table"));
        }
    }

    @Test
    void anotherServerKeyIsRefusedAndChangesNothing() throws Exception {
        try (Connection conn = open()) {
            VaultMigration.apply(conn, CIPHER, false);
            LegacyVault.generated(conn, "new-user", "Later-Secret-5!");
            VaultCipher other = new VaultCipher(filled(8));
            assertThrows(VaultUnavailableException.class, () -> VaultMigration.apply(conn, other, false));
            assertEquals("Later-Secret-5!", value(conn, "SELECT password FROM generator_table WHERE username='new-user'"));
            assertReadable(conn);
        }
    }

    @Test
    void backupIsCompletePrivateAndNeverOverwrites() throws Exception {
        Path copy = directory.resolve("copy.db");
        try (Connection conn = open()) {
            VaultMigration.backup(conn, copy);
            assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> VaultMigration.backup(conn, copy));
        }
        if (Files.getFileStore(copy).supportsFileAttributeView("posix")) {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(
                    Files.getPosixFilePermissions(copy)));
        }
        file = copy;
        try (Connection conn = open()) {
            VaultMigration.apply(conn, CIPHER, false);
            assertReadable(conn);
        }
    }
}
