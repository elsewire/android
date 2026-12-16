package org.telegram.ui;

import java.util.UUID;

/** Presentation rules only. The server checks authorization again for every operation. */
final class ElsewireRooms {
    static boolean canPost(String kind, String role) {
        return "owner".equals(role) || "admin".equals(role)
                || ("group".equals(kind) && "member".equals(role));
    }

    static boolean canLeave(String role) {
        return "member".equals(role) || "admin".equals(role);
    }

    static boolean canManage(String role, String target) {
        return "owner".equals(role) && ("member".equals(target) || "admin".equals(target))
                || "admin".equals(role) && "member".equals(target);
    }

    static boolean canDelete(String role, String authorRole, boolean own) {
        return "owner".equals(role) || "admin".equals(role) && (own || "member".equals(authorRole))
                || "member".equals(role) && own;
    }

    /** Retain the nonce on an ambiguous failure, even if a background refresh succeeds. */
    static final class Submission {
        private String payload;
        private String id;

        String key(String value) {
            if (!value.equals(payload)) {
                payload = value;
                id = UUID.randomUUID().toString();
            }
            return id;
        }

        void clear() {
            payload = id = null;
        }
    }

    /** A user action supersedes a pending read. Reads cannot supersede a user action. */
    static final class Requests {
        private long sequence;
        private boolean submitting;
        private boolean reading;

        long begin(boolean action) {
            if (submitting || reading && !action) return 0;
            reading = !action;
            submitting = action;
            return ++sequence;
        }

        boolean complete(long ticket) {
            if (ticket != sequence || ticket == 0) return false;
            invalidate();
            return true;
        }

        void invalidate() {
            ++sequence;
            submitting = reading = false;
        }

        boolean busy() {
            return submitting;
        }
    }
}
