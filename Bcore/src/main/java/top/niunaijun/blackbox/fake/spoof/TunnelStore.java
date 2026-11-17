package top.niunaijun.blackbox.fake.spoof;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Loads the per-profile {@link TunnelConfig} from {@code tunnel.json} in the profile's data
 * directory. Deliberately separate from spoof.json: that file is identity, this is behavior.
 * The file is optional — missing or corrupt means {@link TunnelConfig#defaultConfig()} (NONE).
 * Read-only for now; the settings UI will write it later (same directory, atomic write).
 */
public final class TunnelStore {
    private static final String TAG = "TunnelStore";

    private TunnelStore() {}

    public static TunnelConfig get(int userId) {
        try {
            File file = new File(BEnvironment.getUserDir(userId), "tunnel.json");
            if (!file.isFile()) {
                return TunnelConfig.defaultConfig();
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
            return TunnelConfig.defaultConfig();
        }
    }
}
