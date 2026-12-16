package org.telegram.tgnet.elsewire;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.spec.ECPoint;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class AuthDataTest {
    @Test
    public void fixedSizeReopenRejectsTruncationAndTrailingData() throws Exception {
        byte[] file = new byte[82];
        new Random(12).nextBytes(file);
        assertArrayEquals(file, AuthData.read(new ByteArrayInputStream(file)));
        assertThrows(IOException.class, () -> AuthData.read(null));
        for (int length : new int[]{0, 1, 81, 83, 8192}) {
            ByteArrayInputStream input = new ByteArrayInputStream(new byte[length]);
            assertThrows(IOException.class, () -> AuthData.read(input));
            assertEquals(Math.max(0, length - 83), input.available());
        }
    }

    @Test
    public void pointEncodingHandlesUnsignedCoordinatesAndLeadingZeroes() {
        byte[] expected = new byte[65];
        expected[0] = 4;
        expected[32] = 1;
        expected[33] = (byte) 128;
        ECPoint point = new ECPoint(BigInteger.ONE, BigInteger.ONE.shiftLeft(255));
        assertArrayEquals(expected, AuthData.point(point));
        assertThrows(IllegalArgumentException.class, () ->
                AuthData.point(new ECPoint(BigInteger.ONE.shiftLeft(256), BigInteger.ONE)));
        assertThrows(IllegalArgumentException.class, () ->
                AuthData.point(new ECPoint(BigInteger.ONE, BigInteger.ONE.negate())));
    }
}
