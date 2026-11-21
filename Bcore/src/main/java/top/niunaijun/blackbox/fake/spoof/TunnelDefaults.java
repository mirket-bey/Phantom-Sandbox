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
 * System-wide tunnel defaults — the outermost ring of the settings cascade
 * (app settings override profile settings override these defaults).
 *
 * Lives in {@code blackbox/system/tunnel-defaults.json}, written by the
 * "Default settings" screen. Resolution order used by {@link TunnelStore#get(int)}:
 * the profile's own tunnel.json if present, else this file if present, else
 * {@link TunnelConfig#defaultConfig()}. A profile that has never been
 * configured therefore starts with the user's chosen default (typically TOR)
 * instead of the built-in NONE — while any profile the user HAS configured
 * keeps its explicit choice forever (its file wins).
 */
public final class TunnelDefaults {
    private static final String TAG = "TunnelDefaults";
    private static final String FILE_NAME = "tunnel-defaults.json";

    private TunnelDefaults() {}

    private static File file() {
        return new File(BEnvironment.getSystemDir(), FILE_NAME);
    }

    /** True when the user has chosen explicit defaults (file exists). */
    public static boolean isConfigured() {
        return file().isFile();
    }

    /** The default config, or {@link TunnelConfig#defaultConfig()} when none was set. */
    public static TunnelConfig get() {
        try {
            File file = file();
            if (!file.isFile()) {
                return TunnelConfig.defaultConfig();
            }
            try (InputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[(int) Math.min(file.length(), 64 * 1024)];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n <= 0) break;
                    read = n;
                }
                JSONObject o = new JSONObject(new String(buf, 0, read, StandardCharsets.UTF_8));
                return TunnelConfig.fromJson(o);
            }
        } catch (Exception e) {
            Slog.w(TAG, "tunnel-defaults.json missing or corrupt, using built-in defaults", e);
            return TunnelConfig.defaultConfig();
        }
    }

    /** Atomic write (tmp+fsync+rename), same discipline as TunnelStore/SpoofStore. */
    public static synchronized boolean set(TunnelConfig cfg) {
        try {
            File dir = BEnvironment.getSystemDir();
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("cannot create " + dir);
            File tmp = new File(dir, FILE_NAME + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(cfg.toJson().toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            File file = file();
            if (!tmp.renameTo(file)) throw new java.io.IOException("rename failed");
            Slog.i(TAG, "tunnel defaults written: mode=" + cfg.mode);
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Could not write tunnel defaults", e);
            return false;
        }
    }
}
