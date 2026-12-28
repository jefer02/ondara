import { h } from 'preact';
import { Focusable } from './Focusable';
import { Artwork } from './Artwork';

export type CardSize = 'square' | 'wide' | 'video';

/**
 * Tarjeta de portada como TvCard de Android: con foco escala 1,06 desde el centro, borde plata (y brillo en Alto) y el
 * título pasa de gris a blanco. Solo cambia esta tarjeta al moverse el foco (una clase CSS).
 */
export function Card({ fkey, title, subtitle, artwork, size = 'square', round, badge, onSelect }: {
  fkey: string; title: string; subtitle?: string; artwork?: string; size?: CardSize; round?: boolean; badge?: string; onSelect: () => void;
}) {
  return (
    <Focusable fkey={fkey} class={`card card-${size}${round ? ' round' : ''}`} label={subtitle ? `${title}, ${subtitle}` : title} onSelect={onSelect}>
      <div class="card-art focus-frame">
        <Artwork src={artwork} size={size} />
        {badge && <span class="card-badge">{badge}</span>}
      </div>
      <div class="card-title">{title}</div>
      {subtitle && <div class="card-subtitle">{subtitle}</div>}
    </Focusable>
  );
}
