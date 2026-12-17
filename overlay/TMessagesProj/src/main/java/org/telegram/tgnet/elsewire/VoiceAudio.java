package org.telegram.tgnet.elsewire;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.telegram.tgnet.elsewire.VoiceFrames.SIZE;

/** Keep hardware lifetime independent of a potentially stalled JNI network exchange. */
final class VoiceAudio {
    private static final int RATE = 8000;
    private static final int FORMAT = AudioFormat.ENCODING_PCM_16BIT;
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();
    private final BooleanSupplier allowed;
    private final Runnable failure;
    final VoiceFrames frames = new VoiceFrames();
    private AudioRecord input;
    private long inputEpoch;
    private AudioTrack output;
    private final byte[] buffer = new byte[SIZE];
    private volatile boolean stopped;

    VoiceAudio(BooleanSupplier allowed, Runnable failure) {
        this.allowed = allowed;
        this.failure = failure;
    }

    void start() {
        io.execute(this::pump);
    }

    synchronized void stop() {
        if (stopped) return;
        stopped = true;
        io.execute(() -> {
            try {
                if (input != null) input.release();
            } finally {
                if (output != null) output.release();
            }
        });
        io.shutdown();
    }

    private void openOutput() {
        int out = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, FORMAT);
        if (out <= 0) throw new IllegalStateException();
        output = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(FORMAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(out, 3 * SIZE)).build();
        output.play();
    }

    private void capture() {
        long epoch = frames.captureEpoch();
        // Recreate even after a rapid mute/unmute so the OS buffer cannot cross that boundary.
        if (input != null && epoch != inputEpoch) {
            input.release();
            input = null;
        }
        if (epoch == 0 || stopped) return;
        if (input == null) {
            int in = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, FORMAT);
            if (in <= 0) throw new IllegalStateException();
            inputEpoch = epoch;
            input = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, FORMAT, Math.max(in, 3 * SIZE));
            if (stopped || frames.captureEpoch() != epoch) return;
            if (!allowed.getAsBoolean()) throw new IllegalStateException();
            input.startRecording();
            if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
        }
        int count = input.read(buffer, 0, SIZE, AudioRecord.READ_NON_BLOCKING);
        if (count < 0) throw new IllegalStateException();
        frames.capture(epoch, buffer, count);
    }

    private void pump() {
        if (stopped) return;
        try {
            if (!allowed.getAsBoolean()) throw new IllegalStateException();
            if (output == null) openOutput();
            capture();
            byte[] frame = frames.play();
            if (frame != null && !stopped) {
                int offset = frames.played();
                int count = output.write(frame, offset, SIZE - offset, AudioTrack.WRITE_NON_BLOCKING);
                if (count < 0) throw new IllegalStateException();
                frames.advance(count);
            }
            synchronized (this) {
                if (!stopped) io.schedule(this::pump, 10, TimeUnit.MILLISECONDS);
            }
        } catch (RuntimeException error) {
            if (!stopped) {
                stop();
                failure.run();
            }
        }
    }
}
