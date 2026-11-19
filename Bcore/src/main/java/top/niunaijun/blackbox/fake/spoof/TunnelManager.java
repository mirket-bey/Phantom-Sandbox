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

    /**
     * Profiles currently running in NONE mode (direct by design). The leak guard captures the
     * whole host uid — it would strangle NONE traffic too, so the guard only arms while NO
     * profile is in NONE mode. TODO(multi-profile): per-profile VPN scoping (package-granular
     * addAllowedApplication cannot express this — same package).
     */
    private static final Map<Integer, Boolean> NONE_USERS = new ConcurrentHashMap<>();

    /**
     * Profiles currently running in CUSTOM_PROXY mode. The guard must not arm while one runs:
     * sing-box's upstream hop to the user's proxy server is dialed from our own :black uid and
     * the guard would capture and drop it (Go's raw-syscall sockets can't be protect()ed via
     * the libc hook). So the guard protects TOR profiles only for now; CUSTOM profiles keep
     * working on the v1 bridge with its leaks unchanged.
     */
    private static final Map<Integer, Boolean> CUSTOM_USERS = new ConcurrentHashMap<>();

    private TunnelManager() {}

    /** Arm the leak guard only for a pure-TOR set of running profiles (see NONE_USERS /
     *  CUSTOM_USERS for why every other mode must keep the guard off). */
    private static synchronized void evaluateGuard() {
        boolean want = !ACTIVE.isEmpty() && NONE_USERS.isEmpty() && CUSTOM_USERS.isEmpty();
        if (want) {
            LeakGuardService.ensureRunning(BlackBoxCore.getContext());
        } else {
            LeakGuardService.release(BlackBoxCore.getContext());
        }
    }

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
            NONE_USERS.put(userId, Boolean.TRUE);
            evaluateGuard(); // NONE active: release guard so this profile can still go direct
            Log.i(TAG, "Tunnel mode is NONE for userId=" + userId + ", no tunnel started");
            return;
        }
        NONE_USERS.remove(userId);
        if (cfg.mode == TunnelConfig.Mode.CUSTOM_PROXY) {
            CUSTOM_USERS.put(userId, Boolean.TRUE); // blocks the guard; see CUSTOM_USERS docs
        } else {
            CUSTOM_USERS.remove(userId);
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
        evaluateGuard(); // tunnel wanted now -> arm the leak guard (unless a NONE profile runs)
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
        // A NONE/CUSTOM profile that just died no longer blocks the guard; a TOR profile keeps
        // it armed until its own idle shutdown. Re-evaluate both ways.
        NONE_USERS.remove(userId);
        CUSTOM_USERS.remove(userId);
        evaluateGuard();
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
        NONE_USERS.remove(userId);
        CUSTOM_USERS.remove(userId);
        evaluateGuard(); // last tunnel out -> release the guard (battery hygiene)
    }

    /** The profile's tunnel settings, from tunnel.json (defaults to NONE when absent). */
    private static TunnelConfig configFor(int userId) {
        return TunnelStore.get(userId);
    }
}
