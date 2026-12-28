// ES5 a propósito: se ejecuta antes que main.js. Si el motor es anterior a Chromium 87 (webOS 22) muestra un aviso
// claro en lugar de una pantalla en blanco, y main.js no arranca. También avisa si main.js no llega a cargar.
(function () {
  var m = /Chrome\/(\d+)/.exec(navigator.userAgent);
  var v = m ? parseInt(m[1], 10) : 0;
  function show() {
    var u = document.getElementById('unsupported');
    if (u) { u.hidden = false; u.style.display = 'flex'; }
    var r = document.getElementById('root');
    if (r) r.style.display = 'none';
  }
  if (v && v < 87) {
    window.__ONDARA_UNSUPPORTED__ = true;
    show();
    return;
  }
  window.addEventListener('error', function (e) {
    // Un error de sintaxis en main.js (motor sin alguna función moderna) también se explica en pantalla.
    if (!window.__ONDARA_STARTED__ && e && e.filename && /main\.js$/.test(e.filename)) show();
  });
})();
