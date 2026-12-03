#include "dsp.h"
#include <jni.h>
#include <memory>
using namespace ondara::dsp;
#define JNI_FN(name) Java_app_ondara_core_dsp_NativeDspChain_##name
struct State {
  DspChain chain;
  int pcmStride, doubleStride, outStride;
};
static State *state(jlong h) { return reinterpret_cast<State *>(h); }
extern "C" {
JNIEXPORT jlong JNICALL JNI_FN(nativeCreate)(
    JNIEnv *, jobject, jint ir, jint dest, jint ch, jint ie, jint ib, jint oe,
    jint ob, jdouble gain, jdouble vol, jboolean limit, jdouble ceiling,
    jdouble release, jint noise, jint quality) {
  try {
    auto s = std::make_unique<State>();
    DspConfig c{ir,
                dest,
                ch,
                Encoding(ie),
                Encoding(oe),
                ib,
                ob,
                gain,
                vol,
                bool(limit),
                ceiling,
                release,
                Dither(noise),
                Quality(quality)};
    if (!s->chain.configure(c))
      return 0;
    s->pcmStride = ch * bytes(c.inEncoding);
    s->doubleStride = ch * 8;
    s->outStride = ch * bytes(c.outEncoding);
    return reinterpret_cast<jlong>(s.release());
  } catch (...) {
    return 0;
  }
}
JNIEXPORT jint JNICALL JNI_FN(nativeProcess)(JNIEnv *env, jobject, jlong h,
                                             jobject input, jint pos, jint n,
                                             jobject output, jint offset,
                                             jint cap, jboolean doubles) {
  auto s = state(h);
  auto in = static_cast<uint8_t *>(env->GetDirectBufferAddress(input)) + pos;
  auto out =
      static_cast<uint8_t *>(env->GetDirectBufferAddress(output)) + offset;
  uintptr_t a = reinterpret_cast<uintptr_t>(in),
            b = reinterpret_cast<uintptr_t>(out);
  if (n && cap && a < b + size_t(cap) * s->outStride &&
      b < a + size_t(n) * (doubles ? s->doubleStride : s->pcmStride))
    return -1;
  if (doubles)
    return s->chain.processDouble(reinterpret_cast<double *>(in), n, out, cap);
  return s->chain.processPcm(in, n, out, cap);
}
JNIEXPORT jint JNICALL JNI_FN(nativeDrain)(JNIEnv *e, jobject, jlong h,
                                           jobject o, jint offset, jint cap) {
  return state(h)->chain.drain(
      static_cast<uint8_t *>(e->GetDirectBufferAddress(o)) + offset, cap);
}
JNIEXPORT void JNICALL JNI_FN(nativeReset)(JNIEnv *e, jobject, jlong h) {
  try {
    state(h)->chain.reset();
  } catch (...) {
    e->ThrowNew(e->FindClass("java/lang/IllegalStateException"),
                "Error al reiniciar SRC");
  }
}
JNIEXPORT void JNICALL JNI_FN(nativeVolume)(JNIEnv *, jobject, jlong h,
                                            jdouble db) {
  state(h)->chain.setVolumeDb(db);
}
JNIEXPORT void JNICALL JNI_FN(nativeDelete)(JNIEnv *, jobject, jlong h) {
  delete state(h);
}
JNIEXPORT jint JNICALL JNI_FN(nativeLatency)(JNIEnv *, jobject, jlong h) {
  return state(h)->chain.latencyFrames();
}
JNIEXPORT jboolean JNICALL JNI_FN(nativeAltered)(JNIEnv *, jobject, jlong h) {
  return state(h)->chain.alteredSamples();
}
JNIEXPORT jdouble JNICALL JNI_FN(nativeReduction)(JNIEnv *, jobject, jlong h) {
  return state(h)->chain.limiterGainReductionDb();
}
}

// ---- DSD → PCM (DoP de entrada, float a 88,2 kHz). Un cruce JNI por bloque desde el hilo de Media3. ----
#include "dsd_to_pcm.h"
#define DSD_FN(name) Java_app_ondara_core_dsp_NativeDsdToPcm_##name
static DsdToPcm *dsd(jlong h) { return reinterpret_cast<DsdToPcm *>(h); }
extern "C" {
JNIEXPORT jlong JNICALL DSD_FN(nativeCreate)(JNIEnv *, jobject, jint channels, jint dsdRate) {
  try {
    auto d = std::make_unique<DsdToPcm>();
    if (!d->configure(channels, dsdRate)) return 0;
    return reinterpret_cast<jlong>(d.release());
  } catch (...) {
    return 0;
  }
}
JNIEXPORT jint JNICALL DSD_FN(nativeProcess)(JNIEnv *env, jobject, jlong h, jobject input, jint pos, jint frames,
                                             jobject output, jint offset, jint capacity) {
  auto in = static_cast<uint8_t *>(env->GetDirectBufferAddress(input)) + pos;
  auto out = reinterpret_cast<float *>(static_cast<uint8_t *>(env->GetDirectBufferAddress(output)) + offset);
  return dsd(h)->processDop(in, frames, out, capacity);
}
JNIEXPORT jint JNICALL DSD_FN(nativeMaxOutput)(JNIEnv *, jobject, jlong h, jint frames) { return dsd(h)->maxOutput(frames); }
JNIEXPORT void JNICALL DSD_FN(nativeReset)(JNIEnv *, jobject, jlong h) { dsd(h)->reset(); }
JNIEXPORT void JNICALL DSD_FN(nativeDelete)(JNIEnv *, jobject, jlong h) { delete dsd(h); }
}
