#include "dsd_to_pcm.h"

#include <algorithm>
#include <cmath>

namespace ondara::dsp {
namespace {

constexpr int kDsd64 = 2822400;
constexpr int kStage1Taps = 96;     // 12 bytes
constexpr int kHalfBandTaps = 31;
constexpr int kFinalTaps = 301;  // banda de transición 20,2–23,9 kHz
constexpr double kBeta = 10.06;     // Kaiser para 100 dB: 0,1102 · (100 − 8,7)

double besselI0(double x) {
  double sum = 1, term = 1;
  for (int k = 1; k < 64; ++k) {
    term *= (x / (2 * k)) * (x / (2 * k));
    sum += term;
    if (term < sum * 1e-17) break;
  }
  return sum;
}

/** Paso bajo de fase lineal (sinc con ventana de Kaiser), [cutoff] en ciclos por muestra, ganancia 1 en continua. */
std::vector<double> lowPass(int taps, double cutoff) {
  std::vector<double> h(taps);
  const double mid = (taps - 1) / 2.0, norm = besselI0(kBeta);
  double sum = 0;
  for (int n = 0; n < taps; ++n) {
    const double t = n - mid, r = t / mid;
    const double sinc = t == 0 ? 2 * cutoff : std::sin(2 * M_PI * cutoff * t) / (M_PI * t);
    h[n] = sinc * besselI0(kBeta * std::sqrt(std::max(0.0, 1 - r * r))) / norm;
    sum += h[n];
  }
  for (auto &v : h) v /= sum;
  return h;
}

}  // namespace

void DsdToPcm::Fir2::init(const std::vector<double> &h) {
  taps = h;
  history.assign(2 * h.size(), 0.0);
  pos = 0;
  odd = false;
}

void DsdToPcm::Fir2::clear() {
  std::fill(history.begin(), history.end(), 0.0);
  pos = 0;
  odd = false;
}

bool DsdToPcm::Fir2::push(double x, double &y) {
  const int n = static_cast<int>(taps.size());
  pos = pos == 0 ? n - 1 : pos - 1;
  history[pos] = history[pos + n] = x;  // ventana contigua, la más nueva primero
  odd = !odd;
  if (odd) return false;
  const double *w = history.data() + pos;
  double acc = 0;
  for (int k = 0; k < n; ++k) acc += taps[k] * w[k];
  y = acc;
  return true;
}

bool DsdToPcm::configure(int channels, int dsdRate) {
  if (channels < 1 || channels > 8 || dsdRate < kDsd64 || dsdRate % kDsd64) return false;
  int ratio = dsdRate / kDsd64;
  if (ratio & (ratio - 1)) return false;
  int halves = 1;  // DSD64: 352,8 → 176,4 kHz
  while (ratio > 1) {
    ratio /= 2;
    ++halves;
  }
  channels_ = channels;
  halfBands_ = halves;
  stage1Bytes_ = kStage1Taps / 8;
  // Fase 1 (÷8): corte en la mitad de su frecuencia de salida; elimina lo que se plegaría sobre 0–24 kHz.
  const auto h1 = lowPass(kStage1Taps, 1.0 / 16);
  table_.assign(size_t(stage1Bytes_) * 256, 0.0);
  for (int k = 0; k < stage1Bytes_; ++k)
    for (int b = 0; b < 256; ++b) {
      double v = 0;
      // Byte k desde el más nuevo; el bit menos significativo es el más reciente (DSD va MSB primero).
      for (int j = 0; j < 8; ++j) v += h1[8 * k + j] * (((b >> j) & 1) ? 1.0 : -1.0);
      table_[size_t(k) * 256 + b] = v;
    }
  const auto half = lowPass(kHalfBandTaps, 0.25);
  const auto last = lowPass(kFinalTaps, 22050.0 / 176400.0);
  state_.assign(channels, Channel{});
  for (auto &c : state_) {
    c.halves.assign(halfBands_, Fir2{});
    for (auto &f : c.halves) f.init(half);
    c.last.init(last);
  }
  reset();
  return true;
}

void DsdToPcm::reset() {
  for (auto &c : state_) {
    std::fill(std::begin(c.bytes), std::end(c.bytes), 0x69);  // patrón de silencio DSD
    c.head = 0;
    for (auto &f : c.halves) f.clear();
    c.last.clear();
  }
}

int DsdToPcm::maxOutput(int frames) const {
  // Un fotograma DoP lleva 2 bytes por canal → 2 salidas de la fase 1, que cada fase ÷2 reduce a la mitad:
  // 1 / 2^halfBands_ fotogramas de salida por fotograma DoP. Se redondea hacia arriba.
  return (frames >> halfBands_) + 1;
}

void DsdToPcm::pushByte(Channel &c, uint8_t byte, float *out, int &written, int ch) {
  c.head = (c.head + 1) & 15;
  c.bytes[c.head] = byte;
  double x = 0;
  for (int k = 0; k < stage1Bytes_; ++k) x += table_[size_t(k) * 256 + c.bytes[(c.head - k) & 15]];
  for (auto &f : c.halves) {
    double y;
    if (!f.push(x, y)) return;
    x = y;
  }
  double y;
  if (!c.last.push(x, y)) return;
  out[size_t(written) * channels_ + ch] = static_cast<float>(y);
  ++written;
}

int DsdToPcm::processDop(const uint8_t *in, int frames, float *out, int capacity) {
  if (frames < 0 || channels_ == 0) return -1;
  if (maxOutput(frames) > capacity) return -1;
  int produced = 0;
  for (int ch = 0; ch < channels_; ++ch) {
    int written = 0;
    auto &c = state_[ch];
    for (int f = 0; f < frames; ++f) {
      const uint8_t *s = in + (size_t(f) * channels_ + ch) * 3;  // LE: [nuevo, antiguo, marcador]
      pushByte(c, s[1], out, written, ch);
      pushByte(c, s[0], out, written, ch);
    }
    produced = written;  // todos los canales avanzan a la vez
  }
  return produced;
}

}  // namespace ondara::dsp
