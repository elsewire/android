package org.telegram.ui;

import org.junit.Test;

import static org.junit.Assert.*;

public final class ElsewireSecretsTest {
    @Test public void typedNameAndSelectedAccountMustBothMatch() {
        assertTrue(ElsewireSecrets.matches(1, 0, 3, "User", "user"));
        assertTrue(ElsewireSecrets.matches(1, 3, 3, "user", "user"));
        assertFalse(ElsewireSecrets.matches(1, 3, 4, "user", "user"));
        assertFalse(ElsewireSecrets.matches(1, 3, 3, "user", "user1"));
        assertFalse(ElsewireSecrets.matches(1, 0, 1, "self", "self"));
        assertFalse(ElsewireSecrets.matches(1, 0, 0, "name", "name"));
    }

    @Test public void countsUtf8BytesAndRejectsEmptyOrNulText() {
        String boundary = "я".repeat(2048);
        assertTrue(ElsewireSecrets.validText(boundary));
        assertFalse(ElsewireSecrets.validText(boundary + "a"));
        assertFalse(ElsewireSecrets.validText(" \n\t"));
        assertFalse(ElsewireSecrets.validText("hi\0"));
    }
}
