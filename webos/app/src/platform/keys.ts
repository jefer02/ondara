// Códigos del mando de LG (mando normal y Magic Remote). Atrás llega como 461 porque appinfo.json pide
// disableBackHistoryAPI: la app decide qué hace Atrás.
export const KEY = {
  LEFT: 37, UP: 38, RIGHT: 39, DOWN: 40, OK: 13, BACK: 461,
  PLAY: 415, PAUSE: 19, PLAY_PAUSE: 179, STOP: 413, REWIND: 412, FAST_FORWARD: 417,
  RED: 403, GREEN: 404, YELLOW: 405, BLUE: 406,
  CH_UP: 33, CH_DOWN: 34,
} as const;

export type Action =
  | { type: 'move'; dir: 'left' | 'right' | 'up' | 'down' }
  | { type: 'ok' } | { type: 'back' }
  | { type: 'media'; cmd: 'play' | 'pause' | 'toggle' | 'stop' | 'rewind' | 'forward' }
  | { type: 'page'; dir: 'up' | 'down' };

/** Traduce una tecla a una acción. Escape y Retroceso sirven de Atrás en el PC (pruebas). */
export function actionFor(e: { keyCode: number; key?: string }): Action | null {
  switch (e.keyCode) {
    case KEY.LEFT: return { type: 'move', dir: 'left' };
    case KEY.RIGHT: return { type: 'move', dir: 'right' };
    case KEY.UP: return { type: 'move', dir: 'up' };
    case KEY.DOWN: return { type: 'move', dir: 'down' };
    case KEY.OK: return { type: 'ok' };
    case KEY.BACK: case 27: case 8: return { type: 'back' };
    case KEY.PLAY: return { type: 'media', cmd: 'play' };
    case KEY.PAUSE: return { type: 'media', cmd: 'pause' };
    case KEY.PLAY_PAUSE: return { type: 'media', cmd: 'toggle' };
    case KEY.STOP: return { type: 'media', cmd: 'stop' };
    case KEY.REWIND: return { type: 'media', cmd: 'rewind' };
    case KEY.FAST_FORWARD: return { type: 'media', cmd: 'forward' };
    case KEY.CH_UP: return { type: 'page', dir: 'up' };
    case KEY.CH_DOWN: return { type: 'page', dir: 'down' };
    default: return null;
  }
}
