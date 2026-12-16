package org.telegram.tgnet.elsewire;

import java.util.concurrent.ThreadLocalRandom;

/** One schedule per polling loop, confined to its owning thread. Durations are seconds. */
public final class PollSchedule {
    private int quiet;
    private int failures;

    public void reset() {
        quiet = 0;
        failures = 0;
    }

    public int success(boolean unchanged, boolean more) {
        failures = 0;
        quiet = unchanged && !more ? Math.min(20, quiet + 1) : 0;
        if (more) return 0;
        if (quiet >= 20) return 12;
        return quiet >= 10 ? 6 : 3;
    }

    public int failure(int retryAfter) {
        quiet = 0;
        int delay = 8 << failures;
        failures = Math.min(3, failures + 1);
        // Keep the server delay as a lower bound while spreading reconnects.
        return Math.max(retryAfter, delay + ThreadLocalRandom.current().nextInt(delay / 4));
    }
}
