// Genera app/src/theme/tokens.css y tokens.ts desde el tema Ondara de Android (no se copian valores a mano):
// - colores, formas, materiales y tiempos: core/designsystem/src/main/assets/themes/ondara.json
// - medidas de TV: core/tvui (TvTheme.kt: TvSpacing y TvTypography; TvCard.kt: TvCardSize; TvFocus.kt: escala)
// - tiempos de foco y de pantalla: core/domain/.../perf/TvPerformance.kt
// Android TV dibuja en un lienzo de 960 dp de ancho; aquí el lienzo es de 1920 px, así que 1 dp = 2 px.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const repo = join(root, '..');
const read = (p) => readFileSync(join(repo, p), 'utf8');
const DP = 2;

const theme = JSON.parse(read('core/designsystem/src/main/assets/themes/ondara.json'));
const tvTheme = read('core/tvui/src/main/kotlin/app/ondara/core/tvui/TvTheme.kt');
const tvCard = read('core/tvui/src/main/kotlin/app/ondara/core/tvui/TvCard.kt');
const tvFocus = read('core/tvui/src/main/kotlin/app/ondara/core/tvui/TvFocus.kt');
const tvPerf = read('core/domain/src/main/kotlin/app/ondara/core/domain/perf/TvPerformance.kt');
const tvSidebar = read('core/tvui/src/main/kotlin/app/ondara/core/tvui/TvSidebar.kt');

function need(re, text, what) {
  const m = re.exec(text);
  if (!m) throw new Error(`No encuentro ${what} en el código Android: ¿cambió el archivo?`);
  return m;
}
const dpVal = (name) => Number(need(new RegExp(`val ${name}: Dp = ([0-9.]+)\\.dp`), tvTheme, name)[1]);
const spacing = {
  safeH: dpVal('safeHorizontal'), safeV: dpVal('safeVertical'), sidebarCollapsed: dpVal('sidebarCollapsed'),
  sidebarExpanded: dpVal('sidebarExpanded'), rowGap: dpVal('rowGap'), cardGap: dpVal('cardGap'), focusBleed: dpVal('focusBleed'),
};
spacing.contentStart = spacing.sidebarCollapsed + Number(need(/contentStart: Dp = sidebarCollapsed \+ ([0-9.]+)\.dp/, tvTheme, 'contentStart')[1]);

const type = {};
for (const name of ['hero', 'display', 'title', 'headline']) {
  const m = need(new RegExp(`${name} = ${name}\\.size\\(([0-9.]+)\\.sp(?:, ([0-9.]+)f)?\\)`), tvTheme, `tipo ${name}`);
  type[name] = { size: Number(m[1]), line: Number(m[2] || 1.25) };
}
const bodyMin = Number(need(/TV_BODY_MIN_SP = ([0-9.]+)f/, tvTheme, 'TV_BODY_MIN_SP')[1]);
const secMin = Number(need(/TV_SECONDARY_MIN_SP = ([0-9.]+)f/, tvTheme, 'TV_SECONDARY_MIN_SP')[1]);
type.body = { size: bodyMin, line: 1.35 };
type.secondary = { size: Number(need(/secondary = caption\.size\(([0-9.]+)\.sp/, tvTheme, 'secondary')[1]), line: 1.3 };
type.label = { size: secMin, line: 1.3 };

const cards = {};
for (const m of tvCard.matchAll(/(\w+)\(([0-9.]+)\.dp, ([0-9.]+)\.dp\)/g)) cards[m[1].toLowerCase()] = { w: Number(m[2]), h: Number(m[3]) };
if (!cards.square || !cards.video || !cards.wide) throw new Error('No encuentro TvCardSize');

const focusScale = Number(need(/TV_FOCUS_SCALE = ([0-9.]+)f/, tvFocus, 'TV_FOCUS_SCALE')[1]);
const focusBorder = Number(need(/border: Dp = ([0-9.]+)\.dp/, tvFocus, 'borde de foco')[1]);
const glow = { rings: Number(need(/GLOW_RINGS = (\d+)/, tvFocus, 'GLOW_RINGS')[1]), step: Number(need(/GLOW_STEP = ([0-9.]+)f/, tvFocus, 'GLOW_STEP')[1]), alpha: Number(need(/GLOW_ALPHA = ([0-9.]+)f/, tvFocus, 'GLOW_ALPHA')[1]) };
const perf = {
  focusMs: Number(need(/const val FOCUS_MS = (\d+)/, tvPerf, 'FOCUS_MS')[1]),
  focusMsMin: Number(need(/const val FOCUS_MS_MIN = (\d+)/, tvPerf, 'FOCUS_MS_MIN')[1]),
  screenMs: Number(need(/const val SCREEN_MS = (\d+)/, tvPerf, 'SCREEN_MS')[1]),
  screenMsMin: Number(need(/const val SCREEN_MS_MIN = (\d+)/, tvPerf, 'SCREEN_MS_MIN')[1]),
};
const pillOpen = Number(need(/PILL_OPEN = (\d+)/, tvSidebar, 'PILL_OPEN')[1]);

const c = theme.colors.dark;
const px = (dp) => `${Math.round(dp * DP)}px`;
const vars = {
  '--bg': c.background, '--surface': c.surface, '--surface-high': c.surfaceHigh, '--on-bg': c.onBackground,
  '--muted': c.onMuted, '--accent': c.accent, '--on-accent': c.onAccent, '--outline': c.outline, '--error': c.error,
  '--r-small': px(theme.shapes.small), '--r-medium': px(theme.shapes.medium), '--r-large': px(theme.shapes.large), '--r-artwork': px(theme.shapes.artwork),
  '--safe-h': px(spacing.safeH), '--safe-v': px(spacing.safeV), '--sidebar': px(spacing.sidebarCollapsed), '--sidebar-open': px(spacing.sidebarExpanded),
  '--content-start': px(spacing.contentStart), '--row-gap': px(spacing.rowGap), '--card-gap': px(spacing.cardGap), '--focus-bleed': px(spacing.focusBleed),
  '--pill-open': px(pillOpen),
  '--focus-scale': String(focusScale), '--focus-border': px(focusBorder),
  '--focus-ms': `${perf.focusMs}ms`, '--screen-ms': `${perf.screenMs}ms`,
  '--fast-ms': `${theme.motion.fastMs}ms`, '--medium-ms': `${theme.motion.mediumMs}ms`, '--slow-ms': `${theme.motion.slowMs}ms`,
  '--blur': px(theme.materials.blur / 2), // desenfoque pequeño y fijo (nivel Alto): la mitad del de la app del teléfono
  '--font-display': "'Space Grotesk'", '--font-body': "'Inter'",
  '--w-display': String(theme.typography.displayWeight), '--w-title': String(theme.typography.titleWeight), '--w-body': String(theme.typography.bodyWeight),
  '--tracking-display': `${theme.typography.displayTracking}em`,
};
for (const [k, t] of Object.entries(type)) { vars[`--t-${k}`] = px(t.size); vars[`--lh-${k}`] = String(t.line); }
for (const [k, s] of Object.entries(cards)) { vars[`--card-${k}-w`] = px(s.w); vars[`--card-${k}-h`] = px(s.h); }

const glowShadow = Array.from({ length: glow.rings }, (_, i) => `0 0 0 ${px(glow.step * (i + 1))} rgba(232,232,236,${(glow.alpha / (i + 1)).toFixed(3)})`).join(', ');
vars['--focus-glow'] = glowShadow;

const out = join(root, 'app/src/theme');
mkdirSync(out, { recursive: true });
const header = '/* GENERADO por scripts/gen-theme.mjs desde el tema Ondara de Android. No editar a mano. */\n';
writeFileSync(join(out, 'tokens.css'), `${header}:root {\n${Object.entries(vars).map(([k, v]) => `  ${k}: ${v};`).join('\n')}\n}\n`);
writeFileSync(join(out, 'tokens.ts'), `${header}export const TOKENS = ${JSON.stringify({
  dp: DP, spacing, type, cards, focusScale, focusBorder, perf, colors: c, shapes: theme.shapes, motion: theme.motion,
}, null, 2)} as const;\n`);
console.log(`tokens: ${Object.keys(vars).length} variables (cuerpo ${px(type.body.size)}, secundario ${px(type.label.size)})`);
