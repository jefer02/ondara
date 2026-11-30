/* SoX Resampler Library      Copyright (c) 2007-13 robs@users.sourceforge.net
 * Licence for this file: LGPL v2.1                  See LICENCE for details. */

#include <stdlib.h>
#include "filter.h"
#include "fft4g.c"
#include "soxr-config.h"

#if WITH_CR64
/* Ondara: tablas privadas por plan; la reproducción no toca la caché global. */
#include "fft4g.h"
static void * plan(int n) {
  return calloc(1, dft_sc_len(n) * sizeof(double) + dft_br_len(n) * sizeof(int));
}
static void transform(int n, int sign, void * plan, double * data) {
  double * table = plan;
  lsx_rdft(n, sign, data, (int *)(table + dft_sc_len(n)), table);
}
static void nothing(void) {}
static void forward (int length, void * setup, double * H) {transform(length, 1, setup, H);}
static void backward(int length, void * setup, double * H) {transform(length, -1, setup, H);}
static int multiplier(void) {return 2;}
static int flags(void) {return 0;}

typedef void (* fn_t)(void);
fn_t _soxr_rdft64_cb[] = {
  (fn_t)plan,
  (fn_t)plan,
  (fn_t)free,
  (fn_t)forward,
  (fn_t)forward,
  (fn_t)backward,
  (fn_t)backward,
  (fn_t)_soxr_ordered_convolve,
  (fn_t)_soxr_ordered_partial_convolve,
  (fn_t)multiplier,
  (fn_t)nothing,
  (fn_t)malloc,
  (fn_t)calloc,
  (fn_t)free,
  (fn_t)flags,
};
#endif
