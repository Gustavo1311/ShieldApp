// Shield OS - JNI bridge between the Android app (Java) and the kernel (C/C++).
// It also implements the HAL: each hal_* function calls a static method of com.shield.app.hal.Hal.
#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <cstring>
#include <cstdlib>
#include <cerrno>
#include <string>
#include <vector>
#include <unistd.h>
#include "session.h"
#include "appwin.h"

extern "C" {
#include "shield/kernel.h"
#include "shield/hal.h"
#include "shield/syscall.h"
#include "shield/session.h"
#include "shield/crypto.h"
}

#define TAG "ShieldOS"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static jclass g_native = nullptr, g_hal = nullptr;
static jmethodID m_onOutput, m_battery, m_sensor, m_location, m_vibrate, m_deviceInfo, m_random, m_fetch, m_secret, m_package, m_isoStart, m_isoStop, m_notice, m_appKey, m_open, m_torStart, m_torStop, m_download;
static pthread_key_t g_key;

static void detach_thread(void *) {
    if (g_vm) g_vm->DetachCurrentThread();
}

// returns the JNIEnv of the current thread, attaching kernel threads to the JVM when needed
static JNIEnv *env() {
    JNIEnv *e = nullptr;
    if (!g_vm) return nullptr;
    if (g_vm->GetEnv((void **)&e, JNI_VERSION_1_6) == JNI_OK) return e;
    JavaVMAttachArgs args{JNI_VERSION_1_6, "shieldk", nullptr};
    if (g_vm->AttachCurrentThread(&e, &args) != JNI_OK) return nullptr;
    pthread_setspecific(g_key, e);
    return e;
}

static bool check_exc(JNIEnv *e) {
    if (e->ExceptionCheck()) {
        e->ExceptionDescribe();
        e->ExceptionClear();
        return true;
    }
    return false;
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *e;
    g_vm = vm;
    if (vm->GetEnv((void **)&e, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    pthread_key_create(&g_key, detach_thread);
    jclass n = e->FindClass("com/shield/app/ShieldNative");
    jclass h = e->FindClass("com/shield/app/hal/Hal");
    if (!n || !h) return JNI_ERR;
    g_native = (jclass)e->NewGlobalRef(n);
    g_hal = (jclass)e->NewGlobalRef(h);
    m_onOutput = e->GetStaticMethodID(g_native, "onOutput", "(I[B)V");
    m_battery = e->GetStaticMethodID(g_hal, "battery", "()[I");
    m_sensor = e->GetStaticMethodID(g_hal, "sensor", "(I)[F");
    m_location = e->GetStaticMethodID(g_hal, "location", "()[D");
    m_vibrate = e->GetStaticMethodID(g_hal, "vibrate", "(I)Z");
    m_deviceInfo = e->GetStaticMethodID(g_hal, "deviceInfo", "()Ljava/lang/String;");
    m_random = e->GetStaticMethodID(g_hal, "random", "(I)[B");
    m_fetch = e->GetStaticMethodID(g_hal, "fetch", "(Ljava/lang/String;Ljava/lang/String;[B)[B");
    m_secret = e->GetStaticMethodID(g_hal, "deviceSecret", "()[B");
    m_package = e->GetStaticMethodID(g_hal, "officialPackage", "(Ljava/lang/String;I)[B");
    m_isoStart = e->GetStaticMethodID(g_hal, "isolateStart", "()J");
    m_isoStop = e->GetStaticMethodID(g_hal, "isolateStop", "(I)V");
    m_notice = e->GetStaticMethodID(g_hal, "notice", "([B)V");
    m_appKey = e->GetStaticMethodID(g_hal, "appKey", "()Ljava/lang/String;");
    m_open = e->GetStaticMethodID(g_hal, "openWindow", "(Ljava/lang/String;)V");
    m_torStart = e->GetStaticMethodID(g_hal, "torStart", "([B)I");
    m_torStop = e->GetStaticMethodID(g_hal, "torStop", "()V");
    m_download = e->GetStaticMethodID(g_hal, "download", "(Ljava/lang/String;II)Ljava/lang/String;");
    if (check_exc(e)) return JNI_ERR;
    return JNI_VERSION_1_6;
}

// ---------------- native methods called by Java ----------------

extern "C" JNIEXPORT jint JNICALL Java_com_shield_app_ShieldNative_nativeBoot(JNIEnv *e, jclass, jstring root, jstring data) {
    const char *r = e->GetStringUTFChars(root, nullptr);
    const char *d = e->GetStringUTFChars(data, nullptr);
    userland_init();
    kernel_set_gui(1);
    int rc = kernel_boot(r, d);
    e->ReleaseStringUTFChars(root, r);
    e->ReleaseStringUTFChars(data, d);
    return rc;
}

extern "C" JNIEXPORT jint JNICALL Java_com_shield_app_ShieldNative_nativeWait(JNIEnv *, jclass) { return kernel_wait(); }

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeInput(JNIEnv *e, jclass, jint tty, jbyteArray data) {
    jsize n = e->GetArrayLength(data);
    jbyte *b = e->GetByteArrayElements(data, nullptr);
    tty_input(tty, (const char *)b, (size_t)n);
    e->ReleaseByteArrayElements(data, b, JNI_ABORT);
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeResize(JNIEnv *, jclass, jint tty, jint cols, jint rows) {
    tty_set_size(tty, cols, rows);
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeShutdown(JNIEnv *, jclass, jint mode) {
    kernel_shutdown(mode);
}

// request from the graphical interface: answer = status (little-endian int32) + data
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_shield_app_ShieldNative_nativeSession(JNIEnv *e, jclass, jobjectArray args) {
    std::vector<std::string> a;
    jsize n = e->GetArrayLength(args);
    for (jsize i = 0; i < n; i++) {
        jbyteArray b = (jbyteArray)e->GetObjectArrayElement(args, i);
        std::string s((size_t)e->GetArrayLength(b), '\0');
        if (!s.empty()) e->GetByteArrayRegion(b, 0, (jsize)s.size(), (jbyte *)&s[0]);
        e->DeleteLocalRef(b);
        a.push_back(s);
    }
    std::string out;
    int st = session_call(a, out);
    for (auto &s : a)
        if (!s.empty()) secure_zero(&s[0], s.size());  // may contain passwords
    std::string res;
    for (int i = 0; i < 4; i++) res += (char)(((uint32_t)st >> (8 * i)) & 0xff);
    res += out;
    jbyteArray r = e->NewByteArray((jsize)res.size());
    if (r) e->SetByteArrayRegion(r, 0, (jsize)res.size(), (const jbyte *)res.data());
    return r;
}

// Windows of programs built with Shield Tools. Any thread may wait for them.
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_shield_app_ShieldNative_windowFrame(JNIEnv *e, jclass, jlong id, jint seen, jint ms) {
    std::string f;
    if (!appwin::wait_frame(id, seen, ms, f)) return nullptr;
    jbyteArray r = e->NewByteArray((jsize)f.size());
    if (r) e->SetByteArrayRegion(r, 0, (jsize)f.size(), (const jbyte *)f.data());
    return r;
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_shield_app_ShieldNative_windowPicture(JNIEnv *e, jclass, jlong id, jint n) {
    std::string d = appwin::picture(id, n);
    jbyteArray r = e->NewByteArray((jsize)d.size());
    if (r) e->SetByteArrayRegion(r, 0, (jsize)d.size(), (const jbyte *)d.data());
    return r;
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_windowEvent(JNIEnv *e, jclass, jlong id, jbyteArray data) {
    std::string s((size_t)e->GetArrayLength(data), '\0');
    if (!s.empty()) e->GetByteArrayRegion(data, 0, (jsize)s.size(), (jbyte *)&s[0]);
    appwin::send(id, s);
}

// ---------------- HAL ----------------

extern "C" void hal_console_output(int tty, const char *data, size_t n) {
    JNIEnv *e = env();
    if (!e) return;
    jbyteArray arr = e->NewByteArray((jsize)n);
    if (!arr) return;
    e->SetByteArrayRegion(arr, 0, (jsize)n, (const jbyte *)data);
    e->CallStaticVoidMethod(g_native, m_onOutput, (jint)tty, arr);
    check_exc(e);
    e->DeleteLocalRef(arr);
}

extern "C" int hal_battery(int *level, int *charging, float *temp_c) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jintArray a = (jintArray)e->CallStaticObjectMethod(g_hal, m_battery);
    if (check_exc(e) || !a) return -ENODEV;
    jint v[3] = {0, 0, 0};
    if (e->GetArrayLength(a) >= 3) e->GetIntArrayRegion(a, 0, 3, v);
    e->DeleteLocalRef(a);
    *level = v[0];
    *charging = v[1];
    *temp_c = (float)v[2] / 10.0f;
    return 0;
}

extern "C" int hal_sensor(int type, float out[3]) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jfloatArray a = (jfloatArray)e->CallStaticObjectMethod(g_hal, m_sensor, (jint)type);
    if (check_exc(e) || !a) return -ENODEV;
    jsize n = e->GetArrayLength(a);
    out[0] = out[1] = out[2] = 0;
    e->GetFloatArrayRegion(a, 0, n < 3 ? n : 3, out);
    e->DeleteLocalRef(a);
    return 0;
}

extern "C" int hal_location(double *lat, double *lon, double *acc) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jdoubleArray a = (jdoubleArray)e->CallStaticObjectMethod(g_hal, m_location);
    if (check_exc(e) || !a) return -ENODEV;
    jsize n = e->GetArrayLength(a);
    if (n < 3) {
        e->DeleteLocalRef(a);
        return -EACCES;  // Android permission not granted yet
    }
    jdouble v[3];
    e->GetDoubleArrayRegion(a, 0, 3, v);
    e->DeleteLocalRef(a);
    *lat = v[0];
    *lon = v[1];
    *acc = v[2];
    return 0;
}

extern "C" int hal_vibrate(int ms) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jboolean ok = e->CallStaticBooleanMethod(g_hal, m_vibrate, (jint)ms);
    if (check_exc(e)) return -ENODEV;
    return ok ? 0 : -ENODEV;
}

extern "C" int hal_device_info(char *buf, size_t n) {
    JNIEnv *e = env();
    if (!e) return -1;
    jstring s = (jstring)e->CallStaticObjectMethod(g_hal, m_deviceInfo);
    if (check_exc(e) || !s) return -1;
    const char *c = e->GetStringUTFChars(s, nullptr);
    snprintf(buf, n, "%s", c);
    e->ReleaseStringUTFChars(s, c);
    e->DeleteLocalRef(s);
    return 0;
}

extern "C" int hal_random(uint8_t *buf, size_t n) {
    JNIEnv *e = env();
    if (!e) return -1;
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_random, (jint)n);
    if (check_exc(e) || !a) return -1;
    e->GetByteArrayRegion(a, 0, (jsize)n, (jbyte *)buf);
    e->DeleteLocalRef(a);
    return 0;
}

// copies a Java byte[] to memory the kernel frees
static int take(JNIEnv *e, jbyteArray a, char **out, size_t *len) {
    if (check_exc(e) || !a) return -EIO;
    jsize n = e->GetArrayLength(a);
    *out = (char *)malloc((size_t)n + 1);
    if (*out) {
        e->GetByteArrayRegion(a, 0, n, (jbyte *)*out);
        (*out)[n] = 0;
        *len = (size_t)n;
    }
    e->DeleteLocalRef(a);
    return *out ? 0 : -ENOMEM;
}

extern "C" int hal_net_fetch(const char *url, const char *type, const char *body, size_t n, char **out, size_t *len) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring u = e->NewStringUTF(url), t = type ? e->NewStringUTF(type) : nullptr;
    jbyteArray b = e->NewByteArray((jsize)n);
    if (!b || !u) {
        check_exc(e);
        return -ENOMEM;
    }
    if (n) e->SetByteArrayRegion(b, 0, (jsize)n, (const jbyte *)body);
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_fetch, u, t, b);
    e->DeleteLocalRef(u);
    e->DeleteLocalRef(b);
    if (t) e->DeleteLocalRef(t);
    return take(e, a, out, len);
}

// the download runs in the thread that asked for it
static thread_local void (*t_progress)(long, long) = nullptr;

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_downloaded(JNIEnv *, jclass, jlong done, jlong total) {
    if (t_progress) t_progress((long)done, (long)total);
}

extern "C" JNIEXPORT jint JNICALL Java_com_shield_app_ShieldNative_installProgress(JNIEnv *, jclass) { return spi_progress(); }

extern "C" int hal_pkg_fetch(const char *name, int build, void (*progress)(long done, long total), char **out, size_t *len) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring s = e->NewStringUTF(name);
    t_progress = progress;
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_package, s, (jint)build);
    t_progress = nullptr;
    int r = take(e, a, out, len);
    e->DeleteLocalRef(s);
    return r;
}

static thread_local int (*t_step)(long, long) = nullptr;

extern "C" JNIEXPORT jboolean JNICALL Java_com_shield_app_ShieldNative_step(JNIEnv *, jclass, jlong done, jlong total) {
    return !t_step || t_step((long)done, (long)total) ? JNI_TRUE : JNI_FALSE;
}

extern "C" int hal_tor_start(const char *lib, size_t n, int (*step)(long done, long total)) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jbyteArray a = e->NewByteArray((jsize)n);
    if (!a) {
        check_exc(e);
        return -ENOMEM;
    }
    e->SetByteArrayRegion(a, 0, (jsize)n, (const jbyte *)lib);
    t_step = step;
    int r = e->CallStaticIntMethod(g_hal, m_torStart, a);
    t_step = nullptr;
    e->DeleteLocalRef(a);
    return check_exc(e) ? -EIO : r;
}

extern "C" void hal_tor_stop(void) {
    JNIEnv *e = env();
    if (!e) return;
    e->CallStaticVoidMethod(g_hal, m_torStop);
    check_exc(e);
}

extern "C" int hal_download(const char *url, int fd, int tor, int (*step)(long done, long total), char *reply, size_t n) {
    JNIEnv *e = env();
    if (!e) {
        close(fd);
        return -ENODEV;
    }
    jstring u = e->NewStringUTF(url);
    t_step = step;
    jstring s = (jstring)e->CallStaticObjectMethod(g_hal, m_download, u, (jint)fd, (jint)tor);
    t_step = nullptr;
    e->DeleteLocalRef(u);
    if (check_exc(e) || !s) return -EIO;
    const char *c = e->GetStringUTFChars(s, nullptr);
    snprintf(reply, n, "%s", c);
    e->ReleaseStringUTFChars(s, c);
    e->DeleteLocalRef(s);
    return 0;
}

extern "C" int hal_isolate_start(int *slot) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jlong r = e->CallStaticLongMethod(g_hal, m_isoStart);
    if (check_exc(e)) return -EIO;
    if (r < 0) return (int)r;
    *slot = (int)(r >> 32);
    return (int)(r & 0x7fffffff);
}

extern "C" void hal_isolate_stop(int slot) {
    JNIEnv *e = env();
    if (!e) return;
    e->CallStaticVoidMethod(g_hal, m_isoStop, (jint)slot);
    check_exc(e);
}

static jbyteArray bytes(JNIEnv *e, const char *d, size_t n) {
    jbyteArray a = e->NewByteArray((jsize)n);
    if (a) e->SetByteArrayRegion(a, 0, (jsize)n, (const jbyte *)d);
    else check_exc(e);
    return a;
}

extern "C" int hal_notice(const char *text) {
    JNIEnv *e = env();
    jbyteArray a = e ? bytes(e, text, strlen(text)) : nullptr;
    if (!a) return -ENODEV;
    e->CallStaticVoidMethod(g_hal, m_notice, a);
    e->DeleteLocalRef(a);
    return check_exc(e) ? -EIO : 0;
}

extern "C" int hal_app_key(char hex[65]) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring s = (jstring)e->CallStaticObjectMethod(g_hal, m_appKey);
    if (check_exc(e) || !s) return -ENODEV;
    const char *c = e->GetStringUTFChars(s, nullptr);
    snprintf(hex, 65, "%s", c);
    e->ReleaseStringUTFChars(s, c);
    e->DeleteLocalRef(s);
    return 0;
}

extern "C" int hal_open_window(const char *path) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring p = e->NewStringUTF(path);
    e->CallStaticVoidMethod(g_hal, m_open, p);
    e->DeleteLocalRef(p);
    return check_exc(e) ? -EIO : 0;
}

extern "C" int hal_device_secret(uint8_t out[32]) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_secret);
    if (check_exc(e) || !a) return -ENODEV;
    if (e->GetArrayLength(a) != 32) {
        e->DeleteLocalRef(a);
        return -ENODEV;
    }
    e->GetByteArrayRegion(a, 0, 32, (jbyte *)out);
    // erases the Java copy as soon as possible
    jbyte zero[32] = {0};
    e->SetByteArrayRegion(a, 0, 32, zero);
    e->DeleteLocalRef(a);
    return 0;
}

extern "C" void hal_power_event(int state) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "nucleo parado (modo %d)", state);
}
