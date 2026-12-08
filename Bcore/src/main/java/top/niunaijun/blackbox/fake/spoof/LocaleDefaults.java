package top.niunaijun.blackbox.fake.spoof;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.Slog;

/**
 * System-wide language/region defaults — the outermost ring of the locale cascade:
 * per-app override ({@link AppLocaleStore}) &gt; profile choice (spoof.json) &gt; this
 * file &gt; built-in (apps keep the REAL region when nobody chose a country, and
 * English when nobody chose a language — the real device language must never be what
 * a sandboxed app sees).
 *
 * Lives in {@code blackbox/system/locale-defaults.json}, written by the User defaults
 * screen. Unlike {@link TunnelDefaults} it is never baked into the profile file: a
 * profile's own fields always win, this only fills what a profile leaves unset.
 */
public final class LocaleDefaults {
    private static final String TAG = "LocaleDefaults";
    private static final String FILE_NAME = "locale-defaults.json";

    public static final class Values {
        public final String countryId; // CountryCatalog id, "" = unset
        public final String language;  // BCP-47, "" = unset

        Values(String countryId, String language) {
            this.countryId = countryId == null ? "" : countryId;
            this.language = language == null ? "" : language;
        }
    }

    public static final Values EMPTY = new Values("", "");

    private LocaleDefaults() {}

    private static File file() {
        return new File(BEnvironment.getSystemDir(), FILE_NAME);
    }

    /** The stored defaults, or {@link #EMPTY} when unset/corrupt. Values are re-validated. */
    public static Values get() {
        File file = file();
        if (!file.isFile()) return EMPTY;
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            JSONObject o = new JSONObject(out.toString("UTF-8"));
            String country = o.optString("countryId", "");
            if (CountryCatalog.get(country) == null) country = "";
            String lang = o.optString("language", "").replace('_', '-');
            if (!lang.isEmpty() && !lang.matches("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*")) lang = "";
            return new Values(country, lang);
        } catch (Exception e) {
            Slog.w(TAG, "locale-defaults.json missing or corrupt, treated as unset", e);
            return EMPTY;
        }
    }

    /** Atomic write (tmp+fsync+rename); both values go together, "" means "not set". */
    public static synchronized boolean set(String countryId, String language) {
        try {
            String country = countryId == null ? "" : countryId;
            if (!country.isEmpty() && CountryCatalog.get(country) == null) return false;
            String lang = language == null ? "" : language.replace('_', '-');
            if (!lang.isEmpty() && !lang.matches("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*")) return false;
            File dir = BEnvironment.getSystemDir();
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("cannot create " + dir);
            JSONObject o = new JSONObject();
            o.put("countryId", country);
            o.put("language", lang);
            File tmp = new File(dir, FILE_NAME + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(file())) throw new java.io.IOException("rename failed");
            Slog.i(TAG, "locale defaults written: country='" + country + "' language='" + lang + "'");
            return true;
        } catch (Exception e) {
            Slog.e(TAG, "Could not write locale defaults", e);
            return false;
        }
    }
}
