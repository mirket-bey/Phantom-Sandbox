package top.niunaijun.blackbox.fake.spoof;

import android.util.Log;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Starts/stops a profile's tunnel based on whether any of its virtual processes are running.
 * The tunnel itself is a {@link SingBoxTunnel} (in-process sing-box with a local SOCKS5
 * inbound). All libbox/Go calls are funnelled through one background thread so callers on
 * binder threads never block on them and we never call into libbox from a libbox callback
 * thread. Mode/parameters come from {@link TunnelConfig}; NONE means no tunnel at all.
 */
public final class TunnelManager {
    private static final String TAG = "TunnelManager";
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor();
    private static final Map<Integer, ScheduledFuture<?>> PENDING_SHUTDOWN = new ConcurrentHashMap<>();
    /** Profiles with an active or starting tunnel. */
    private static final Map<Integer, Boolean> ACTIVE = new ConcurrentHashMap<>();
    /** Started tunnels, keyed by profile. Absent while a start is still in flight. */
    private static final Map<Integer, SingBoxTunnel> RUNNING = new ConcurrentHashMap<>();
    /**
     * Profiles currently holding a Tor daemon slot: userId -> TorDaemon slot. The size of
     * this map is the device-wide Tor concurrency the product design caps at
     * TunnelConfig.DEFAULT_TOR_MAX_CIRCUITS (= the number of daemon slots): a single device
     * running many parallel Tor instances is itself a fingerprintable signal. Each slot is
     * one tor process with its own ExitNodes pinning (per-profile exit country).
     */
    private static final Map<Integer, Integer> TOR_SLOTS = new ConcurrentHashMap<>();

    private TunnelManager() {}

    /** Call when a process of a profile starts. Cancels any pending shutdown; starts the tunnel if idle. */
    public static void onProcessStarted(int userId) {
        ScheduledFuture<?> pending = PENDING_SHUTDOWN.remove(userId);
        if (pending != null) {
            pending.cancel(false);
        }
        if (ACTIVE.putIfAbsent(userId, Boolean.TRUE) != null) {
            return; // already running or starting
        }
        TunnelConfig cfg = configFor(userId);
        if (cfg.mode == TunnelConfig.Mode.NONE) {
            ACTIVE.remove(userId);
            Log.i(TAG, "Tunnel mode is NONE for userId=" + userId + ", no tunnel started");
            return;
        }
        boolean wantsTor = cfg.mode == TunnelConfig.Mode.TOR;
        final int torSlot;
        final String exitCountry;
        if (wantsTor) {
            torSlot = reserveTorSlot(userId, cfg.torMaxCircuits);
            if (torSlot < 0) {
                ACTIVE.remove(userId);
                Log.e(TAG, "Tor slot cap (" + cfg.torMaxCircuits + ") already used by other profiles;"
                        + " not starting tunnel for userId=" + userId
                        + " — traffic deliberately does NOT silently fall back to direct");
                TunnelState.write(userId, TunnelState.State.FAILED, -1);
                return;
            }
            exitCountry = exitCountryFor(userId);
        } else {
            torSlot = -1;
            exitCountry = "";
        }
        // Tell any already-started virtual processes (NetBridge hook) that a tunnel is coming;
        // their blocked connect() calls proceed once the state flips to READY below.
        TunnelState.write(userId, TunnelState.State.STARTING, -1);
        SCHEDULER.execute(() -> {
            SingBoxTunnel tunnel = new SingBoxTunnel(userId);
            try {
                String torUser = null, torPass = null;
                if (wantsTor) {
                    TorDaemon.ensureRunning(BlackBoxCore.getContext(), torSlot, exitCountry);
                    // Stable distinct credentials per profile -> isolated circuits/exit IPs.
                    torUser = "phantom" + userId;
                    torPass = SpoofStore.get(userId).androidId;
                }
                tunnel.start(cfg, torUser, torPass, TorDaemon.socksPort(torSlot));
                RUNNING.put(userId, tunnel);
                TunnelState.write(userId, TunnelState.State.READY, tunnel.getSocksPort());
            } catch (Exception e) {
                ACTIVE.remove(userId);
                if (wantsTor) {
                    releaseTorSlot(userId);
                }
                Log.e(TAG, "Failed to start tunnel for userId=" + userId + " (mode=" + cfg.mode + ")", e);
                TunnelState.write(userId, TunnelState.State.FAILED, -1);
            }
        });
    }

    /** The daemon slot taken for this profile, or -1 if every slot is held by another profile. */
    private static synchronized int reserveTorSlot(int userId, int maxActive) {
        Integer existing = TOR_SLOTS.get(userId);
        if (existing != null) {
            return existing;
        }
        if (TOR_SLOTS.size() >= Math.min(maxActive, TorDaemon.MAX_SLOTS)) {
            return -1;
        }
        for (int slot = 0; slot < TorDaemon.MAX_SLOTS; slot++) {
            if (!TOR_SLOTS.containsValue(slot)) {
                TOR_SLOTS.put(userId, slot);
                return slot;
            }
        }
        return -1;
    }

    private static synchronized void releaseTorSlot(int userId) {
        Integer slot = TOR_SLOTS.remove(userId);
        if (slot != null) {
            TorDaemon.shutdown(BlackBoxCore.getContext(), slot);
        }
    }

    /**
     * Country the profile's Tor exit must be in: the map-picked region (SpoofConfig.countryId
     * is already an ISO alpha-2 key of CountryCatalog). The region is what every other identity
     * layer (time zone, locale, MCC, fake coordinates) pretends to be — an exit in another
     * country contradicts it (site cross-checks IP-geo vs locale/time), so tor must exit there.
     * "" (no region configured) = random exit: the previous v1 behavior.
     */
    private static String exitCountryFor(int userId) {
        try {
            String countryId = SpoofStore.get(userId).countryId;
            return countryId == null ? "" : countryId;
        } catch (Exception e) {
            Log.w(TAG, "exit country lookup failed for userId=" + userId + ", leaving exit unpinned", e);
            return "";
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

    /**
     * Called when the sing-box core itself asks for the tunnel to go down (from a Go callback
     * thread). Queue the teardown instead of stopping inline — never call libbox back from its
     * own callback thread.
     */
    static void onTunnelRequestedStop(int userId) {
        SCHEDULER.execute(() -> stopNow(userId));
    }

    private static void stop(int userId) {
        PENDING_SHUTDOWN.remove(userId);
        stopNow(userId);
    }

    private static void stopNow(int userId) {
        ACTIVE.remove(userId);
        SingBoxTunnel tunnel = RUNNING.remove(userId);
        if (tunnel != null) {
            tunnel.stop();
        }
        // Release this profile's daemon slot (no-op if it wasn't a TOR profile); the slot's
        // tor process exits with it.
        releaseTorSlot(userId);
        // Virtual processes that outlive the tunnel (shouldn't normally happen) must see
        // OFF and fail closed rather than keep waiting on a dead port.
        TunnelState.write(userId, TunnelState.State.OFF, -1);
    }

    /** The profile's tunnel settings, from tunnel.json (defaults to NONE when absent). */
    private static TunnelConfig configFor(int userId) {
        return TunnelStore.get(userId);
    }
}
