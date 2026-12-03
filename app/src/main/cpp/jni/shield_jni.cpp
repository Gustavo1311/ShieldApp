// Shield OS - ponte JNI entre o app Android (Java) e o nucleo (C/C++).
// Tambem implementa a HAL: cada funcao hal_* chama um metodo estatico de com.shield.app.hal.Hal.
#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <cstring>
#include <cstdlib>
#include <cerrno>
#include <string>
#include <vector>
#include "session.h"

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
static jmethodID m_onOutput, m_battery, m_sensor, m_location, m_vibrate, m_deviceInfo, m_random, m_fetch, m_secret;
static pthread_key_t g_key;

static void detach_thread(void *) {
    if (g_vm) g_vm->DetachCurrentThread();
}

// devolve o JNIEnv da thread atual, anexando threads do nucleo a JVM quando preciso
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
    m_onOutput = e->GetStaticMethodID(g_native, "onOutput", "([B)V");
    m_battery = e->GetStaticMethodID(g_hal, "battery", "()[I");
    m_sensor = e->GetStaticMethodID(g_hal, "sensor", "(I)[F");
    m_location = e->GetStaticMethodID(g_hal, "location", "()[D");
    m_vibrate = e->GetStaticMethodID(g_hal, "vibrate", "(I)Z");
    m_deviceInfo = e->GetStaticMethodID(g_hal, "deviceInfo", "()Ljava/lang/String;");
    m_random = e->GetStaticMethodID(g_hal, "random", "(I)[B");
    m_fetch = e->GetStaticMethodID(g_hal, "fetch", "(Ljava/lang/String;)[B");
    m_secret = e->GetStaticMethodID(g_hal, "deviceSecret", "()[B");
    if (check_exc(e)) return JNI_ERR;
    return JNI_VERSION_1_6;
}

// ---------------- metodos nativos chamados pelo Java ----------------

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

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeInput(JNIEnv *e, jclass, jbyteArray data) {
    jsize n = e->GetArrayLength(data);
    jbyte *b = e->GetByteArrayElements(data, nullptr);
    console_input((const char *)b, (size_t)n);
    e->ReleaseByteArrayElements(data, b, JNI_ABORT);
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeResize(JNIEnv *, jclass, jint cols, jint rows) {
    console_set_size(cols, rows);
}

extern "C" JNIEXPORT void JNICALL Java_com_shield_app_ShieldNative_nativeShutdown(JNIEnv *, jclass, jint mode) {
    kernel_shutdown(mode);
}

// pedido da interface grafica: resposta = status (int32 little-endian) + dados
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
        if (!s.empty()) secure_zero(&s[0], s.size());  // pode conter senhas
    std::string res;
    for (int i = 0; i < 4; i++) res += (char)(((uint32_t)st >> (8 * i)) & 0xff);
    res += out;
    jbyteArray r = e->NewByteArray((jsize)res.size());
    if (r) e->SetByteArrayRegion(r, 0, (jsize)res.size(), (const jbyte *)res.data());
    return r;
}

// ---------------- HAL ----------------

extern "C" void hal_console_output(const char *data, size_t n) {
    JNIEnv *e = env();
    if (!e) return;
    jbyteArray arr = e->NewByteArray((jsize)n);
    if (!arr) return;
    e->SetByteArrayRegion(arr, 0, (jsize)n, (const jbyte *)data);
    e->CallStaticVoidMethod(g_native, m_onOutput, arr);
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
        return -EACCES;  // permissao do Android ainda nao concedida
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

extern "C" int hal_net_fetch(const char *url, char **out, size_t *len) {
    JNIEnv *e = env();
    if (!e) return -ENODEV;
    jstring u = e->NewStringUTF(url);
    jbyteArray a = (jbyteArray)e->CallStaticObjectMethod(g_hal, m_fetch, u);
    e->DeleteLocalRef(u);
    if (check_exc(e) || !a) return -EIO;
    jsize n = e->GetArrayLength(a);
    *out = (char *)malloc((size_t)n + 1);
    if (!*out) {
        e->DeleteLocalRef(a);
        return -ENOMEM;
    }
    e->GetByteArrayRegion(a, 0, n, (jbyte *)*out);
    (*out)[n] = 0;
    *len = (size_t)n;
    e->DeleteLocalRef(a);
    return 0;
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
    // apaga a copia Java o quanto antes
    jbyte zero[32] = {0};
    e->SetByteArrayRegion(a, 0, 32, zero);
    e->DeleteLocalRef(a);
    return 0;
}

extern "C" void hal_power_event(int state) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "nucleo parado (modo %d)", state);
}
