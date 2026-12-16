package org.telegram.ui;

/** UI eligibility uses the last server clock reading. The server authorizes every action. */
final class ElsewireSecurity {
    enum Action { NONE, START, FINISH, CANCEL }

    static Action recovery(long now, long trustedAt, boolean pending, boolean initiator, long ready, long expires) {
        if (trustedAt <= 0 || now < trustedAt) return Action.NONE;
        if (!pending) return Action.START;
        if (now >= expires) return Action.NONE;
        if (!initiator) return Action.CANCEL;
        return now >= ready ? Action.FINISH : Action.NONE;
    }

    static String base32(byte[] secret) {
        StringBuilder text = new StringBuilder();
        int word = 0, bits = 0;
        for (byte b : secret) {
            word = (word << 8) | (b & 255);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                text.append("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".charAt((word >>> bits) & 31));
            }
        }
        if (bits != 0) text.append("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".charAt((word << (5 - bits)) & 31));
        return text.toString();
    }
}
