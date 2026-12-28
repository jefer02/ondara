// Acceso a la plataforma webOS sin webOSTV.js: PalmServiceBridge (Luna), webOSSystem/PalmSystem y eventos propios.
const w = window as any;
const live = new Set<unknown>();

export const isWebOS = (): boolean => typeof w.PalmServiceBridge === 'function';

/** Llamada Luna. Con `onEvent` se suscribe (respuestas sucesivas); la promesa se resuelve con la primera respuesta final. */
export function luna<T = any>(uri: string, params: Record<string, unknown> = {}, timeoutMs = 30000): Promise<T> {
  return new Promise((resolve, reject) => {
    if (!isWebOS()) { reject(new Error('Esto no es un televisor webOS')); return; }
    const bridge = new w.PalmServiceBridge();
    live.add(bridge);
    let done = false;
    const end = () => { done = true; live.delete(bridge); clearTimeout(timer); try { bridge.cancel(); } catch { /* nada */ } };
    const timer = setTimeout(() => { if (!done) { end(); reject(new Error('El televisor no respondió')); } }, timeoutMs);
    bridge.onservicecallback = (msg: string) => {
      if (done) return;
      let r: any;
      try { r = JSON.parse(msg); } catch { end(); reject(new Error('Respuesta ilegible')); return; }
      end();
      if (r && r.returnValue === false) reject(Object.assign(new Error(r.errorText || 'Error del televisor'), { code: r.errorCode }));
      else resolve(r);
    };
    bridge.call(uri, JSON.stringify(params));
  });
}

/** Suscripción Luna: llama a `onMessage` con cada respuesta; devuelve la función para cancelarla. */
export function lunaSubscribe(uri: string, params: Record<string, unknown>, onMessage: (r: any) => void): () => void {
  if (!isWebOS()) return () => undefined;
  const bridge = new w.PalmServiceBridge();
  live.add(bridge);
  bridge.onservicecallback = (msg: string) => { try { onMessage(JSON.parse(msg)); } catch { /* nada */ } };
  bridge.call(uri, JSON.stringify({ ...params, subscribe: true }));
  return () => { live.delete(bridge); try { bridge.cancel(); } catch { /* nada */ } };
}

/** Versión de webOS a partir del motor (tabla oficial de LG): 22 → Chromium 87, 23 → 94, 24 → 108, 25 → 120, 26 → 132. */
export function webOSFromChromium(chromium: number): number {
  if (chromium >= 132) return 26;
  if (chromium >= 120) return 25;
  if (chromium >= 108) return 24;
  if (chromium >= 94) return 23;
  if (chromium >= 87) return 22;
  if (chromium >= 79) return 6;
  if (chromium >= 68) return 5;
  return 4;
}

export function chromiumVersion(ua = navigator.userAgent): number {
  const m = /Chrome\/(\d+)/.exec(ua);
  return m ? parseInt(m[1], 10) : 0;
}

export interface DeviceInfo { webOS: number; chromium: number; model?: string; firmware?: string; sdkVersion?: string; memoryGB?: number }

let device: DeviceInfo | null = null;
export async function deviceInfo(): Promise<DeviceInfo> {
  if (device) return device;
  const chromium = chromiumVersion();
  const info: DeviceInfo = { chromium, webOS: webOSFromChromium(chromium), memoryGB: (navigator as any).deviceMemory };
  try {
    const r = await luna('luna://com.webos.service.tv.systemproperty/getSystemInfo', { keys: ['modelName', 'firmwareVersion', 'sdkVersion'] }, 5000);
    info.model = r.modelName;
    info.firmware = r.firmwareVersion;
    info.sdkVersion = r.sdkVersion;
    const major = parseInt(String(r.sdkVersion || ''), 10);
    // sdkVersion: «7.x» = webOS 22, «8.x» = 23, «9.x» = 24, «10.x» = 25 (numeración interna de LG).
    if (major >= 7 && major <= 30) info.webOS = Math.max(info.webOS, major + 15);
  } catch { /* simulador o API no disponible: queda la estimación por el motor */ }
  device = info;
  return info;
}

/** Solo para las pruebas automáticas (compilación de desarrollo): interceptar la salida. */
export const exitHooks: { platformBack: null | (() => void); close: null | (() => void) } = { platformBack: null, close: null };

/** Salir según la norma de LG: en webOS 6+ el sistema pregunta; en ≤ 5 vuelve al inicio. */
export function platformBack() {
  if (exitHooks.platformBack) { exitHooks.platformBack(); return; }
  const sys = w.webOSSystem || w.PalmSystem;
  if (sys && typeof sys.platformBack === 'function') sys.platformBack();
  else window.close();
}

/** Cerrar la app sin preguntar al sistema (después de nuestro propio diálogo). */
export function closeApp() { if (exitHooks.close) exitHooks.close(); else window.close(); }

/** Visibilidad del puntero del Magic Remote. */
export function onCursorVisibility(cb: (visible: boolean) => void) {
  document.addEventListener('cursorStateChange', (e: any) => cb(!!(e.detail && e.detail.visibility)));
}

export function onRelaunch(cb: (params: unknown) => void) {
  document.addEventListener('webOSRelaunch', (e: any) => cb(e.detail));
}
