// Masajes: extras dentro de la cita (95) en la página de reservas: "¿Le agregas algo?" con las casillas de los extras del
// masaje elegido y el total (precio y minutos con los extras). Lo usa app.js con sus ayudas para dibujar. Sin librerías de afuera.
window.VitrinaExtras = (function () {
  'use strict';
  function list(svc) { return (svc && svc.extras) || []; }
  function chosen(svc, ids) { return list(svc).filter(function (x) { return ids.indexOf(x.id) >= 0; }); }
  function price(svc, ids) { return chosen(svc, ids).reduce(function (a, x) { return a + x.price; }, 0); }
  function minutes(svc, ids) { return chosen(svc, ids).reduce(function (a, x) { return a + (x.minutes || 0); }, 0); }
  // Al cambiar de masaje solo quedan los extras que también tiene el nuevo.
  function keep(svc, ids) { return chosen(svc, ids).map(function (x) { return x.id; }); }
  // Cambiar la hora de una reserva: los extras que ya lleva (vienen en su detalle, por nombre).
  function fromBooking(svc, names) { return list(svc).filter(function (x) { return names.indexOf(x.name) >= 0; }).map(function (x) { return x.id; }); }

  // o: { svc, ids, h, money, currency, onToggle(id, on) }
  function section(o) {
    var all = list(o.svc);
    if (!all.length) return null;
    var h = o.h;
    var total = o.svc.price + price(o.svc, o.ids);
    var mins = (o.svc.minutes || 0) + minutes(o.svc, o.ids);
    return h('section', null, h('h2', { text: '¿Le agregas algo?' }),
      all.map(function (x) {
        var on = o.ids.indexOf(x.id) >= 0;
        return h('button', { class: 'svc' + (on ? ' on' : ''), onclick: function () { o.onToggle(x.id, !on); } },
          h('span', { class: 'box', text: on ? '✓' : '' }),
          h('span', { class: 'name' }, h('b', { text: x.name }), x.minutes ? h('span', { text: '+' + x.minutes + ' min' }) : null),
          h('span', { class: 'price', text: '+' + o.money(x.price, o.currency) }));
      }),
      h('div', { class: 'lines', style: 'padding:2px 4px' }, h('div', { class: 'ln tot' },
        h('span', { text: 'Total' + (mins ? ' · ' + mins + ' min' : '') }), h('b', { text: o.money(total, o.currency) }))));
  }

  return { price: price, minutes: minutes, keep: keep, fromBooking: fromBooking, section: section };
})();
