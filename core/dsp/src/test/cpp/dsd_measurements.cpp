// Mediciones del conversor DSD → PCM (DoP de entrada). Uso: dsd_measurements <paso|rechazo|silencio|dsd128>
#include "dsd_to_pcm.h"

#include <cmath>
#include <cstdio>
#include <cstring>
#include <vector>

using ondara::dsp::DsdToPcm;

namespace {

/** Modulador sigma-delta de 2.º orden (estable con amplitud ≤ 0,5): bits DSD MSB primero, por bytes. */
std::vector<uint8_t> modulate(double freq, double amplitude, int dsdRate, size_t bytes) {
  std::vector<uint8_t> out(bytes);
  double i1 = 0, i2 = 0, y = 0;
  size_t n = 0;
  for (size_t b = 0; b < bytes; ++b) {
    uint8_t byte = 0;
    for (int bit = 7; bit >= 0; --bit, ++n) {
      const double x = amplitude * std::sin(2 * M_PI * freq * double(n) / dsdRate);
      i1 += x - y;
      i2 += i1 - y;
      y = i2 >= 0 ? 1.0 : -1.0;
      if (y > 0) byte |= uint8_t(1u << bit);
    }
    out[b] = byte;
  }
  return out;
}

/** DoP v1.1 estéreo con la misma señal en los dos canales: [nuevo, antiguo, marcador] por muestra. */
std::vector<uint8_t> dop(const std::vector<uint8_t> &dsd) {
  const size_t frames = dsd.size() / 2;
  std::vector<uint8_t> out(frames * 2 * 3);
  for (size_t f = 0; f < frames; ++f)
    for (int ch = 0; ch < 2; ++ch) {
      uint8_t *s = &out[(f * 2 + ch) * 3];
      s[0] = dsd[2 * f + 1];
      s[1] = dsd[2 * f];
      s[2] = (f & 1) ? 0xFA : 0x05;
    }
  return out;
}

std::vector<float> convert(const std::vector<uint8_t> &dopFrames, int dsdRate) {
  DsdToPcm converter;
  if (!converter.configure(2, dsdRate)) return {};
  const int frames = int(dopFrames.size() / 6);
  std::vector<float> out(size_t(converter.maxOutput(frames)) * 2);
  const int n = converter.processDop(dopFrames.data(), frames, out.data(), converter.maxOutput(frames));
  out.resize(size_t(std::max(n, 0)) * 2);
  return out;
}

/** Amplitud de [freq] por proyección seno/coseno sobre un número entero de ciclos del canal [ch]. */
double amplitude(const std::vector<float> &pcm, int ch, double freq, size_t skip, size_t count) {
  double s = 0, c = 0;
  for (size_t i = 0; i < count; ++i) {
    const double v = pcm[(skip + i) * 2 + ch], w = 2 * M_PI * freq * double(skip + i) / DsdToPcm::kOutputRate;
    s += v * std::sin(w);
    c += v * std::cos(w);
  }
  return 2 * std::sqrt(s * s + c * c) / double(count);
}

double rms(const std::vector<float> &pcm, size_t skip, size_t count) {
  double sum = 0;
  for (size_t i = 0; i < count; ++i) sum += double(pcm[(skip + i) * 2]) * pcm[(skip + i) * 2];
  return std::sqrt(sum / double(count));
}

double db(double ratio) { return 20 * std::log10(ratio); }

constexpr int kDsd64 = 2822400;
constexpr size_t kSkip = 4096;
constexpr size_t kCount = 88200;  // 1 s: número entero de ciclos de 1 kHz y de 30 kHz

int check(bool ok, const char *what, double value, const char *unit) {
  std::printf("%-44s %10.2f %s  %s\n", what, value, unit, ok ? "OK" : "FALLO");
  return ok ? 0 : 1;
}

int passband(int dsdRate) {
  const size_t bytes = (kSkip + kCount + 64) * size_t(dsdRate / DsdToPcm::kOutputRate) / 8;
  const auto pcm = convert(dop(modulate(1000, 0.5, dsdRate, bytes)), dsdRate);
  if (pcm.size() / 2 < kSkip + kCount) return check(false, "salida", double(pcm.size()), "muestras");
  const double left = amplitude(pcm, 0, 1000, kSkip, kCount), right = amplitude(pcm, 1, 1000, kSkip, kCount);
  int fails = check(std::fabs(db(left / 0.5)) < 0.05, "1 kHz a −6 dBFS: error de ganancia", db(left / 0.5), "dB");
  fails += check(left == right, "canales idénticos con la misma señal", db(left / right), "dB");
  return fails;
}

}  // namespace

int main(int argc, char **argv) {
  const char *test = argc > 1 ? argv[1] : "";
  if (!std::strcmp(test, "paso")) return passband(kDsd64);
  if (!std::strcmp(test, "dsd128")) return passband(2 * kDsd64);
  if (!std::strcmp(test, "rechazo")) {
    int fails = 0;
    for (double freq : {24000.0, 30000.0, 40000.0}) {
      const size_t bytes = (kSkip + kCount + 64) * size_t(kDsd64 / DsdToPcm::kOutputRate) / 8;
      const auto pcm = convert(dop(modulate(freq, 0.5, kDsd64, bytes)), kDsd64);
      const double tone = amplitude(pcm, 0, freq, kSkip, kCount);
      char what[64];
      std::snprintf(what, sizeof what, "tono de %.0f kHz rechazado", freq / 1000);
      fails += check(db(tone / 0.5) <= -100, what, db(tone / 0.5), "dB");
    }
    return fails;
  }
  if (!std::strcmp(test, "silencio")) {
    const std::vector<uint8_t> idle((kSkip + kCount) * 32 / 8, 0x69);
    const auto pcm = convert(dop(idle), kDsd64);
    return check(db(rms(pcm, kSkip, kCount)) < -100, "patrón de silencio 0x69 (RMS)", db(rms(pcm, kSkip, kCount)), "dBFS");
  }
  std::fprintf(stderr, "uso: %s paso|dsd128|rechazo|silencio\n", argv[0]);
  return 2;
}
