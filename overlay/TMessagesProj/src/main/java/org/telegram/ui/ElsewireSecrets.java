package org.telegram.ui;

import java.nio.charset.StandardCharsets;

final class ElsewireSecrets {
    static boolean validText(String text) {
        return !text.trim().isEmpty() && text.indexOf('\0') < 0
                && text.getBytes(StandardCharsets.UTF_8).length <= 4096;
    }

    static boolean matches(long self, long requested, long found, String entered, String actual) {
        return found > 0 && found != self && (requested == 0 || found == requested)
                && !entered.isEmpty() && entered.equalsIgnoreCase(actual);
    }

    private ElsewireSecrets() {}
}
