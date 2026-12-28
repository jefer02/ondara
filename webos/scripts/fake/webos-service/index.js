// Sustituto mínimo de webos-service para ejecutar el servicio en el PC (solo pruebas).
function Service(id) {
  this.id = id;
  this.handlers = {};
  var self = this;
  this.activityManager = {
    idleTimeout: 5,
    create: function (name, cb) { setTimeout(function () { cb({ name: name, id: 1 }); }, 10); },
    complete: function (a, cb) { setTimeout(function () { cb && cb(); }, 10); },
  };
  global.__fakeService = self;
}
Service.prototype.register = function (name, cb) { this.handlers[name] = cb; };
Service.prototype.call = function (name, payload) {
  var h = this.handlers[name];
  return new Promise(function (resolve) {
    var events = [];
    h({ payload: payload || {}, isSubscription: !!(payload && payload.subscribe), respond: function (r) { if (r && r.progreso) events.push(r.progreso); else resolve(Object.assign({ eventos: events.length }, r)); } });
  });
};
module.exports = Service;
