package org.telegram.ui;

import org.junit.Test;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.telegram.ui.ElsewireSecurity.Action.*;
import static org.telegram.ui.ElsewireSecurity.recovery;

public final class ElsewireSecurityTest {
    @Test
    public void base32UsesTheAuthenticatorAlphabetWithoutPadding() {
        assertEquals("MY", ElsewireSecurity.base32(new byte[]{102}));
        assertEquals("74", ElsewireSecurity.base32(new byte[]{-1}));
        assertEquals("MZXW6YTBOI", ElsewireSecurity.base32("foobar".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
                ElsewireSecurity.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    public void unboundOrYoungDevicesCannotStartOrCancel() {
        long trust = 72 * 3600000L;
        assertEquals(NONE, recovery(trust, 0, false, false, 0, 0));
        assertEquals(NONE, recovery(trust - 1, trust, false, false, 0, 0));
        assertEquals(NONE, recovery(trust - 1, trust, true, false, trust, trust + 1));
        assertEquals(START, recovery(trust, trust, false, false, 0, 0));
    }

    @Test
    public void finishAndCancelAreDisjointUntilExpiry() {
        long trust = 72 * 3600000L;
        long ready = trust + 24 * 3600000L;
        long end = ready + 24 * 3600000L;
        assertEquals(NONE, recovery(ready - 1, trust, true, true, ready, end));
        assertEquals(CANCEL, recovery(ready - 1, trust, true, false, ready, end));
        assertEquals(FINISH, recovery(ready, trust, true, true, ready, end));
        assertEquals(CANCEL, recovery(ready, trust, true, false, ready, end));
        assertEquals(NONE, recovery(end, trust, true, true, ready, end));
        assertEquals(NONE, recovery(end, trust, true, false, ready, end));
    }
}
