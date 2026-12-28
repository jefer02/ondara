// Llamadas Luna desde la app sin webOSTV.js: PalmServiceBridge es lo que esa biblioteca usa por debajo.
const live = new Set<any>(); // referencias para que el recolector no cierre las llamadas en curso

export function isWebOS(): boolean {
  return typeof (window as any).PalmServiceBridge === 'function';
}

export function luna<T = any>(uri: string, params: Record<string, unknown> = {}, onEvent?: (r: any) => void, timeoutMs = 600000): Promise<T> {
  return new Promise((resolve, reject) => {
    const PSB = (window as any).PalmServiceBridge;
    if (!PSB) { reject(new Error('Sin PalmServiceBridge: esto no es un televisor webOS')); return; }
    const bridge = new PSB();
    live.add(bridge);
    let done = false;
    const finish = () => { done = true; live.delete(bridge); clearTimeout(timer); try { bridge.cancel(); } catch { /* nada */ } };
    const timer = setTimeout(() => { if (!done) { finish(); reject(new Error('Luna: sin respuesta en ' + Math.round(timeoutMs / 1000) + ' s')); } }, timeoutMs);
    bridge.onservicecallback = (msg: string) => {
      if (done) return;
      let r: any;
      try { r = JSON.parse(msg); } catch { finish(); reject(new Error('Luna: respuesta ilegible')); return; }
      if (r && r.progreso && onEvent) { onEvent(r.progreso); return; }
      finish();
      if (r && r.returnValue === false) reject(new Error(r.errorText || r.errorMessage || ('error ' + (r.errorCode == null ? '' : r.errorCode))));
      else resolve(r);
    };
    bridge.call(uri, JSON.stringify(params));
  });
}

export const SERVICE = 'luna://app.ondara.lg.fase0.service/';
export const svc = <T = any>(method: string, params: Record<string, unknown> = {}, onEvent?: (r: any) => void) =>
  luna<T>(SERVICE + method, onEvent ? { ...params, subscribe: true } : params, onEvent);
