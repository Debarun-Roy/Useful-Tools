package passwordgenerator.vault;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;

import javax.crypto.Cipher;

/** Writes rows exactly as the version before server-key encryption did. Made-up data only. */
public final class LegacyVault {

    private LegacyVault() { }

    /** The table definitions found in deployed databases, which differ from a fresh install. */
    public static void createTables(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE user_table(username VARCHAR(500) NOT NULL, hashed_password VARCHAR(5000) NOT NULL)");
            st.execute("CREATE TABLE generator_table(id INTEGER PRIMARY KEY AUTOINCREMENT, password VARCHAR(500) NOT NULL, "
                    + "number_count INTEGER, special_character_count INTEGER, lowercase_count INTEGER, "
                    + "uppercase_count INTEGER, generated_timestamp TIMESTAMP NOT NULL, username TEXT NOT NULL DEFAULT '')");
            st.execute("CREATE TABLE encryption_table(username TEXT NOT NULL, platform TEXT NOT NULL, "
                    + "encrypted_password TEXT, private_key TEXT, created_date TEXT, PRIMARY KEY(username, platform))");
            st.execute("CREATE TABLE password_table(userid INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL, "
                    + "platform TEXT NOT NULL, encrypted_password TEXT, hashed_password TEXT, created_date TEXT, "
                    + "UNIQUE(username, platform))");
        }
    }

    /** Returns the private key that was stored beside the entry. */
    public static String entry(Connection conn, String username, String platform, String password) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, pair.getPublic());
        String encrypted = Base64.getEncoder().encodeToString(
                cipher.doFinal(password.getBytes(StandardCharsets.UTF_8)));
        String privateKey = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        insert(conn, "INSERT INTO password_table(username, platform, encrypted_password, hashed_password) "
                + "VALUES(?, ?, ?, ?)", username, platform, encrypted, "legacy-hash-of-entry");
        insert(conn, "INSERT INTO encryption_table(username, platform, encrypted_password, private_key) "
                + "VALUES(?, ?, ?, ?)", username, platform, encrypted, privateKey);
        return privateKey;
    }

    public static void generated(Connection conn, String username, String password) throws SQLException {
        insert(conn, "INSERT INTO generator_table(username, password, generated_timestamp) VALUES(?, ?, 1)",
                username, password);
    }

    private static void insert(Connection conn, String sql, String... values) throws SQLException {
        try (PreparedStatement pst = conn.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) pst.setString(i + 1, values[i]);
            pst.executeUpdate();
        }
    }
}
