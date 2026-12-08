package top.niunaijun.blackbox.fake.spoof;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Per-app language/region overrides — the innermost ring of the locale cascade:
 * this file &gt; the profile's spoof.json &gt; {@link LocaleDefaults} &gt; built-in
 * (real region when nobody chose a country, English when nobody chose a language).
 *
 * One JSON per profile: {@code <userDir>/app-locale.json} =
 * {@code {"com.example":{"countryId":"de","language":"de"}}}. An empty field inherits
 * the next ring; a package whose both fields are empty is removed from the file.
 *
 * Deliberately NO in-process cache: the UI process writes, every virtual-app process
 * reads at bind — a cache would serve stale overrides across processes.
 */
public final class AppLocaleStore {
    private static final String TAG = "AppLocaleStore";
    private static final String FILE_NAME = "app-locale.json";
    private static final String LANG_RE = "[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*";

    public static final class Entry {
        public final String countryId;
        public final String language;

        Entry(String countryId, String language) {
            this.countryId = countryId == null ? "" : countryId;
            this.language = language == null ? "" : language;
        }

        public boolean isEmpty() {
            return countryId.isEmpty() && language.isEmpty();
        }
    }

    public static final Entry EMPTY = new Entry("", "");

    private AppLocaleStore() {}

    /** The current override for (userId, pkg); {@link #EMPTY} when none. */
    public static Entry get(int userId, String pkg) {
        Entry e = all(userId).get(pkg);
        return e == null ? EMPTY : e;
    }

    /** All overrides of the profile (possibly empty; corrupt file reads as empty). */
    public static Map<String, Entry> all(int userId) {
        Map<String, Entry> out = new HashMap<>();
        if (userId < 0) return out;
        File file = new File(BEnvironment.getUserDir(userId), FILE_NAME);
        if (!file.isFile()) return out;
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            JSONObject root = new JSONObject(buf.toString("UTF-8"));
            for (Iterator<String> it = root.keys(); it.hasNext(); ) {
                String pkg = it.next();
                JSONObject o = root.optJSONObject(pkg);
                if (o == null) continue;
                Entry e = sanitize(new Entry(o.optString("countryId", ""),
                        o.optString("language", "")));
                if (!e.isEmpty()) out.put(pkg, e);
            }
        } catch (Exception e) {
            Slog.w(TAG, "app-locale.json unreadable, treated as no overrides", e);
        }
        return out;
    }

    /**
     * Sets (or, with empty values, clears) one package's override. Values are
     * validated: an unknown country or malformed language tag falls to "" (inherit)
     * instead of being stored — the same rule the reader applies to old files.
     */
    public static boolean set(int userId, String pkg, String countryId, String language) {
        if (userId < 0 || pkg == null || pkg.isEmpty()) return false;
        Entry clean = sanitize(new Entry(countryId, language));
        File dir = BEnvironment.getUserDir(userId);
        File file = new File(dir, FILE_NAME);
        try {
            if (!dir.exists()) dir.mkdirs();
            synchronized (AppLocaleStore.class) {
                try (RandomAccessFile raf = new RandomAccessFile(new File(dir, "app-locale.lock"), "rw");
                     FileChannel ch = raf.getChannel();
                     FileLock lock = ch.lock()) {
                    JSONObject root;
                    if (file.isFile()) {
                        try (FileInputStream in = new FileInputStream(file);
                             ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
                            byte[] b = new byte[4096];
                            int n;
                            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                            root = new JSONObject(buf.toString("UTF-8"));
                        } catch (Exception ignored) {
                            root = new JSONObject(); // corrupt file is replaced, not merged
                        }
                    } else {
                        root = new JSONObject();
                    }
                    if (clean.isEmpty()) {
                        root.remove(pkg);
                    } else {
                        JSONObject o = new JSONObject();
                        o.put("countryId", clean.countryId);
                        o.put("language", clean.language);
                        root.put(pkg, o);
                    }
                    File tmp = new File(dir, FILE_NAME + ".tmp");
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(root.toString().getBytes("UTF-8"));
                        out.getFD().sync();
                    }
                    if (!tmp.renameTo(file)) throw new java.io.IOException("rename failed");
                }
            }
            Slog.i(TAG, "override for " + pkg + " (user " + userId + "): country='" + clean.countryId
                    + "' language='" + clean.language + "'");
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Could not store the per-app locale override", e);
            return false;
        }
    }

    /** Unknown country or malformed language become "" (inherit), never garbage. */
    private static Entry sanitize(Entry e) {
        String country = CountryCatalog.get(e.countryId) == null ? "" : e.countryId;
        String lang = e.language.replace('_', '-');
        if (!lang.isEmpty() && !lang.matches(LANG_RE)) lang = "";
        return new Entry(country, lang);
    }
}
