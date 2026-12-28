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
    actividad: 'Empleados y actividad', ventas: 'Ventas, caja y reportes',
    farmacia: 'Lotes, vencimientos y controlados', seguros: 'Ventas con seguro (ARS)',
    escanear: 'Escanear y crear productos', bancos: 'Caja y bancos', areas: 'Áreas del negocio', cobrarcaja: 'Vender y cobrar en caja',
    bascula: 'Báscula conectada', ponchador: 'Ponchador en la entrada', rrhh: 'Recursos Humanos y nómina' };
  var order = ['seguros', 'farmacia', 'rrhh', 'facturacion', 'taller', 'imei', 'bancos', 'cobrarcaja', 'areas', 'ponchador', 'bascula', 'carwash', 'spa',
    'inventario', 'escanear', 'variantes', 'actividad', 'etiquetas', 'ventas'];
  var icons = { lavadero: '🚗', spa: '💆', farmacia: '💊' };
  var data = null, period = 'm';
  function feats(p) {
    var mods = p.modules || [];
    var top = (p.maxDevices >= 99 ? 'Equipos sin límite' : p.maxDevices + (p.maxDevices > 1 ? ' equipos' : ' equipo')) + (p.maxUsers > 0 ? ' · ' + p.maxUsers + ' usuarios' : '');
    return [top].concat(order.filter(function (k) { return mods.indexOf(k) >= 0; }).map(function (k) { return names[k]; })).slice(0, 7);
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
        feats(p).map(function (i) { return '<li>' + esc(i) + '</li>'; }).join('') + '</ul><a class="pb" href="#empezar" data-plan="' + esc(p.id) + '">Empezar gratis</a></div>';
    }).join('');
    // Farmacias, lavaderos y centros de masajes tienen sus 3 planes: una fila por tipo, desde el más barato.
    var kinds = { PHARMACY: ['💊', 'Farmacias'], CARWASH: ['🚗', 'Lavaderos'], SPA: ['💆', 'Centros de masajes'] };
    var groups = [];
    rest.forEach(function (p) {
      var k = kinds[p.kind] ? p.kind : p.id, g = groups.filter(function (x) { return x.k === k; })[0];
      if (!g) { g = { k: k, list: [] }; groups.push(g); }
      g.list.push(p);
    });
    sp.innerHTML = groups.map(function (g) {
      var kd = kinds[g.k], low = g.list.slice().sort(function (a, b) { return a.monthly - b.monthly; })[0];
      if (!kd) return '<div class="special"><div class="e">' + (icons[low.id] || '⭐') + '</div><div><b>' + esc(low.name) + '</b><small>' + esc(low.description) + '</small></div><div class="pr">' + price(low) + '</div></div>';
      return '<div class="special"><div class="e">' + kd[0] + '</div><div><b>' + kd[1] + '</b><small>' + g.list.map(function (p) { return esc(p.name); }).join(' · ') +
        '</small></div><div class="pr"><small>desde </small>' + price(low) + '</div></div>';
    }).join('');
  }
  if (seg) seg.querySelectorAll('button').forEach(function (b) {
    b.addEventListener('click', function () {
      period = b.dataset.p; seg.querySelectorAll('button').forEach(function (x) { x.classList.toggle('on', x === b); }); if (data) render();
    });
  });
  // El formulario de registro usa el plan que se tocó y el período elegido.
  box.addEventListener('click', function (e) {
    var a = e.target.closest ? e.target.closest('[data-plan]') : null;
    if (!a || !data) return;
    var p = (data.plans || []).filter(function (x) { return x.id === a.dataset.plan; })[0];
    if (p) document.dispatchEvent(new CustomEvent('vitrina-plan', { detail: { id: p.id, name: p.name, kind: p.kind || 'GENERAL', period: period === 'a' ? 'anual' : 'mensual', trialDays: data.trialDays } }));
  });
  fetch('/v1/planes').then(function (r) { return r.json(); }).then(function (d) {
    data = d;
    // Lo que se ahorra al pagar el año sale de los precios del panel (no es un texto fijo).
    var free = (d.plans || []).filter(function (p) { return p.monthly > 0 && p.yearly > 0; })
      .map(function (p) { return Math.round(12 - p.yearly / p.monthly); });
    var em = seg && seg.querySelector('em');
    if (em) {
      var m = free.length ? Math.min.apply(null, free) : 0;
      em.textContent = m >= 1 ? (m === 1 ? '1 mes gratis' : m + ' meses gratis') : '';
      em.style.display = m >= 1 ? '' : 'none';
    }
    document.dispatchEvent(new CustomEvent('vitrina-prueba', { detail: { trialDays: d.trialDays } }));
    if (d.trialDays > 0) {
      document.querySelectorAll('.prueba').forEach(function (e) { e.textContent = 'Pruébalo gratis ' + d.trialDays + ' días'; });
      document.querySelectorAll('.prueba-texto').forEach(function (e) { e.textContent = 'Pruébalo gratis ' + d.trialDays + ' días.'; });
      document.querySelectorAll('.prueba-cta').forEach(function (e) { e.textContent = 'Empieza hoy, gratis por ' + d.trialDays + ' días'; });
    }
    render();
  }).catch(function () { box.innerHTML = '<p class="sub">No se pudieron cargar los precios. Escríbenos y te los enviamos.</p>'; });
})();

// Registro desde la página (1.68): crea la cuenta con la prueba gratis y muestra cómo descargar y entrar.
(function () {
  var form = document.getElementById('alta'), card = document.getElementById('registro');
  if (!form || !card) return;
  var t0 = Date.now(), plan = '', period = '', trial = 0;
  var ads = document.body.getAttribute('data-ads') || '';
  window.dataLayer = window.dataLayer || [];
  function gtag() { window.dataLayer.push(arguments); }
  if (ads) { gtag('js', new Date()); if (ads.indexOf('GTM-') !== 0) gtag('config', ads.split('/')[0]); }
  var KEY = 'vitrina-alta';
  function store(fn) { try { return fn(window.sessionStorage); } catch (e) { return null; } }
  function esc(t) { var d = document.createElement('div'); d.textContent = t == null ? '' : String(t); return d.innerHTML; }
  var ptxt = document.getElementById('ptxt'), ferr = document.getElementById('ferr'), btn = document.getElementById('crear');
  function chip() {
    ptxt.innerHTML = plan ? 'Plan elegido: <b>' + esc(plan.name) + ' · ' + (period === 'anual' ? 'Anual' : 'Mensual') + '</b>' + (trial > 0 ? ' · ' + trial + ' días gratis' : '')
      : (trial > 0 ? 'Prueba gratis de <b>' + trial + ' días</b>, con todo incluido' : 'Prueba gratis, con todo incluido');
    var a = document.querySelector('#pchip a'); if (a) a.textContent = plan ? 'Cambiar' : 'Elegir plan';
  }
  document.addEventListener('vitrina-prueba', function (e) {
    trial = e.detail.trialDays || 0;
    document.querySelectorAll('.dias').forEach(function (x) { x.textContent = trial > 0 ? trial + ' días gratis' : 'Prueba gratis'; });
    chip();
  });
  document.addEventListener('vitrina-plan', function (e) { plan = e.detail; period = e.detail.period; trial = e.detail.trialDays || trial; fit(); chip(); });
  // Una farmacia, un lavadero o un centro de masajes usa los planes de su tipo: si el plan elegido es de otro, se quita
  // y la cuenta empieza con el recomendado de su tipo.
  function kindOf(t) { return t === 'PHARMACY' || t === 'CARWASH' || t === 'SPA' ? t : 'GENERAL'; }
  function fit() { var t = form.elements.type; if (plan && t && t.value && (plan.kind || 'GENERAL') !== kindOf(t.value)) plan = null; }
  if (form.elements.type) form.elements.type.addEventListener('change', function () { fit(); chip(); });
  var ver = document.getElementById('ver'), pw = document.getElementById('r-password');
  if (ver) ver.addEventListener('click', function () { var t = pw.type === 'password'; pw.type = t ? 'text' : 'password'; ver.textContent = t ? 'Ocultar' : 'Ver'; });
  function clear() { form.querySelectorAll('.f.err').forEach(function (f) { f.classList.remove('err'); }); ferr.classList.remove('on'); }
  function err(field, msg) {
    var f = field && form.querySelector('.f[data-f="' + field + '"]');
    if (f) { f.classList.add('err'); f.querySelector('small.e').textContent = msg; var i = f.querySelector('input,select'); if (i) i.focus(); }
    else { ferr.textContent = msg; ferr.classList.add('on'); }
  }
  form.querySelectorAll('input,select').forEach(function (i) {
    i.addEventListener('input', function () { var f = i.closest('.f'); if (f) f.classList.remove('err'); });
  });
  function platform() {
    var ua = navigator.userAgent || '';
    if (/Android/i.test(ua)) return 'android';
    if (/iPhone|iPad|iPod/i.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1)) return 'ios';
    if (/Macintosh|Mac OS X/.test(ua)) return 'mac-apple';
    return 'windows';
  }
  var names = { android: 'Android', windows: 'Windows', 'mac-apple': 'Mac (Apple)', 'mac-intel': 'Mac (Intel)' };
  var icons = { android: '▶ ', windows: '⊞ ', 'mac-apple': ' ', 'mac-intel': ' ' };
  var seen = { android: 'Vimos que estás en un celular Android.', windows: 'Vimos que estás en Windows.', 'mac-apple': 'Vimos que estás en una Mac. Si es una Mac con Intel, usa el botón de abajo.' };
  function link(k, cls) { return '<a' + (cls ? ' class="' + cls + '"' : '') + ' href="/sitio/descargar/' + k + '">' + icons[k] + (cls ? 'Descargar para ' : '') + names[k] + '</a>'; }
  function done(d) {
    var k = platform(), all = ['android', 'windows', 'mac-apple', 'mac-intel'];
    var others = all.filter(function (x) { return x !== k; }).map(function (x) { return link(x); }).join('');
    var dl = k === 'ios' ? '<small>Vitrina POS todavía no está para iPhone. Descárgala en tu computadora o en un celular Android:</small><div class="dl"><div class="others">' + all.map(function (x) { return link(x); }).join('') + '</div></div>'
      : '<small>' + seen[k] + '</small><div class="dl">' + link(k, 'main') + '<div class="others">' + others + '</div></div>';
    var until = d.until ? new Date(d.until).toLocaleDateString('es-DO', { day: 'numeric', month: 'long' }) : '';
    var wa = document.querySelector('#contacto a[href^="https://wa.me/"]');
    card.classList.add('ok1');
    card.innerHTML = '<div class="big">✓</div><h3>¡Listo, ' + esc(d.name) + '! Tu cuenta está creada</h3>' +
      '<p><b>' + esc(d.business) + '</b>' + (d.plan ? ' · Plan ' + esc(d.plan) : '') + (until ? ' · gratis hasta el ' + esc(until) : '') + '</p>' +
      '<div class="mail">✉️<span>Te enviamos un correo a <b>' + esc(d.email) + '</b> con los enlaces de descarga y los pasos para entrar.</span></div>' +
      '<ol class="lst"><li><div class="n">1</div><div><b>Descarga Vitrina POS</b>' + dl + '</div></li>' +
      '<li><div class="n">2</div><div><b>Abre la app y toca "Ya tengo cuenta: entrar"</b><small>Entra con tu correo y tu contraseña.</small><div class="who"><span>Correo</span><b>' + esc(d.email) + '</b></div></div></li>' +
      '<li><div class="n">3</div><div><b>Agrega tus productos y empieza a vender</b><small>Puedes importarlos desde Excel.</small></div></li></ol>' +
      (wa ? '<a class="wa" href="' + esc(wa.getAttribute('href')) + '" target="_blank" rel="noopener">💬 ¿Te ayudamos a empezar? Escríbenos por WhatsApp</a>' : '');
    card.scrollIntoView({ behavior: 'smooth', block: 'start' });
    if (ads) { gtag('event', 'submit_lead_form'); if (ads.indexOf('/') > 0) gtag('event', 'conversion', { send_to: ads }); }
  }
  // La cuenta ya se creó: se muestra en /sitio/cuenta-creada (una página propia para que Google Ads cuente solo los registros).
  if (/\/cuenta-creada\/?$/.test(location.pathname)) {
    var saved = store(function (st) { var t = st.getItem(KEY); st.removeItem(KEY); return t; });
    var d0 = null; try { d0 = saved ? JSON.parse(saved) : null; } catch (e) { d0 = null; }
    if (d0) setTimeout(function () { done(d0); }, 50);
    else history.replaceState(null, '', '/sitio#empezar');
  }
  form.addEventListener('submit', function (e) {
    e.preventDefault(); clear();
    var v = function (n) { return (form.elements[n].value || '').trim(); };
    var body = { name: v('name'), business: v('business'), type: v('type'), whatsapp: v('whatsapp'), email: v('email'), password: form.elements.password.value,
      pin: v('pin'), plan: plan ? plan.id : '', period: period, accept: form.elements.accept.checked, web: v('web'), ms: Date.now() - t0 };
    var need = [['name', 'Escribe tu nombre'], ['business', 'Escribe el nombre del negocio'], ['type', 'Elige el tipo de negocio'], ['whatsapp', 'Escribe tu WhatsApp'],
      ['email', 'Escribe tu correo'], ['password', 'Escribe una contraseña'], ['pin', 'Escribe un PIN de 4 a 6 números']];
    for (var i = 0; i < need.length; i++) if (!body[need[i][0]]) return err(need[i][0], need[i][1]);
    if (!body.accept) return err('accept', 'Para crear la cuenta acepta los términos y la política de privacidad');
    btn.disabled = true; btn.textContent = 'Creando tu cuenta…';
    fetch('/sitio/registro', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
      .then(function (r) { return r.json().catch(function () { return { error: 'No se pudo crear la cuenta. Inténtalo de nuevo.' }; }); })
      .then(function (d) {
        if (d && d.ok) {
          // Se pasa a /sitio/cuenta-creada; si el navegador no deja guardar, se muestra aquí mismo.
          if (store(function (st) { st.setItem(KEY, JSON.stringify(d)); return true; })) { location.assign('/sitio/cuenta-creada#empezar'); return; }
          return done(d);
        }
        err(d.field, d.error || 'No se pudo crear la cuenta. Inténtalo de nuevo.');
        // El correo ya tiene cuenta: "Ya tienes cuenta: entra a Mi cuenta" con el enlace (el correo ya puesto).
        var se = d.login && form.querySelector('.f[data-f="email"] small.e');
        if (se) { se.textContent = 'Ya tienes cuenta: '; var a = document.createElement('a'); a.href = d.login; a.textContent = 'entra a Mi cuenta'; se.appendChild(a); }
        btn.disabled = false; btn.textContent = 'Crear mi cuenta gratis →';
      })
      .catch(function () { err('', 'No hay conexión. Revisa tu internet y vuelve a intentarlo.'); btn.disabled = false; btn.textContent = 'Crear mi cuenta gratis →'; });
  });
})();

// Plantillas (/sitio/plantillas → "Abrir en Vitrina"): el formulario llega con el tipo de negocio elegido y dice qué lista se carga en la app.
(function () {
  var q = /[?&]plantilla=([a-z]+)/.exec(location.search), sel = document.getElementById('r-type');
  if (!q || !sel) return;
  var t = {
    colmado: ['COLMADO', 'Colmado y minimarket'], supermercado: ['SUPER', 'Supermercado'], ferreteria: ['HARDWARE', 'Ferretería'],
    farmacia: ['PHARMACY', 'Farmacia'], celulares: ['PHONES', 'Celulares y accesorios'], taller: ['REPAIR', 'Repuestos de taller'],
    ropa: ['CLOTHES', 'Ropa y calzado'], belleza: ['SPA', 'Belleza y salón'], lavadero: ['CARWASH', 'Productos para vehículos'],
    licoreria: ['OTHER', 'Licorería / drink'], repuestos: ['OTHER', 'Repuestos de motor'], agropecuaria: ['OTHER', 'Agropecuaria y mascotas'],
    libreria: ['OTHER', 'Librería y papelería'], panaderia: ['OTHER', 'Panadería y repostería'], electrodomesticos: ['OTHER', 'Electrodomésticos'],
    bazar: ['OTHER', 'Bazar y regalos']
  }[q[1]];
  if (!t) return;
  sel.value = t[0];
  var chip = document.getElementById('pchip');
  if (chip && !document.getElementById('tmsg')) {
    var d = document.createElement('div'); d.className = 'tmsg'; d.id = 'tmsg';
    d.innerHTML = t[0] === 'OTHER'
      ? 'Al entrar a la app, en <b>Inicio</b> toca <b>Catálogo listo</b> y, en <b>¿Qué vendes?</b>, elige <b>' + t[1] + '</b>.'
      : 'Al entrar a la app, en <b>Inicio</b> toca <b>Catálogo listo</b>: la lista de <b>' + t[1] + '</b> ya sale elegida.';
    chip.parentNode.insertBefore(d, chip.nextSibling);
  }
})();
