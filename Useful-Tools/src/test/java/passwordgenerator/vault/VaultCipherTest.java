package passwordgenerator.vault;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Base64;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VaultCipherTest {
    private final VaultCipher cipher = new VaultCipher(new byte[32]);
    private Connection conn;

    @BeforeEach void open() throws Exception {
        conn = DriverManager.getConnection("jdbc:sqlite::memory:");
        VaultCipher.ensureSchema(conn);
    }

    @AfterEach void close() throws Exception { conn.close(); }

    @Test void valuesOpenOnlyForTheSameUserAndPlatform() throws Exception {
        var asha = cipher.openOrCreateUserKey(conn, "asha");
        var ben = cipher.openOrCreateUserKey(conn, "ben");
        String stored = asha.encryptEntry("mail", "päss");
        assertEquals("päss", cipher.openUserKey(conn, "asha").decryptEntry("mail", stored));
        assertNull(asha.decryptEntry("bank", stored));
        assertNull(asha.decryptGenerated(stored));
        assertNull(ben.decryptEntry("mail", stored));
        assertNotEquals(stored, asha.encryptEntry("mail", "päss"));
    }

    @Test void damagedValuesAreUnreadable() throws Exception {
        var key = cipher.openOrCreateUserKey(conn, "asha");
        byte[] bytes = Base64.getDecoder().decode(key.encryptEntry("mail", "secret").substring(3));
        bytes[bytes.length - 1] ^= 1;
        assertNull(key.decryptEntry("mail", "v1:" + Base64.getEncoder().encodeToString(bytes)));
        for (String bad : new String[]{null, "", "v1:", "v1:!!", "plain"}) assertNull(key.decryptEntry("mail", bad));
    }

    @Test void aVaultKeyCopiedToAnotherAccountDoesNotOpen() throws Exception {
        cipher.openOrCreateUserKey(conn, "asha");
        try (Statement st = conn.createStatement()) {
            st.execute("INSERT INTO user_vault_key SELECT 'ben', key_id, wrapped_key, created_date FROM user_vault_key");
        }
        assertThrows(VaultUnavailableException.class, () -> cipher.openUserKey(conn, "ben"));
    }

    @Test void aDifferentServerKeyCannotOpenOrStartVaults() throws Exception {
        cipher.openOrCreateUserKey(conn, "asha");
        byte[] other = new byte[32];
        other[0] = 1;
        var wrong = new VaultCipher(other);
        assertThrows(VaultUnavailableException.class, () -> wrong.openUserKey(conn, "asha"));
        assertThrows(VaultUnavailableException.class, () -> wrong.openOrCreateUserKey(conn, "new-user"));
    }

    @Test void missingOrMalformedServerKeysAreRefusedWithoutRepeatingThem() {
        for (String bad : new String[]{null, " ", "not base64!", "c2hvcnQ="}) {
            var error = assertThrows(VaultUnavailableException.class, () -> VaultCipher.fromBase64(bad));
            if (bad != null && !bad.isBlank()) assertFalse(error.getMessage().contains(bad));
        }
        assertDoesNotThrow(() -> VaultCipher.fromBase64(Base64.getEncoder().encodeToString(new byte[32]) + "\n"));
    }
}
