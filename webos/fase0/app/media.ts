// Pruebas de reproducción en el motor del televisor. Un solo elemento multimedia a la vez: se libera antes del siguiente.
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export const CODECS: { name: string; type: string; w?: number; h?: number; fps?: number; bitrate?: number }[] = [
  { name: 'AAC (m4a)', type: 'audio/mp4; codecs="mp4a.40.2"' },
  { name: 'Opus (webm)', type: 'audio/webm; codecs="opus"' },
  { name: 'H.264 720p', type: 'video/mp4; codecs="avc1.4d401f"', w: 1280, h: 720, fps: 30, bitrate: 2500000 },
  { name: 'H.264 1080p', type: 'video/mp4; codecs="avc1.640028"', w: 1920, h: 1080, fps: 30, bitrate: 4500000 },
  { name: 'H.264 1080p60', type: 'video/mp4; codecs="avc1.64002a"', w: 1920, h: 1080, fps: 60, bitrate: 7000000 },
  { name: 'VP9 1080p', type: 'video/webm; codecs="vp9"', w: 1920, h: 1080, fps: 30, bitrate: 3000000 },
  { name: 'VP9 perfil 0 (vp09)', type: 'video/webm; codecs="vp09.00.40.08"', w: 1920, h: 1080, fps: 30, bitrate: 3000000 },
  { name: 'VP9 4K', type: 'video/webm; codecs="vp9"', w: 3840, h: 2160, fps: 30, bitrate: 18000000 },
  { name: 'VP9.2 HDR', type: 'video/webm; codecs="vp09.02.51.10.01.09.16.09.00"', w: 3840, h: 2160, fps: 30, bitrate: 20000000 },
  { name: 'AV1 1080p', type: 'video/mp4; codecs="av01.0.08M.08"', w: 1920, h: 1080, fps: 30, bitrate: 2500000 },
  { name: 'HEVC 1080p', type: 'video/mp4; codecs="hev1.1.6.L120.90"', w: 1920, h: 1080, fps: 30, bitrate: 3000000 },
];

export async function codecMatrix() {
  const v = document.createElement('video');
  const MS = (window as any).MediaSource;
  const mc = (navigator as any).mediaCapabilities;
  const rows: any[] = [];
  for (const c of CODECS) {
    const row: any = { codec: c.name, canPlayType: v.canPlayType(c.type) || 'no', mse: MS ? MS.isTypeSupported(c.type) : 'sin MSE' };
    if (c.w && MS) {
      // Extensión de Cobalt/webOS: algunos motores aceptan tamaño y fps en el tipo.
      row.mseConTamano = MS.isTypeSupported(`${c.type}; width=${c.w}; height=${c.h}; framerate=${c.fps}`);
    }
    if (mc && mc.decodingInfo) {
      try {
        const cfg: any = c.w
          ? { type: 'media-source', video: { contentType: c.type, width: c.w, height: c.h, framerate: c.fps, bitrate: c.bitrate } }
          : { type: 'media-source', audio: { contentType: c.type, channels: '2', bitrate: 160000, samplerate: 48000 } };
        const r = await mc.decodingInfo(cfg);
        row.decodingInfo = `${r.supported ? 'sí' : 'no'}${r.smooth ? ', fluido' : ''}${r.powerEfficient ? ', hardware' : ''}`;
      } catch (e) {
        row.decodingInfo = 'error';
      }
    }
    rows.push(row);
  }
  return { hls: v.canPlayType('application/vnd.apple.mpegurl') || 'no', dash: v.canPlayType('application/dash+xml') || 'no', filas: rows };
}

function release(el: HTMLMediaElement) {
  try { el.pause(); } catch { /* nada */ }
  el.removeAttribute('src');
  try { el.load(); } catch { /* nada */ }
  if (el.parentNode) el.parentNode.removeChild(el);
}

const mediaError = (el: HTMLMediaElement) => (el.error ? `MediaError ${el.error.code}${(el.error as any).message ? ' ' + (el.error as any).message : ''}` : 'sin error');

/** Reproduce `src` unos segundos y mide arranque, avance y fotogramas. `holder` aloja el vídeo para que se vea. */
export async function playFor(kind: 'audio' | 'video', src: string, seconds: number, holder?: HTMLElement) {
  const el = document.createElement(kind) as HTMLVideoElement;
  el.preload = 'auto';
  el.muted = false;
  if (kind === 'video' && holder) { el.className = 'probe-video'; holder.appendChild(el); }
  let waiting = 0;
  let playingAt = 0;
  const t0 = performance.now();
  el.addEventListener('waiting', () => { waiting++; });
  el.addEventListener('playing', () => { if (!playingAt) playingAt = performance.now(); });
  el.src = src;
  try {
    await el.play();
  } catch (e) {
    // play() puede rechazarse y aun así reproducir tras cargar; se sigue midiendo.
  }
  const deadline = t0 + 15000;
  while (!playingAt && performance.now() < deadline && !el.error) await sleep(100);
  if (!playingAt) {
    const r = { ok: false, error: el.error ? mediaError(el) : 'no arrancó en 15 s', readyState: el.readyState, networkState: el.networkState };
    release(el);
    return r;
  }
  const startT = el.currentTime;
  const wall0 = performance.now();
  await sleep(seconds * 1000);
  const advanced = el.currentTime - startT;
  const wall = (performance.now() - wall0) / 1000;
  const q = (el as any).getVideoPlaybackQuality ? (el as any).getVideoPlaybackQuality() : null;
  const r: any = {
    ok: advanced > wall * 0.8 && !el.error,
    arranqueMs: Math.round(playingAt - t0),
    avanceS: +advanced.toFixed(2),
    relojS: +wall.toFixed(2),
    esperas: waiting,
    error: el.error ? mediaError(el) : undefined,
  };
  if (kind === 'video') {
    r.resolucion = `${el.videoWidth}x${el.videoHeight}`;
    if (q) { r.fotogramas = q.totalVideoFrames; r.perdidos = q.droppedVideoFrames; }
  }
  release(el);
  return r;
}

/** MSE con pistas separadas de vídeo y audio servidas por el proxy local del servicio. */
export async function mseTest(opts: {
  videoUrl: string; videoType: string; videoLength: number; audioUrl: string; audioType: string; audioLength: number;
  seconds: number; holder: HTMLElement; onTick?: (s: string) => void;
}) {
  const MS = (window as any).MediaSource;
  if (!MS) return { ok: false, error: 'sin MediaSource' };
  if (!MS.isTypeSupported(opts.videoType) || !MS.isTypeSupported(opts.audioType)) return { ok: false, error: 'tipo no admitido por MSE' };
  const el = document.createElement('video');
  el.className = 'probe-video';
  opts.holder.appendChild(el);
  const ms = new MS();
  const objUrl = URL.createObjectURL(ms);
  el.src = objUrl;
  await new Promise<void>((r) => ms.addEventListener('sourceopen', () => r(), { once: true }));
  const vsb = ms.addSourceBuffer(opts.videoType);
  const asb = ms.addSourceBuffer(opts.audioType);
  let bytes = 0;
  let fetchMs = 0;
  let stop = false;
  let failure = '';
  const CHUNK = 1 << 20;
  const appendTo = (sb: any, data: ArrayBuffer) => new Promise<void>((resolve, reject) => {
    const onEnd = () => { sb.removeEventListener('updateend', onEnd); sb.removeEventListener('error', onErr); resolve(); };
    const onErr = () => { sb.removeEventListener('updateend', onEnd); sb.removeEventListener('error', onErr); reject(new Error('appendBuffer falló')); };
    sb.addEventListener('updateend', onEnd);
    sb.addEventListener('error', onErr);
    sb.appendBuffer(data);
  });
  const bufferedAhead = (sb: any) => {
    const b = sb.buffered;
    for (let i = 0; i < b.length; i++) if (b.start(i) <= el.currentTime + 0.5 && b.end(i) > el.currentTime) return b.end(i) - el.currentTime;
    return b.length ? b.end(b.length - 1) - el.currentTime : 0;
  };
  const pump = async (sb: any, url: string, length: number, label: string) => {
    let off = 0;
    while (!stop && off < length) {
      if (bufferedAhead(sb) > 30) { await sleep(500); continue; }
      const end = Math.min(length - 1, off + CHUNK - 1);
      const t = performance.now();
      const r = await fetch(url, { headers: { Range: `bytes=${off}-${end}` } });
      if (r.status !== 206 && r.status !== 200) throw new Error(`${label}: HTTP ${r.status}`);
      const buf = await r.arrayBuffer();
      fetchMs += performance.now() - t;
      bytes += buf.byteLength;
      if (stop) return;
      await appendTo(sb, buf);
      off = end + 1;
    }
  };
  let waiting = 0;
  let playingAt = 0;
  const t0 = performance.now();
  el.addEventListener('waiting', () => { waiting++; });
  el.addEventListener('playing', () => { if (!playingAt) playingAt = performance.now(); });
  const pumps = Promise.all([
    pump(vsb, opts.videoUrl, opts.videoLength, 'vídeo'),
    pump(asb, opts.audioUrl, opts.audioLength, 'audio'),
  ]).catch((e) => { failure = String(e.message || e); });
  // Arranca cuando ambas pistas tienen algo.
  while (!failure && performance.now() - t0 < 20000 && (vsb.buffered.length === 0 || asb.buffered.length === 0)) await sleep(100);
  try { await el.play(); } catch { /* se mide abajo */ }
  while (!playingAt && !failure && performance.now() - t0 < 20000 && !el.error) await sleep(100);
  let advanced = 0;
  let wall = 0;
  let maxDiff = 0;
  if (playingAt) {
    const s0 = el.currentTime;
    const w0 = performance.now();
    for (let i = 0; i < opts.seconds; i++) {
      await sleep(1000);
      const vEnd = vsb.buffered.length ? vsb.buffered.end(vsb.buffered.length - 1) : 0;
      const aEnd = asb.buffered.length ? asb.buffered.end(asb.buffered.length - 1) : 0;
      maxDiff = Math.max(maxDiff, Math.abs(vEnd - aEnd));
      if (opts.onTick) opts.onTick(`MSE ${i + 1}/${opts.seconds} s · ${el.videoWidth}x${el.videoHeight} · ${(bytes / 1048576).toFixed(1)} MB`);
      if (failure || el.error) break;
    }
    advanced = el.currentTime - s0;
    wall = (performance.now() - w0) / 1000;
  }
  const q = (el as any).getVideoPlaybackQuality ? (el as any).getVideoPlaybackQuality() : null;
  const res: any = {
    ok: !!playingAt && advanced > wall * 0.8 && !failure && !el.error,
    arranqueMs: playingAt ? Math.round(playingAt - t0) : undefined,
    avanceS: +advanced.toFixed(2), relojS: +wall.toFixed(2), esperas: waiting,
    resolucion: `${el.videoWidth}x${el.videoHeight}`,
    fotogramas: q ? q.totalVideoFrames : undefined, perdidos: q ? q.droppedVideoFrames : undefined,
    proxyMBs: fetchMs > 0 ? +((bytes / 1048576) / (fetchMs / 1000)).toFixed(2) : 0,
    difBufferAudioVideoS: +maxDiff.toFixed(1),
    error: failure || (el.error ? mediaError(el) : undefined),
  };
  stop = true;
  release(el);
  URL.revokeObjectURL(objUrl);
  return res;
}

/** Prueba corta de animación: 3 s moviendo 24 tarjetas con transform. Mide intervalos entre fotogramas. */
export async function rafTest(holder: HTMLElement) {
  const box = document.createElement('div');
  box.className = 'raf-box';
  for (let i = 0; i < 24; i++) { const c = document.createElement('div'); c.className = 'raf-card'; box.appendChild(c); }
  holder.appendChild(box);
  const deltas: number[] = [];
  await new Promise<void>((resolve) => {
    let last = 0;
    const start = performance.now();
    const step = (t: number) => {
      if (last) deltas.push(t - last);
      last = t;
      const p = (t - start) / 3000;
      box.style.transform = `translateX(${Math.round(Math.sin(p * Math.PI * 2) * 300)}px)`;
      if (t - start < 3000) requestAnimationFrame(step); else resolve();
    };
    requestAnimationFrame(step);
  });
  holder.removeChild(box);
  const sorted = deltas.slice().sort((a, b) => a - b);
  const avg = deltas.reduce((s, d) => s + d, 0) / Math.max(1, deltas.length);
  const jank = deltas.filter((d) => d > 25).length;
  return {
    fps: +(1000 / avg).toFixed(1),
    p95ms: +(sorted[Math.floor(sorted.length * 0.95)] || 0).toFixed(1),
    tirones: jank,
    fotogramas: deltas.length,
    tironesPct: +((jank / Math.max(1, deltas.length)) * 100).toFixed(1),
  };
}
