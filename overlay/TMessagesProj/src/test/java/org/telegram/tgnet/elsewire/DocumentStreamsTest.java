package org.telegram.tgnet.elsewire;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class DocumentStreamsTest {
    @Test
    public void preservesAFileAcrossBuffersAndAcceptsExactLimit() throws Exception {
        byte[] source = new byte[262145];
        new Random(12).nextBytes(source);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DocumentStreams.copy(new ByteArrayInputStream(source), output, source.length, () -> true);
        assertArrayEquals(source, output.toByteArray());
        assertEquals(2_000_000_000L, DocumentStreams.LIMIT);
    }

    @Test
    public void rejectsEmptyAndOversizedStreamsWithoutWritingPastTheLimit() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertThrows(IOException.class, () -> DocumentStreams.copy(
                new ByteArrayInputStream(new byte[0]), output, 100, () -> true));
        assertEquals(0, output.size());
        assertThrows(DocumentStreams.TooLarge.class, () -> DocumentStreams.copy(
                new ByteArrayInputStream(new byte[65537]), output, 65536, () -> true));
        assertTrue(output.size() <= 65536);
    }

    @Test
    public void stopsCopyingWhenTheAccountChanges() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        AtomicInteger checks = new AtomicInteger();
        assertThrows(InterruptedIOException.class, () -> DocumentStreams.copy(
                new ByteArrayInputStream(new byte[65537]), output, DocumentStreams.LIMIT,
                () -> checks.getAndIncrement() == 0));
        assertEquals(0, output.size());
    }

    @Test
    public void checksNamesInUtf8AndNeutralizesDirectionOverrides() throws Exception {
        String name = "é".repeat(127) + "a";
        assertEquals(name, DocumentStreams.filename(name));
        assertEquals("notes_gnp.exe", DocumentStreams.filename("notes\u202egnp.exe"));
        for (String invalid : new String[]{null, "", "  ", ".", "..", " . ", "\u00a0.. ", "\u2002", "p/q", "p\\q", "line\nbreak", name + "a"}) {
            assertThrows(IOException.class, () -> DocumentStreams.filename(invalid));
        }
    }

    @Test
    public void detectsTruncatedAndChangedProviderInput() {
        for (long expected : new long[]{1, 3}) {
            assertThrows(IOException.class, () -> DocumentStreams.copy(
                    new ByteArrayInputStream(new byte[2]), new ByteArrayOutputStream(), 10, expected, () -> true));
        }
    }

    @Test
    public void preservesVisibleNamesAndUsesFallbackForUnsupportedTypes() {
        assertEquals("_.._", DocumentStreams.displayName("<..>"));
        assertEquals("notes_gnp.exe", DocumentStreams.displayName("notes\u202egnp.exe"));
        assertEquals("旅行 🐾.txt", DocumentStreams.displayName("旅行 🐾.txt"));
        assertEquals("image/svg+xml", DocumentStreams.mimeType("image/svg+xml"));
        for (String invalid : new String[]{null, "", "image/", "a/b/c", "text/plain;x", "a/" + "x".repeat(126)}) {
            assertEquals("application/octet-stream", DocumentStreams.mimeType(invalid));
        }
    }
}
