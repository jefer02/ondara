#pragma once
#include "soxr.h"
#include <array>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace ondara::dsp {
enum class Encoding { INT16, INT24_PACKED, INT24_IN_32, INT32, FLOAT32 };
enum class Dither { AUTO, TPDF, TPDF_SHAPED, OFF };
enum class Quality { HIGH, VERY_HIGH };
struct DspConfig {
  int inRate = 44100, outRate = 44100, channels = 2;
  Encoding inEncoding = Encoding::INT16, outEncoding = Encoding::INT16;
  int inValidBits = 16, outValidBits = 16;
  double preGainDb = 0, volumeDb = 0;
  bool limiterEnabled = false;
  double ceilingDbtp = -1, releaseMs = 100;
  Dither dither = Dither::AUTO;
  Quality srcQuality = Quality::VERY_HIGH;
};
int bytes(Encoding);
double linear(double db);
class Resampler {
  friend class DspChain;
  int processBlock(const double *, int, double *, int);
  soxr_t handle = nullptr;
  int channels = 0, source = 0, dest = 0;

public:
  Resampler() = default;
  Resampler(const Resampler &) = delete;
  ~Resampler();
  bool configure(int inRate, int outRate, int ch, Quality quality);
  int process(const double *, int frames, double *, int capacity);
  int drain(double *, int capacity);
  void reset();
  int latencyFrames() const;
};
struct Gain {
  double factor = 1;
  void apply(double *x, int samples) const;
};
class SoftwareVolume {
  double current = 1, target = 1, step = 0;
  int remaining = 0;

public:
  void configure(double db) {
    current = target = linear(db);
    remaining = 0;
  }
  void set(double db, int rate);
  bool apply(double *, int channels);
  bool active() const { return current != 1 || remaining; }
};
class TruePeakLimiter {
  static constexpr int taps = 32;
  std::array<std::array<double, taps>, 3> fir{};
  struct Entry {
    int64_t index;
    double gain;
  };
  std::vector<Entry> queue;
  std::vector<uint8_t> changedHistory;
  std::vector<double> history, delay;
  int channels = 0, window = 0, latency = 0, head = 0, count = 0;
  int64_t frame = 0;
  double ceiling = 1, release = 0, gain = 1, minimum = 1;

public:
  void configure(int rate, int ch, double ceilingDb, double releaseMs);
  void reset();
  bool apply(double *x, bool changed);
  double reduction() const;
  int latencyFrames() const { return latency; }
  bool ready() const { return frame > latency; }
};
class Ditherer {
  uint64_t a, b;
  double uniform();

public:
  Ditherer() { reset(); }
  void reset() {
    a = 0xe92f7f48d313979bULL;
    b = 0x103dc8f7aa281cb9ULL;
  }
  double noise() { return uniform() - uniform(); }
};
class Quantizer {
  Ditherer rng;
  std::vector<std::array<double, 16>> history;
  const double *filter = nullptr;
  int taps = 0, width = 0, bits = 0;
  double scale = 1;
  Encoding encoding{};

public:
  void configure(const DspConfig &);
  void reset();
  void write(double x, int ch, bool dither, uint8_t *);
};
class DspChain {
  DspConfig c;
  Gain gain;
  SoftwareVolume volume;
  TruePeakLimiter limiter;
  Resampler src;
  Quantizer quant;
  std::vector<double> input, converted;
  bool enabled = false, altered = false, ending = false, fromEq = false;
  int tail = 0;
  int finish(double *, int, uint8_t *, bool flushing = false);
  int process(const uint8_t *, const double *, int, uint8_t *, int);

public:
  bool configure(const DspConfig &);
  int processPcm(const uint8_t *in, int n, uint8_t *out, int cap) {
    return process(in, nullptr, n, out, cap);
  }
  int processDouble(const double *in, int n, uint8_t *out, int cap) {
    return process(nullptr, in, n, out, cap);
  }
  int drain(uint8_t *, int);
  void reset();
  void setVolumeDb(double db);
  bool isNeutral() const;
  bool alteredSamples() const { return altered; }
  int latencyFrames() const {
    return src.latencyFrames() + (enabled ? limiter.latencyFrames() : 0);
  }
  double limiterGainReductionDb() const {
    return enabled ? limiter.reduction() : 0;
  }
};
} // namespace ondara::dsp
