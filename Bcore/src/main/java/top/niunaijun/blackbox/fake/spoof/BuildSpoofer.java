package top.niunaijun.blackbox.fake.spoof;

import android.os.Build;
import android.util.Log;

import java.lang.reflect.Field;

/** Writes the device template of a profile into android.os.Build for the current virtual process. */
public final class BuildSpoofer {
    private static final String TAG = "BuildSpoofer";
    private static boolean sApplied;

    private BuildSpoofer() {}

    public static synchronized void apply(int userId) {
        if (sApplied || userId < 0) return;
        sApplied = true;
        try {
            DeviceTemplate t = SpoofStore.get(userId).template();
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
            Log.i(TAG, "Applied template '" + t.id + "' for userId=" + userId);
        } catch (Throwable e) {
            Log.w(TAG, "Could not apply the device template", e);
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
