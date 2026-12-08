package top.niunaijun.blackbox.fake.spoof;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.Slog;

/** Reads the SpoofConfig of each profile (userId) from disk, creating it if missing. */
public final class SpoofStore {
    private static final String TAG = "SpoofStore";
    private static final Map<Integer, SpoofConfig> CACHE = new ConcurrentHashMap<>();

    private SpoofStore() {}

    public static SpoofConfig get(int userId) {
        if (userId < 0) {
            Slog.w(TAG, "Invalid userId=" + userId + ", falling back to 0");
            userId = 0;
        }
        SpoofConfig cached = CACHE.get(userId);
        if (cached != null) return cached;
        synchronized (SpoofStore.class) {
            cached = CACHE.get(userId);
            if (cached != null) return cached;
            SpoofConfig cfg = loadOrCreate(userId);
            CACHE.put(userId, cfg);
            return cfg;
        }
    }

    public static void invalidate(int userId) {
        CACHE.remove(userId);
    }

    /**
     * Stores the region chosen by the user for a profile. Pass "" as countryId to clear it.
     * Running apps of the profile keep the old values until they are restarted.
     */
    public static boolean setRegion(int userId, String countryId, String carrierId) {
        if (userId < 0) return false;
        String country = "";
        String carrier = "";
        CountryCatalog.Country c = CountryCatalog.get(countryId);
        if (c != null) {
            country = c.id;
            CountryCatalog.Carrier chosen = c.carrier(carrierId);
            carrier = chosen != null ? chosen.numeric : "";
        }
        File dir = BEnvironment.getUserDir(userId);
        File file = new File(dir, "spoof.json");
        try {
            if (!dir.exists()) dir.mkdirs();
            synchronized (SpoofStore.class) {
                try (RandomAccessFile raf = new RandomAccessFile(new File(dir, "spoof.lock"), "rw");
                     FileChannel ch = raf.getChannel();
                     FileLock lock = ch.lock()) {
                    SpoofConfig current = read(file);
                    if (current == null) current = SpoofConfig.generate();
                    SpoofConfig updated = current.withRegion(country, carrier);
                    write(file, updated);
                    CACHE.put(userId, updated);
                }
            }
            android.util.Log.i(TAG, "Region of userId=" + userId + " set to country='" + country
                    + "' carrier='" + CACHE.get(userId).carrierId + "'");
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Could not store the region", e);
            return false;
        }
    }

    /**
     * Stores the UI language chosen for a profile. "" = inherit the system default
     * ({@link LocaleDefaults}). Running apps keep the old locale until they restart.
     */
    public static boolean setLanguage(int userId, String language) {
        if (userId < 0) return false;
        File dir = BEnvironment.getUserDir(userId);
        File file = new File(dir, "spoof.json");
        try {
            if (!dir.exists()) dir.mkdirs();
            synchronized (SpoofStore.class) {
                try (RandomAccessFile raf = new RandomAccessFile(new File(dir, "spoof.lock"), "rw");
                     FileChannel ch = raf.getChannel();
                     FileLock lock = ch.lock()) {
                    SpoofConfig current = read(file);
                    if (current == null) current = SpoofConfig.generate();
                    SpoofConfig updated = current.withLanguage(language);
                    write(file, updated);
                    CACHE.put(userId, updated);
                }
            }
            android.util.Log.i(TAG, "Language of userId=" + userId + " set to '"
                    + CACHE.get(userId).prefLanguage + "'");
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Could not store the language", e);
            return false;
        }
    }

    private static SpoofConfig loadOrCreate(int userId) {
        File dir = BEnvironment.getUserDir(userId);
        File file = new File(dir, "spoof.json");
        try {
            if (!dir.exists()) dir.mkdirs();
            // File lock so that several virtual processes do not generate it at the same time
            try (RandomAccessFile raf = new RandomAccessFile(new File(dir, "spoof.lock"), "rw");
                 FileChannel ch = raf.getChannel();
                 FileLock lock = ch.lock()) {
                SpoofConfig cfg = read(file);
                if (cfg == null) {
                    cfg = SpoofConfig.generate();
                    write(file, cfg);
                    android.util.Log.i(TAG, "Generated new identity for userId=" + userId
                            + ", androidId=" + cfg.androidId.substring(0, 6) + "...");
                } else if (cfg.migrated) {
                    write(file, cfg);
                    android.util.Log.i(TAG, "Upgraded the identity file of userId=" + userId
                            + ", template='" + cfg.templateId + "', country='" + cfg.countryId + "'");
                }
                return cfg;
            }
        } catch (Exception e) {
            Slog.e(TAG, "Could not read/write identity, generating a temporary one", e);
            return SpoofConfig.generate();
        }
    }

    private static SpoofConfig read(File file) {
        if (!file.exists()) return null;
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return SpoofConfig.fromJson(new JSONObject(out.toString("UTF-8")));
        } catch (Exception e) {
            Slog.w(TAG, "spoof.json is corrupt, will regenerate", e);
            return null;
        }
    }

    private static void write(File file, SpoofConfig cfg) throws Exception {
        File tmp = new File(file.getParentFile(), "spoof.json.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(cfg.toJson().toString().getBytes("UTF-8"));
            out.getFD().sync();
        }
        if (!tmp.renameTo(file)) throw new java.io.IOException("rename failed");
    }
}
