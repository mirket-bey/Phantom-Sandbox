// Minimal JNI bridge to Tor's official library API, shipped as libphantotor.so.
//
// The prebuilt libtor.so we ship (Guardian Project tor-android 0.4.9.18.1 from Maven
// Central, PGP-signed -- provenance + sha256 in CLAUDE.md, packaged via Bcore jniLibs)
// exports Tor's official library entry points. This file is the ONLY code we write on top
// of that binary: resolve the four functions, turn a Java String[] into argv, call
// tor_main, return its exit code.
//
// Why dlopen/dlsym instead of link-time symbol references:
//  - ndk-build records PREBUILT_SHARED_LIBRARY deps with the *build machine's absolute
//    path* in DT_NEEDED, which fails to load on device;
//  - runtime dlopen("libtor.so") resolves through the app linker namespace (both .so files
//    land in the same nativeLibraryDir), keeping libphantotor.so dependency-free.
//
// tor_main() blocks running tor's event loop, so callers must invoke it on a dedicated
// thread; Tor supports one instance per process, which is why PhantomTorService runs in
// its own ":phantom_tor" process.
//
// Signatures match Tor's published lib API (src/or main-loop entry; symbols verified with
// nm against the vendored binary).
#include <jni.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <android/log.h>

#define TAG "PhantomTor"

typedef void tor_cfg_t; // opaque tor_main_configuration_t

typedef tor_cfg_t *(*fn_cfg_new_t)(void);
typedef int (*fn_cfg_set_argv_t)(tor_cfg_t *, int argc, char *argv[]);
typedef void (*fn_cfg_free_t)(tor_cfg_t *);
// NOTE the name: as of tor 0.4.8 the embedding entry point that takes the configuration
// struct is tor_run_main(). tor_main() in tor 0.4.8 is the CLI wrapper with the classic
// (int argc, char **argv) signature -- calling it with a cfg pointer makes tor treat the
// pointer as argc, allocate garbage, and abort() in tor_calloc's size_mul_check assert
// (observed on device; tor_run_main reads the struct, tor_main does not).
typedef int (*fn_tor_run_main_t)(tor_cfg_t *);

JNIEXPORT jint JNICALL
Java_top_niunaijun_blackbox_fake_spoof_PhantomTorService_nativeRun(JNIEnv *env, jclass clazz,
                                                                   jobjectArray jargs,
                                                                   jstring jlogPath) {
    // Redirect stderr onto the log file FIRST — on this MIUI, logcat lines from this
    // process are frequently swallowed entirely, so tor.log is the only reliable
    // telemetry channel. Every failure below must therefore fprintf() to stderr in
    // addition to __android_log_print.
    // Redirect stderr AND stdout onto the log file FIRST — on this MIUI, logcat lines from
    // this process are frequently swallowed entirely, so tor.log is the only reliable
    // telemetry channel. stdout too: an early tor_run_main(-1) was observed with zero bytes
    // on stderr, so its fatal message had nowhere else to go. Every failure below must
    // therefore fprintf() to stderr in addition to __android_log_print.
    if (jlogPath != NULL) {
        const char *logPath = (*env)->GetStringUTFChars(env, jlogPath, NULL);
        int fd = open(logPath, O_WRONLY | O_CREAT | O_APPEND, 0600);
        if (fd >= 0) {
            dup2(fd, STDERR_FILENO);
            dup2(fd, STDOUT_FILENO);
            close(fd);
        }
        (*env)->ReleaseStringUTFChars(env, jlogPath, logPath);
    }

    void *handle = dlopen("libtor.so", RTLD_NOW | RTLD_LOCAL);
    if (handle == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "dlopen libtor.so failed: %s", dlerror());
        fprintf(stderr, "phantotor: dlopen libtor.so failed: %s\n", dlerror());
        return -1;
    }
    fn_cfg_new_t cfg_new = (fn_cfg_new_t) dlsym(handle, "tor_main_configuration_new");
    fn_cfg_set_argv_t cfg_set = (fn_cfg_set_argv_t) dlsym(handle, "tor_main_configuration_set_command_line");
    fn_cfg_free_t cfg_free = (fn_cfg_free_t) dlsym(handle, "tor_main_configuration_free");
    fn_tor_run_main_t tor_run_main = (fn_tor_run_main_t) dlsym(handle, "tor_run_main");
    if (cfg_new == NULL || cfg_set == NULL || cfg_free == NULL || tor_run_main == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "dlsym of tor lib entry points failed: %s", dlerror());
        fprintf(stderr, "phantotor: dlsym of tor lib entry points failed: %s\n", dlerror());
        return -2;
    }

    int argc = (*env)->GetArrayLength(env, jargs);
    char **argv = (char **) calloc((size_t) argc, sizeof(char *));
    if (argv == NULL) {
        fprintf(stderr, "phantotor: argv calloc failed\n");
        return -3;
    }
    for (int i = 0; i < argc; i++) {
        jstring js = (jstring) (*env)->GetObjectArrayElement(env, jargs, i);
        const char *cs = (*env)->GetStringUTFChars(env, js, NULL);
        argv[i] = strdup(cs);
        (*env)->ReleaseStringUTFChars(env, js, cs);
        (*env)->DeleteLocalRef(env, js);
    }

    tor_cfg_t *cfg = cfg_new();
    if (cfg == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "tor_main_configuration_new failed");
        return -4;
    }
    if (cfg_set(cfg, argc, argv) < 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "tor_main_configuration_set_command_line failed");
        cfg_free(cfg);
        return -5;
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "tor_run_main starting (%d args)", argc);
    fprintf(stderr, "phantotor: tor_run_main starting (%d args)\n", argc);
    int rc = tor_run_main(cfg); // blocks until tor exits or the process is killed
    __android_log_print(ANDROID_LOG_WARN, TAG, "tor_run_main returned %d", rc);
    fprintf(stderr, "phantotor: tor_run_main returned %d\n", rc);
    cfg_free(cfg);
    return rc;
}
