// ES5 a propósito: se ejecuta antes que main.js para avisar en motores demasiado viejos (webOS 4 o anterior).
(function () {
  var m = /Chrome\/(\d+)/.exec(navigator.userAgent);
  var v = m ? parseInt(m[1], 10) : 0;
  if (v && v < 68) {
    document.getElementById('app').style.display = 'none';
    document.getElementById('unsupported').hidden = false;
    window.__ONDARA_UNSUPPORTED__ = true;
  }
  if (typeof window.globalThis === 'undefined') window.globalThis = window;
})();
