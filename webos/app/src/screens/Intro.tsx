import { h } from 'preact';
import { useEffect } from 'preact/hooks';
import { JANK_MS, type Tier } from '../perf/tier';

export const PROBE_MS = 2400;
/** Margen antes de medir: los primeros fotogramas cargan fuentes e imágenes y no dicen nada del televisor. */
export const WARMUP_MS = 600;

/** Nivel inicial a partir de la prueba: se empieza en Medio; muchos tirones → Bajo; fluida en webOS 24+ → Alto. */
export function initialTier(frames: number, janky: number, webOS: number): Tier {
  if (frames < 20) return 'bajo';
  const pct = (janky / frames) * 100;
  if (pct > 8) return 'bajo';
  if (pct < 2 && webOS >= 24) return 'alto';
  return 'medio';
}

/**
 * Primer inicio, como TvIntro de Android: la marca sobre un fondo vivo que **es** la prueba corta de animación
 * (degradado que se mueve y tarjetas que escalan, solo transform y opacity). Mide los fotogramas reales.
 */
export function Intro({ onDone }: { onDone: (r: { frames: number; janky: number }) => void }) {
  useEffect(() => {
    let frames = 0;
    let janky = 0;
    let last = 0;
    let raf = 0;
    const start = performance.now() + WARMUP_MS;
    const step = (t: number) => {
      if (t >= start) {
        if (last) { frames++; if (t - last > JANK_MS) janky++; }
        last = t;
      }
      if (t - start < PROBE_MS) raf = requestAnimationFrame(step);
      else onDone({ frames, janky });
    };
    raf = requestAnimationFrame(step);
    return () => cancelAnimationFrame(raf);
  }, []);
  return (
    <div class="intro" role="status">
      <div class="intro-glow" />
      <div class="intro-cards" aria-hidden="true">{[0, 1, 2, 3, 4].map((i) => <div key={i} class="intro-card" style={{ animationDelay: `${i * -400}ms` }} />)}</div>
      <div class="intro-brand">
        <img src="img/mark.svg" width={192} height={192} alt="" />
        <h1>Ondara</h1>
        <p>Preparando la app para este televisor</p>
      </div>
    </div>
  );
}
