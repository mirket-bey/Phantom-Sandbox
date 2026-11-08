package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import black.android.os.BRServiceManager;
import black.com.android.internal.telephony.BRITelephonyStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.entity.location.BCell;
import top.niunaijun.blackbox.fake.frameworks.BLocationManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.Md5Utils;
import top.niunaijun.blackbox.fake.spoof.SpoofConfig;
import top.niunaijun.blackbox.fake.spoof.SpoofStore;

public class ITelephonyManagerProxy extends BinderInvocationStub {
  public static final String TAG = "ITelephonyManagerProxy";

  public ITelephonyManagerProxy() {
    super(BRServiceManager.get().getService(Context.TELEPHONY_SERVICE));
  }

  @Override
  protected Object getWho() {
    IBinder telephony = BRServiceManager.get().getService(Context.TELEPHONY_SERVICE);
    return BRITelephonyStub.get().asInterface(telephony);
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {
    replaceSystemService(Context.TELEPHONY_SERVICE);
  }

  @Override
  public boolean isBadEnv() {
    return false;
  }

  @ProxyMethod("getDeviceId")
  public static class GetDeviceId extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      return SpoofStore.get(BActivityThread.getUserId()).imei;
    }
  }

  @ProxyMethod("getImeiForSlot")
  public static class getImeiForSlot extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      int slot = (args != null && args.length > 0 && args[0] instanceof Integer) ? (Integer) args[0] : 0;
      SpoofConfig cfg = SpoofStore.get(BActivityThread.getUserId());
      return slot == 1 ? cfg.imei2 : cfg.imei;
    }
  }

  @ProxyMethod("getMeidForSlot")
  public static class GetMeidForSlot extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      return SpoofStore.get(BActivityThread.getUserId()).meid;
    }
  }

  @ProxyMethod("isUserDataEnabled")
  public static class IsUserDataEnabled extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      return true;
    }
  }

  @ProxyMethod("getLine1NumberForDisplay")
  public static class getLine1NumberForDisplay extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      return null;
    }
  }

  @ProxyMethod("getSubscriberId")
  public static class GetSubscriberId extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      String imsi = top.niunaijun.blackbox.fake.spoof.SpoofStore.get(BActivityThread.getUserId()).imsi(); return imsi != null ? imsi : method.invoke(who, args);
    }
  }

  @ProxyMethod("getDeviceIdWithFeature")
  public static class GetDeviceIdWithFeature extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      return SpoofStore.get(BActivityThread.getUserId()).imei;
    }
  }

  @ProxyMethod("getCellLocation")
  public static class GetCellLocation extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      Log.d(TAG, "getCellLocation");
      if (BLocationManager.isFakeLocationEnable()) {
        BCell cell = BLocationManager.get().getCell(BActivityThread.getUserId(), BActivityThread.getAppPackageName());
        if (cell != null) {

          return null;
        }
      }
      return method.invoke(who, args);
    }
  }

  @ProxyMethod("getAllCellInfo")
  public static class GetAllCellInfo extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      if (BLocationManager.isFakeLocationEnable()) {
        List<BCell> cell = BLocationManager.get().getAllCell(BActivityThread.getUserId(),
            BActivityThread.getAppPackageName());

        return cell;
      }
      try {
        return method.invoke(who, args);
      } catch (Throwable e) {
        return null;
      }
    }
  }

  @ProxyMethod("getNetworkCountryIsoForPhone")
  public static class GetNetworkCountryIsoForPhone extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      top.niunaijun.blackbox.fake.spoof.CountryCatalog.Country c =
          top.niunaijun.blackbox.fake.spoof.SpoofStore.get(BActivityThread.getUserId()).country();
      return c != null ? c.id : method.invoke(who, args);
    }
  }

  @ProxyMethod("getNetworkOperator")
  public static class GetNetworkOperator extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      Log.d(TAG, "getNetworkOperator");
      return method.invoke(who, args);
    }
  }

  @ProxyMethod("getNetworkTypeForSubscriber")
  public static class GetNetworkTypeForSubscriber extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      try {
        return method.invoke(who, args);
      } catch (Throwable e) {
        return 0;
      }
    }
  }

  @ProxyMethod("getNeighboringCellInfo")
  public static class GetNeighboringCellInfo extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      Log.d(TAG, "getNeighboringCellInfo");
      if (BLocationManager.isFakeLocationEnable()) {
        List<BCell> cell = BLocationManager.get().getNeighboringCell(BActivityThread.getUserId(),
            BActivityThread.getAppPackageName());

        return null;
      }
      return method.invoke(who, args);
    }
  }
}
