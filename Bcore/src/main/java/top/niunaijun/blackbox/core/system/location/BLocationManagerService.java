package top.niunaijun.blackbox.core.system.location;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.AtomicFile;
import android.util.SparseArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import black.android.location.BRILocationListener;
import black.android.location.BRILocationListenerStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.entity.location.BCell;
import top.niunaijun.blackbox.entity.location.BLocation;
import top.niunaijun.blackbox.entity.location.BLocationConfig;
import top.niunaijun.blackbox.fake.frameworks.BLocationManager;
import top.niunaijun.blackbox.utils.CloseUtils;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;


public class BLocationManagerService extends IBLocationManagerService.Stub implements ISystemService {
    public static final String TAG = "BLocationManagerService";

    private static final BLocationManagerService sService = new BLocationManagerService();
    private final SparseArray<HashMap<String, BLocationConfig>> mLocationConfigs = new SparseArray<>();
    private final BLocationConfig mGlobalConfig = new BLocationConfig();
    private final Map<IBinder, LocationRecord> mLocationListeners = new HashMap<>();
    private final Executor mThreadPool = Executors.newCachedThreadPool();

    public static BLocationManagerService get() {
        return sService;
    }

    private BLocationConfig getOrCreateConfig(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            HashMap<String, BLocationConfig> pkgs = mLocationConfigs.get(userId);
            if (pkgs == null) {
                pkgs = new HashMap<>();
                mLocationConfigs.put(userId, pkgs);
            }
            BLocationConfig config = pkgs.get(pkg);
            if (config == null) {
                config = new BLocationConfig();
                config.pattern = BLocationManager.DEFAULT_MODE;
                pkgs.put(pkg, config);
            }
            return config;
        }
    }

    public int getPattern(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, pkg);
            return config.pattern;
        }
    }

    @Override
    public void setPattern(int userId, String pkg, int pattern) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).pattern = pattern;
            save();
        }
    }

    @Override
    public void setCell(int userId, String pkg, BCell cell) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).cell = cell;
            save();
        }
    }

    @Override
    public void setAllCell(int userId, String pkg, List<BCell> cells) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).allCell = cells;
            save();
        }
    }

    @Override
    public void setNeighboringCell(int userId, String pkg, List<BCell> cells) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).allCell = cells;
            save();
        }
    }

    @Override
    public List<BCell> getNeighboringCell(int userId, String pkg) {
        synchronized (mLocationConfigs) {
            return getOrCreateConfig(userId, pkg).allCell;
        }
    }

    @Override
    public void setGlobalCell(BCell cell) {
        synchronized (mGlobalConfig) {
            mGlobalConfig.cell = cell;
            save();
        }
    }

    @Override
    public void setGlobalAllCell(List<BCell> cells) {
        synchronized (mGlobalConfig) {
            mGlobalConfig.allCell = cells;
            save();
        }
    }

    @Override
    public void setGlobalNeighboringCell(List<BCell> cells) {
        synchronized (mGlobalConfig) {
            mGlobalConfig.neighboringCellInfo = cells;
            save();
        }
    }

    @Override
    public List<BCell> getGlobalNeighboringCell() {
        synchronized (mGlobalConfig) {
            return mGlobalConfig.neighboringCellInfo;
        }
    }

    @Override
    public BCell getCell(int userId, String pkg) {
        BLocationConfig config = getOrCreateConfig(userId, pkg);
        switch (config.pattern) {
            case BLocationManager.OWN_MODE:
                return config.cell;
            case BLocationManager.GLOBAL_MODE:
                return mGlobalConfig.cell;
            case BLocationManager.CLOSE_MODE:
            default:
                return null;
        }
    }

    @Override
    public List<BCell> getAllCell(int userId, String pkg) {
        BLocationConfig config = getOrCreateConfig(userId, pkg);
        switch (config.pattern) {
            case BLocationManager.OWN_MODE:
                return config.allCell;
            case BLocationManager.GLOBAL_MODE:
                return mGlobalConfig.allCell;
            case BLocationManager.CLOSE_MODE:
            default:
                return null;
        }
    }

    @Override
    public void setLocation(int userId, String pkg, BLocation location) {
        synchronized (mLocationConfigs) {
            getOrCreateConfig(userId, pkg).location = location;
            save();
        }
    }

    @Override
    public BLocation getLocation(int userId, String pkg) {
        BLocationConfig config = getOrCreateConfig(userId, pkg);
        switch (config.pattern) {
            case BLocationManager.OWN_MODE:
                return config.location;
            case BLocationManager.GLOBAL_MODE:
                return mGlobalConfig.location;
            case BLocationManager.DEFAULT_MODE:
                return defaultLocation(userId);
            case BLocationManager.CLOSE_MODE:
            default:
                return null;
        }
    }

    @Override
    public void setGlobalLocation(BLocation location) {
        synchronized (mGlobalConfig) {
            mGlobalConfig.location = location;
            save();
        }
    }

    @Override
    public BLocation getGlobalLocation() {
        synchronized (mGlobalConfig) {
            return mGlobalConfig.location;
        }
    }

    @Override
    public void requestLocationUpdates(IBinder listener, String packageName, int userId) throws RemoteException {
        if (listener == null || !listener.pingBinder()) {
            return;
        }
        if (mLocationListeners.containsKey(listener))
            return;
        listener.linkToDeath(new DeathRecipient() {
            @Override
            public void binderDied() {
                listener.unlinkToDeath(this, 0);
                mLocationListeners.remove(listener);
            }
        }, 0);
        LocationRecord record = new LocationRecord(packageName, userId);
        mLocationListeners.put(listener, record);
        addTask(listener);
    }

    @Override
    public void removeUpdates(IBinder listener) throws RemoteException {
        if (listener == null || !listener.pingBinder()) {
            return;
        }
        mLocationListeners.remove(listener);
    }

    private void addTask(IBinder locationListener) {
        mThreadPool.execute(() -> {
            BLocation lastLocation = null;
            long l = System.currentTimeMillis();
            while (locationListener.pingBinder()) {
                IInterface iInterface = BRILocationListenerStub.get().asInterface(locationListener);
                LocationRecord locationRecord = mLocationListeners.get(locationListener);
                if (locationRecord == null)
                    break; // updates were removed, the task is finished
                BLocation location = getLocation(locationRecord.userId, locationRecord.packageName);
                if (location == null) {
                    sleepQuietly(1000);
                    continue;
                }
                if ((System.currentTimeMillis() - l) < 1000) { // one fix per second, like a real GPS
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ignored) {
                    }
                    continue;
                }
                lastLocation = location;
                l = System.currentTimeMillis();
                BlackBoxCore.get().getHandler().post(() -> deliverLocation(iInterface, location.convert2SystemLocation()));
            }
        });
    }

    private static boolean sSignatureLogged;

    /** Calls onLocationChanged(Location) or onLocationChanged(List, IRemoteCallback), depending on the Android version. */
    private static void deliverLocation(IInterface listener, android.location.Location location) {
        try {
            Class<?> iface = Class.forName("android.location.ILocationListener");
            for (java.lang.reflect.Method m : iface.getMethods()) {
                if (!"onLocationChanged".equals(m.getName()))
                    continue;
                Class<?>[] p = m.getParameterTypes();
                m.setAccessible(true);
                if (p.length == 1 && p[0] == android.location.Location.class) {
                    logSignature("onLocationChanged(Location)");
                    m.invoke(listener, location);
                    return;
                }
                if (p.length == 2 && java.util.List.class.isAssignableFrom(p[0])) {
                    logSignature("onLocationChanged(List, IRemoteCallback)");
                    m.invoke(listener, java.util.Collections.singletonList(location), null);
                    return;
                }
            }
            android.util.Log.w("SpoofLocation", "No known onLocationChanged signature found");
        } catch (Throwable t) {
            logDeliveryFailure(t);
        }
    }

    private static long sLastFailureLog;

    /** A dead listener can fail many times in a row, so the log is limited to one entry every 10 seconds. */
    private static void logDeliveryFailure(Throwable t) {
        long now = System.currentTimeMillis();
        if (now - sLastFailureLog > 10000) {
            sLastFailureLog = now;
            android.util.Log.w("SpoofLocation", "Could not deliver the location", t);
        }
    }

    private static void logSignature(String signature) {
        if (!sSignatureLogged) {
            sSignatureLogged = true;
            android.util.Log.i("SpoofLocation", "Delivering locations with " + signature);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
        }
    }

    private static final java.util.Set<Integer> sLoggedDefault = new java.util.HashSet<>();

    /**
     * Pkg key carrying an explicitly picked DEFAULT fake spot — per profile
     * (userId >= 0) or system-wide (userId == -1, the UI's Default settings
     * screen). A real package can never be named this and apps only ever query
     * their own name, so the value rides the existing per-(userId,pkg) config
     * map: no new serialization format, no migration.
     */
    public static final String DEFAULT_PKG = "__default__";

    /** userId -1 slot: the system-wide default every profile falls back to. */
    private static final int SYSTEM_DEFAULT_USER = -1;

    @Override
    public void setDefaultLocation(int userId, BLocation location) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, DEFAULT_PKG);
            if (location == null) {
                // "no explicit default" — CLOSE on this pseudo-pkg just means
                // empty; it is never read as an app pattern.
                config.pattern = BLocationManager.CLOSE_MODE;
                config.location = null;
            } else {
                config.pattern = BLocationManager.OWN_MODE;
                config.location = location;
            }
            save();
        }
    }

    @Override
    public BLocation getDefaultLocation(int userId) {
        synchronized (mLocationConfigs) {
            BLocationConfig config = getOrCreateConfig(userId, DEFAULT_PKG);
            return config.pattern == BLocationManager.OWN_MODE ? config.location : null;
        }
    }

    /**
     * Position a DEFAULT_MODE app receives: the profile's own picked default
     * spot, else a point inside the profile's region, else the system-wide
     * default; null keeps the real location.
     */
    private static BLocation defaultLocation(int userId) {
        BLocation pinned = get().getDefaultLocation(userId);
        if (pinned != null)
            return pinned;
        double[] p = top.niunaijun.blackbox.fake.spoof.RegionLocation.forProfile(
                top.niunaijun.blackbox.fake.spoof.SpoofStore.get(userId));
        if (p != null) {
            synchronized (sLoggedDefault) {
                if (sLoggedDefault.add(userId)) {
                    android.util.Log.i("SpoofLocation", "Default location of userId=" + userId + ": " + p[0] + ", " + p[1]);
                }
            }
            return new BLocation(p[0], p[1]);
        }
        if (userId == SYSTEM_DEFAULT_USER)
            return null;
        return get().getDefaultLocation(SYSTEM_DEFAULT_USER);
    }

    public void save() {
        synchronized (mGlobalConfig) {
            synchronized (mLocationConfigs) {
                Parcel parcel = Parcel.obtain();
                AtomicFile atomicFile = new AtomicFile(BEnvironment.getFakeLocationConf());
                FileOutputStream fileOutputStream = null;
                try {
                    mGlobalConfig.writeToParcel(parcel, 0);

                    parcel.writeInt(mLocationConfigs.size());
                    for (int i = 0; i < mLocationConfigs.size(); i++) {
                        int tmpUserId = mLocationConfigs.keyAt(i);
                        HashMap<String, BLocationConfig> configArrayMap = mLocationConfigs.valueAt(i);
                        parcel.writeInt(tmpUserId);
                        parcel.writeMap(configArrayMap);
                    }
                    parcel.setDataPosition(0);
                    fileOutputStream = atomicFile.startWrite();
                    FileUtils.writeParcelToOutput(parcel, fileOutputStream);
                    atomicFile.finishWrite(fileOutputStream);
                } catch (Throwable e) {
                    e.printStackTrace();
                    atomicFile.failWrite(fileOutputStream);
                } finally {
                    parcel.recycle();
                    CloseUtils.close(fileOutputStream);
                }
            }
        }
    }

    public void loadConfig() {
        Parcel parcel = Parcel.obtain();
        InputStream is = null;
        try {
            File fakeLocationConf = BEnvironment.getFakeLocationConf();
            if (!fakeLocationConf.exists()) {
                return;
            }
            is = new FileInputStream(BEnvironment.getFakeLocationConf());
            byte[] bytes = FileUtils.toByteArray(is);
            parcel.unmarshall(bytes, 0, bytes.length);
            parcel.setDataPosition(0);

            synchronized (mGlobalConfig) {
                mGlobalConfig.refresh(parcel);
            }

            synchronized (mLocationConfigs) {
                mLocationConfigs.clear();
                int size = parcel.readInt();
                for (int i = 0; i < size; i++) {
                    int userId = parcel.readInt();
                    HashMap<String, BLocationConfig> configArrayMap = parcel.readHashMap(BLocationConfig.class.getClassLoader());
                    mLocationConfigs.put(userId, configArrayMap);
                    Slog.d(TAG, "load userId: " + userId + ", config: " + configArrayMap);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            Slog.d(TAG, "bad config");
            FileUtils.deleteDir(BEnvironment.getFakeLocationConf());
        } finally {
            parcel.recycle();
            CloseUtils.close(is);
        }
    }

    @Override
    public void systemReady() {
        loadConfig();
        for (IBinder iBinder : mLocationListeners.keySet()) {
            addTask(iBinder);
        }
    }
}
