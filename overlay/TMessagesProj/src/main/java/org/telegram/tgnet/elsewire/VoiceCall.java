package org.telegram.tgnet.elsewire;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One foreground conversation owns one thread and its native, thread-local call. */
public final class VoiceCall {
    public interface Listener {
        void changed(VoiceCall call, String phase, boolean direct);
    }

    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final SecretChats chats;
    private final Listener listener;
    private final Context context = ApplicationLoader.applicationContext;
    private final PowerManager power = context.getSystemService(PowerManager.class);
    private final KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
    private ScheduledFuture<?> next;
    private volatile boolean closed, ending;
    private volatile VoiceAudio audio;
    private String phase = "";
    private boolean direct;
    private boolean authorized;

    VoiceCall(SecretChats chats, Listener listener) {
        this.chats = chats;
        this.listener = listener;
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    synchronized void open(JSONObject command) {
        if (!closed) worker.execute(() -> exchange(command));
    }

    public synchronized void respond(boolean answer) {
        if (closed) return;
        worker.execute(() -> {
            if ((answer ? "ringing" : "idle").equals(phase)) run(answer ? "answer" : "dial");
        });
    }

    public synchronized void hangup() {
        if (closed || ending) return;
        ending = true;
        if (audio != null) audio.stop();
        worker.execute(() -> run("hangup"));
    }

    public void mute(boolean muted) {
        VoiceAudio device = audio;
        if (device != null) device.frames.mute(muted);
    }

    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (audio != null) audio.stop();
        worker.execute(() -> {
            try {
                NativeBridge.call("{\"op\":\"voice\",\"action\":\"close\"}");
            } catch (RuntimeException | LinkageError ignored) {
                // Thread exit also drops the native state.
            }
        });
        worker.shutdown();
    }

    synchronized void fail() {
        if (closed) return;
        close();
        AndroidUtilities.runOnUIThread(() -> listener.changed(this, "closed", false));
    }

    private boolean available() {
        return !closed && chats.remainingMillis() > 0 && power.isInteractive() && !keyguard.isKeyguardLocked();
    }

    private boolean permitted() {
        return available() && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void run(String action) {
        if (closed || ending && !"hangup".equals(action)) return;
        try {
            JSONObject request = Session.command("voice", "action", action);
            if ("dial".equals(action) || "answer".equals(action)) {
                if (!permitted()) throw new IllegalStateException();
                authorized = true;
            } else if ("tick".equals(action) && audio != null) {
                if (!permitted()) throw new IllegalStateException();
                request.put("pcm", Base64.encodeToString(audio.frames.send(), Base64.NO_WRAP));
            }
            exchange(request);
        } catch (Exception error) {
            fail();
        }
    }

    private void exchange(JSONObject command) {
        if (closed) return;
        if (next != null) next.cancel(false);
        long start = SystemClock.elapsedRealtime();
        try {
            if (!available()) throw new IllegalStateException();
            JSONObject result = new JSONObject(NativeBridge.call(command.toString()));
            if (!available() || result.has("error")) throw new IllegalStateException();
            String state = result.getString("phase");
            boolean peerToPeer = "direct".equals(result.getString("route"));
            int interval = switch (state) {
                case "connected" -> 40;
                case "ringing", "dialing" -> 200;
                case "idle" -> 1000;
                default -> throw new IllegalStateException();
            };
            synchronized (this) {
                if (closed) return;
                // Hangup may have raced an in-flight answer or poll. Never start the mic in that case.
                if (ending && !"hangup".equals(command.getString("action"))) return;
                ending = false;
                if ("connected".equals(state)) {
                    if (!authorized) throw new IllegalStateException();
                    if (audio == null) {
                        audio = new VoiceAudio(this::permitted, this::fail);
                        audio.start();
                    }
                    if (result.has("pcm")) {
                        audio.frames.receive(Base64.decode(result.getString("pcm"), Base64.NO_WRAP));
                    }
                } else {
                    if (audio != null) audio.stop();
                    audio = null;
                    if (!"dialing".equals(state)) authorized = false;
                }
                if (!phase.equals(state) || direct != peerToPeer) {
                    phase = state;
                    direct = peerToPeer;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!closed) listener.changed(this, state, peerToPeer);
                    });
                }
                long elapsed = SystemClock.elapsedRealtime() - start;
                next = worker.schedule(() -> run("tick"), Math.max(0, interval - elapsed), TimeUnit.MILLISECONDS);
            }
        } catch (Exception | LinkageError failure) {
            fail();
        }
    }
}
