package top.niunaijun.blackbox.fake.spoof;

import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;

/** Fixed identity values that belong to one profile (virtual user). */
public final class SpoofConfig {
    public static final int VERSION = 2;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SERIAL_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ0123456789";

    public final String androidId; // 16 hex, lower case
    public final String imei;      // 15 digits, valid Luhn
    public final String imei2;
    public final String meid;      // 14 hex, upper case
    public final String serial;
    public final String templateId; // "" means: no template, keep the real device
    /** True when an older file was upgraded in memory and should be written back. */
    public final boolean migrated;

    private SpoofConfig(String androidId, String imei, String imei2, String meid, String serial,
                        String templateId, boolean migrated) {
        this.androidId = androidId;
        this.imei = imei;
        this.imei2 = imei2;
        this.meid = meid;
        this.serial = serial;
        this.templateId = templateId;
        this.migrated = migrated;
    }

    public static SpoofConfig generate() {
        return new SpoofConfig(
                randomHex(8, false),
                randomImei(),
                randomImei(),
                randomHex(7, true),
                randomSerial(10),
                DeviceCatalog.pickIdForSdk(Build.VERSION.SDK_INT),
                false);
    }

    /** The template of this profile, or null when none applies. */
    public DeviceTemplate template() {
        return DeviceCatalog.get(templateId);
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
        // Keep the identity of old files, only add or repair the template.
        String t = o.has("templateId") ? o.optString("templateId", "") : null;
        boolean migrated = false;
        if (t == null || (!t.isEmpty() && DeviceCatalog.get(t) == null)) {
            t = DeviceCatalog.pickIdForSdk(Build.VERSION.SDK_INT);
            migrated = true;
        }
        return new SpoofConfig(a, i1, i2, m, s, t, migrated);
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
