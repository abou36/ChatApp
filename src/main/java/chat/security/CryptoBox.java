package chat.security;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts and decrypts with AES-256-GCM.
 *
 * The "context" says what the data is for (for example who sent it). It isn't hidden, but if it
 * doesn't match when decrypting, decryption fails. That stops someone moving a message to another
 * conversation or changing its sender.
 */
public final class CryptoBox {
    public static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public CryptoBox(byte[] keyBytes) {
        if (keyBytes.length != KEY_BYTES) {
            throw new IllegalArgumentException("Keys must be " + KEY_BYTES + " bytes");
        }
        key = new SecretKeySpec(keyBytes, "AES");
    }

    public String encrypt(String context, String text) throws GeneralSecurityException {
        return encryptBytes(context, text.getBytes(StandardCharsets.UTF_8));
    }

    public String decrypt(String context, String payload) throws GeneralSecurityException {
        return new String(decryptBytes(context, payload), StandardCharsets.UTF_8);
    }

    /** Returns base64(iv + ciphertext + tag). */
    public String encryptBytes(String context, byte[] data) throws GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES]; // must be new for every message
        random.nextBytes(iv);
        byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, iv, context).doFinal(data);
        byte[] packed = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
        return Base64.getEncoder().encodeToString(packed);
    }

    /** Throws if the key is wrong, or if the data or context was changed. */
    public byte[] decryptBytes(String context, String payload) throws GeneralSecurityException {
        byte[] packed;
        try {
            packed = Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Not valid base64", e);
        }
        if (packed.length < IV_BYTES + TAG_BITS / 8) {
            throw new GeneralSecurityException("Too short");
        }
        byte[] iv = new byte[IV_BYTES];
        ByteBuffer buffer = ByteBuffer.wrap(packed).get(iv);
        byte[] encrypted = new byte[buffer.remaining()];
        buffer.get(encrypted);
        return cipher(Cipher.DECRYPT_MODE, iv, context).doFinal(encrypted);
    }

    private Cipher cipher(int mode, byte[] iv, String context) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
