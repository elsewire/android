package org.telegram.tgnet.elsewire;

import java.util.HashSet;
import java.util.Set;

/** Built by the account worker, then published once for synchronous navigation. */
final class SecretRoutes {
    private final long self, expires;
    private final boolean enabled;
    private final Set<Long> pinned = new HashSet<>();
    private final Set<Long> cloud = new HashSet<>();

    SecretRoutes(long self, long expires, boolean enabled) {
        this.expires = expires;
        this.self = self;
        this.enabled = enabled;
    }

    long remaining(long accountId, long now) {
        return self > 0 && self == accountId && now >= 0 && now < expires ? expires - now : 0;
    }

    void pin(long peer) {
        pinned.add(peer);
    }

    void message(long sender, long recipient) {
        if (sender == self) cloud.add(recipient);
        if (recipient == self) cloud.add(sender);
    }

    boolean opensSecret(long peer) {
        // A cloud history remains reachable even with a parallel Secret Chat.
        return peer > 0 && peer != self && !cloud.contains(peer) && (enabled || pinned.contains(peer));
    }
}
