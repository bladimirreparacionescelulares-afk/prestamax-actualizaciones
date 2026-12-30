/* Mi cuenta en la página de Vitrina: entrar y cada parte del menú. Los datos los da /cuenta/api (Cuenta.kt). */
(function () {
  'use strict';

  // El recibo (página aparte): solo el botón de imprimir.
  var pr = document.querySelector('[data-print]');
  if (pr) { pr.addEventListener('click', function () { window.print(); }); return; }

  var $ = function (id) { return document.getElementById(id); };
  var MESES = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic'];
  var me = null, biz = null, sum = null, busy = false;

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  function money(c) { var v = (c || 0) / 100; return 'RD$' + v.toLocaleString('en-US', { minimumFractionDigits: v % 1 ? 2 : 0, maximumFractionDigits: 2 }); }
  function usd(c) { return 'US$' + ((c || 0) / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }); }
  function day(ms, year) {
    if (!ms) return '';
    var d = new Date(ms), now = new Date();
    if (!year && d.toDateString() === now.toDateString()) return 'Hoy';
    return d.getDate() + ' ' + MESES[d.getMonth()] + (year || d.getFullYear() !== now.getFullYear() ? ' ' + d.getFullYear() : '');
  }
  function ago(ms) {
    if (!ms) return 'sin usar todavía';
    var m = Math.max(0, Math.round((Date.now() - ms) / 60000));
    if (m < 2) return 'ahora mismo';
    if (m < 60) return 'hace ' + m + ' minutos';
    var h = Math.round(m / 60); if (h < 24) return 'hace ' + h + (h === 1 ? ' hora' : ' horas');
    var d = Math.round(h / 24); return d === 1 ? 'ayer' : 'hace ' + d + ' días';
  }
  function months(m) { return m === 12 ? '1 año' : m === 1 ? '1 mes' : m + ' meses'; }
  function method(m) {
    if (!m) return '';
    if (m.indexOf('tarjeta') === 0 || m === 'azul' || m === 'cardnet') return 'Tarjeta';
    return { paypal: 'PayPal', transferencia: 'Transferencia', manual: 'Registrado por Vitrina POS' }[m] || m;
  }
  function plural(n, a, b) { return n + ' ' + (n === 1 ? a : b); }

  function toast(t) {
    var el = $('toast'); el.textContent = t; el.hidden = false;
    clearTimeout(toast.t); toast.t = setTimeout(function () { el.hidden = true; }, 4200);
  }

  /** Pregunta antes de hacer algo que no se deshace. */
  function ask(title, html, yes, danger) {
    return new Promise(function (ok) {
      $('m-t').textContent = title; $('m-x').innerHTML = html; $('m-si').textContent = yes;
      $('m-si').className = 'bt' + (danger ? ' r' : ' g'); $('modal').hidden = false;
      function close(v) { $('modal').hidden = true; $('m-si').onclick = $('m-no').onclick = null; ok(v); }
      $('m-si').onclick = function () { close(true); }; $('m-no').onclick = function () { close(false); };
    });
  }

  /** Pedido a Mi cuenta. Si la sesión se cerró, vuelve a "Entra a tu cuenta". */
  function api(method, path, body) {
    var opt = { method: method, credentials: 'same-origin', cache: 'no-store', headers: { 'X-Mi-Cuenta': '1' } };
    if (body !== undefined) { opt.headers['Content-Type'] = 'application/json'; opt.body = JSON.stringify(body); }
    return fetch((path.indexOf('/v1/') === 0 ? '' : '/cuenta/api') + path, opt).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (d) {
        if (r.status === 401 && path !== '/entrar' && path.indexOf('/v1/') !== 0) { login(d.error || 'Tu sesión de Mi cuenta se cerró. Entra de nuevo.'); throw new Error(''); }
        if (!r.ok) throw new Error(d.error || (r.status === 413 ? 'El archivo pesa demasiado' : 'No se pudo. Revisa tu internet e inténtalo de nuevo.'));
        return d;
      });
    }, function () { throw new Error('No hay conexión. Revisa tu internet e inténtalo de nuevo.'); });
  }

  /** Un botón ocupado mientras espera (no se manda dos veces). */
  function hold(btn, text, p) {
    if (busy) return Promise.resolve();
    busy = true; var old = btn ? btn.textContent : ''; if (btn) { btn.disabled = true; if (text) btn.textContent = text; }
    return p().finally(function () { busy = false; if (btn && document.body.contains(btn)) { btn.disabled = false; btn.textContent = old; } });
  }
  function fail(e, box) { if (!e || !e.message) return; if (box) { box.textContent = e.message; box.hidden = false; } else toast(e.message); }

  // ---------------- Entrar ----------------

  var fe = $('f-entrar'), fo = $('f-olvide');
  function login(msg) {
    me = null; $('app').hidden = true; $('entrar').hidden = false; fo.hidden = true; fe.hidden = false;
    var e = $('e-entrar'); e.hidden = !msg; e.textContent = msg || '';
    var q = new URLSearchParams(location.search).get('correo');
    if (q && !fe.elements.email.value) fe.elements.email.value = q;
    (fe.elements.email.value ? fe.elements.password : fe.elements.email).focus();
  }
  fe.addEventListener('submit', function (ev) {
    ev.preventDefault();
    var box = $('e-entrar'); box.hidden = true;
    var email = fe.elements.email.value.trim(), pw = fe.elements.password.value;
    if (!email || !pw) { box.textContent = 'Escribe tu correo y tu contraseña'; box.hidden = false; return; }
    hold(fe.querySelector('button[type=submit]'), 'Entrando…', function () {
      return api('POST', '/entrar', { email: email, password: pw }).then(function (d) { fe.elements.password.value = ''; start(d); }).catch(function (e) { fail(e, box); });
    });
  });
  var step2 = false;
  $('a-olvide').addEventListener('click', function () {
    fe.hidden = true; fo.hidden = false; step2 = false; $('paso2').hidden = true; $('l-correo2').hidden = false; $('e-olvide').hidden = true;
    $('b-olvide').textContent = 'Enviar código'; $('t-olvide').textContent = 'Te enviaremos un código de 6 números al correo de tu cuenta.';
    fo.elements.email.value = fe.elements.email.value; fo.elements.email.focus();
  });
  $('a-volver').addEventListener('click', function () { login(); });
  fo.addEventListener('submit', function (ev) {
    ev.preventDefault();
    var box = $('e-olvide'); box.hidden = true;
    var email = fo.elements.email.value.trim();
    if (!email) { box.textContent = 'Escribe tu correo'; box.hidden = false; return; }
    if (!step2) return hold($('b-olvide'), 'Enviando…', function () {
      return api('POST', '/v1/contrasena/olvide', { email: email }).then(function () {
        step2 = true; $('paso2').hidden = false; $('l-correo2').hidden = true; $('b-olvide').textContent = 'Cambiar la contraseña';
        $('t-olvide').textContent = 'Si ' + email + ' tiene una cuenta, te llegó un código de 6 números. Vence en 30 minutos.';
        fo.elements.code.focus();
      }).catch(function (e) { fail(e, box); });
    });
    var code = fo.elements.code.value.trim(), pw = fo.elements.password.value;
    if (!/^\d{6}$/.test(code)) { box.textContent = 'El código tiene 6 números'; box.hidden = false; return; }
    hold($('b-olvide'), 'Cambiando…', function () {
      return api('POST', '/v1/contrasena/restablecer', { email: email, code: code, newPassword: pw }).then(function () {
        fe.elements.email.value = email; login(); toast('Contraseña cambiada. Entra con la nueva.');
      }).catch(function (e) { fail(e, box); });
    });
  });

  // ---------------- Mi cuenta ----------------

  var TITLES = { resumen: 'Resumen', plan: 'Plan y pagar', cambiar: 'Cambiar de plan', pagos: 'Pagos y recibos', equipos: 'Equipos', usuarios: 'Usuarios y accesos',
    negocios: 'Mis negocios', exportar: 'Exportar mis datos', facturas: 'Datos para mis facturas', descargar: 'Descargar la app', seguridad: 'Seguridad', ayuda: 'Ayuda' };
  var KEY = 'vp-cuenta-negocio';

  function start(d) {
    me = d;
    var saved = null; try { saved = Number(localStorage.getItem(KEY)); } catch (e) { saved = null; }
    // El negocio guardado, solo si sigue siendo de esta cuenta.
    biz = (me.businesses.filter(function (b) { return b.id === saved; })[0] || me.businesses[0]) || null;
    $('entrar').hidden = true; $('app').hidden = false;
    $('salir').textContent = me.name + ' · Salir'; $('correo').textContent = me.email;
    brand();
    if (history.replaceState && location.search) history.replaceState(null, '', '/cuenta' + location.hash);
    show();
  }
  function brand() {
    $('bn').textContent = biz ? biz.name : '';
    $('logo').innerHTML = biz && biz.logo ? '<img alt="" src="/cuenta/api/negocio/' + biz.id + '/logo">' : esc(biz ? biz.initials : '');
    $('n-pagos').hidden = true;
  }
  function pick(id) {
    biz = me.businesses.filter(function (b) { return b.id === id; })[0] || biz;
    try { localStorage.setItem(KEY, String(biz.id)); } catch (e) { /* sin guardar */ }
    sum = null; brand(); location.hash = '#resumen'; show();
  }
  function section() { var s = location.hash.replace('#', ''); return TITLES[s] ? s : 'resumen'; }
  function menu(open) { $('app').classList.toggle('abierto', open); $('dim').hidden = !open; }
  $('burger').addEventListener('click', function () { menu(true); });
  $('dim').addEventListener('click', function () { menu(false); });
  $('marca').addEventListener('click', function () { location.hash = '#negocios'; });
  $('salir').addEventListener('click', function () { api('POST', '/salir', {}).catch(function () {}).then(function () { login(); }); });
  window.addEventListener('hashchange', function () { if (me) show(); });

  var V = $('vista');
  function show() {
    var s = section();
    menu(false);
    document.querySelectorAll('.mi[data-s]').forEach(function (a) { a.classList.toggle('on', a.getAttribute('data-s') === s); });
    $('titulo').textContent = TITLES[s];
    document.title = TITLES[s] + ' · Mi cuenta · Vitrina POS';
    V.innerHTML = '<p class="mut">Cargando…</p>';
    var f = VIEWS[s];
    Promise.resolve().then(f).catch(function (e) { if (e && e.message) V.innerHTML = '<div class="err">' + esc(e.message) + '</div>'; });
    window.scrollTo(0, 0);
  }
  function nb() { return '/negocio/' + biz.id; }

  /** Los avisos de arriba: equipos al límite, plan por vencer o vencido, suspendido y pagos por aprobar. */
  function alerts(r) {
    var out = [], day7 = 7 * 86400000;
    if (r.state === 'SUSPENDED') out.push(['r', r.suspendedReason === 'pago'
      ? '⛔ Tu negocio está <b>suspendido por falta de pago</b>. Paga en <a href="#plan">Plan y pagar</a> y se reactiva solo.'
      : '⛔ Tu negocio está <b>suspendido</b>. Escríbenos en <a href="#ayuda">Ayuda</a> para saber cómo reactivarlo.']);
    else if (r.state === 'READ_ONLY' || r.state === 'GRACE') out.push(['r', '⚠️ Tu plan <b>venció' + (r.until ? ' el ' + day(r.until, true) : '') + '</b>' +
      (r.state === 'GRACE' ? ': te quedan unos días para seguir vendiendo.' : ': puedes consultar, pero no vender.') + ' Págalo en <a href="#plan">Plan y pagar</a>.']);
    else if (r.until && r.until - Date.now() < day7) out.push(['', '⏰ ' + (r.trial ? 'Tu prueba gratis' : 'Tu plan') + ' vence el <b>' + day(r.until, true) + '</b>. Págalo en <a href="#plan">Plan y pagar</a>.']);
    if (r.maxDevices > 0 && r.devices.length >= r.maxDevices) out.push(['', '⚠️ Tu plan permite <b>' + plural(r.maxDevices, 'equipo', 'equipos') + '</b> y ya ' +
      (r.maxDevices === 1 ? 'lo estás usando' : 'los estás usando') + '. Para entrar en otro, quita uno en <a href="#equipos">Equipos</a> o <a href="#cambiar">cambia de plan</a>.']);
    if (r.pending > 0) out.push(['g', '🧾 Tienes ' + (r.pending === 1 ? 'un pago' : r.pending + ' pagos') + ' <b>por aprobar</b>. Te avisamos por correo cuando lo aprobemos.']);
    return out.map(function (a) { return '<div class="al ' + a[0] + '">' + a[1] + '</div>'; }).join('');
  }

  function deviceRow(d, small) {
    var info = [d.platform, d.version].filter(Boolean).join(' · ');
    return '<div class="dv"><span><b>' + esc(d.name) + '</b>' + (small ? ' · ' + esc(info) : '<small>' + esc(info + (info ? ' · ' : '') + ago(d.lastUse || d.created)) + (d.personal ? ' · celular personal de un empleado' : '') + '</small>') +
      '</span><button class="q" type="button" data-quitar="' + esc(d.id) + '">Quitar</button></div>';
  }

  /** "Quitar" un equipo (en Resumen y en Equipos): lo mismo que "Cerrar sesión de la cuenta" en ese equipo. */
  function bindDevices(list, after) {
    V.querySelectorAll('[data-quitar]').forEach(function (b) {
      b.addEventListener('click', function () {
        var d = list.filter(function (x) { return x.id === b.getAttribute('data-quitar'); })[0]; if (!d) return;
        var recent = d.lastUse && Date.now() - d.lastUse < 15 * 60000;
        ask('¿Quitar ' + d.name + '?', 'Deja de entrar y libera su lugar en tu plan. Sus ventas ya están en la nube.' +
          (recent ? '<div class="al mt">Se usó <b>' + ago(d.lastUse) + '</b>: si alguien está vendiendo ahí ahora, se le cierra. Si tiene ventas hechas sin internet que todavía no subieron, espera a que ese equipo tenga internet.</div>' : '') +
          '<p>Para volver a usarlo, se entra otra vez con el correo y la contraseña.</p>', 'Quitar', true).then(function (yes) {
          if (!yes) return;
          hold(b, 'Quitando…', function () {
            return api('POST', nb() + '/equipos/quitar', { id: d.id }).then(function () { toast(d.name + ' ya no entra'); sum = null; after(); }).catch(function (e) { fail(e); });
          });
        });
      });
    });
  }

  var VIEWS = {
    resumen: function () {
      return api('GET', nb() + '/resumen').then(function (r) {
        sum = r;
        $('n-pagos').textContent = r.pending; $('n-pagos').hidden = !r.pending;
        var enters = r.users.filter(function (u) { return u.entersApp; });
        var lp = r.lastPayment;
        var stateText = r.state === 'SUSPENDED' ? 'Suspendido' : r.state === 'READ_ONLY' || r.state === 'GRACE' ? 'Vencido' + (r.until ? ' desde el ' + day(r.until, true) : '')
          : (r.trial ? 'Prueba gratis hasta el ' : 'Pagado hasta el ') + day(r.until, true);
        V.innerHTML = alerts(r) + '<div class="grid">' +
          '<div class="card"><div class="k">Tu plan</div><div class="v">' + esc(r.planName || 'Sin plan') + '</div><div class="mut">' + esc(stateText) + (r.monthly ? ' · ' + money(r.monthly) + '/mes' : '') + '</div>' +
          '<div class="row mt"><a class="bt" href="#plan">Pagar / renovar</a><a class="ob" href="#cambiar">Cambiar de plan</a></div></div>' +
          '<div class="card"><div class="k">Equipos · ' + r.devices.length + ' de ' + (r.maxDevices || '∞') + '</div>' +
          (r.devices.length ? r.devices.map(function (d) { return deviceRow(d, true); }).join('') : '<div class="dv"><span class="mut">Ningún equipo entra todavía.</span></div>') +
          '<div class="k mt">Usuarios · ' + enters.length + ' de ' + (r.maxUsers || '∞') + '</div>' +
          r.users.slice(0, 5).map(function (u) { return '<div class="dv"><span>' + esc(u.name) + ' · ' + esc(u.role) + '</span><span class="chip ' + (u.entersApp ? 'g' : '') + '">' + (u.entersApp ? 'Entra' : 'No entra') + '</span></div>'; }).join('') +
          (r.users.length > 5 ? '<div class="dv"><a href="#usuarios">Ver los ' + r.users.length + ' usuarios</a></div>' : '') + '</div>' +
          '<div class="card"><div class="k">Último pago</div>' + (lp ? '<div class="dv first"><span>' + esc(day(lp.resolvedAt || lp.at) + ' · ' + months(lp.months) + ' · ' + method(lp.method)) + '</span><b>' + money(lp.amount) + '</b></div>' +
            '<div class="mut"><a href="/cuenta/recibo/' + biz.id + '/' + lp.id + '" target="_blank" rel="noopener">Recibo listo para descargar.</a></div>' : '<div class="mut mt">Todavía no hay pagos.</div>') + '</div>' +
          '<div class="card"><div class="k">La app</div><div class="mut" style="margin:6px 0 10px">' + (r.latest ? 'Versión más nueva: ' + esc(r.latest) + '. ' : '') + 'Tus equipos se actualizan solos.</div>' +
          '<div class="row"><a class="ob" href="/sitio/descargar/android">Android</a><a class="ob" href="/sitio/descargar/windows">Windows</a><a class="ob" href="#descargar">Mac</a></div></div>' +
          '</div>';
        bindDevices(r.devices, show);
      });
    },

    plan: function () {
      return api('GET', nb() + '/cobro').then(function (v) {
        var sel = { months: (v.options[0] || {}).months || 1, method: v.methods[0] || '' };
        var methodName = { tarjeta: 'Tarjeta', paypal: 'PayPal', transferencia: 'Transferencia' };
        var susp = v.state === 'SUSPENDED' && v.entitlements && v.entitlements.suspendedReason !== 'pago';
        function draw() {
          var opt = v.options.filter(function (o) { return o.months === sel.months; })[0] || v.options[0];
          var a = v.autoRenew;
          V.innerHTML = '<div class="card"><div class="k">Tu plan</div><div class="v">' + esc(v.planName || 'Sin plan') + '</div><div class="mut">' +
            (v.state === 'SUSPENDED' ? 'Suspendido' : v.state === 'READ_ONLY' || v.state === 'GRACE' ? 'Vencido' : v.state === 'TRIAL' ? 'Prueba gratis' : 'Al día') +
            (v.until ? (v.state === 'READ_ONLY' || v.state === 'GRACE' ? ' desde el ' : ' hasta el ') + day(v.until, true) : '') + (v.monthly ? ' · ' + money(v.monthly) + '/mes' : '') + '</div>' +
            (v.extras && v.extras.length ? '<div class="mut">Incluye: ' + v.extras.map(function (x) { return esc(x.first) + ' (' + money(x.second) + '/mes)'; }).join(', ') + '</div>' : '') + '</div>' +
            (susp ? '<div class="al r">Tu negocio está suspendido por Vitrina POS: no se puede pagar desde aquí para reactivarlo. Escríbenos en <a href="#ayuda">Ayuda</a>.</div>' :
            !v.options.length || !v.methods.length ? '<div class="al">Ahora mismo no se puede pagar desde aquí. Escríbenos en <a href="#ayuda">Ayuda</a>.</div>' :
            '<div class="card"><div class="k">¿Por cuánto tiempo?</div><div class="opts">' + v.options.map(function (o) {
              return '<button type="button" class="opt' + (o.months === sel.months ? ' on' : '') + '" data-m="' + o.months + '"><b>' + months(o.months) + '</b><small>' + money(o.amount) +
                (o.saving ? ' · ahorras ' + money(o.saving) : '') + '</small></button>';
            }).join('') + '</div>' +
            '<div class="k mt">¿Cómo pagas?</div><div class="opts">' + v.methods.map(function (m) {
              return '<button type="button" class="opt' + (m === sel.method ? ' on' : '') + '" data-p="' + m + '"><b>' + methodName[m] + '</b><small>' +
                (m === 'tarjeta' ? 'Crédito o débito' : m === 'paypal' ? (opt && opt.usd ? usd(opt.usd) : 'En dólares') : 'Subes la foto del comprobante') + '</small></button>';
            }).join('') + '</div>' +
            (sel.method === 'transferencia' ? '<div class="mut mt" style="white-space:pre-line">' + esc(v.accounts) + '</div>' +
              '<label class="fl"><span>Número de referencia (si lo tiene)</span><input id="ref" maxlength="60"></label>' +
              '<label class="fl"><span>Foto del comprobante</span><input id="foto" type="file" accept="image/*"></label>' : '') +
            '<div class="dv mt"><span>Total' + (opt ? ' · queda pagado hasta el ' + day(opt.until, true) : '') + '</span><b>' + (opt ? money(opt.amount) : '') + '</b></div>' +
            '<div class="err" id="e-pago" hidden></div>' +
            '<button class="bt mt" type="button" id="pagar" style="width:100%">' + (sel.method === 'transferencia' ? 'Enviar el comprobante' : 'Pagar ' + (opt ? money(opt.amount) : '')) + '</button>' +
            '<div class="mut mt">' + (sel.method === 'transferencia' ? 'Tu plan se extiende cuando aprobemos el comprobante (te avisamos por correo).' : 'Pagas en la página segura del banco' + (sel.method === 'paypal' ? ' o de PayPal' : '') + '. Tu plan se extiende al momento.') + '</div></div>') +
            '<div class="card"><div class="k">Renovación automática</div>' + (a ? '<div class="dv first"><span>' + esc(a.brand + ' ••' + a.last4) + (a.expires ? '<small>Vence ' + esc(a.expires) + (a.expired ? ' · vencida' : '') + '</small>' : '') + '</span>' +
              '<label class="sw"><input type="checkbox" id="auto"' + (a.on ? ' checked' : '') + '> Renovar sola</label></div>' +
              (a.on && a.nextAt ? '<div class="mut">Próximo cobro: ' + day(a.nextAt, true) + (a.nextAmount ? ' · ' + money(a.nextAmount) : '') + '</div>' : '') +
              (a.failed ? '<div class="al r mt">' + esc(a.failed) + '</div>' : '') +
              '<div class="row mt">' + (v.cardChange === 'sin-cobro' ? '<button class="ob" type="button" id="cambiar-tarjeta">Cambiar tarjeta</button>' : '') + '<button class="ob" type="button" id="quitar-tarjeta">Quitar la tarjeta</button></div>'
              : '<div class="mut mt">' + (v.autoAvailable ? 'Al pagar con tarjeta o PayPal puedes marcar <b>Guardar la tarjeta y renovar sola</b>: así no se te olvida.' : 'Por ahora no está disponible.') + '</div>') + '</div>';
          V.querySelectorAll('[data-m]').forEach(function (b) { b.onclick = function () { sel.months = Number(b.getAttribute('data-m')); draw(); }; });
          V.querySelectorAll('[data-p]').forEach(function (b) { b.onclick = function () { sel.method = b.getAttribute('data-p'); draw(); }; });
          var pb = $('pagar');
          if (pb) pb.onclick = function () {
            var box = $('e-pago'); box.hidden = true;
            if (sel.method !== 'transferencia') return hold(pb, 'Abriendo el pago…', function () {
              return api('POST', nb() + '/pagar', { months: sel.months, method: sel.method }).then(function (d) { location.href = d.url; }).catch(function (e) { fail(e, box); });
            });
            var f = $('foto').files[0];
            if (!f) { box.textContent = 'Sube la foto del comprobante'; box.hidden = false; return; }
            hold(pb, 'Enviando…', function () {
              return photo(f).then(function (b64) {
                return api('POST', nb() + '/transferencia', { months: sel.months, reference: $('ref').value.trim(), image: b64 });
              }).then(function () { toast('Recibimos tu comprobante: te avisamos cuando lo aprobemos'); location.hash = '#pagos'; }).catch(function (e) { fail(e, box); });
            });
          };
          var au = $('auto');
          if (au) au.onchange = function () {
            hold(null, '', function () { return api('POST', nb() + '/auto', { on: au.checked }).then(function (nv) { v = nv; draw(); toast(au.checked ? 'Renovación automática encendida' : 'Renovación automática apagada'); }).catch(function (e) { au.checked = !au.checked; fail(e); }); });
          };
          var qt = $('quitar-tarjeta');
          if (qt) qt.onclick = function () {
            ask('¿Quitar la tarjeta guardada?', 'Tu plan ya no se renueva solo. Puedes guardar otra al pagar.', 'Quitar', true).then(function (y) {
              if (y) hold(qt, 'Quitando…', function () { return api('POST', nb() + '/tarjeta/quitar', {}).then(function (nv) { v = nv; draw(); toast('Tarjeta quitada'); }).catch(function (e) { fail(e); }); });
            });
          };
          var ct = $('cambiar-tarjeta');
          if (ct) ct.onclick = function () { hold(ct, 'Abriendo…', function () { return api('POST', nb() + '/tarjeta', {}).then(function (d) { location.href = d.url; }).catch(function (e) { fail(e); }); }); };
        }
        draw();
      });
    },

    // Cambiar de plan (frame D, como en la app): los planes de su tipo, el período, el detalle con el descuento y el pago.
    // La lógica es la de la app (PlanChange.kt): subir empieza hoy con lo que le quedaba descontado; bajar se programa
    // para el día que termina lo pagado, sin pagar nada hoy; en la prueba gratis cambia ya.
    cambiar: function () {
      return api('GET', nb() + '/cambio').then(function (v) {
        var methodName = { tarjeta: 'Tarjeta', paypal: 'PayPal', transferencia: 'Transferencia' };
        var mine = v.plans.filter(function (p) { return p.current; })[0];
        var up = v.plans.filter(function (p) { return !p.current && (!mine || p.monthly > mine.monthly); });
        var sel = { plan: ((up.filter(function (p) { return p.recommended; })[0] || up[0] || mine || v.plans[0] || {}).id), months: 1, method: v.methods[0] || '' };
        function quote() { return v.quotes.filter(function (q) { return q.plan === sel.plan && q.months === sel.months; })[0]; }
        function draw() {
          var q = quote();
          var pays = q && q.kind === 'subir' && q.toPay > 0;
          // Encabezado como una página de precios (maqueta aprobada): el tipo, el título y su plan de ahora (vencido, en prueba o pagado).
          var KIND = { PHARMACY: ['💊', 'Planes para farmacias'], CARWASH: ['🚗', 'Planes para lavaderos'], SPA: ['💆', 'Planes para centros de masajes'] };
          var kd = KIND[biz && biz.type] || ['🏪', 'Planes para tu negocio'];
          var short = VitrinaPrecios.shortName;
          var now = Date.now(), expired = v.until && v.until < now;
          var html = '<div class="vp-head"><span class="vp-eye">' + kd[0] + ' ' + kd[1] + '</span><h1>El plan justo para tu negocio</h1><p>Tienes <b>' + esc(short(v.planName || 'sin plan')) + '</b>' +
            (v.until ? (v.state === 'TRIAL' ? ', en prueba gratis hasta el ' : expired ? ', que venció el ' : ', pagado hasta el ') + day(v.until, true) : '') +
            '. Al subir se te descuenta lo que te quede pagado; al bajar, el nuevo empieza cuando termine.</p></div>';
          if (v.scheduledPlan) html += '<div class="al g">🔁 Cambia a <b>' + esc(short(v.scheduledPlanName)) + '</b> el ' + day(v.scheduledFrom, true) + '. <a href="#" id="cancelar-cambio">Cancelar</a></div>';
          if (v.blocked) { V.innerHTML = html + '<div class="al r">' + esc(v.blocked) + ' <a href="#ayuda">Ayuda</a></div>'; return bindCancel(); }
          html += '<div id="vp-planes"></div>';
          var periods = [1, 3, 12].filter(function (m) { return v.quotes.some(function (k) { return k.plan === sel.plan && k.months === m; }); });
          var sp = v.plans.filter(function (x) { return x.id === sel.plan; })[0];
          html += '<div class="card mt" id="detalle-cambio"><div class="vp-dh">' + (sp ? (sp.current ? 'Tu plan: ' : 'Cambiar a ') + '<b>' + esc(short(sp.name)) + '</b>' : '') + '</div><div class="k">Por cuánto tiempo</div><div class="opts">' + periods.map(function (m) {
            return '<button type="button" class="opt' + (m === sel.months ? ' on' : '') + '" data-m="' + m + '"><b>' + (m === 12 ? '1 año · 2 gratis' : months(m)) + '</b></button>';
          }).join('') + '</div>';
          if (!q) html += '<div class="al mt">Ese plan no está disponible para tu negocio. Escríbenos en <a href="#ayuda">Ayuda</a>.</div>';
          else if (q.kind === 'mismo') html += '<div class="mut mt">Es tu plan de ahora: para pagarlo o renovarlo ve a <a href="#plan">Plan y pagar</a>.</div>';
          else {
            html += '<div class="dv mt"><span>' + esc(q.planName) + ' · ' + months(q.months) + '</span><b>' + money(q.price) + '</b></div>';
            if (q.credit > 0) html += '<div class="dv"><span>Lo que te quedaba del ' + esc(q.fromPlanName) + ' (' + plural(q.creditDays, 'día', 'días') + ')</span><b style="color:#0E7C66">−' + money(q.credit) + '</b></div>';
            if (q.kind === 'bajar') html += '<div class="dv"><span><b>Empieza el ' + day(q.from, true) + ', sin pagar nada hoy</b></span><b>' + money(0) + '</b></div>';
            else if (q.kind === 'prueba') html += '<div class="dv"><span><b>En la prueba gratis cambia ya, sin pagar</b></span><b>' + money(0) + '</b></div>';
            else html += '<div class="dv"><span><b>A pagar</b>' + (q.until ? ' · queda pagado hasta el ' + day(q.until, true) : '') + (q.extraDays ? ' (con ' + plural(q.extraDays, 'día', 'días') + ' de más)' : '') + '</span><b>' + money(q.toPay) + '</b></div>';
            (q.warnings || []).forEach(function (w) { html += '<div class="al mt">⚠️ ' + esc(w) + '</div>'; });
            if (pays) {
              if (!v.methods.length) html += '<div class="al mt">Ahora mismo no se puede pagar desde aquí. Escríbenos en <a href="#ayuda">Ayuda</a>.</div>';
              else {
                html += '<div class="k mt">¿Cómo pagas?</div><div class="opts">' + v.methods.map(function (m) {
                  return '<button type="button" class="opt' + (m === sel.method ? ' on' : '') + '" data-p="' + m + '"><b>' + methodName[m] + '</b><small>' +
                    (m === 'tarjeta' ? 'Crédito o débito' : m === 'paypal' ? (q.usd ? usd(q.usd) : 'En dólares') : 'Subes la foto del comprobante') + '</small></button>';
                }).join('') + '</div>';
                if (sel.method === 'transferencia') html += '<div class="mut mt" style="white-space:pre-line">' + esc(v.accounts) + '</div>' +
                  '<label class="fl"><span>Número de referencia (si lo tiene)</span><input id="ref" maxlength="60"></label>' +
                  '<label class="fl"><span>Foto del comprobante</span><input id="foto" type="file" accept="image/*"></label>';
              }
            }
            if (!pays || v.methods.length) html += '<div class="err" id="e-cambio" hidden></div><button class="bt mt" type="button" id="cambiar-plan" style="width:100%">' +
              (q.kind === 'bajar' ? 'Programar el cambio' : !pays ? 'Cambiar ahora' : sel.method === 'transferencia' ? 'Enviar el comprobante y cambiar' : 'Pagar y cambiar') + '</button>' +
              (pays ? '<div class="mut mt">Tarjeta o PayPal: cambia al momento. Transferencia: cuando aprobemos el comprobante.</div>' : '');
          }
          V.innerHTML = html + '</div>' +
            '<h3 class="vp-h">Preguntas frecuentes</h3><div class="vp-faq">' +
            [['¿Qué pasa con lo que ya pagué si subo de plan?', 'Se te descuenta: pagas solo la diferencia por los días que te quedan.'],
              ['¿Y si bajo de plan?', 'Sigues con tu plan hasta que termine lo pagado; ese día empieza el nuevo.'],
              ['¿Pierdo mis datos si cambio?', 'No. Tus ventas, productos y clientes se quedan igual en cualquier plan.'],
              ['¿Cómo pago?', 'Con tarjeta o PayPal (al momento) o por transferencia subiendo el comprobante.']].map(function (f) {
              return '<div class="vp-fq"><b>' + f[0] + '</b><span>' + f[1] + '</span></div>';
            }).join('') + '</div>';
          var mine2 = v.plans.filter(function (p) { return p.current; })[0];
          VitrinaPrecios.render($('vp-planes'), {
            plans: v.plans.map(function (p) { return { id: p.id, name: p.name, description: p.description, monthly: p.monthly, yearly: p.yearly, maxDevices: p.maxDevices,
              maxUsers: p.maxUsers, maxBranches: p.maxBranches, modules: p.modules || [], recommended: p.recommended, mine: p.current }; }),
            period: sel.months === 12 ? 'a' : 'm', kind: (biz && KIND[biz.type]) ? biz.type : 'GENERAL', short: true,
            onPeriod: function (pv) { sel.months = pv === 'a' ? 12 : 1; if (!quote()) sel.months = 1; draw(); },
            cta: function (p) {
              var on = p.id === sel.plan;
              var text = p.mine ? 'Renovar ' + short(p.name) : !mine2 || p.monthly > mine2.monthly ? 'Subir a ' + short(p.name) : 'Bajar a ' + short(p.name);
              return { text: on && !p.mine ? '✓ ' + text : text, cls: p.mine ? 'y' : on ? 'g' : 'o', attrs: 'href="#" data-plan="' + esc(p.id) + '"' };
            } });
          V.querySelectorAll('[data-plan]').forEach(function (b) {
            b.onclick = function (ev) {
              ev.preventDefault();
              var id = b.getAttribute('data-plan'), pl = v.plans.filter(function (p) { return p.id === id; })[0];
              // "Renovar" el plan de ahora es pagarlo: eso está en Plan y pagar.
              if (pl && pl.current) { location.hash = '#plan'; return; }
              sel.plan = id; if (!quote()) sel.months = 1; draw();
              var d = $('detalle-cambio'); if (d) d.scrollIntoView({ behavior: 'smooth', block: 'start' });
            };
          });
          V.querySelectorAll('[data-m]').forEach(function (b) { b.onclick = function () { sel.months = Number(b.getAttribute('data-m')); draw(); }; });
          V.querySelectorAll('[data-p]').forEach(function (b) { b.onclick = function () { sel.method = b.getAttribute('data-p'); draw(); }; });
          var go = $('cambiar-plan');
          if (go) go.onclick = function () {
            var box = $('e-cambio'); box.hidden = true;
            var body = { plan: sel.plan, months: sel.months, method: pays ? sel.method : '' };
            function done(r) {
              if (r.url) { location.href = r.url; return; }
              toast(r.message || 'Listo');
              location.hash = r.payment ? '#pagos' : '#resumen';
            }
            if (pays && sel.method === 'transferencia') {
              var f = $('foto').files[0];
              if (!f) { box.textContent = 'Sube la foto del comprobante'; box.hidden = false; return; }
              return hold(go, 'Enviando…', function () {
                return photo(f).then(function (b64) { body.reference = $('ref').value.trim(); body.image = b64; return api('POST', nb() + '/cambio', body); }).then(done).catch(function (e) { fail(e, box); });
              });
            }
            var msg = q.kind === 'bajar' ? 'El ' + day(q.from, true) + ' cambias al plan ' + esc(q.planName) + ', sin pagar nada hoy. Lo puedes cancelar antes de esa fecha.'
              : !pays ? 'Cambias al plan ' + esc(q.planName) + ' desde hoy, sin pagar nada.' : null;
            (msg ? ask('¿Cambiar al plan ' + esc(q.planName) + '?', msg, 'Sí, cambiar') : Promise.resolve(true)).then(function (y) {
              if (y) hold(go, pays ? 'Abriendo el pago…' : 'Cambiando…', function () { return api('POST', nb() + '/cambio', body).then(done).catch(function (e) { fail(e, box); }); });
            });
          };
          bindCancel();
        }
        function bindCancel() {
          var c = $('cancelar-cambio');
          if (c) c.onclick = function (ev) {
            ev.preventDefault();
            ask('¿Cancelar el cambio programado?', 'Sigues con el plan ' + esc(v.planName) + '.', 'Cancelar el cambio', true).then(function (y) {
              if (y) hold(null, '', function () { return api('POST', nb() + '/cambio/cancelar', {}).then(function (nv) { v = nv; draw(); toast('Cambio cancelado'); }).catch(function (e) { fail(e); }); });
            });
          };
        }
        draw();
      });
    },

    pagos: function () {
      return api('GET', nb() + '/pagos').then(function (d) {
        var pend = d.payments.filter(function (p) { return p.state === 'pendiente'; }).length;
        $('n-pagos').textContent = pend; $('n-pagos').hidden = !pend;
        V.innerHTML = '<div class="card">' + (d.payments.length ? '<table class="tbl"><tr><th>Fecha</th><th>Forma de pago</th><th class="r">Monto</th></tr>' + d.payments.map(function (p) {
          var st = p.state === 'aprobado' ? '<a href="/cuenta/recibo/' + biz.id + '/' + p.id + '" target="_blank" rel="noopener"><b>Recibo</b></a>'
            : p.state === 'pendiente' ? '<span class="chip y">Por aprobar</span>' : '<span class="chip r">Rechazado</span>';
          return '<tr><td>' + esc(day(p.resolvedAt || p.at)) + ' · ' + months(p.months) + (p.until && p.state === 'aprobado' ? '<div class="mut">hasta el ' + day(p.until, true) + '</div>' : '') + '</td>' +
            '<td>' + esc(method(p.method)) + (p.card ? '<div class="mut">' + esc(p.card) + '</div>' : '') + (p.state === 'rechazado' && p.note ? '<div class="mut">' + esc(p.note) + '</div>' : '') + '</td>' +
            '<td class="r"><b>' + money(p.amount) + '</b><div>' + st + '</div></td></tr>';
        }).join('') + '</table>' : '<div class="mut">Todavía no hay pagos del plan.</div>') + '</div>' +
          '<div class="mut">Cada pago aprobado tiene su recibo para imprimir o guardar en PDF, con los <a href="#facturas">datos para tus facturas</a>.</div>';
      });
    },

    equipos: function () {
      return Promise.all([api('GET', nb() + '/equipos'), sum ? Promise.resolve(sum) : api('GET', nb() + '/resumen')]).then(function (x) {
        var list = x[0], r = x[1]; sum = r;
        V.innerHTML = '<div class="card"><div class="k">Equipos que entran · ' + list.length + ' de ' + (r.maxDevices || '∞') + '</div>' +
          (list.length ? list.map(function (d) { return deviceRow(d, false); }).join('') : '<div class="mut mt">Ningún equipo entra todavía.</div>') + '</div>' +
          '<div class="mut">Quita uno que ya no uses (o que se perdió) para entrar en otro. Quitar un equipo es lo mismo que tocar <b>Cerrar sesión de la cuenta</b> en ese equipo.</div>';
        bindDevices(list, function () { sum = null; show(); });
      });
    },

    usuarios: function () {
      return api('GET', nb() + '/usuarios').then(function (list) {
        V.innerHTML = '<div class="card"><table class="tbl"><tr><th>Nombre</th><th>Entra al programa</th><th class="r"></th></tr>' + list.map(function (u) {
          return '<tr><td><b>' + esc(u.name) + '</b><div class="mut">' + esc(u.role) + (u.email ? ' · ' + esc(u.email) : '') + '</div></td>' +
            '<td><span class="chip ' + (u.entersApp ? 'g' : '') + '">' + (u.entersApp ? 'Entra' : 'No entra') + '</span></td>' +
            '<td class="r">' + (u.canRemove ? '<button class="q" type="button" data-u="' + u.id + '">Quitar el acceso</button>' : '<span class="mut">' + esc(u.why) + '</span>') + '</td></tr>';
        }).join('') + '</table></div>' +
          '<div class="mut">¿Alguien ya no trabaja contigo o perdió su celular? <b>Quitar el acceso</b> hace que no entre en ningún equipo, ni con su PIN ni con su correo. Sus ventas y su historial se quedan. Para darle acceso otra vez, actívalo en la app, en Usuarios.</div>';
        V.querySelectorAll('[data-u]').forEach(function (b) {
          b.addEventListener('click', function () {
            var u = list.filter(function (x) { return String(x.id) === b.getAttribute('data-u'); })[0]; if (!u) return;
            ask('¿Quitarle el acceso a ' + u.name + '?', 'Ya no entra en ningún equipo (ni con su PIN ni con su correo) y sus celulares personales dejan de entrar. Sus ventas y su historial se quedan.', 'Quitar el acceso', true).then(function (y) {
              if (y) hold(b, 'Quitando…', function () {
                return api('POST', nb() + '/usuarios/quitar', { id: u.id }).then(function () { toast(u.name + ' ya no tiene acceso'); sum = null; show(); }).catch(function (e) { fail(e); });
              });
            });
          });
        });
      });
    },

    negocios: function () {
      var many = me.businesses.length > 1;
      V.innerHTML = me.businesses.map(function (b) {
        return '<div class="card biz"><span class="lo">' + (b.logo ? '<img alt="" src="/cuenta/api/negocio/' + b.id + '/logo">' : esc(b.initials)) + '</span><div style="flex:1"><b>' + esc(b.name) + '</b><div class="mut">' +
          esc(['Plan ' + (b.plan || '—'), { TRIAL: 'Prueba gratis', ACTIVE: 'Al día', GRACE: 'Vencido', READ_ONLY: 'Vencido', SUSPENDED: 'Suspendido' }[b.state] || ''].filter(Boolean).join(' · ')) + '</div></div>' +
          (b.id === biz.id ? '<span class="chip g">Abierto</span>' : '<button class="ob" type="button" data-b="' + b.id + '">Abrir</button>') + '</div>';
      }).join('') +
        '<div class="card"><div class="k">Crear otro negocio</div><div class="mut mt">' + (many
          ? 'Se crea en la app: entra con tu correo y, cuando te pregunte <b>¿Con qué negocio vas a trabajar?</b>, toca <b>Crear otro negocio con esta cuenta</b>. Tiene su propia prueba gratis.'
          : 'Con tu misma cuenta puedes tener otro negocio, con su propia prueba gratis. Escríbenos en <a href="#ayuda">Ayuda</a> y te lo preparamos; después entras en la app con tu correo y eliges con cuál trabajar.') + '</div></div>';
      V.querySelectorAll('[data-b]').forEach(function (b) { b.addEventListener('click', function () { pick(Number(b.getAttribute('data-b'))); }); });
    },

    exportar: function () {
      V.innerHTML = '<div class="card"><div class="v">Tus datos en Excel</div><div class="mut mt">Un archivo con tres hojas: <b>Productos</b> (código, precio, costo y existencia), <b>Clientes</b> y <b>Ventas</b> de ' + esc(biz.name) + '. ' +
        'Si tienes muchas ventas, puede tardar un poco en bajar.</div><div class="row mt"><a class="bt g" id="exp" href="/cuenta/exportar/' + biz.id + '" download>📦 Descargar el Excel</a></div></div>' +
        '<div class="mut">Tus datos son tuyos: si algún día cancelas, los puedes exportar durante 30 días.</div>';
      $('exp').addEventListener('click', function () { toast('Preparando tu Excel… se descarga en un momento'); });
    },

    facturas: function () {
      return api('GET', nb() + '/facturacion').then(function (f) {
        V.innerHTML = '<div class="card"><div class="mut">Salen en los recibos de Vitrina POS de <b>' + esc(biz.name) + '</b>. Si los dejas vacíos, el recibo sale con el nombre del negocio.</div>' +
          '<form id="f-fac" novalidate><label class="fl"><span>Nombre o razón social</span><input name="name" maxlength="120" value="' + esc(f.name) + '"></label>' +
          '<label class="fl"><span>RNC o cédula</span><input name="rnc" inputmode="numeric" maxlength="13" value="' + esc(f.rnc) + '" placeholder="9 números (RNC) u 11 (cédula)"></label>' +
          '<div class="err" id="e-fac" hidden></div><div class="ok" id="o-fac" hidden></div><button class="bt g mt" type="submit">Guardar</button></form></div>';
        var form = $('f-fac');
        form.addEventListener('submit', function (ev) {
          ev.preventDefault(); $('e-fac').hidden = true; $('o-fac').hidden = true;
          hold(form.querySelector('button'), 'Guardando…', function () {
            return api('POST', nb() + '/facturacion', { name: form.elements.name.value, rnc: form.elements.rnc.value }).then(function (d) {
              form.elements.name.value = d.name; form.elements.rnc.value = d.rnc;
              var o = $('o-fac'); o.textContent = d.note ? 'Guardado. ' + d.note + '.' : 'Guardado'; o.hidden = false;
            }).catch(function (e) { fail(e, $('e-fac')); });
          });
        });
      });
    },

    descargar: function () {
      function dl(k, t, s) { return '<a class="card biz" style="text-decoration:none;color:inherit" href="/sitio/descargar/' + k + '"><span class="lo">⬇️</span><div><b>' + t + '</b><div class="mut">' + s + '</div></div></a>'; }
      V.innerHTML = '<div class="mut" style="margin-bottom:10px">' + (me.latest ? 'Versión más nueva: <b>' + esc(me.latest) + '</b>. ' : '') + 'Instálala y entra con tu correo y tu contraseña. Después se actualiza sola.</div>' +
        dl('android', 'Android', 'Celulares y tabletas') + dl('windows', 'Windows', 'Computadoras con Windows 10 u 11') +
        dl('mac-apple', 'Mac (Apple)', 'Mac con chip M1, M2, M3 o más nuevo') + dl('mac-intel', 'Mac (Intel)', 'Mac más viejas, con Intel') +
        dl('pedidos', 'Vitrina Pedidos', 'La app para que tus clientes te pidan (Android)');
    },

    seguridad: function () {
      V.innerHTML = '<div class="card"><div class="v">Cambiar la contraseña</div><div class="mut">La misma con la que entras en la app en un equipo nuevo. Los equipos que ya entran siguen igual.</div>' +
        '<form id="f-clave" novalidate><label class="fl"><span>Contraseña actual</span><input name="current" type="password" autocomplete="current-password" maxlength="128"></label>' +
        '<label class="fl"><span>Contraseña nueva (8 o más, letras y números)</span><input name="password" type="password" autocomplete="new-password" maxlength="128"></label>' +
        '<label class="fl"><span>Repite la nueva</span><input name="password2" type="password" autocomplete="new-password" maxlength="128"></label>' +
        '<div class="err" id="e-clave" hidden></div><button class="bt g mt" type="submit">Cambiar la contraseña</button></form></div>' +
        '<div class="card"><div class="v">Cerrar Mi cuenta en todos los navegadores</div><div class="mut">Si entraste en una computadora que no es tuya. Se cierra Mi cuenta en todos lados (también aquí). Tus equipos con la app no se tocan: para eso, usa <a href="#equipos">Equipos</a>.</div>' +
        '<button class="ob mt" type="button" id="todos">Cerrar en todos los navegadores</button></div>';
      var form = $('f-clave');
      form.addEventListener('submit', function (ev) {
        ev.preventDefault(); var box = $('e-clave'); box.hidden = true;
        var c = form.elements.current.value, p = form.elements.password.value;
        if (!c) { box.textContent = 'Escribe tu contraseña actual'; box.hidden = false; return; }
        if (p !== form.elements.password2.value) { box.textContent = 'Las dos contraseñas nuevas no son iguales'; box.hidden = false; return; }
        hold(form.querySelector('button'), 'Cambiando…', function () {
          return api('POST', '/contrasena', { current: c, password: p }).then(function (d) { form.reset(); toast(d.message || 'Contraseña cambiada'); }).catch(function (e) { fail(e, box); });
        });
      });
      $('todos').addEventListener('click', function () {
        ask('¿Cerrar Mi cuenta en todos los navegadores?', 'Para volver a entrar, usa tu correo y tu contraseña. Tus equipos siguen trabajando.', 'Cerrar en todos', false).then(function (y) {
          if (y) hold($('todos'), 'Cerrando…', function () { return api('POST', '/salir-todos', {}).then(function (d) { login(); toast(d.message); }).catch(function (e) { fail(e); }); });
        });
      });
    },

    ayuda: function () {
      V.innerHTML = '<a class="card biz" style="text-decoration:none;color:inherit" href="/guia" target="_blank" rel="noopener"><span class="lo">📖</span><div><b>Guía de uso</b><div class="mut">Cómo se hace cada cosa en Vitrina POS, paso a paso. <span style="white-space:nowrap">Mi cuenta: sección 1.12.</span></div></div></a>' +
        (me.support ? '<a class="card biz" style="text-decoration:none;color:inherit" href="' + esc(me.support) + '" target="_blank" rel="noopener"><span class="lo">💬</span><div><b>Escribir a Vitrina POS</b><div class="mut">Por WhatsApp: te ayudamos con tu plan, tus pagos o la app.</div></div></a>'
          : '<a class="card biz" style="text-decoration:none;color:inherit" href="/sitio#contacto"><span class="lo">💬</span><div><b>Escribir a Vitrina POS</b><div class="mut">Nuestros datos de contacto.</div></div></a>');
    },
  };

  /** La foto del comprobante: si es muy grande, se achica en el navegador (así sube rápido y no pasa de 8 MB). */
  function photo(f) {
    return new Promise(function (ok, no) {
      if (!/^image\//.test(f.type)) return no(new Error('Sube una foto (JPG o PNG) del comprobante'));
      var rd = new FileReader();
      rd.onerror = function () { no(new Error('No se pudo leer la foto')); };
      rd.onload = function () {
        var url = rd.result;
        if (f.size <= 1500000 && /jpe?g/.test(f.type)) return ok(url.split(',')[1]);
        var img = new Image();
        img.onerror = function () { if (f.size <= 8000000) ok(url.split(',')[1]); else no(new Error('La foto pesa demasiado (máximo 8 MB)')); };
        img.onload = function () {
          var k = Math.min(1, 1800 / Math.max(img.width, img.height)), c = document.createElement('canvas');
          c.width = Math.round(img.width * k); c.height = Math.round(img.height * k);
          var g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height); g.drawImage(img, 0, 0, c.width, c.height);
          ok(c.toDataURL('image/jpeg', 0.85).split(',')[1]);
        };
        img.src = url;
      };
      rd.readAsDataURL(f);
    });
  }

  // Al abrir: si la sesión sigue, directo a Mi cuenta; si no, "Entra a tu cuenta".
  fetch('/cuenta/api/yo', { credentials: 'same-origin', cache: 'no-store' }).then(function (r) {
    return r.json().catch(function () { return {}; }).then(function (d) {
      // La app abrió Mi cuenta con otro correo ("cambia de plan"): se entra con ese, no con la sesión de otra cuenta.
      var q = (new URLSearchParams(location.search).get('correo') || '').trim().toLowerCase();
      if (r.ok && q && q !== String(d.email).toLowerCase()) return api('POST', '/salir', {}).catch(function () {}).then(function () { login(); });
      if (r.ok) start(d); else login(r.status === 403 ? d.error : '');
    });
  }, function () { login('No hay conexión. Revisa tu internet e inténtalo de nuevo.'); });
})();
