// Reservas en línea de Vitrina POS: una página por módulo (la del lavadero y la de masajes, cada una con su enlace,
// su nombre, su color y su horario; nunca se mezclan). Sin librerías de afuera.
(function () {
  'use strict';

  // ---------- Dirección: /reservas/<enlace>[/r/<código>] o, en su dominio, /<enlace>[/r/<código>] ----------
  var parts = location.pathname.split('/').filter(Boolean);
  if (parts[0] === 'reservas') parts.shift();
  var slug = (parts[0] || '').toLowerCase();
  var code = parts[1] === 'r' ? decodeURIComponent(parts[2] || '') : '';
  // Otros modos de la misma página: la pantalla de turnos de la TV y el seguimiento de un ticket del lavadero.
  var mode = parts[1] === 'pantalla' ? 'tv' : parts[1] === 't' ? 'ticket' : parts[1] === 's' ? 'socio' : 'reserva';
  var ticketCode = mode === 'ticket' || mode === 'socio' ? decodeURIComponent(parts[2] || '') : '';
  var secret = new URLSearchParams(location.search).get('k') || '';
  // Vuelta del banco: ?pago=ok (se muestra el comprobante) o ?pago=no (se pide otro intento).
  var payBack = new URLSearchParams(location.search).get('pago') || '';
  var api = '/v1/reservas/' + encodeURIComponent(slug);
  var base = location.pathname.indexOf('/reservas/') === 0 ? '/reservas/' + slug : '/' + slug;
  var root = document.getElementById('app');

  // ---------- Ayudas ----------
  function h(tag, attrs) {
    var el = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      var v = attrs[k];
      if (v == null || v === false) return;
      if (k === 'class') el.className = v;
      else if (k === 'text') el.textContent = v;
      else if (k.indexOf('on') === 0) el.addEventListener(k.slice(2), v);
      else if (v === true) el.setAttribute(k, '');
      else el.setAttribute(k, v);
    });
    for (var i = 2; i < arguments.length; i++) add(el, arguments[i]);
    return el;
  }
  function add(el, c) {
    if (c == null || c === false) return;
    if (Array.isArray(c)) c.forEach(function (x) { add(el, x); });
    else el.appendChild(typeof c === 'string' || typeof c === 'number' ? document.createTextNode(String(c)) : c);
  }
  function clear(el) { while (el.firstChild) el.removeChild(el.firstChild); }
  function money(c, sym) {
    var v = c / 100;
    return (sym || 'RD$') + v.toLocaleString('en-US', { minimumFractionDigits: v % 1 ? 2 : 0, maximumFractionDigits: 2 });
  }
  function req(method, url, body) {
    return fetch(url, {
      method: method, headers: body ? { 'Content-Type': 'application/json' } : {}, body: body ? JSON.stringify(body) : undefined,
      cache: 'no-store',
    }).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (j) {
        if (!r.ok) { var err = new Error(j.error || 'No se pudo. Inténtalo otra vez.'); err.status = r.status; throw err; }
        return j;
      });
    }, function () { throw new Error('Sin conexión. Revisa tu internet e inténtalo otra vez.'); });
  }
  function save(key, v) { try { localStorage.setItem(key, JSON.stringify(v)); } catch (e) {} }
  function load(key) { try { return JSON.parse(localStorage.getItem(key) || 'null'); } catch (e) { return null; } }
  var vehicleIcons = { MOTO: '🏍️', CARRO: '🚗', YIPETA: '🚙', CAMIONETA: '🛻', CAMION: '🚚' };

  function fail(msg) {
    clear(root);
    add(root, h('div', { class: 'error' }, h('h2', { text: 'No se puede reservar aquí' }), h('p', { text: msg })));
  }

  if (!slug) return fail('Abre el enlace que te dio el negocio.');

  // ---------- Enlace de pago: /p/<código> ----------
  if (slug === 'p') {
    var linkCode = decodeURIComponent(parts[1] || '');
    var lapi = '/v1/enlace/' + encodeURIComponent(linkCode);
    var lbase = location.pathname.indexOf('/reservas/') === 0 ? '/reservas/p/' + linkCode : '/p/' + linkCode;
    var showLink = function (l) {
      clear(root);
      document.title = 'Pagar · ' + l.business;
      add(root, h('div', { class: 'head' }, h('div', { class: 'row' },
        h('div', { class: 'logo', text: l.business.split(' ').filter(Boolean).slice(0, 2).map(function (w) { return w[0].toUpperCase(); }).join('') }),
        h('div', null, h('h1', { text: l.business }), h('p', { text: 'Pago en línea' })))));
      var first = (l.client || '').split(' ')[0];
      if (l.state === 'PAID') {
        add(root, h('div', { class: 'done' }, h('div', { class: 'check', text: '✓' }), h('h2', { text: '¡Pago recibido!' }),
          h('div', { class: 'when', text: (first ? 'Gracias, ' + first + '. ' : 'Gracias. ') + (l.left != null ? 'Ya está anotado en tu cuenta.' : 'Ya le llegó a ' + l.business + '.') })));
        add(root, h('div', { class: 'card rows' },
          h('div', { class: 'r' }, h('span', { text: 'Pagaste' }), h('b', { text: (l.paidUsd ? usdText(l.paidUsd) : money(l.amount, l.currency)) + (l.card ? ' · ' + l.card : '') + (l.practice ? ' (práctica)' : '') })),
          l.paidUsd ? h('div', { class: 'r' }, h('span', { text: 'Equivale a' }), h('b', { text: money(l.amount, l.currency) })) : null,
          l.paidAt ? h('div', { class: 'r' }, h('span', { text: 'Fecha' }), h('b', { text: l.paidAt })) : null,
          l.authCode ? h('div', { class: 'r' }, h('span', { text: 'Autorización' }), h('b', { text: l.authCode })) : null,
          l.concept ? h('div', { class: 'r' }, h('span', { text: 'Por' }), h('b', { text: l.concept })) : null,
          l.left != null ? h('div', { class: 'r' }, h('span', { text: 'Te queda por pagar' }), h('b', { text: money(l.left, l.currency) })) : null));
        add(root, h('div', { class: 'foot' }, h('button', { class: 'link', onclick: function () { window.print(); }, text: '⬇ Guardar comprobante' })));
      } else if (l.state !== 'OPEN') {
        add(root, h('div', { class: 'done wait' }, h('div', { class: 'check', text: '⏱' }), h('h2', { text: 'Este enlace ya no está activo' }),
          h('div', { class: 'when', text: 'Venció o el negocio lo anuló. Si todavía debes, pídele uno nuevo.' })));
        if (l.whatsapp) add(root, h('a', { class: 'btn wa paybtn', style: 'text-align:center;text-decoration:none', href: 'https://wa.me/' + l.whatsapp, target: '_blank', rel: 'noopener', text: '💬 Escribir a ' + l.business }));
      } else {
        var back = new URLSearchParams(location.search).get('pago');
        if (back) history.replaceState(null, '', lbase);
        if (l.payNote || back === 'no') add(root, h('div', { class: 'msg', text: 'Tu pago no pasó: ' + (l.payNote || 'el pago no se completó') + '. Puedes intentarlo otra vez o con otra tarjeta.' }));
        add(root, h('div', { class: 'paybox', style: 'text-align:center' }, h('small', { text: l.business.toUpperCase() + ' TE COBRA' }),
          h('div', { class: 'big', text: money(l.amount, l.currency) }), l.concept ? h('p', { text: l.concept }) : null));
        add(root, h('div', { class: 'card lines' }, h('h2', { style: 'margin:2px 0 4px', text: 'Detalle' }),
          (l.lines || []).map(function (x) { return h('div', { class: 'ln' }, h('div', null, x.name), h('b', { text: money(x.price, l.currency) })); }),
          h('div', { class: 'ln' }, h('span', { text: 'Para: ' + l.client }), h('span', { style: 'color:var(--muted)', text: 'Vence: ' + l.expires }))));
        if (l.practice) add(root, h('div', { class: 'practice', text: 'Modo práctica: el negocio está probando los pagos en línea. No se cobra nada y no se pide tarjeta.' }));
        add(root, payChooser({ amount: l.amount, currency: l.currency, card: l.cardOffered, usd: l.paypalUsd, practice: l.practice, payBy: l.payBy, business: l.business,
          cardHref: lapi + '/pagar', paypalHref: lapi + '/pagar?m=paypal', cardText: 'Pagar ' + money(l.amount, l.currency) }));
      }
      if (l.whatsapp && l.state === 'OPEN') add(root, h('div', { class: 'foot' }, h('a', { href: 'https://wa.me/' + l.whatsapp, target: '_blank', rel: 'noopener', text: '¿Preguntas? Escríbenos por WhatsApp' })));
      add(root, h('div', { class: 'powered', text: 'Pagos con Vitrina POS' }));
    };
    req('GET', lapi).then(showLink).catch(function (e) { clear(root); add(root, h('div', { class: 'error' }, h('h2', { text: 'No se puede pagar aquí' }), h('p', { text: e.message }))); });
    return;
  }

  // ---------- Pantalla de turnos (TV): grande, oscura, se actualiza sola ----------
  if (mode === 'tv') {
    document.body.className = 'tvbody';
    document.documentElement.style.background = '#0b1620';
    var tvTimer = null;
    var drawTv = function (d) {
      clear(root);
      root.className = 'app tv';
      function col(title, cls, list, empty) {
        return h('div', { class: 'tvcol ' + cls }, h('h2', { text: title }),
          list.length ? list.slice(0, 6).map(function (t) {
            return h('div', { class: 'tvrow' + (t.late ? ' late' : '') }, h('b', { text: t.turn }),
              h('div', null, h('span', { class: 'plate', text: t.plate }), h('small', { text: t.detail })));
          }) : h('p', { class: 'tvempty', text: empty }),
          list.length > 6 ? h('p', { class: 'tvempty', text: '+ ' + (list.length - 6) + ' más' }) : null);
      }
      add(root, h('div', { class: 'tvhead' }, h('div', { text: '🚿 ' + d.name + ' · Turnos' }), h('div', { class: 'clock', text: d.clock })));
      add(root, h('div', { class: 'tvcols' },
        col('Lavando ahora', 'wash', d.washing, 'Nadie en las bahías'),
        col('Siguientes', 'next', d.next, 'No hay espera'),
        col('Listos · pase a caja', 'ready', d.ready, '—')));
    };
    var loadTv = function () {
      req('GET', api + '/pantalla?k=' + encodeURIComponent(secret)).then(function (d) { drawTv(d); tvTimer = setTimeout(loadTv, 10000); })
        .catch(function (e) {
          // Si se va el internet un momento, la pantalla sigue con lo último y vuelve a intentar.
          if (!root.querySelector('.tvcols')) fail(e.message);
          tvTimer = setTimeout(loadTv, 15000);
        });
    };
    loadTv();
    return;
  }

  // ---------- Seguimiento de un ticket del lavadero (el QR del ticket impreso) ----------
  if (mode === 'ticket') {
    var drawTicket = function (t) {
      clear(root);
      var steps = ['En cola', 'Lavando', 'Detalles', 'Listo'];
      var title = t.cancelled ? 'Este turno se canceló' : t.delivered ? '¡Gracias por su visita!' : t.ready ? '¡Su vehículo está listo!' :
        ['Su vehículo está en cola', 'Están lavando su vehículo', 'Su vehículo está en secado y detalles'][t.step] || t.stage;
      add(root, h('div', { class: 'head' }, h('div', { class: 'row' }, h('div', { class: 'logo', text: '🚿' }),
        h('div', null, h('h1', { text: t.business }), h('p', { text: 'Seguimiento en vivo' })))));
      add(root, h('div', { class: 'done' + (t.ready ? '' : t.cancelled ? ' cancel' : ' wait') },
        h('div', { class: 'code', text: t.turn }), h('div', { class: 'when', text: [t.vehicle, t.plate].filter(Boolean).join(' · ') }),
        h('h2', { text: title }),
        !t.delivered && !t.cancelled ? h('div', { class: 'track' }, steps.map(function (s, i) {
          return h('div', { class: i <= t.step ? 'on' : '' }, h('i'), h('span', { text: s }));
        })) : null));
      if (!t.delivered && !t.cancelled && !t.ready) add(root, h('div', { class: 'card' }, h('div', { class: 'live' },
        t.step === 0 ? h('div', null, h('small', { text: 'Delante' }), h('b', { text: String(t.ahead) })) : null,
        t.step === 0 ? h('div', null, h('small', { text: 'Espera aprox.' }), h('b', { text: t.waitMin > 0 ? t.waitMin + ' min' : 'Es el siguiente' })) : null,
        t.step > 0 ? h('div', null, h('small', { text: 'Falta aprox.' }), h('b', { text: t.leftMin > 0 ? t.leftMin + ' min' : 'Casi listo' })) : null)));
      if (t.ready) add(root, h('p', { class: 'foot', text: 'Pase a caja con su ticket para recogerlo.' }));
      if (t.whatsapp) add(root, h('div', { class: 'foot' }, h('a', { href: 'https://wa.me/' + t.whatsapp, target: '_blank', rel: 'noopener', text: '¿Preguntas? Escríbanos por WhatsApp' })));
      add(root, h('div', { class: 'powered', text: 'Vitrina POS' }));
      if (!t.delivered && !t.cancelled) setTimeout(loadTicket, t.ready ? 60000 : 20000);
    };
    var loadTicket = function () {
      req('GET', api + '/t/' + encodeURIComponent(ticketCode)).then(drawTicket).catch(function (e) {
        if (!root.querySelector('.track, .done')) fail(e.message); else setTimeout(loadTicket, 30000);
      });
    };
    loadTicket();
    return;
  }

  // ---------- Carnet del socio del lavadero (el QR del carnet y el enlace del aviso de renovación) ----------
  if (mode === 'socio') {
    var drawCard = function (c) {
      clear(root);
      var stateText = c.state === 'EXPIRED' ? 'Vencida: renuévala para seguir' : c.state === 'CANCELLED' ? 'Membresía cancelada' :
        c.state === 'SOON' ? 'Renueva pronto' : 'Al día';
      add(root, h('div', { class: 'head' }, h('div', { class: 'row' }, h('div', { class: 'logo', text: '🚿' }),
        h('div', null, h('h1', { text: c.business }), h('p', { text: 'Carnet de socio' })))));
      add(root, h('div', { class: 'socio' + (c.state === 'EXPIRED' || c.state === 'CANCELLED' ? ' off' : '') },
        h('small', { text: c.plan.toUpperCase() }), h('h2', { text: c.name }),
        h('div', { class: 'plates' }, c.plates.map(function (p) { return h('span', { class: 'plate', text: p }); })),
        h('div', { class: 'qr' }, h('img', { src: api + '/s/' + encodeURIComponent(c.code) + '/qr.svg?k=' + encodeURIComponent(secret), alt: 'Código del carnet' })),
        h('div', { class: 'code', text: c.code })));
      add(root, h('div', { class: 'card' }, h('div', { class: 'live' },
        h('div', null, h('small', { text: c.monthly ? 'Lavados este mes' : 'Lavados del paquete' }),
          h('b', { text: c.washes > 0 ? (Math.max(c.washes - c.used, 0) + ' de ' + c.washes) : 'Ilimitados' })),
        h('div', null, h('small', { text: c.monthly ? 'Renueva' : 'Vence' }), h('b', { text: c.untilText })),
        h('div', null, h('small', { text: 'Estado' }), h('b', { text: stateText })))));
      add(root, h('p', { class: 'foot', text: 'Muéstralo al llegar: el turno se abre con tu placa y tu plan.' }));
      if (c.whatsapp) add(root, h('div', { class: 'foot' }, h('a', { href: 'https://wa.me/' + c.whatsapp, target: '_blank', rel: 'noopener', text: '¿Preguntas? Escríbenos por WhatsApp' })));
      add(root, h('div', { class: 'powered', text: 'Vitrina POS' }));
    };
    req('GET', api + '/s/' + encodeURIComponent(ticketCode) + '?k=' + encodeURIComponent(secret)).then(drawCard).catch(function (e) { fail(e.message); });
    return;
  }

  // ---------- Estado ----------
  var info = null;
  var st = { kind: '', vehicle: 'CARRO', services: [], therapist: '', day: '', slot: null, slotLabel: '', step: 1, error: '', busy: false, extras: [] };
  var X = window.VitrinaExtras;
  var saved = load('reserva:' + slug) || {};
  st.name = saved.name || ''; st.phone = saved.phone || ''; st.plate = saved.plate || '';
  if (saved.vehicle) st.vehicle = saved.vehicle;

  function kindInfo() { return info.kinds.filter(function (k) { return k.kind === st.kind; })[0]; }
  function chosen() { var k = kindInfo(); return k.services.filter(function (s) { return st.services.indexOf(s.id) >= 0; }); }
  function priceOf(s) { return st.kind === 'WASH' ? (s.prices[st.vehicle] || s.price) : s.price; }
  function total() { return chosen().reduce(function (a, s) { return a + priceOf(s) + (st.kind === 'SPA' ? X.price(s, st.extras) : 0); }, 0); }
  function minutes() { return chosen().reduce(function (a, s) { return a + (s.minutes || 0) + (st.kind === 'SPA' ? X.minutes(s, st.extras) : 0); }, 0); }

  // ---------- Color de la página (el que eligió el negocio para este módulo) ----------
  function paint(kind, dark, light) {
    document.body.className = kind === 'SPA' ? 'spa' : '';
    if (!dark || !light) return;
    var n = parseInt(light.slice(1), 16), mix = function (c) { return Math.round(c * 0.12 + 255 * 0.88); };
    var soft = 'rgb(' + mix(n >> 16 & 255) + ',' + mix(n >> 8 & 255) + ',' + mix(n & 255) + ')';
    var b = document.body.style;
    b.setProperty('--brand', dark); b.setProperty('--brand2', light); b.setProperty('--soft', soft);
  }
  function kindIcon(kind) { return kind === 'SPA' ? '🌸' : '🚗'; }

  // ---------- Cabecera ----------
  function header() {
    var chips = [h('span', { class: 'chip', text: '🕘 ' + info.openNow })];
    if (info.whatsapp) chips.push(h('a', { class: 'chip', href: 'https://wa.me/' + info.whatsapp, target: '_blank', rel: 'noopener', text: '💬 WhatsApp' }));
    if (info.maps) chips.push(h('a', { class: 'chip', href: info.maps, target: '_blank', rel: 'noopener', text: '📍 Cómo llegar' }));
    return h('div', { class: 'head' },
      h('div', { class: 'row' }, h('div', { class: 'logo', text: kindIcon(info.kind || st.kind) }),
        h('div', null, h('h1', { text: info.name }), h('p', { text: [info.address, info.hours].filter(Boolean).join(' · ') }))),
      h('div', { class: 'chips' }, chips));
  }
  // La reserva se ve con lo de su módulo (su nombre y su color), aunque se abra con el enlace de antes.
  function bookingHeader(b) {
    if (info && info.kind === b.kind) return header();
    return h('div', { class: 'head' }, h('div', { class: 'row' }, h('div', { class: 'logo', text: kindIcon(b.kind) }),
      h('div', null, h('h1', { text: b.business }), h('p', { text: b.kind === 'SPA' ? 'Masajes' : 'Lavado de vehículos' }))));
  }
  // Un enlace de antes (el del negocio) que abre una reserva de otro módulo: se pasa a la página de su módulo.
  function toOwnPage(b) {
    if (!b.slug || b.slug === slug) return false;
    var pre = location.pathname.indexOf('/reservas/') === 0 ? '/reservas/' : '/';
    location.replace(pre + encodeURIComponent(b.slug) + '/r/' + encodeURIComponent(b.code) + '?k=' + encodeURIComponent(b.secret) + (payBack ? '&pago=' + payBack : ''));
    return true;
  }

  function bar(label, sum, btnText, onClick, disabled) {
    return h('div', { class: 'bar' }, h('div', { class: 'in' },
      h('div', { class: 'sum' }, h('span', { text: label }), h('b', { text: sum })),
      h('button', { class: 'btn', disabled: disabled || st.busy, onclick: onClick, text: btnText })));
  }

  // ---------- Paso 1: qué necesitas ----------
  function step1() {
    var k = kindInfo();
    var out = [];
    if (st.kind === 'WASH') {
      out.push(h('section', null, h('h2', { text: 'Tu vehículo' }), h('div', { class: 'vehicles' }, info.vehicles.map(function (v) {
        return h('button', { class: 'veh' + (st.vehicle === v.key ? ' on' : ''), onclick: function () { st.vehicle = v.key; render(); } },
          h('b', { text: vehicleIcons[v.key] || '🚗' }), v.label);
      }))));
    }
    out.push(h('section', null, h('h2', { text: st.kind === 'WASH' ? 'Servicios' : 'Elige tu masaje' }), k.services.map(function (s) {
      var on = st.services.indexOf(s.id) >= 0;
      return h('button', {
        class: 'svc' + (on ? ' on' : '') + (st.kind === 'SPA' ? ' radio' : ''), onclick: function () {
          if (st.kind === 'SPA') { st.services = [s.id]; st.extras = X.keep(s, st.extras); }
          else st.services = on ? st.services.filter(function (x) { return x !== s.id; }) : st.services.concat([s.id]);
          st.slot = null; render();
        },
      }, h('span', { class: 'box', text: on ? '✓' : '' }),
        h('span', { class: 'name' }, h('b', { text: s.name }), s.minutes ? h('span', { text: s.minutes + ' min' }) : null),
        h('span', { class: 'price', text: money(priceOf(s), info.currency) }));
    })));
    // Masajes: "¿Le agregas algo?" con los extras del masaje elegido (ver extras.js).
    if (st.kind === 'SPA') out.push(X.section({ svc: chosen()[0], ids: st.extras, h: h, money: money, currency: info.currency,
      onToggle: function (id, on) { st.extras = on ? st.extras.concat([id]) : st.extras.filter(function (x) { return x !== id; }); st.slot = null; render(); } }));
    if (st.kind === 'SPA' && k.therapists.length) {
      out.push(h('section', null, h('h2', null, '¿Con quién? ', h('small', { text: '(opcional)' })), h('div', { class: 'people' },
        [''].concat(k.therapists).map(function (t) {
          return h('button', { class: 'person' + (st.therapist === t ? ' on' : ''), onclick: function () { st.therapist = t; st.slot = null; render(); }, text: t || 'Cualquiera' });
        }))));
    }
    var m = minutes();
    out.push(bar(m ? 'Unos ' + m + ' min' : 'Elige lo que necesitas', money(total(), info.currency), 'Elegir hora →',
      function () { st.step = 2; st.error = ''; render(); window.scrollTo(0, 0); }, !st.services.length));
    return out;
  }

  // ---------- Paso 2: día, hora y tus datos ----------
  var slotsBox = null;
  function loadSlots() {
    if (!slotsBox) return;
    clear(slotsBox);
    add(slotsBox, h('p', { class: 'hint', text: 'Buscando horas libres…' }));
    var q = '?tipo=' + st.kind + '&dia=' + st.day + '&servicios=' + st.services.join(',') + '&con=' + encodeURIComponent(st.therapist) + '&extras=' + st.extras.join(',');
    var box = slotsBox;
    req('GET', api + '/horas' + q).then(function (list) {
      if (box !== slotsBox) return;
      clear(box);
      if (!list.length) return add(box, h('p', { class: 'hint', text: 'Ese día no hay horas para reservar.' }));
      if (!list.some(function (s) { return s.free; })) add(box, h('p', { class: 'hint', text: 'Ese día ya está lleno. Prueba otro día.' }));
      else add(box, h('p', { class: 'hint', text: st.kind === 'WASH' ? 'Horas con espacio libre (se calculan con las bahías y las reservas del día):' : 'Horas libres:' }));
      add(box, h('div', { class: 'slots' }, list.map(function (s) {
        return h('button', {
          class: 'slot' + (st.slot === s.startAt ? ' on' : ''), disabled: !s.free,
          onclick: function () { st.slot = s.startAt; st.slotLabel = s.label; render(); }, text: s.label,
        });
      })));
    }).catch(function (e) { clear(box); add(box, h('p', { class: 'msg', text: e.message })); });
  }

  function dayStrip(onPick) {
    return h('div', { class: 'days' }, info.days.map(function (d) {
      return h('button', { class: 'day' + (st.day === d.date ? ' on' : ''), disabled: !d.open, onclick: function () { st.day = d.date; st.slot = null; onPick(); } },
        h('span', { text: d.weekday }), h('b', { text: d.day }));
    }));
  }

  function step2() {
    if (!st.day) { var first = info.days.filter(function (d) { return d.open; })[0]; st.day = first ? first.date : ''; }
    var name = h('input', { value: st.name, autocomplete: 'name', placeholder: 'Tu nombre', oninput: function (e) { st.name = e.target.value; check(); } });
    var phone = h('input', { value: st.phone, type: 'tel', autocomplete: 'tel', inputmode: 'tel', placeholder: '809-555-0101', oninput: function (e) { st.phone = e.target.value; check(); } });
    var plate = st.kind === 'WASH' ? h('input', { class: 'plate', value: st.plate, maxlength: 10, placeholder: 'A123456', oninput: function (e) { st.plate = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, ''); e.target.value = st.plate; } }) : null;
    var note = h('textarea', { rows: 2, placeholder: st.kind === 'WASH' ? 'Algo que debamos saber (opcional)' : 'Algo que debamos saber: lesiones, preferencias… (opcional)', oninput: function (e) { st.note = e.target.value; } });
    note.value = st.note || '';
    var trap = h('input', { class: 'trap', tabindex: '-1', autocomplete: 'off', name: 'website', 'aria-hidden': 'true' });
    slotsBox = h('div');
    var whenText = function () { var d = info.days.filter(function (x) { return x.date === st.day; })[0]; return (d ? (d.weekday === 'Hoy' ? 'Hoy' : d.weekday + ' ' + d.day) : '') + (st.slot ? ' · ' + st.slotLabel : ''); };
    var btn;
    function check() { if (btn) btn.disabled = !(st.slot && st.name.trim().length >= 2 && st.phone.replace(/\D/g, '').length >= 10) || st.busy; }
    function submit() {
      st.busy = true; check(); st.error = '';
      save('reserva:' + slug, { name: st.name.trim(), phone: st.phone.trim(), plate: st.plate, vehicle: st.vehicle });
      req('POST', api, {
        kind: st.kind, startAt: st.slot, services: st.services, name: st.name.trim(), phone: st.phone.trim(), plate: st.plate,
        vehicleType: st.kind === 'WASH' ? st.vehicle : '', therapist: st.therapist, note: (st.note || '').trim(), website: trap.value, token: info.token,
        extras: st.kind === 'SPA' ? st.extras : [],
      }).then(function (b) {
        var mine = load('mis-reservas') || [];
        mine.unshift({ slug: slug, code: b.code, k: b.secret, at: b.startAt });
        save('mis-reservas', mine.slice(0, 20));
        history.replaceState(null, '', base + '/r/' + encodeURIComponent(b.code) + '?k=' + encodeURIComponent(b.secret));
        code = b.code; secret = b.secret; showBooking(b, true);
      }).catch(function (e) { st.busy = false; if (e.status === 403) return showContact(); st.error = e.message; render(); if (/llenó|hora/.test(e.message)) loadSlots(); });
    }
    var bottom = bar(whenText() || 'Elige día y hora', money(total(), info.currency), info.deposit ? 'Continuar al pago' : 'Reservar', submit, true);
    btn = bottom.querySelector('button');
    var out = [
      h('section', null, h('button', { class: 'back', onclick: function () { st.step = 1; render(); }, text: '← Cambiar servicios' }),
        h('h2', { text: '¿Cuándo vienes?' }), dayStrip(function () { render(); }), slotsBox),
      st.error ? h('div', { class: 'msg', text: st.error }) : null,
      h('section', null, h('h2', { text: 'Tus datos' }),
        h('label', { text: 'Nombre' }), name, h('label', { text: 'WhatsApp' }), phone,
        plate ? [h('label', { text: 'Placa (opcional)' }), plate] : null,
        h('label', { text: 'Nota' }), note, trap,
        h('p', { class: 'hint', text: info.deposit
          ? 'En el siguiente paso pagas un depósito con tarjeta para guardar tu hora; el resto lo pagas en el local.'
          : (info.confirm ? 'El negocio confirma tu reserva y te avisa. ' : '') + 'Se paga en el local. Con tu enlace puedes cambiar la hora o cancelar.' })),
      bottom,
    ];
    setTimeout(function () { loadSlots(); check(); }, 0);
    return out;
  }

  // ---------- Pantalla de la reserva (después de reservar o al abrir el enlace) ----------
  var timer = null;
  function showBooking(b, fresh) {
    clearTimeout(timer);
    if (toOwnPage(b)) return;
    if (b.status === 'HOLD') return showPay(b);
    var justPaid = payBack === 'ok' && b.paid > 0;
    if (payBack) { payBack = ''; history.replaceState(null, '', base + '/r/' + encodeURIComponent(b.code) + '?k=' + encodeURIComponent(b.secret)); }
    if (justPaid) fresh = true;
    paint(b.kind, b.colorDark, b.colorLight);
    clear(root);
    add(root, bookingHeader(b));
    var cancelled = b.status === 'CANCELLED';
    var waiting = b.status === 'NEW';
    var first = (b.name || '').split(' ')[0];
    var title = cancelled ? 'Reserva cancelada' : b.status === 'ARRIVED' ? '¡Ya llegaste!' : b.status === 'NO_SHOW' ? 'La reserva se cerró' :
      waiting ? (fresh ? '¡Recibimos tu reserva, ' + first + '!' : 'Tu reserva espera confirmación') : (fresh ? '¡Listo, ' + first + '! Tu reserva está hecha' : 'Tu reserva está confirmada');
    if (b.paid > 0 && !cancelled && fresh) title = waiting ? 'Recibimos tu depósito. El negocio confirma tu reserva pronto' : '¡Listo! Tu reserva está confirmada';
    var top = h('div', { class: 'done' + (cancelled ? ' cancel' : waiting ? ' wait' : '') },
      h('div', { class: 'check', text: cancelled ? '✕' : waiting ? '…' : '✓' }),
      h('h2', { text: title }),
      b.paid > 0 && !cancelled ? h('div', { style: 'margin-bottom:4px', text: 'Recibimos tu depósito de ' + money(b.paid, b.currency) }) : null,
      h('div', { class: 'when', text: b.whenText }),
      !cancelled ? h('div', { class: 'code', text: b.code }) : null,
      !cancelled && b.status !== 'ARRIVED' ? h('img', { class: 'qr', alt: 'Código QR de la reserva', src: api + '/r/' + encodeURIComponent(b.code) + '/qr.svg?k=' + encodeURIComponent(b.secret) }) : null,
      !cancelled && b.status !== 'ARRIVED' ? h('p', { class: 'hint', text: waiting ? 'El negocio la confirma pronto. Al llegar, muestra este código.' :
        b.kind === 'WASH' ? 'Muestra este código al llegar: lo escaneamos y entras directo a la cola.' : 'Muestra este código al llegar.' }) : null);
    add(root, top);
    if (b.live) {
      add(root, h('div', { class: 'card' }, h('div', { class: 'live' },
        h('div', null, h('small', { text: 'Tu turno' }), h('b', { text: b.live.turn })),
        h('div', null, h('small', { text: b.live.ready ? '¡Listo!' : 'Ahora' }), h('b', { text: b.live.ready ? 'Pasa a recogerlo' : b.live.stage })),
        b.live.ahead > 0 ? h('div', null, h('small', { text: 'Delante' }), h('b', { text: String(b.live.ahead) })) : null)));
    }
    add(root, h('div', { class: 'card' },
      h('div', { class: 'top' }, h('span', { text: [b.vehicle, b.plate].filter(Boolean).join(' · ') || (b.therapist ? 'Con ' + b.therapist : b.services[0] || '') }),
        h('span', { text: money(b.total, b.currency) })),
      h('div', { class: 'sub', text: b.services.join(' · ') + (b.paid > 0 ? '' : ' · se paga en el local') })));
    // Comprobante del depósito.
    if (b.paid > 0 && !cancelled) {
      add(root, h('div', { class: 'card rows' },
        h('div', { class: 'r' }, h('span', { text: 'Código de reserva' }), h('b', { text: b.code })),
        h('div', { class: 'r' }, h('span', { text: 'Cuándo' }), h('b', { text: b.whenText })),
        h('div', { class: 'r' }, h('span', { text: 'Pagado' }), h('b', { text: (b.paidUsd ? usdText(b.paidUsd) + ' (' + money(b.paid, b.currency) + ')' : money(b.paid, b.currency)) + (b.payCard ? ' · ' + b.payCard : '') + (b.practice ? ' (práctica)' : '') })),
        h('div', { class: 'r' }, h('span', { text: 'Pagas al llegar' }), h('b', { text: money(b.rest, b.currency) })),
        b.cancelBefore ? h('div', { class: 'r' }, h('span', { text: 'Cancelas gratis hasta' }), h('b', { text: b.cancelBefore })) : null));
      add(root, h('div', { class: 'foot' }, h('button', { class: 'link', onclick: function () { window.print(); }, text: '⬇ Guardar comprobante' })));
    }
    if (cancelled && b.refund) add(root, h('div', { class: 'refund', text:
      b.refund === 'REFUNDED' ? 'Tu depósito ya se devolvió a tu tarjeta.' :
      b.refund === 'TO_REFUND' ? 'Te devolvemos tu depósito a la misma tarjeta. Según tu banco, puede tardar unos días en verse.' :
      'Cancelaste después de la hora límite (' + b.cancelBefore + '): el depósito no se devuelve.' }));
    var link = location.origin + base + '/r/' + encodeURIComponent(b.code) + '?k=' + encodeURIComponent(b.secret);
    if (!cancelled && b.status !== 'ARRIVED' && b.status !== 'NO_SHOW') {
      add(root, h('div', { class: 'acts' },
        h('a', { class: 'btn wa', href: 'https://wa.me/?text=' + encodeURIComponent('Mi reserva en ' + b.business + ': ' + b.code + ' · ' + b.whenText + '\n' + link), target: '_blank', rel: 'noopener', style: 'text-align:center;text-decoration:none', text: '💬 Guardar en WhatsApp' }),
        h('button', { class: 'btn line', onclick: function () { calendar(b, link); }, text: '📅 Al calendario' })));
      if (b.canChange) add(root, h('div', { class: 'foot' }, '¿No puedes venir? ',
        h('button', { class: 'link', onclick: function () { changeTime(b); }, text: 'Cambiar hora' }), ' · ',
        h('button', { class: 'link red', onclick: function () { cancelIt(b); }, text: 'Cancelar' })));
      add(root, h('div', { class: 'foot', text: b.kind === 'WASH' ? 'Con este enlace ves en vivo si tu vehículo ya está listo.' : 'Guarda este enlace para ver o cambiar tu reserva.' }));
    } else if (cancelled && info) {
      add(root, h('div', { class: 'foot' }, h('a', { href: base, text: 'Hacer otra reserva' })));
    }
    if (b.whatsapp) add(root, h('div', { class: 'foot' }, h('a', { href: 'https://wa.me/' + b.whatsapp, target: '_blank', rel: 'noopener', text: '¿Preguntas? Escríbenos por WhatsApp' })));
    add(root, h('div', { class: 'powered', text: 'Reservas con Vitrina POS' }));
    window.scrollTo(0, 0);
    // En vivo: mientras la reserva sigue abierta (o el vehículo está en el lavadero), se actualiza sola.
    if (!cancelled && b.status !== 'NO_SHOW' && !(b.live && b.live.ready)) timer = setTimeout(refresh, b.live ? 20000 : 60000);
  }

  // ---------- Masajes (94): esta hora no se puede reservar en línea (que escriba o llame al negocio) ----------
  function showContact() {
    clear(root);
    add(root, header());
    var tel = info.whatsapp ? 'tel:+' + info.whatsapp : '';
    add(root, h('div', { class: 'card contact' }, h('h2', { text: 'Esta hora no se puede reservar en línea' }),
      h('p', { class: 'hint', text: 'Escríbenos y te buscamos un espacio.' }),
      info.whatsapp ? h('a', { class: 'btn wa', href: 'https://wa.me/' + info.whatsapp, target: '_blank', rel: 'noopener', text: 'WhatsApp' }) : null,
      tel ? h('a', { class: 'btn line', href: tel, text: 'Llamar' }) : null));
    add(root, h('div', { class: 'foot' }, h('button', { class: 'link', onclick: function () { render(); }, text: '← Volver' })));
    add(root, h('div', { class: 'powered', text: 'Reservas con Vitrina POS' }));
    window.scrollTo(0, 0);
  }

  // ---------- Paso 3: pagar el depósito (la hora queda guardada unos minutos) ----------
  function showPay(b) {
    paint(b.kind, b.colorDark, b.colorLight);
    clear(root);
    add(root, bookingHeader(b));
    add(root, h('div', { class: 'steps' }, [1, 2, 3].map(function () { return h('i', { class: 'on' }); })));
    add(root, h('div', { class: 'stepname', text: 'Paso 3 de 3 · Paga el depósito' }));
    var failed = b.payNote || (payBack === 'no' ? 'El pago no se completó' : '');
    if (payBack) { payBack = ''; history.replaceState(null, '', base + '/r/' + encodeURIComponent(b.code) + '?k=' + encodeURIComponent(b.secret)); }
    if (failed) add(root, h('div', { class: 'msg', text: 'Tu pago no pasó: ' + failed + '. Puedes intentarlo otra vez o con otra tarjeta.' }));
    var lines = (b.lines && b.lines.length ? b.lines : b.services.map(function (n) { return { name: n, price: 0 }; }));
    add(root, h('div', { class: 'card lines' }, h('h2', { style: 'margin:2px 0 4px', text: 'Tu reserva' }),
      lines.map(function (l, i) {
        return h('div', { class: 'ln' }, h('div', null, l.name + (i === 0 && b.vehicle ? ' · ' + b.vehicle : ''), i === 0 ? h('small', { text: b.whenText }) : null),
          l.price ? h('b', { text: money(l.price, b.currency) }) : null);
      }),
      h('div', { class: 'ln tot' }, h('span', { text: 'Total' }), h('b', { text: money(b.total, b.currency) }))));
    // La página no pide depósito, pero esta reserva sí (masajes, 94): se le dice sin más explicación.
    if (!(info && info.deposit)) add(root, h('div', { class: 'practice', text: 'Para esta reserva se pide un depósito de ' + money(b.deposit, b.currency) + '. Se descuenta del total el día de tu cita.' }));
    add(root, h('div', { class: 'paybox' }, h('small', { text: 'PAGA AHORA SOLO EL DEPÓSITO' }), h('div', { class: 'big', text: money(b.deposit, b.currency) }),
      h('p', { text: 'El resto (' + money(b.total - b.deposit, b.currency) + ') lo pagas al llegar. Si cancelas antes de las ' + b.cancelBefore + ', te lo devolvemos completo.' })));
    if (b.practice) add(root, h('div', { class: 'practice', text: 'Modo práctica: este negocio está probando los pagos en línea. No se cobra nada y no se pide tarjeta.' }));
    var payHref = api + '/r/' + encodeURIComponent(b.code) + '/pagar?k=' + encodeURIComponent(b.secret);
    add(root, payChooser({ amount: b.deposit, currency: b.currency, card: b.cardOffered, usd: b.paypalUsd, practice: b.practice, payBy: b.payBy, business: b.business,
      cardHref: payHref, paypalHref: payHref + '&m=paypal', cardText: 'Pagar ' + money(b.deposit, b.currency) + ' y reservar', paypalSuffix: ' y reservar' }));
    var tm = h('div', { class: 'timer' });
    add(root, tm);
    (function tick() {
      var left = Math.max(0, b.holdUntil - Date.now());
      clear(tm);
      if (left <= 0) { add(tm, 'Se acabó el tiempo para pagar. '); add(tm, h('a', { href: base, text: 'Haz la reserva otra vez' })); refresh(); return; }
      var m = Math.floor(left / 60000), sec = Math.floor(left / 1000) % 60;
      add(tm, 'Guardamos tu hora por '); add(tm, h('b', { text: m + ':' + (sec < 10 ? '0' : '') + sec })); add(tm, ' minutos');
      timer = setTimeout(tick, 1000);
    })();
    add(root, h('div', { class: 'foot' }, h('button', { class: 'link red', onclick: function () { cancelIt(b); }, text: 'Cancelar reserva' })));
    add(root, h('div', { class: 'powered', text: 'Reservas con Vitrina POS' }));
    window.scrollTo(0, 0);
  }

  // ---------- Cómo paga: tarjeta o PayPal (en dólares) ----------
  function usdText(c) { return 'US$' + (c / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }); }
  function payChooser(o) {
    var wrap = h('div');
    var both = o.card && o.usd > 0;
    var method = o.card ? 'card' : 'paypal';
    function draw() {
      clear(wrap);
      if (both) {
        add(wrap, h('div', { class: 'howpay', text: '¿Cómo pagas?' }));
        add(wrap, h('button', { class: 'opt' + (method === 'card' ? '' : ' off'), onclick: function () { method = 'card'; draw(); } }, h('i', { class: 'rd' }),
          h('div', { style: 'flex:1;text-align:left' }, h('b', { text: 'Tarjeta de crédito o débito' }),
            h('div', { class: 'brands' }, ['VISA', 'Mastercard', 'AMEX'].map(function (x) { return h('span', { text: x }); }))),
          h('b', { text: money(o.amount, o.currency) })));
      }
      if (o.usd > 0 && (both || !o.card)) add(wrap, h('button', { class: 'opt' + (method === 'paypal' ? '' : ' off'), onclick: function () { method = 'paypal'; draw(); } }, h('i', { class: 'rd' }),
        h('div', { style: 'flex:1;text-align:left' }, h('span', { class: 'pp' }, 'Pay', h('i', { text: 'Pal' })),
          h('div', { class: 'ppsub', text: 'Se cobra en dólares · equivale a ' + money(o.amount, o.currency) })),
        h('b', { text: usdText(o.usd) })));
      else if (!both) add(wrap, h('div', { class: 'opt' }, h('i', { class: 'rd' }), h('div', null, h('b', { text: 'Tarjeta de crédito o débito' }),
        h('div', { class: 'brands' }, ['VISA', 'Mastercard', 'AMEX'].map(function (x) { return h('span', { text: x }); })))));
      var pp = method === 'paypal';
      add(wrap, h('a', { class: 'btn paybtn' + (pp ? ' ppbtn' : ''), style: 'text-align:center;text-decoration:none', href: pp ? o.paypalHref : o.cardHref,
        text: pp ? 'Pagar ' + usdText(o.usd) + ' con PayPal' + (o.paypalSuffix || '') : o.cardText }));
      add(wrap, h('div', { class: 'lock' }, h('span', { text: '🔒' }), h('span', { text: o.practice && !pp ? 'En práctica no escribes ninguna tarjeta.'
        : pp ? 'Entras a tu cuenta de PayPal (o pagas con tarjeta ahí). ' + o.business + ' nunca ve tus datos.'
        : 'Escribirás tu tarjeta en la página segura del banco (' + o.payBy + '). ' + o.business + ' nunca ve tus datos.' })));
    }
    draw();
    return wrap;
  }

  function refresh() {
    req('GET', api + '/r/' + encodeURIComponent(code) + '?k=' + encodeURIComponent(secret)).then(function (b) { showBooking(b, false); })
      .catch(function () { timer = setTimeout(refresh, 60000); });
  }

  function cancelIt(b) {
    var extra = '';
    if (b.paid > 0) extra = Date.now() < b.cancelAt ? '\n\nTe devolvemos tu depósito de ' + money(b.paid, b.currency) + '.'
      : '\n\nYa pasó la hora límite (' + b.cancelBefore + '): el depósito de ' + money(b.paid, b.currency) + ' no se devuelve.';
    if (!confirm('¿Cancelar tu reserva de ' + b.whenText + '?' + extra)) return;
    req('POST', api + '/r/' + encodeURIComponent(b.code) + '/cancelar?k=' + encodeURIComponent(b.secret)).then(function (x) { showBooking(x, false); })
      .catch(function (e) { alert(e.message); });
  }

  // Cambiar la hora: la misma lista de días y horas; al tocar "Cambiar" se guarda.
  var moving = null;
  function changeTime(b) {
    clearTimeout(timer);
    moving = b;
    st.kind = b.kind; st.slot = null; st.day = '';
    var k = info.kinds.filter(function (x) { return x.kind === b.kind; })[0];
    st.services = k ? k.services.filter(function (s) { return b.services.indexOf(s.name) >= 0; }).map(function (s) { return s.id; }) : [];
    st.therapist = b.therapist || '';
    st.extras = k && st.services.length ? X.fromBooking(k.services.filter(function (s) { return s.id === st.services[0]; })[0], b.services) : [];
    render();
  }

  function renderMove() {
    var b = moving;
    if (!st.day) { var f = info.days.filter(function (d) { return d.open; })[0]; st.day = f ? f.date : ''; }
    slotsBox = h('div');
    add(root, h('section', null, h('button', { class: 'back', onclick: function () { moving = null; showBooking(b, false); }, text: '← Volver a mi reserva' }),
      h('h2', { text: 'Elige la nueva hora' }), h('p', { class: 'hint', text: 'Ahora: ' + b.whenText }), dayStrip(function () { render(); }), slotsBox));
    if (st.error) add(root, h('div', { class: 'msg', text: st.error }));
    add(root, bar('Nueva hora', st.slot ? st.slotLabel : '—', 'Cambiar', function () {
      st.busy = true; st.error = ''; render();
      req('POST', api + '/r/' + encodeURIComponent(b.code) + '/cambiar?k=' + encodeURIComponent(b.secret), { startAt: st.slot })
        .then(function (x) { st.busy = false; moving = null; showBooking(x, false); })
        .catch(function (e) { st.busy = false; st.error = e.message; render(); });
    }, !st.slot));
    setTimeout(loadSlots, 0);
  }

  function calendar(b, link) {
    var start = new Date(b.startAt);
    var end = new Date(b.startAt + 60 * 60000);
    function f(d) { return d.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}/, ''); }
    var ics = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//Vitrina POS//Reservas//ES', 'BEGIN:VEVENT', 'UID:' + b.code + '@vitrinapos',
      'DTSTAMP:' + f(new Date()), 'DTSTART:' + f(start), 'DTEND:' + f(end), 'SUMMARY:' + b.business + ' · ' + b.code,
      'DESCRIPTION:' + b.services.join(', ') + ' · ' + link, 'END:VEVENT', 'END:VCALENDAR'].join('\r\n');
    var url = URL.createObjectURL(new Blob([ics], { type: 'text/calendar' }));
    var a = h('a', { href: url, download: 'reserva-' + b.code + '.ics' });
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(function () { URL.revokeObjectURL(url); }, 4000);
  }

  // ---------- Dibujo ----------
  function render() {
    paint(st.kind, info.colorDark, info.colorLight);
    clear(root);
    add(root, header());
    if (moving) return renderMove();
    add(root, h('div', { class: 'steps' }, [1, 2, 3].map(function (n) { return h('i', { class: n <= st.step ? 'on' : '' }); })));
    add(root, h('div', { class: 'stepname', text: st.step === 1 ? 'Paso 1 de 3 · Qué necesitas' : 'Paso 2 de 3 · Día, hora y tus datos' }));
    add(root, st.step === 1 ? step1() : step2());
    add(root, h('div', { class: 'powered', text: 'Reservas con Vitrina POS' }));
  }

  req('GET', api + '/datos').then(function (i) {
    info = i;
    document.title = 'Reservar · ' + i.name;
    // Una página = un módulo (sin pestañas): todo lo que se ve aquí es de ese módulo.
    st.kind = i.kind || i.kinds[0].kind;
    if (code) {
      req('GET', api + '/r/' + encodeURIComponent(code) + '?k=' + encodeURIComponent(secret)).then(function (b) { showBooking(b, false); })
        .catch(function (e) { fail(e.message); });
    } else render();
  }).catch(function (e) {
    // La reserva se puede ver aunque el negocio ya no reciba nuevas.
    if (code) req('GET', api + '/r/' + encodeURIComponent(code) + '?k=' + encodeURIComponent(secret)).then(function (b) { showBooking(b, false); })
      .catch(function () { fail(e.message); });
    else fail(e.message);
  });
})();
