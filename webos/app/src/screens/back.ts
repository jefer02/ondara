// Qué hace Atrás (pura, se prueba en Node). Igual que Android TV (backAction en TvRoot.kt) más la norma de LG:
// en la pantalla inicial con la barra lateral, salir. Si suena música, Ondara pregunta antes (al salir se detiene);
// si no, se usa platformBack(): webOS 6+ muestra su propio «¿Salir?» y webOS 5 o anterior va al inicio de la TV.
export type BackResult = 'dismiss' | 'screen' | 'sidebar' | 'home' | 'confirm-exit' | 'platform-exit';

export function backAction(s: { dialogOpen: boolean; screenHandled: boolean; zone: 'sidebar' | 'screen' | 'dialog'; route: string; playing: boolean }): BackResult {
  if (s.dialogOpen) return 'dismiss';
  if (s.screenHandled) return 'screen';
  if (s.zone === 'screen') return 'sidebar';
  if (s.route !== 'home') return 'home';
  return s.playing ? 'confirm-exit' : 'platform-exit';
}

/** Pila de manejadores de Atrás de las pantallas (p. ej. cerrar el teclado de Buscar). Devuelven true si lo usaron. */
const handlers: (() => boolean)[] = [];
export function pushBackHandler(fn: () => boolean): () => void {
  handlers.push(fn);
  return () => { const i = handlers.lastIndexOf(fn); if (i >= 0) handlers.splice(i, 1); };
}
export function runScreenBack(): boolean {
  for (let i = handlers.length - 1; i >= 0; i--) if (handlers[i]()) return true;
  return false;
}
