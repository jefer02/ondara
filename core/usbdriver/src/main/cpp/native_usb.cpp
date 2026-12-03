#include "iso_stream.h"

#include <jni.h>
#include <new>

using ondara::usb::IsoStream;

namespace {

IsoStream* stream(jlong handle) { return reinterpret_cast<IsoStream*>(static_cast<uintptr_t>(handle)); }

jlong doubleBits(double value) {
    jlong bits;
    static_assert(sizeof(bits) == sizeof(value));
    std::memcpy(&bits, &value, sizeof(bits));
    return bits;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_app_ondara_core_usbdriver_NativeUsb_create(
    JNIEnv*, jobject, jint fd, jint endpoint, jint maxPacketBytes, jboolean highSpeed, jint interval,
    jint sampleRate, jint frameBytes, jint feedbackEndpoint, jint feedbackInterval, jint bufferMs,
    jint feedbackBytes, jint containerBytes, jint hashValidBits) {
    auto* value = new (std::nothrow) IsoStream({
        fd, endpoint, maxPacketBytes, highSpeed == JNI_TRUE, interval, sampleRate,
        frameBytes, feedbackEndpoint, feedbackInterval, bufferMs, feedbackBytes, containerBytes, hashValidBits,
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
        static_cast<jlong>(stats.bufferedBytes), static_cast<jlong>(stats.capacityBytes),
        doubleBits(stats.clockDriftPpm), doubleBits(stats.audioThreadLoad), static_cast<jlong>(stats.feedbackRejected),
        static_cast<jlong>(stats.hashValue), static_cast<jlong>(stats.hashedFrames),
        static_cast<jlong>(stats.checkpointFrames), static_cast<jlong>(stats.checkpointHash),
    };
    jlongArray result = env->NewLongArray(std::size(values));
    if (result != nullptr) env->SetLongArrayRegion(result, 0, std::size(values), values);
    return result;
}

JNIEXPORT void JNICALL Java_app_ondara_core_usbdriver_NativeUsb_requestCheckpoint(
    JNIEnv*, jobject, jlong handle, jlong frames) {
    if (frames >= 0) stream(handle)->requestCheckpoint(static_cast<uint64_t>(frames));
}

JNIEXPORT jint JNICALL Java_app_ondara_core_usbdriver_NativeUsb_error(JNIEnv*, jobject, jlong handle) {
    return stream(handle)->error();
}

JNIEXPORT void JNICALL Java_app_ondara_core_usbdriver_NativeUsb_close(JNIEnv*, jobject, jlong handle) {
    delete stream(handle);
}

}  // extern "C"
