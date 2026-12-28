import { h } from 'preact';
import { useEffect, useRef, useState } from 'preact/hooks';
import { Focusable } from './Focusable';
import { Icon } from './Icon';
import type { IconName } from '../theme/icons';
import type { Route } from '../state/app';

export interface Destination { key: Route; label: string; icon: IconName }

/** Mismos destinos y orden que Android TV (TvRoutes). «Reproduciendo» solo aparece con cola. */
export const DESTINATIONS: Destination[] = [
  { key: 'home', label: 'Inicio', icon: 'Home' },
  { key: 'search', label: 'Buscar', icon: 'Search' },
  { key: 'videos', label: 'Videos', icon: 'Video' },
  { key: 'library', label: 'Biblioteca', icon: 'Library' },
  { key: 'settings', label: 'Ajustes', icon: 'Settings' },
];
export const NOW_PLAYING: Destination = { key: 'now', label: 'Reproduciendo', icon: 'Headphones' };

/**
 * Barra lateral como en Android TV: contraída muestra iconos; con el foco se abre por encima del contenido (solo se
 * animan opacidad y posición, nunca el tamaño). OK cambia de pantalla; derecha vuelve al contenido.
 */
export function Sidebar({ selected, hasQueue, onSelect }: { selected: Route; hasQueue: boolean; onSelect: (r: Route) => void }) {
  const ref = useRef<HTMLElement>(null);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    const el = ref.current!;
    const onFocus = (e: Event) => setOpen((e as CustomEvent).detail.zone === 'sidebar');
    document.addEventListener('tvfocus', onFocus);
    return () => document.removeEventListener('tvfocus', onFocus);
  }, []);
  const items = hasQueue ? [NOW_PLAYING, ...DESTINATIONS] : DESTINATIONS;
  return (
    <nav ref={ref as any} class={`sidebar ${open ? 'open' : ''}`} data-zone="sidebar" aria-label="Navegación">
      <div class="sidebar-veil" />
      <div class="sidebar-col">
        <img class="brand" src="img/mark.svg" width={64} height={64} alt="" />
        <div class="sidebar-items">
          {items.map((d) => (
            <Focusable key={d.key} fkey={`nav-${d.key}`} class={`nav-item ${d.key === selected ? 'selected' : ''}`} role="tab"
              selected={d.key === selected} label={d.label} navRight="screen" onSelect={() => onSelect(d.key)}>
              <span class="nav-pill" />
              <span class="nav-icon"><Icon name={d.icon} /></span>
              <span class="nav-label">{d.label}</span>
            </Focusable>
          ))}
        </div>
      </div>
    </nav>
  );
}
