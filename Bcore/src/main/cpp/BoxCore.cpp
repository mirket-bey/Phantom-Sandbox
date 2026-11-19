



#include "BoxCore.h"
#include "Log.h"
#include "IO.h"
#include <jni.h>
#include <locale.h>
#include <stdlib.h>
#include <time.h>
#include <JniHook/JniHook.h>
#include <Hook/VMClassLoaderHook.h>
#include <Hook/UnixFileSystemHook.h>
#include <Hook/FileSystemHook.h>
#include <Hook/BinderHook.h>
#include <Hook/DexFileHook.h>
#include <Hook/NetBridge.h>
#include <Hook/RuntimeHook.h>
#include "Utils/HexDump.h"
#include "hidden_api.h"

struct {
    JavaVM *vm;
    jclass NativeCoreClass;
    jmethodID getCallingUidId;
    jmethodID redirectPathString;
    jmethodID redirectPathFile;
    jmethodID loadEmptyDex;
    jmethodID loadEmptyDexL;
    int api_level;
} VMEnv;


JNIEnv *getEnv() {
    JNIEnv *env;
    VMEnv.vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    return env;
}

JNIEnv *ensureEnvCreated() {
    JNIEnv *env = getEnv();
    if (env == NULL) {
        VMEnv.vm->AttachCurrentThread(&env, NULL);
    }
    return env;
}

int BoxCore::getCallingUid(JNIEnv *env, int orig) {
    env = ensureEnvCreated();
    return env->CallStaticIntMethod(VMEnv.NativeCoreClass, VMEnv.getCallingUidId, orig);
}

jstring BoxCore::redirectPathString(JNIEnv *env, jstring path) {
    env = ensureEnvCreated();
    return (jstring) env->CallStaticObjectMethod(VMEnv.NativeCoreClass, VMEnv.redirectPathString, path);
}

jobject BoxCore::redirectPathFile(JNIEnv *env, jobject path) {
    env = ensureEnvCreated();
    return env->CallStaticObjectMethod(VMEnv.NativeCoreClass, VMEnv.redirectPathFile, path);
}

jlongArray BoxCore::loadEmptyDex(JNIEnv *env) {
    env = ensureEnvCreated();
    return (jlongArray) env->CallStaticObjectMethod(VMEnv.NativeCoreClass, VMEnv.loadEmptyDex);
}

int BoxCore::getApiLevel() {
    return VMEnv.api_level;
}

JavaVM *BoxCore::getJavaVM() {
    return VMEnv.vm;
}

void nativeHook(JNIEnv *env) {
    BaseHook::init(env);
    UnixFileSystemHook::init(env);
    FileSystemHook::init();
    VMClassLoaderHook::init(env);

    BinderHook::init(env);
    DexFileHook::init(env);
}

void hideXposed(JNIEnv *env, jclass clazz) {
    ALOGD("set hideXposed");
    VMClassLoaderHook::hideXposed();
}

void init(JNIEnv *env, jobject clazz, jint api_level) {
    ALOGD("NativeCore init.");
    VMEnv.api_level = api_level;
    VMEnv.NativeCoreClass = (jclass) env->NewGlobalRef(env->FindClass(VMCORE_CLASS));
    VMEnv.getCallingUidId = env->GetStaticMethodID(VMEnv.NativeCoreClass, "getCallingUid", "(I)I");
    VMEnv.redirectPathString = env->GetStaticMethodID(VMEnv.NativeCoreClass, "redirectPath",
                                                      "(Ljava/lang/String;)Ljava/lang/String;");
    VMEnv.redirectPathFile = env->GetStaticMethodID(VMEnv.NativeCoreClass, "redirectPath",
                                                    "(Ljava/io/File;)Ljava/io/File;");
    VMEnv.loadEmptyDex = env->GetStaticMethodID(VMEnv.NativeCoreClass, "loadEmptyDex",
                                                "()[J");

    JniHook::InitJniHook(env, api_level);
}

void addIORule(JNIEnv *env, jclass clazz, jstring target_path,
               jstring relocate_path) {
    ALOGD("set addIORule");
    IO::addRule(env->GetStringUTFChars(target_path, JNI_FALSE),
                env->GetStringUTFChars(relocate_path, JNI_FALSE));
}

void enableIO(JNIEnv *env, jclass clazz) {
    ALOGD("set enableIO");
    IO::init(env);
    nativeHook(env);
}

void enableNetBridge(JNIEnv *env, jclass clazz, jstring path) {
    ALOGD("set enableNetBridge");
    if (path == nullptr) return;
    const char *chars = env->GetStringUTFChars(path, JNI_FALSE);
    NetBridge::init(chars);
    env->ReleaseStringUTFChars(path, chars);
}

bool disableHiddenApi(JNIEnv *env, jclass clazz) {
    ALOGD("set disableHiddenApi");
    if(!disable_hidden_api(env)){
        ALOGD("set disableHiddenApi Fail!!!");
        return false;
    }
    return true;
}

bool disableResourceLoading(JNIEnv *env, jclass clazz) {
    ALOGD("set disableResourceLoading");
    if(!disable_resource_loading()){
        ALOGD("set disableResourceLoading Fail!!!");
        return false;
    }
    return true;
}

extern "C" void spoof_set_props(const char **kv, int pairs);

// GuardHook (Hook/GuardHook.cpp) — VPN socket protection for the Tor daemon process.
void GuardHook_setBinder(JNIEnv *env, jobject binder);
void GuardHook_install(JNIEnv *env);

void setGuardBinder(JNIEnv *env, jclass clazz, jobject binder) {
    GuardHook_setBinder(env, binder);
}

void enableTorGuard(JNIEnv *env, jclass clazz) {
    GuardHook_install(env);
}

void setBuildProps(JNIEnv *env, jclass clazz, jobjectArray array) {
    if (array == nullptr) return;
    jsize len = env->GetArrayLength(array);
    int pairs = len / 2;
    if (pairs <= 0) return;
    int n = pairs * 2;
    const char **kv = new const char *[n];
    jstring *refs = new jstring[n];
    for (int i = 0; i < n; ++i) {
        refs[i] = (jstring) env->GetObjectArrayElement(array, i);
        kv[i] = refs[i] != nullptr ? env->GetStringUTFChars(refs[i], nullptr) : nullptr;
    }
    spoof_set_props(kv, pairs);
    for (int i = 0; i < n; ++i) {
        if (kv[i] != nullptr) env->ReleaseStringUTFChars(refs[i], kv[i]);
        if (refs[i] != nullptr) env->DeleteLocalRef(refs[i]);
    }
    delete[] kv;
    delete[] refs;
}

// libc locale for the virtual-app process. Meta-style native intl code reads the C locale
// (setlocale(LC_ALL, NULL) / getenv LC_ALL) instead of any Java locale API; zygote inherited
// the real device locale, so re-set it per profile. NOTE: Bionic ships locale data for
// "C", "C.UTF-8" and "en_US.UTF-8" only — any non-en_US target silently falls back to
// en_US.UTF-8 (better than leaking the real locale); TODO: per-language native locale data.
void setProcLocale(JNIEnv *env, jclass clazz, jstring tag) {
    if (tag == nullptr) return;
    const char *loc = env->GetStringUTFChars(tag, nullptr);
    const char *applied = setlocale(LC_ALL, loc);
    if (applied == nullptr) {
        applied = setlocale(LC_ALL, "en_US.UTF-8");
    }
    if (applied != nullptr) setenv("LC_ALL", applied, 1);
    env->ReleaseStringUTFChars(tag, loc);
    tzset();
}

static JNINativeMethod gMethods[] = {
        {"disableHiddenApi", "()Z",                               (void *) disableHiddenApi},
        {"disableResourceLoading", "()Z",                         (void *) disableResourceLoading},
        {"hideXposed", "()V",                                     (void *) hideXposed},
        {"setBuildProps", "([Ljava/lang/String;)V",               (void *) setBuildProps},
        {"addIORule",  "(Ljava/lang/String;Ljava/lang/String;)V", (void *) addIORule},
        {"enableIO",   "()V",                                     (void *) enableIO},
        {"enableNetBridge","(Ljava/lang/String;)V",               (void *) enableNetBridge},
        {"setProcLocale","(Ljava/lang/String;)V",                 (void *) setProcLocale},
        {"setGuardBinder","(Ljava/lang/Object;)V",                (void *) setGuardBinder},
        {"enableTorGuard","()V",                                  (void *) enableTorGuard},
        {"init",       "(I)V",                                    (void *) init},
};

int registerNativeMethods(JNIEnv *env, const char *className,
                          JNINativeMethod *gMethods, int numMethods) {
    jclass clazz;
    clazz = env->FindClass(className);
    if (clazz == nullptr) {
        return JNI_FALSE;
    }
    if (env->RegisterNatives(clazz, gMethods, numMethods) < 0) {
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

int registerNatives(JNIEnv *env) {
    if (!registerNativeMethods(env, VMCORE_CLASS, gMethods,
                               sizeof(gMethods) / sizeof(gMethods[0])))
        return JNI_FALSE;
    return JNI_TRUE;
}

void registerMethod(JNIEnv *jenv) {
    registerNatives(jenv);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env;
    VMEnv.vm = vm;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_EVERSION;
    }
    registerMethod(env);
    return JNI_VERSION_1_6;
}