package org.telegram.tgnet.elsewire;

/** Single-slot handoff. A slow network must never produce a backlog of old speech. */
final class VoiceFrames {
    static final int SIZE = 640;
    private byte[] partial = new byte[SIZE];
    private int used;
    private byte[] captured;
    private byte[] received;
    private boolean muted;
    private long epoch = 1;
    private byte[] playing;
    private int played;

    synchronized void mute(boolean value) {
        if (value == muted) return;
        muted = value;
        epoch++;
        used = 0;
        captured = null;
    }

    synchronized long captureEpoch() {
        return muted ? 0 : epoch;
    }

    synchronized void capture(long readEpoch, byte[] buffer, int count) {
        if (muted || readEpoch != epoch) return;
        int offset = 0;
        while (offset < count) {
            int length = Math.min(SIZE - used, count - offset);
            System.arraycopy(buffer, offset, partial, used, length);
            used += length;
            offset += length;
            if (used == SIZE) {
                captured = partial;
                partial = new byte[SIZE];
                used = 0;
            }
        }
    }

    synchronized byte[] send() {
        byte[] frame = captured;
        captured = null;
        return frame == null ? new byte[SIZE] : frame;
    }

    synchronized void receive(byte[] frame) {
        if (frame.length != SIZE) throw new IllegalArgumentException();
        received = frame;
    }

    synchronized byte[] play() {
        if (playing == null) {
            playing = received;
            received = null;
            played = 0;
        }
        return playing;
    }

    // Only the audio thread consumes playback. A short write retains the unplayed tail.
    int played() {
        return played;
    }

    void advance(int count) {
        played += count;
        if (played == SIZE) playing = null;
    }
}
