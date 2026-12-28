// Un único sistema de foco para flechas y Magic Remote. Reglas:
// - siempre hay un solo elemento seleccionado y visible (atributo `data-f`; no una clase, porque Preact reescribe
//   `class` al volver a pintar y la borraría); si desaparece, se recupera solo;
// - el foco vive en «zonas» (barra lateral, pantalla, diálogo). Un diálogo abierto atrapa el foco;
// - cada pantalla recuerda su último elemento (por `data-fkey`) y lo recupera al volver;
// - pasar el puntero mueve el foco; pulsar una flecha sigue desde ahí sin perder el sitio.
// No re-renderiza nada: cambia una clase en el DOM. Los componentes escuchan `tvfocus` si necesitan reaccionar.
import { pick, scrollToShow, type Box, type Direction } from './geometry';

export const FOCUSABLE = '[data-fkey]';

type Zone = 'sidebar' | 'screen' | 'dialog';

export interface FocusEventDetail { key: string; zone: Zone; pointer: boolean }

const rect = (el: Element): Box => {
  const r = el.getBoundingClientRect();
  return { x: r.left, y: r.top, w: r.width, h: r.height };
};

function visible(el: HTMLElement): boolean {
  if (el.offsetParent === null && getComputedStyle(el).position !== 'fixed') return false;
  const r = el.getBoundingClientRect();
  return r.width > 0 && r.height > 0;
}

class FocusManager {
  current: HTMLElement | null = null;
  pointerMode = false;
  private memory = new Map<string, string>(); // pantalla → última clave
  private screenId = '';
  private lastPointerMove = 0;
  private lastPointer = { x: -1, y: -1 };
  /** Lo que tenía el foco antes de abrir un diálogo: vuelve ahí al cerrarlo. */
  private beforeDialog: HTMLElement | null = null;
  /** Visibilidad del puntero del Magic Remote (cursorStateChange). Oculto: se ignora el ratón. */
  cursorVisible = true;
  private recoverScheduled = false;
  /** Pantalla actual: se usa para la memoria de foco. */
  setScreen(id: string) { this.screenId = id; }

  private zoneOf(el: Element | null): Zone {
    const z = el && (el.closest('[data-zone]') as HTMLElement | null);
    return ((z && z.dataset.zone) as Zone) || 'screen';
  }

  private root(zone: Zone): HTMLElement | null {
    return document.querySelector(`[data-zone="${zone}"]`);
  }

  /** Zona activa: si hay un diálogo abierto, solo él. */
  activeZoneRoot(): HTMLElement | null {
    const dialogs = document.querySelectorAll<HTMLElement>('[data-zone="dialog"]');
    return dialogs.length ? dialogs[dialogs.length - 1] : null;
  }

  candidates(scope: ParentNode): HTMLElement[] {
    return Array.prototype.filter.call(scope.querySelectorAll(FOCUSABLE), (el: HTMLElement) => !el.hasAttribute('data-fdisabled') && visible(el)) as HTMLElement[];
  }

  focus(el: HTMLElement | null, opts: { pointer?: boolean; scroll?: boolean } = {}): boolean {
    if (!el) return false;
    if (this.current === el) { this.pointerMode = !!opts.pointer; el.setAttribute('data-f', ''); return true; }
    if (this.current) this.current.removeAttribute('data-f');
    if (this.zoneOf(el) === 'dialog' && this.current && this.zoneOf(this.current) !== 'dialog') this.beforeDialog = this.current;
    this.current = el;
    el.setAttribute('data-f', '');
    this.pointerMode = !!opts.pointer;
    const zone = this.zoneOf(el);
    const key = el.dataset.fkey || '';
    if (zone === 'screen' && this.screenId) this.memory.set(this.screenId, key);
    try { el.focus({ preventScroll: true }); } catch { /* no enfocable de forma nativa */ }
    if (opts.scroll !== false) this.reveal(el, !!opts.pointer);
    el.dispatchEvent(new CustomEvent<FocusEventDetail>('tvfocus', { bubbles: true, detail: { key, zone, pointer: !!opts.pointer } }));
    return true;
  }

  /** Lleva el elemento a la vista moviendo sus contenedores `data-scroll` (solo transform, sin saltos de diseño). */
  reveal(el: HTMLElement, pointer: boolean) {
    // Con el puntero no se desplaza la pantalla bajo el cursor (sería mareante): solo con flechas.
    if (pointer) return;
    let node: HTMLElement | null = el.parentElement;
    while (node) {
      const axis = node.dataset && node.dataset.scroll;
      if (axis === 'x' || axis === 'y') this.scrollContainer(node, el, axis);
      node = node.parentElement;
    }
  }

  private scrollContainer(container: HTMLElement, el: HTMLElement, axis: 'x' | 'y') {
    const viewport = container.parentElement;
    if (!viewport) return;
    const current = Number(container.dataset.offset || 0);
    const vr = viewport.getBoundingClientRect();
    const er = el.getBoundingClientRect();
    const start = axis === 'x' ? er.left - vr.left + current : er.top - vr.top + current;
    const size = axis === 'x' ? er.width : er.height;
    const view = axis === 'x' ? vr.width : vr.height;
    const total = axis === 'x' ? container.scrollWidth : container.scrollHeight;
    const marginStart = Number(container.dataset.marginStart || 0);
    const marginEnd = Number(container.dataset.marginEnd || 0);
    const max = Math.max(0, total - view + marginEnd);
    // Pivote como en Android TV (TvPivotSpec): las columnas solo se mueven si el elemento no se ve entero y entonces
    // lo dejan a una fracción fija de la altura; así mantener la flecha pulsada avanza a ritmo constante.
    const pivot = Number(container.dataset.pivot || 0);
    let next: number;
    if (pivot > 0) {
      const fully = start >= current + marginStart && start + size <= current + view - marginEnd;
      next = fully ? current : Math.max(0, Math.min(max, start - pivot * view));
    } else {
      next = scrollToShow(current, start, size, view, marginStart, marginEnd, max);
    }
    if (next !== current) {
      container.dataset.offset = String(next);
      container.style.transform = axis === 'x' ? `translateX(${-next}px)` : `translateY(${-next}px)`;
      container.dispatchEvent(new CustomEvent('tvscroll', { detail: { offset: next } }));
    }
  }

  move(dir: Direction): boolean {
    const from = this.current && document.contains(this.current) ? this.current : null;
    if (!from) return this.recover();
    const dialog = this.activeZoneRoot();
    const zone = this.zoneOf(from);
    const scope = dialog || this.root(zone) || document.body;
    // Reglas explícitas: data-nav-<dir>="sidebar" | "screen" | "none" | clave de otro elemento.
    const rule = from.dataset[`nav${dir.charAt(0).toUpperCase()}${dir.slice(1)}`];
    if (rule === 'none') return false;
    const cands = this.candidates(scope).filter((c) => c !== from);
    const groupEl = from.closest('[data-fgroup]') as HTMLElement | null;
    const group = groupEl ? groupEl.dataset.fgroup : undefined;
    const best = pick(rect(from), cands.map((el) => {
      const g = el.closest('[data-fgroup]') as HTMLElement | null;
      return { box: rect(el), ref: el, group: g ? g.dataset.fgroup : undefined };
    }), dir, group);
    if (best) return this.focus(best.ref);
    if (dialog) return false;
    // Sin candidato en la zona: cruzar a la otra (izquierda → barra lateral; derecha desde la barra → pantalla).
    if (rule === 'sidebar' || (zone === 'screen' && dir === 'left')) return this.focusZone('sidebar');
    if (rule === 'screen' || (zone === 'sidebar' && dir === 'right')) return this.focusZone('screen');
    return false;
  }

  /** Entra en una zona: en la barra, al destino elegido; en la pantalla, al último elemento recordado o al primero. */
  focusZone(zone: Zone): boolean {
    const root = this.root(zone);
    if (!root) return false;
    const cands = this.candidates(root);
    if (!cands.length) return false;
    if (zone === 'sidebar') {
      const sel = cands.find((c) => c.getAttribute('aria-selected') === 'true');
      return this.focus(sel || cands[0]);
    }
    const remembered = this.memory.get(this.screenId);
    const byKey = remembered ? cands.find((c) => c.dataset.fkey === remembered) : undefined;
    const preferred = byKey || cands.find((c) => c.hasAttribute('data-fdefault')) || cands[0];
    return this.focus(preferred);
  }

  focusKey(key: string): boolean {
    const el = document.querySelector<HTMLElement>(`[data-fkey="${CSS.escape(key)}"]`);
    return el ? this.focus(el) : false;
  }

  /** El elemento con foco desapareció (lista nueva, diálogo cerrado): diálogo → pantalla → barra lateral. */
  recover(): boolean {
    const dialog = this.activeZoneRoot();
    if (dialog) {
      const c = this.candidates(dialog);
      return this.focus(c.find((x) => x.hasAttribute('data-fdefault')) || c[0] || null);
    }
    const back = this.beforeDialog;
    this.beforeDialog = null;
    if (back && document.contains(back) && visible(back)) return this.focus(back);
    return this.focusZone('screen') || this.focusZone('sidebar');
  }

  /** Comprueba en el siguiente fotograma que el foco sigue en el documento y es visible. */
  scheduleCheck() {
    if (this.recoverScheduled) return;
    this.recoverScheduled = true;
    requestAnimationFrame(() => {
      this.recoverScheduled = false;
      const dialog = this.activeZoneRoot();
      const cur = this.current;
      const lost = !cur || !document.contains(cur) || !visible(cur) || (dialog && !dialog.contains(cur));
      if (lost) this.recover();
    });
  }

  zone(): Zone { return this.zoneOf(this.current); }

  // ---- Puntero (Magic Remote) ----
  /**
   * Solo cuenta un movimiento real: Chromium repite `mouseover`/`mousemove` sin moverse cuando el DOM cambia bajo
   * un cursor quieto, y eso robaría el foco a las flechas. Con el cursor oculto (tras pulsar una flecha) se ignora.
   */
  onPointerMove(e: { clientX: number; clientY: number; target: EventTarget | null }) {
    // Un movimiento real siempre muestra el cursor en webOS; uno «falso» llega con las mismas coordenadas.
    if (e.clientX === this.lastPointer.x && e.clientY === this.lastPointer.y) return;
    this.cursorVisible = true;
    const first = this.lastPointer.x < 0;
    this.lastPointer = { x: e.clientX, y: e.clientY };
    if (first) return; // la primera posición conocida no es un movimiento
    const el = e.target instanceof Element ? (e.target.closest(FOCUSABLE) as HTMLElement | null) : null;
    if (!el || el.hasAttribute('data-fdisabled')) return;
    const dialog = this.activeZoneRoot();
    if (dialog && !dialog.contains(el)) return;
    this.lastPointerMove = Date.now();
    this.focus(el, { pointer: true });
  }

  pointerRecently(): boolean { return Date.now() - this.lastPointerMove < 1500; }
}

export const focus = new FocusManager();
