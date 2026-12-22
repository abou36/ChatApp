package chat.security;

import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class CryptoBoxTest {
    private final byte[] key = randomKey();
    private final CryptoBox box = new CryptoBox(key);

    private static byte[] randomKey() {
        byte[] key = new byte[CryptoBox.KEY_BYTES];
        new SecureRandom().nextBytes(key);
        return key;
    }

    @Test
    void sameKeyCanRead() throws Exception {
        String secret = box.encrypt("abou", "salut, ça va? 👋");
        assertEquals("salut, ça va? 👋", new CryptoBox(key).decrypt("abou", secret));
    }

    @Test
    void sameTextLooksDifferentEachTime() throws Exception {
        assertNotEquals(box.encrypt("abou", "hi"), box.encrypt("abou", "hi"));
    }

    @Test
    void wrongKeyFails() throws Exception {
        String secret = box.encrypt("abou", "hi");
        assertThrows(GeneralSecurityException.class, () -> new CryptoBox(randomKey()).decrypt("abou", secret));
    }

    @Test
    void changedMessageFails() throws Exception {
        byte[] bytes = Base64.getDecoder().decode(box.encrypt("abou", "hi"));
        bytes[bytes.length - 1] ^= 1;
        String changed = Base64.getEncoder().encodeToString(bytes);
        assertThrows(GeneralSecurityException.class, () -> box.decrypt("abou", changed));
    }

    @Test
    void changedContextFails() throws Exception {
        String secret = box.encrypt("abou", "hi");
        assertThrows(GeneralSecurityException.class, () -> box.decrypt("someone_else", secret));
    }

    @Test
    void garbageFails() {
        assertThrows(GeneralSecurityException.class, () -> box.decrypt("abou", "???"));
        assertThrows(GeneralSecurityException.class, () -> box.decrypt("abou", ""));
    }

    @Test
    void shortKeysAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new CryptoBox(new byte[16]));
    }
}
