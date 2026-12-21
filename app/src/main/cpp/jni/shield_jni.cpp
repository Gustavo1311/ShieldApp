// Shield OS - the loader: JNI bridge between the Android app (Java) and the kernel (C/C++).
// It implements the HAL (each hal_* calls a static method of com.shield.app.hal.Hal) and hands it to the kernel,
// which comes in the package shield-kernel or, when that one cannot be used, from the copy inside the APK
// (os/kernel/include/shield/kernel_abi.h, os/loader/kernel_loader.h).
#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <cstring>
#include <cstdlib>
#include <cerrno>
#include <string>
#include <vector>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#include <dlfcn.h>

extern "C" {
#include "shield/hal.h"
#include "shield/crypto.h"
#include "shield/kernel_abi.h"
#include "kernel_loader.h"
}

#define TAG "ShieldOS"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static jclass g_native = nullptr, g_hal = nullptr;
static jmethodID m_onOutput, m_battery, m_sensor, m_location, m_vibrate, m_deviceInfo, m_usbDevices, m_random, m_fetch, m_secret, m_package, m_tool, m_appKey, m_open, m_torStart, m_torStop, m_torConfig, m_download, m_javaStart, m_javaStop, m_rawList, m_rawOpen, m_rawRead, m_rawWrite, m_rawClose, m_connOpen, m_nativeLibrary;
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
    m_usbDevices = e->GetStaticMethodID(g_hal, "usbDevices", "()Ljava/lang/String;");
    m_random = e->GetStaticMethodID(g_hal, "random", "(I)[B");
    m_fetch = e->GetStaticMethodID(g_hal, "fetch", "(Ljava/lang/String;)[B");
    m_secret = e->GetStaticMethodID(g_hal, "deviceSecret", "()[B");
    m_package = e->GetStaticMethodID(g_hal, "officialPackage", "(Ljava/lang/String;I)[B");
    m_tool = e->GetStaticMethodID(g_hal, "tool", "([B[B)[B");
    m_appKey = e->GetStaticMethodID(g_hal, "appKey", "()Ljava/lang/String;");
    m_open = e->GetStaticMethodID(g_hal, "openWindow", "(Ljava/lang/String;)V");
    m_torStart = e->GetStaticMethodID(g_hal, "torStart", "([B)I");
    m_nativeLibrary = e->GetStaticMethodID(g_hal, "nativeLibrary", "([BLjava/lang/String;)Ljava/lang/String;");
    m_torStop = e->GetStaticMethodID(g_hal, "torStop", "()V");
    m_torConfig = e->GetStaticMethodID(g_hal, "torConfig", "(Ljava/lang/String;)I");
    m_download = e->GetStaticMethodID(g_hal, "download", "(Ljava/lang/String;II)Ljava/lang/String;");
    m_javaStart = e->GetStaticMethodID(g_hal, "javaStart", "(I)I");
    m_javaStop = e->GetStaticMethodID(g_hal, "javaStop", "(I)V");
    m_rawList = e->GetStaticMethodID(g_hal, "rawList", "()Ljava/lang/String;");
    m_rawOpen = e->GetStaticMethodID(g_hal, "rawOpen", "(Ljava/lang/String;)[J");
    m_rawRead = e->GetStaticMethodID(g_hal, "rawRead", "(Ljava/lang/String;JI)[B");
    m_rawWrite = e->GetStaticMethodID(g_hal, "rawWrite", "(Ljava/lang/String;J[B)I");
    m_rawClose = e->GetStaticMethodID(g_hal, "rawClose", "(Ljava/lang/String;)V");
    m_connOpen = e->GetStaticMethodID(g_hal, "connOpen", "(Ljava/lang/String;IZILjava/lang/String;I)I");
    if (check_exc(e)) return JNI_ERR;
    return JNI_VERSION_1_6;
}

// ---------------- the kernel ----------------

static const ShieldKernelV1 *g_k;  // the kernel running; null before the boot
static std::string g_source = "reserva", g_why, g_id, g_rootfs;

static const char *arch() {
#if defined(__aarch64__)
    return "arm64";
#elif defined(__arm__)
    return "arm";
#else
    return "x64";
#endif
}

extern "C" {
// every hal_* of this file is defined below
#define SHIELD_HAL(ret, name, params, args) ret hal_##name params;
#include "shield/kernel_hal.inc"
#undef SHIELD_HAL
}

static const ShieldHalV1 g_hal_table = {
    SHIELD_KERNEL_ABI, sizeof(ShieldHalV1),
#define SHIELD_HAL(ret, name, params, args) hal_##name,
#include "shield/kernel_hal.inc"
#undef SHIELD_HAL
};

// the table of a kernel library, or null when it does not fit this app
static const ShieldKernelV1 *table_of(void *h) {
    if (!h) return nullptr;
    auto f = (shield_kernel_fn)dlsym(h, SHIELD_KERNEL_SYMBOL);
    const ShieldKernelV1 *k = f ? f(&g_hal_table) : nullptr;
    if (!k || k->abi != SHIELD_KERNEL_ABI || k->size < SHIELD_KERNEL_MIN_SIZE) return nullptr;
    return k;
}

// where Android runs code from (read-only, private to the app): written by Java, as the libraries of programs
static std::string library_file(JNIEnv *e, const char *data, size_t n, const char *sha);

static int load_reserve(const char *why);
static bool g_booted;  // the kernel was started: the choice of the boot loader can no longer change

static int load_kernel(JNIEnv *e, const char *root, const char *data, const char *key) {
    kl_kernel k;
    const char *why = "";
    g_rootfs = root;
    if (kl_pick(root, data, arch(), key, &k, &why)) {
        std::string path = library_file(e, k.so, k.so_len, k.so_sha);
        secure_zero(k.so, k.so_len);
        free(k.so);
        void *h = path.empty() ? nullptr : dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (!h && !path.empty()) LOGE("kernel: %s", dlerror());
        g_k = table_of(h);
        if (g_k) {
            g_source = "pacote";
            g_id = k.id;
            return 1;
        }
        if (h) dlclose(h);
        kl_reject(data, k.id);
        why = KL_UNFIT;
    }
    return load_reserve(why);
}

// the copy inside the APK
static int load_reserve(const char *why) {
    g_k = table_of(dlopen("libshieldkernel.so", RTLD_NOW | RTLD_LOCAL));
    g_source = "reserva";
    g_why = why;
    g_id.clear();
    if (!g_k) LOGE("kernel: the copy of the APK does not load: %s", dlerror());
    return g_k ? 0 : -1;
}

// ---------------- native methods called by Java ----------------

extern "C" JNIEXPORT jint JNICALL Java_com_shield_app_ShieldNative_nativeBoot(JNIEnv *e, jclass, jstring root, jstring data, jstring key) {
    const char *r = e->GetStringUTFChars(root, nullptr);
    const char *d = e->GetStringUTFChars(data, nullptr);
    const char *k = e->GetStringUTFChars(key, nullptr);
    int rc = -ENOEXEC;
    if (!g_booted) {
        if (!g_k) load_kernel(e, r, d, k);  // without Shield Boot (older interface): as it always was
        if (g_k) {
            g_booted = true;
            rc = g_k->boot(r, d);
            if (g_source == "pacote") {
                if (rc == 0) kl_started(d);
                else kl_reject(d, g_id.c_str());  // the next start uses the copy of the APK
            }
        }
    }
    e->ReleaseStringUTFChars(root, r);
    e->ReleaseStringUTFChars(data, d);
    e->ReleaseStringUTFChars(key, k);
    return rc;
}

// Shield Boot: picks the kernel before it starts, so the screen of the boot loader can say which one and why.
// reserve: the person asked for the copy of the APK. Returns "pacote <build> <id>" or "reserva <build> <why>"
extern "C" JNIEXPORT jstring JNICALL Java_com_shield_app_ShieldNative_nativePrepare(JNIEnv *e, jclass, jstring root, jstring data, jstring key,
                                                                                   jboolean reserve) {
    const char *r = e->GetStringUTFChars(root, nullptr);
    const char *d = e->GetStringUTFChars(data, nullptr);
    const char *k = e->GetStringUTFChars(key, nullptr);
    if (!g_booted) {
        if (g_k && reserve && g_source == "pacote") {
            kl_started(d);  // it was not tried: it did not fail either
            g_k = nullptr;
        }
        if (!g_k) {
            g_rootfs = r;
            if (reserve) load_reserve("escolhido");
            else load_kernel(e, r, d, k);
        }
    }
    e->ReleaseStringUTFChars(root, r);
    e->ReleaseStringUTFChars(data, d);
    e->ReleaseStringUTFChars(key, k);
    std::string s = g_source + " " + (g_k ? g_k->version() : "-") + " " + (g_source == "pacote" ? g_id : g_why.empty() ? "-" : g_why);
    return e->NewStringUTF(s.c_str());
}

// "pacote <build> <id>" or "reserva <build> <why>"; and whether another kernel was installed since the start
extern "C" JNIEXPORT jstring JNICALL Java_com_shield_app_ShieldNative_kernelInfo(JNIEnv *e, jclass) {
    std::string s = g_source + " " + (g_k ? g_k->version() : "-") + " " + (g_source == "pacote" ? g_id : g_why.empty() ? "-" : g_why);
    if (g_k && kl_changed(g_rootfs.c_str(), arch(), g_source == "pacote" ? g_id.c_str() : nullptr)) s += " novo";
    return e->NewStringUTF(s.c_str());
}

extern "C" JNIEXPORT jint JNICALL Java_com_shield_app_ShieldNative_nativeWait(JNIEnv *, jclass) { return g_k ? g_k->wait() : -1; }

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeInput(JNIEnv *e, jclass, jint tty, jbyteArray data) {
    if (!g_k) return;
    jsize n = e->GetArrayLength(data);
    jbyte *b = e->GetByteArrayElements(data, nullptr);
    g_k->input(tty, (const char *)b, (size_t)n);
    e->ReleaseByteArrayElements(data, b, JNI_ABORT);
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeResize(JNIEnv *, jclass, jint tty, jint cols, jint rows) {
    if (g_k) g_k->resize(tty, cols, rows);
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeShutdown(JNIEnv *, jclass, jint mode) {
    if (g_k) g_k->shutdown(mode);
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
    std::vector<const char *> ptrs;
    std::vector<size_t> lens;
    for (auto &s : a) ptrs.push_back(s.data()), lens.push_back(s.size());
    char *out = nullptr;
    size_t out_n = 0;
    int st = g_k ? g_k->session((int)a.size(), ptrs.data(), lens.data(), &out, &out_n) : -ENOSYS;
    for (auto &s : a)
        if (!s.empty()) secure_zero(&s[0], s.size());  // may contain passwords
    std::string res;
    for (int i = 0; i < 4; i++) res += (char)(((uint32_t)st >> (8 * i)) & 0xff);
    if (out) {
        res.append(out, out_n);
        secure_zero(out, out_n);
        g_k->release(out);
    }
    jbyteArray r = e->NewByteArray((jsize)res.size());
    if (r) e->SetByteArrayRegion(r, 0, (jsize)res.size(), (const jbyte *)res.data());
    if (!res.empty()) secure_zero(&res[0], res.size());
    return r;
}

// Windows of programs built with Shield Tools. Any thread may wait for them.
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_shield_app_ShieldNative_windowFrame(JNIEnv *e, jclass, jlong id, jint seen, jint ms) {
    char *f = nullptr;
    size_t n = 0;
    if (!g_k || !g_k->window_frame(id, seen, ms, &f, &n)) return nullptr;
    jbyteArray r = e->NewByteArray((jsize)n);
    if (r) e->SetByteArrayRegion(r, 0, (jsize)n, (const jbyte *)f);
    g_k->release(f);
    return r;
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_windowEvent(JNIEnv *e, jclass, jlong id, jbyteArray data) {
    if (!g_k) return;
    std::string s((size_t)e->GetArrayLength(data), '\0');
    if (!s.empty()) e->GetByteArrayRegion(data, 0, (jsize)s.size(), (jbyte *)&s[0]);
    g_k->window_event(id, s.data(), s.size());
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

extern "C" int hal_usb_devices(char *buf, size_t n) {
    JNIEnv *e = env();
    if (!e) return -1;
    jstring s = (jstring)e->CallStaticObjectMethod(g_hal, m_usbDevices);
    if (check_exc(e) || !s) return -1;
    const char *c = e->GetStringUTFChars(s, nullptr);
    snprintf(buf, n, "%s", c);
    e->ReleaseStringUTFChars(s, c);
    e->DeleteLocalRef(s);
    return 0;
}

// ---------------- real drives (hal/UsbDrive.java: USB mass storage spoken directly) ----------------

extern "C" int hal_raw_list(char *buf, size_t n) {
    JNIEnv *e = env();
    if (!e) return -1;
    jstring s = (jstring)e->CallStaticObjectMethod(g_hal, m_rawList);
    if (check_exc(e) || !s) return -1;
    const char *c = e->GetStringUTFChars(s, nullptr);
    snprintf(buf, n, "%s", c);
    e->ReleaseStringUTFChars(s, c);
    e->DeleteLocalRef(s);
    return 0;
}

extern "C" int hal_raw_open(const char *name, uint64_t *sectors, uint32_t *ssize) {
    JNIEnv *e = env();
    if (!e) return -EIO;
    jstring n = e->NewStringUTF(name);
    jlongArray a = (jlongArray)e->CallStaticObjectMethod(g_hal, m_rawOpen, n);
    e->DeleteLocalRef(n);
    if (check_exc(e) || !a) return -EIO;
    jlong v[2] = {0, 0};
    e->GetLongArrayRegion(a, 0, 2, v);
    e->DeleteLocalRef(a);
    if (v[0] < 0) return (int)v[0];  // -errno: no permission, gone...
    *sectors = (uint64_t)v[0];
    *ssize = (uint32_t)v[1];
    return 0;
}

extern "C" int hal_raw_io(const char *name, int write, uint64_t lba, uint32_t count, void *buf) {
    JNIEnv *e = env();
    if (!e) return -EIO;
    jstring n = e->NewStringUTF(name);
    int r = 0;
    if (write) {
        jsize len = (jsize)(count * 512u);
        jbyteArray a = e->NewByteArray(len);
        if (!a) {
            e->DeleteLocalRef(n);
            return -ENOMEM;
        }
        e->SetByteArrayRegion(a, 0, len, (const jbyte *)buf);
        r = e->CallStaticIntMethod(g_hal, m_rawWrite, n, (jlong)lba, a);
        e->DeleteLocalRef(a);
        if (check_exc(e)) r = -EIO;
    } else {
        jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_rawRead, n, (jlong)lba, (jint)count);
        if (check_exc(e) || !a) r = -EIO;
        else {
            if (e->GetArrayLength(a) != (jsize)(count * 512u)) r = -EIO;
            else e->GetByteArrayRegion(a, 0, (jsize)(count * 512u), (jbyte *)buf);
            e->DeleteLocalRef(a);
        }
    }
    e->DeleteLocalRef(n);
    return r;
}

extern "C" int hal_raw_close(const char *name) {
    JNIEnv *e = env();
    if (!e) return -EIO;
    jstring n = e->NewStringUTF(name);
    e->CallStaticVoidMethod(g_hal, m_rawClose, n);
    e->DeleteLocalRef(n);
    return check_exc(e) ? -EIO : 0;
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

static int fetch_with(jmethodID m, const char *arg, char **out, size_t *len) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring u = e->NewStringUTF(arg);
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m, u);
    e->DeleteLocalRef(u);
    return take(e, a, out, len);
}

extern "C" int hal_net_fetch(const char *url, char **out, size_t *len) { return fetch_with(m_fetch, url, out, len); }

// the download runs in the thread that asked for it
static thread_local void (*t_progress)(long, long) = nullptr;

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_downloaded(JNIEnv *, jclass, jlong done, jlong total) {
    if (t_progress) t_progress((long)done, (long)total);
}

extern "C" JNIEXPORT jint JNICALL Java_com_shield_app_ShieldNative_installProgress(JNIEnv *, jclass) { return g_k ? g_k->install_progress() : -1; }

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

static std::string library_file(JNIEnv *e, const char *data, size_t n, const char *sha) {
    jbyteArray a = e->NewByteArray((jsize)n);
    if (!a) {
        check_exc(e);
        return "";
    }
    e->SetByteArrayRegion(a, 0, (jsize)n, (const jbyte *)data);
    jstring s = e->NewStringUTF(sha);
    jstring p = (jstring)e->CallStaticObjectMethod(g_hal, m_nativeLibrary, a, s);
    e->DeleteLocalRef(a);
    e->DeleteLocalRef(s);
    if (check_exc(e) || !p) return "";
    const char *c = e->GetStringUTFChars(p, nullptr);
    std::string path = c;
    e->ReleaseStringUTFChars(p, c);
    e->DeleteLocalRef(p);
    return path;
}

// a program library of a package, already checked by the kernel: Java writes it where Android runs code
// from (read-only, private to the app) and the dynamic loader opens it
extern "C" int hal_native_load(const char *name, const char *sha, const void *data, size_t n, void **sym) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jbyteArray a = e->NewByteArray((jsize)n);
    if (!a) {
        check_exc(e);
        return -ENOMEM;
    }
    e->SetByteArrayRegion(a, 0, (jsize)n, (const jbyte *)data);
    jstring s = e->NewStringUTF(sha);
    jstring p = (jstring)e->CallStaticObjectMethod(g_hal, m_nativeLibrary, a, s);
    e->DeleteLocalRef(a);
    e->DeleteLocalRef(s);
    if (check_exc(e) || !p) return -EIO;
    const char *path = e->GetStringUTFChars(p, nullptr);
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) __android_log_print(ANDROID_LOG_ERROR, "ShieldOS", "%s: %s", name, dlerror());
    e->ReleaseStringUTFChars(p, path);
    e->DeleteLocalRef(p);
    if (!h) return -ENOEXEC;
    *sym = dlsym(h, "shield_program");
    return *sym ? 0 : -ENOEXEC;
}

extern "C" void hal_tor_stop(void) {
    JNIEnv *e = env();
    if (!e) return;
    e->CallStaticVoidMethod(g_hal, m_torStop);
    check_exc(e);
}

// the torrc of Tor, already checked line by line by the kernel: Java only writes it where Tor reads it
extern "C" int hal_tor_config(const char *text) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring s = e->NewStringUTF(text);
    if (!s) {
        check_exc(e);
        return -ENOMEM;
    }
    int r = e->CallStaticIntMethod(g_hal, m_torConfig, s);
    e->DeleteLocalRef(s);
    return check_exc(e) ? -EIO : r;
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

// the browser gets one end of a local socket; hal/Conn.java joins the other end to the site
extern "C" int hal_conn_open(const char *host, int port, int tls, int socks, const char *isolation, int *fd) {
    JNIEnv *e = env();
    int s[2];
    if (!e) return -ENODEV;
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, s) < 0) return -errno;
    jstring h = e->NewStringUTF(host), iso = e->NewStringUTF(isolation ? isolation : "");
    int r = e->CallStaticIntMethod(g_hal, m_connOpen, h, (jint)port, (jboolean)(tls ? JNI_TRUE : JNI_FALSE), (jint)socks, iso, (jint)s[1]);  // takes s[1]
    e->DeleteLocalRef(h);
    e->DeleteLocalRef(iso);
    if (check_exc(e)) r = -EIO;
    if (r < 0) {
        close(s[0]);
        return r;
    }
    *fd = s[0];
    return 0;
}

extern "C" int hal_tool_run(const char *dex, size_t n, const char *req, size_t rn, char **out, size_t *len) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jbyteArray d = e->NewByteArray((jsize)n), q = e->NewByteArray((jsize)rn);
    if (!d || !q) {
        check_exc(e);
        return -ENOMEM;
    }
    e->SetByteArrayRegion(d, 0, (jsize)n, (const jbyte *)dex);
    e->SetByteArrayRegion(q, 0, (jsize)rn, (const jbyte *)req);
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_tool, d, q);
    int r = take(e, a, out, len);
    e->DeleteLocalRef(d);
    e->DeleteLocalRef(q);
    return r;
}

// the isolated process receives one end of the connection; the first thing in it is the code
extern "C" int hal_java_start(const char *code, size_t n, int *sock) {
    JNIEnv *e = env();
    int s[2];
    if (!e) return -ENODEV;
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, s) < 0) return -errno;
    int id = e->CallStaticIntMethod(g_hal, m_javaStart, (jint)s[1]);  // closes s[1]
    if (check_exc(e)) id = -EIO;
    if (id < 0) {
        close(s[0]);
        return id;
    }
    timeval limit{15, 0};
    setsockopt(s[0], SOL_SOCKET, SO_SNDTIMEO, &limit, sizeof limit);
    std::string head;
    for (int k = 24; k >= 0; k -= 8) head += (char)(n >> k & 0xff);
    bool ok = send(s[0], head.data(), 4, MSG_NOSIGNAL) == 4;
    for (size_t i = 0; ok && i < n;) {
        ssize_t w = send(s[0], code + i, n - i, MSG_NOSIGNAL);
        if (w > 0) i += (size_t)w;
        else if (errno != EINTR) ok = false;
    }
    if (!ok) {
        close(s[0]);
        hal_java_stop(id);
        return -EIO;
    }
    *sock = s[0];
    return id;
}

extern "C" void hal_java_stop(int id) {
    JNIEnv *e = env();
    if (!e) return;
    e->CallStaticVoidMethod(g_hal, m_javaStop, (jint)id);
    check_exc(e);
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
