import { h } from 'preact';
import { ICONS, type IconName } from '../theme/icons';

/** Icono de Ondara (generado desde OndaraIcons.kt). Toma el color del texto (currentColor). */
export function Icon({ name, size = 52, class: cls }: { name: IconName; size?: number; class?: string }) {
  const parts = ICONS[name] || [];
  return (
    <svg class={`icon ${cls || ''}`} width={size} height={size} viewBox="0 0 24 24" aria-hidden="true">
      {parts.map((p, i) => (p.kind === 'fill'
        ? <path key={i} d={p.d} fill="currentColor" fill-rule="evenodd" />
        : <path key={i} d={p.d} fill="none" stroke="currentColor" stroke-width={p.width} stroke-linecap="round" stroke-linejoin="round" />))}
    </svg>
  );
}
