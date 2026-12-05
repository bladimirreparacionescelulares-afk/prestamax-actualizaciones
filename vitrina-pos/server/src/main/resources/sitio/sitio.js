// Menú del celular y planes con sus precios (salen del panel de Vitrina POS).
(function () {
  var m = document.getElementById('menu'), l = document.getElementById('links');
  if (m && l) m.addEventListener('click', function () { l.classList.toggle('open'); });
  var box = document.getElementById('planes');
  if (!box) return;
  function rd(c) { var v = c / 100; return 'RD$ ' + v.toLocaleString('en-US', { minimumFractionDigits: v % 1 ? 2 : 0, maximumFractionDigits: 2 }); }
  function esc(t) { var d = document.createElement('div'); d.textContent = t || ''; return d.innerHTML; }
  var names = { ventas: 'Ventas, caja y reportes', etiquetas: 'Etiquetas', inventario: 'Inventario', cotizaciones: 'Cotizaciones', taller: 'Taller de reparaciones',
    facturacion: 'Facturación electrónica e-CF', imei: 'IMEI y seriales', variantes: 'Variantes (talla, color)', sucursales: 'Sucursales', multiequipo: 'Varios equipos', spa: 'Agenda y paquetes de sesiones', carwash: 'Turnos, bahías y lavadores', actividad: 'Actividad de usuarios' };
  fetch('/v1/planes').then(function (r) { return r.json(); }).then(function (d) {
    var plans = (d.plans || []).filter(function (p) { return p.monthly > 0; });
    if (!plans.length) { box.innerHTML = '<p class="sub">Escríbenos para conocer los precios.</p>'; return; }
    var trial = document.getElementById('prueba');
    if (trial && d.trialDays > 0) trial.textContent = 'Pruébalo ' + d.trialDays + ' días gratis.';
    box.innerHTML = plans.map(function (p) {
      var hl = p.id === 'negocio';
      var items = [(p.maxDevices >= 99 ? 'Equipos sin límite' : p.maxDevices + (p.maxDevices > 1 ? ' equipos' : ' equipo')) + (p.maxUsers > 0 ? ' · ' + p.maxUsers + ' usuarios' : '')]
        .concat((p.modules || []).map(function (m) { return names[m]; }).filter(Boolean)).slice(0, 6);
      var year = p.yearly > 0 ? '<div class="year">o ' + rd(p.yearly) + ' al año' + (p.yearly <= p.monthly * 10 ? ' (2 meses gratis)' : '') + '</div>' : '<div class="year">&nbsp;</div>';
      return '<div class="plan' + (hl ? ' hl' : '') + '"><h3>' + esc(p.name) + (hl ? '<span class="tag">El más usado</span>' : '') + '</h3>' +
        '<div class="price">' + rd(p.monthly) + ' <small>/mes</small></div>' + year + '<p>' + esc(p.description) + '</p><ul>' +
        items.map(function (i) { return '<li>' + esc(i) + '</li>'; }).join('') + '</ul><a class="' + (hl ? 'btn' : 'ob') + '" href="#descargar">Empezar</a></div>';
    }).join('');
  }).catch(function () { box.innerHTML = '<p class="sub">No se pudieron cargar los precios. Escríbenos y te los enviamos.</p>'; });
})();
