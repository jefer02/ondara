#include "dsp.h"
#include <algorithm>
#include <cassert>
#include <chrono>
#include <cmath>
#include <complex>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <new>
#include <numeric>
#include <random>
#include <string>
using namespace ondara::dsp;
using V = std::vector<double>;
using C = std::complex<double>;
constexpr double pi = 3.14159265358979323846;
static bool counting = false;
static size_t allocations = 0;
extern "C" {
void *__real_malloc(size_t);
void *__real_calloc(size_t, size_t);
void *__real_realloc(void *, size_t);
void *__wrap_malloc(size_t n) {
  allocations += counting;
  return __real_malloc(n);
}
void *__wrap_calloc(size_t n, size_t w) {
  allocations += counting;
  return __real_calloc(n, w);
}
void *__wrap_realloc(void *p, size_t n) {
  allocations += counting;
  return __real_realloc(p, n);
}
}
void *operator new(size_t n) {
  allocations += counting;
  if (auto p = __real_malloc(n ? n : 1))
    return p;
  throw std::bad_alloc();
}
void *operator new[](size_t n) { return ::operator new(n); }
void operator delete(void *p) noexcept { std::free(p); }
void operator delete[](void *p) noexcept { std::free(p); }
void operator delete(void *p, size_t) noexcept { std::free(p); }
void operator delete[](void *p, size_t) noexcept { std::free(p); }
static void metric(const char *name, double value, const char *criterion,
                   bool ok) {
  std::cout << "MEDICION | " << name << " | " << value << " | " << criterion
            << " | " << (ok ? "OK" : "FALLA") << std::endl;
  assert(ok);
}
static double db(double x) { return 20 * std::log10(x); }
static V tone(int rate, int frames, double hz, double level, double phase = 0) {
  V x(frames);
  for (int i = 0; i < frames; ++i)
    x[i] = linear(level) * std::sin(2 * pi * hz * i / rate + phase);
  return x;
}
// FNV-1a, O(n). También se comparan todos los bytes.
static uint64_t hash(const std::vector<uint8_t> &x) {
  uint64_t h = 14695981039346656037ULL;
  for (auto v : x)
    h = (h ^ v) * 1099511628211ULL;
  return h;
}
static void neutro() {
  for (auto e : {Encoding::INT16, Encoding::INT24_PACKED, Encoding::INT24_IN_32,
                 Encoding::INT32}) {
    DspConfig c;
    c.inEncoding = c.outEncoding = e;
    c.inValidBits = c.outValidBits =
        e == Encoding::INT24_IN_32 ? 24 : 8 * bytes(e);
    DspChain chain;
    assert(chain.configure(c) && chain.isNeutral());
    int n = c.inRate * 10, w = bytes(e);
    std::vector<uint8_t> x(n * w * 2), y(x.size());
    std::mt19937 rng(808);
    auto sine = tone(c.inRate, n, 440, -8);
    for (int i = 0; i < n * 2; ++i) {
      uint32_t word =
          uint32_t(int32_t((sine[i / 2] + int32_t(rng()) * 0x1p-32) * 0x1p31));
      word &= ~uint32_t(0) << (32 - c.inValidBits);
      for (int j = 0; j < w; ++j)
        x[i * w + j] = word >> (8 * (4 - w + j));
    }
    assert(chain.processPcm(x.data(), n, y.data(), n) == n);
    V exact(n * 2);
    for (size_t i = 0; i < exact.size(); ++i) {
      uint32_t word = 0;
      for (int j = 0; j < w; ++j)
        word |= uint32_t(x[i * w + j]) << (8 * (4 - w + j));
      exact[i] = int32_t(word) * 0x1p-31;
    }
    assert(x == y && chain.processDouble(exact.data(), n, y.data(), n) == n);
    const char *names[] = {"INT16", "INT24_PACKED", "INT24_IN_32", "INT32"};
    metric(("Nulo PCM y double " + std::string(names[int(e)])).c_str(), x == y,
           "bytes y FNV-1a idénticos",
           x == y && hash(x) == hash(y) && !chain.alteredSamples());
  }
}
static V chainFloat(const V &x, double gain, double &reduction) {
  DspConfig c;
  c.channels = 1;
  c.inRate = c.outRate = 48000;
  c.outEncoding = Encoding::FLOAT32;
  c.outValidBits = 32;
  c.preGainDb = gain;
  DspChain chain;
  assert(chain.configure(c));
  std::vector<float> out(x.size());
  auto ptr = reinterpret_cast<uint8_t *>(out.data());
  int n = chain.processDouble(x.data(), x.size(), ptr, x.size());
  int m = chain.drain(ptr + n * 4, x.size() - n);
  assert(n + m == int(x.size()) && chain.drain(ptr, 1) == 0);
  reduction = chain.limiterGainReductionDb();
  return V(out.begin(), out.end());
}
static double energy(const V &x) {
  double s = 0;
  for (double v : x)
    s += v * v;
  return s;
}
static void ganancia() {
  auto x = tone(48000, 48000, 1000, -10);
  double gr;
  auto y = chainFloat(x, 6, gr);
  double g = 10 * std::log10(energy(y) / energy(x));
  metric("Preamp (dB)", g, "6 ± 0,001", std::abs(g - 6) < .001);
  metric("Reducción (dB)", gr, "= 0", gr == 0);
  DspConfig cfg;
  cfg.channels = 1;
  cfg.limiterEnabled = true;
  DspChain chain;
  assert(chain.configure(cfg));
  std::array<int16_t, 5> input{23, -74, 750, 408, 1024}, output{};
  auto in = reinterpret_cast<uint8_t *>(input.data());
  auto out = reinterpret_cast<uint8_t *>(output.data());
  assert(chain.processPcm(in, 5, out, 4) == -1);
  assert(chain.processPcm(in, 5, out, 5) == 0);
  for (int i = 0; i < 5; ++i)
    assert(chain.drain(out + 2 * i, 1) == 1);
  assert(chain.drain(out, 1) == 0 && output == input &&
         !chain.alteredSamples());
  chain.reset();
  SoftwareVolume vol;
  vol.configure(0);
  vol.set(-6, 48000);
  double previous = 1;
  for (int i = 0; i < 480; ++i) {
    double frame = 1;
    vol.apply(&frame, 1);
    assert(frame < previous && previous - frame < .002);
    previous = frame;
  }
  assert(previous == linear(-6));
  vol.set(0, 48000);
  for (int i = 0; i < 480; ++i) {
    double frame = 1;
    vol.apply(&frame, 1);
  }
  assert(!vol.active());
}
// Reconstrucción independiente ×16 Lanczos, 96 muestras por fase, extensión por
// cero. O(16·t·n).
static double truePeak(const V &x) {
  constexpr int r = 48;
  V padded(x.size() + 4 * r);
  std::copy(x.begin(), x.end(), padded.begin() + 2 * r);
  double peak = 0;
  for (int p = 0; p < 16; ++p) {
    double coeff[2 * r];
    double sum = 0;
    for (int j = 0; j < 2 * r; ++j) {
      double t = j - r + 1 - p / 16.;
      auto sinc = [](double z) {
        return z == 0 ? 1. : std::sin(pi * z) / (pi * z);
      };
      sum += (coeff[j] = sinc(t) * sinc(t / r));
    }
    for (size_t i = 0; i + 2 * r <= padded.size(); ++i) {
      double v = 0;
      for (int j = 0; j < 2 * r; ++j)
        v += coeff[j] * padded[i + j];
      peak = std::max(peak, std::abs(v / sum));
    }
  }
  return peak;
}
static void limitador() {
  std::mt19937 rng(11);
  std::array<double, 12> octavas{};
  for (int k = 0; k < 3; ++k) {
    auto x = tone(48000, 24000, k == 2 ? 12000 : 1000, -3, k == 2 ? pi / 4 : 0);
    if (k == 1) {
      for (size_t i = 0; i < x.size(); ++i) {
        int band = std::min(11, __builtin_ctz(unsigned(i + 1)));
        octavas[band] = int32_t(rng()) * 0x1p-31;
        x[i] = std::accumulate(octavas.begin(), octavas.end(), 0.) / 8;
        if (i % 3503 == 0)
          x[i] += .8;
      }
    }
    double gr;
    auto y = chainFloat(x, 12, gr);
    double peak = db(truePeak(y));
    metric((std::string("True peak ×16 ") +
            std::array<const char *, 3>{"1 kHz", "ruido rosa", "fs/4 a 45°"}[k])
               .c_str(),
           peak, "≤ −1 dBTP", peak <= -1 && gr > 0);
  }
}
// Cooley-Tukey radix-2 iterativa, O(n log n).
static void fft(std::vector<C> &a) {
  int n = a.size();
  for (int i = 1, j = 0; i < n; ++i) {
    int b = n / 2;
    for (; j & b; b /= 2)
      j ^= b;
    j ^= b;
    if (i < j)
      std::swap(a[i], a[j]);
  }
  for (int w = 2; w <= n; w *= 2)
    for (int j = 0; j < w / 2; ++j) {
      C rot = std::polar(1., -2 * pi * j / w);
      for (int i = j; i < n; i += w) {
        auto t = rot * a[i + w / 2];
        a[i + w / 2] = a[i] - t;
        a[i] += t;
      }
    }
}
static V resample(int ir, int dest, double frequency) {
  auto x = tone(ir, 2 * ir, frequency, -1);
  V y(2 * dest);
  Resampler src;
  assert(src.configure(ir, dest, 1, Quality::VERY_HIGH));
  int n = src.process(x.data(), x.size(), y.data(), y.size());
  assert(n >= 0);
  while (n < int(y.size())) {
    int m = src.drain(y.data() + n, y.size() - n);
    assert(m > 0);
    n += m;
  }
  return y;
}
static void src() {
  for (int rate : {96000, 88200}) {
    auto y = resample(44100, rate, 1000);
    // Proyección ortogonal en un segundo coherente del centro de la señal.
    double s = 0, c = 0, err = 0;
    auto ref = tone(rate, rate, 1000, 0),
         quad = tone(rate, rate, 1000, 0, pi / 2);
    for (int i = 0; i < rate; ++i) {
      s += ref[i] * y[i + rate / 2];
      c += quad[i] * y[i + rate / 2];
    }
    s *= 2. / rate;
    c *= 2. / rate;
    for (int i = 0; i < rate; ++i)
      err += std::pow(y[i + rate / 2] - s * ref[i] - c * quad[i], 2);
    double thdn = db(std::sqrt(2 * err / (rate * (s * s + c * c))));
    metric(("THD+N 44100 → " + std::to_string(rate)).c_str(), thdn, "< −140 dB",
           thdn < -140);
  }
  auto y = resample(44100, 96000, 20000);
  int n = 65536;
  std::vector<C> a(n);
  double sum = 0;
  for (int i = 0; i < n; ++i) {
    double w = std::pow(std::sin(pi * i / n), 10);
    sum += w;
    a[i] = y[i + 48000] * w;
  }
  fft(a);
  double peak = 0;
  for (int k = std::ceil(22050. * n / 96000); k <= n / 2; ++k)
    peak = std::max(peak, std::abs(a[k]) * 2 / sum);
  metric("Imagen 22,05–48 kHz (dBc)", db(peak) + 1, "< −150 dBc",
         db(peak) + 1 < -150);
  for (int frequency : {22051, 22100, 22500, 24000, 30000, 42000, 47000}) {
    y = resample(96000, 44100, frequency);
    double power = 0;
    for (int i = 22050; i < 66150; ++i)
      power += y[i] * y[i];
    double alias = db(std::sqrt(2 * power / 44100)) + 1;
    metric(("Residuo de " + std::to_string(frequency) + " Hz (dBc)").c_str(),
           alias, "≤ −175 dBc", alias <= -175);
  }
}
// Periodogramas coherentes de 10 ms, promediados en potencia. O(b·n).
struct Spectrum {
  double spur, correlation, band;
};
static Spectrum spectrum(int rate, Dither mode, bool truncado = false) {
  int w = rate / 100, blocks = 512, n = w * blocks;
  auto x = tone(rate, n, 1000, -100, .013);
  V err(n);
  DspConfig c;
  c.inRate = c.outRate = rate;
  c.dither = mode;
  c.channels = 1;
  DspChain chain;
  assert(chain.configure(c));
  std::vector<int16_t> pcm(n);
  assert(chain.processDouble(x.data(), n,
                             reinterpret_cast<uint8_t *>(pcm.data()), n) == n);
  double cross = 0;
  for (int i = 0; i < n; ++i) {
    // Descartar bits bajos de PCM firmado equivale a floor, incluso bajo cero.
    double value = truncado ? std::floor(x[i] * 32768) : pcm[i];
    err[i] = value / 32768. - x[i];
    cross += err[i] * x[i];
  }
  V powers(55);
  for (int k = 16; k <= 54; ++k) {
    double coeff = 2 * std::cos(2 * pi * k / w);
    for (int p = 0; p < n; p += w) {
      double a = 0, b = 0;
      for (int j = 0; j < w; ++j) {
        double t = err[p + j] + coeff * a - b;
        b = a;
        a = t;
      }
      powers[k] += a * a + b * b - coeff * a * b;
    }
  }
  double spur = -1000;
  for (int k : {20, 30, 40, 50}) {
    V neighbors;
    for (int j = k - 4; j <= k + 4; ++j)
      if (j != k)
        neighbors.push_back(powers[j]);
    std::sort(neighbors.begin(), neighbors.end());
    spur =
        std::max(spur, 10 * std::log10(powers[k] /
                                       ((neighbors[3] + neighbors[4]) * .5)));
  }
  return {spur, cross / std::sqrt(energy(err) * energy(x)),
          std::accumulate(powers.begin() + 20, powers.begin() + 51, 0.)};
}
static void dither() {
  for (int rate : {44100, 48000}) {
    auto flat = spectrum(rate, Dither::TPDF),
         shaped = spectrum(rate, Dither::TPDF_SHAPED);
    metric("Armónicos 2–5 respecto a mediana vecina (dB)", flat.spur, "≤ +3 dB",
           flat.spur <= 3);
    metric("Correlación error/señal", flat.correlation, "valor absoluto < 0,01",
           std::abs(flat.correlation) < .01);
    double change = 10 * std::log10(shaped.band / flat.band);
    metric(("Ruido conformado 2–5 kHz a " + std::to_string(rate)).c_str(),
           change, "< 0 dB respecto a TPDF", change < 0);
  }
  auto control = spectrum(48000, Dither::OFF, true);
  metric("Control negativo truncado (dB)", control.spur, "> +3 dB",
         control.spur > 3);
}
static void carga(bool memoria) {
  DspConfig c;
  c.outRate = 96000;
  c.preGainDb = 6;
  c.dither = Dither::TPDF;
  DspChain chain;
  assert(chain.configure(c));
  std::vector<int16_t> x(2048), y(4460);
  std::mt19937 rng(42);
  for (auto &v : x)
    v = int16_t(rng());
  constexpr int blocks = 512;
  allocations = 0;
  auto start = std::chrono::steady_clock::now();
  counting = memoria;
  for (int b = 0; b < blocks; ++b)
    assert(chain.processPcm(reinterpret_cast<uint8_t *>(x.data()), 1024,
                            reinterpret_cast<uint8_t *>(y.data()), 2230) >= 0);
  counting = false;
  double sec =
      std::chrono::duration<double>(std::chrono::steady_clock::now() - start)
          .count();
  if (memoria)
    metric("Asignaciones en process desde el primer bloque", allocations, "= 0",
           allocations == 0);
  else {
    double percent = 100 * sec * 44100 / (blocks * 1024);
    metric("Tiempo por bloque / tiempo real (%)", percent,
           "< 20 % en este host", percent < 20);
  }
}
int main(int argc, char **argv) {
  std::string which = argc > 1 ? argv[1] : "";
  std::cout << "# Mediciones DSP v7\n\n";
  std::ifstream cpu("/proc/cpuinfo");
  std::string line;
  while (std::getline(cpu, line))
    if (line.find("model name") == 0) {
      std::cout << "CPU del host: " << line.substr(line.find(':') + 1)
                << "\n\n";
      break;
    }
  std::cout << "Tipo | Medición | Valor | Criterio | Estado\n--- | --- | ---: "
               "| --- | ---\n";
  if (which.empty() || which == "neutro")
    neutro();
  if (which.empty() || which == "ganancia")
    ganancia();
  if (which.empty() || which == "limitador")
    limitador();
  if (which.empty() || which == "src")
    src();
  if (which.empty() || which == "dither")
    dither();
  if (which.empty() || which == "rendimiento")
    carga(false);
  if (which.empty() || which == "memoria")
    carga(true);
}
