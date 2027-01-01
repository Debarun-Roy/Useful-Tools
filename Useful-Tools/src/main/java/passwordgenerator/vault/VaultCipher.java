package passwordgenerator.vault;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts vault data so that a copy of the database alone reveals no password.
 *
 * Each user has a random 256-bit vault key that encrypts their passwords with
 * AES-256-GCM. The database stores that key only after it has been encrypted
 * with the server key, which comes from the VAULT_MASTER_KEY environment
 * variable and must never be written to the database or the repository.
 */
public final class VaultCipher {

    public static final String ENVIRONMENT_VARIABLE = "VAULT_MASTER_KEY";

    /** Starts every encrypted value. The legacy RSA format is plain Base64, which has no colon. */
    private static final String PREFIX = "v1:";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] serverKey;
    private final String keyId;

    public VaultCipher(byte[] serverKey) {
        if (serverKey.length != KEY_BYTES) {
            throw new VaultUnavailableException(ENVIRONMENT_VARIABLE + " must be 32 random bytes encoded as Base64");
        }
        this.serverKey = serverKey.clone();
        this.keyId = fingerprint(this.serverKey);
    }

    public static VaultCipher fromEnvironment() {
        return fromBase64(System.getenv(ENVIRONMENT_VARIABLE));
    }

    static VaultCipher fromBase64(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            throw new VaultUnavailableException(ENVIRONMENT_VARIABLE + " is not set");
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(encoded.trim());
        } catch (IllegalArgumentException malformed) {
            throw new VaultUnavailableException(ENVIRONMENT_VARIABLE + " is not valid Base64");
        }
        return new VaultCipher(key);
    }

    public static boolean isEncrypted(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    public static void ensureSchema(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS user_vault_key ("
                    + "username TEXT PRIMARY KEY NOT NULL, "
                    + "key_id TEXT NOT NULL, "
                    + "wrapped_key TEXT NOT NULL, "
                    + "created_date TEXT NOT NULL)");
        }
    }

    /** Opens the user's vault key. */
    public UserKey openUserKey(Connection conn, String username) throws SQLException {
        UserKey key = findUserKey(conn, username);
        if (key == null) throw new VaultUnavailableException("No vault key is stored for this account");
        return key;
    }

    /** Opens the user's vault key, creating it on first use. Call inside a write transaction. */
    public UserKey openOrCreateUserKey(Connection conn, String username) throws SQLException {
        UserKey existing = findUserKey(conn, username);
        if (existing != null) return existing;

        // A wrong server key must not start a second, incompatible set of vaults.
        try (PreparedStatement pst = conn.prepareStatement(
                "SELECT 1 FROM user_vault_key WHERE key_id <> ? LIMIT 1")) {
            pst.setString(1, keyId);
            try (ResultSet rs = pst.executeQuery()) {
                if (rs.next()) throw wrongServerKey();
            }
        }

        byte[] vaultKey = new byte[KEY_BYTES];
        RANDOM.nextBytes(vaultKey);
        try (PreparedStatement pst = conn.prepareStatement(
                "INSERT INTO user_vault_key (username, key_id, wrapped_key, created_date) VALUES (?, ?, ?, ?)")) {
            pst.setString(1, username);
            pst.setString(2, keyId);
            pst.setString(3, seal(serverKey, vaultKey, context("vault-key", username)));
            pst.setString(4, Instant.now().toString());
            pst.executeUpdate();
        }
        return new UserKey(username, vaultKey);
    }

    private UserKey findUserKey(Connection conn, String username) throws SQLException {
        try (PreparedStatement pst = conn.prepareStatement(
                "SELECT key_id, wrapped_key FROM user_vault_key WHERE username = ?")) {
            pst.setString(1, username);
            try (ResultSet rs = pst.executeQuery()) {
                if (!rs.next()) return null;
                if (!keyId.equals(rs.getString("key_id"))) throw wrongServerKey();
                try {
                    return new UserKey(username,
                            open(serverKey, rs.getString("wrapped_key"), context("vault-key", username)));
                } catch (GeneralSecurityException | IllegalArgumentException damaged) {
                    throw new VaultUnavailableException("The stored vault key for this account is damaged");
                }
            }
        }
    }

    private static VaultUnavailableException wrongServerKey() {
        return new VaultUnavailableException(
                ENVIRONMENT_VARIABLE + " is not the key that protects the vaults in this database");
    }

    /** One user's vault key. Values are tied to the user and to what they belong to. */
    public static final class UserKey {
        private final String username;
        private final byte[] key;

        private UserKey(String username, byte[] key) {
            this.username = username;
            this.key = key;
        }

        public String encryptEntry(String platform, String password) {
            return encrypt(password, context("entry", username, platform));
        }

        /** Returns null when the stored value is damaged or belongs to another user or platform. */
        public String decryptEntry(String platform, String stored) {
            return decrypt(stored, context("entry", username, platform));
        }

        public String encryptGenerated(String password) {
            return encrypt(password, context("generated", username));
        }

        /** Returns null when the stored value is damaged or belongs to another user. */
        public String decryptGenerated(String stored) {
            return decrypt(stored, context("generated", username));
        }

        private String encrypt(String plain, byte[] context) {
            return seal(key, plain.getBytes(StandardCharsets.UTF_8), context);
        }

        private String decrypt(String stored, byte[] context) {
            try {
                return new String(open(key, stored, context), StandardCharsets.UTF_8);
            } catch (GeneralSecurityException | IllegalArgumentException unreadable) {
                return null;
            }
        }
    }

    private static String seal(byte[] key, byte[] plain, byte[] context) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(context);
            byte[] sealed = cipher.doFinal(plain);
            return PREFIX + Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(IV_BYTES + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("AES-256-GCM is unavailable", impossible);
        }
    }

    private static byte[] open(byte[] key, String stored, byte[] context) throws GeneralSecurityException {
        if (!isEncrypted(stored)) throw new IllegalArgumentException("Not an encrypted vault value");
        byte[] bytes = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
        if (bytes.length < IV_BYTES + TAG_BITS / 8) throw new IllegalArgumentException("Truncated vault value");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES));
        cipher.updateAAD(context);
        return cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES);
    }

    /** Length-prefixed, so that no two different lists of parts give the same bytes. */
    private static byte[] context(String... parts) {
        var out = new java.io.ByteArrayOutputStream();
        for (String part : parts) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
            out.writeBytes(bytes);
        }
        return out.toByteArray();
    }

    private static String fingerprint(byte[] key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal("usefultools-vault-key-id".getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(Arrays.copyOf(digest, 8));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", impossible);
        }
    }
}
