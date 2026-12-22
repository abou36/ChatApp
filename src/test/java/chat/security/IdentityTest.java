package chat.security;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class IdentityTest {
    private final Identity abou = Identity.generate();
    private final Identity sam = Identity.generate();
    private final Identity eve = Identity.generate();

    IdentityTest() throws Exception {}

    @Test
    void bothPeopleGetTheSameChatKey() throws Exception {
        byte[] fromAbou = abou.privateChatKey("abou", "sam", sam.publicKey());
        byte[] fromSam = sam.privateChatKey("SAM", "abou", abou.publicKey());
        assertTrue(Arrays.equals(fromAbou, fromSam));
    }

    @Test
    void someoneElseGetsADifferentKey() throws Exception {
        byte[] real = abou.privateChatKey("abou", "sam", sam.publicKey());
        byte[] fake = eve.privateChatKey("eve", "sam", sam.publicKey());
        assertFalse(Arrays.equals(real, fake));
    }

    @Test
    void safetyCodeIsTheSameOnBothSides() {
        String code = Identity.safetyCode(abou.publicKey(), sam.publicKey());
        assertEquals(code, Identity.safetyCode(sam.publicKey(), abou.publicKey()));
        assertTrue(code.matches("([0-9A-F]{4} ){4}[0-9A-F]{4}"));
        assertNotEquals(code, Identity.safetyCode(abou.publicKey(), eve.publicKey()));
    }

    @Test
    void restoredIdentityStillWorks() throws Exception {
        Identity restored = Identity.restore(abou.publicKey(), abou.privateKeyBytes());
        assertTrue(Arrays.equals(abou.privateChatKey("abou", "sam", sam.publicKey()),
                restored.privateChatKey("abou", "sam", sam.publicKey())));
    }
}
