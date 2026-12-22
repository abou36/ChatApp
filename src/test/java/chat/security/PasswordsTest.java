package chat.security;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class PasswordsTest {

    @Test
    void samePasswordGivesSameKeys() throws Exception {
        var first = Passwords.derive("abou", "correct horse battery".toCharArray());
        var second = Passwords.derive("ABOU", "correct horse battery".toCharArray());
        assertEquals(first.loginKey(), second.loginKey());
        assertTrue(Arrays.equals(first.vaultKey(), second.vaultKey()));
    }

    @Test
    void differentPeopleGetDifferentKeys() throws Exception {
        var abou = Passwords.derive("abou", "correct horse battery".toCharArray());
        var sam = Passwords.derive("sam", "correct horse battery".toCharArray());
        assertNotEquals(abou.loginKey(), sam.loginKey());
    }

    @Test
    void loginKeyIsNotTheVaultKey() throws Exception {
        var keys = Passwords.derive("abou", "correct horse battery".toCharArray());
        assertNotEquals(keys.loginKey(), java.util.Base64.getEncoder().encodeToString(keys.vaultKey()));
    }
}
