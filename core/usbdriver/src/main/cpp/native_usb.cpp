#include "iso_stream.h"

#include <jni.h>
#include <new>

using ondara::usb::IsoStream;

namespace {

IsoStream* stream(jlong handle) { return reinterpret_cast<IsoStream*>(static_cast<uintptr_t>(handle)); }

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_app_ondara_core_usbdriver_NativeUsb_create(
    JNIEnv*, jobject, jint fd, jint endpoint, jint maxPacketBytes, jboolean highSpeed, jint interval,
    jint sampleRate, jint frameBytes, jint feedbackEndpoint, jint feedbackInterval, jint bufferMs) {
    auto* value = new (std::nothrow) IsoStream({
        fd, endpoint, maxPacketBytes, highSpeed == JNI_TRUE, interval, sampleRate,
        frameBytes, feedbackEndpoint, feedbackInterval, bufferMs,
    });
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(value));
}

JNIEXPORT jint JNICALL Java_app_ondara_core_usbdriver_NativeUsb_start(
    JNIEnv*, jobject, jlong handle, jint urbCount, jint urbDurationMs) {
    return stream(handle)->start(urbCount, urbDurationMs);
}

JNIEXPORT jint JNICALL Java_app_ondara_core_usbdriver_NativeUsb_write(
    JNIEnv* env, jobject, jlong handle, jobject buffer, jint position, jint remaining) {
    const jlong capacity = env->GetDirectBufferCapacity(buffer);
    if (position < 0 || remaining <= 0 || static_cast<jlong>(position) + remaining > capacity) return 0;
    const auto* source = static_cast<const uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (source == nullptr) return 0;
    return static_cast<jint>(stream(handle)->write(source + position, remaining));
}

JNIEXPORT jint JNICALL Java_app_ondara_core_usbdriver_NativeUsb_bufferedBytes(JNIEnv*, jobject, jlong handle) {
    return static_cast<jint>(stream(handle)->bufferedBytes());
}

JNIEXPORT jlong JNICALL Java_app_ondara_core_usbdriver_NativeUsb_playedFrames(JNIEnv*, jobject, jlong handle) {
    return static_cast<jlong>(stream(handle)->playedFrames());
}

JNIEXPORT void JNICALL Java_app_ondara_core_usbdriver_NativeUsb_setPaused(
    JNIEnv*, jobject, jlong handle, jboolean paused) {
    stream(handle)->setPaused(paused == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_app_ondara_core_usbdriver_NativeUsb_flush(JNIEnv*, jobject, jlong handle) {
    stream(handle)->flush();
}

JNIEXPORT jlongArray JNICALL Java_app_ondara_core_usbdriver_NativeUsb_stats(JNIEnv* env, jobject, jlong handle) {
    const auto stats = stream(handle)->stats();
    const jlong values[] = {
        static_cast<jlong>(stats.underruns), stats.feedbackRate16, static_cast<jlong>(stats.urbErrors),
    };
    jlongArray result = env->NewLongArray(3);
    if (result != nullptr) env->SetLongArrayRegion(result, 0, 3, values);
    return result;
}

JNIEXPORT jint JNICALL Java_app_ondara_core_usbdriver_NativeUsb_error(JNIEnv*, jobject, jlong handle) {
    return stream(handle)->error();
}

JNIEXPORT void JNICALL Java_app_ondara_core_usbdriver_NativeUsb_close(JNIEnv*, jobject, jlong handle) {
    delete stream(handle);
}

}  // extern "C"
