package top.niunaijun.blackbox.fake.spoof;

import android.util.Log;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Starts/stops a profile's tunnel based on whether any of its virtual processes are running.
 * start()/stop() are placeholders for now: no Tor or proxy connection exists yet. This class only
 * gets the timing right (idle shutdown after TunnelConfig.IDLE_SHUTDOWN_MILLIS) so the real
 * connection code can be dropped in later without redesigning the lifecycle.
 */
public final class TunnelManager {
    private static final String TAG = "TunnelManager";
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor();
    private static final Map<Integer, ScheduledFuture<?>> PENDING_SHUTDOWN = new ConcurrentHashMap<>();
    private static final Map<Integer, Boolean> ACTIVE = new ConcurrentHashMap<>();

    private TunnelManager() {}

    /** Call when a process of a profile starts. Cancels any pending shutdown; starts the tunnel if idle. */
    public static void onProcessStarted(int userId) {
        ScheduledFuture<?> pending = PENDING_SHUTDOWN.remove(userId);
        if (pending != null) {
            pending.cancel(false);
        }
        if (!Boolean.TRUE.equals(ACTIVE.get(userId))) {
            start(userId);
        }
    }

    /** Call after a process dies. hasMoreProcesses: whether the profile still has other processes running. */
    public static void onProcessDied(int userId, boolean hasMoreProcesses) {
        if (hasMoreProcesses) return;
        // Cancel any shutdown already scheduled for this profile before scheduling a new one,
        // otherwise two near-simultaneous process deaths each queue their own timer and both fire.
        ScheduledFuture<?> previous = PENDING_SHUTDOWN.remove(userId);
        if (previous != null) {
            previous.cancel(false);
        }
        ScheduledFuture<?> future = SCHEDULER.schedule(() -> stop(userId),
                TunnelConfig.IDLE_SHUTDOWN_MILLIS, TimeUnit.MILLISECONDS);
        PENDING_SHUTDOWN.put(userId, future);
    }

    private static void start(int userId) {
        TunnelConfig cfg = TunnelConfig.defaultConfig(); // TODO: read the profile's own choice once settings exist
        ACTIVE.put(userId, true);
        Log.i(TAG, "Tunnel requested for userId=" + userId + ", mode=" + cfg.mode
                + " (placeholder: no real tunnel started yet)");
    }

    private static void stop(int userId) {
        PENDING_SHUTDOWN.remove(userId);
        ACTIVE.put(userId, false);
        Log.i(TAG, "Idle timeout reached for userId=" + userId + ", stopping the tunnel (placeholder)");
    }
}
