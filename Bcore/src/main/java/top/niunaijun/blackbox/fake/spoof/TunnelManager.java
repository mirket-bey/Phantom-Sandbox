package top.niunaijun.blackbox.fake.spoof;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.NotificationCompat;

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
    /** Dedicated heartbeat thread (never the SCHEDULER: a slow tunnel.start() must not stall
     *  the liveness beat and make the guard/tor think this process died). */
    private static final ScheduledExecutorService HEARTBEAT = Executors.newSingleThreadScheduledExecutor();
    private static final long HEARTBEAT_INTERVAL_MS = 5000L;
    /** Guard/tor beacon older than this (while we still want them) => that process died
     *  silently => re-arm. Generous so slow starts / consent dialogs never false-trigger. */
    private static final long BEACON_REARM_MS = 20000L;
    private static volatile long sLastGuardReArmMs = 0;
    private static final long[] sLastTorReArmMs = new long[TorDaemon.MAX_SLOTS];
    private static volatile boolean sHeartbeatStarted = false;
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
    private static synchronized boolean guardWanted() {
        return !ACTIVE.isEmpty() && NONE_USERS.isEmpty() && CUSTOM_USERS.isEmpty();
    }

    private static synchronized void evaluateGuard() {
        if (guardWanted()) {
            LeakGuardService.ensureRunning(BlackBoxCore.getContext());
        } else {
            LeakGuardService.release(BlackBoxCore.getContext());
        }
    }

    /**
     * Started once; keeps Liveness beacons fresh and resurrects silently-dead guard/tor.
     * Also called from ":black" boot (BProcessManagerService.systemReady) — after a restart
     * the in-memory state is empty, and only a running heartbeat can notice the previous
     * instance's orphaned guard/tor beacons and release them (2026-11-22: stuck VPN icon).
     */
    public static void startHeartbeat() {
        if (sHeartbeatStarted) return;
        synchronized (TunnelManager.class) {
            if (sHeartbeatStarted) return;
            sHeartbeatStarted = true;
            HEARTBEAT.scheduleWithFixedDelay(TunnelManager::heartbeatTick,
                    HEARTBEAT_INTERVAL_MS, HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
        }
    }

    // OPSEC watchdog (2026-12-07, user ask): battery optimization re-enabled while
    // tunnels are engaged means MIUI/doze may freeze the core and silently kill the
    // circuit — exactly the failure the user cannot see from inside the virtual app.
    // One persistent warning notification while (engaged && !exempt); it clears on the
    // transition back, and a user-swipe dismissal is honored until the next transition
    // (we re-nag on state change, not every tick — same courtesy logic as the guard's
    // 30s rate limit).
    private static final int BATTERY_RISK_ID = 0x5AFE01;
    private static final String BATTERY_RISK_CHANNEL = "phantom_battery_risk_channel";
    private static boolean sBatteryRiskShown = false;

    private static void checkBatteryExemption(boolean engaged) {
        try {
            Context ctx = BlackBoxCore.getContext();
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean exempt = pm == null
                    || pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            boolean risk = engaged && !exempt;
            if (!risk && !sBatteryRiskShown) return; // steady safe state: zero work
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (risk) {
                if (Build.VERSION.SDK_INT >= 26) {
                    NotificationChannel ch = new NotificationChannel(BATTERY_RISK_CHANNEL,
                            "Tunnel risk", NotificationManager.IMPORTANCE_DEFAULT);
                    ch.setDescription("Warns when Android settings could silently stop the sandbox tunnel");
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + ctx.getPackageName()));
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent pi = PendingIntent.getActivity(ctx, 0, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                Notification n = new NotificationCompat.Builder(ctx, BATTERY_RISK_CHANNEL)
                        .setContentTitle("Phantom Sandbox")
                        .setContentText("Battery optimization is on — active tunnels can be killed silently. Tap to allow.")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .setContentIntent(pi)
                        .build();
                nm.notify(BATTERY_RISK_ID, n);
                if (!sBatteryRiskShown) {
                    sBatteryRiskShown = true;
                    Log.w(TAG, "battery exemption revoked while engaged — warning user");
                }
            } else {
                nm.cancel(BATTERY_RISK_ID);
                sBatteryRiskShown = false;
            }
        } catch (Exception e) {
            Log.w(TAG, "battery exemption check failed: " + e.getMessage());
        }
    }

    /**
     * Liveness heartbeat + resurrection watchdog (see {@link Liveness} for the why):
     *  - beat "live.json" while the tunnel subsystem is engaged at all — the guard and tor
     *    watchdogs release themselves when it goes silent AND no virtual app is alive
     *    (this is what bounds the MIUI :black-death orphan window);
     *  - touch every READY bridge file's updatedAt — NetBridge fails closed on stale READY;
     *  - re-arm guard/tor whose beacon died while we still want them (a silently dead guard
     *    means the leak guard failed OPEN; a dead tor silently blackholes TOR profiles).
     */
    private static void heartbeatTick() {
        try {
            boolean engaged = !RUNNING.isEmpty() || !ACTIVE.isEmpty() || !NONE_USERS.isEmpty()
                    || !CUSTOM_USERS.isEmpty() || !PENDING_SHUTDOWN.isEmpty();
            checkBatteryExemption(engaged);
            if (engaged) {
                Liveness.beat(Liveness.BLACK);
                for (Map.Entry<Integer, SingBoxTunnel> e : RUNNING.entrySet()) {
                    int port = e.getValue().getSocksPort();
                    if (port > 0) TunnelState.beat(e.getKey(), port);
                }
            }
            // The cleanup below is NOT gated on "engaged": after a ":black" restart every
            // map is empty yet the PREVIOUS instance's guard/tor may still hold the VPN
            // and tor processes alive. An early return here was exactly how the VPN icon
            // stayed up with zero apps running (2026-11-22).
            long now = System.currentTimeMillis();
            // Reverse orphans: beacon ALIVE but nothing wants it anymore = a stop intent we
            // sent got lost (MIUI background-start limits). Re-send every tick until silence;
            // both stop paths are idempotent self-kills, so spam is harmless by construction.
            if (!guardWanted() && Liveness.ageMs(Liveness.GUARD) < BEACON_REARM_MS) {
                LeakGuardService.release(BlackBoxCore.getContext());
            }
            for (int slot = 0; slot < TorDaemon.MAX_SLOTS; slot++) {
                int reservedBy = -1;
                for (Map.Entry<Integer, Integer> r : TOR_SLOTS.entrySet()) {
                    if (r.getValue() == slot) { reservedBy = r.getKey(); break; }
                }
                if (reservedBy < 0 && Liveness.ageMs(Liveness.torBeacon(slot)) < BEACON_REARM_MS) {
                    Log.w(TAG, "unreserved tor slot=" + slot + " alive — forcing stop");
                    TorDaemon.forceStop(BlackBoxCore.getContext(), slot);
                }
            }
            if (guardWanted() && Liveness.ageMs(Liveness.GUARD) > BEACON_REARM_MS
                    && now - sLastGuardReArmMs > 30000L) {
                sLastGuardReArmMs = now; // rate limit: a user who never taps the consent
                Log.w(TAG, "guard beacon stale — re-arming leak guard"); // dialog gets
                LeakGuardService.ensureRunning(BlackBoxCore.getContext()); // nudged at most
            } // every 30s, not every tick
            for (Map.Entry<Integer, Integer> e : TOR_SLOTS.entrySet()) {
                int slot = e.getValue();
                if (Liveness.ageMs(Liveness.torBeacon(slot)) > BEACON_REARM_MS
                        && now - sLastTorReArmMs[slot] > 30000L) {
                    sLastTorReArmMs[slot] = now;
                    Log.w(TAG, "tor beacon stale slot=" + slot + " — re-arming daemon");
                    TorDaemon.reassure(BlackBoxCore.getContext(), slot, exitCountryFor(e.getKey()));
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "heartbeat tick failed", t); // never kill the schedule
        }
    }

    /** Call when a process of a profile starts. Cancels any pending shutdown; starts the tunnel if idle. */
    public static void onProcessStarted(int userId) {
        startHeartbeat();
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
            String raw = TunnelStore.get(userId).torExitCountries;
            if (TunnelConfig.EXIT_REGION_SENTINEL.equals(raw)) {
                // Legacy behavior: exit in the profile's own region country.
                String countryId = SpoofStore.get(userId).countryId;
                return countryId == null ? "" : countryId;
            }
            return raw;
        } catch (Exception e) {
            Log.w(TAG, "exit country lookup failed for userId=" + userId + ", using the safe pool", e);
            return TunnelConfig.DEFAULT_TOR_EXIT;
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
