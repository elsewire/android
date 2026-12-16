package org.telegram.tgnet.elsewire;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Enforce the wire limit even when a document provider omits or understates its size. */
public final class DocumentStreams {
    static final long LIMIT = 2_000_000_000L;

    private static final String TOKEN = "[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*";
    private static final Pattern MIME = Pattern.compile(TOKEN + "/" + TOKEN);

    private DocumentStreams() {}

    static String mimeType(String mime) {
        return mime != null && mime.length() <= 127 && MIME.matcher(mime).matches()
                ? mime : "application/octet-stream";
    }

    /** Keep names legible when the stock UI strips reserved characters from picker titles. */
    public static String displayName(String name) {
        return neutralizeDirection(name).replaceAll("[<>:\"|?*]", "_");
    }

    static final class TooLarge extends IOException {}

    static String filename(String name) throws IOException {
        if (name == null || name.length() > 255 || name.getBytes(StandardCharsets.UTF_8).length > 255
                || name.matches("\\p{Z}*(?:\\.{1,2}\\p{Z}*)?")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IOException("Invalid document name");
        }
        return neutralizeDirection(name);
    }

    private static String neutralizeDirection(String name) {
        return name.replaceAll("[\\u061C\\u200E\\u200F\\u2028-\\u202E\\u2066-\\u2069]", "_");
    }

    static void copy(InputStream input, OutputStream output, long limit, BooleanSupplier active) throws IOException {
        copy(input, output, limit, -1, active);
    }

    static void copy(InputStream input, OutputStream output, long limit, long expected, BooleanSupplier active)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        while (active.getAsBoolean()) {
            int read = input.read(buffer);
            if (read == -1) {
                if (total == 0) throw new IOException("Empty document");
                if (expected >= 0 && total != expected) throw new IOException("Document size changed");
                return;
            }
            if (read == 0) throw new IOException("Stalled document provider");
            total += read;
            if (total > limit) throw new TooLarge();
            if (!active.getAsBoolean()) throw new InterruptedIOException();
            output.write(buffer, 0, read);
        }
        throw new InterruptedIOException();
    }
}
