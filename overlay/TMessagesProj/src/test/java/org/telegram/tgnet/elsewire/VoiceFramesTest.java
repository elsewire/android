package org.telegram.tgnet.elsewire;

import org.junit.Test;

import static org.junit.Assert.*;

public final class VoiceFramesTest {
    private static byte[] speech(int marker) {
        byte[] frame = new byte[640];
        frame[0] = (byte) marker;
        return frame;
    }

    @Test public void delayedTickGetsOnlyFreshestFrameAndNeverRepeatsIt() {
        VoiceFrames frames = new VoiceFrames();
        assertArrayEquals(new byte[640], frames.send());
        frames.capture(frames.captureEpoch(), speech(1), 640);
        frames.capture(frames.captureEpoch(), speech(2), 640);
        assertArrayEquals(speech(2), frames.send());
        assertArrayEquals(new byte[640], frames.send());
    }

    @Test public void muteClearsQueuedSpeechAndDoesNotInterruptPlayback() {
        VoiceFrames frames = new VoiceFrames();
        frames.capture(frames.captureEpoch(), speech(1), 640);
        frames.mute(true);
        assertArrayEquals(new byte[640], frames.send());
        frames.capture(frames.captureEpoch(), speech(2), 640);
        frames.receive(speech(3));
        assertArrayEquals(speech(3), frames.play());
        frames.mute(false);
        assertArrayEquals(new byte[640], frames.send());
        frames.capture(frames.captureEpoch(), speech(4), 640);
        assertArrayEquals(speech(4), frames.send());
    }

    @Test public void partialReadsCrossFramesButNeverCrossMute() {
        VoiceFrames frames = new VoiceFrames();
        frames.capture(frames.captureEpoch(), speech(1), 638);
        frames.capture(frames.captureEpoch(), speech(2), 4);
        byte[] expected = speech(1);
        expected[638] = 2;
        assertArrayEquals(expected, frames.send());
        frames.capture(frames.captureEpoch(), speech(3), 636);
        frames.mute(true);
        frames.mute(false);
        frames.capture(frames.captureEpoch(), speech(4), 2);
        assertArrayEquals(new byte[640], frames.send());
        frames.capture(frames.captureEpoch(), new byte[638], 638);
        assertArrayEquals(speech(4), frames.send());
    }

    @Test public void invalidFramesCannotReplacePendingPlayback() {
        VoiceFrames frames = new VoiceFrames();
        frames.receive(speech(1));
        frames.receive(speech(2));
        assertThrows(IllegalArgumentException.class, () -> frames.receive(new byte[639]));
        assertThrows(IllegalArgumentException.class, () -> frames.receive(new byte[641]));
        assertArrayEquals(speech(2), frames.play());
        frames.advance(640);
        assertNull(frames.play());
    }

    @Test public void inFlightMicReadCannotCrossRapidMuteAndUnmute() {
        VoiceFrames frames = new VoiceFrames();
        long epoch = frames.captureEpoch();
        frames.mute(true);
        assertEquals(0, frames.captureEpoch());
        frames.mute(false);
        assertNotEquals(epoch, frames.captureEpoch());
        frames.capture(epoch, speech(1), 640);
        assertArrayEquals(new byte[640], frames.send());
    }

    @Test public void partialPlaybackResumesBeforeTheLatestQueuedFrame() {
        VoiceFrames frames = new VoiceFrames();
        frames.receive(speech(1));
        assertArrayEquals(speech(1), frames.play());
        frames.advance(0);
        frames.receive(speech(2));
        assertArrayEquals(speech(1), frames.play());
        frames.advance(160);
        frames.receive(speech(3));
        assertArrayEquals(speech(1), frames.play());
        assertEquals(160, frames.played());
        frames.advance(480);
        assertArrayEquals(speech(3), frames.play());
        assertEquals(0, frames.played());
    }
}
