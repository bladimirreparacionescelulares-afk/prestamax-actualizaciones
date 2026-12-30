// Planes con diseño de página de precios (maqueta maq-planes aprobada): Mensual/Anual, tres tarjetas con "El más elegido" y
// "Tu plan", lo que trae y lo que no, las garantías y "Compara los planes". La usan la página pública (/sitio) y Mi cuenta
// (Cambiar de plan): cada una pone su encabezado y lo que hace el botón de cada plan.
(function () {
  'use strict';
  var NAMES = {
    ventas: 'Ventas, caja y reportes', inventario: 'Inventario', cotizaciones: 'Cotizaciones', etiquetas: 'Etiquetas con código de barras',
    escanear: 'Escanear y crear productos', facturacion: 'Facturación electrónica (e-CF)', bancos: 'Caja y bancos', areas: 'Áreas del negocio',
    cobrarcaja: 'Vender y cobrar en caja', bascula: 'Báscula conectada', variantes: 'Variantes (talla, color)', multiequipo: 'Varios equipos',
    actividad: 'Actividad de empleados', taller: 'Taller de reparación', imei: 'IMEI y número de serie', fiados: 'Fiados de equipos',
    spa: 'Agenda, paquetes y terapeutas', carwash: 'Turnos, bahías y lavadores', farmacia: 'Lotes, vencimientos y controlados',
    seguros: 'Ventas con seguro (ARS)', pedido: 'Pedido sugerido', reservas: 'Reservas en línea', membresias: 'Membresías',
    pantalla: 'Pantalla en la TV', comisiones: 'Comisiones', ponchador: 'Ponchador en la entrada', rrhh: 'Recursos Humanos y nómina'
  };
  // El orden en que se nombran y el grupo de la tabla: vender, lo de su tipo de negocio y empleados.
  var ORDER = ['ventas', 'inventario', 'cotizaciones', 'etiquetas', 'escanear', 'variantes', 'facturacion', 'bancos', 'areas', 'cobrarcaja', 'bascula', 'multiequipo',
    'farmacia', 'seguros', 'pedido', 'spa', 'carwash', 'reservas', 'membresias', 'pantalla', 'taller', 'imei', 'fiados',
    'actividad', 'comisiones', 'ponchador', 'rrhh'];
  var GROUP = { farmacia: 1, seguros: 1, pedido: 1, spa: 1, carwash: 1, reservas: 1, membresias: 1, pantalla: 1, taller: 1, imei: 1, fiados: 1,
    actividad: 2, comisiones: 2, ponchador: 2, rrhh: 2 };
  var KIND_GROUP = { GENERAL: 'Lo de tu negocio', PHARMACY: 'Tu farmacia', CARWASH: 'Tu lavadero', SPA: 'Tu centro de masajes' };

  function esc(t) { var d = document.createElement('div'); d.textContent = t == null ? '' : String(t); return d.innerHTML; }
  function rd(c) { var v = Math.round(c) / 100; return v.toLocaleString('en-US', { minimumFractionDigits: v % 1 ? 2 : 0, maximumFractionDigits: 2 }); }
  /** El nombre corto del plan, sin su tipo: "Farmacia Esencial" → "Esencial" (en la página ya se eligió el tipo). */
  function shortName(n) { var m = String(n || '').replace(/^(Farmacia|Masajes|Lavadero)\s+/i, ''); return m || n; }
  function name(k) { return NAMES[k] || (k.charAt(0).toUpperCase() + k.slice(1)); }
  function sorted(keys) { return keys.slice().sort(function (a, b) { var x = ORDER.indexOf(a), y = ORDER.indexOf(b); return (x < 0 ? 99 : x) - (y < 0 ? 99 : y); }); }
  function lim(n, one, many) { return n >= 99 || n === 0 ? 'Sin límite' : n + ' ' + (n === 1 ? one : many); }
  /** Meses gratis al pagar el año (el menor de los planes), o 0. */
  function freeMonths(plans) {
    var f = plans.filter(function (p) { return p.monthly > 0 && p.yearly > 0; }).map(function (p) { return Math.round(12 - p.yearly / p.monthly); });
    return f.length ? Math.max(0, Math.min.apply(null, f)) : 0;
  }
  /** El plan más barato que cabe entero en [p] (para "Todo lo de Esencial, más:"). */
  function baseOf(p, plans) {
    var mine = p.modules || [];
    return plans.filter(function (b) {
      var bm = b.modules || [];
      return b !== p && b.monthly < p.monthly && bm.length && bm.length < mine.length && bm.every(function (k) { return mine.indexOf(k) >= 0; });
    }).sort(function (a, b) { return b.modules.length - a.modules.length; })[0] || null;
  }

  /**
   * Dibuja los planes en [box]. o: { plans, period ('m'|'a'), onPeriod(p), kind, cta(plan, period) → {text, cls ('y'|'g'|'o'), attrs},
   * table (true), trust (true) }. Los planes: { id, name, description, monthly, yearly, maxDevices, maxUsers, maxBranches, modules,
   * recommended, mine }.
   */
  function render(box, o) {
    var nm = function (p) { return o.short ? shortName(p.name) : p.name; };
    var plans = (o.plans || []).filter(function (p) { return p.monthly > 0 || p.mine; }).slice().sort(function (a, b) { return a.monthly - b.monthly; });
    var period = o.period === 'a' ? 'a' : 'm', free = freeMonths(plans), canYear = free > 0;
    if (!canYear) period = 'm';
    var all = []; plans.forEach(function (p) { (p.modules || []).forEach(function (k) { if (all.indexOf(k) < 0) all.push(k); }); });
    all = sorted(all);
    var h = '';
    if (canYear) h += '<div class="vp-tog" role="group" aria-label="Período"><button type="button" data-vp="m" class="' + (period === 'm' ? 'on' : '') + '">Mensual</button>' +
      '<button type="button" data-vp="a" class="' + (period === 'a' ? 'on' : '') + '">Anual <em>' + (free === 1 ? '1 mes gratis' : free + ' meses gratis') + '</em></button></div>';
    h += '<div class="vp-plans vp-n' + Math.min(plans.length, 4) + '">' + plans.map(function (p) {
      // Lo que sale al mes pagando el año, en pesos redondos (sin centavos).
      var year = period === 'a' && p.yearly > 0, per = year ? Math.round(p.yearly / 1200) * 100 : p.monthly;
      var save = p.yearly > 0 ? p.monthly * 12 - p.yearly : 0;
      var base = baseOf(p, plans), own = sorted(p.modules || []);
      var add = base ? own.filter(function (k) { return base.modules.indexOf(k) < 0; }) : own;
      var miss = all.filter(function (k) { return own.indexOf(k) < 0; }).slice(0, 3);
      var c = o.cta ? o.cta(p, period) : null;
      return '<div class="vp-pl' + (p.recommended ? ' pop' : '') + '">' + (p.recommended ? '<span class="vp-rib">⭐ El más elegido</span>' : '') +
        (p.mine ? '<span class="vp-mine">Tu plan</span>' : '') +
        '<div class="vp-nm">' + esc(nm(p)) + '</div><div class="vp-for">' + esc(p.description || '') + '</div>' +
        '<div class="vp-pr"><span class="cur">RD$</span><span class="n">' + rd(per) + '</span><span class="per">/mes</span></div>' +
        '<div class="vp-yr">' + (p.yearly > 0 ? (year ? 'RD$' + rd(p.yearly) + ' al año' + (save > 0 ? ' · <b>ahorras RD$' + rd(save) + '</b>' : '')
          : 'o RD$' + rd(p.yearly) + ' al año') : '&nbsp;') + '</div>' +
        '<div class="vp-lim"><span>💻 ' + lim(p.maxDevices, 'equipo', 'equipos') + '</span><span>👥 ' + lim(p.maxUsers, 'usuario', 'usuarios') + '</span><span>🏪 ' +
          (p.maxBranches === 0 ? 'Sin límite' : lim(p.maxBranches, 'sucursal', 'sucursales')) + '</span></div>' +
        (c ? '<a class="vp-cta ' + (c.cls || 'o') + '" ' + (c.attrs || 'href="#"') + '>' + esc(c.text) + '</a>' : '') +
        '<ul class="vp-fl"><li class="t">' + (base ? 'Todo lo de ' + esc(nm(base)) + ', más:' : 'Incluye') + '</li>' +
        add.map(function (k) { return '<li><span class="y">✓</span>' + esc(name(k)) + '</li>'; }).join('') +
        miss.map(function (k) { return '<li class="off"><span class="x">✕</span>' + esc(name(k)) + '</li>'; }).join('') + '</ul></div>';
    }).join('') + '</div>';
    if (o.trust !== false) h += '<div class="vp-trust">' +
      [['🔒', 'g', 'Pago seguro', 'Tarjeta, PayPal o transferencia'], ['🔁', 'b', 'Cambias cuando quieras', 'Subes o bajas sin perder datos'],
        ['📄', 'y', 'Sin contratos', 'Pagas mes a mes o el año'], ['💬', 'p', 'Te ayudamos', 'Por WhatsApp, en español']].map(function (t) {
        return '<div class="vp-tr"><span class="vp-ic ' + t[1] + '">' + t[0] + '</span><div><b>' + t[2] + '</b><small>' + t[3] + '</small></div></div>';
      }).join('') + '</div>';
    if (o.table !== false && plans.length > 1) {
      var hd = '<tr><th></th>' + plans.map(function (p) { return '<th class="' + (p.recommended ? 'pop' : '') + '">' + esc(nm(p)) + (p.recommended ? ' ⭐' : '') + (p.mine ? '<small>tu plan</small>' : '') + '</th>'; }).join('') + '</tr>';
      var row = function (label, f) { return '<tr><td>' + esc(label) + '</td>' + plans.map(function (p) { return '<td class="' + (p.recommended ? 'pop' : '') + '">' + f(p) + '</td>'; }).join('') + '</tr>'; };
      var grp = function (t) { return '<tr class="grp"><td colspan="' + (plans.length + 1) + '">' + esc(t) + '</td></tr>'; };
      var has = function (k) { return function (p) { return (p.modules || []).indexOf(k) >= 0 ? '<span class="vp-ok">✓</span>' : '<span class="vp-no">—</span>'; }; };
      var t = hd + grp('Tamaño') + row('Equipos', function (p) { return lim(p.maxDevices, '', ''); }) + row('Usuarios', function (p) { return lim(p.maxUsers, '', ''); }) +
        row('Sucursales', function (p) { return p.maxBranches === 0 ? 'Sin límite' : String(p.maxBranches); });
      [[0, 'Vender y cobrar'], [1, KIND_GROUP[o.kind] || KIND_GROUP.GENERAL], [2, 'Empleados']].forEach(function (g) {
        var keys = all.filter(function (k) { return (GROUP[k] || 0) === g[0]; });
        if (keys.length) t += grp(g[1]) + keys.map(function (k) { return row(name(k), has(k)); }).join('');
      });
      h += '<h3 class="vp-h">Compara los planes</h3><p class="vp-hs">Todo lo que trae cada uno, lado a lado</p><div class="vp-cmp"><table>' + t + '</table></div>';
    }
    box.innerHTML = h;
    box.querySelectorAll('[data-vp]').forEach(function (b) {
      b.onclick = function () { var v = b.getAttribute('data-vp'); if (o.onPeriod) o.onPeriod(v); else render(box, Object.assign({}, o, { period: v })); };
    });
  }

  window.VitrinaPrecios = { render: render, freeMonths: freeMonths, name: name, shortName: shortName };
})();
