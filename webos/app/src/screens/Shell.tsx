import { h, type ComponentChildren } from 'preact';
import { useEffect, useState } from 'preact/hooks';
import { Sidebar } from '../ui/Sidebar';
import { Dialog } from '../ui/Dialog';
import { focus } from '../focus/manager';
import { actionFor } from '../platform/keys';
import { closeApp, onCursorVisibility, platformBack } from '../platform/webos';
import { hasQueue, isPlaying, notices, route, sampler, type Route } from '../state/app';
import { backAction, runScreenBack } from './back';
import { navigate } from './nav';

/** Ganchos para que el reproductor (fase 3) reciba las teclas multimedia sin acoplar el Shell. */
export const mediaKeys = { handler: null as null | ((cmd: string) => void) };

/**
 * Raíz: barra lateral + pantalla actual + avisos + diálogo de salida. Las teclas pasan por aquí: flechas al gestor de
 * foco, OK al elemento con foco, Atrás según `backAction`, multimedia al reproductor.
 */
export function Shell({ screen }: { screen: (r: Route) => ComponentChildren }) {
  const [exitDialog, setExitDialog] = useState(false);
  const [pointer, setPointer] = useState(false);
  const current = route.value;

  const go = (r: Route) => navigate(r);

  useEffect(() => {
    focus.setScreen(route.value);
    const onKey = (e: KeyboardEvent) => {
      const a = actionFor(e);
      if (!a) return;
      // Dentro de un campo de texto, izquierda/derecha y Retroceso son para el texto.
      const t = e.target as HTMLElement;
      if (t && t.tagName === 'INPUT' && (a.type === 'move' && (a.dir === 'left' || a.dir === 'right') || e.keyCode === 8)) return;
      e.preventDefault();
      sampler.poke();
      if (a.type === 'move') { setPointer(false); focus.move(a.dir); }
      else if (a.type === 'ok') { if (focus.current && document.contains(focus.current)) focus.current.click(); else focus.recover(); }
      else if (a.type === 'back') onBack();
      else if (a.type === 'media' && mediaKeys.handler) mediaKeys.handler(a.cmd);
    };
    const onBack = () => {
      const dialog = focus.activeZoneRoot();
      const res = backAction({ dialogOpen: !!dialog, screenHandled: !dialog && focus.zone() === 'screen' && runScreenBack(), zone: focus.zone(), route: route.value, playing: isPlaying.value });
      switch (res) {
        case 'dismiss': { const d = dialog as any; if (d && d.__dismiss) d.__dismiss(); break; }
        case 'sidebar': focus.focusZone('sidebar'); break;
        case 'home': navigate('home', true); break;
        case 'confirm-exit': setExitDialog(true); break;
        case 'platform-exit': platformBack(); break;
        default: break;
      }
    };
    const onMove = (e: MouseEvent) => { const before = focus.current; focus.onPointerMove(e); if (focus.current !== before && focus.pointerMode) setPointer(true); };
    const onWheel = (e: WheelEvent) => { e.preventDefault(); sampler.poke(); focus.move(e.deltaY > 0 ? 'down' : 'up'); };
    document.addEventListener('keydown', onKey);
    document.addEventListener('mousemove', onMove);
    document.addEventListener('wheel', onWheel, { passive: false });
    onCursorVisibility((v) => { focus.cursorVisible = v; setPointer(v); });
    // Guardián: tras cada cambio del DOM se comprueba que siga habiendo un único foco visible.
    const mo = new MutationObserver(() => focus.scheduleCheck());
    mo.observe(document.getElementById('root')!, { childList: true, subtree: true });
    requestAnimationFrame(() => { if (!focus.focusZone('screen')) focus.focusZone('sidebar'); });
    return () => { document.removeEventListener('keydown', onKey); document.removeEventListener('mousemove', onMove); document.removeEventListener('wheel', onWheel); mo.disconnect(); };
  }, []);

  useEffect(() => { document.documentElement.classList.toggle('pointer', pointer); }, [pointer]);

  return (
    <div class="shell">
      <main class="screen" data-zone="screen" key={current}>{screen(current)}</main>
      <Sidebar selected={current} hasQueue={hasQueue.value} onSelect={go} />
      <div class="notices" aria-live="polite">
        {notices.value.map((n) => <div key={n.id} class={`notice ${n.kind}`}>{n.text}</div>)}
      </div>
      {exitDialog && (
        <Dialog
          title="¿Salir de Ondara?"
          body="La música se detendrá: webOS no deja que siga sonando con la app cerrada. Al volver, Ondara retomará la cola donde la dejaste."
          actions={[
            { key: 'exit', label: 'Salir', onSelect: () => { setExitDialog(false); closeApp(); } },
            { key: 'stay', label: 'Seguir escuchando', onSelect: () => setExitDialog(false) },
          ]}
          onDismiss={() => setExitDialog(false)}
        />
      )}
    </div>
  );
}
