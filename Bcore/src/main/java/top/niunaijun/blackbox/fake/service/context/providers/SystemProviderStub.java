package top.niunaijun.blackbox.fake.service.context.providers;

import android.os.Bundle;
import android.os.IInterface;
import android.util.Log;

import java.lang.reflect.Method;

import black.android.content.BRAttributionSource;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.fake.spoof.DeviceTemplate;
import top.niunaijun.blackbox.fake.spoof.SpoofStore;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

public class SystemProviderStub extends ClassInvocationStub implements BContentProvider {
  private static final String TAG = "SpoofSettings";
  private IInterface mBase;

  @Override
  public IInterface wrapper(IInterface contentProviderProxy, String appPkg) {
    mBase = contentProviderProxy;
    injectHook();
    return (IInterface) getProxyInvocation();
  }

  @Override
  protected Object getWho() {
    return mBase;
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {

  }

  @Override
  protected void onBindMethod() {

  }

  @Override
  public boolean isBadEnv() {
    return false;
  }

  @Override
  public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
    if ("asBinder".equals(method.getName())) {
      return method.invoke(mBase, args);
    }

    String methodName = method.getName();

    if ("call".equals(methodName)) {

      if (args != null) {
        Class<?> attributionSourceClass = BRAttributionSource.getRealClass();
        for (int i = 0; i < args.length; i++) {
          Object arg = args[i];

          if (arg != null && attributionSourceClass != null &&
              arg.getClass().getName().equals(attributionSourceClass.getName())) {
            ContextCompat.fixAttributionSourceState(arg, BlackBoxCore.getHostUid());
          }
        }
      }
      return spoofSettingsResult(args, method.invoke(mBase, args));
    }
    if (args != null && args.length > 0) {
      Object arg = args[0];
      if (arg instanceof String) {
        String authority = (String) arg;

        if (!isSystemProviderAuthority(authority)) {
          args[0] = BlackBoxCore.getHostPkg();
        }
      } else if (arg != null) {
        Class<?> attrSourceClass = BRAttributionSource.getRealClass();

        if (attrSourceClass != null && arg.getClass().getName().equals(attrSourceClass.getName())) {
          ContextCompat.fixAttributionSourceState(arg, BlackBoxCore.getHostUid());
        }
      }
    }
    return method.invoke(mBase, args);
  }

  /** Replaces identifying Settings values with the ones of the current profile. */
  private static Object spoofSettingsResult(Object[] args, Object result) {
    try {
      if (args == null)
        return result;
      int userId = BActivityThread.getUserId();
      if (userId < 0)
        return result; // not a virtual profile (host process)
      for (int i = 0; i < args.length - 1; i++) {
        if (!(args[i] instanceof String) || !(args[i + 1] instanceof String))
          continue;
        String command = (String) args[i];
        String key = (String) args[i + 1];
        String value = spoofedSettingValue(command, key, userId);
        if (value != null) {
          Bundle bundle = result instanceof Bundle ? (Bundle) result : new Bundle();
          bundle.putString("value", value);
          Log.i(TAG, command + " " + key + " overridden for profile " + userId);
          return bundle;
        }
      }
    } catch (Throwable t) {
      Log.w(TAG, "failed to override a setting", t);
    }
    return result;
  }

  /** Returns the value to hand to the app, or null to keep the real one. */
  private static String spoofedSettingValue(String command, String key, int userId) {
    if ("GET_secure".equals(command) && "android_id".equals(key)) {
      return SpoofStore.get(userId).androidId;
    }
    DeviceTemplate t = SpoofStore.get(userId).template();
    if (t == null)
      return null;
    // The device name holds the real phone name, so it must follow the device template.
    if ("GET_global".equals(command) && "device_name".equals(key)) {
      return t.model;
    }
    if ("GET_secure".equals(command) && "bluetooth_name".equals(key)) {
      return t.model;
    }
    return null;
  }

  private boolean isSystemProviderAuthority(String authority) {
    if (authority == null)
      return false;

    return authority.equals("settings") ||
        authority.equals("media") ||
        authority.equals("downloads") ||
        authority.equals("contacts") ||
        authority.equals("call_log") ||
        authority.equals("telephony") ||
        authority.equals("calendar") ||
        authority.equals("browser") ||
        authority.equals("user_dictionary") ||
        authority.equals("applications") ||
        authority.startsWith("com.android.") ||
        authority.startsWith("android.");
  }
}
