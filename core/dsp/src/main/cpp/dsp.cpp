#include "dsp.h"
#include <algorithm>
#include <cmath>
#include <cstring>
namespace ondara::dsp {
int bytes(Encoding e) {
  return e == Encoding::INT16 ? 2 : e == Encoding::INT24_PACKED ? 3 : 4;
}
static bool valid(Encoding e, int bits) {
  if (e == Encoding::FLOAT32)
    return bits == 32;
  return int(e) >= 0 && int(e) < 4 && bits >= 1 &&
         bits <= (e == Encoding::INT24_IN_32 ? 24 : bytes(e) * 8);
}
bool DspChain::configure(const DspConfig &config) {
  const auto &c = config;
  if (c.inRate < 8000 || c.outRate < 8000 || c.inRate > 768000 ||
      c.outRate > 768000 || c.channels < 1 || c.channels > 32 ||
      !valid(c.inEncoding, c.inValidBits) ||
      !valid(c.outEncoding, c.outValidBits) ||
      !(c.ceilingDbtp >= -3 && c.ceilingDbtp <= -.1 && c.releaseMs >= 50 &&
        c.releaseMs <= 200) ||
      !std::isfinite(linear(c.preGainDb)) ||
      !(c.volumeDb <= 0 && std::isfinite(c.volumeDb)))
    return false;
  if (!src.configure(c.inRate, c.outRate, c.channels, c.srcQuality))
    return false;
  this->c = config;
  gain.factor = linear(c.preGainDb);
  volume.configure(c.volumeDb);
  // Nunca recortar (principio 4): la ganancia positiva y el SRC (sobrepicos entre
  // muestras de un máster caliente) activan siempre el limitador true-peak.
  enabled = c.preGainDb > 0 || c.limiterEnabled || c.inRate != c.outRate;
  if (enabled)
    limiter.configure(c.outRate, c.channels, c.ceilingDbtp, c.releaseMs);
  quant.configure(c);
  input.resize(256 * c.channels);
  converted.resize(4096 * c.channels);
  tail = 0;
  altered = ending = fromEq = false;
  return true;
}
void DspChain::reset() {
  src.reset();
  if (enabled)
    limiter.reset();
  quant.reset();
  volume.configure(c.volumeDb);
  tail = 0;
  altered = ending = fromEq = false;
}
void DspChain::setVolumeDb(double db) {
  if (db <= 0 && std::isfinite(db)) {
    c.volumeDb = db;
    volume.set(db, c.outRate);
  }
}
bool DspChain::isNeutral() const {
  return gain.factor == 1 && !volume.active() && !enabled &&
         c.inRate == c.outRate && c.inEncoding == c.outEncoding &&
         c.inValidBits == c.outValidBits &&
         (c.dither == Dither::OFF || c.dither == Dither::AUTO ||
          c.outEncoding == Encoding::FLOAT32);
}
// O(b), b ≤ 4. Los bits útiles van alineados a la izquierda en el contenedor
// LE.
static double decode(const uint8_t *in, Encoding e, int bits) {
  if (e == Encoding::FLOAT32) {
    float f;
    std::memcpy(&f, in, 4);
    return f;
  }
  int b = bytes(e);
  uint32_t word = 0;
  for (int i = 0; i < b; ++i)
    word |= uint32_t(in[i]) << (8 * i);
  word = (word << (32 - b * 8)) & (~uint32_t(0) << (32 - bits));
  return int32_t(word) * 0x1p-31;
}
int DspChain::finish(double *data, int n, uint8_t *out, bool flushing) {
  int written = 0;
  for (int i = 0; i < n; ++i) {
    double *x = data + i * c.channels;
    bool changed = gain.factor != 1 || c.inRate != c.outRate ||
                   c.outValidBits < c.inValidBits ||
                   (c.inEncoding == Encoding::FLOAT32 &&
                    c.outEncoding != Encoding::FLOAT32);
    // Un bloque double puede proceder de un EQ en bypass. Conserva el PCM que
    // ya cae exactamente en la rejilla del destino.
    if (fromEq && !changed && !flushing) {
      for (int ch = 0; ch < c.channels && !changed; ++ch) {
        if (c.outEncoding == Encoding::FLOAT32)
          changed = double(float(x[ch])) != x[ch];
        else {
          double scaled = std::ldexp(x[ch], c.outValidBits - 1);
          changed = std::round(scaled) != scaled || x[ch] >= 1 || x[ch] < -1;
        }
      }
    }
    if (volume.active())
      changed |= volume.apply(x, c.channels);
    if (enabled) {
      changed = limiter.apply(x, changed);
      if (!flushing)
        tail = std::min(tail + 1, limiter.latencyFrames());
      if (!limiter.ready())
        continue;
    }
    bool noise = c.outEncoding != Encoding::FLOAT32 &&
                 c.dither != Dither::OFF &&
                 (c.dither != Dither::AUTO || changed);
    altered |= changed || noise;
    for (int ch = 0; ch < c.channels; ++ch) {
      quant.write(x[ch], ch, noise, out);
      out += bytes(c.outEncoding);
    }
    ++written;
  }
  return written;
}
// O(n·c·t), sin asignaciones. Capacidad insuficiente: -1 antes de consumir.
int DspChain::process(const uint8_t *pcm, const double *dbl, int n,
                      uint8_t *out, int cap) {
  if (ending || n < 0 || cap < 0 ||
      int64_t(cap) * c.inRate < int64_t(n) * c.outRate)
    return -1;
  int inSize = bytes(c.inEncoding), outSize = c.channels * bytes(c.outEncoding);
  if (pcm && isNeutral()) {
    std::memmove(out, pcm, size_t(n) * outSize);
    return n;
  }
  fromEq = dbl != nullptr;
  auto rawDouble = reinterpret_cast<const uint8_t *>(dbl);
  int written = 0, produced = 0;
  for (int pos = 0; pos < n;) {
    int frames =
        std::min({256, n - pos, int(int64_t(4096) * c.inRate / c.outRate)});
    for (int i = 0; i < frames * c.channels; ++i) {
      if (dbl) {
        std::memcpy(&input[i], rawDouble, sizeof(double));
        rawDouble += sizeof(double);
      } else {
        input[i] = decode(pcm, c.inEncoding, c.inValidBits);
        pcm += inSize;
      }
    }
    gain.apply(input.data(), frames * c.channels);
    int count = frames;
    double *samples = input.data();
    if (c.inRate != c.outRate) {
      int limit =
          int((int64_t(pos + frames) * c.outRate + c.inRate - 1) / c.inRate);
      samples = converted.data();
      count = src.processBlock(input.data(), frames, samples,
                               std::min(4096, limit - produced));
      if (count < 0)
        return -1;
    }
    produced += count;
    written += finish(samples, count, out + size_t(written) * outSize);
    pos += frames;
  }
  return written;
}
// O(n·c·t). Inyecta ceros hasta que salga el último fotograma real del retardo.
int DspChain::drain(uint8_t *out, int cap) {
  if (cap <= 0)
    return 0;
  ending = true;
  int written = 0, stride = c.channels * bytes(c.outEncoding);
  while (written < cap) {
    int got = src.drain(converted.data(), std::min(4096, cap - written));
    if (got < 0)
      return -1;
    if (got) {
      written += finish(converted.data(), got, out + size_t(written) * stride);
      continue;
    }
    if (!tail)
      break;
    std::fill_n(input.data(), c.channels, 0.);
    int released =
        finish(input.data(), 1, out + size_t(written) * stride, true);
    written += released;
    tail -= released;
  }
  return written;
}
} // namespace ondara::dsp
