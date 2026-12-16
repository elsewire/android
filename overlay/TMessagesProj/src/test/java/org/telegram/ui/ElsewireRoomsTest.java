package org.telegram.ui;

import org.junit.Test;
import org.telegram.tgnet.elsewire.PollSchedule;

import java.util.UUID;

import static org.junit.Assert.*;
import static org.telegram.ui.ElsewireRooms.*;

public final class ElsewireRoomsTest {
    @Test public void groupMembersCanWriteButChannelMembersCannot() {
        for (String kind : new String[]{"group", "channel"}) {
            assertTrue(canPost(kind, "owner"));
            assertTrue(canPost(kind, "admin"));
            assertFalse(canPost(kind, "removed"));
        }
        assertTrue(canPost("group", "member"));
        assertFalse(canPost("channel", "member"));
    }

    @Test public void ownersAreImmutableAndAdminsCannotRemoveEachOther() {
        for (String role : new String[]{"owner", "admin", "member", "removed"}) {
            assertFalse(canManage(role, "owner"));
            assertFalse(canManage(role, "removed"));
            assertFalse(canManage("member", role));
        }
        assertTrue(canManage("owner", "admin"));
        assertTrue(canManage("owner", "member"));
        assertTrue(canManage("admin", "member"));
        assertFalse(canManage("admin", "admin"));
    }

    @Test public void adminsAndMembersCanLeave() {
        assertTrue(canLeave("member"));
        assertTrue(canLeave("admin"));
        assertFalse(canLeave("owner"));
        assertFalse(canLeave("removed"));
    }

    @Test public void quietRoomsAndFailedReadsBackOffUntilActivityResumes() {
        PollSchedule cadence = new PollSchedule();
        assertEquals(3, cadence.success(false, false));
        for (int i = 0; i < 20; i++) cadence.success(true, false);
        assertEquals(12, cadence.success(true, false));
        assertEquals(3, cadence.success(false, false));
        assertTrue(cadence.failure(0) >= 8);
        assertTrue(cadence.failure(0) >= 16);
        assertEquals(90, cadence.failure(90));
        assertEquals(3, cadence.success(true, false));
    }

    @Test public void moderationUsesTheCurrentRosterIncludingAbsentAuthors() {
        for (String author : new String[]{"owner", "admin", "member", null}) {
            assertTrue(canDelete("owner", author, false));
            assertEquals("member".equals(author), canDelete("admin", author, false));
            assertFalse(canDelete("member", author, false));
        }
        assertTrue(canDelete("member", "member", true));
        assertTrue(canDelete("admin", "admin", true));
        assertFalse(canDelete("removed", null, true));
    }

    @Test public void lateReadsAndPausedCallbacksCannotReplaceNewerState() {
        Requests requests = new Requests();
        long refresh = requests.begin(false);
        assertEquals(0, requests.begin(false));
        long write = requests.begin(true);
        assertFalse(requests.complete(refresh));
        assertEquals(0, requests.begin(true));
        assertEquals(0, requests.begin(false));
        assertTrue(requests.complete(write));
        assertFalse(requests.complete(write));
        long oldPage = requests.begin(false);
        requests.invalidate();
        long fresh = requests.begin(false);
        assertFalse(requests.complete(oldPage));
        assertTrue(requests.complete(fresh));
    }

    @Test public void retriesKeepTheirNonceUntilEditedOrAccepted() {
        Submission pending = new Submission();
        String key = pending.key("Books");
        assertEquals(4, UUID.fromString(key).version());
        assertEquals(key, pending.key("Books"));
        String edited = pending.key("Other");
        assertNotEquals(key, edited);
        pending.clear();
        assertNotEquals(edited, pending.key("Other"));
    }
}
