package top.niunaijun.blackbox.fake.spoof;

import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.core.env.BEnvironment;

/**
 * Cross-process liveness beacons for the tunnel subsystem, solving the MIUI orphan class
 * (observed 2026-11-19/20): MIUI kills ":black" with the screen off, but ":leak_guard"
 * (VPN still capturing the whole uid!) and ":phantom_tor" are separate processes and
 * survive as orphans — TunnelManager's in-memory bookkeeping died with ":black", so the
 * idle shutdown never fires and the orphaned VPN/tor live forever (until reboot).
 *
 * The pattern: each side periodically writes {"updatedAt":<epoch ms>} into
 * blackbox/system/<name>; the other side treats an aging beacon as death and acts.
 * File-based on purpose — binder death links would also need services bound both ways and
 * a started-service (tor) has no client to link against; and a SIGKILL by MIUI is invisible
 * to everything except absence. Same beacons also make the stop path robust against MIUI
 * background-start limits: if a stop intent is rejected, beacon silence kills the orphan
 * within its grace window anyway.
 *
 * Beacons:
 *   "live.json"            writer: TunnelManager heartbeat (":black" alive + tunnel
 *                                          subsystem engaged). Readers: guard + tor
 *                                          watchdogs; stale + no live virtual app ->
 *                                          self-release.
 *   "guard-live.json"      writer: LeakGuardService while armed. Reader: TunnelManager;
 *                                          stale while the guard is wanted -> re-arm (a
 *                                          silently dead guard = the leak guard failing
 *                                          OPEN, the loudest failure there is).
 *   "tor-live-<slot>.json" writer: PhantomTorService(slot) while running. Reader: same
 *                                          re-arm pattern in TunnelManager.
 *   bridge-<uid>.json      (existing TunnelState schema) gets an updatedAt touch while
 *                                          READY; NetBridge fails closed on a stale READY
 *                                          instead of dialing a dead port.
 *
 * virtualAppsRunning(): the guard must NOT drop containment while a virtual app is still
 * alive (that reopens exactly the leak class the guard exists for) — it waits for them to
 * go. All our processes share the host uid, so reading /proc/<pid>/cmdline (permitted for
 * same-uid) distinguishes them: anything not starting with the host package name
 * (helpers are "<pkg>", "<pkg>:black", "<pkg>:leak_guard", "<pkg>:phantom_tor[2]") is a
 * virtual app process.
 */
public final class Liveness {
    private static final String TAG = "Liveness";

    /** Beacon names (files under blackbox/system/). */
    public static final String BLACK = "live.json";
    public static final String GUARD = "guard-live.json";
    public static final String TOR_PREFIX = "tor-live-";

    public static String torBeacon(int slot) {
        return TOR_PREFIX + slot + ".json";
    }

    private Liveness() {}

    /** Atomic single-field write (tmp+fsync+rename, same recipe as TunnelState). */
    public static void beat(String name) {
        File target = new File(BEnvironment.getSystemDir(), name);
        File tmp = new File(target.getAbsolutePath() + ".tmp");
        try {
            JSONObject json = new JSONObject();
            json.put("updatedAt", System.currentTimeMillis());
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            if (!tmp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception e) {
            Log.w(TAG, "beat(" + name + ") failed", e);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** Age of a beacon in ms; missing/unreadable == stale. */
    public static long ageMs(String name) {
        try {
            String raw = readSmall(new File(BEnvironment.getSystemDir(), name), 256);
            if (raw == null) return Long.MAX_VALUE;
            JSONObject json = new JSONObject(raw);
            long at = json.optLong("updatedAt", 0);
            if (at <= 0) return Long.MAX_VALUE;
            long age = System.currentTimeMillis() - at;
            // A device clock jump (manual set / NTP slew) must not fake a death: negative
            // age means the beacon is from "the future" -> treat as fresh.
            return age < 0 ? 0 : age;
        } catch (Exception e) {
            return Long.MAX_VALUE;
        }
    }

    /**
     * Whole-file read for tiny files; null on any failure. Streams only: java.nio.file is
     * API 26 and this module still runs on API 21 devices.
     */
    private static String readSmall(File f, int cap) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[cap];
            int n = 0;
            while (n < buf.length) {
                int r = in.read(buf, n, buf.length - n);
                if (r <= 0) break;
                n += r;
            }
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * True when any virtual-app process of our uid is currently alive (used by the guard/tor
     * orphan watchdogs: contain while apps live, self-release only once they are gone).
     * Cheap enough to run on a 5s watchdog; /proc entries of OTHER uids are not readable
     * to us, so what we can read is exactly our own process set.
     */
    public static boolean virtualAppsRunning(String hostPackage) {
        File[] pids = new File("/proc").listFiles();
        if (pids == null) return true; // cannot see /proc at all: assume apps may live (fail closed)
        for (File pid : pids) {
            if (!pid.isDirectory()) continue;
            String name = pid.getName();
            if (name.isEmpty()) continue;
            char c0 = name.charAt(0);
            if (c0 < '0' || c0 > '9') continue;
            int p;
            try {
                p = Integer.parseInt(name);
            } catch (NumberFormatException e) {
                continue;
            }
            if (p == android.os.Process.myPid()) continue;
            String cmdline = readSmall(new File(pid, "cmdline"), 512);
            if (cmdline == null) continue; // raced away / unreadable (other uid)
            int nul = cmdline.indexOf((char) 0); // cmdline is NUL-joined argv; keep argv[0]
            if (nul >= 0) cmdline = cmdline.substring(0, nul);
            if (cmdline.isEmpty()) continue; // kernel thread / empty
            // Helpers all start with the host package ("pkg", "pkg:black", "pkg:phantom_tor").
            if (cmdline.startsWith(hostPackage)) continue;
            // Debug/shell children share our uid under adb (run-as execs "logcat", "sh",
            // "toybox"... observed 2026-11-22: a leftover logcat from a test session fooled
            // this check, so the guard believed "a virtual app is alive" and self-released
            // never — the VPN icon stuck). Virtual-app processes run under the virtual
            // PACKAGE name, which always contains a dot; bare tool names never do, and
            // absolute paths ("/system/xbin/...") are binaries we did not fork.
            if (!cmdline.contains(".") || cmdline.startsWith("/")) continue;
            return true; // a process we cannot name as a helper: virtual app process
        }
        return false;
    }
}
