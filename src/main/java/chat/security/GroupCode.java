package chat.security;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/**
 * A group's invite code, like K7P2QM-4XRT-9BCD-EFGH-JKLM.
 *
 *   id      the first 6 characters. The server uses it to know which group you mean.
 *   secret  the other 16. It never goes to the server. The group's key is made from it.
 *
 * The server only gets a fingerprint of the secret (the join token) so it can check codes,
 * which is why it can't read group messages. 16 random characters is 80 bits, too many to guess.
 */
public record GroupCode(String id, String secret) {
    // No I, O, 0 or 1, so codes are easy to read and type.
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public static final int ID_LENGTH = 6;
    public static final int SECRET_LENGTH = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    public GroupCode {
        if (!isValidId(id) || !valid(secret, SECRET_LENGTH)) {
            throw new IllegalArgumentException("Not a valid group code");
        }
    }

    public static String newId() {
        return random(ID_LENGTH);
    }

    public static String newSecret() {
        return random(SECRET_LENGTH);
    }

    public static boolean isValidId(String id) {
        return valid(id, ID_LENGTH);
    }

    /** Reads a code typed by a person. Spaces, dashes and lowercase are fine. */
    public static GroupCode parse(String text) {
        String clean = text.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "");
        if (clean.length() != ID_LENGTH + SECRET_LENGTH) {
            throw new IllegalArgumentException("Not a valid group code");
        }
        return new GroupCode(clean.substring(0, ID_LENGTH), clean.substring(ID_LENGTH));
    }

    public static byte[] keyFor(String secret) {
        return Hash.sha256("encrypted-chat/group-key|" + secret);
    }

    public static String joinTokenFor(String secret) {
        return Base64.getEncoder().encodeToString(Hash.sha256("encrypted-chat/group-join|" + secret));
    }

    public byte[] key() {
        return keyFor(secret);
    }

    public String joinToken() {
        return joinTokenFor(secret);
    }

    @Override
    public String toString() {
        StringBuilder code = new StringBuilder(id);
        for (int i = 0; i < SECRET_LENGTH; i += 4) {
            code.append('-').append(secret, i, i + 4);
        }
        return code.toString();
    }

    private static boolean valid(String text, int length) {
        if (text == null || text.length() != length) {
            return false;
        }
        return text.chars().allMatch(c -> ALPHABET.indexOf(c) >= 0);
    }

    private static String random(int length) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < length; i++) {
            text.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return text.toString();
    }
    
}
