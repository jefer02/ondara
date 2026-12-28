import { h, render } from 'preact';
import { useState } from 'preact/hooks';
import { Shell } from './screens/Shell';
import { Intro, initialTier } from './screens/Intro';
import { Settings } from './screens/Settings';
import { Upcoming } from './screens/Upcoming';
import { FocusLab } from './dev/FocusLab';
import { load, save } from './platform/storage';
import { chromiumVersion, deviceInfo, webOSFromChromium } from './platform/webos';
import { setAutoTier, webOSVersion, type Route } from './state/app';
import './theme/tokens.css';
import './theme/app.css';

declare const __DEV__: boolean;

function screenFor(r: Route) {
  switch (r) {
    case 'settings': return <Settings />;
    case 'home': return __DEV__ && location.hash === '#lab'
      ? <FocusLab />
      : <Upcoming icon="Home" title="Inicio" body="Aquí verás tus recomendaciones de YouTube Music, lo último que escuchaste y novedades." />;
    case 'search': return <Upcoming icon="Search" title="Buscar" body="Podrás buscar canciones, álbumes, artistas y videos con el mando o escribiendo desde el teléfono." />;
    case 'videos': return <Upcoming icon="Video" title="Videos" body="Videos musicales a pantalla completa, hasta 1080p." />;
    case 'library': return <Upcoming icon="Library" title="Biblioteca" body="Tus favoritos, listas e historial guardados en este televisor." />;
    default: return <Upcoming icon="Headphones" title="Reproduciendo" body="El reproductor de música con letra y cola." />;
  }
}

function App() {
  const [introDone, setIntroDone] = useState(load<boolean>('introDone', false));
  if (!introDone) {
    return <Intro onDone={(r) => {
      // El gobernador empieza en el nivel de la prueba; luego sigue midiendo (regla: empezar en Medio y ajustar).
      setAutoTier(initialTier(r.frames, r.janky, webOSVersion.value));
      save('introProbe', { frames: r.frames, janky: r.janky, at: Date.now() });
      save('introDone', true);
      setIntroDone(true);
    }} />;
  }
  return <Shell screen={screenFor} />;
}

async function start() {
  if (__DEV__) {
    // Ganchos SOLO para las pruebas automáticas en el simulador (no existen en el .ipk de usuario).
    const app = await import('./state/app');
    const fm = await import('./focus/manager');
    const platform = await import('./platform/webos');
    (window as any).__ondara = { app, focus: fm.focus, exitHooks: platform.exitHooks };
  }
  if ((window as any).__ONDARA_UNSUPPORTED__) return;
  // Se pinta ya con la versión deducida del motor; getSystemInfo (que en el simulador no responde) la afina después.
  webOSVersion.value = webOSFromChromium(chromiumVersion());
  document.documentElement.dataset.webos = String(webOSVersion.value);
  render(<App />, document.getElementById('root')!);
  deviceInfo().then((info) => { webOSVersion.value = info.webOS; document.documentElement.dataset.webos = String(info.webOS); });
  (window as any).__ONDARA_STARTED__ = true;
}

start();
