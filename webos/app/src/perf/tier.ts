// Niveles visuales Alto / Medio / Bajo. Se empieza en Medio y el gobernador sube o baja según los tirones medidos
// con requestAnimationFrame mientras hay animaciones (tras cada tecla). Ajustes permite fijarlo a mano.
export type Tier = 'alto' | 'medio' | 'bajo';
export type TierSetting = 'auto' | Tier;

export const TIERS: Tier[] = ['bajo', 'medio', 'alto'];

export interface FrameWindow { frames: number; janky: number }

/** Un fotograma «con tirón» dura más de 1,5 veces lo esperado a 60 Hz (25 ms). */
export const JANK_MS = 25;

export interface GovernorState { tier: Tier; goodWindows: number; badWindows: number }

/**
 * Decisión pura tras una ventana de medida:
 * - más de un 8 % de tirones en 2 ventanas seguidas → bajar un nivel;
 * - menos de un 2 % en 4 ventanas seguidas → subir un nivel (Alto solo con webOS 24 o posterior, como pide la tabla).
 * Ventanas con pocos fotogramas (< 30) no cuentan.
 */
export function decide(state: GovernorState, win: FrameWindow, webOS: number): GovernorState {
  if (win.frames < 30) return state;
  const pct = (win.janky / win.frames) * 100;
  let { tier, goodWindows, badWindows } = state;
  if (pct > 8) { badWindows++; goodWindows = 0; } else if (pct < 2) { goodWindows++; badWindows = 0; } else { goodWindows = 0; badWindows = 0; }
  const idx = TIERS.indexOf(tier);
  if (badWindows >= 2 && idx > 0) return { tier: TIERS[idx - 1], goodWindows: 0, badWindows: 0 };
  const maxIdx = webOS >= 24 ? 2 : 1;
  if (goodWindows >= 4 && idx < maxIdx) return { tier: TIERS[idx + 1], goodWindows: 0, badWindows: 0 };
  return { tier, goodWindows, badWindows };
}

/** Mide fotogramas durante `ms` tras pedírselo (cada tecla o transición alarga la ventana). Sin tecla, no mide. */
export class FrameSampler {
  private until = 0;
  private last = 0;
  private running = false;
  private win: FrameWindow = { frames: 0, janky: 0 };
  constructor(private onWindow: (w: FrameWindow) => void, private windowFrames = 120) {}

  poke(ms = 1200) {
    this.until = Math.max(this.until, performance.now() + ms);
    if (!this.running) { this.running = true; this.last = 0; requestAnimationFrame(this.step); }
  }

  private step = (t: number) => {
    if (this.last) {
      const d = t - this.last;
      // Pausas largas (pestaña oculta, app en segundo plano) no son tirones.
      if (d < 500) { this.win.frames++; if (d > JANK_MS) this.win.janky++; }
    }
    this.last = t;
    if (this.win.frames >= this.windowFrames) { this.onWindow(this.win); this.win = { frames: 0, janky: 0 }; }
    if (t < this.until) requestAnimationFrame(this.step);
    else this.running = false;
  };
}
