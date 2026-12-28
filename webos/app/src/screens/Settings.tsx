import { h } from 'preact';
import { Focusable } from '../ui/Focusable';
import { Icon } from '../ui/Icon';
import { autoTier, effectiveTier, tierSetting, webOSVersion } from '../state/app';
import type { TierSetting } from '../perf/tier';
import { APP_VERSION, BUILD_ID } from '../version';

const TIER_LABEL: Record<string, string> = { auto: 'Automático', alto: 'Alto', medio: 'Medio', bajo: 'Bajo' };
const TIER_HELP: Record<string, string> = {
  auto: 'Empieza en Medio y sube o baja según los tirones que mide mientras usas la app.',
  alto: 'Color animado, brillo del foco y transiciones completas. Para webOS 24 o posterior.',
  medio: 'Degradado fijo, escala y opacidad. Sin desenfoque.',
  bajo: 'Fondo sólido, foco con borde y transiciones mínimas.',
};

/** Ajustes. Fase 1: efectos visuales y «Acerca de». Las demás secciones llegan con sus fases. */
export function Settings() {
  const options: TierSetting[] = ['auto', 'alto', 'medio', 'bajo'];
  return (
    <div class="page">
      <div class="column" data-scroll="y" data-pivot="0.25" data-margin-start="54" data-margin-end="54">
        <h1 class="page-title">Ajustes</h1>
        <section class="settings-section">
          <h2 class="section-title">Efectos visuales</h2>
          <p class="section-help">Ahora: {TIER_LABEL[effectiveTier.value]}{tierSetting.value === 'auto' ? ` (elegido por la app; webOS ${webOSVersion.value})` : ''}</p>
          <div class="option-list" role="radiogroup" aria-label="Efectos visuales">
            {options.map((o, i) => (
              <Focusable key={o} fkey={`tier-${o}`} class={`option ${tierSetting.value === o ? 'checked' : ''}`} role="radio" default={i === 0}
                selected={tierSetting.value === o} onSelect={() => { tierSetting.value = o; }}>
                <span class="option-text">
                  <span class="option-label">{TIER_LABEL[o]}{o === 'auto' ? ` · ahora ${TIER_LABEL[autoTier.value]}` : ''}</span>
                  <span class="option-help">{TIER_HELP[o]}</span>
                </span>
                {tierSetting.value === o && <Icon name="Check" size={48} />}
              </Focusable>
            ))}
          </div>
        </section>
        <section class="settings-section">
          <h2 class="section-title">Acerca de</h2>
          <Focusable fkey="about" class="option static">
            <span class="option-text">
              <span class="option-label">Ondara TV para LG · versión {APP_VERSION} (beta)</span>
              <span class="option-help">Software libre con licencia GPL-3.0. Código: github.com/jefer02/ondara · compilación {BUILD_ID}</span>
            </span>
          </Focusable>
          <Focusable fkey="credits" class="option static">
            <span class="option-text">
              <span class="option-label">Créditos</span>
              <span class="option-help">Preact (MIT), youtubei.js (MIT), @noble/curves y @noble/hashes (MIT), node-fetch (MIT), multicast-dns (MIT). Tipos Inter y Space Grotesk (OFL).</span>
            </span>
          </Focusable>
        </section>
      </div>
    </div>
  );
}
