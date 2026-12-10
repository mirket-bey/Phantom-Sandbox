package top.niunaijun.blackbox.fake.spoof;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

import java.io.File;

/**
 * Hosts the Tor daemon in its own process ("phantom_tor" per the manifest). Tor's library API
 * supports exactly one instance per process, and tor has no in-process shutdown call, so
 * putting it in a dedicated process gives us both: start = startService, stop = the process
 * going away. Traffic reaches it over the loopback SOCKS port; there is no IPC.
 *
 * Circuit isolation between profiles happens inside the single daemon via IsolateSOCKSAuth:
 * each profile connects with its own SOCKS username/password and tor builds separate circuits
 * (=> separate exit IPs) per credential pair.
 */
public class PhantomTorService extends Service {
    static final String EXTRA_DATA_DIR = "data_dir";
    static final String EXTRA_SOCKS_PORT = "socks_port";
    static final String EXTRA_LOG_PATH = "log_path";
    /** ISO alpha-2 country to pin exits to ("" = tor chooses). See TorDaemon.ensureRunning. */
    static final String EXTRA_EXIT_COUNTRY = "exit_country";

    /**
     * The per-profile exit list arrives via {@link #EXTRA_EXIT_COUNTRY} (raw
     * lower-case ISO codes, comma separated; "" = global pool) and is written
     * into the torrc as-is ({@link #normalizeExitList}). The historic hardcoded
     * "{nl},{de},{us}" now lives in {@link TunnelConfig#DEFAULT_TOR_EXIT} and is
     * only the FALLBACK when no list was passed — the picker UI (User defaults /
     * profile tunnel) is the owner of the choice. History: single-country pools
     * measured 2026-11-18 were flaky (overloaded ASes, 15s StrictNodes churn per
     * failing exit), which is why the safe default is a 3-country pool and the
     * picker recommends multi-country pools.
     */

    /** "de,nl" / "{de},{nl}" / null -> torrc form "{de},{nl}" ("" stays "" = global pool). */
    static String normalizeExitList(String raw) {
        if (raw == null) raw = TunnelConfig.DEFAULT_TOR_EXIT;
        StringBuilder sb = new StringBuilder();
        for (String cc : raw.split(",")) {
            String t = cc.replace("{", "").replace("}", "").trim()
                    .toLowerCase(java.util.Locale.US);
            if (t.length() != 2) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append('{').append(t).append('}');
        }
        return sb.toString();
    }

    private static final String TAG = "PhantomTorService";

    static {
        System.loadLibrary("phantotor");
    }

    /** Re-attempt interval while the guard isn't up yet: bindService with flags=0 is a
     *  no-op (returns false) while the service isn't running — nothing retries it for us. */
    private static final long GUARD_RETRY_MS = 3000;
    /** How long the tor thread waits for the guard binder to attach before starting anyway. */
    private static final long GUARD_ATTACH_WAIT_MS = 3000;

    private volatile boolean torStarting;
    private volatile String lastLogPath;
    private android.os.Handler guardHandler;
    private volatile boolean guardAttached;

    /**
     * Passive waiter for the LeakGuardService: no AUTO_CREATE, so binding never starts the
     * guard by itself; when TunnelManager does arm it, we receive its IGuard and VPN-protect
     * every socket tor opens afterwards (without that, the guard's null-VPN would eat the
     * daemon's own ORCONN circuits — same uid). Inert (pass-through) while unbound.
     */
    private final android.content.ServiceConnection guardConn = new android.content.ServiceConnection() {
        @Override
        public void onServiceConnected(android.content.ComponentName name, android.os.IBinder service) {
            guardAttached = true;
            // Pass the IGuard interface object itself — NOT asBinder(): modern AIDL's
            // Stub.Proxy doesn't extend Binder, so asBinder() would hand native a bare
            // BinderProxy with no protectFd() method ("method not found" on device).
            top.niunaijun.blackbox.core.NativeCore.setGuardBinder(
                    IGuard.Stub.asInterface(service));
            Log.i(TAG, "leak guard binder attached — tor sockets will be VPN-protected");
        }

        @Override
        public void onServiceDisconnected(android.content.ComponentName name) {
            guardAttached = false;
            top.niunaijun.blackbox.core.NativeCore.setGuardBinder(null);
            if (guardHandler != null) {
                guardHandler.postDelayed(PhantomTorService.this::bindGuard, GUARD_RETRY_MS); // rebind
            }
        }
    };

    private void bindGuard() {
        boolean queued = false;
        try {
            // flags=0: never auto-create — TunnelManager owns the guard's lifecycle (binding
            // must not keep it alive past its release()). Retry ourselves until attached.
            queued = bindService(new Intent(this, LeakGuardService.class), guardConn, 0);
        } catch (Exception ignored) {
        }
        if (!queued && !guardAttached && guardHandler != null) {
            guardHandler.postDelayed(this::bindGuard, GUARD_RETRY_MS);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // This process may not have run the full engine init; the hook lives in libblackbox.
        try {
            System.loadLibrary("blackbox");
        } catch (Throwable ignored) {
        }
        try {
            top.niunaijun.blackbox.core.NativeCore.enableTorGuard();
        } catch (Throwable t) {
            Log.w(TAG, "tor guard hook unavailable", t);
        }
        guardHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        bindGuard();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (torStarting) {
            // Second start request: the daemon is already coming up in this process.
            return START_NOT_STICKY;
        }
        torStarting = true;

        final File dataDir = new File(intent.getStringExtra(EXTRA_DATA_DIR));
        final int socksPort = intent.getIntExtra(EXTRA_SOCKS_PORT, -1);
        final String logPath = intent.getStringExtra(EXTRA_LOG_PATH);
        final String exitCountry = intent.getStringExtra(EXTRA_EXIT_COUNTRY);
        if (!dataDir.isDirectory() && !dataDir.mkdirs()) {
            Log.e(TAG, "cannot create tor data dir " + dataDir);
            breadcrumb(logPath, "cannot create tor data dir " + dataDir);
            stopSelf();
            return START_NOT_STICKY;
        }
        breadcrumb(logPath, "service started, socks=" + socksPort + " exit=" + exitCountry);

        // Configuration goes through a torrc FILE, not CLI args: tor's embedded
        // tor_run_main() command-line parser mis-pairs multi-token options (observed on
        // device: "--Log notice stderr" shifted pairing so a later value token became a
        // valueless option -> "Command-line option '1' with no value. Failing." ->
        // tor_run_main returns -1 instantly). torrc has no such ambiguity and is also
        // where future per-profile options will go. Explanations:
        //  RunAsDaemon 0   - we own the thread already; forking would orphan it.
        //  Sandbox 0       - Android's zygote already restricts this process; tor's
        //                    namespace sandbox cannot start under Android anyway.
        //  ClientOnly 1    - relay nothing; this is a client, not a relay.
        //  HardwareAccel 1 - use crypto CPU features when available.
        //  IsolateSOCKSAuth - one daemon, per-profile distinct circuits/exit IPs.
        //  Log notice stderr - tor logs NOTHING by default in this embedding; without it
        //                    bootstrap progress/stalls are invisible (stderr/stdout are
        //                    dup2'd onto tor.log by nativeRun; stdout matters too — tor's
        //                    early startup notices go there, not stderr).
        // Country-based exit selection (ExitNodes {cc}) needs tor's geoip databases to map
        // relay IPs to countries. The prebuilt libtor.so was compiled with the build
        // machine's path, which of course doesn't exist on any
        // device — without these files tor silently filters EVERY exit ("0% of exit bw")
        // and circuits never build. We ship the geoip files from the tor-android AAR
        // (matching the vendored tor build) as assets and
        // extract them beside the torrc each start (cheap, and always in sync with the
        // tor binary version we vendored).
        final File slotDir = dataDir.getParentFile();
        // "@region" is resolved by TunnelManager before the intent is sent; a
        // stray sentinel here (old caller) filters down to "" = global pool.
        final String exitList = normalizeExitList(exitCountry);
        boolean pinActive = !exitList.isEmpty();
        // geoip databases are ONLY needed for country pinning; skip the 19 MB asset copy
        // (and the torrc GeoIPFile lines, which tor would otherwise warn about) otherwise.
        boolean geoipReady = !pinActive
                || (copyAsset("tor/geoip", new File(slotDir, "geoip"))
                    && copyAsset("tor/geoip6", new File(slotDir, "geoip6")));

        StringBuilder torrc = new StringBuilder();
        torrc.append("RunAsDaemon 0\n")
                .append("Sandbox 0\n")
                .append("ClientOnly 1\n")
                .append("HardwareAccel 1\n")
                .append("SafeSocks 0\n")
                .append("DataDirectory ").append(dataDir.getAbsolutePath()).append('\n')
                .append("SocksPort 127.0.0.1:").append(socksPort).append(" IsolateSOCKSAuth\n")
                .append("Log notice stderr\n");
        if (pinActive && geoipReady) {
            torrc.append("GeoIPFile ").append(new File(slotDir, "geoip").getAbsolutePath()).append('\n')
                    .append("GeoIPv6File ").append(new File(slotDir, "geoip6").getAbsolutePath()).append('\n');
        }

        // Exit-country pinning comes from the profile's map-picked region (one daemon per
        // profile makes it possible: ExitNodes/StrictNodes are global torrc options).
        // StrictNodes 1 = "only these exits", so a region mismatch can never silently leak
        // through a foreign exit; if tor has no usable node in that country, circuit build
        // fails (visible) instead of quietly exiting elsewhere.
        // If the geoip databases failed to extract we must NOT write ExitNodes/StrictNodes:
        // without geo data StrictNodes filters every exit and tor hangs forever at 50%
        // (observed on device). Better a visible random exit + breadcrumb than a hang.
        if (pinActive) {
            if (geoipReady) {
                torrc.append("ExitNodes ").append(exitList).append("\nStrictNodes 1\n");
            } else {
                breadcrumb(logPath, "geoip extraction FAILED - exit allowlist "
                        + exitList + " skipped, tor will use global random exits");
            }
        }

        File torrcFile = new File(dataDir.getParentFile(), "torrc");
        try (java.io.FileWriter w = new java.io.FileWriter(torrcFile)) {
            w.write(torrc.toString());
        } catch (java.io.IOException e) {
            breadcrumb(logPath, "cannot write torrc " + torrcFile + ": " + e);
            stopSelf();
            return START_NOT_STICKY;
        }
        final String[] finalArgv = new String[]{"tor", "-f", torrcFile.getAbsolutePath()};

        lastLogPath = logPath;
        Thread torThread = new Thread(() -> {
            // Startup race: TunnelManager arms the guard around the same moment this process
            // comes up. If tor opens ORCONNs before the guard binder attaches, those sockets
            // are captured and dropped (tor recovers via relay retries, but bootstrap gets
            // slow/flaky). Wait briefly for the attach; start anyway on timeout — the guard
            // may legitimately never arrive (consent not granted), and stalling tor for it
            // would be worse than a few dropped first sockets.
            long deadline = System.currentTimeMillis() + GUARD_ATTACH_WAIT_MS;
            while (!guardAttached && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    break;
                }
            }
            int rc;
            try {
                rc = nativeRun(finalArgv, logPath);
            } catch (Throwable t) {
                // UnsatisfiedLinkError et al. would otherwise kill the thread silently.
                breadcrumb(logPath, "nativeRun threw " + t);
                Process.killProcess(Process.myPid());
                return;
            }
            Log.w(TAG, "tor_main exited rc=" + rc + "; tearing tor process down");
            // Breadcrumb beside tor.log: on this MIUI logcat lines from this process can be
            // swallowed entirely; a file next to tor.log (readable via run-as) is the one
            // telemetry channel that is always trustworthy for a fast process death.
            breadcrumb(logPath, "nativeRun returned rc=" + rc);
            stopSelf();
            Process.killProcess(Process.myPid());
        }, "phantom-tor-main");
        torThread.setDaemon(true);
        torThread.start();
        breadcrumb(logPath, "tor thread started");
        startLiveness(TorDaemon.slotForPort(socksPort));
        return START_NOT_STICKY;
    }

    /** How long ":black"'s beacon must be silent before we treat ourselves as an orphan.
     *  Matches the guard's window: tor and the guard tear down together, past idle-shutdown. */
    private static final long ORPHAN_RELEASE_MS = 35000L;
    private volatile boolean livenessStop = false;

    /**
     * Beat this slot's liveness beacon (TunnelManager re-arms us if it goes stale while a
     * reservation exists) and self-exit when orphaned: ":black" silent AND no virtual app of
     * ours alive. We stay warm while an app is still up (a ":black" reconnect can reuse this
     * daemon's already-built circuits via startService reuse), but never outlive every app.
     */
    private void startLiveness(final int slot) {
        if (slot < 0) return;
        final String beacon = Liveness.torBeacon(slot);
        Thread t = new Thread(() -> {
            Liveness.beat(beacon); // immediate first beat so the manager sees us fast
            while (!livenessStop) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    break;
                }
                if (livenessStop) break;
                Liveness.beat(beacon);
                if (Liveness.ageMs(Liveness.BLACK) > ORPHAN_RELEASE_MS
                        && !Liveness.virtualAppsRunning(getPackageName())) {
                    breadcrumb(lastLogPath, ":black beacon stale & no virtual app — orphan tor self-exit");
                    Process.killProcess(Process.myPid());
                    return;
                }
            }
        }, "phantom-tor-liveness");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void onDestroy() {
        // tor cannot be stopped in-process; ending the process is the shutdown path.
        livenessStop = true; // stop beating: a dead-but-beating daemon would never be revived
        breadcrumb(lastLogPath, "onDestroy (service stopped from outside?)");
        guardHandler = null; // pending rebind/retry posts die with the process; and killing
        Process.killProcess(Process.myPid()); // this also implicitly releases the guard bind
    }

    static native int nativeRun(String[] argv, String logPath);

    /** Extract an asset over the target file; false on any failure (caller degrades visibly). */
    private boolean copyAsset(String assetPath, File target) {
        try (java.io.InputStream in = getAssets().open(assetPath);
             java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.getFD().sync();
            return target.length() > 0;
        } catch (Throwable t) {
            Log.e(TAG, "asset copy failed " + assetPath + " -> " + target + ": " + t);
            return false;
        }
    }

    /** Append one diagnostic line next to tor.log; must never throw (called on death paths). */
    private static void breadcrumb(String logPath, String line) {
        try {
            if (logPath == null) return;
            File base = new File(logPath).getParentFile();
            if (base == null) return;
            java.io.FileWriter w = new java.io.FileWriter(
                    new File(base, "boot-trace.log"), true);
            w.write(System.currentTimeMillis() / 1000L + " " + android.os.Process.myPid()
                    + " " + line + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }
}
