package top.niunaijun.blackbox.fake.spoof;

import android.os.Build;
import android.util.Log;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.core.NativeCore;

/** Writes the device template of a profile into android.os.Build and into the native property hooks. */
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
            if (t == null) {
                Log.i(TAG, "No template for userId=" + userId + ", keeping the real device");
                return;
            }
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
            applyNative(t, cfg);
            Log.i(TAG, "Applied template '" + t.id + "' for userId=" + userId);
            logVerification();
        } catch (Throwable e) {
            Log.w(TAG, "Could not apply the device template", e);
        }
    }

    private static void applyNative(DeviceTemplate t, SpoofConfig cfg) {
        try {
            List<String> kv = new ArrayList<>();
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
            NativeCore.setBuildProps(kv.toArray(new String[0]));
        } catch (Throwable e) {
            Log.w(TAG, "Could not set the native properties", e);
        }
    }

    private static void add(List<String> kv, String key, String value) {
        kv.add(key);
        kv.add(value);
    }

    /** Reads a few properties back through android.os.SystemProperties to check the native hooks. */
    private static void logVerification() {
        Log.i(TAG, "verify ro.product.model=" + readProp("ro.product.model")
                + " ro.product.vendor.model=" + readProp("ro.product.vendor.model")
                + " ro.build.fingerprint=" + readProp("ro.build.fingerprint")
                + " ro.serialno=" + readProp("ro.serialno"));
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
