import { focus } from '../focus/manager';
import { route, type Route } from '../state/app';

/** Cambia de destino como si se eligiera en la barra lateral: la pantalla nueva recibe el foco al montarse. */
export function navigate(r: Route, focusSidebar = false) {
  if (r === route.value) { if (focusSidebar) focus.focusZone('sidebar'); else focus.focusZone('screen'); return; }
  focus.setScreen(r);
  route.value = r;
  requestAnimationFrame(() => requestAnimationFrame(() => {
    if (focusSidebar) focus.focusZone('sidebar');
    else if (!focus.focusZone('screen')) focus.focusZone('sidebar');
  }));
}
