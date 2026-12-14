#include <jni.h>
#include <cerrno>
#include <new>
#include "include/SerialPort.h"

static SerialPort* port(jlong handle) {
    return reinterpret_cast<SerialPort*>(handle);
}

extern "C" JNIEXPORT jlong JNICALL
Java_me_alex_serialporthelper_SerialPortJNI_nativeOpen(
        JNIEnv* env, jclass, jstring path, jint baud, jint bits, jint stops, jchar parity) {
    if (!path) return 0;
    std::unique_ptr<SerialPort> instance(new (std::nothrow) SerialPort());
    if (!instance) return 0;
    const char* name = env->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    const bool opened = instance->openPort(name, baud, bits, stops, parity);
    env->ReleaseStringUTFChars(path, name);
    return opened ? reinterpret_cast<jlong>(instance.release()) : 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_me_alex_serialporthelper_SerialPortJNI_nativeMode(JNIEnv*, jclass, jlong handle, jint mode) {
    return handle && port(handle)->setMode(mode);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_me_alex_serialporthelper_SerialPortJNI_nativeRead(JNIEnv* env, jclass, jlong handle, jint size) {
    if (!handle) return nullptr;
    const int n = port(handle)->readData(size);
    if (n == -ECANCELED) return nullptr;
    if (n <= 0) {
        jclass error = env->FindClass("java/io/IOException");
        if (error) env->ThrowNew(error, "Serial read failed or device disconnected");
        return nullptr;
    }
    jbyteArray result = env->NewByteArray(n);
    if (!result) return nullptr;
    env->SetByteArrayRegion(result, 0, n, reinterpret_cast<const jbyte*>(port(handle)->data()));
    return result;
}

// High 32 bits: errno. Low 32 bits: bytes written, including partial writes.
extern "C" JNIEXPORT jlong JNICALL
Java_me_alex_serialporthelper_SerialPortJNI_nativeWrite(
        JNIEnv* env, jclass, jlong handle, jbyteArray data, jint timeoutMs) {
    if (!handle || !data || timeoutMs <= 0) return static_cast<jlong>(EINVAL) << 32;
    const jsize n = env->GetArrayLength(data);
    if (n <= 0 || n > 1048576) return static_cast<jlong>(EINVAL) << 32;
    std::unique_ptr<uint8_t[]> bytes(new (std::nothrow) uint8_t[n]);
    if (!bytes) return static_cast<jlong>(ENOMEM) << 32;
    // Copy before waiting for the driver so GC never has to wait for a pinned array.
    env->GetByteArrayRegion(data, 0, n, reinterpret_cast<jbyte*>(bytes.get()));
    if (env->ExceptionCheck()) return 0;
    int written = 0;
    const int error = port(handle)->writeData(bytes.get(), n, timeoutMs, written);
    return (static_cast<jlong>(error) << 32) | written;
}

extern "C" JNIEXPORT void JNICALL
Java_me_alex_serialporthelper_SerialPortJNI_nativeCancel(JNIEnv*, jclass, jlong handle) {
    if (handle) port(handle)->cancel();
}

extern "C" JNIEXPORT void JNICALL
Java_me_alex_serialporthelper_SerialPortJNI_nativeDestroy(JNIEnv*, jclass, jlong handle) {
    delete port(handle);
}
