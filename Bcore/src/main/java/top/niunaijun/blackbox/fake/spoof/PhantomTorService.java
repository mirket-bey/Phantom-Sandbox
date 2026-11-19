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
     * Exit-country whitelist for ALL profiles (tor ExitNodes syntax, "" = global pool).
     * History: per-profile region pinning was measured and abandoned 2026-11-18 — a
     * single-country pool (US) is dominated by overloaded/flaky ASes (Quintex 204.8.96.x,
     * Unredacted 23.191.x); with StrictNodes tor burned 15s per failing exit and page
     * loads died after ~125s. The NL+DE+US trio keeps the pool large and fast while
     * excluding the user's home-country exits (TR). Requires the geoip assets (extracted
     * below whenever this is non-empty). Upgrade path: replace {cc} matching with a
     * curated fingerprint list (stable+fast per country via Onionoo).
     */
    private static final String EXIT_COUNTRY_ALLOWLIST = "{nl},{de},{us}";

    private static final String TAG = "PhantomTorService";

    static {
        System.loadLibrary("phantotor");
    }

    private volatile boolean torStarting;
    private volatile String lastLogPath;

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
        // machine's path (/opt/tor-reproducer/...), which of course doesn't exist on any
        // device — without these files tor silently filters EVERY exit ("0% of exit bw")
        // and circuits never build. We ship the official tor 0.4.8.14 files as assets and
        // extract them beside the torrc each start (cheap, and always in sync with the
        // tor binary version we vendored).
        final File slotDir = dataDir.getParentFile();
        boolean pinActive = !EXIT_COUNTRY_ALLOWLIST.isEmpty();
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
                torrc.append("ExitNodes ").append(EXIT_COUNTRY_ALLOWLIST).append("\nStrictNodes 1\n");
            } else {
                breadcrumb(logPath, "geoip extraction FAILED - exit allowlist "
                        + EXIT_COUNTRY_ALLOWLIST + " skipped, tor will use global random exits");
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
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        // tor cannot be stopped in-process; ending the process is the shutdown path.
        breadcrumb(lastLogPath, "onDestroy (service stopped from outside?)");
        Process.killProcess(Process.myPid());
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
