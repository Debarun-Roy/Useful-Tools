package passwordgenerator.dao;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import passwordgenerator.models.PasswordModel;
import passwordgenerator.vault.LegacyVault;
import passwordgenerator.vault.VaultCipher;
import passwordgenerator.vault.VaultUnavailableException;

class UserPasswordDAOTest {
    private static final VaultCipher CIPHER = new VaultCipher(new byte[32]);
    private static final Supplier<VaultCipher> NO_KEY = () -> { throw new VaultUnavailableException("not set"); };

    @TempDir Path directory;
    private Connection conn;

    @BeforeEach void open() throws Exception {
        conn = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("dao.db"));
        LegacyVault.createTables(conn);
    }

    @AfterEach void close() throws Exception { conn.close(); }

    private String value(String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private List<UserPasswordDAO.Entry> entries(Supplier<VaultCipher> cipher, String user, String platform)
            throws SQLException {
        return UserPasswordDAO.readEntries(conn, cipher, user, platform);
    }

    private PasswordModel generated(String password) {
        PasswordModel model = new PasswordModel();
        model.setUsername("asha");
        model.setPassword(password);
        model.setNumberCount(3);
        model.setGeneratedTimestamp(new Timestamp(2));
        return model;
    }

    @Test void oldEntriesStayReadableWithoutTheServerKey() throws Exception {
        LegacyVault.entry(conn, "asha", "mail", "old-one");
        UserPasswordDAO.ensureSchema(conn);
        assertEquals(List.of(new UserPasswordDAO.Entry("mail", "old-one")), entries(NO_KEY, "asha", null));
    }

    @Test void savingAgainReplacesTheOldEntryAndRemovesItsPrivateKey() throws Exception {
        LegacyVault.entry(conn, "asha", "mail", "old-one");
        LegacyVault.entry(conn, "asha", "bank", "old-two");
        UserPasswordDAO.ensureSchema(conn);
        UserPasswordDAO.saveEntry(conn, CIPHER, "asha", "mail", "new-one");

        assertEquals(List.of(new UserPasswordDAO.Entry("bank", "old-two"), new UserPasswordDAO.Entry("mail", "new-one")),
                entries(() -> CIPHER, "asha", null));
        assertEquals(List.of(new UserPasswordDAO.Entry("mail", "new-one")), entries(() -> CIPHER, "asha", "mail"));
        assertEquals(List.of(), entries(() -> CIPHER, "ben", null));
        assertNull(value("SELECT 1 FROM encryption_table WHERE platform='mail'"));
        assertEquals("", value("SELECT hashed_password FROM password_table WHERE platform='mail'"));
        assertThrows(VaultUnavailableException.class, () -> entries(NO_KEY, "asha", null));
    }

    @Test void aDamagedEntryDoesNotHideTheOthers() throws Exception {
        UserPasswordDAO.ensureSchema(conn);
        UserPasswordDAO.saveEntry(conn, CIPHER, "asha", "bank", "one");
        UserPasswordDAO.saveEntry(conn, CIPHER, "asha", "mail", "two");
        try (Statement st = conn.createStatement()) {
            st.execute("UPDATE password_table SET encrypted_password="
                    + "(SELECT encrypted_password FROM password_table WHERE platform='mail') WHERE platform='bank'");
        }
        assertEquals(List.of(new UserPasswordDAO.Entry("bank", ""), new UserPasswordDAO.Entry("mail", "two")),
                entries(() -> CIPHER, "asha", null));
    }

    @Test void historyIsEncryptedAndOldRowsStayReadable() throws Exception {
        LegacyVault.generated(conn, "asha", "v1:old-plain");
        UserPasswordDAO.ensureSchema(conn);
        UserPasswordDAO.saveGenerated(conn, CIPHER, generated("new-secret"));

        assertTrue(VaultCipher.isEncrypted(value("SELECT password FROM generator_table WHERE encrypted=1")));
        var page = UserPasswordDAO.readGenerated(conn, () -> CIPHER, "asha", 0, 12);
        assertEquals(2L, page.get("total"));
        List<?> rows = (List<?>) page.get("entries");
        assertEquals("new-secret", ((Map<?, ?>) rows.get(0)).get("password"));
        assertEquals(3, ((Map<?, ?>) rows.get(0)).get("numberCount"));
        assertEquals("v1:old-plain", ((Map<?, ?>) rows.get(1)).get("password"));
    }
}
