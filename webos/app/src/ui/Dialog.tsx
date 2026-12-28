import { h } from 'preact';
import { useEffect } from 'preact/hooks';
import { Focusable } from './Focusable';
import { focus } from '../focus/manager';

export interface DialogAction { key: string; label: string; onSelect: () => void }

/** Diálogo modal: atrapa el foco (zona `dialog`) y Atrás lo cierra (`onDismiss`). */
export function Dialog({ title, body, actions, onDismiss }: { title: string; body?: string; actions: DialogAction[]; onDismiss: () => void }) {
  // Al abrir, el foco entra en el diálogo; al cerrar, el gestor lo devuelve a donde estaba (beforeDialog).
  useEffect(() => {
    requestAnimationFrame(() => focus.recover());
    return () => { requestAnimationFrame(() => focus.recover()); };
  }, []);
  return (
    <div class="dialog-scrim" data-zone="dialog" data-dismiss="" ref={(el) => { if (el) (el as any).__dismiss = onDismiss; }}>
      <div class="dialog" role="dialog" aria-modal="true" aria-label={title}>
        <h2 class="dialog-title">{title}</h2>
        {body && <p class="dialog-body">{body}</p>}
        <div class="dialog-actions">
          {actions.map((a, i) => <Focusable key={a.key} fkey={`dlg-${a.key}`} class="button" default={i === 0} onSelect={a.onSelect}>{a.label}</Focusable>)}
        </div>
      </div>
    </div>
  );
}
