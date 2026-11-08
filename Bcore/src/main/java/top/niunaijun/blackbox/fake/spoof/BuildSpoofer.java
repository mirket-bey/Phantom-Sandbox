package top.niunaijun.blackbox.fake.spoof;

import android.content.Context;
import android.os.Build;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.NativeCore;

/** Applies the device template and the country pack of a profile to the current virtual process. */
public final class BuildSpoofer {
    private static final String TAG = "BuildSpoofer";
    private static final String[] PARTITIONS = {"system", "system_ext", "vendor", "product", "odm"};
    private static boolean sApplied;

    private BuildSpoofer() {}

    public static synchronized void apply(int userId) {
        if (sApplied || userId < 0) return;
        sApplied = true;
        try {
            SpoofConfig cfg = SpoofStore.get(userId);
            DeviceTemplate t = cfg.template();
            CountryCatalog.Country country = cfg.country();
            CountryCatalog.Carrier carrier = cfg.carrier();
            List<String> kv = new ArrayList<>();

            if (t != null) {
                applyBuildFields(t);
                addDeviceProps(kv, t, cfg);
            } else {
                Log.i(TAG, "No device template for userId=" + userId + ", keeping the real device");
            }
            if (country != null && carrier != null) {
                addRegionProps(kv, country, carrier);
                applyRegion(country);
            }
            if (!kv.isEmpty()) {
                NativeCore.setBuildProps(kv.toArray(new String[0]));
            }
            Log.i(TAG, "Applied userId=" + userId + " template=" + (t == null ? "none" : t.id)
                    + " country=" + (country == null ? "none" : country.id)
                    + " carrier=" + (carrier == null ? "none" : carrier.numeric));
            logVerification();
        } catch (Throwable e) {
            Log.w(TAG, "Could not apply the profile identity", e);
        }
    }

    private static void applyBuildFields(DeviceTemplate t) {
        set(Build.class, "BRAND", t.brand);
        set(Build.class, "MANUFACTURER", t.manufacturer);
        set(Build.class, "MODEL", t.model);
        set(Build.class, "DEVICE", t.device);
        set(Build.class, "PRODUCT", t.product);
        set(Build.class, "BOARD", t.board);
        set(Build.class, "HARDWARE", t.hardware);
        set(Build.class, "ID", t.buildId);
        set(Build.class, "DISPLAY", t.buildId);
        set(Build.class, "TYPE", "user");
        set(Build.class, "TAGS", "release-keys");
        set(Build.class, "FINGERPRINT", t.fingerprint());
        set(Build.VERSION.class, "INCREMENTAL", t.incremental);
        set(Build.VERSION.class, "SECURITY_PATCH", t.securityPatch);
    }

    private static void addDeviceProps(List<String> kv, DeviceTemplate t, SpoofConfig cfg) {
        String fingerprint = t.fingerprint();
        add(kv, "ro.product.brand", t.brand);
        add(kv, "ro.product.manufacturer", t.manufacturer);
        add(kv, "ro.product.model", t.model);
        add(kv, "ro.product.device", t.device);
        add(kv, "ro.product.name", t.product);
        add(kv, "ro.product.board", t.board);
        add(kv, "ro.hardware", t.hardware);
        add(kv, "ro.boot.hardware", t.hardware);
        add(kv, "ro.build.id", t.buildId);
        add(kv, "ro.build.display.id", t.buildId);
        add(kv, "ro.build.version.incremental", t.incremental);
        add(kv, "ro.build.version.security_patch", t.securityPatch);
        add(kv, "ro.build.type", "user");
        add(kv, "ro.build.tags", "release-keys");
        add(kv, "ro.build.fingerprint", fingerprint);
        add(kv, "ro.bootimage.build.fingerprint", fingerprint);
        add(kv, "ro.serialno", cfg.serial);
        add(kv, "ro.boot.serialno", cfg.serial);
        for (String p : PARTITIONS) {
            add(kv, "ro.product." + p + ".brand", t.brand);
            add(kv, "ro.product." + p + ".manufacturer", t.manufacturer);
            add(kv, "ro.product." + p + ".model", t.model);
            add(kv, "ro.product." + p + ".device", t.device);
            add(kv, "ro.product." + p + ".name", t.product);
            add(kv, "ro." + p + ".build.fingerprint", fingerprint);
        }
    }

    private static void addRegionProps(List<String> kv, CountryCatalog.Country c, CountryCatalog.Carrier carrier) {
        add(kv, "gsm.sim.operator.numeric", carrier.numeric);
        add(kv, "gsm.operator.numeric", carrier.numeric);
        add(kv, "gsm.sim.operator.alpha", carrier.name);
        add(kv, "gsm.operator.alpha", carrier.name);
        add(kv, "gsm.sim.operator.iso-country", c.id);
        add(kv, "gsm.operator.iso-country", c.id);
        add(kv, "persist.sys.timezone", c.timeZone);
        add(kv, "persist.sys.locale", c.languageTag);
        add(kv, "ro.product.locale", c.languageTag);
    }

    private static void applyRegion(CountryCatalog.Country c) {
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(c.timeZone));
            Locale.setDefault(Locale.forLanguageTag(c.languageTag));
        } catch (Throwable e) {
            Log.w(TAG, "Could not set the time zone or locale", e);
        }
    }

    private static void add(List<String> kv, String key, String value) {
        kv.add(key);
        kv.add(value);
    }

    /** Reads values back the way an app would, to check that the hooks reach them. */
    private static void logVerification() {
        Log.i(TAG, "verify props: model=" + readProp("ro.product.model")
                + " simNumeric=" + readProp("gsm.sim.operator.numeric")
                + " netIso=" + readProp("gsm.operator.iso-country")
                + " tzProp=" + readProp("persist.sys.timezone"));
        Log.i(TAG, "verify java: tz=" + TimeZone.getDefault().getID() + " locale=" + Locale.getDefault());
        try {
            TelephonyManager tm = (TelephonyManager) BlackBoxCore.getContext()
                    .getSystemService(Context.TELEPHONY_SERVICE);
            Log.i(TAG, "verify telephony: simOperator=" + tm.getSimOperator()
                    + " simName=" + tm.getSimOperatorName()
                    + " simCountry=" + tm.getSimCountryIso()
                    + " netOperator=" + tm.getNetworkOperator()
                    + " netName=" + tm.getNetworkOperatorName()
                    + " netCountry=" + tm.getNetworkCountryIso());
        } catch (Throwable e) {
            Log.w(TAG, "Could not read TelephonyManager", e);
        }
    }

    private static String readProp(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            return (String) c.getMethod("get", String.class, String.class).invoke(null, key, "<unset>");
        } catch (Throwable e) {
            return "<error>";
        }
    }

    private static void set(Class<?> clazz, String name, String value) {
        try {
            Field f = clazz.getDeclaredField(name);
            f.setAccessible(true);
            f.set(null, value);
        } catch (Throwable e) {
            Log.w(TAG, "Could not set " + clazz.getSimpleName() + "." + name, e);
        }
    }
}
