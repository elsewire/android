package org.telegram.tgnet.elsewire;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.spec.ECPoint;

final class AuthData {
    static final int FILE_SIZE = 82;

    static byte[] read(InputStream input) throws IOException {
        byte[] bytes = new byte[FILE_SIZE];
        if (input == null) throw new IOException("Missing key file");
        new java.io.DataInputStream(input).readFully(bytes);
        if (input.read() != -1) throw new IOException("Trailing key file data");
        return bytes;
    }

    static byte[] point(ECPoint point) {
        byte[] bytes = new byte[65];
        bytes[0] = 4;
        coordinate(point.getAffineX(), bytes, 1);
        coordinate(point.getAffineY(), bytes, 33);
        return bytes;
    }

    private static void coordinate(BigInteger value, byte[] bytes, int start) {
        if (value.signum() < 0 || value.bitLength() > 256) throw new IllegalArgumentException();
        // BigInteger may prefix a 32-byte coordinate with a sign byte or omit zero padding.
        byte[] coordinate = value.toByteArray();
        int length = Math.min(coordinate.length, 32);
        System.arraycopy(coordinate, coordinate.length - length, bytes, start + 32 - length, length);
    }
}
