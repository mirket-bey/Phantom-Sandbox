package top.niunaijun.blackbox.fake.service;

import android.content.Context;

import black.android.app.role.BRIRoleManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;

/**
 * Proxy for the Android 10+ RoleManager service ({@code Context.ROLE_SERVICE} = "role").
 *
 * Why: apps increasingly answer "am I the default X?" via {@code RoleManager.isRoleHeld(role)}
 * (Fenix/Firefox does exactly this for {@code android.app.role.BROWSER} during onboarding). That
 * call goes to the real system RoleManagerService, which validates that the queried package
 * belongs to the calling UID. A virtual app's UID is the host's, but the package it reports is its
 * own (e.g. org.mozilla.firefox), which the real system has never associated with the host UID —
 * so the service throws {@code SecurityException: Package org.mozilla.firefox does not belong to
 * <hostUid>} and the app crashes.
 *
 * A sandboxed app is never the system's real role holder, so the correct answer to "is this virtual
 * app holding role <X>?" is always false. We short-circuit the role-held queries to false and let
 * everything else fall through to the real service.
 */
public class IRoleManagerProxy extends BinderInvocationStub {

    public IRoleManagerProxy() {
        super(BRServiceManager.get().getService(Context.ROLE_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIRoleManagerStub.get().asInterface(BRServiceManager.get().getService(Context.ROLE_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.ROLE_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        // RoleManager.isRoleHeld(String) transacts as isRoleHeldAsUser on API 30+, as isRoleHeld on
        // API 29; hook both spellings. A virtual app never holds a real system role → false.
        addMethodHook(new ValueMethodProxy("isRoleHeld", false));
        addMethodHook(new ValueMethodProxy("isRoleHeldAsUser", false));
    }
}
