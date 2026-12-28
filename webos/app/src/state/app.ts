// Estado global de la interfaz con señales de Preact: cambiar una señal solo vuelve a pintar quien la lee.
import { signal, computed, effect } from '@preact/signals';
import { load, save } from '../platform/storage';
import { decide, FrameSampler, type GovernorState, type Tier, type TierSetting } from '../perf/tier';

export type Route = 'now' | 'home' | 'search' | 'videos' | 'library' | 'settings';

export const route = signal<Route>('home');
export const webOSVersion = signal(22);

// ---- Niveles visuales ----
export const tierSetting = signal<TierSetting>(load<TierSetting>('tierSetting', 'auto'));
const governor = signal<GovernorState>(load<GovernorState>('tierAuto', { tier: 'medio', goodWindows: 0, badWindows: 0 }));
export const effectiveTier = computed<Tier>(() => (tierSetting.value === 'auto' ? governor.value.tier : tierSetting.value));
/** Mientras se ve un vídeo se apagan los efectos ocultos (regla del encargo). */
export const videoOnScreen = signal(false);

effect(() => { save('tierSetting', tierSetting.value); });
effect(() => {
  const el = document.documentElement;
  el.dataset.tier = effectiveTier.value;
  el.dataset.video = videoOnScreen.value ? '1' : '0';
});

export const sampler = new FrameSampler((win) => {
  if (tierSetting.value !== 'auto') return;
  const next = decide(governor.value, win, webOSVersion.value);
  if (next.tier !== governor.value.tier) save('tierAuto', { ...next, goodWindows: 0, badWindows: 0 });
  governor.value = next;
  lastWindow.value = { ...win, at: Date.now() };
});
export const lastWindow = signal<{ frames: number; janky: number; at: number } | null>(null);

/** Fija el nivel del gobernador (prueba del primer inicio). */
export function setAutoTier(tier: Tier) {
  governor.value = { tier, goodWindows: 0, badWindows: 0 };
  save('tierAuto', governor.value);
}

/** Para Ajustes y Diagnóstico: el nivel que eligió el gobernador. */
export const autoTier = computed(() => governor.value.tier);

// ---- Avisos breves ----
export interface Notice { id: number; text: string; kind: 'info' | 'error' }
export const notices = signal<Notice[]>([]);
let noticeId = 0;
export function notify(text: string, kind: Notice['kind'] = 'info', ms = 4000) {
  const n = { id: ++noticeId, text, kind };
  notices.value = [...notices.value.slice(-2), n];
  setTimeout(() => { notices.value = notices.value.filter((x) => x.id !== n.id); }, ms);
}

// ---- Reproducción (se conecta en la fase 3) ----
export const isPlaying = signal(false);
export const hasQueue = signal(false);
