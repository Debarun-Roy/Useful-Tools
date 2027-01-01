package passwordgenerator.utilities;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;

/**
 * Reads vault entries saved before server-key encryption, which used RSA with
 * the private key stored beside the entry. New entries use
 * {@link passwordgenerator.vault.VaultCipher}.
 */
public class DecryptionUtils {

    private static final String RSA_CIPHER = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";

    /** Returns null when the entry or its key is missing or damaged. */
    public static String decryptEncryptedPassword(String encryptedPassword, String privateKeyString) {
        if (encryptedPassword == null || privateKeyString == null) return null;
        try {
            PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyString)));
            Cipher cipher = Cipher.getInstance(RSA_CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            return new String(cipher.doFinal(Base64.getDecoder().decode(encryptedPassword)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException unreadable) {
            return null;
        }
    }
}
