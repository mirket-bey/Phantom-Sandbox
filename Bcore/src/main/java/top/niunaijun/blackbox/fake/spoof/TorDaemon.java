package top.niunaijun.blackbox.fake.spoof;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.File;

/**
 * Starts/stops the per-profile Tor daemons ({@link PhantomTorService}, each in its own process).
 *
 * Why one daemon per TOR profile instead of one shared daemon: tor's library API allows exactly
 * one instance per process, and exit selection (ExitNodes/StrictNodes) is a GLOBAL torrc setting —
 * a shared daemon can isolate circuits (IsolateSOCKSAuth) but can never give profile A a French
 * exit and profile B a German one. Since the product caps concurrent Tor profiles at
 * TunnelConfig.DEFAULT_TOR_MAX_CIRCUITS anyway, each profile simply gets its own daemon slot:
 * bounded resource use, per-profile exit-country pinning, and the same process-lifecycle
 * shutdown trick as before (tor cannot be stopped in-process; killing its process is the stop).
 *
 * Slot N lives in process ":phantom_tor" (N=0) / ":phantom_tor2" (N=1) — every slot needs its
 * own manifest service entry (see the PhantomTorService2 alias), so MAX_SLOTS must match the
 * number of entries declared in AndroidManifest.xml.
 *
 * The device-wide cap itself is enforced by TunnelManager (slot reservation), not here.
 */
final class TorDaemon {
    private static final String TAG = "TorDaemon";

    private static final int BASE_SOCKS_PORT = 39050;
    /** Daemon slot count == max concurrent TOR profiles. Keep in sync with the manifest! */
    static final int MAX_SLOTS = TunnelConfig.DEFAULT_TOR_MAX_CIRCUITS;

    private static final boolean[] sWanted = new boolean[MAX_SLOTS];

    private TorDaemon() {}

    /** The loopback SOCKS port of a daemon slot (sing-box TOR outbounds connect here). */
    static int socksPort(int slot) {
        return BASE_SOCKS_PORT + slot;
    }

    /** Inverse of socksPort — the daemon process derives its liveness-beacon slot from it. */
    static int slotForPort(int port) {
        return port - BASE_SOCKS_PORT;
    }

    /**
     * Re-issue the start for a slot the manager believes is running (TunnelManager heartbeat
     * does this when the slot's liveness beacon goes stale = the process died silently).
     * Harmless when the daemon is actually alive: onStartCommand early-returns on
     * torStarting; the real point is reviving a dead one (tor's START_NOT_STICKY means the
     * system will NOT resurrect it — this watchdog is the only revive path).
     */
    static void reassure(Context context, int slot, String exitCountry) {
        if (slot < 0 || slot >= MAX_SLOTS) return;
        sWanted[slot] = true;
        issueStart(context, slot, exitCountry);
    }

    /**
     * Idempotent. Non-blocking: tor bootstraps in its own process; callers may proceed.
     *
     * @param exitCountry ISO 3166-1 alpha-2 country the exit MUST be in (the profile's map
     *                    region), or "" / null for "tor chooses" (random exit, previous v1
     *                    behavior).
     */
    static void ensureRunning(Context context, int slot, String exitCountry) {
        if (slot < 0 || slot >= MAX_SLOTS) throw new IllegalArgumentException("bad tor slot " + slot);
        if (sWanted[slot]) return;
        sWanted[slot] = true;
        issueStart(context, slot, exitCountry);
    }

    private static void issueStart(Context context, int slot, String exitCountry) {
        File baseDir = new File(context.getFilesDir(), "tor" + slot);
        //noinspection ResultOfMethodCallIgnored
        baseDir.mkdirs();
        Intent intent = daemonIntent(context, slot);
        intent.putExtra(PhantomTorService.EXTRA_DATA_DIR, new File(baseDir, "state").getAbsolutePath());
        intent.putExtra(PhantomTorService.EXTRA_SOCKS_PORT, socksPort(slot));
        intent.putExtra(PhantomTorService.EXTRA_LOG_PATH, new File(baseDir, "tor.log").getAbsolutePath());
        intent.putExtra(PhantomTorService.EXTRA_EXIT_COUNTRY, exitCountry == null ? "" : exitCountry);
        try {
            context.startService(intent);
            Log.i(TAG, "Tor daemon start requested slot=" + slot + " (SOCKS 127.0.0.1:"
                    + socksPort(slot) + ", exit=" + (exitCountry == null || exitCountry.isEmpty()
                    ? "random" : exitCountry) + ")");
        } catch (Exception e) {
            // Android 12 background-start limits or missing process: back off cleanly.
            sWanted[slot] = false;
            Log.e(TAG, "Failed to start tor daemon service slot=" + slot, e);
        }
    }

    /** Idempotent. Ends that slot's tor process; tor state on disk survives for the next start. */
    static void shutdown(Context context, int slot) {
        if (slot < 0 || slot >= MAX_SLOTS || !sWanted[slot]) return;
        forceStop(context, slot);
    }

    /** Stop regardless of what this process believes about the slot — used by the
     *  heartbeat when a beacon is alive but nobody reserved that slot (lost stop intent). */
    static void forceStop(Context context, int slot) {
        if (slot < 0 || slot >= MAX_SLOTS) return;
        sWanted[slot] = false;
        try {
            context.stopService(daemonIntent(context, slot));
            Log.i(TAG, "Tor daemon stop requested slot=" + slot);
        } catch (Exception e) {
            Log.w(TAG, "Failed to stop tor daemon service slot=" + slot, e);
        }
    }

    /**
     * Intent by class NAME rather than class literal: referencing PhantomTorService.class
     * would load its static initializer (System.loadLibrary("phantotor")) into the *caller*
     * process, which must not have tor loaded — tor may only run in :phantom_tor[2].
     * Slot 1 targets a manifest service-alias bound to the same class but a distinct process.
     */
    private static Intent daemonIntent(Context context, int slot) {
        String cls = slot == 0
                ? "top.niunaijun.blackbox.fake.spoof.PhantomTorService"
                : "top.niunaijun.blackbox.fake.spoof.PhantomTorService2";
        return new Intent().setClassName(context.getPackageName(), cls);
    }
}
