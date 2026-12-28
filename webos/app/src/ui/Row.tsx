import { h, type ComponentChildren } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';

/** Ventana de elementos de una fila virtualizada: solo existen en el DOM los visibles y unos pocos de margen. */
export function rowWindow(offset: number, itemW: number, gap: number, viewport: number, count: number, extra = 2): [number, number] {
  const step = itemW + gap;
  const first = Math.max(0, Math.floor(offset / step) - extra);
  const last = Math.min(count - 1, Math.ceil((offset + viewport) / step) + extra);
  return [first, last];
}

/** Desplazamiento con pivote al inicio (TvPivotSpec de Android): el foco queda alineado con el comienzo del contenido. */
export function rowOffsetFor(index: number, itemW: number, gap: number, viewport: number, count: number): number {
  const step = itemW + gap;
  const max = Math.max(0, count * step - gap - viewport);
  return Math.max(0, Math.min(max, index * step));
}

/**
 * Fila horizontal virtualizada para el mando: el foco se mueve con la geometría normal y la fila se desplaza con
 * transform. Los elementos fuera de pantalla no existen en el DOM (memoria constante con listas largas).
 */
export function Row<T>({ id, title, items, itemW, itemH, gap, viewport, render }: {
  id: string; title?: string; items: T[]; itemW: number; itemH: number; gap: number; viewport: number;
  render: (item: T, index: number) => ComponentChildren;
}) {
  const [offset, setOffset] = useState(0);
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current!;
    const onFocus = (e: Event) => {
      const target = e.target as HTMLElement;
      const cell = target.closest('[data-index]') as HTMLElement | null;
      if (!cell || (e as CustomEvent).detail.pointer) return;
      setOffset(rowOffsetFor(Number(cell.dataset.index), itemW, gap, viewport, items.length));
    };
    el.addEventListener('tvfocus', onFocus);
    return () => el.removeEventListener('tvfocus', onFocus);
  }, [itemW, gap, viewport, items.length]);
  const [first, last] = rowWindow(offset, itemW, gap, viewport, items.length);
  const cells = [];
  for (let i = first; i <= last; i++) {
    cells.push(<div key={i} class="row-cell" data-index={i} style={{ transform: `translateX(${i * (itemW + gap)}px)`, width: `${itemW}px` }}>{render(items[i], i)}</div>);
  }
  return (
    <section class="row" ref={ref}>
      {title && <h2 class="row-title">{title}</h2>}
      <div class="row-viewport" style={{ height: `${itemH}px` }}>
        <div class="row-track" data-fgroup={id} data-scroll="virtual" style={{ transform: `translateX(${-offset}px)` }}>{cells}</div>
      </div>
    </section>
  );
}
