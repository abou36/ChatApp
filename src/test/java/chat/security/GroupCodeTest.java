package chat.security;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class GroupCodeTest {
    private final GroupCode code = new GroupCode(GroupCode.newId(), GroupCode.newSecret());

    @Test
    void codesCanBeTypedBackIn() {
        assertEquals(code, GroupCode.parse(code.toString()));
        String sloppy = "  " + code.toString().toLowerCase().replace("-", " ") + " ";
        assertEquals(code, GroupCode.parse(sloppy));
    }

    @Test
    void badCodesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> GroupCode.parse(""));
        assertThrows(IllegalArgumentException.class, () -> GroupCode.parse("ABC"));
        String withZero = "0" + code.toString().substring(1);
        assertThrows(IllegalArgumentException.class, () -> GroupCode.parse(withZero));
    }

    @Test
    void differentSecretsGiveDifferentKeys() {
        GroupCode other = new GroupCode(code.id(), GroupCode.newSecret());
        assertFalse(Arrays.equals(code.key(), other.key()));
        assertNotEquals(code.joinToken(), other.joinToken());
    }
}
