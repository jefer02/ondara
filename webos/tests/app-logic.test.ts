import { test } from 'node:test';
import assert from 'node:assert/strict';
import { pick, isInDirection, scrollToShow, type Box } from '../app/src/focus/geometry';
import { decide, type GovernorState } from '../app/src/perf/tier';
import { backAction } from '../app/src/screens/back';
import { initialTier } from '../app/src/screens/Intro';
import { rowOffsetFor, rowWindow } from '../app/src/ui/Row';
import { webOSFromChromium, chromiumVersion } from '../app/src/platform/webos';
import { actionFor } from '../app/src/platform/keys';
import { sizedArtwork } from '../app/src/ui/Artwork';

const b = (x: number, y: number, w = 100, h = 100): Box => ({ x, y, w, h });

test('foco: elige el vecino alineado antes que el más cercano en diagonal', () => {
  const from = b(0, 0);
  const cands = [{ box: b(150, 0), ref: 'derecha' }, { box: b(120, 130), ref: 'diagonal' }];
  assert.equal(pick(from, cands, 'right')!.ref, 'derecha');
  assert.equal(pick(from, cands, 'down')!.ref, 'diagonal');
  assert.equal(pick(from, cands, 'left'), null);
});

test('foco: al final de una fila no salta a otra fila', () => {
  const from = b(500, 0);
  const cands = [{ box: b(0, 0), ref: 'a', group: 'fila1' }, { box: b(700, 200), ref: 'otra', group: 'fila2' }];
  assert.equal(pick(from, cands, 'right', 'fila1'), null);
  assert.equal(pick(from, cands, 'left', 'fila1')!.ref, 'a');
});

test('foco: abajo elige la tarjeta de la fila siguiente más alineada', () => {
  const from = b(400, 0);
  const row2 = [0, 200, 400, 600].map((x) => ({ box: b(x, 200), ref: `x${x}`, group: 'fila2' }));
  assert.equal(pick(from, row2, 'down', 'fila1')!.ref, 'x400');
});

test('foco: la escala de una tarjeta (solape pequeño) no rompe la dirección', () => {
  assert.ok(isInDirection(b(0, 0), b(97, 0), 'right'));
  assert.ok(!isInDirection(b(0, 0), b(50, 0), 'right'));
});

test('scrollToShow mantiene márgenes y límites', () => {
  assert.equal(scrollToShow(0, 900, 100, 1000, 50, 50, 5000), 50);
  assert.equal(scrollToShow(500, 200, 100, 1000, 50, 50, 5000), 150);
  assert.equal(scrollToShow(0, 100, 100, 1000, 50, 50, 5000), 0);
  assert.equal(scrollToShow(0, 9000, 100, 1000, 50, 50, 5000), 5000);
});

test('fila virtualizada: ventana acotada y pivote al inicio', () => {
  const [first, last] = rowWindow(10 * 360, 320, 40, 1600, 200);
  assert.equal(first, 8);
  assert.ok(last - first < 12, `ventana de ${last - first + 1}`);
  assert.equal(rowOffsetFor(0, 320, 40, 1600, 200), 0);
  assert.equal(rowOffsetFor(10, 320, 40, 1600, 200), 3600);
  assert.equal(rowOffsetFor(199, 320, 40, 1600, 200), 200 * 360 - 40 - 1600);
  assert.equal(rowOffsetFor(3, 320, 40, 1600, 4), 0); // cabe entera: no se mueve
});

test('gobernador: baja tras dos ventanas malas y sube tras cuatro buenas (Alto solo en webOS 24+)', () => {
  let s: GovernorState = { tier: 'medio', goodWindows: 0, badWindows: 0 };
  s = decide(s, { frames: 120, janky: 20 }, 22);
  assert.equal(s.tier, 'medio');
  s = decide(s, { frames: 120, janky: 20 }, 22);
  assert.equal(s.tier, 'bajo');
  for (let i = 0; i < 4; i++) s = decide(s, { frames: 120, janky: 0 }, 22);
  assert.equal(s.tier, 'medio');
  for (let i = 0; i < 8; i++) s = decide(s, { frames: 120, janky: 0 }, 22);
  assert.equal(s.tier, 'medio', 'webOS 22 no sube a Alto');
  for (let i = 0; i < 4; i++) s = decide(s, { frames: 120, janky: 0 }, 24);
  assert.equal(s.tier, 'alto');
  assert.deepEqual(decide(s, { frames: 10, janky: 10 }, 24), s, 'ventanas cortas no cuentan');
});

test('prueba del primer inicio: Medio por defecto, Bajo con tirones, Alto fluida en 24+', () => {
  assert.equal(initialTier(140, 3, 22), 'medio');
  assert.equal(initialTier(140, 20, 26), 'bajo');
  assert.equal(initialTier(140, 1, 24), 'alto');
  assert.equal(initialTier(140, 1, 23), 'medio');
  assert.equal(initialTier(5, 0, 26), 'bajo');
});

test('Atrás: diálogo, pantalla, barra, Inicio y salida según LG', () => {
  const base = { dialogOpen: false, screenHandled: false, zone: 'screen' as const, route: 'settings', playing: false };
  assert.equal(backAction({ ...base, dialogOpen: true }), 'dismiss');
  assert.equal(backAction({ ...base, screenHandled: true }), 'screen');
  assert.equal(backAction(base), 'sidebar');
  assert.equal(backAction({ ...base, zone: 'sidebar' }), 'home');
  assert.equal(backAction({ ...base, zone: 'sidebar', route: 'home' }), 'platform-exit');
  assert.equal(backAction({ ...base, zone: 'sidebar', route: 'home', playing: true }), 'confirm-exit');
});

test('versión de webOS por el motor (tabla oficial de LG)', () => {
  assert.deepEqual([132, 120, 108, 94, 87, 79, 68, 53].map(webOSFromChromium), [26, 25, 24, 23, 22, 6, 5, 4]);
  assert.equal(chromiumVersion('Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/87.0.4280.88 Safari/537.36'), 87);
});

test('mando: códigos de LG', () => {
  assert.deepEqual(actionFor({ keyCode: 461 }), { type: 'back' });
  assert.deepEqual(actionFor({ keyCode: 415 }), { type: 'media', cmd: 'play' });
  assert.deepEqual(actionFor({ keyCode: 19 }), { type: 'media', cmd: 'pause' });
  assert.deepEqual(actionFor({ keyCode: 413 }), { type: 'media', cmd: 'stop' });
  assert.deepEqual(actionFor({ keyCode: 412 }), { type: 'media', cmd: 'rewind' });
  assert.deepEqual(actionFor({ keyCode: 417 }), { type: 'media', cmd: 'forward' });
  assert.equal(actionFor({ keyCode: 65 }), null);
});

test('portadas al tamaño de la tarjeta y solo de hosts permitidos', () => {
  assert.equal(sizedArtwork('https://lh3.googleusercontent.com/abc=w544-h544-l90-rj', 320), 'https://lh3.googleusercontent.com/abc=w320-h320-l90-rj');
  assert.equal(sizedArtwork('https://i.ytimg.com/vi/x/hqdefault.jpg', 320), 'https://i.ytimg.com/vi/x/hqdefault.jpg');
  assert.equal(sizedArtwork('http://192.168.1.5/cover.jpg', 320), undefined);
  assert.equal(sizedArtwork('https://evil.example/ytimg.com/x.jpg', 320), undefined);
});
