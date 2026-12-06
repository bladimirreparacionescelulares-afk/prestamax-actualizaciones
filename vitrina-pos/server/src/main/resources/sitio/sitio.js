// Página de Vitrina POS: menú del celular, pestañas de funciones y planes (los precios salen del panel).
(function () {
  var m = document.getElementById('menu'), l = document.getElementById('links');
  if (m && l) m.addEventListener('click', function () { l.classList.toggle('open'); });
  document.querySelectorAll('[data-tab]').forEach(function (b) {
    b.addEventListener('click', function () {
      document.querySelectorAll('[data-tab]').forEach(function (x) { x.classList.toggle('on', x === b); });
      document.querySelectorAll('.panel').forEach(function (p) { p.classList.toggle('on', p.id === b.dataset.tab); });
    });
  });
  var box = document.getElementById('planes');
  if (!box) return;
  var sp = document.getElementById('especiales'), seg = document.getElementById('periodo');
  function rd(c) { var v = c / 100; return 'RD$ ' + v.toLocaleString('en-US', { minimumFractionDigits: v % 1 ? 2 : 0, maximumFractionDigits: 2 }); }
  function esc(t) { var d = document.createElement('div'); d.textContent = t || ''; return d.innerHTML; }
  var names = { facturacion: 'Facturación electrónica e-CF', inventario: 'Inventario y cotizaciones', taller: 'Taller de reparaciones', imei: 'IMEI y seriales',
    variantes: 'Variantes (talla, color)', carwash: 'Turnos, bahías y lavadores', spa: 'Agenda, paquetes y terapeutas', etiquetas: 'Etiquetas con código de barras',
    actividad: 'Empleados y actividad', ventas: 'Ventas, caja y reportes' };
  var order = ['facturacion', 'inventario', 'taller', 'imei', 'carwash', 'spa', 'variantes', 'actividad', 'etiquetas', 'ventas'];
  var icons = { lavadero: '🚗', spa: '💆' };
  var data = null, period = 'm';
  function feats(p) {
    var mods = p.modules || [];
    var top = (p.maxDevices >= 99 ? 'Equipos sin límite' : p.maxDevices + (p.maxDevices > 1 ? ' equipos' : ' equipo')) + (p.maxUsers > 0 ? ' · ' + p.maxUsers + ' usuarios' : '');
    return [top].concat(order.filter(function (k) { return mods.indexOf(k) >= 0; }).map(function (k) { return names[k]; })).slice(0, 5);
  }
  function price(p) {
    if (period === 'a' && p.yearly > 0) return rd(p.yearly) + '<small> /año</small>';
    return rd(p.monthly) + '<small> /mes</small>';
  }
  function yr(p) {
    if (period === 'a') return p.yearly > 0 ? 'Equivale a ' + rd(Math.round(p.yearly / 12)) + ' al mes' : '';
    return p.yearly > 0 ? 'o ' + rd(p.yearly) + ' al año' : '';
  }
  function render() {
    var plans = (data.plans || []).filter(function (p) { return p.monthly > 0; });
    if (!plans.length) { box.innerHTML = '<p class="sub">Escríbenos para conocer los precios.</p>'; return; }
    var mainIds = ['esencial', 'negocio', 'pro'];
    var main = plans.filter(function (p) { return mainIds.indexOf(p.id) >= 0; });
    if (!main.length) main = plans.slice(0, 3);
    var rest = plans.filter(function (p) { return main.indexOf(p) < 0; });
    box.innerHTML = main.map(function (p) {
      var hl = p.id === 'negocio';
      return '<div class="plan' + (hl ? ' hl' : '') + '"><h3>' + esc(p.name) + (hl ? '<span class="tag">El más usado</span>' : '') + '</h3>' +
        '<div class="price">' + price(p) + '</div><div class="yr">' + yr(p) + '</div><p>' + esc(p.description) + '</p><ul>' +
        feats(p).map(function (i) { return '<li>' + esc(i) + '</li>'; }).join('') + '</ul><a class="pb" href="#descargar">Empezar gratis</a></div>';
    }).join('');
    sp.innerHTML = rest.map(function (p) {
      return '<div class="special"><div class="e">' + (icons[p.id] || '⭐') + '</div><div><b>' + esc(p.name) + '</b><small>' + esc(p.description) + '</small></div><div class="pr">' + price(p) + '</div></div>';
    }).join('');
  }
  if (seg) seg.querySelectorAll('button').forEach(function (b) {
    b.addEventListener('click', function () {
      period = b.dataset.p; seg.querySelectorAll('button').forEach(function (x) { x.classList.toggle('on', x === b); }); if (data) render();
    });
  });
  fetch('/v1/planes').then(function (r) { return r.json(); }).then(function (d) {
    data = d;
    if (d.trialDays > 0) {
      document.querySelectorAll('.prueba').forEach(function (e) { e.textContent = 'Pruébalo gratis ' + d.trialDays + ' días'; });
      document.querySelectorAll('.prueba-texto').forEach(function (e) { e.textContent = 'Pruébalo gratis ' + d.trialDays + ' días.'; });
      document.querySelectorAll('.prueba-cta').forEach(function (e) { e.textContent = 'Empieza hoy, gratis por ' + d.trialDays + ' días'; });
    }
    render();
  }).catch(function () { box.innerHTML = '<p class="sub">No se pudieron cargar los precios. Escríbenos y te los enviamos.</p>'; });
})();
