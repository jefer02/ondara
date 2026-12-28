// Cliente CDP mínimo (WebSocket nativo de Node ≥ 22) para manejar la app dentro del simulador de webOS.
export async function connect(port, match = (t) => t.type === 'page' && !t.url.includes('app.asar')) {
  let targets = [];
  for (let i = 0; i < 120; i++) {
    try { targets = await (await fetch(`http://127.0.0.1:${port}/json`)).json(); } catch { targets = []; }
    if (targets.some(match)) break;
    await new Promise((r) => setTimeout(r, 500));
  }
  const t = targets.find(match);
  if (!t) throw new Error('No encuentro la página de la app en el simulador');
  const ws = new WebSocket(t.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0;
  const pending = new Map();
  const listeners = [];
  ws.onmessage = (ev) => {
    const msg = JSON.parse(ev.data);
    if (msg.id && pending.has(msg.id)) { const { resolve, reject } = pending.get(msg.id); pending.delete(msg.id); msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result); }
    else if (msg.method) for (const l of listeners) l(msg);
  };
  const send = (method, params = {}) => new Promise((resolve, reject) => { const i = ++id; pending.set(i, { resolve, reject }); ws.send(JSON.stringify({ id: i, method, params })); });
  const evaluate = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception ? r.exceptionDetails.exception.description : r.exceptionDetails.text);
    return r.result.value;
  };
  const KEYS = { left: [37, 'ArrowLeft'], up: [38, 'ArrowUp'], right: [39, 'ArrowRight'], down: [40, 'ArrowDown'], ok: [13, 'Enter'], back: [461, 'GoBack'],
    play: [415, 'MediaPlay'], pause: [19, 'MediaPause'], stop: [413, 'MediaStop'], rew: [412, 'MediaRewind'], ff: [417, 'MediaFastForward'] };
  const key = async (name) => {
    const [code, k] = KEYS[name];
    await send('Input.dispatchKeyEvent', { type: 'rawKeyDown', windowsVirtualKeyCode: code, nativeVirtualKeyCode: code, key: k, code: k });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', windowsVirtualKeyCode: code, nativeVirtualKeyCode: code, key: k, code: k });
  };
  const screenshot = async (file) => {
    const { data } = await send('Page.captureScreenshot', { format: 'png' });
    const { writeFileSync } = await import('node:fs');
    writeFileSync(file, Buffer.from(data, 'base64'));
  };
  return { send, evaluate, key, screenshot, on: (f) => listeners.push(f), close: () => ws.close(), target: t };
}
