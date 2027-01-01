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
  function api(method, path, body, why) {
    var opt = { method: method, credentials: 'same-origin', cache: 'no-store', headers: { 'X-Mi-Cuenta': '1' } };
    if (body !== undefined) { opt.headers['Content-Type'] = 'application/json'; opt.body = JSON.stringify(body); }
    return fetch((path.indexOf('/v1/') === 0 ? '' : '/cuenta/api') + path, opt).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (d) {
        // Lo delicado: "Confirma que eres tú" y se repite el mismo pedido (si cancela, no pasa nada).
        if (r.status === 428) return confirmMe(why).then(function (ok) { if (!ok) throw new Error(''); return api(method, path, body, why); });
        if (r.status === 401 && path.indexOf('/entrar') !== 0 && path.indexOf('/v1/') !== 0) { login(d.error || 'Tu sesión de Mi cuenta se cerró. Entra de nuevo.'); throw new Error(''); }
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
    me = null; sec = null; $('app').hidden = true; $('entrar').hidden = false; fo.hidden = true; fe.hidden = false; $('f-codigo').hidden = true;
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
      return api('POST', '/entrar', { email: email, password: pw }).then(function (d) { fe.elements.password.value = ''; if (d.step === 'codigo') codeStep(d); else start(d); }).catch(function (e) { fail(e, box); });
    });
  });
  // ---------------- El código (verificación en dos pasos) ----------------

  /** Seis casillas de un número: avanza solo, Borrar regresa, pegar llena todas. */
  function otp(box, onFull) {
    box.innerHTML = '';
    var ins = [];
    for (var i = 0; i < 6; i++) {
      var el = document.createElement('input');
      el.inputMode = 'numeric'; el.maxLength = 12; el.autocomplete = i ? 'off' : 'one-time-code'; el.setAttribute('aria-label', 'Número ' + (i + 1));
      box.appendChild(el); ins.push(el);
    }
    function fill(from, digits) {
      for (var j = 0; j < digits.length && from + j < 6; j++) ins[from + j].value = digits[j];
      var next = Math.min(from + digits.length, 5); ins[next].focus();
      if (value().length === 6 && onFull) onFull();
    }
    function value() { return ins.map(function (x) { return x.value; }).join(''); }
    ins.forEach(function (el, i) {
      el.addEventListener('input', function () {
        var d = el.value.replace(/\D/g, ''); el.value = '';
        if (d) fill(i, d.split('')); 
      });
      el.addEventListener('keydown', function (ev) {
        if (ev.key === 'Backspace' && !el.value && i > 0) { ins[i - 1].value = ''; ins[i - 1].focus(); ev.preventDefault(); }
        else if (ev.key === 'ArrowLeft' && i > 0) ins[i - 1].focus();
        else if (ev.key === 'ArrowRight' && i < 5) ins[i + 1].focus();
      });
      el.addEventListener('paste', function (ev) {
        var t = ((ev.clipboardData || window.clipboardData).getData('text') || '').replace(/\D/g, '');
        if (t) { ev.preventDefault(); fill(0, t.slice(0, 6).split('')); }
      });
      el.addEventListener('focus', function () { el.select(); });
    });
    return { value: value, clear: function () { ins.forEach(function (x) { x.value = ''; }); }, focus: function () { (ins.filter(function (x) { return !x.value; })[0] || ins[5]).focus(); } };
  }

  /** "Mandarlo otra vez (en 45 s)": la cuenta regresiva del botón. */
  function countdown(btn, label) {
    clearInterval(btn.t); var n = 45; btn.disabled = true;
    function tick() { btn.textContent = label + ' (en ' + n + ' s)'; if (n-- <= 0) { clearInterval(btn.t); btn.disabled = false; btn.textContent = label; } }
    tick(); btn.t = setInterval(tick, 1000);
  }

  var fc = $('f-codigo'), codeBox, backupMode = false;
  function phoneScreen() { return window.matchMedia('(max-width:600px)').matches; }
  function codeStep(d) {
    fe.hidden = true; fo.hidden = true; fc.hidden = false; backupMode = false;
    $('e-codigo').hidden = true; $('perdi').hidden = true; $('l-respaldo').hidden = true; fc.elements.backup.value = '';
    $('otp-entrar').hidden = false; $('a-respaldo').textContent = 'Usar un código de respaldo';
    $('t-confiar').textContent = phoneScreen() ? 'No pedirlo en este celular por 30 días' : 'No pedir el código en este navegador por 30 días';
    var mail = d.method === 'correo';
    $('t-codigo').innerHTML = mail ? 'Te mandamos 6 números a <b>' + esc(d.hint) + '</b>. Vencen en 10 minutos.' : 'Abre tu app de códigos y escribe los 6 números de <b>Vitrina POS</b>.';
    $('a-reenviar').hidden = !mail; $('a-perdi').hidden = mail;
    if (mail) countdown($('a-reenviar'), 'Mandarlo otra vez');
    codeBox = otp($('otp-entrar'), function () { fc.requestSubmit ? fc.requestSubmit() : fc.dispatchEvent(new Event('submit')); });
    codeBox.focus();
  }
  fc.addEventListener('submit', function (ev) {
    ev.preventDefault();
    var box = $('e-codigo'); box.hidden = true;
    var code = backupMode ? fc.elements.backup.value.trim() : codeBox.value();
    if (backupMode ? code.replace(/[^0-9A-Za-z]/g, '').length !== 8 : !/^\d{6}$/.test(code)) { box.textContent = backupMode ? 'El código de respaldo tiene 8 letras y números' : 'El código tiene 6 números'; box.hidden = false; return; }
    hold($('b-codigo'), 'Entrando…', function () {
      return api('POST', '/entrar/codigo', { code: code, backup: backupMode, trust: fc.elements.trust.checked }).then(function (d) { fc.hidden = true; start(d); })
        .catch(function (e) { fail(e, box); if (!backupMode) { codeBox.clear(); codeBox.focus(); } if (/10 minutos|otra vez/.test(e.message || '')) setTimeout(function () { login(e.message); }, 1800); });
    });
  });
  $('a-respaldo').addEventListener('click', function () {
    backupMode = !backupMode; $('e-codigo').hidden = true;
    $('l-respaldo').hidden = !backupMode; $('otp-entrar').hidden = backupMode;
    $('a-respaldo').textContent = backupMode ? 'Usar el código de 6 números' : 'Usar un código de respaldo';
    if (backupMode) fc.elements.backup.focus(); else codeBox.focus();
  });
  $('a-perdi').addEventListener('click', function () { $('perdi').hidden = !$('perdi').hidden; });
  $('a-reenviar').addEventListener('click', function () {
    var b = $('a-reenviar');
    api('POST', '/entrar/reenviar', {}).then(function (d) { toast(d.message); countdown(b, 'Mandarlo otra vez'); }).catch(function (e) { fail(e, $('e-codigo')); });
  });
  $('a-volver2').addEventListener('click', function () { login(); });

  // ---------------- "Confirma que eres tú" (maqueta S4) ----------------
  var sec = null; // lo último de Seguridad (para saber si pedir el código)
  function confirmMe(why) {
    return (sec ? Promise.resolve(sec) : api('GET', '/seguridad').then(function (r) { sec = r; return r; })).then(function (st) {
      return new Promise(function (done) {
        var f = $('f-conf'), box = $('e-conf'), resp = false, mail = st.active && st.method === 'correo';
        f.reset(); box.hidden = true;
        $('conf-x').innerHTML = (why ? why + ' ' : '') + 'Escribe tu contraseña' + (st.active ? ' y el código.' : '.');
        $('conf-2p').hidden = !st.active; $('conf-l-resp').hidden = true; $('otp-conf').hidden = false; $('conf-resp').textContent = 'Usar un código de respaldo';
        $('conf-t').textContent = mail ? 'Código del correo (' + st.hint + ')' : 'Código de tu app (porque tienes la verificación encendida)';
        $('conf-reenviar').hidden = !mail; $('conf-reenviar').disabled = false; $('conf-reenviar').textContent = 'Mandarme el código';
        var cb = otp($('otp-conf'));
        $('conf').hidden = false; f.elements.password.focus();
        function close(v) { $('conf').hidden = true; f.onsubmit = $('conf-no').onclick = $('conf-resp').onclick = $('conf-reenviar').onclick = null; document.removeEventListener('keydown', esc1); done(v); }
        function esc1(ev) { if (ev.key === 'Escape') close(false); }
        document.addEventListener('keydown', esc1);
        $('conf-no').onclick = function () { close(false); };
        $('conf-resp').onclick = function () { resp = !resp; $('conf-l-resp').hidden = !resp; $('otp-conf').hidden = resp; $('conf-resp').textContent = resp ? 'Usar el código de 6 números' : 'Usar un código de respaldo'; };
        $('conf-reenviar').onclick = function () {
          var b = $('conf-reenviar');
          api('POST', '/seguridad/codigo-correo', {}).then(function () { toast('Te mandamos un código a ' + st.hint); countdown(b, 'Mandarlo otra vez'); }).catch(function (e) { fail(e, box); });
        };
        f.onsubmit = function (ev) {
          ev.preventDefault(); box.hidden = true;
          var pw = f.elements.password.value, code = resp ? f.elements.backup.value.trim() : cb.value();
          if (!pw) { box.textContent = 'Escribe tu contraseña'; box.hidden = false; return; }
          if (st.active && !code) { box.textContent = 'Escribe el código'; box.hidden = false; return; }
          var btn = $('conf-si'); btn.disabled = true;
          api('POST', '/confirmar', { password: pw, code: code, backup: resp }).then(function () { close(true); })
            .catch(function (e) { fail(e, box); cb.clear(); }).finally(function () { btn.disabled = false; });
        };
      });
    });
  }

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

  // ---------- Piezas de las pantallas (maquetas A–L) ----------

  var DAY = 86400000;
  /** "12 dic" (con el año si no es este año); nunca "Hoy". */
  function fecha(ms) { if (!ms) return ''; var d = new Date(ms); return d.getDate() + ' ' + MESES[d.getMonth()] + (d.getFullYear() !== new Date().getFullYear() ? ' ' + d.getFullYear() : ''); }
  function hm(d) { var h = d.getHours(), m = d.getMinutes(); return (h % 12 || 12) + ':' + (m < 10 ? '0' : '') + m + (h < 12 ? ' a. m.' : ' p. m.'); }
  /** "hace 25 min", "hoy, 10:42 a. m.", "ayer, 6:10 p. m.", "hace 3 días" o "3 dic". */
  function cuando(ms) {
    if (!ms) return '';
    var m = Math.round((Date.now() - ms) / 60000);
    if (m < 2) return 'ahora mismo';
    if (m < 60) return 'hace ' + m + ' min';
    var d = new Date(ms), now = new Date(), y = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
    if (d.toDateString() === now.toDateString()) return 'hoy, ' + hm(d);
    if (d.toDateString() === y.toDateString()) return 'ayer, ' + hm(d);
    var days = Math.floor((new Date(now.getFullYear(), now.getMonth(), now.getDate()) - new Date(d.getFullYear(), d.getMonth(), d.getDate())) / DAY);
    return days < 7 ? 'hace ' + days + ' días' : fecha(ms);
  }
  function cap(t) { return t ? t.charAt(0).toUpperCase() + t.slice(1) : t; }
  /** "Pro" en vez de "Masajes Pro" (como en la página de precios). */
  function short(n) { return window.VitrinaPrecios ? VitrinaPrecios.shortName(n) : n; }
  function planTitle(n) { n = short(n || ''); return !n ? 'Sin plan' : /^plan\b/i.test(n) ? n : 'Plan ' + n; }
  function lim(n, one, many) { return n >= 99 || n === 0 ? many.charAt(0).toUpperCase() + many.slice(1) + ' sin límite' : plural(n, one, many); }
  function initials(n) { return String(n || '').split(/[\s-]+/).filter(Boolean).slice(0, 2).map(function (w) { return w.charAt(0).toUpperCase(); }).join('') || '·'; }
  var COLORS = ['#6a5acd', '#d07a12', '#2d7fbf', '#b8457a', '#3f8f5a', '#8a5a2b', '#5b6bd6', '#c0392b'];
  function badge(n) { $('n-pagos').textContent = n; $('n-pagos').hidden = !n; }
  /** Un cuadrito de arriba: el ícono, el número, la palabra que lo acompaña y una línea chica (en el celular, solo número y palabra). */
  function stat(ic, cls, n, w, small, extra, phoneOnly) {
    return '<div class="stat' + (w ? ' hw' : '') + '"><div class="ic ' + cls + '">' + ic + '</div><div><b>' + n + (w ? '<em' + (phoneOnly ? ' class="po"' : '') + '> ' + w + '</em>' : '') + '</b>' +
      (small ? '<small>' + small + '</small>' : '') + (extra || '') + '</div></div>';
  }
  function step(n, t, s) { return '<div class="step"><span class="num">' + n + '</span><div><b>' + t + '</b><small>' + s + '</small></div></div>'; }
  function summary() { return sum ? Promise.resolve(sum) : api('GET', nb() + '/resumen').then(function (r) { sum = r; badge(r.pending); return r; }); }
  function stateChip(state, until, trial) {
    if (state === 'SUSPENDED') return '<span class="chip r">Suspendido</span>';
    if (state === 'READ_ONLY' || state === 'GRACE') return '<span class="chip r">Vencido' + (until ? ' desde el ' + fecha(until) : '') + '</span>';
    if (state === 'TRIAL' || trial) return '<span class="chip y">Prueba gratis' + (until ? ' hasta el ' + fecha(until) : '') + '</span>';
    if (until && until - Date.now() < 7 * DAY) return '<span class="chip y">Vence el ' + fecha(until) + '</span>';
    return '<span class="chip g">Al día' + (until ? ' hasta el ' + fecha(until) : '') + '</span>';
  }
  var DL = [['android', '🤖', 'g', 'Android', 'Celulares y tabletas'], ['windows', '🪟', 'b', 'Windows', 'Computadoras con Windows 10 u 11'],
    ['mac-apple', '🍎', 'm', 'Mac (Apple)', 'Mac con chip M1, M2, M3 o más nuevo'], ['mac-intel', '🍏', 'm', 'Mac (Intel)', 'Mac más viejas, con Intel']];

  /** Los avisos de arriba que no van en el saludo: equipos al límite y pagos por aprobar. */
  function alerts(r) {
    var out = [];
    if (r.maxDevices > 0 && r.devices.length >= r.maxDevices) out.push(['', '⚠️ Tu plan permite <b>' + plural(r.maxDevices, 'equipo', 'equipos') + '</b> y ya ' +
      (r.maxDevices === 1 ? 'lo estás usando' : 'los estás usando') + '. Para entrar en otro, quita uno en <a href="#equipos">Equipos</a> o <a href="#cambiar">cambia de plan</a>.']);
    if (r.pending > 0) out.push(['g', '🧾 Tienes ' + (r.pending === 1 ? 'un pago' : r.pending + ' pagos') + ' <b>por aprobar</b>. Te avisamos por correo cuando lo aprobemos.']);
    return out.map(function (a) { return '<div class="al ' + a[0] + '">' + a[1] + '</div>'; }).join('');
  }

  /** El saludo de Resumen con el estado del plan (vencido, suspendido, por vencer, en prueba o al día). */
  function hero(r) {
    var first = String(me.name || '').trim().split(/\s+/)[0];
    var hi = 'Hola' + (first ? ', ' + esc(first) : '') + '. ', plan = 'plan ' + esc(short(r.planName || ''));
    var u = r.until ? ' el ' + fecha(r.until) : '', h;
    if (r.state === 'SUSPENDED') h = r.suspendedReason === 'pago'
      ? ['r', '⛔', hi + 'Tu negocio está suspendido por falta de pago.', 'Puedes ver tus datos, pero no vender. Al pagar se reactiva solo.', '#plan', 'Pagar / renovar']
      : ['r', '⛔', hi + 'Tu negocio está suspendido.', 'Escríbenos y te decimos cómo reactivarlo.', '#ayuda', 'Ayuda'];
    else if (r.state === 'READ_ONLY') h = ['r', '⚠️', hi + 'Tu ' + plan + ' venció' + u + '.', 'Puedes ver tus datos, pero no vender. Al pagar se reactiva al momento.', '#plan', 'Pagar / renovar'];
    else if (r.state === 'GRACE') h = ['r', '⚠️', hi + 'Tu ' + plan + ' venció.', 'Te quedan unos días para seguir vendiendo' + (r.until ? ' (hasta el ' + fecha(r.until) + ')' : '') + '. Págalo para no quedarte sin vender.', '#plan', 'Pagar / renovar'];
    else if (r.until && r.until - Date.now() < 7 * DAY) h = ['y', '⏰', hi + (r.trial ? 'Tu prueba gratis' : 'Tu ' + plan) + ' vence' + u + '.', 'Págalo a tiempo y sigues vendiendo sin parar.', '#plan', 'Pagar / renovar'];
    else if (r.trial) h = ['', '🎉', hi + 'Estás en la prueba gratis' + (r.until ? ' hasta el ' + fecha(r.until) : '') + '.', 'Puedes usar todo. Cuando quieras, elige tu plan y págalo aquí.', '#plan', 'Elegir y pagar'];
    else h = ['', '✅', hi + 'Tu ' + plan + ' está al día' + (r.until ? ' hasta el ' + fecha(r.until) : '') + '.', 'Tus equipos venden sin problema. Puedes pagar por adelantado cuando quieras.', '#plan', 'Pagar / renovar'];
    return '<div class="hero ' + h[0] + '"><div class="ic">' + h[1] + '</div><div><h3>' + h[2] + '</h3><p>' + h[3] + '</p></div><a class="bt" href="' + h[4] + '">' + h[5] + '</a></div>';
  }


  // ---------------- Seguridad: dónde entraste y la activación ----------------
  function accessIcon(a) {
    if (a.type === 'fallido' || a.type === 'bloqueo') return ['⚠️', 'r'];
    if (a.type === 'no-fui-yo') return ['🛡️', 'g'];
    if (/iPhone|iPad|Android/.test(a.browser)) return [a.type === 'app' ? '🤖' : '📱', a.type === 'app' ? 'm' : 'b'];
    return ['💻', a.current ? 'g' : 'm'];
  }
  /** Las filas de "Dónde has entrado": los intentos fallidos seguidos del mismo lugar y día van en una sola fila. */
  function accessRows(list) {
    var rows = [];
    list.forEach(function (a) {
      var bad = a.type === 'fallido' || a.type === 'bloqueo', last = rows[rows.length - 1];
      if (bad && last && last.bad && last.place === a.place && new Date(last.at).toDateString() === new Date(a.at).toDateString()) {
        if (a.type === 'fallido') last.n++; else last.locked = true; return;
      }
      rows.push({ a: a, bad: bad, place: a.place, at: a.at, n: a.type === 'fallido' ? 1 : 0, locked: a.type === 'bloqueo' });
    });
    if (!rows.length) return '<div class="mut">Todavía no hay entradas anotadas.</div>';
    return rows.map(function (r, i) {
      var a = r.a, ic = accessIcon(a), where = a.place ? esc(a.place) + ' (aprox.)' : 'Lugar desconocido';
      var title = r.bad ? 'Intentos fallidos: ' + Math.max(r.n, 1) : a.type === 'no-fui-yo' ? 'Tocaste "No fui yo"' : esc(a.browser);
      var sub = (r.bad ? 'Desde ' : '') + where + ' · ' + (a.current ? 'ahora' : cuando(a.at)) + (r.locked ? ' · se bloqueó 15 min' : '');
      var right = a.current ? '' : r.locked ? '<span class="chip r">Bloqueado</span>' : a.open ? '<button class="ob r sm" type="button" data-cerrar="' + a.id + '">Cerrar</button>' : '';
      return '<div class="acc' + (i ? '' : ' first') + '"><div class="ic ' + ic[1] + '">' + ic[0] + '</div><div class="tx"><b>' + title + (a.current ? ' <span class="chip g">' + (phoneScreen() ? 'Este' : 'Este navegador') + '</span>' : '') + '</b><small>' + sub + '</small></div>' + right + '</div>';
    }).join('');
  }
  function bindAccess() {
    V.querySelectorAll('[data-cerrar]').forEach(function (b) {
      b.addEventListener('click', function () {
        hold(b, 'Cerrando…', function () {
          return api('POST', '/seguridad/cerrar', { id: Number(b.getAttribute('data-cerrar')) }).then(function (st) {
            sec = st; $('accesos').innerHTML = accessRows(st.accesses); bindAccess(); toast('Listo: esa sesión se cerró');
          }).catch(function (e) { fail(e); });
        });
      });
    });
  }

  /** Los códigos de respaldo con Descargar, Imprimir y Copiar. */
  function codesHtml(codes) {
    return '<div class="codes">' + codes.map(function (c) { return '<span>' + esc(c) + '</span>'; }).join('') + '</div>' +
      '<div class="mrow"><button class="ob sm" type="button" id="c-bajar">⬇️ Descargar</button><button class="ob sm" type="button" id="c-imp">🖨️ Imprimir</button><button class="ob sm" type="button" id="c-cop">📋 Copiar</button></div>';
  }
  function codesText(codes) {
    return 'Vitrina POS · Códigos de respaldo de ' + (me ? me.email : '') + '\n' + 'Cada uno se usa una sola vez. Guárdalos en un lugar seguro (no en el mismo celular).\n\n' + codes.join('\n') + '\n';
  }
  function bindCodes(codes) {
    $('c-bajar').onclick = function () {
      var a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([codesText(codes)], { type: 'text/plain' }));
      a.download = 'vitrina-codigos-de-respaldo.txt'; document.body.appendChild(a); a.click(); setTimeout(function () { URL.revokeObjectURL(a.href); a.remove(); }, 500);
    };
    $('c-imp').onclick = function () {
      $('printcodes').innerHTML = '<h2>Vitrina POS · Códigos de respaldo</h2><p>' + esc(me ? me.email : '') + '</p><p>Cada uno se usa una sola vez.</p>' + '<div class="codes">' + codes.map(function (c) { return '<span>' + esc(c) + '</span>'; }).join('') + '</div>';
      document.body.classList.add('imprimiendo'); window.print(); setTimeout(function () { document.body.classList.remove('imprimiendo'); }, 500);
    };
    $('c-cop').onclick = function () {
      (navigator.clipboard ? navigator.clipboard.writeText(codesText(codes)) : Promise.reject()).then(function () { toast('Códigos copiados'); }, function () { toast('No se pudo copiar: usa Descargar'); });
    };
  }
  function dpOpen(title, html) {
    $('dp-t').textContent = title; $('dp-body').innerHTML = html; $('dp').hidden = false;
    $('dp-x').onclick = function () { dpClose(); };
  }
  function dpClose() { $('dp').hidden = true; $('dp-body').innerHTML = ''; sec = null; if (section() === 'seguridad') show(); }
  function codesOnly(codes) {
    dpOpen('Tus códigos de respaldo nuevos', '<div class="dpc on solo"><div class="mut">Los de antes ya no sirven. Cada uno se usa una sola vez.</div>' + codesHtml(codes) +
      '<label class="sw mt"><input type="checkbox" id="c-ok"> Los guardé en un lugar seguro (no en el mismo celular)</label><button class="bt g mt full" type="button" id="c-fin" disabled>Listo</button></div>');
    bindCodes(codes);
    $('c-ok').onchange = function () { $('c-fin').disabled = !$('c-ok').checked; };
    $('c-fin').onclick = dpClose;
  }

  /** Activar (maqueta S2): 1 elegir, 2 escanear o el código del correo, 3 guardar los códigos de respaldo. */
  function wizard() {
    var method = 'app', box;
    function col(n, title, sub, body, on) {
      return '<div class="dpc' + (on ? ' on' : '') + '" id="dpc' + n + '"><div class="dpn2"><span class="num">' + n + '</span><div><b>' + title + '</b>' + (sub ? '<small>' + sub + '</small>' : '') + '</div></div>' + body + '</div>';
    }
    dpOpen('Activar la verificación en dos pasos',
      col(1, 'Elige cómo recibir el código', '',
        '<button class="mopt on" type="button" data-met="app"><span class="rd"></span><span><b>App de códigos <span class="chip g">Recomendado</span></b><small>Google Authenticator o Microsoft Authenticator (gratis). Funciona sin internet y nadie te lo puede robar por correo.</small></span></button>' +
        '<button class="mopt" type="button" data-met="correo"><span class="rd"></span><span><b>Código por correo</b><small>Te mandamos un código a ' + esc(me.email) + ' cada vez. Más fácil, pero depende de que tu correo esté bien protegido.</small></span></button>' +
        '<div class="err" id="e-dp1" hidden></div><button class="bt g full mt" type="button" id="dp-seguir">Seguir</button>', true) +
      col(2, 'Escanea con la app de códigos', 'Abre la app, toca el botón + y apunta la cámara', '<div id="dp2"></div>', false) +
      col(3, 'Guarda tus códigos de respaldo', 'Sirven si pierdes el celular. Cada uno se usa una sola vez.', '<div id="dp3"></div>', false));
    V.ownerDocument.querySelectorAll('[data-met]').forEach(function (b) {
      b.onclick = function () { method = b.getAttribute('data-met'); document.querySelectorAll('[data-met]').forEach(function (x) { x.classList.toggle('on', x === b); }); };
    });
    $('dp-seguir').onclick = function () {
      var bt = $('dp-seguir');
      hold(bt, 'Un momento…', function () {
        return api('POST', '/seguridad/empezar', { method: method }, 'Vas a <b>activar la verificación en dos pasos</b>.').then(function (d) { step2(d); }).catch(function (e) { fail(e, $('e-dp1')); });
      });
    };
    function step2(d) {
      $('dpc1').classList.remove('on'); $('dpc1').classList.add('done'); $('dpc2').classList.add('on');
      var mail = d.method === 'correo';
      $('dpc2').querySelector('.dpn2 b').textContent = mail ? 'Escribe el código del correo' : 'Escanea con la app de códigos';
      $('dpc2').querySelector('.dpn2 small').textContent = mail ? 'Te mandamos 6 números a ' + d.hint + '. Vencen en 10 minutos.' : 'Abre la app, toca el botón + y apunta la cámara';
      $('dp2').innerHTML = (mail ? '' : '<div class="qr"><img alt="Código QR para la app" src="data:image/svg+xml;base64,' + btoa(d.qr) + '"></div><div class="mut ctr">¿No puedes escanear? Escribe esta clave:</div><div class="key">' + esc(d.secret) + '</div>') +
        '<div class="fl"><span>Escribe el código de 6 números que ' + (mail ? 'te llegó' : 'sale en la app') + '</span></div><div class="otp" id="otp-dp"></div>' +
        (mail ? '<button class="lk3" type="button" id="dp-reenviar">Mandarlo otra vez</button>' : '') +
        '<div class="err" id="e-dp2" hidden></div><button class="bt g full mt" type="button" id="dp-comprobar">Comprobar</button>';
      box = otp($('otp-dp'), function () { $('dp-comprobar').click(); }); box.focus();
      var rr = $('dp-reenviar');
      if (rr) { countdown(rr, 'Mandarlo otra vez'); rr.onclick = function () { api('POST', '/seguridad/empezar', { method: 'correo' }).then(function () { toast('Te mandamos otro código'); countdown(rr, 'Mandarlo otra vez'); }).catch(function (e) { fail(e, $('e-dp2')); }); }; }
      $('dp-comprobar').onclick = function () {
        var e2 = $('e-dp2'); e2.hidden = true;
        if (box.value().length !== 6) { e2.textContent = 'El código tiene 6 números'; e2.hidden = false; return; }
        hold($('dp-comprobar'), 'Comprobando…', function () {
          return api('POST', '/seguridad/comprobar', { code: box.value() }).then(function (r) { step3(r.codes); }).catch(function (e) { fail(e, e2); box.clear(); box.focus(); });
        });
      };
    }
    function step3(codes) {
      $('dpc2').classList.remove('on'); $('dpc2').classList.add('done'); $('dpc3').classList.add('on');
      $('dp-x').hidden = true; // ya está encendida: se termina guardando los códigos
      $('dp3').innerHTML = codesHtml(codes) + '<label class="sw mt"><input type="checkbox" id="c-ok"> Los guardé en un lugar seguro (no en el mismo celular)</label>' +
        '<button class="bt g full mt" type="button" id="c-fin" disabled>Encender la verificación</button>';
      bindCodes(codes);
      $('c-ok').onchange = function () { $('c-fin').disabled = !$('c-ok').checked; };
      $('c-fin').onclick = function () { $('dp-x').hidden = false; dpClose(); toast('Listo: la verificación en dos pasos está encendida'); };
    }
  }

  /** La tarjeta de un equipo (Equipos). */
  function deviceCard(d) {
    var phone = /android|iphone|ios/i.test(d.platform);
    var sub = d.personal ? 'Celular de empleado' + (d.platform ? ' · ' + esc(d.platform) : '') : esc(d.platform || 'Equipo') + ' · desde el ' + fecha(d.created);
    return '<div class="uc"><div class="uh"><div class="ic m">' + (phone || d.personal ? '📱' : '💻') + '</div><div><b title="' + esc(d.name) + '">' + esc(d.name) + '</b><small>' + sub + '</small></div></div>' +
      '<div class="meta"><div>🕑 <span>Último uso: ' + (d.lastUse ? cuando(d.lastUse) : 'todavía no') + '</span></div>' +
      (d.version ? '<div>📦 <span>Versión ' + esc(d.version) + ' ' + (d.outdated ? '<span class="chip y">Le falta actualizar</span>' : sum && sum.latest ? '<span class="chip g">Al día</span>' : '') + '</span></div>' : '') +
      (d.personal ? '<div>👤 <span>Es el celular personal de ' + esc(d.user || 'un empleado') + '</span></div>' : '') + '</div>' +
      '<div class="uf">' + (d.personal ? '<span class="chip b">Empleado</span>' : '<span class="chip g">Entra</span>') +
      '<button class="ob r sm" type="button" data-quitar="' + esc(d.id) + '">Quitar</button></div></div>';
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
            return api('POST', nb() + '/equipos/quitar', { id: d.id }, 'Vas a <b>quitar ' + esc(d.name) + '</b>.').then(function () { toast(d.name + ' ya no entra'); sum = null; after(); }).catch(function (e) { fail(e); });
          });
        });
      });
    });
  }

  var VIEWS = {
    // Resumen (maqueta D): el saludo con el estado del plan, cuatro cuadritos, Primeros pasos y lo de siempre abajo.
    resumen: function () {
      return api('GET', nb() + '/resumen').then(function (r) {
        sum = r; badge(r.pending);
        var enters = r.users.filter(function (u) { return u.entersApp; });
        var lp = r.lastPayment;
        var unl = function (n) { return n >= 99 || n === 0; };
        var steps = [[true, 'Crear tu cuenta', ''], [r.devices.length > 0, 'Descargar la app y entrar en un equipo', '<a class="ob sm" href="#descargar">Descargar</a>'],
          [r.users.length > 1, 'Agregar a tus empleados', '<a class="ob sm" href="#usuarios">Cómo</a>'], [r.billingDone, 'Poner los datos para tus facturas', '<a class="ob sm" href="#facturas">Ponerlos</a>']];
        var done = steps.filter(function (s) { return s[0]; }).length;
        V.innerHTML = hero(r) + alerts(r) +
          '<div class="stats s4">' +
          stat('⭐', 'g', esc(short(r.planName || 'Sin plan')), '', r.monthly ? money(r.monthly) + '/mes' : esc(r.trial ? 'Prueba gratis' : '—')) +
          stat('💻', 'b', r.devices.length + (unl(r.maxDevices) ? '' : ' de ' + r.maxDevices), '', 'equipos' + (unl(r.maxDevices) ? ' (sin límite)' : '')) +
          stat('👥', 'p', String(enters.length), '', (enters.length === 1 ? 'usuario entra' : 'usuarios entran') + (unl(r.maxUsers) ? '' : ' · tu plan: ' + r.maxUsers)) +
          stat('🧾', 'y', lp ? money(lp.amount) : '—', '', lp ? 'último pago · ' + esc(fecha(lp.resolvedAt || lp.at)) : 'todavía no hay pagos') +
          '</div><div class="cards two">' +
          '<div class="card"><p class="h3">🚀 Primeros pasos <span class="chip' + (done === steps.length ? ' g' : '') + '" style="margin-left:auto">' + done + ' de ' + steps.length + '</span></p>' +
          steps.map(function (s, i) {
            return '<div class="chk' + (i ? '' : ' first') + '"><span class="dot ' + (s[0] ? 'si' : 'no') + '"></span><span' + (s[0] ? ' style="font-weight:600"' : '') + '>' + s[1] + '</span>' +
              (s[0] ? '<span class="mut">listo</span>' : s[2]) + '</div>';
          }).join('') + '</div>' +
          '<div class="card"><p class="h3">💻 Tus equipos y usuarios</p>' +
          '<div class="k">Equipos · ' + r.devices.length + ' de ' + (unl(r.maxDevices) ? '∞' : r.maxDevices) + '</div>' +
          (r.devices.length ? r.devices.map(function (d) {
            return '<div class="dv"><span class="tx"><b>' + esc(d.name) + '</b> · ' + esc([d.platform, d.version].filter(Boolean).join(' · ')) + '</span><button class="q" type="button" data-quitar="' + esc(d.id) + '">Quitar</button></div>';
          }).join('') : '<div class="dv"><span class="mut">Ningún equipo entra todavía.</span></div>') +
          '<div class="k mt">Usuarios · ' + enters.length + ' de ' + (unl(r.maxUsers) ? '∞' : r.maxUsers) + '</div>' +
          r.users.slice(0, 5).map(function (u) { return '<div class="dv"><span class="tx">' + esc(u.name) + ' · ' + esc(u.owner ? 'Dueño' : (u.jobTitle || u.role)) + '</span><span class="chip ' + (u.entersApp ? 'g' : '') + '">' + (u.entersApp ? 'Entra' : 'No entra') + '</span></div>'; }).join('') +
          '<div class="mrow mt"><a class="ob sm" href="#equipos">Ver equipos</a><a class="ob sm" href="#usuarios">' + (r.users.length > 5 ? 'Ver los ' + r.users.length + ' usuarios' : 'Ver usuarios') + '</a></div></div>' +
          '<div class="card"><p class="h3">🧾 Último pago</p>' + (lp ? '<div class="kv first"><span>' + esc(fecha(lp.resolvedAt || lp.at) + ' · ' + months(lp.months) + ' · ' + method(lp.method)) + '</span><b>' + money(lp.amount) + '</b></div>' +
            '<div class="mrow mt"><a class="ob sm" href="/cuenta/recibo/' + biz.id + '/' + lp.id + '" target="_blank" rel="noopener">🧾 Ver el recibo</a><a class="ob sm" href="#pagos">Todos los pagos</a></div>'
            : '<div class="mut">Todavía no hay pagos. Cuando pagues, aquí sale el último con su recibo.</div><div class="mrow mt"><a class="bt sm" href="#plan">Pagar ahora</a></div>') + '</div>' +
          '<div class="card"><p class="h3">⬇️ La app</p><div class="mut">' + (r.latest ? 'Versión más nueva: <b>' + esc(r.latest) + '</b>. ' : '') + 'Tus equipos se actualizan solos.</div>' +
          '<div class="mrow mt"><a class="ob sm" href="/sitio/descargar/android">Android</a><a class="ob sm" href="/sitio/descargar/windows">Windows</a><a class="ob sm" href="#descargar">Mac</a></div></div>' +
          '</div>';
        bindDevices(r.devices, show);
      });
    },

    // Plan y pagar (maqueta E): lo que trae tu plan a la izquierda; el pago a la derecha, con el resumen.
    plan: function () {
      return Promise.all([api('GET', nb() + '/cobro'), api('GET', nb() + '/planes').catch(function () { return null; })]).then(function (x) {
        var v = x[0], pl = x[1];
        var mine = pl && pl.plans.filter(function (p) { return p.mine; })[0];
        var sel = { months: (v.options[0] || {}).months || 1, method: v.methods[0] || '' };
        var METH = { tarjeta: ['💳', 'b', 'Tarjeta'], paypal: ['🅿️', 'b', 'PayPal'], transferencia: ['🏦', 'm', 'Transferencia'] };
        var susp = v.state === 'SUSPENDED' && v.entitlements && v.entitlements.suspendedReason !== 'pago';
        function draw() {
          var opt = v.options.filter(function (o) { return o.months === sel.months; })[0] || v.options[0];
          var a = v.autoRenew;
          var feats = [];
          if (mine) {
            feats.push(lim(mine.maxDevices, 'equipo', 'equipos'), lim(mine.maxUsers, 'usuario', 'usuarios'), mine.maxBranches === 0 ? 'Sucursales sin límite' : plural(mine.maxBranches, 'sucursal', 'sucursales'));
            feats = feats.concat(mine.modules || []);
          }
          (v.extras || []).forEach(function (e) { if (feats.indexOf(e.first) < 0) feats.push(e.first); });
          var left = '<div class="pc"><div class="uh"><div class="ic g">⭐</div><div><b style="font-size:18px">' + esc(planTitle(v.planName)) + '</b>' +
            '<div class="mut">' + (v.monthly ? money(v.monthly) + '/mes · ' : '') + stateChip(v.state, v.until) + '</div></div></div>' +
            (v.extras && v.extras.length ? '<div class="mut">Incluye: ' + v.extras.map(function (e) { return esc(e.first) + ' (' + money(e.second) + '/mes)'; }).join(', ') + '</div>' : '') +
            (feats.length ? '<div class="k">Lo que trae</div><div class="feat">' + feats.map(function (f) { return '<div>' + esc(f) + '</div>'; }).join('') + '</div>' : '') +
            '<div class="k" style="margin-top:auto">¿Te sobra o te falta algo? <a class="lk2" href="#cambiar">Cambiar de plan</a></div></div>';
          var right;
          if (susp) right = '<div class="pc"><div class="al r" style="margin:0">Tu negocio está suspendido por Vitrina POS: no se puede pagar desde aquí para reactivarlo. Escríbenos en <a href="#ayuda">Ayuda</a>.</div></div>';
          else if (!v.options.length || !v.methods.length) right = '<div class="pc"><div class="al" style="margin:0">Ahora mismo no se puede pagar desde aquí. Escríbenos en <a href="#ayuda">Ayuda</a>.</div></div>';
          else right = '<div class="pc"><div class="k">¿Por cuánto tiempo?</div><div class="mrow st">' + v.options.map(function (o) {
              var free = o.saving && v.monthly ? Math.round(o.saving / v.monthly) : 0;
              return '<button type="button" class="meth' + (o.months === sel.months ? ' on' : '') + '" data-m="' + o.months + '"><div><b>' + months(o.months) + '</b><small>' + money(o.amount) + '</small>' +
                (o.saving ? '<small class="sv">' + (free >= 1 && Math.abs(free * v.monthly - o.saving) < 100 ? plural(free, 'mes gratis', 'meses gratis') : 'ahorras ' + money(o.saving)) + '</small>' : '') + '</div></button>';
            }).join('') + '</div>' +
            '<div class="k">¿Cómo pagas?</div><div class="mrow">' + v.methods.map(function (m) {
              var k = METH[m] || ['💵', 'm', m];
              return '<button type="button" class="meth' + (m === sel.method ? ' on' : '') + '" data-p="' + m + '"><span class="ic ' + k[1] + '">' + k[0] + '</span><div><b>' + k[2] + '</b><small>' +
                (m === 'tarjeta' ? 'Crédito o débito · al momento' : m === 'paypal' ? (opt && opt.usd ? usd(opt.usd) : 'En dólares') + ' · al momento' : 'Subes el comprobante') + '</small></div></button>';
            }).join('') + '</div>' +
            (sel.method === 'transferencia' ? '<div class="sum" style="white-space:pre-line;padding:10px 12px;font-size:13.5px">' + esc(v.accounts) + '</div>' +
              '<label class="fl" style="margin:0"><span>Número de referencia (si lo tiene)</span><input id="ref" maxlength="60"></label>' +
              '<label class="fl" style="margin:0"><span>Foto del comprobante</span><input id="foto" type="file" accept="image/*"></label>' : '') +
            '<div class="sum"><div class="kv first"><span>' + esc(planTitle(v.planName)) + (opt ? ' · ' + months(opt.months) : '') + '</span><b>' + (opt ? money(opt.amount) : '') + '</b></div>' +
            (opt && opt.until ? '<div class="kv"><span>Queda pagado hasta</span><b>' + day(opt.until, true) + '</b></div>' : '') + '</div>' +
            '<div class="err" id="e-pago" hidden style="margin:0"></div>' +
            '<button class="bt" type="button" id="pagar" style="width:100%;padding:13px">' + (sel.method === 'transferencia' ? 'Enviar el comprobante' : 'Pagar ' + (opt ? money(opt.amount) : '')) + '</button>' +
            '<div class="mut">' + (sel.method === 'transferencia' ? 'Tu plan se extiende cuando aprobemos el comprobante (te avisamos por correo).' : 'Pagas en la página segura del banco' + (sel.method === 'paypal' ? ' o de PayPal' : '') + '. Tu plan se extiende al momento.') + '</div>' +
            '<div class="kv"><span style="color:#13201C;font-weight:700">🔁 Renovación automática</span></div>' +
            (a ? '<label class="tg"><input type="checkbox" id="auto"' + (a.on ? ' checked' : '') + '><span><b>Renovar sola</b> · ' + esc(a.brand + ' ••' + a.last4) + (a.expires ? ' · vence ' + esc(a.expires) + (a.expired ? ' (vencida)' : '') : '') + '</span></label>' +
              (a.on && a.nextAt ? '<div class="mut">Próximo cobro: ' + day(a.nextAt, true) + (a.nextAmount ? ' · ' + money(a.nextAmount) : '') + '</div>' : '') +
              (a.failed ? '<div class="al r" style="margin:0">' + esc(a.failed) + '</div>' : '') +
              '<div class="mrow">' + (v.cardChange === 'sin-cobro' ? '<button class="ob sm" type="button" id="cambiar-tarjeta">Cambiar tarjeta</button>' : '') + '<button class="ob r sm" type="button" id="quitar-tarjeta">Quitar la tarjeta</button></div>'
              : '<div class="mut">' + (v.autoAvailable ? 'Al pagar con tarjeta o PayPal puedes marcar <b>Guardar la tarjeta y renovar sola</b>: cada vez se cobra sola y no se te olvida.' : 'Por ahora no está disponible.') + '</div>') +
            '</div>';
          V.innerHTML = '<div class="cards pp" id="plan-pagar">' + left + right + '</div>';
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
              if (y) hold(qt, 'Quitando…', function () { return api('POST', nb() + '/tarjeta/quitar', {}, 'Vas a <b>quitar la tarjeta guardada</b>.').then(function (nv) { v = nv; draw(); toast('Tarjeta quitada'); }).catch(function (e) { fail(e); }); });
            });
          };
          var ct = $('cambiar-tarjeta');
          if (ct) ct.onclick = function () { hold(ct, 'Abriendo…', function () { return api('POST', nb() + '/tarjeta', {}, 'Vas a <b>cambiar la tarjeta guardada</b>.').then(function (d) { location.href = d.url; }).catch(function (e) { fail(e); }); }); };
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

    // Pagos y recibos (maqueta G): cuadritos con lo pagado, la lista con su recibo y, sin pagos, una tarjeta que lleva a pagar.
    pagos: function () {
      return api('GET', nb() + '/pagos').then(function (d) {
        var pend = d.payments.filter(function (p) { return p.state === 'pendiente'; }).length;
        badge(pend);
        var year = new Date().getFullYear();
        var paid = d.payments.filter(function (p) { return p.state === 'aprobado' && new Date(p.resolvedAt || p.at).getFullYear() === year; })
          .reduce(function (t, p) { return t + (p.amount || 0); }, 0);
        var IC = function (m) { return m === 'paypal' ? ['🅿️', 'b'] : m === 'transferencia' ? ['🏦', 'm'] : /^tarjeta|azul|cardnet/.test(m || '') ? ['💳', 'b'] : ['🧾', 'g']; };
        var head = '<div class="stats">' +
          stat('💵', 'g', money(paid), '', 'pagado en ' + year) +
          stat('📅', 'b', d.paidUntil ? esc(day(d.paidUntil, true)) : '—', '', d.paidUntil ? (d.paidUntil < Date.now() ? 'estaba pagado hasta (venció)' : 'pagado hasta') : 'todavía sin pagar') +
          stat('⏳', 'y', String(pend), '', 'por revisar') + '</div>';
        if (!d.payments.length) {
          V.innerHTML = head + '<div class="dash wide"><div class="plus">🧾</div><div style="flex:1;min-width:0"><b>Todavía no hay pagos del plan</b><div class="mut">Cuando pagues, aquí sale cada pago con su recibo para imprimir o guardar en PDF.</div></div><a class="bt" href="#plan">Pagar ahora</a></div>';
          return;
        }
        V.innerHTML = head + '<div class="card" style="padding:2px 16px">' + d.payments.map(function (p) {
          var ic = IC(p.method), name = d.planNames && d.planNames[p.plan] ? short(d.planNames[p.plan]) : '';
          var chip = p.state === 'aprobado' ? '<span class="chip g">Aprobado</span>' : p.state === 'pendiente' ? '<span class="chip y">Por aprobar</span>' : '<span class="chip r">Rechazado</span>';
          var info = [day(p.resolvedAt || p.at, true), method(p.method) + (p.card ? ' ' + p.card : ''), p.reference ? 'ref. ' + p.reference : ''].filter(Boolean).join(' · ');
          return '<div class="prow"><div class="pl"><div class="ic ' + ic[1] + '">' + ic[0] + '</div><div><b>' + money(p.amount) + ' · ' + esc((name ? name + ' ' : '') + months(p.months)) + '</b>' +
            '<div class="mut">' + esc(info) + (p.until && p.state === 'aprobado' ? ' · hasta el ' + day(p.until, true) : '') + '</div>' +
            (p.state === 'rechazado' && p.note ? '<div class="mut" style="color:#a3261a">' + esc(p.note) + '</div>' : '') + '</div></div>' +
            '<div class="pr">' + chip + (p.state === 'aprobado' ? '<a class="ob sm" href="/cuenta/recibo/' + biz.id + '/' + p.id + '" target="_blank" rel="noopener">🧾 Recibo</a>' : '') + '</div></div>';
        }).join('') + '</div>' +
          '<div class="mut">Cada pago aprobado tiene su recibo para imprimir o guardar en PDF, con los <a href="#facturas">datos para tus facturas</a>.</div>';
      });
    },

    // Equipos (maqueta B): cuántos entran de los que permite el plan, cada uno en su tarjeta, cómo entrar en otro y el límite.
    equipos: function () {
      return Promise.all([api('GET', nb() + '/equipos'), summary()]).then(function (x) {
        var list = x[0], r = x[1];
        var unl = r.maxDevices >= 99 || r.maxDevices === 0;
        var last = list.map(function (d) { return d.lastUse || 0; }).reduce(function (a, b) { return Math.max(a, b); }, 0);
        var old = list.filter(function (d) { return d.outdated; }).length;
        var pct = unl ? 0 : Math.min(100, Math.round(list.length * 100 / r.maxDevices));
        var html = '<div class="stats">' +
          stat('💻', 'g', unl ? String(list.length) : list.length + ' de ' + r.maxDevices, 'equipos', unl ? 'que entran (tu plan: sin límite)' : 'que entran',
            unl ? '' : '<div class="bar' + (pct >= 100 ? ' full' : '') + '"><i style="width:' + pct + '%"></i></div>') +
          stat('🟢', 'b', last ? esc(cap(cuando(last))) : '—', 'último uso', last ? 'la última vez que uno entró' : 'ninguno ha entrado todavía', '', true) +
          (old ? stat('⬆️', 'y', String(old), 'por actualizar', 'se actualiza sola al abrirla') :
            !list.length || !r.latest ? stat('📦', 'y', r.latest ? esc(r.latest) : '—', 'versión', r.latest ? 'la más nueva de la app' : 'se actualiza sola al abrirla', '', true) :
            stat('✅', 'g', 'Al día', 'todos', 'todos tienen la versión ' + esc(r.latest), '', true)) +
          '</div>';
        html += list.length ? '<div class="cards">' + list.map(deviceCard).join('') + '</div>'
          : '<div class="dash wide"><div class="plus">💻</div><div style="flex:1;min-width:0"><b>Todavía ningún equipo entra</b><div class="mut">Descarga la app en la computadora o el celular del negocio y entra con tu correo.</div></div><a class="bt g" href="#descargar">⬇️ Descargar la app</a></div>';
        html += '<div class="cards two">' +
          '<div class="card"><p class="h3">🔌 Entrar en otro equipo</p><div class="how">' +
          step(1, 'Descarga la app', 'Android, Windows o Mac.') + step(2, 'Entra con tu correo', 'y tu contraseña de Vitrina.') +
          step(3, 'Sale aquí', unl ? 'Tu plan no tiene límite de equipos.' : 'Ocupa uno de tus ' + r.maxDevices + '.') + '</div>' +
          '<div class="mrow mt"><a class="ob sm" href="/sitio/descargar/android">⬇️ Android</a><a class="ob sm" href="/sitio/descargar/windows">⬇️ Windows</a><a class="ob sm" href="#descargar">⬇️ Mac</a></div></div>' +
          '<div class="card"><p class="h3">🧹 ¿Llegaste al límite?</p><p class="mut" style="margin:0">Quita uno que ya no uses (o que se perdió) para entrar en otro. Quitar un equipo es lo mismo que tocar <b>Cerrar sesión de la cuenta</b> en ese equipo: sus datos están en la nube y no se pierde nada.</p>' +
          '<p class="mut" style="margin:10px 0 0">¿Necesitas más equipos? <a class="lk2" href="#cambiar">Cambiar de plan</a></p></div></div>';
        V.innerHTML = html;
        bindDevices(list, function () { sum = null; show(); });
      });
    },

    // Usuarios y accesos (maqueta A): cuántos hay, cada uno en su tarjeta (cómo entra, su teléfono, su última venta) y cómo agregar.
    usuarios: function () {
      return Promise.all([api('GET', nb() + '/usuarios'), summary().catch(function () { return null; })]).then(function (x) {
        var list = x[0], r = x[1];
        var enters = list.filter(function (u) { return u.entersApp; }).length, off = list.filter(function (u) { return !u.active; }).length;
        var maxU = r ? r.maxUsers : 0, unl = !maxU || maxU >= 99;
        function card(u) {
          var color = !u.active ? '#9aa5a1' : u.owner ? '#0E7C66' : COLORS[u.id % COLORS.length];
          var title = u.owner ? 'Dueño' + (u.jobTitle ? ' · ' + u.jobTitle : '') : (u.jobTitle || u.role) +
            (u.since && !u.owner ? ' · desde el ' + fecha(u.since) : '');
          var mail = String(u.email || '').replace(/ \(invitado\)$/, '');
          var meta = [];
          if (!u.active) {
            meta.push('⛔ <span>Sin acceso' + (u.offSince ? ' desde el ' + esc(fecha(u.offSince)) : '') + '</span>', '📁 <span>Sus ventas y su historial se quedan</span>');
          } else {
            if (u.access === 'dueño') meta.push('✉️ <span>' + esc(mail || me.email) + '</span>');
            else if (u.access === 'correo') meta.push('✉️ <span>' + esc(mail) + ' · entra con su correo</span>');
            else if (u.access === 'invitado') meta.push('✉️ <span>' + esc(mail) + ' · invitado, todavía no entra con su correo</span>');
            else if (u.access === 'sin-app') meta.push('📋 <span>Está en Empleados, pero no usa la app</span>');
            else meta.push('📱 <span>Entra con su PIN</span>');
            meta.push('📞 <span>' + (u.phone ? esc(u.phone) : '—') + '</span>');
            if (u.access !== 'sin-app') meta.push('🕑 <span>' + (u.lastSale ? 'Última venta: ' + esc(cuando(u.lastSale)) + (u.salesMonth ? ' · ' + u.salesMonth + ' este mes' : '') : 'Todavía no ha vendido') + '</span>');
          }
          var chip = !u.active ? '<span class="chip r">Sin acceso</span>' : u.entersApp ? '<span class="chip g">Entra</span>' : '<span class="chip">No entra</span>';
          var act = u.canRemove ? '<button class="ob r sm" type="button" data-u="' + u.id + '">Quitar el acceso</button>' : '<span class="mut">' + (u.active ? '🔒 ' : '') + esc(u.why) + '</span>';
          return '<div class="uc' + (u.active ? '' : ' off') + '"><div class="uh"><div class="av" style="background:' + color + '">' + esc(initials(u.name)) + '</div><div><b title="' + esc(u.name) + '">' + esc(u.name) + '</b><small title="' + esc(title) + '">' + esc(title) + '</small></div></div>' +
            '<div class="meta">' + meta.map(function (m) { return '<div>' + m + '</div>'; }).join('') + '</div><div class="uf">' + chip + act + '</div></div>';
        }
        V.innerHTML = '<div class="stats">' +
          stat('👥', 'g', String(list.length), list.length === 1 ? 'usuario' : 'usuarios', unl ? 'Tu plan: sin límite' : 'Tu plan: hasta ' + maxU + ' que entran') +
          stat('✅', 'b', String(enters), 'entran', 'con su PIN o su correo') +
          stat('⛔', 'r', String(off), 'sin acceso', off ? 'se le quitó la entrada' : 'nadie está sin acceso') + '</div>' +
          // "¿Cómo agrego?" al lado de la última tarjeta si cabe (dos de las tres columnas), si no en su propia fila.
          '<div class="cards">' + list.map(card).join('') +
          '<div class="card ' + (list.length % 3 === 1 ? 'span2' : 'spanall') + '"><p class="h3">➕ ¿Cómo agrego un usuario?</p><div class="how">' +
          step(1, 'Abre la app', 'En la computadora o el celular del negocio.') +
          step(2, 'Más → Usuarios', 'Toca "＋ Nuevo usuario", ponle su nombre, su puesto y un PIN.') +
          step(3, 'Listo', 'Sale aquí. Si perdió su celular o ya no trabaja contigo, le quitas el acceso.') + '</div></div></div>' +
          '<div class="mut"><b>Quitar el acceso</b> hace que no entre en ningún equipo, ni con su PIN ni con su correo. Sus ventas y su historial se quedan. Para darle acceso otra vez, actívalo en la app, en Usuarios.</div>';
        V.querySelectorAll('[data-u]').forEach(function (b) {
          b.addEventListener('click', function () {
            var u = list.filter(function (x) { return String(x.id) === b.getAttribute('data-u'); })[0]; if (!u) return;
            ask('¿Quitarle el acceso a ' + u.name + '?', 'Ya no entra en ningún equipo (ni con su PIN ni con su correo) y sus celulares personales dejan de entrar. Sus ventas y su historial se quedan.', 'Quitar el acceso', true).then(function (y) {
              if (y) hold(b, 'Quitando…', function () {
                return api('POST', nb() + '/usuarios/quitar', { id: u.id }, 'Vas a <b>quitarle el acceso a ' + esc(u.name) + '</b>.').then(function () { toast(u.name + ' ya no tiene acceso'); sum = null; show(); }).catch(function (e) { fail(e); });
              });
            });
          });
        });
      });
    },

    // Mis negocios (maqueta C): cada negocio en su tarjeta con su plan, equipos, usuarios y ventas; tocar uno lo abre aquí.
    negocios: function () {
      var many = me.businesses.length > 1;
      var EMO = { PHONES: '📱', REPAIR: '🔧', COLMADO: '🛒', SUPER: '🛒', HARDWARE: '🔩', CLOTHES: '👕', PHARMACY: '💊', SPA: '💆', CARWASH: '🚗' };
      return api('GET', '/negocios').then(function (rows) {
        var by = {}; rows.forEach(function (x) { by[x.id] = x; });
        V.innerHTML = '<p class="sub">Con tu misma cuenta manejas todos tus negocios. Toca uno para verlo aquí en Mi cuenta.</p><div class="cards">' + me.businesses.map(function (b) {
          var x = by[b.id] || {}, here = b.id === biz.id, late = b.state === 'READ_ONLY' || b.state === 'GRACE' || b.state === 'SUSPENDED';
          var unl = !x.maxDevices || x.maxDevices >= 99;
          return '<div class="uc' + (here ? ' on' : '') + '"><div class="uh"><span class="lo">' + (b.logo ? '<img alt="" src="/cuenta/api/negocio/' + b.id + '/logo">' : esc(b.initials)) + '</span>' +
            '<div><b title="' + esc(b.name) + '">' + esc(b.name) + '</b><small>' + (EMO[b.type] || '🏪') + ' ' + esc(x.typeName || 'Negocio') + '</small></div></div>' +
            '<div class="mrow"><span class="chip">' + esc(planTitle(b.plan)) + '</span>' + stateChip(b.state, x.until) + '</div>' +
            '<div class="mini"><div><b>' + (x.devices || 0) + (unl ? '' : '/' + x.maxDevices) + '</b><span>equipos</span></div><div><b>' + (x.users || 0) + '</b><span>usuarios</span></div>' +
            '<div><b title="' + money(x.sales30) + '">' + money(x.sales30) + '</b><span>ventas (30 días)</span></div></div>' +
            '<div class="uf">' + (here ? '<span class="chip g">Abierto aquí</span>' + (late ? '<a class="bt sm" href="#plan">Pagar / renovar</a>' : '<a class="ob sm" href="#plan">Plan y pagar</a>')
              : '<span class="mut">Último uso: ' + (x.lastUse ? esc(cuando(x.lastUse)) : 'todavía no') + '</span><button class="ob sm" type="button" data-b="' + b.id + '">Abrir este</button>') + '</div></div>';
        }).join('') +
          '<div class="dash"><div class="plus">＋</div><b>Crear otro negocio</b><span class="mut">' + (many
            ? 'Se crea en la app: entra con tu correo y, cuando te pregunte <b>¿Con qué negocio vas a trabajar?</b>, toca <b>Crear otro negocio con esta cuenta</b>. Tiene su propia prueba gratis.'
            : 'Con su propia prueba gratis. Te lo preparamos y entras con tu mismo correo.') + '</span>' +
          (me.support ? '<a class="bt g sm" href="' + esc(me.support) + '" target="_blank" rel="noopener">💬 Pedirlo por WhatsApp</a>' : '<a class="ob sm" href="#ayuda">Escríbenos</a>') + '</div></div>';
        V.querySelectorAll('[data-b]').forEach(function (b) { b.addEventListener('click', function () { pick(Number(b.getAttribute('data-b'))); }); });
      });
    },

    // Exportar mis datos (maqueta H): cuántos registros tiene cada hoja y el botón grande.
    exportar: function () {
      return api('GET', nb() + '/conteos').then(function (c) {
        var n = function (v) { return (v || 0).toLocaleString('en-US'); };
        V.innerHTML = '<div class="cards">' +
          stat('📦', 'g', n(c.products), '', 'productos · código, precio, costo y existencia') +
          stat('👤', 'b', n(c.clients), '', 'clientes · nombre, teléfono, correo y dirección') +
          stat('🧾', 'y', n(c.sales), '', 'ventas · fecha, cliente, total y forma de pago') + '</div>' +
          '<div class="card exp"><div class="ic g">📊</div><div style="flex:1;min-width:0"><b style="font-size:15.5px">Todo en un Excel</b><div class="mut">Un archivo con las tres hojas de ' + esc(biz.name) + '. Si tienes muchas ventas, puede tardar un poco en bajar.</div></div>' +
          '<a class="bt g" id="exp" href="/cuenta/exportar/' + biz.id + '" download>⬇️ Descargar el Excel</a></div>' +
          '<p class="mut">🔐 Tus datos son tuyos: si algún día cancelas, los puedes exportar durante 30 días.</p>';
        $('exp').addEventListener('click', function (ev) {
          // Lo delicado: "Confirma que eres tú" antes de bajar todos los datos (después, 10 minutos sin pedirlo).
          ev.preventDefault(); var href = $('exp').getAttribute('href');
          api('GET', '/confirmado').then(function (c) {
            return c.on ? true : confirmMe('Vas a <b>descargar todos los datos de ' + esc(biz.name) + '</b> (productos, clientes y ventas).');
          }).then(function (ok) { if (ok) { toast('Preparando tu Excel… se descarga en un momento'); location.href = href; } }).catch(function (e) { fail(e); });
        });
      });
    },

    // Datos para mis facturas (maqueta I): el formulario y, a la derecha, cómo sale el recibo con lo que escribes.
    facturas: function () {
      return Promise.all([api('GET', nb() + '/facturacion'), summary().catch(function () { return null; })]).then(function (x) {
        var f = x[0], r = x[1], lp = r && r.lastPayment;
        V.innerHTML = '<div class="cards two">' +
          '<div class="card"><p class="h3">🧾 Lo que sale en tus recibos de Vitrina POS</p><div class="mut">Para <b>' + esc(biz.name) + '</b>. Si los dejas vacíos, el recibo sale con el nombre del negocio.</div>' +
          '<form id="f-fac" novalidate><label class="fl"><span>Nombre o razón social</span><input name="name" maxlength="120" value="' + esc(f.name) + '"></label>' +
          '<label class="fl"><span>RNC o cédula</span><input name="rnc" inputmode="numeric" maxlength="13" value="' + esc(f.rnc) + '" placeholder="9 números (RNC) u 11 (cédula)"></label>' +
          '<div class="err" id="e-fac" hidden></div><div class="ok" id="o-fac" hidden></div><button class="bt g mt" type="submit">Guardar</button></form></div>' +
          '<div class="card" style="background:#F6F8F7"><div class="k" style="margin-bottom:8px">Así sale en tu recibo' + (lp ? '' : ' (ejemplo)') + '</div>' +
          '<div class="rec"><div class="kv first"><b style="font-size:14.5px;text-align:left">Vitrina POS</b><span class="mut">Recibo N.º ' + (lp ? lp.id : '—') + '</span></div>' +
          '<div class="mut" style="margin-top:8px">Recibido de</div><b id="pv-n" style="font-size:15px;display:block;overflow-wrap:anywhere"></b><div class="mut" id="pv-r"></div><div class="mut" id="pv-b"></div>' +
          '<div class="kv mt"><span>' + esc(planTitle(lp ? r.lastPaymentPlan : r && r.planName)) + ' · ' + months(lp ? lp.months : 1) + '</span><b>' + money(lp ? lp.amount : r && r.monthly) + '</b></div>' +
          '<div class="kv"><span>' + (lp ? 'Pagado con ' + esc(method(lp.method)) + ' · ' + esc(day(lp.resolvedAt || lp.at, true)) : 'Cuando pagues tu plan') + '</span>' + (lp ? '<span class="chip g">Pagado</span>' : '') + '</div></div>' +
          (lp ? '<div class="mrow mt"><a class="ob sm" href="/cuenta/recibo/' + biz.id + '/' + lp.id + '" target="_blank" rel="noopener">🧾 Ver tu último recibo</a></div>' : '') + '</div></div>';
        var form = $('f-fac');
        function fmt(d) { return d.length === 9 ? 'RNC ' + d.charAt(0) + '-' + d.substr(1, 2) + '-' + d.substr(3, 5) + '-' + d.charAt(8) : d.length === 11 ? 'Cédula ' + d.substr(0, 3) + '-' + d.substr(3, 7) + '-' + d.charAt(10) : d ? 'RNC o cédula: ' + d : ''; }
        function preview() {
          var n = form.elements.name.value.trim().replace(/\s+/g, ' '), d = form.elements.rnc.value.replace(/\D/g, '');
          $('pv-n').textContent = n || biz.name; $('pv-r').textContent = fmt(d);
          $('pv-b').textContent = n && n !== biz.name ? 'Negocio: ' + biz.name : '';
        }
        preview();
        form.addEventListener('input', preview);
        form.addEventListener('submit', function (ev) {
          ev.preventDefault(); $('e-fac').hidden = true; $('o-fac').hidden = true;
          hold(form.querySelector('button'), 'Guardando…', function () {
            return api('POST', nb() + '/facturacion', { name: form.elements.name.value, rnc: form.elements.rnc.value }).then(function (d) {
              form.elements.name.value = d.name; form.elements.rnc.value = d.rnc; preview();
              if (sum) sum.billingDone = !!d.name;
              var o = $('o-fac'); o.textContent = d.note ? 'Guardado. ' + d.note + '.' : 'Guardado'; o.hidden = false;
            }).catch(function (e) { fail(e, $('e-fac')); });
          });
        });
      });
    },

    // Descargar la app (maqueta J): una tarjeta por sistema con su botón; abajo Vitrina Pedidos.
    descargar: function () {
      V.innerHTML = '<p class="sub">Instálala y entra con tu correo y tu contraseña. Después se actualiza sola.' + (me.latest ? ' Versión de ahora: <b>' + esc(me.latest) + '</b>.' : '') + '</p>' +
        '<div class="cards two">' + DL.map(function (d) {
          return '<div class="app"><div class="ic ' + d[2] + '">' + d[1] + '</div><div><b>' + d[3] + '</b><div class="mut">' + d[4] + '</div></div><a class="bt g sm" href="/sitio/descargar/' + d[0] + '">Descargar</a></div>';
        }).join('') + '</div>' +
        '<div class="app y"><div class="ic y">🛍️</div><div><b>Vitrina Pedidos</b><div class="mut">La app para que tus clientes te pidan desde su celular (Android)</div></div>' +
        '<div class="mrow"><a class="ob sm" href="/guia#2.14" target="_blank" rel="noopener">Ver cómo compartirla</a><a class="ob sm" href="/sitio/descargar/pedidos">Descargar</a></div></div>';
    },

    // Seguridad (maqueta K): cambiar la contraseña, cómo cuidamos la cuenta y cerrar en todos los navegadores.
    seguridad: function () {
      return api('GET', '/seguridad').then(function (st) {
        sec = st;
        var app = st.method !== 'correo';
        var top = st.active
          ? '<div class="card dpb on"><div class="ic g">✅</div><div class="dpt"><p class="h3">Verificación en dos pasos <span class="chip g">Encendida</span></p>' +
            '<div class="mut">' + (app ? 'Con la app de códigos' : 'Con un código por correo') + (st.since ? ' desde el ' + fecha(st.since) : '') +
            ' · Códigos de respaldo: <b>' + (st.backupLeft ? 'te quedan ' + st.backupLeft + ' de 10' : 'no te queda ninguno') + '</b></div></div>' +
            '<div class="mrow"><button class="ob sm" type="button" id="dp-nuevos">Ver códigos de respaldo nuevos</button><button class="ob r sm" type="button" id="dp-apagar">Apagarla</button></div></div>' +
            '<p class="mut dpn">Para apagarla o sacar códigos nuevos se pide tu contraseña y un código. Si la apagas, te llega un correo.</p>'
          : '<div class="card dpb off"><div class="ic y">🔐</div><div class="dpt"><p class="h3">Verificación en dos pasos <span class="chip r">Apagada</span></p>' +
            '<div class="mut">Además de tu contraseña, se pide un código que solo tú tienes. Aunque alguien sepa tu contraseña, no puede entrar ni en Mi cuenta ni en un equipo nuevo con la app.</div></div>' +
            '<button class="bt g" type="button" id="dp-activar">Activarla</button></div>';
        V.innerHTML = top + '<div class="cards two">' +
          '<div class="col"><div class="card"><p class="h3">🔑 Cambiar la contraseña</p><div class="mut">La misma con la que entras en la app en un equipo nuevo.</div>' +
          '<form id="f-clave" novalidate><label class="fl"><span>Contraseña actual</span><input name="current" type="password" autocomplete="current-password" maxlength="128"></label>' +
          '<label class="fl"><span>Contraseña nueva (10 o más, letras y números)</span><input name="password" type="password" autocomplete="new-password" maxlength="128"></label>' +
          '<label class="fl"><span>Repite la nueva</span><input name="password2" type="password" autocomplete="new-password" maxlength="128"></label>' +
          '<div class="err" id="e-clave" hidden></div><button class="bt g mt" type="submit">Cambiar la contraseña</button></form></div>' +
          '<div class="card"><p class="h3">✉️ Te avisamos por correo cuando…</p><div class="avl">' +
          '<div>🖥️ Alguien entra a Mi cuenta desde un navegador nuevo</div><div>📱 Alguien entra con tu correo en un equipo nuevo con la app</div>' +
          '<div>🔑 Se cambia tu contraseña</div><div>🔐 Se enciende o se apaga la verificación en dos pasos</div><div>⬇️ Se exportan los datos de un negocio</div></div>' +
          '<div class="mut mt">Cada aviso trae el botón <b>"No fui yo"</b>: cierra todo y te lleva a cambiar la contraseña. Estos avisos no se pueden apagar.</div></div></div>' +
          '<div class="col"><div class="card"><p class="h3">🕑 Dónde has entrado <span class="mut">(últimos 30 días)</span></p><div id="accesos">' + accessRows(st.accesses) + '</div>' +
          '<button class="ob mt" type="button" id="todos">Cerrar en todos los navegadores</button></div>' +
          '<div class="card"><p class="h3">🛡️ Cómo cuidamos tu cuenta</p><div class="kv first"><span>Mi cuenta se cierra sola</span><b>a los 30 min sin usar</b></div>' +
          '<div class="kv"><span>Intentos fallidos seguidos</span><b>a los 5, se bloquea 15 min</b></div>' +
          '<div class="kv"><span>Tus equipos con la app</span><b>' + (st.devices ? plural(st.devices, 'entra', 'entran') : 'ninguno entra todavía') + ' · <a class="lk2" href="#equipos">ver</a></b></div></div></div></div>';
        bindAccess();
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
          ask('¿Cerrar Mi cuenta en todos los navegadores?', 'También aquí. Para volver a entrar, usa tu correo y tu contraseña (y el código, si tienes la verificación). Tus equipos siguen trabajando.', 'Cerrar en todos', false).then(function (y) {
            if (y) hold($('todos'), 'Cerrando…', function () { return api('POST', '/salir-todos', {}).then(function (d) { login(); toast(d.message); }).catch(function (e) { fail(e); }); });
          });
        });
        var ac = $('dp-activar'); if (ac) ac.addEventListener('click', function () { wizard(); });
        var nu = $('dp-nuevos');
        if (nu) nu.addEventListener('click', function () {
          ask('¿Sacar códigos de respaldo nuevos?', 'Los que tenías dejan de servir.', 'Sacar nuevos', false).then(function (y) {
            if (y) hold(nu, 'Un momento…', function () { return api('POST', '/seguridad/respaldo', {}, 'Vas a sacar <b>códigos de respaldo nuevos</b>.').then(function (d) { codesOnly(d.codes); }).catch(function (e) { fail(e); }); });
          });
        });
        var ap = $('dp-apagar');
        if (ap) ap.addEventListener('click', function () {
          ask('¿Apagar la verificación en dos pasos?', 'Para entrar solo se pedirá tu contraseña. Te llega un correo avisando.', 'Apagarla', true).then(function (y) {
            if (y) hold(ap, 'Apagando…', function () { return api('POST', '/seguridad/apagar', {}, 'Vas a <b>apagar la verificación en dos pasos</b>.').then(function () { sec = null; toast('Verificación apagada'); show(); }).catch(function (e) { fail(e); }); });
          });
        });
      });
    },

    // Ayuda (maqueta L): la guía, el WhatsApp y las preguntas de siempre.
    ayuda: function () {
      var faq = [['¿Cómo pago por transferencia?', 'En <a href="#plan">Plan y pagar</a> elige por cuánto tiempo, toca <b>Transferencia</b>, transfiere a la cuenta que sale ahí y sube la foto del comprobante. Tu plan se extiende cuando lo aprobemos (te avisamos por correo).'],
        ['¿Qué pasa si se me vence el plan?', 'Te quedan unos días para seguir vendiendo. Después puedes ver tus datos, pero no vender. Al pagar se reactiva al momento y no pierdes nada.'],
        ['Llegué al límite de equipos, ¿qué hago?', 'En <a href="#equipos">Equipos</a> quita uno que ya no uses (o que se perdió) y entra en el nuevo. Si necesitas más, <a href="#cambiar">cambia de plan</a>.'],
        ['¿Cómo le quito el acceso a un empleado?', 'En <a href="#usuarios">Usuarios y accesos</a> toca <b>Quitar el acceso</b> en su tarjeta. Ya no entra con su PIN ni con su correo; sus ventas se quedan. Para devolvérselo, actívalo en la app, en Usuarios.']];
      V.innerHTML = '<div class="cards two">' +
        '<a class="app" href="/guia" target="_blank" rel="noopener"><div class="ic g">📖</div><div><b>Guía de uso</b><div class="mut">Cómo se hace cada cosa, paso a paso. <span style="white-space:nowrap">Mi cuenta: sección 1.12.</span></div></div><span class="ob sm">Abrir</span></a>' +
        (me.support ? '<a class="app" href="' + esc(me.support) + '" target="_blank" rel="noopener"><div class="ic w">💬</div><div><b>Escríbenos por WhatsApp</b><div class="mut">Te ayudamos con tu plan, tus pagos o la app.</div></div><span class="bt g sm">Escribir</span></a>'
          : '<a class="app" href="/sitio#contacto"><div class="ic w">💬</div><div><b>Escribir a Vitrina POS</b><div class="mut">Nuestros datos de contacto.</div></div><span class="bt g sm">Ver</span></a>') + '</div>' +
        '<div class="card"><p class="h3">❓ Preguntas frecuentes</p>' + faq.map(function (q, i) {
          return '<details class="faq' + (i ? '' : ' first') + '"><summary>' + q[0] + '</summary><p>' + q[1] + '</p></details>';
        }).join('') + '</div>';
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
      // Después de "No fui yo": ya le llegó el código, va directo a poner la contraseña nueva.
      if (!r.ok && new URLSearchParams(location.search).get('recuperar')) {
        $('a-olvide').click(); step2 = true; $('paso2').hidden = false; $('l-correo2').hidden = true; $('b-olvide').textContent = 'Cambiar la contraseña';
        $('t-olvide').textContent = 'Te mandamos un código de 6 números a tu correo. Vence en 30 minutos.'; fo.elements.code.focus();
      }
    });
  }, function () { login('No hay conexión. Revisa tu internet e inténtalo de nuevo.'); });
})();
