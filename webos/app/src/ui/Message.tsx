import { h, type ComponentChildren } from 'preact';
import { Icon } from './Icon';
import { Focusable } from './Focusable';
import type { IconName } from '../theme/icons';

export interface MessageAction { key: string; label: string; onSelect: () => void }

/** Estado vacío, error o aviso: icono, título, texto y acciones reales (nunca botones sin función). */
export function Message({ icon, title, body, actions = [], kind = 'info', children }: {
  icon: IconName; title: string; body?: string; actions?: MessageAction[]; kind?: 'info' | 'error'; children?: ComponentChildren;
}) {
  return (
    <div class={`message ${kind}`} role={kind === 'error' ? 'alert' : 'status'}>
      <span class="message-icon"><Icon name={icon} size={88} /></span>
      <h2 class="message-title">{title}</h2>
      {body && <p class="message-body">{body}</p>}
      {children}
      {actions.length > 0 && (
        <div class="message-actions" data-fgroup="message-actions">
          {actions.map((a, i) => (
            <Focusable key={a.key} fkey={a.key} class="button" default={i === 0} onSelect={a.onSelect}>{a.label}</Focusable>
          ))}
        </div>
      )}
    </div>
  );
}

/** Siluetas de carga: rectángulos con el tamaño de lo que llegará (sin animación en el nivel Bajo). */
export function Skeleton({ w, h: height, round }: { w: string; h: string; round?: boolean }) {
  return <div class="skeleton" style={{ width: w, height, borderRadius: round ? '50%' : undefined }} aria-hidden="true" />;
}
