package top.niunaijun.blackbox.fake.spoof;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Loads the per-profile {@link TunnelConfig} from {@code tunnel.json} in the profile's data
 * directory. Deliberately separate from spoof.json: that file is identity, this is behavior.
 * The file is optional — missing or corrupt means {@link TunnelConfig#defaultConfig()} (NONE).
 * Written by the settings UI via {@link #set(int, TunnelConfig)} (atomic tmp+fsync+rename, same
 * discipline as SpoofStore). Readers ({@code TunnelManager} on process start) always re-read
 * the file, so a write takes effect on the profile's next cold app start.
 */
public final class TunnelStore {
    private static final String TAG = "TunnelStore";

    private TunnelStore() {}

    public static TunnelConfig get(int userId) {
        try {
            File file = new File(BEnvironment.getUserDir(userId), "tunnel.json");
            if (!file.isFile()) {
                // Ring order: profile file > user-chosen system defaults > built-in default.
                return TunnelDefaults.get();
            }
            try (InputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[(int) Math.min(file.length(), 64 * 1024)];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n <= 0) break;
                    read += n;
                }
                JSONObject o = new JSONObject(new String(buf, 0, read, StandardCharsets.UTF_8));
                return TunnelConfig.fromJson(o);
            }
        } catch (Exception e) {
            // Never let a bad settings file kill tunnel startup; behave as if none was set.
            Slog.w(TAG, "tunnel.json missing or corrupt for userId=" + userId + ", using defaults", e);
            return TunnelDefaults.get();
        }
    }

    /**
     * Persist a profile's tunnel settings. Atomic: write {@code tunnel.json.tmp}, fsync, rename —
     * a crash mid-write can never leave a half-written config (corrupt file would silently mean
     * NONE, i.e. traffic going DIRECT, which is exactly the failure this file must not have).
     * Called from the launcher UI process; the tunnel itself lives in the :black process and
     * picks the change up on the profile's next process start (TunnelManager re-reads per start).
     */
    public static synchronized boolean set(int userId, TunnelConfig cfg) {
        try {
            File dir = BEnvironment.getUserDir(userId);
            // The UI can configure a profile that has never run yet — its data dir may not exist.
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("cannot create " + dir);
            File tmp = new File(dir, "tunnel.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(cfg.toJson().toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            File file = new File(dir, "tunnel.json");
            if (!tmp.renameTo(file)) throw new java.io.IOException("rename failed");
            Slog.i(TAG, "tunnel.json written for userId=" + userId + " mode=" + cfg.mode);
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Could not write tunnel.json for userId=" + userId, e);
            return false;
        }
    }
}
