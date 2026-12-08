package top.niunaijun.blackbox.fake.spoof;

import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Locale;

/** Fixed identity values that belong to one profile (virtual user). */
public final class SpoofConfig {
    public static final int VERSION = 7;
    /** Every profile starts in this region until the user picks another one on the map. */
    public static final String DEFAULT_COUNTRY_ID = "gb";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SERIAL_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ0123456789";

    public final String androidId; // 16 hex, lower case
    public final String imei;      // 15 digits, valid Luhn
    public final String imei2;
    public final String meid;      // 14 hex, upper case
    public final String serial;
    public final String templateId; // "" means: no template, keep the real device
    public final String countryId;  // key of CountryCatalog, "" means: keep the real region
    public final String carrierId;  // MCC + MNC of one carrier of that country, "" when no region
    public final String msin;       // 10 digits, subscriber part of the IMSI
    /** App-visible UI language, BCP 47 ("en" or "en-GB"; the region part loses against the
     *  chosen country). "" means: inherit the system default (LocaleDefaults) — the v7 ring
     *  of the language cascade; apps finally resolve through LocaleSpoofer.apply(). */
    public final String prefLanguage;
    /** True when an older file was upgraded in memory and should be written back. */
    public final boolean migrated;

    private SpoofConfig(String androidId, String imei, String imei2, String meid, String serial,
                        String templateId, String countryId, String carrierId, String msin,
                        String prefLanguage, boolean migrated) {
        this.androidId = androidId;
        this.imei = imei;
        this.imei2 = imei2;
        this.meid = meid;
        this.serial = serial;
        this.templateId = templateId;
        this.countryId = countryId;
        this.carrierId = carrierId;
        this.msin = msin;
        this.prefLanguage = prefLanguage;
        this.migrated = migrated;
    }

    /** A new identity in the default region. */
    public static SpoofConfig generate() {
        CountryCatalog.Country def = CountryCatalog.get(DEFAULT_COUNTRY_ID);
        return new SpoofConfig(
                randomHex(8, false),
                randomImei(),
                randomImei(),
                randomHex(7, true),
                randomSerial(10),
                DeviceCatalog.pickIdForSdk(Build.VERSION.SDK_INT),
                def.id,
                def.randomCarrier().numeric,
                randomDigits(10),
                "",
                false);
    }

    /**
     * The same identity in another region. An empty or unknown country clears the region. Within the same
     * country the current carrier is kept unless another valid one is requested.
     */
    public SpoofConfig withRegion(String newCountryId, String requestedCarrierId) {
        CountryCatalog.Country c = CountryCatalog.get(newCountryId);
        if (c == null) {
            return new SpoofConfig(androidId, imei, imei2, meid, serial, templateId, "", "", msin,
                    prefLanguage, false);
        }
        CountryCatalog.Carrier carrier = c.carrier(requestedCarrierId);
        if (carrier == null && c.id.equals(countryId)) carrier = c.carrier(carrierId);
        if (carrier == null) carrier = c.randomCarrier();
        return new SpoofConfig(androidId, imei, imei2, meid, serial, templateId, c.id, carrier.numeric,
                msin, prefLanguage, false);
    }

    /** The template of this profile, or null when none applies. */
    public DeviceTemplate template() {
        return DeviceCatalog.get(templateId);
    }

    public CountryCatalog.Country country() {
        return CountryCatalog.get(countryId);
    }

    public CountryCatalog.Carrier carrier() {
        CountryCatalog.Country c = country();
        return c == null ? null : c.carrier(carrierId);
    }

    /** IMSI = MCC + MNC + MSIN (15 digits), or null when no region is chosen. */
    public String imsi() {
        if (carrierId.isEmpty()) return null;
        int need = 15 - carrierId.length();
        return carrierId + msin.substring(0, need);
    }

    /**
     * Builds the app-visible locale from a language tag plus a catalog country id
     * (en + map-picked GB -> "en-GB"). An explicit region inside the tag ("de-DE")
     * overrides the country argument; bare languages ("en") inherit it. Null when the
     * country is not a catalog id — the caller (LocaleSpoofer's cascade) decides what
     * "no region anywhere" means (apps keep the real device locale).
     */
    public static Locale localeFor(String language, String countryId) {
        CountryCatalog.Country c = CountryCatalog.get(countryId);
        if (c == null) return null;
        String country = c.id.toUpperCase(Locale.ROOT);
        String lang = language == null ? "" : language;
        int sep = lang.indexOf('-');
        if (sep > 0) {
            country = lang.substring(sep + 1).toUpperCase(Locale.ROOT);
            lang = lang.substring(0, sep);
        }
        return new Locale(lang, country);
    }

    /** The same identity with another UI language. "" inherits the system default;
     *  malformed tags also fall to inherit. The region is untouched. */
    public SpoofConfig withLanguage(String newLanguage) {
        String lang = newLanguage == null ? "" : newLanguage.replace('_', '-');
        if (!lang.isEmpty() && !lang.matches("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*")) lang = "";
        return new SpoofConfig(androidId, imei, imei2, meid, serial, templateId, countryId,
                carrierId, msin, lang, false);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("version", VERSION);
        o.put("androidId", androidId);
        o.put("imei", imei);
        o.put("imei2", imei2);
        o.put("meid", meid);
        o.put("serial", serial);
        o.put("templateId", templateId);
        o.put("countryId", countryId);
        o.put("carrierId", carrierId);
        o.put("msin", msin);
        o.put("prefLanguage", prefLanguage);
        return o;
    }

    /** Returns null if an identity field is missing or corrupt; the caller regenerates everything. */
    public static SpoofConfig fromJson(JSONObject o) {
        String a = o.optString("androidId", "");
        String i1 = o.optString("imei", "");
        String i2 = o.optString("imei2", "");
        String m = o.optString("meid", "");
        String s = o.optString("serial", "");
        if (a.length() != 16 || i1.length() != 15 || i2.length() != 15
                || m.length() != 14 || s.isEmpty()) {
            return null;
        }
        // Keep the identity of old files, only add or repair the newer parts.
        boolean migrated = false;
        int version = o.optInt("version", 1);

        String t = o.has("templateId") ? o.optString("templateId", "") : null;
        if (t == null || (!t.isEmpty() && DeviceCatalog.get(t) == null)) {
            t = DeviceCatalog.pickIdForSdk(Build.VERSION.SDK_INT);
            migrated = true;
        }

        String countryId = o.optString("countryId", "");
        String carrierId = o.optString("carrierId", "");
        // Version 3 and older assigned a random country, which was never a choice of the user.
        CountryCatalog.Country country = version < 4 ? null : CountryCatalog.get(countryId);
        if (country == null && version < 5) {
            country = CountryCatalog.get(DEFAULT_COUNTRY_ID);
            migrated = true;
        }
        if (country == null) {
            // Cleared on purpose (version 5 or newer): keep the real region.
            if (!countryId.isEmpty() || !carrierId.isEmpty()) migrated = true;
            countryId = "";
            carrierId = "";
        } else {
            countryId = country.id;
            if (country.carrier(carrierId) == null) {
                carrierId = country.randomCarrier().numeric;
                migrated = true;
            }
        }

        String msin = o.optString("msin", "");
        if (!msin.matches("\\d{10}")) {
            msin = randomDigits(10);
            migrated = true;
        }
        // Version 6 added the app-visible UI language but auto-filled "en" for every file;
        // version 7 makes "" mean "inherit the system default (LocaleDefaults)", so the
        // fill-in is dropped on migration and untouched profiles join the cascade.
        // (English is still the resolver's LAST resort — the real device language must
        // never be what sandboxed apps see.)
        String prefLanguage = o.optString("prefLanguage", "").replace('_', '-');
        if ("en".equals(prefLanguage) && version < 7) {
            prefLanguage = "";
            migrated = true;
        }
        if (!prefLanguage.isEmpty() && !prefLanguage.matches("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*")) {
            prefLanguage = "";
            migrated = true;
        }
        return new SpoofConfig(a, i1, i2, m, s, t, countryId, carrierId, msin, prefLanguage,
                migrated);
    }

    private static String randomDigits(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(RANDOM.nextInt(10));
        return sb.toString();
    }

    private static String randomHex(int bytes, boolean upper) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(upper ? "%02X" : "%02x", x));
        return sb.toString();
    }

    private static String randomSerial(int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(SERIAL_CHARS.charAt(RANDOM.nextInt(SERIAL_CHARS.length())));
        return sb.toString();
    }

    // Note: the TAC (first 8 digits) is random for now; it will be tied to the real device template later.
    private static String randomImei() {
        StringBuilder sb = new StringBuilder("35");
        for (int i = 0; i < 12; i++) sb.append(RANDOM.nextInt(10));
        sb.append(luhnCheckDigit(sb.toString()));
        return sb.toString();
    }

    private static char luhnCheckDigit(String payload) {
        int sum = 0;
        boolean dbl = true;
        for (int i = payload.length() - 1; i >= 0; i--) {
            int d = payload.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            dbl = !dbl;
        }
        return (char) ('0' + (10 - sum % 10) % 10);
    }
}
