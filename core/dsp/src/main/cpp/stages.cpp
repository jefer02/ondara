#include "dsp.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <stdexcept>
namespace ondara::dsp {
constexpr double pi = 3.14159265358979323846;
double linear(double db) { return std::pow(10., db / 20.); }
Resampler::~Resampler() { soxr_delete(handle); }
bool Resampler::configure(int inRate, int outRate, int ch, Quality q) {
  if (inRate < 8000 || outRate < 8000 || inRate > 768000 || outRate > 768000 ||
      ch < 1 || ch > 32)
    return false;
  soxr_delete(handle);
  handle = nullptr;
  channels = ch;
  source = inRate;
  dest = outRate;
  if (source == dest)
    return true;
  auto quality = soxr_quality_spec(q == Quality::HIGH ? SOXR_HQ : SOXR_VHQ,
                                   SOXR_LINEAR_PHASE | SOXR_DOUBLE_PRECISION |
                                       SOXR_HI_PREC_CLOCK);
  if (q == Quality::VERY_HIGH)
    quality.precision = 32;
  quality.passband_end = .99;
  auto io = soxr_io_spec(SOXR_FLOAT64_I, SOXR_FLOAT64_I);
  auto runtime = soxr_runtime_spec(1);
  soxr_error_t error = nullptr;
  handle = soxr_create(source, dest, ch, &error, &io, &quality, &runtime);
  return handle && !error;
}
// O(n·t); limita la ocupación de las FIFO incluso con bloques externos largos.
int Resampler::process(const double *in, int frames, double *out, int cap) {
  if (frames < 0 || cap < 0 || !source ||
      int64_t(cap) * source < int64_t(frames) * dest)
    return -1;
  if (!handle) {
    std::memmove(out, in, size_t(frames) * channels * sizeof(double));
    return frames;
  }
  int done = 0;
  for (int pos = 0; pos < frames;) {
    int n = std::min({256, frames - pos, int(int64_t(4096) * source / dest)});
    int limit = int((int64_t(pos + n) * dest + source - 1) / source);
    int got = processBlock(in + size_t(pos) * channels, n,
                           out + size_t(done) * channels,
                           std::min(4096, limit - done));
    if (got < 0)
      return -1;
    done += got;
    pos += n;
  }
  return done;
}
int Resampler::processBlock(const double *in, int n, double *out, int cap) {
  size_t got = 0;
  if (soxr_process(handle, in, n, nullptr, out, cap, &got))
    return -1;
  return int(got);
}
int Resampler::drain(double *out, int cap) {
  size_t got = 0;
  if (cap <= 0)
    return 0;
  if (handle &&
      soxr_process(handle, nullptr, 0, nullptr, out, std::min(cap, 4096), &got))
    return -1;
  return int(got);
}
void Resampler::reset() {
  if (handle && soxr_clear(handle))
    throw std::runtime_error("Error al reiniciar SRC");
}
int Resampler::latencyFrames() const {
  return handle ? int(std::ceil(std::max(0., soxr_delay(handle)))) : 0;
}
// O(n). El factor incluye ReplayGain y preamp.
void Gain::apply(double *x, int n) const {
  if (factor != 1)
    for (int i = 0; i < n; ++i)
      x[i] *= factor;
}
void SoftwareVolume::set(double db, int rate) {
  target = linear(db);
  remaining = std::max(1, rate / 100);
  step = (target - current) / remaining;
}
// O(c). Un único paso por fotograma en todos los canales.
bool SoftwareVolume::apply(double *x, int ch) {
  if (remaining && !--remaining)
    current = target;
  else if (remaining)
    current += step;
  if (current == 1)
    return false;
  for (int i = 0; i < ch; ++i)
    x[i] *= current;
  return true;
}
void TruePeakLimiter::configure(int rate, int ch, double db, double ms) {
  channels = ch;
  window = std::max(1, int(std::round(rate * .0015)));
  latency = window + taps / 2;
  ceiling = linear(db);
  release = -std::expm1(-1000. / (rate * ms));
  history.resize(ch * 2 * taps);
  changedHistory.resize(latency + 1);
  delay.resize((latency + 1) * ch);
  queue.resize(window + 2);
  for (int p = 1; p < 4; ++p) {
    double sum = 0;
    for (int k = 0; k < taps; ++k) {
      double t = k - (taps / 2 - 1) - p * .25;
      double w = .42 - .5 * std::cos(2 * pi * k / (taps - 1)) +
                 .08 * std::cos(4 * pi * k / (taps - 1));
      sum += (fir[p - 1][k] = w * std::sin(pi * t) / (pi * t));
    }
    for (double &v : fir[p - 1])
      v /= sum;
  }
  reset();
}
void TruePeakLimiter::reset() {
  std::fill(history.begin(), history.end(), 0);
  std::fill(changedHistory.begin(), changedHistory.end(), 0);
  std::fill(delay.begin(), delay.end(), 0);
  frame = head = count = 0;
  gain = minimum = 1;
}
// O(c·4·t). Histórico duplicado para productos contiguos. Deque O(1)
// amortizado.
bool TruePeakLimiter::apply(double *x, bool changed) {
  int h = frame % taps, slot = frame % (latency + 1);
  changedHistory[slot] = changed;
  double peak = 0;
  for (int c = 0; c < channels; ++c) {
    double *row = history.data() + c * 2 * taps;
    row[h] = row[h + taps] = x[c];
    const double *start = row + h + 1;
    peak = std::max(peak, std::abs(start[taps / 2 - 1]));
    for (auto &phase : fir) {
      double v = 0;
      for (int k = 0; k < taps; ++k)
        v += phase[k] * start[k];
      peak = std::max(peak, std::abs(v));
    }
    delay[slot * channels + c] = x[c];
  }
  // Margen de reconstrucción para los máximos entre fases del detector ×4.
  constexpr double betweenPhases = 0.9238795325112867; // cos(π/8)
  double estimatedPeak = peak / betweenPhases;
  double need = estimatedPeak > ceiling ? ceiling / estimatedPeak : 1.;
  int size = int(queue.size());
  if (count && queue[head].index < frame - window) {
    head = (head + 1) % size;
    --count;
  }
  while (count && queue[(head + count - 1) % size].gain >= need)
    --count;
  queue[(head + count) % size] = {frame, need};
  ++count;
  double target = queue[head].gain;
  gain = target < gain ? std::max(target, gain - 1. / window)
                       : gain + release * (target - gain);
  // Una cola exponencial por debajo de la resolución PCM32 ya puede volver al
  // bypass.
  if (target == 1 && 1 - gain < 1e-12)
    gain = 1;
  minimum = std::min(minimum, gain);
  int read = (slot + 1) % (latency + 1);
  for (int c = 0; c < channels; ++c) {
    x[c] = delay[read * channels + c];
    if (gain != 1)
      x[c] *= gain;
  }
  ++frame;
  return gain != 1 || changedHistory[read];
}
double TruePeakLimiter::reduction() const { return -20 * std::log10(minimum); }
// xorshift128+, O(1); 53 bits significativos por uniforme.
double Ditherer::uniform() {
  uint64_t x = a, y = b;
  a = y;
  x ^= x << 23;
  b = x ^ y ^ (x >> 17) ^ (y >> 26);
  return double((b + y) >> 11) * 0x1p-53;
}
static double const lip44[] = {2.033, -2.165, 1.959, -1.590, .6149};
static double const shl48[] = {
    2.3925774097442626953,   -3.4350297451019287109,  3.1853709220886230469,
    -1.8117271661758422852,  -0.20124770700931549072, 1.4759907722473144531,
    -1.7210904359817504883,  0.97746700048446655273,  -0.13790138065814971924,
    -0.38185903429985046387, 0.27421241998672485352,  0.066584214568138122559,
    -0.35223302245140075684, 0.37672343850135803223,  -0.23964276909828186035,
    0.068674825131893157959,
};
// FIR de Lipshitz (44,1 kHz) y Shibata de baja intensidad (48 kHz), tablas de
// SoX.
void Quantizer::configure(const DspConfig &c) {
  encoding = c.outEncoding;
  width = bytes(encoding);
  bits = c.outValidBits;
  scale = std::ldexp(1., bits - 1);
  filter = nullptr;
  taps = 0;
  if (c.dither == Dither::TPDF_SHAPED) {
    if (c.outRate == 44100) {
      filter = lip44;
      taps = 5;
    }
    if (c.outRate == 48000) {
      filter = shl48;
      taps = 16;
    }
  }
  history.resize(c.channels);
  reset();
}
void Quantizer::reset() {
  rng.reset();
  for (auto &h : history)
    h.fill(0);
}
// O(t) con shaping, O(1) en el resto. El error realimentado incluye el dither,
// como en SoX; al saturar se reinicia para que el filtro no se vuelva inestable.
void Quantizer::write(double x, int ch, bool dither, uint8_t *out) {
  if (encoding == Encoding::FLOAT32) {
    float f = float(x);
    std::memcpy(out, &f, 4);
    return;
  }
  auto &h = history[ch];
  double value = x * scale;
  for (int k = 0; k < taps; ++k)
    value -= filter[k] * h[k];
  double rounded = std::round(value + (dither ? rng.noise() : 0));
  double result =
      std::isnan(rounded) ? 0 : std::clamp(rounded, -scale, scale - 1);
  if (taps) {
    std::move_backward(h.begin(), h.begin() + taps - 1, h.begin() + taps);
    h[0] = result == rounded ? result - value : 0;
  }
  uint32_t word = uint32_t(int32_t(result)) << (8 * width - bits);
  for (int i = 0; i < width; ++i)
    out[i] = uint8_t(word >> (8 * i));
}
} // namespace ondara::dsp
