// Navegación espacial pura (sin DOM): elige el siguiente elemento con foco a partir de rectángulos.
// Se prueba en Node (tests/focus-geometry.test.ts).

export type Direction = 'left' | 'right' | 'up' | 'down';

export interface Box { x: number; y: number; w: number; h: number }

export interface Candidate<T = unknown> { box: Box; ref: T; group?: string }

const cx = (b: Box) => b.x + b.w / 2;
const cy = (b: Box) => b.y + b.h / 2;

/** ¿Está `b` en la dirección `dir` respecto de `a`? Se admite un pequeño solape (las tarjetas escalan con el foco). */
export function isInDirection(a: Box, b: Box, dir: Direction, slack = 4): boolean {
  switch (dir) {
    case 'left': return b.x + b.w <= a.x + slack && cx(b) < cx(a);
    case 'right': return b.x >= a.x + a.w - slack && cx(b) > cx(a);
    case 'up': return b.y + b.h <= a.y + slack && cy(b) < cy(a);
    default: return b.y >= a.y + a.h - slack && cy(b) > cy(a);
  }
}

/** Solape (en píxeles) de las proyecciones en el eje perpendicular a la dirección. */
function overlap(a: Box, b: Box, dir: Direction): number {
  if (dir === 'left' || dir === 'right') return Math.max(0, Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y));
  return Math.max(0, Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x));
}

/**
 * Puntuación (menor es mejor): distancia en el eje de avance + distancia perpendicular penalizada.
 * Los que se solapan en el eje perpendicular (misma fila o columna) ganan siempre a los que no.
 */
export function score(a: Box, b: Box, dir: Direction): number {
  const horizontal = dir === 'left' || dir === 'right';
  const along = horizontal
    ? (dir === 'right' ? b.x - (a.x + a.w) : a.x - (b.x + b.w))
    : (dir === 'down' ? b.y - (a.y + a.h) : a.y - (b.y + b.h));
  const across = horizontal ? Math.abs(cy(a) - cy(b)) : Math.abs(cx(a) - cx(b));
  const aligned = overlap(a, b, dir) > 0;
  return (aligned ? 0 : 100000) + Math.max(0, along) + across * (aligned ? 0.3 : 2);
}

/**
 * Mejor candidato en `dir` desde `from`. Con `group` (una fila), izquierda/derecha prefieren seguir dentro del grupo:
 * así al final de una fila no se salta a la tarjeta de otra fila que esté un poco más a la derecha.
 */
export function pick<T>(from: Box, candidates: Candidate<T>[], dir: Direction, group?: string): Candidate<T> | null {
  let pool = candidates.filter((c) => isInDirection(from, c.box, dir));
  if (group && (dir === 'left' || dir === 'right')) {
    const same = pool.filter((c) => c.group === group);
    if (same.length) pool = same;
    else if (candidates.some((c) => c.group === group)) return null; // fin de la fila: no se salta a otra
  }
  let best: Candidate<T> | null = null;
  let bestScore = Infinity;
  for (const c of pool) {
    const s = score(from, c.box, dir);
    if (s < bestScore) { bestScore = s; best = c; }
  }
  return best;
}

/** Desplazamiento necesario para que [start, start+size) quede dentro de [0, viewport) con márgenes. */
export function scrollToShow(current: number, start: number, size: number, viewport: number, marginStart: number, marginEnd: number, max: number): number {
  const visibleStart = current + marginStart;
  const visibleEnd = current + viewport - marginEnd;
  let next = current;
  if (start < visibleStart) next = start - marginStart;
  else if (start + size > visibleEnd) next = start + size - viewport + marginEnd;
  return Math.max(0, Math.min(max, next));
}
