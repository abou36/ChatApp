package chat.security;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * Turns a password into two keys, on the client, before anything is sent:
 *
 *   loginKey  sent to the server to prove who you are
 *   vaultKey  never leaves your computer; it locks your private key and group codes
 *
 * So the server never sees your password, and knowing the loginKey doesn't help read anything.
 */
public final class Passwords {
    private static final int ITERATIONS = 600_000; // slow on purpose, so guessing passwords is slow

    public record AccountKeys(String loginKey, byte[] vaultKey) {}

    private Passwords() {}

    public static AccountKeys derive(String name, char[] password) throws GeneralSecurityException {
        byte[] salt = Hash.sha256("encrypted-chat/account|" + name.toLowerCase(Locale.ROOT));
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        byte[] master = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        spec.clearPassword();
        try {
            String loginKey = Base64.getEncoder().encodeToString(hmac(master, "login"));
            return new AccountKeys(loginKey, hmac(master, "vault"));
        } finally {
            Arrays.fill(master, (byte) 0);
        }
    }

    private static byte[] hmac(byte[] key, String label) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
    }
}
