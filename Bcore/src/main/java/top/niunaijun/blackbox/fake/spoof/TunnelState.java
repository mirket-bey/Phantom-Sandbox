package top.niunaijun.blackbox.fake.spoof;

import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Locale;

import top.niunaijun.blackbox.core.env.BEnvironment;

/**
 * Per-profile bridge-state file ({@code blackbox/system/bridge-<userId>.json}): the one
 * piece of information shared between the server process (where {@link TunnelManager} and
 * sing-box live) and the virtual-app processes (where the native NetBridge connect() hook
 * runs). Single writer (TunnelManager via this class), read-only consumer is the native
 * hook — no locking needed because writes are atomic: tmp file + fsync + rename
 * (same recipe as {@link SpoofStore}'s persistence).
 *
 * Schema (keys are parsed literally by NetBridge.cpp — keep in sync):
 * {"state":"starting|ready|failed|off","port":<int>,"user":"","pass":"","updatedAt":<ms>}
 * user/pass are v1 placeholders for a future authenticated sing-box inbound; the hook
 * speaks SOCKS5 username/password auth when they are non-empty.
 */
public final class TunnelState {
    private static final String TAG = "TunnelState";

    public enum State { STARTING, READY, FAILED, OFF }

    private TunnelState() {}

    public static File fileFor(int userId) {
        return new File(BEnvironment.getSystemDir(), "bridge-" + userId + ".json");
    }

    /**
     * Heartbeat touch of a READY bridge file (TunnelManager's 5s tick). Identical write,
     * silent: NetBridge watches updatedAt and treats a stale READY as writer-death
     * (fail closed), so this must run periodically without flooding the log.
     */
    public static void beat(int userId, int port) {
        writeQuiet(userId, State.READY, port);
    }

    /** Never throws: the server must keep running even if the bridge state can't be saved. */
    public static void write(int userId, State state, int port) {
        writeInternal(userId, state, port, true);
    }

    private static void writeQuiet(int userId, State state, int port) {
        writeInternal(userId, state, port, false);
    }

    private static void writeInternal(int userId, State state, int port, boolean log) {
        File target = fileFor(userId);
        File tmp = new File(target.getAbsolutePath() + ".tmp");
        try {
            if (tmp.getParentFile() != null) {
                //noinspection ResultOfMethodCallIgnored
                tmp.getParentFile().mkdirs();
            }
            JSONObject json = new JSONObject();
            json.put("state", state.name().toLowerCase(Locale.US));
            json.put("port", port);
            json.put("user", "");
            json.put("pass", "");
            json.put("updatedAt", System.currentTimeMillis());
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.toString().getBytes("UTF-8"));
                out.flush();
                out.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            if (!tmp.renameTo(target)) {
                Log.e(TAG, "rename failed for " + target.getAbsolutePath());
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return;
            }
            if (log) {
                Log.d(TAG, "bridge state userId=" + userId + " -> " + state + " port=" + port);
            }
        } catch (Exception e) {
            Log.w(TAG, "failed to write bridge state for userId=" + userId, e);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
