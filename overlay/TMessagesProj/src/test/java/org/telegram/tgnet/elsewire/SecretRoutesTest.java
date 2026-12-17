package org.telegram.tgnet.elsewire;

import org.junit.Test;

import static org.junit.Assert.*;

public final class SecretRoutesTest {
    @Test public void cachedDataRequiresTheSameAccountBeforeTheDeadline() {
        SecretRoutes routes = new SecretRoutes(5, 1000, false);
        assertEquals(1, routes.remaining(5, 999));
        assertEquals(0, routes.remaining(5, 1000));
        assertEquals(0, routes.remaining(5, 1001));
        assertEquals(0, routes.remaining(6, 999));
        assertEquals(0, routes.remaining(5, -1));
    }

    @Test public void preferenceAffectsOnlyNewDirectChats() {
        SecretRoutes routes = new SecretRoutes(5, 1000, true);
        routes.message(5, 6);
        routes.message(7, 5);
        routes.pin(7);
        assertFalse(routes.opensSecret(6));
        assertFalse(routes.opensSecret(7));
        assertFalse(routes.opensSecret(5));
        assertFalse(routes.opensSecret(-5));
        assertFalse(routes.opensSecret(0));
        assertTrue(routes.opensSecret(8));
    }

    @Test public void switchingBackToCloudKeepsPinnedChatsSecret() {
        SecretRoutes routes = new SecretRoutes(5, 1000, false);
        routes.pin(6);
        assertTrue(routes.opensSecret(6));
        assertFalse(routes.opensSecret(7));
    }
}
