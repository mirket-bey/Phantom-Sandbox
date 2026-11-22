package top.niunaijun.blackbox.fake.spoof;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileInputStream;

/**
 * Null-VPN leak guard (Stage A): opens a VpnService tunnel with a default route that DROPS
 * every packet it receives. Capture is EXCLUSIVE to the host app's package (setBlocking +
 * addAllowedApplication) — the user's other apps are untouched; inside our own uid, which is
 * exactly the set of virtual-app processes, by construction NOTHING leaves the phone that did
 * not enter a profile's SOCKS port — QUIC via libc-bypassing resolvers (Gecko), forgotten code
 * paths, future unknowns: all die.
 *
 * Loopback (our SOCKS funnel) is never captured by the VPN, and Tor's ORCONN sockets are
 * protected across processes via IGuard.protectFd (a cross-process VpnService.protect on the
 * same socket), so the daemon's own circuits keep working.
 *
 * Lifecycle: TunnelManager ensures the guard only while PURE-TOR profiles run (all active
 * profiles are TOR) and releases it otherwise (battery hygiene). NONE profiles are released
 * too: direct-by-design, mutually exclusive with the guard per uid. So is CUSTOM_PROXY: its
 * sing-box upstream hop is dialed from our own :black uid and would be captured+dropped by
 * the guard (Go dials raw syscalls, not libc — the socket can't be protect()ed here). See
 * TunnelManager.evaluateGuard. TODO(multi-profile): per-profile VPN is package-granular and
 * cannot express "profile A guarded, profile B direct" — needs the per-profile uid work.
 *
 * Consent: VpnService needs one user tap the first time (system dialog, launched here);
 * after that establish() is dialog-free. "Always-on VPN" in system settings removes even the
 * per-boot dialog (future settings UI will point there).
 *
 * Known non-goals (documented, deliberate): DNS via netd runs as root and is invisible to
 * any app VPN; DNS-over-VPN would need addDnsServer + a resolver (Stage B serves SERVFAIL
 * to in-app UDP/53 so resolvers fall back to netd FAST instead of timing out).
 */
public final class LeakGuardService extends VpnService {
    private static final String TAG = "LeakGuard";
    private static final int RETRY_MS = 3000;
    private static final int MAX_CONSENT_RETRIES = 20;
    /**
     * Release goes through an explicit start intent, NOT stopService alone: while the VPN
     * network is up, the system holds a BIND_AUTO_CREATE binding on the service (the
     * act=android.net.VpnService bind) — a stopService'd-but-still-bound service never gets
     * onDestroy, so the tun would never close and the binding would never drop (observed on
     * device: startRequested=false, service alive, VPN up). We therefore close the tun,
     * stopSelf() and killProcess() — the same "stop = process death" pattern PhantomTorService
     * uses, and immune to any binding.
     */
    public static final String ACTION_STOP = "com.mirketbey.phantomsandbox.guard.STOP";

    /** Self-release once ":black"'s liveness beacon has been silent this long AND no virtual
     *  app process is alive (see Liveness). Past the idle-shutdown window by design: a live
     *  app keeps containment until it is really gone. */
    private static final long ORPHAN_RELEASE_MS = 35000L;
    private static final long WATCHDOG_INTERVAL_MS = 5000L;

    private static volatile boolean sRunning;
    private ParcelFileDescriptor mTun;
    private Thread mDrain;
    private Thread mWatchdog;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private int mConsentRetries;

    private final IGuard.Stub mBinder = new IGuard.Stub() {
        @Override
        public void protectFd(ParcelFileDescriptor fd) {
            try {
                // The SDK stubs offer protect(int/Socket/DatagramSocket) only — no
                // FileDescriptor overload; ParcelFileDescriptor.getFd() is API 30, and the
                // guard never arms below R (see open()).
                if (!protect(fd.getFd())) {
                    Log.w(TAG, "protect() rejected an fd (guard not established?)");
                }
            } catch (Exception e) {
                Log.w(TAG, "protectFd failed", e);
            } finally {
                try { fd.close(); } catch (Exception ignored) {}
            }
        }
    };

    public static boolean isRunning() {
        return sRunning;
    }

    public static void ensureRunning(Context context) {
        try {
            context.startService(new Intent(context, LeakGuardService.class));
        } catch (Exception e) {
            Log.w(TAG, "failed to start leak guard", e);
        }
    }

    public static void release(Context context) {
        // ACTION_STOP does the real teardown (see ACTION_STOP docs); stopService is kept
        // as a best-effort marker so AMS marks the service unstarted. Separate try blocks:
        // a background-start rejection on one must not skip the other.
        try {
            context.startService(new Intent(context, LeakGuardService.class)
                    .setAction(ACTION_STOP));
        } catch (Exception e) {
            Log.w(TAG, "ACTION_STOP delivery failed", e);
        }
        try {
            context.stopService(new Intent(context, LeakGuardService.class));
        } catch (Exception e) {
            Log.w(TAG, "stopService failed", e);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        // ConnectivityService binds with the VpnService action to manage the tunnel (and to
        // call onRevoke when the user kills the VPN in settings) — that binding must get the
        // framework's own binder. Same-uid helpers (:phantom_tor) get the protect helper.
        if (intent != null && VpnService.SERVICE_INTERFACE.equals(intent.getAction())) {
            return super.onBind(intent);
        }
        return mBinder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            // START_STICKY redelivery after a system-initiated kill: arming without
            // TunnelManager's knowledge could outlive the funnel it guards — the manager
            // re-issues a real intent whenever it wants the guard (and the heartbeat
            // watchdog re-arms within seconds if it is really needed).
            Log.w(TAG, "sticky redelivery ignored — TunnelManager owns the guard lifecycle");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(intent.getAction())) {
            Log.i(TAG, "leak guard released");
            sRunning = false;
            mHandler.removeCallbacksAndMessages(null);
            try {
                if (mTun != null) mTun.close(); // null-VPN tears down with the fd
            } catch (Exception ignored) {
            }
            stopSelf();
            // Kill instead of trusting onDestroy: the system's auto-create VpnService binding
            // keeps an un-started-but-bound service (and its tun fd) alive otherwise.
            android.os.Process.killProcess(android.os.Process.myPid());
            return START_NOT_STICKY;
        }
        // NOT sticky: on stop we killProcess(), and a STICKY flag would make AMS relaunch
        // this service as a brief zombie (observed 2026-11-22 during the idle-shutdown
        // test — a fresh :leak_guard pid for no reason). Re-arm after a real system kill
        // is covered by TunnelManager's beacon-staleness watchdog, which beats sticky
        // redelivery anyway (the null-intent path below just self-stops).
        if (sRunning) return START_NOT_STICKY;
        armOrAskConsent();
        return START_NOT_STICKY; // see above: kill-to-stop + STICKY = zombie relaunch
    }

    @Override
    public void onRevoke() {
        // The system revoked our VPN session: the user toggled it off, or another VpnService
        // took the one global slot (observed 2026-11-21 with two sandbox identities armed at
        // once — the second establish() silently closed OUR tun). The default impl leaves the
        // process alive with a closed tun: our watchdog would keep beating while containment
        // silently fails OPEN. Die immediately — TunnelManager notices the stale beacon and
        // re-arms a real session within ~30 s (same stop = process death pattern as ACTION_STOP).
        Log.e(TAG, "VPN session revoked — self-killing (an armed-but-blind guard is worse than none)");
        sRunning = false;
        mHandler.removeCallbacksAndMessages(null);
        try {
            if (mTun != null) mTun.close();
        } catch (Exception ignored) {
        }
        mTun = null;
        stopSelf();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    /** Consent gate + open(); also the target of the consent retry loop (an intent-less
     *  onStartCommand is the sticky-restart signal now, so retries must not fabricate one). */
    private void armOrAskConsent() {
        if (sRunning) return;
        Intent consent = prepare(this);
        if (consent != null) {
            if (mConsentRetries++ > MAX_CONSENT_RETRIES) {
                Log.w(TAG, "VPN consent never granted, guard stays off");
                stopSelf();
                return;
            }
            consent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(consent);
                Log.i(TAG, "VPN consent dialog launched — tap OK to arm the leak guard");
            } catch (Exception e) {
                Log.w(TAG, "cannot show consent dialog (background?)", e);
            }
            mHandler.postDelayed(this::armOrAskConsent, RETRY_MS);
            return;
        }
        open();
    }

    private void open() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // ParcelFileDescriptor.getFd() — the only handle IGuard can protect with — is
            // API 30+. Arming the guard without a working tor bypass would capture tor's
            // ORCONN sockets and starve the daemon, so stay off entirely below Android 11.
            Log.w(TAG, "leak guard needs Android 11+ (cross-process socket protect), staying off");
            stopSelf();
            return;
        }
        try {
            mTun = new Builder()
                    .setSession("Phantom Leak Guard")
                    .setMtu(1500)
                    // Exclusive capture, scoped to our own uid: setBlocking(true) means ONLY
                    // allow-listed apps are captured; we list just our own package (= every
                    // host process incl. virtual apps). Without this the VPN would swallow the
                    // WHOLE device's traffic, not just the sandbox's.
                    .setBlocking(true)
                    .addAllowedApplication(getPackageName())
                    .addAddress("10.114.0.1", 32)
                    .addAddress("fd00::1", 128) // v6 default route needs a v6 address
                    .addRoute("0.0.0.0", 0)
                    .addRoute("::", 0)
                    .establish();
        } catch (Exception e) {
            Log.e(TAG, "establish failed", e);
            mTun = null;
        }
        if (mTun == null) {
            stopSelf();
            return;
        }
        sRunning = true;
        Log.i(TAG, "leak guard armed — everything not on the SOCKS funnel is dropped now");
        mDrain = new Thread(this::drain, "LeakGuardDrain");
        mDrain.start();
        mWatchdog = new Thread(this::watchdog, "LeakGuardWatchdog");
        mWatchdog.start();
    }

    /**
     * Beacon + orphan self-release (see Liveness). Two things it guards against:
     *  - MIUI kills ":black" (screen off) leaving us armed forever with the tunnel dead:
     *    once ":black"'s beacon is silent AND every virtual app is gone, we release the VPN
     *    (a live virtual app keeps us armed — dropping containment while one runs would
     *    reopen exactly the QUIC/raw-UDP leak this service exists to close).
     *  - Our own death is covered from the other side: TunnelManager re-arms us when THIS
     *    beacon goes stale while it still wants the guard (a dead guard = failed OPEN).
     * The beat and the check share one loop so a wedged beacon writer can't make us look
     * alive to TunnelManager while we ignore ":black"'s silence.
     */
    private void watchdog() {
        long lastAppHeldLog = 0;
        while (sRunning) {
            try {
                Thread.sleep(WATCHDOG_INTERVAL_MS);
            } catch (InterruptedException e) {
                break;
            }
            if (!sRunning) break;
            Liveness.beat(Liveness.GUARD);
            if (Liveness.ageMs(Liveness.BLACK) > ORPHAN_RELEASE_MS) {
                if (Liveness.virtualAppsRunning(getPackageName())) {
                    long now = System.currentTimeMillis();
                    if (now - lastAppHeldLog > 60000) {
                        lastAppHeldLog = now;
                        Log.i(TAG, ":black silent but a virtual app is alive — staying armed (no leak)");
                    }
                    continue;
                }
                Log.w(TAG, ":black beacon stale and no virtual app alive — self-releasing orphan guard");
                release(this);
                break;
            }
        }
    }

    /** Null sink: read and discard. If the pipe is never drained, buffers fill and stall. */
    private void drain() {
        byte[] buf = new byte[65535];
        long dropped = 0;
        try (FileInputStream in = new FileInputStream(mTun.getFileDescriptor())) {
            while (!Thread.currentThread().isInterrupted()) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n > 0 && (++dropped % 256) == 1) {
                    Log.d(TAG, "dropped " + dropped + " packets (" + n + "B last)");
                }
            }
        } catch (Exception e) {
            // Expected on teardown when the fd closes under the blocking read.
            Log.d(TAG, "drain loop ended: " + e);
        }
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        mHandler.removeCallbacksAndMessages(null);
        try {
            if (mTun != null) mTun.close(); // unblocks the drain read
        } catch (Exception ignored) {}
        if (mDrain != null) mDrain.interrupt();
        Log.i(TAG, "leak guard released");
    }
}
