package top.niunaijun.blackbox.fake.spoof;

import android.content.res.Configuration;
import android.os.LocaleList;
import android.util.ArrayMap;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import black.android.app.BRActivityThread;
import black.android.app.servertransaction.BRClientTransaction;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.NativeCore;

/**
 * Makes a virtual app see the profile's language/region instead of the real device's.
 *
 * The device locale reaches an app through several Configuration instances that the real
 * system built (bindApplication records, ResourcesManager.mSystemConfig, cached ResourcesImpls,
 * and per-transaction configs on every activity launch/config change). Apps hold references to
 * those objects, so the approach here is in-place mutation (setLocale + mcc/mnc), never object
 * replacement.
 *
 * apply() runs once at bindApplication. spoofTransaction()/spoofObject() run on every client
 * transaction passing through HCallbackProxy — that is the entry point where config-change and
 * activity-launch Configurations can still be caught before ActivityThread consumes them,
 * including the ones that would otherwise reset the spoof mid-session.
 *
 * Transactions are NOT the only ingress: on the first window draw, ViewRootImpl receives the
 * window's Configuration from WindowManagerService through IWindowSession.relayout() — computed
 * with the REAL device locale (the window physically belongs to the host) — and feeds it back
 * into ResourcesManager (mSystemConfig) and Locale.setDefault(), wiping every earlier spoof
 * (verified: Instagram rendered fully Turkish despite spoofed transaction configs). The window
 * session is a single process-static Binder proxy (WindowManagerGlobal.sWindowSession), so it
 * is wrapped once per virtual-app process with a forwarding Proxy that spoofs every
 * Configuration-typed argument after the real call returns.
 *
 * Scope: Java-side only. Native reads of persist.sys.locale (rare) are not covered; neither is
 * Settings.System language storage. A profile with no region deliberately keeps the real locale.
 */
public final class LocaleSpoofer {
    private static final String TAG = "LocaleSpoofer";

    /** Profile locale for the bound app of this process; null = spoofing off. */
    private static Locale sLocale;
    private static int sMcc = -1;
    private static int sMnc = -1;

    private static android.os.Handler sHandler;
    private static final long REPAIR_INTERVAL_MS = 500L;
    private static final int REPAIR_TICKS = 240; // ~2 min after bind, then transactions cover it
    private static int sRepairTick;

    private static final Runnable sRepairLoop = new Runnable() {
        @Override
        public void run() {
            if (sLocale == null || sRepairTick++ >= REPAIR_TICKS) return;
            assertDefaultLocale();
            reapplyToLiveResources();
            sHandler.postDelayed(this, REPAIR_INTERVAL_MS);
        }
    };

    private LocaleSpoofer() {}

    /** Call from handleBindApplication, before the Application object is created. */
    public static void apply(int userId) {
        try {
            SpoofConfig cfg = SpoofStore.get(userId);
            Locale locale = cfg.spoofLocale();
            if (locale == null) {
                sLocale = null;
                return; // region deliberately unset: apps keep the real device locale
            }
            sLocale = locale;
            CountryCatalog.Carrier carrier = cfg.carrier();
            if (carrier != null && carrier.numeric.matches("\\d{5,6}")) {
                sMcc = Integer.parseInt(carrier.numeric.substring(0, 3));
                sMnc = Integer.parseInt(carrier.numeric.substring(3));
            }
            Locale.setDefault(locale);
            LocaleList.setDefault(new LocaleList(locale));
            // Java-level "device language" some SDKs read instead of the Configuration.
            // (user.* are read-only snapshots from Android 11+ — best effort, may be ignored.)
            System.setProperty("user.language", locale.getLanguage());
            System.setProperty("user.region", locale.getCountry());
            System.setProperty("user.country", locale.getCountry());
            // libc locale for native code: Meta-style intl/native layers read setlocale(LC_ALL,
            // NULL)/LC_ALL instead of any Java API; zygote inherited the real device locale.
            NativeCore.setProcLocale(locale.getLanguage() + "_" + locale.getCountry() + ".UTF-8");

            Object mainThread = BlackBoxCore.mainThread();
            spoofField(mainThread, "mConfiguration");
            Object bound = BRActivityThread.get(mainThread).mBoundApplication();
            if (bound != null) {
                spoofField(bound, "reqConfig");
                spoofField(bound, "curConfig");
            }

            Class<?> rmClass = Class.forName("android.app.ResourcesManager");
            Object rm = rmClass.getMethod("getInstance").invoke(null);
            // Future Resources instances copy from mSystemConfig, so spoofing it covers
            // every context created after this point (application + activity contexts).
            spoofField(rm, "mSystemConfig");
            Object impls = readField(rm, "mResourceImpls");
            if (impls instanceof ArrayMap) {
                for (Object cached : new ArrayList<>(((ArrayMap<?, ?>) impls).values())) {
                    Object impl = cached instanceof WeakReference ? ((WeakReference<?>) cached).get() : null;
                    if (impl == null) continue;
                    spoofField(impl, "mConfig");
                    spoofField(impl, "mBaseConfig");
                    spoofField(impl, "mOverrideConfiguration");
                }
            }
            // Spoof the static system Resources NOW, before makeApplication: it is
            // ResourcesManager.mSystemImpl (built at zygote pre-load with the real locale), not
            // covered by the mSystemConfig/mResourceImpls sweep below, and SDKs that cache a
            // "device language" during Application init read exactly this object.
            forceResources(android.content.res.Resources.getSystem());
            ensureWindowSessionGuard();
            // Self-sustained repair loop: the LAST WMS configuration push lands after the final
            // activity transaction, and a quiescent screen never delivers another transaction to
            // repair it (probe-verified: appRes/systemRes re-stamped tr_TR ~1s after last fix).
            // Tick for a bounded window after bind; later real config changes all travel with
            // transactions, which spoofTransaction already repairs.
            if (sHandler == null) sHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            sRepairTick = 0;
            sHandler.removeCallbacks(sRepairLoop);
            sHandler.postDelayed(sRepairLoop, REPAIR_INTERVAL_MS);
            Log.i(TAG, "locale spoof active: " + locale + " mcc/mnc=" + sMcc + "/" + sMnc);
            // TEMP DEBUG: dump what every locale source actually reads ~6s after bind, once
            // launch churn settled. Remove after the Instagram-locale investigation.
            sHandler.postDelayed(LocaleSpoofer::dumpLocaleSnapshot, 6000);
        } catch (Throwable t) {
            // Never kill the bind over a locale failure; the app just sees the real locale.
            Log.e(TAG, "locale spoof failed", t);
        }
    }

    /** The wrapped IWindowSession we installed, so re-checks know the guard is in place. */
    private static volatile Object sGuardedSession;

    /**
     * Swaps WindowManagerGlobal.sWindowSession for a forwarding Proxy that spoofs every
     * Configuration-typed argument after the real Binder call returns — its main purpose is
     * relayout()'s out-configuration, which otherwise carries the real device locale from
     * WindowManagerService into ViewRootImpl and from there back into ResourcesManager and
     * Locale.setDefault(). Idempotent; also re-wraps if the framework ever clears the session.
     */
    private static void ensureWindowSessionGuard() {
        if (sLocale == null) return;
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Field f = wmg.getDeclaredField("sWindowSession");
            f.setAccessible(true);
            Object session = f.get(null);
            if (session == sGuardedSession) return;          // guard already in place
            if (session == null) {
                // Nothing opened a window yet; create the process-wide session now (the first
                // activity would create it moments later anyway), so there is something to wrap.
                wmg.getMethod("getWindowSession").invoke(null);
                session = f.get(null);
                if (session == null) {
                    Log.w(TAG, "no window session available; locale guard skipped");
                    return;
                }
            }
            if (!Proxy.isProxyClass(session.getClass())) sGuardedSession = null; // framework reset
            else { sGuardedSession = session; return; }
            Class<?> iws = Class.forName("android.view.IWindowSession");
            final Object real = session;
            Object guard = Proxy.newProxyInstance(iws.getClassLoader(), new Class<?>[]{iws},
                    (p, method, args) -> {
                        try {
                            Object result = method.invoke(real, args);
                            if (args != null) {
                                for (Object a : args) {
                                    if (a instanceof Configuration) spoof(a);
                                    else spoofMerged(a); // android.content.res.MergedConfiguration
                                }
                            }
                            return result;
                        } catch (InvocationTargetException e) {
                            throw e.getCause(); // apps must see real binder exceptions unchanged
                        }
                    });
            f.set(null, guard);
            sGuardedSession = guard;
            Log.i(TAG, "window session guarded (relayout configs will be spoofed)");
        } catch (Throwable t) {
            Log.w(TAG, "window session guard failed", t);
        }
    }

    /** Rewrites every Configuration inside a ClientTransaction before ActivityThread runs it. */
    public static void spoofTransaction(Object clientTransaction) {
        if (sLocale == null || clientTransaction == null) return;
        // ActivityThread re-syncs Locale.setDefault()/LocaleList from the config during
        // launch/config-change handling, undoing apply(). Re-assert on every transaction —
        // this runs before ActivityThread consumes it, so the next render sees the profile
        // locale no matter how many times the framework reverted it.
        assertDefaultLocale();
        ensureWindowSessionGuard(); // cheap no-op unless the framework reset the session
        // Last line of defense: WindowManagerService pushes the window's real-locale
        // configuration straight into ViewRootImpl/ResourcesManager, outside every hookable
        // Java entry point. Forcing each live Resources object to re-resolve with the profile
        // locale (public deprecated API, still functional on 12) repairs the damage per
        // transaction — by the next draw after any such push the app is back on en_US.
        reapplyToLiveResources();
        try {
            List<?> items = BRClientTransaction.get(clientTransaction).mActivityCallbacks();
            if (items != null) {
                for (Object item : items) spoofConfigFields(item);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void assertDefaultLocale() {
        try {
            if (sLocale.equals(Locale.getDefault())) return;
            Log.w(TAG, "default locale reverted to " + Locale.getDefault()
                    + ", re-asserting " + sLocale);
            Locale.setDefault(sLocale);
            LocaleList.setDefault(new LocaleList(sLocale));
        } catch (Throwable ignored) {
        }
    }

    /** Rewrites every Configuration field of an arbitrary holder (e.g. ActivityClientRecord). */
    public static void spoofObject(Object obj) {
        if (sLocale == null) return;
        spoofConfigFields(obj);
    }

    /** Spoofs a raw Configuration object handed in from the message layer (CONFIGURATION_CHANGED). */
    public static void spoofConfigObject(Object configObj) {
        if (sLocale == null) return;
        spoof(configObj);
    }

    /**
     * Forces the system Resources, the Application's and every live Activity's own Resources to
     * re-resolve for the profile locale. WindowManagerService pushes the window's real-locale configuration into
     * ViewRootImpl/ResourcesManager outside every hookable entry point, re-stamping live
     * Resources with tr even after everything upstream is spoofed; Resources.updateConfiguration
     * (deprecated but public, still functional on 12) is the only re-resolution entry point that
     * works without a Java method-hook library, so the fix runs per transaction as a repair path.
     */
    @SuppressWarnings("deprecation")
    public static void reapplyToLiveResources() {
        if (sLocale == null) return;
        try {
            Object mainThread = BlackBoxCore.mainThread();
            // The static system Resources: native-heavy SDKs (Meta/Bloks read the "device
            // language" from here) consult Resources.getSystem() instead of any app context.
            forceResources(android.content.res.Resources.getSystem());
            android.app.Application app = top.niunaijun.blackbox.app.BActivityThread.getApplication();
            if (app != null) {
                forceResources(app.getResources());
            }
            Object activities = readField(mainThread, "mActivities");
            if (activities instanceof ArrayMap) {
                for (Object record : new ArrayList<>(((ArrayMap<?, ?>) activities).values())) {
                    if (record == null) continue;
                    Object activity;
                    try {
                        activity = readField(record, "activity");
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (activity instanceof android.app.Activity) {
                        forceResources(((android.app.Activity) activity).getResources());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static void forceResources(android.content.res.Resources res) {
        if (res == null) return;
        try {
            Configuration config = res.getConfiguration();
            if (config.getLocales().size() > 0 && sLocale.equals(config.getLocales().get(0))
                    && (sMcc < 0 || config.mcc == sMcc) && (sMnc < 0 || config.mnc == sMnc)) {
                return; // already fully resolving for the profile (incl. operator codes)
            }
            Configuration fixed = new Configuration(config);
            fixed.setLocale(sLocale);
            if (sMcc >= 0) fixed.mcc = sMcc;
            if (sMnc >= 0) fixed.mnc = sMnc;
            res.updateConfiguration(fixed, res.getDisplayMetrics());
            Log.i(TAG, "live Resources re-resolved to " + sLocale);
        } catch (Throwable ignored) {
        }
    }

    /** Walks the class hierarchy and mutates every non-null Configuration-typed field. */
    private static void spoofConfigFields(Object obj) {
        if (obj == null) return;
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() != Configuration.class) continue;
                try {
                    f.setAccessible(true);
                    spoof(f.get(obj));
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Spoofs both Configurations inside an android.content.res.MergedConfiguration (if any). */
    private static void spoofMerged(Object obj) {
        if (obj == null || !obj.getClass().getName().equals("android.content.res.MergedConfiguration")) {
            return;
        }
        try {
            spoof(obj.getClass().getMethod("getGlobalConfiguration").invoke(obj));
            spoof(obj.getClass().getMethod("getOverrideConfiguration").invoke(obj));
        } catch (Throwable ignored) {
        }
    }

    /** TEMP DEBUG: print every in-process locale-visible source. */
    @SuppressWarnings("deprecation")
    private static void dumpLocaleSnapshot() {
        logProbe("default=" + Locale.getDefault());
        logProbe("localeList=" + LocaleList.getDefault());
        logProbe("adjusted=" + LocaleList.getAdjustedDefault());
        try {
            logProbe("systemRes=" + android.content.res.Resources.getSystem()
                    .getConfiguration().getLocales());
        } catch (Throwable t) { logProbe("systemRes=<" + t + ">"); }
        try {
            android.app.Application app = top.niunaijun.blackbox.app.BActivityThread.getApplication();
            if (app != null) {
                Configuration c = app.getResources().getConfiguration();
                logProbe("appRes=" + c.getLocales() + " mcc/mnc=" + c.mcc + "/" + c.mnc);
            } else logProbe("appRes=<none>");
        } catch (Throwable t) { logProbe("appRes=<" + t + ">"); }
        try {
            Object mainThread = BlackBoxCore.mainThread();
            Object activities = readField(mainThread, "mActivities");
            if (activities instanceof ArrayMap) {
                for (Object record : ((ArrayMap<?, ?>) activities).values()) {
                    if (record == null) continue;
                    Object activity = null;
                    try { activity = readField(record, "activity"); } catch (Throwable ignored) {}
                    if (activity instanceof android.app.Activity) {
                        Configuration c = ((android.app.Activity) activity).getResources().getConfiguration();
                        logProbe("actRes=" + c.getLocales() + " mcc/mnc=" + c.mcc + "/" + c.mnc);
                    }
                }
            }
            Object mc = readField(mainThread, "mConfiguration");
            if (mc instanceof Configuration) {
                Configuration c = (Configuration) mc;
                logProbe("mConfig=" + c.getLocales() + " mcc/mnc=" + c.mcc + "/" + c.mnc);
            }
        } catch (Throwable t) { logProbe("activities=<" + t + ">"); }
        logProbe("userProps=" + System.getProperty("user.language") + "/"
                + System.getProperty("user.region") + "/" + System.getProperty("user.country"));
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = sp.getMethod("get", String.class);
            logProbe("nativeProps persist.sys.locale=" + get.invoke(null, "persist.sys.locale")
                    + " ro.product.locale=" + get.invoke(null, "ro.product.locale")
                    + " gsm.operator.numeric=" + get.invoke(null, "gsm.operator.numeric"));
        } catch (Throwable t) { logProbe("nativeProps=<" + t + ">"); }
    }

    private static void logProbe(String what) {
        Log.i(TAG, "PROBE " + what);
    }

    private static void spoofField(Object owner, String name) {
        try {
            spoof(readField(owner, name));
        } catch (Throwable ignored) {
        }
    }

    private static Object readField(Object owner, String name) throws ReflectiveOperationException {
        for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(owner);
            } catch (NoSuchFieldException e) {
                // keep walking up
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void spoof(Object configObj) {
        if (!(configObj instanceof Configuration)) return;
        Configuration config = (Configuration) configObj;
        config.setLocale(sLocale);
        // Look like the device default, not a per-app locale override.
        // (userSetLocale is a public runtime field, hidden from the compile SDK.)
        try {
            Configuration.class.getField("userSetLocale").setBoolean(config, false);
        } catch (Throwable ignored) {
        }
        if (sMcc >= 0) config.mcc = sMcc;
        if (sMnc >= 0) config.mnc = sMnc;
    }
}
