#pragma once
#include <cstdint>
#include <vector>

namespace ondara::dsp {

/**
 * DSD → PCM float a 88,2 kHz para las rutas que no pueden llevar DSD (Android, DAC sin DoP). La entrada son
 * fotogramas DoP v1.1 (24 bits empaquetados LE por canal: marcador, byte DSD antiguo, byte DSD nuevo; MSB primero).
 *
 * Diezmado en tres fases, todo en double:
 *  1. FIR de 96 tomas a la frecuencia DSD, ÷8, con tablas por byte (12 consultas por salida en vez de 96 MAC);
 *  2. medias bandas de 31 tomas ÷2 hasta 176,4 kHz (una en DSD64, dos en DSD128…);
 *  3. FIR Kaiser de 301 tomas ÷2 → 88,2 kHz: banda de paso hasta 20 kHz, ≥ 100 dB por encima de 24 kHz.
 * Ninguna fase pliega energía sobre 0–24 kHz (cada banda eliminada empieza antes de su frecuencia de pliegue).
 *
 * Ganancia: bit 1 → +1, bit 0 → −1, así que el 0 dB de SACD (modulación del 50 %) sale a −6 dBFS.
 * `configure` reserva; `process` no asigna ni bloquea. O(n·(12 + 31·e + 301)) por canal, e = medias bandas.
 */
class DsdToPcm {
 public:
  static constexpr int kOutputRate = 88200;

  /** [dsdRate] = 2 822 400 · 2^k (DSD64, DSD128, DSD256). */
  bool configure(int channels, int dsdRate);

  /** Devuelve fotogramas float escritos, o −1 si no caben en [capacity]. */
  int processDop(const uint8_t *in, int frames, float *out, int capacity);

  void reset();

  int channels() const { return channels_; }

  /** Fotogramas de salida que producen [frames] DoP como máximo. */
  int maxOutput(int frames) const;

 private:
  struct Fir2 {
    std::vector<double> taps, history;
    int pos = 0;
    bool odd = false;
    void init(const std::vector<double> &h);
    /** Empuja una muestra; devuelve true y escribe [y] cada dos. */
    bool push(double x, double &y);
    void clear();
  };
  struct Channel {
    uint8_t bytes[16] = {};
    int head = 0;
    std::vector<Fir2> halves;
    Fir2 last;
  };

  void pushByte(Channel &c, uint8_t byte, float *out, int &written, int ch);

  int channels_ = 0;
  int stage1Bytes_ = 0;
  int halfBands_ = 0;
  std::vector<double> table_;  // [stage1Bytes_][256]
  std::vector<Channel> state_;
};

}  // namespace ondara::dsp
