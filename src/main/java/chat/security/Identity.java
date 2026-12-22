package chat.security;

import javax.crypto.KeyAgreement;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * Your key pair for private chats (X25519).
 *
 * Everyone can see your public key. Your private key stays locked with your password. Two people
 * combine their own private key with the other's public key and both get the same secret key,
 * without that key ever being sent. That is how private chats are hidden even from the server.
 */
public final class Identity {
    private static final String ALGORITHM = "X25519";

    private final PrivateKey privateKey;
    private final String publicKey;

    private Identity(PrivateKey privateKey, String publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    public static Identity generate() throws GeneralSecurityException {
        KeyPair pair = KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();
        return new Identity(pair.getPrivate(), Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
    }

    public static Identity restore(String publicKey, byte[] privateKeyBytes) throws GeneralSecurityException {
        decodePublicKey(publicKey); // checks it is a real key
        PrivateKey key = KeyFactory.getInstance(ALGORITHM).generatePrivate(new PKCS8EncodedKeySpec(privateKeyBytes));
        return new Identity(key, publicKey);
    }

    public String publicKey() {
        return publicKey;
    }

    public byte[] privateKeyBytes() {
        return privateKey.getEncoded();
    }

    /** The key for the private chat between me and other. Both sides get the same one. */
    public byte[] privateChatKey(String me, String other, String otherPublicKey) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance(ALGORITHM);
        agreement.init(privateKey);
        agreement.doPhase(decodePublicKey(otherPublicKey), true);
        byte[] shared = agreement.generateSecret();
        try {
            String label = "encrypted-chat/private-chat|" + sortedNames(me, other) + "|";
            return Hash.sha256(label.getBytes(StandardCharsets.UTF_8), shared);
        } finally {
            Arrays.fill(shared, (byte) 0);
        }
    }

    /**
     * A short code made from both public keys. If two people see the same code, the server
     * didn't swap in a fake key, so nobody can read their private chat.
     */
    public static String safetyCode(String publicKeyA, String publicKeyB) {
        String first = publicKeyA.compareTo(publicKeyB) < 0 ? publicKeyA : publicKeyB;
        String second = first.equals(publicKeyA) ? publicKeyB : publicKeyA;
        byte[] digest = Hash.sha256("encrypted-chat/safety|" + first + "|" + second);
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0 && i % 2 == 0) {
                code.append(' ');
            }
            code.append(String.format("%02X", digest[i]));
        }
        return code.toString();
    }

    private static String sortedNames(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT);
        String y = b.toLowerCase(Locale.ROOT);
        return x.compareTo(y) < 0 ? x + "|" + y : y + "|" + x;
    }

    private static PublicKey decodePublicKey(String base64) throws GeneralSecurityException {
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(bytes));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Not a valid public key", e);
        }
    }
}
