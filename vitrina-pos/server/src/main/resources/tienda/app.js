// Vitrina Pedidos: la app de los clientes. Sin nada de afuera; los datos vienen de /v1/tienda/<enlace>/… y /v1/clientes/…
// Fase 1, la página de cada negocio (/pedidos/t/<enlace>; el enlace corto …/t/<enlace> lleva aquí): la tienda, el carrito
// (#carrito), confirmar (#pagar), el seguimiento (/pedidos/t/<enlace>/p/<clave>) y privacidad, términos y ayuda.
// Fase 2, la app (/pedidos): Inicio (favoritos, donde has pedido y "Pide otra vez"), Buscar, Mis pedidos y Cuenta (entrar,
// crear cuenta, confirmar el correo, direcciones, "Lo que guardamos de ti" con su PDF, borrar la cuenta). Se instala desde el navegador.
// Fase 3: el directorio de los negocios en Inicio y Buscar (categorías, "Abiertos ahora", "Te llevan a <sector>" y buscar
// productos), "Tarjeta ahora" (/pedidos/t/<enlace>/pago/<clave> es el resultado), "Usar mis puntos", "Con este pedido ganas N puntos"
// y el fiao de los clientes vinculados.
// El diseño nuevo: saludo y "Entregar en" arriba, la oferta destacada, categorías grandes, la hoja de cada producto, el
// carrito con "Si algo se acabó", confirmar con pasos y tarjetas, el seguimiento con la hora de llegada y Mi cuenta con los puntos.
// Temporadas: en las fechas que programa el dueño de Vitrina POS (Navidad, Día de las Madres…) se visten Inicio, la página del
// negocio con "Ver carrito", el carrito y el seguimiento; se quitan solas al terminar (ver "Temporadas" más abajo).
// Atrás y quedar donde estabas: las pestañas no se apilan, atrás vuelve un paso, salir pide pulsar atrás dos veces y al volver
// cada lista queda donde estaba (ver "Atrás y quedar donde estabas" más abajo).
(function () {
  'use strict';
  // Todo vive dentro de /pedidos (Inicio y /pedidos/t/<enlace>): así la app instalada no se queda con las otras páginas del
  // dominio (la guía, el sitio…). Los enlaces cortos …/t/<enlace> (WhatsApp, los QR impresos) el servidor los manda aquí;
  // si una página vieja guardada abre …/t/… igual, se pasa a la dirección nueva.
  var parts = location.pathname.split('/').filter(Boolean); // ["pedidos"] o ["pedidos", "t", slug, ...]
  if (parts[0] === 't') { location.replace('/pedidos' + location.pathname + location.search + location.hash); return; }
  if (parts[0] === 'pedidos') parts = parts.slice(1); // [] (Inicio) o ["t", slug, ...]
  var T = '/pedidos/t/'; // la página de cada negocio dentro de la app
  var inApp = parts[0] !== 't';
  var slug = inApp ? '' : (parts[1] || '').toLowerCase();
  var api = '/v1/tienda/' + encodeURIComponent(slug);
  var app = document.getElementById('app');
  var nav = document.getElementById('nav');
  var shop = null, quote = null, quoteKey = '', status = null, pollTimer = null, featTimer = null, busy = false, lastErr = '';
  var tab = 'ALL', search = '';
  var viewSaved = null; // lo que tenía la pantalla al volver a ella (ver "Atrás y quedar donde estabas")
  var mineInfo = null; // fase 3: la cuenta en este negocio (vinculada, puntos, fiao)
  var dirState = sget('dir') || { cat: '', open: false }; // el filtro del directorio (se queda en esta pestaña)
  var sheet = null; // la hoja del producto abierta: { id, q, other, note }
  var KEY = 'vp.' + slug;
  function load(k, d) { try { var v = localStorage.getItem(KEY + '.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  function save(k, v) { try { localStorage.setItem(KEY + '.' + k, JSON.stringify(v)); } catch (e) { } }
  // Lo de la cuenta y la app va en llaves comunes (no por negocio).
  function gload(k, d) { try { var v = localStorage.getItem('vp:' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  function gsave(k, v) { try { if (v == null) localStorage.removeItem('vp:' + k); else localStorage.setItem('vp:' + k, JSON.stringify(v)); } catch (e) { } }
  function sget(k) { try { var v = sessionStorage.getItem('vp:' + k); return v ? JSON.parse(v) : null; } catch (e) { return null; } }
  function sset(k, v) { try { if (v == null) sessionStorage.removeItem('vp:' + k); else sessionStorage.setItem('vp:' + k, JSON.stringify(v)); } catch (e) { } }

  var cart = load('cart', {}); // id -> qty
  var notes = load('notes', {}); // id -> la nota para la tienda de ese producto ("Picado en presas, sin pellejo")
  var NOTE_MAX = 120;
  var form = Object.assign({ name: '', phone: '', address: '', reference: '', zone: '', remember: true }, load('form', {}) || {});
  var extra = { ifMissing: 'CAMBIAR', note: '', pay: '', changeFor: '', rnc: false, rncNum: '', rncName: '', lat: null, lng: null, photo: '', photoUrl: '', website: '',
    addr: null, otherAddr: false, saveAddr: true, saveLabel: 'Casa', editWho: false };
  // "Repetir pedido": "Si algo se acabó" y la nota para el negocio como la última vez (una sola vez, al abrir el carrito repetido).
  (function () {
    var r = sget('repetir.' + slug); if (!r || !r.extra) return;
    if (r.extra.ifMissing) extra.ifMissing = r.extra.ifMissing;
    if (r.extra.note) extra.note = r.extra.note;
    delete r.extra; sset('repetir.' + slug, r);
  })();

  // La sesión de la cuenta (la ficha la da el servidor; aquí solo se guarda para mandarla).
  var token = gload('ses', '');
  var me = token ? gload('me', null) : null;

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  var curSym = 'RD$';
  function sym() { return (shop && shop.currency) || (status && status.currency) || curSym; }
  function group(n) { return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ','); }
  function money(c) { var neg = c < 0; c = Math.abs(Math.round(c)); return (neg ? '−' : '') + sym() + group(Math.floor(c / 100)) + '.' + String(c % 100).padStart(2, '0'); }
  function whole(c) { return Math.round(c) % 100 === 0 ? (c < 0 ? '−' : '') + sym() + group(Math.abs(Math.round(c / 100))) : money(c); }
  function plain(c) { return group(Math.floor(Math.round(c) / 100)) + (Math.round(c) % 100 ? '.' + String(Math.round(c) % 100).padStart(2, '0') : ''); }
  function qtyText(q) { return (Math.round(q * 1000) / 1000).toString(); }
  // Un aviso a la vez: el nuevo reemplaza al anterior (antes quedaban uno encima del otro y se veía doble).
  function toast(t, ms) {
    document.querySelectorAll('.toast').forEach(function (o) { o.remove(); });
    var d = document.createElement('div'); d.className = 'toast'; d.textContent = t; document.body.appendChild(d);
    setTimeout(function () { d.remove(); }, ms || 2800);
  }
  function when(ms) { try { return new Date(ms).toLocaleString('es-DO', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' }); } catch (e) { return ''; } }
  function day(ms) { try { return new Date(ms).toLocaleDateString('es-DO', { day: 'numeric', month: 'short' }).replace('.', ''); } catch (e) { return ''; } }
  /** "hace 2 días", "ayer", "hace 3 horas". */
  function ago(ms) {
    var m = Math.max(0, Math.round((Date.now() - ms) / 60000));
    if (m < 60) return m <= 1 ? 'hace un momento' : 'hace ' + m + ' min';
    var h = Math.round(m / 60); if (h < 24) return 'hace ' + h + (h === 1 ? ' hora' : ' horas');
    var d = Math.round(h / 24); return d === 1 ? 'ayer' : 'hace ' + d + ' días';
  }
  function initials(n) { return String(n || '?').split(' ').filter(Boolean).slice(0, 2).map(function (w) { return w.charAt(0).toUpperCase(); }).join('') || '?'; }
  function greet() { var h = new Date().getHours(); return h >= 5 && h < 12 ? 'Buenos días' : h >= 12 && h < 19 ? 'Buenas tardes' : 'Buenas noches'; }
  function arts(n) { return n + ' ' + (n === 1 ? 'artículo' : 'artículos'); }

  // ---------- Colores y dibujos (sin fotos de los negocios: el color y el dibujo de su categoría) ----------
  var CAT = {
    COLMADO: { soft: '#FFF0E2', grad: 'linear-gradient(120deg,#FFE3CF,#FFF4EA)', art: '🥖🥚🧃', e: '🏪' },
    SUPER: { soft: '#E7F5EE', grad: 'linear-gradient(120deg,#D3EEE2,#EFF8F3)', art: '🛒🍎🥫', e: '🛒' },
    PHARMACY: { soft: '#FDEBEE', grad: 'linear-gradient(120deg,#FBD8E0,#FEF1F4)', art: '💊🩹🧴', e: '💊' },
    HARDWARE: { soft: '#EEF0FB', grad: 'linear-gradient(120deg,#DCE1F7,#F2F4FD)', art: '🔧🔩🪣', e: '🔧' },
    BAKERY: { soft: '#F7ECD5', grad: 'linear-gradient(120deg,#F2E0BC,#FBF5E8)', art: '🥖🥐🍞', e: '🥖' },
  };
  var CAT0 = { soft: '#EEF2F0', grad: 'linear-gradient(120deg,#E1E9E5,#F4F7F5)', art: '🛍️', e: '🏬' };
  function cat(c) { return CAT[c] || CAT0; }
  var PASTEL = ['#F4F7EA', '#F2F5F8', '#FDF1EC', '#EEF4FD', '#FFF5E6', '#F4EFFB', '#EAF6F1', '#FDEFF3'];
  function pastel(seed) { var h = 0, s = String(seed); for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0; return PASTEL[Math.abs(h) % PASTEL.length]; }

  function call(method, url, body, raw) {
    var o = { method: method, headers: {} };
    if (token) o.headers.Authorization = 'Bearer ' + token;
    if (body !== undefined) {
      if (raw) { o.body = body; o.headers['Content-Type'] = 'application/octet-stream'; }
      else { o.body = JSON.stringify(body); o.headers['Content-Type'] = 'application/json'; }
    }
    return fetch(url, o).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (j) {
        if (!r.ok) {
          // La sesión venció o se cerró en otro lado: se sale aquí también.
          if (r.status === 401 && token && url.indexOf('/v1/clientes/') === 0 && url.indexOf('/entrar') < 0 && url.indexOf('/borrar') < 0) setSession('', null);
          var e = new Error(j.error || 'No se pudo. Revisa tu internet e inténtalo otra vez.'); e.status = r.status; throw e;
        }
        return j;
      });
    }, function () { throw new Error('No hay internet. Revisa tu conexión e inténtalo otra vez.'); });
  }
  function req(method, path, body, raw) { return call(method, api + path, body, raw); }
  function cli(method, path, body) { return call(method, '/v1/clientes' + path, body === undefined && method === 'POST' ? {} : body); }

  function setSession(t, m) { token = t || ''; me = t ? m : null; gsave('ses', token || null); gsave('me', me); if (!t) gsave('push.cuenta', null); }
  function setMe(m) { me = m; gsave('me', m); }
  function refreshMe() { if (!token) return Promise.resolve(null); return cli('GET', '/yo').then(function (m) { setMe(m); return m; }, function () { return me; }); }
  function isFav(s) { return !!(me && me.favorites && me.favorites.indexOf(s) >= 0); }
  /** La dirección elegida en "Entregar en" (o la primera guardada). */
  function curAddress() {
    var list = (me && me.addresses) || []; if (!list.length) return null;
    var id = gload('addr', null);
    return list.filter(function (a) { return a.id === id; })[0] || list[0];
  }

  // Los negocios que abrió en este celular (para Inicio sin cuenta).
  function visit(s) { var v = gload('visitados', []).filter(function (x) { return x !== s; }); v.unshift(s); gsave('visitados', v.slice(0, 12)); }

  // ---------- Instalar la app ----------
  var installEvt = null;
  window.addEventListener('beforeinstallprompt', function (e) { e.preventDefault(); installEvt = e; var b = document.getElementById('install'); if (b) b.outerHTML = installCard(); });
  function isIOS() { return /iPhone|iPad|iPod/.test(navigator.userAgent); }
  // Dentro de la app de Android (la Trusted Web Activity abre con este referrer; se recuerda para toda la visita).
  function inApk() {
    try { if (document.referrer.indexOf('android-app://com.vitrinapos.pedidos') === 0) sessionStorage.setItem('vp_apk', '1'); return sessionStorage.getItem('vp_apk') === '1'; }
    catch (e) { return false; }
  }
  function standalone() { return (window.matchMedia && window.matchMedia('(display-mode: standalone)').matches) || navigator.standalone === true; }
  function installCard(always) {
    if (standalone() || (!always && gload('noinstall', false))) return '<span id="install"></span>';
    var x = always ? '' : '<button class="x" data-a="noinstall" aria-label="No mostrar">✕</button>';
    if (installEvt) return '<div class="card install" id="install">' + x + '<div class="ic">📲</div><div><b>Instala Vitrina Pedidos</b><div class="mut sm">Ábrela desde tu pantalla como una app, más rápido.</div></div>' +
      '<button class="btn sm" data-a="install">Instalar</button></div>';
    if (isIOS()) return '<div class="card install" id="install">' + x + '<div class="ic">📲</div><div><b>Ponla en tu pantalla de inicio</b><div class="mut sm">Toca <b>Compartir</b> <span class="shr">⬆︎</span> abajo y después <b>Agregar a inicio</b>.</div></div></div>';
    if (always) return '<div class="card install" id="install"><div class="ic">📲</div><div><b>Instala Vitrina Pedidos</b><div class="mut sm">En Android: menú ⋮ del navegador → <b>Instalar app</b> (o <b>Agregar a la pantalla principal</b>). En iPhone: <b>Compartir</b> → <b>Agregar a inicio</b>.</div></div></div>';
    return '<span id="install"></span>';
  }
  if ('serviceWorker' in navigator) window.addEventListener('load', function () { navigator.serviceWorker.register('/sw-pedidos.js', { scope: '/pedidos' }).catch(function () { });
    // El de antes cubría todo el dominio (scope "/"): se quita para que no quede guardando páginas que no son de la app.
    if (navigator.serviceWorker.getRegistrations) navigator.serviceWorker.getRegistrations().then(function (rs) { rs.forEach(function (r) { try { if (new URL(r.scope).pathname === '/') r.unregister(); } catch (e) { } }); }, function () { }); });

  // ---------- La barra de abajo: Inicio · Buscar · Mis pedidos · Cuenta ----------
  function showNav(active) {
    document.body.classList.remove('has-bar');
    if (!active) { nav.hidden = true; document.body.classList.remove('has-nav'); return; }
    var items = [['inicio', '🏠', 'Inicio', '/pedidos'], ['buscar', '🔍', 'Buscar', '/pedidos#buscar'], ['pedidos', '🧾', 'Mis pedidos', '/pedidos#pedidos'], ['cuenta', '👤', 'Cuenta', '/pedidos#cuenta']];
    nav.innerHTML = items.map(function (i) { return '<a href="' + i[3] + '" class="' + (i[0] === active ? 'on' : '') + '"><i>' + i[1] + '</i>' + i[2] + '<b></b></a>'; }).join('');
    nav.hidden = false; document.body.classList.add('has-nav');
  }
  /** Sin la barra de abajo: la barra fija con el botón (carrito y confirmar). */
  function barMode() { nav.hidden = true; document.body.classList.remove('has-nav'); document.body.classList.add('has-bar'); }
  nav.addEventListener('click', function (e) {
    var a = e.target.closest('a'); if (!a) return;
    // Las pestañas no se apilan: cambian la de ahora (dentro de /pedidos, sin volver a cargar la página).
    e.preventDefault(); goTab(a.getAttribute('href').replace('/pedidos', ''));
  });

  // ---------- Atrás y quedar donde estabas ----------
  // Cada pantalla es un paso del historial con su estado { vp, id, d: cuántos pasos hay debajo, prev: de dónde vino, g: el guardia }.
  // - Las pestañas de abajo (Inicio, Buscar, Mis pedidos, Cuenta) son iguales entre sí: cambiar de una a otra no suma pasos, así
  //   que atrás desde una pestaña no pasa por las otras: es "salir".
  // - Lo que se abre adentro (una dirección, el carrito, un negocio desde el directorio, la hoja de un producto) suma un paso:
  //   atrás vuelve uno solo. Las flechas ← vuelven al paso de antes si de ahí vino (no apilan otro).
  // - Debajo de la primera pantalla queda un paso "guardia" con la misma dirección: el primer atrás ahí solo avisa "Pulsa atrás
  //   otra vez para salir" y el segundo (antes de 2 segundos) sale de verdad: en Chrome, en la app instalada y en la app de
  //   Android (que muestra esta página y cierra al no quedar pasos). Si no se pulsa otra vez, todo sigue como estaba.
  // - Al volver a una pantalla queda donde estaba: lo bajado, las filas de categorías corridas, la categoría y lo buscado.
  //   Se guarda por paso en esta pestaña (sessionStorage) y se pone otra vez cuando la lista termina de llegar.
  var TOPS = ['', '#buscar', '#pedidos', '#cuenta'];
  var st = null, rendered = '', renderedHref = '', guardTimer = null, fwdFn = null, openFirst = 0;
  function hashOf(h) { return h === '#' ? '' : (h || ''); }
  function cleanPath(p) { return (p || '/').replace(/\/+$/, '') || '/'; }
  function keyNow() { return cleanPath(location.pathname) + hashOf(location.hash); }
  /** La dirección completa de [t] ("" = esta misma sin el #…). */
  function abs(t) { return t === '' || t === '#' ? location.origin + location.pathname + location.search : new URL(t, location.href).href; }
  function keyOf(t) { var u = new URL(abs(t)); return cleanPath(u.pathname) + hashOf(u.hash); }
  function isTopUrl(t) { var u = new URL(abs(t)); return u.origin === location.origin && cleanPath(u.pathname) === '/pedidos' && TOPS.indexOf(hashOf(u.hash)) >= 0; }
  function newId() { return Date.now().toString(36) + Math.random().toString(36).slice(2, 7); }
  function setState(s, url, push) { try { history[push ? 'pushState' : 'replaceState'](s, '', url == null ? location.href : url); } catch (e) { } st = s; }
  function navInit() {
    try { history.scrollRestoration = 'manual'; } catch (e) { }
    var s = history.state, mk = sget('nav'); sset('nav', null);
    if (s && s.vp) { st = s; if (s.g) setState({ vp: 1, id: newId(), d: 1, b: s.b, f: 1 }, null, true); return; }
    var here = cleanPath(location.pathname).toLowerCase();
    // Abierta desde adentro de la app (un negocio del directorio, el seguimiento…): un paso más encima del de antes.
    if (mk && !mk.g && mk.to === here && Date.now() - mk.at < 30000) { setState({ vp: 1, id: newId(), d: mk.d, prev: mk.prev, b: mk.b, f: mk.d }); return; }
    // La primera pantalla (el ícono, un enlace de WhatsApp, un QR): el guardia debajo y esta encima.
    setState({ vp: 1, id: newId(), d: 0, g: 1, b: here });
    setState({ vp: 1, id: newId(), d: 1, b: here, f: 1 }, null, true);
  }
  /** La profundidad de la página principal del negocio (para volver a ella después de pedir). */
  function mainD() { return !inApp && !parts[2] && !hashOf(location.hash) ? st.d : st.m; }
  /** Va a [url]: "push" suma un paso; "replace" cambia el de ahora. */
  function goUrl(url, mode) {
    var u = new URL(abs(url));
    if (u.origin !== location.origin || !st) { location.href = u.href; return; }
    if (st.g) { fwdFn = function () { goUrl(url, mode); }; history.forward(); setTimeout(fixFwd, 400); return; }
    var key = cleanPath(u.pathname) + hashOf(u.hash);
    savePos();
    if (cleanPath(u.pathname) === cleanPath(location.pathname) && u.search === location.search) {
      if (mode === 'push' && key === rendered && !st.sheet) { route(); return; } // sin pasos repetidos
      var fromSheet = mode === 'push' && st.sheet; // desde la hoja de abajo: la cambia (atrás no la vuelve a abrir)
      if (fromSheet) closeSheet();
      setState(mode === 'push' ? { vp: 1, id: newId(), d: fromSheet ? st.d : st.d + 1, prev: rendered, b: st.b, f: st.f, m: mainD() }
        : { vp: 1, id: st.id, d: st.d, prev: st.prev, b: st.b, f: st.f, m: st.m }, u.href, mode === 'push' && !fromSheet);
      route();
      return;
    }
    var to = cleanPath(u.pathname).toLowerCase();
    if (mode === 'push') { sset('nav', { to: to, d: st.sheet ? st.d : st.d + 1, prev: rendered, b: st.b, at: Date.now() }); location.href = u.href; return; }
    // Cambiar la primera pantalla por otra página: se cambia también el guardia (sigue habiendo uno solo debajo).
    if (st.d <= 1) { travel(0, { url: u.href, mode: 'guard' }); return; }
    sset('nav', { to: to, d: st.d, prev: st.prev, b: st.b, at: Date.now() }); location.replace(u.href);
  }
  function goHash(h, mode) { goUrl(location.pathname + location.search + (h ? (h.charAt(0) === '#' ? h : '#' + h) : ''), mode); }
  /** Retrocede hasta el paso [d] y ahí hace [then] (aunque sea otra página: se recuerda en esta pestaña). */
  function travel(d, then) {
    var n = st.d - d;
    if (n <= 0) return runPend(then);
    sset('pend', { d: d, url: then.url, mode: then.mode, at: Date.now() });
    history.go(-n);
  }
  function runPend(p) {
    if (p.mode !== 'guard') return goUrl(p.url, p.mode);
    sset('nav', { to: cleanPath(new URL(p.url, location.href).pathname).toLowerCase(), g: 1, at: Date.now() });
    location.replace(p.url);
  }
  function pending() {
    var p = sget('pend'); if (!p) return false;
    sset('pend', null);
    if (!st || st.d !== p.d || Date.now() - p.at > 30000) return false;
    runPend(p); return true;
  }
  /** Una pestaña de abajo: vuelve a la primera pantalla y la cambia (tocar la que ya está abierta la sube al principio). */
  function goTab(h) {
    var url = '/pedidos' + hashOf(h);
    if (!st) { location.href = url; return; }
    if (inApp && st.d === 1 && !st.g && keyOf(url) === rendered) { delete pos[posKey()]; window.scrollTo(0, 0); route(); return; }
    savePos();
    travel(1, { url: url, mode: 'replace' });
  }
  /** La flecha ←: vuelve al paso de antes si de ahí vino ([loose]: si vino de cualquier pantalla de la app); si no, va a [target]. */
  function up(target, loose) {
    if (st && !st.g && st.prev && (st.prev === keyOf(target) || loose)) { history.back(); return; }
    if (isTopUrl(target)) return goTab(hashOf(new URL(abs(target)).hash));
    goUrl(target, 'replace');
  }
  /** Si el paso de encima ya no está (se tocó algo mientras salía el aviso), se vuelve a poner. */
  function fixFwd() {
    if (!st || !st.g) return;
    setState({ vp: 1, id: newId(), d: 1, b: st.b, f: 1 }, null, true);
    if (fwdFn) { var f = fwdFn; fwdFn = null; f(); }
  }
  function atGuard() {
    if (renderedHref) setState(st, renderedHref);
    closeSheet();
    toast('Pulsa atrás otra vez para salir', 2000);
    clearTimeout(guardTimer);
    guardTimer = setTimeout(function () { if (st && st.g) { history.forward(); setTimeout(fixFwd, 400); } }, 2000);
  }
  window.addEventListener('popstate', function (e) {
    var s = e.state;
    if (!s || !s.vp) { s = { vp: 1, id: newId(), d: st ? st.d + 1 : 1, prev: rendered, b: st ? st.b : cleanPath(location.pathname), f: st ? st.f : 1 }; setState(s); }
    st = s;
    if (pending()) return;
    if (fwdFn && !s.g) { var f = fwdFn; fwdFn = null; f(); return; }
    if (s.g) return atGuard();
    clearTimeout(guardTimer);
    var ov = document.getElementById('ov');
    if (ov && !s.sheet) closeSheet();
    else if (s.sheet && !ov) { history.back(); return; } // adelante a una hoja que ya se cerró: se salta
    if (keyNow() !== rendered) route();
  });
  window.addEventListener('hashchange', function () {
    if (keyNow() === rendered) return;
    if (!history.state || !history.state.vp) setState({ vp: 1, id: newId(), d: st ? st.d + 1 : 1, prev: rendered, b: st ? st.b : cleanPath(location.pathname), f: st ? st.f : 1 });
    route();
  });
  window.addEventListener('pageshow', function (e) {
    if (!e.persisted) return;
    // Vuelve guardada en el navegador: si entró o salió de la cuenta mientras, se carga de nuevo; si iba de camino a otra pantalla, sigue.
    st = history.state && history.state.vp ? history.state : st;
    if (gload('ses', '') !== token) { location.reload(); return; }
    pending();
  });
  /** La hoja de abajo (un producto, "Entregar en") es un paso: atrás la cierra. */
  function sheetStep() { if (st && !st.sheet && !st.g) setState({ vp: 1, id: st.id, d: st.d + 1, prev: st.prev, b: st.b, f: st.f, m: st.m, sheet: 1 }, null, true); }
  function dismissSheet() { closeSheet(); if (st && st.sheet) history.back(); }

  // Los enlaces de la app: las pestañas cambian la de ahora; lo demás suma un paso (aunque sea otra página de la app).
  document.addEventListener('click', function (e) {
    if (e.defaultPrevented || e.button || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    var a = e.target.closest('a[href]'); if (!a || a.target || a.hasAttribute('download')) return;
    var u = new URL(a.getAttribute('href'), location.href);
    if (u.origin !== location.origin || cleanPath(u.pathname).indexOf('/pedidos') !== 0) return;
    e.preventDefault();
    if (a.hasAttribute('data-up')) return up(u.href, a.getAttribute('data-up') === 'any');
    if (isTopUrl(u.href)) return goTab(hashOf(u.hash));
    goUrl(u.href, 'push');
  });

  // Dónde estaba cada pantalla: { y, x: las filas corridas, tab y search (el negocio), q (Buscar) }.
  var pos = sget('pos') || {}, restoring = null, posTimer = null;
  var ROWS = '.hscroll,.tabs,.minis,.ptsrow';
  function posKey() { return (st ? st.id : '') + '|' + keyNow(); }
  function rowsX() { var o = {}; Array.prototype.forEach.call(app.querySelectorAll(ROWS), function (r, i) { if (r.scrollLeft > 0) o[i] = r.scrollLeft; }); return o; }
  function setRowsX(o) {
    var rows = app.querySelectorAll(ROWS), ok = true;
    Object.keys(o || {}).forEach(function (i) { var r = rows[i]; if (!r) { ok = false; return; } r.scrollLeft = o[i]; if (Math.abs(r.scrollLeft - o[i]) > 2) ok = false; });
    return ok;
  }
  function viewExtra() {
    if (!inApp && !parts[2] && !hashOf(location.hash)) return { tab: tab, search: search };
    if (inApp && location.hash === '#buscar') { var b = document.getElementById('bq'); return { q: b ? b.value : '' }; }
    return {};
  }
  function savePos() {
    if (restoring || !rendered || rendered !== keyNow() || !st || st.g) return;
    var k = posKey();
    delete pos[k]; pos[k] = Object.assign({ y: Math.round(window.scrollY), x: rowsX() }, viewExtra());
    var ks = Object.keys(pos); if (ks.length > 80) ks.slice(0, ks.length - 80).forEach(function (x) { delete pos[x]; });
    clearTimeout(posTimer); posTimer = setTimeout(flushPos, 300);
  }
  function flushPos() { clearTimeout(posTimer); sset('pos', pos); }
  document.addEventListener('scroll', savePos, { capture: true, passive: true });
  window.addEventListener('pagehide', function () { savePos(); flushPos(); });
  // Volver a ponerla donde estaba: la lista puede llegar después (del servidor), así que se intenta hasta que se pueda.
  var posObs = window.MutationObserver ? new MutationObserver(function () { tryRestore(); }) : null;
  function startRestore(p) {
    stopRestore();
    if (!p) { window.scrollTo(0, 0); return; }
    restoring = { y: p.y || 0, x: p.x || {}, until: Date.now() + 6000 };
    if (posObs) posObs.observe(app, { childList: true, subtree: true });
    restoring.timer = setInterval(tryRestore, 120);
    tryRestore();
  }
  function tryRestore() {
    var r = restoring; if (!r) return;
    var okX = setRowsX(r.x);
    window.scrollTo(0, r.y);
    if ((okX && Math.abs(window.scrollY - r.y) < 2) || Date.now() > r.until) stopRestore();
  }
  function stopRestore() { if (!restoring) return; clearInterval(restoring.timer); restoring = null; if (posObs) posObs.disconnect(); }
  // Si la persona toca o mueve la pantalla, manda ella.
  ['touchstart', 'wheel', 'mousedown', 'keydown'].forEach(function (t) { window.addEventListener(t, stopRestore, { capture: true, passive: true }); });
  /** Dibuja otra vez la misma pantalla sin moverla (ni lo bajado ni las filas de categorías). */
  function keepPlace(fn) { var y = window.scrollY, xs = rowsX(); fn(); setRowsX(xs); if (!restoring) window.scrollTo(0, y); }

  // ---------- Temporadas (Navidad, Día de las Madres…) ----------
  // El dueño de Vitrina POS las programa en su panel con fecha de inicio y de fin; aquí solo se ven si la temporada
  // tiene "Vitrina Pedidos" marcado y está puesta (la misma regla de Seasons.kt: desde la medianoche de RD del día de
  // inicio hasta la medianoche después del día de fin). Se pide a /v1/temporadas (se guarda 10 minutos en esta pestaña)
  // y la página vuelve a mirar la hora de fin: se quita sola a su hora aunque la página se quede abierta. Los adornos van
  // detrás o en una esquina, sin tapar la dirección, el buscador ni los textos. Las ofertas de cada negocio no se tocan.
  var seasons = null, seasonSkew = 0, seasonAt = 0, seasonBusy = false, season = null, seasonKey = '', seasonTimer = null, curView = '';
  var HEXC = /^#[0-9A-Fa-f]{6}$/;
  function seasonNow() { return Date.now() + seasonSkew; }
  function hexRgb(h) { var v = parseInt(h.slice(1), 16); return [(v >> 16) & 255, (v >> 8) & 255, v & 255]; }
  function mixHex(a, b, t) { var x = hexRgb(a), y = hexRgb(b); return '#' + x.map(function (c, i) { return ('0' + Math.round(c + (y[i] - c) * t).toString(16)).slice(-2); }).join(''); }
  function lum(h) { return hexRgb(h).reduce(function (s, c, i) { c /= 255; c = c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); return s + c * [0.2126, 0.7152, 0.0722][i]; }, 0); }
  function okSeason(s) { return s && s.pedidos && ['bg1', 'bg2', 'border', 'btn1', 'btn2'].every(function (k) { return HEXC.test(s[k] || ''); }); }
  function loadSeasons() {
    if (!seasons) { var c = sget('temporadas'); if (c && c.list) { seasons = c.list; seasonSkew = c.skew || 0; seasonAt = c.at || 0; } }
    if (seasons) checkSeason();
    var age = Date.now() - seasonAt;
    if (seasonBusy || (seasons && age >= 0 && age < 600000)) return;
    seasonBusy = true;
    call('GET', '/v1/temporadas').then(function (r) {
      seasonBusy = false;
      seasons = (r.seasons || []).filter(okSeason);
      seasonSkew = r.now ? r.now - Date.now() : 0;
      if (Math.abs(seasonSkew) < 60000) seasonSkew = 0; // el reloj del celular está bien: se usa el suyo
      seasonAt = Date.now();
      sset('temporadas', { list: seasons, skew: seasonSkew, at: seasonAt });
      checkSeason();
    }, function () { seasonBusy = false; seasonAt = Date.now() - 480000; /* sin internet: se vuelve a intentar en 2 minutos */ });
  }
  /** ¿Cuál está puesta ahora? Si cambió (empezó, terminó o la cambiaron), viste o desviste la vista de una vez. */
  function checkSeason() {
    clearTimeout(seasonTimer);
    var now = seasonNow(), list = seasons || [];
    var act = list.filter(function (s) { return now >= s.start && now < s.end; })[0] || null;
    var key = act ? JSON.stringify(act) : '';
    if (key !== seasonKey) { seasonKey = key; season = act; decorate(curView); }
    // La próxima hora en que algo cambia (el fin de la puesta o el inicio de la siguiente).
    var next = Infinity;
    list.forEach(function (s) { if (s.start > now) next = Math.min(next, s.start); if (s.end > now) next = Math.min(next, s.end); });
    if (next < Infinity) seasonTimer = setTimeout(checkSeason, Math.max(1000, Math.min(next - now + 250, 3600000)));
  }
  document.addEventListener('visibilitychange', function () { if (!document.hidden) { checkSeason(); loadSeasons(); } });

  /** Copitos, destellos o corazones muy suaves (siempre en el mismo lugar, sin moverse). */
  function seasonParticles(s, n) {
    var kind = s.particle, col = HEXC.test(s.particleColor || '') ? s.particleColor : '#FFFFFF';
    if (kind !== 'snow' && kind !== 'sparks' && kind !== 'hearts') return '';
    var ch = kind === 'snow' ? '✻' : kind === 'hearts' ? '♥' : '✦';
    var op = kind === 'snow' ? 0.22 : kind === 'hearts' ? 0.25 : col.toUpperCase() === '#FFFFFF' ? 0.3 : 0.55;
    var out = '';
    for (var i = 0; i < n; i++) {
      var r = function (k) { var v = Math.sin(i * 12.9898 + k * 78.233 + n) * 43758.5453; return v - Math.floor(v); };
      out += '<text x="' + (r(1) * 100).toFixed(1) + '%" y="' + (4 + r(2) * 92).toFixed(1) + '%" font-size="' + Math.round(kind === 'snow' ? 6 + r(3) * 7 : 7 + r(3) * 6) + '" fill="' + col + '" opacity="' + op + '">' + ch + '</text>';
    }
    return '<svg class="ssn ssn-pt" aria-hidden="true">' + out + '</svg>';
  }
  /** La rama de pino con bolitas (Navidad). */
  function seasonBranch(w, style) {
    var twigs = '';
    for (var i = 0; i < 11; i++) { var x = 148 - i * 10.5, y = 6 + i * 0.9; twigs += '<path d="M' + x + ' ' + y + ' l-7 -6 M' + x + ' ' + y + ' l-6 7 M' + x + ' ' + y + ' l-9 1" stroke="#3E8A4B" stroke-width="2.2" stroke-linecap="round"/>'; }
    return '<svg class="ssn ssn-orn" aria-hidden="true" width="' + w + '" height="' + Math.round(w * 0.62) + '" viewBox="0 0 150 93" style="' + style + '">' +
      '<path d="M150 6 C110 10 80 4 40 16" stroke="#2E6B3A" stroke-width="4" fill="none"/>' + twigs +
      '<line x1="118" y1="8" x2="118" y2="40" stroke="#E9C46A" stroke-width="1"/><circle cx="118" cy="46" r="7" fill="#C1272D"/><circle cx="116" cy="44" r="2" fill="#fff" opacity=".6"/>' +
      '<line x1="88" y1="9" x2="88" y2="28" stroke="#E9C46A" stroke-width="1"/><circle cx="88" cy="33" r="5.5" fill="#E9C46A"/><circle cx="86.5" cy="31.5" r="1.6" fill="#fff" opacity=".7"/>' +
      '<line x1="62" y1="12" x2="62" y2="52" stroke="#E9C46A" stroke-width="1"/><circle cx="62" cy="58" r="6" fill="#C1272D"/><circle cx="60.5" cy="56.5" r="1.8" fill="#fff" opacity=".6"/></svg>';
  }
  var BOW = '<svg class="ssn ssn-bow" aria-hidden="true" width="34" height="26" viewBox="0 0 34 26"><path d="M17 13 C8 2 1 6 3 12 C5 18 12 16 17 13 Z" fill="#E9C46A"/><path d="M17 13 C26 2 33 6 31 12 C29 18 22 16 17 13 Z" fill="#E9C46A"/>' +
    '<path d="M15 13 l-5 12 l4 -2 l3 3 Z M19 13 l5 12 l-4 -2 l-3 3 Z" fill="#D4A63E"/><circle cx="17" cy="13" r="3.2" fill="#C99A2E"/></svg>';
  function seasonLights() {
    var w = 372, c = ['#E63946', '#F4C542', '#2A9D8F', '#F4A261', '#5DADE2'];
    var s = '<path d="M0 6 Q' + w / 8 + ' 18 ' + w / 4 + ' 6 T' + w / 2 + ' 6 T' + w * 3 / 4 + ' 6 T' + w + ' 6" stroke="#2b3a35" stroke-width="1.2" fill="none" opacity=".55"/>';
    for (var i = 0; i < 14; i++) {
      var x = 12 + i * (w - 24) / 13, y = 6 + (Math.sin((x / w) * Math.PI * 4) * -1 + 1) * 6;
      s += '<ellipse cx="' + x.toFixed(1) + '" cy="' + (y + 5).toFixed(1) + '" rx="3.2" ry="4.6" fill="' + c[i % 5] + '"/><circle cx="' + x.toFixed(1) + '" cy="' + (y + 5).toFixed(1) + '" r="7" fill="' + c[i % 5] + '" opacity=".18"/>';
    }
    return '<svg class="ssn ssn-lights" aria-hidden="true" width="100%" height="24" viewBox="0 0 ' + w + ' 24" preserveAspectRatio="none">' + s + '</svg>';
  }
  /** El adorno de la esquina. [where]: "home" (arriba en Inicio), "shop" (la cabecera del negocio) o "hero" (el seguimiento). */
  function seasonCorner(s, where) {
    var pos = { home: 'top:calc(58px + env(safe-area-inset-top));right:16px', shop: 'right:18px;bottom:44px', hero: 'top:10px;right:12px' }[where];
    // La rama sale de detrás del círculo de la cuenta (o de "Entrar") en Inicio, y debajo de los botones en la del negocio.
    if (s.corner === 'branch') return seasonBranch(where === 'hero' ? 110 : where === 'home' ? 120 : 130,
      where === 'shop' ? 'top:calc(52px + env(safe-area-inset-top));right:0' : where === 'home' ? 'top:env(safe-area-inset-top);right:' + (token ? 44 : 80) + 'px' : 'top:0;right:0');
    if (s.corner === 'flag') return '<span class="ssn ssn-flag"></span>';
    if (s.corner === 'badge') return '<span class="ssn ssn-orn ssn-badge" style="' + pos + '">OFERTAS</span>';
    if (s.corner === 'image' && s.image && s.image.indexOf('/v1/temporadas/') === 0) return '<img class="ssn ssn-orn" alt="" src="' + esc(s.image) + '" style="' + pos + ';height:' + (where === 'shop' ? 52 : where === 'home' ? 40 : 32) + 'px">';
    var e = s.emoji || s.icon;
    return e ? '<span class="ssn ssn-orn" style="' + pos + ';font-size:' + (where === 'shop' ? 46 : where === 'home' ? 30 : 26) + 'px">' + esc(e) + '</span>' : '';
  }
  function seasonMsg(s) { return String(s.message || s.name || '').trim(); }
  function seasonIcon(s) { return s.template === 'navidad' ? '🎄' : s.icon || s.emoji || '⭐'; }
  function each(sel, f) { Array.prototype.forEach.call(document.querySelectorAll(sel), f); }
  /** Cambia el texto y guarda el de siempre (vuelve al quitarse la temporada). */
  function retext(el, t) { if (!el) return; if (!el.hasAttribute('data-plain')) el.setAttribute('data-plain', el.textContent); el.textContent = t; }
  function undecorate() {
    var b = document.body;
    b.classList.remove('temporada'); b.removeAttribute('data-temporada');
    each('.ssn', function (e) { e.remove(); });
    each('.ssnd,.ssnc,.ssnb,.ssnp', function (e) { e.classList.remove('ssnd', 'ssnc', 'ssnb', 'ssnp'); });
    each('[data-plain]', function (e) { e.textContent = e.getAttribute('data-plain'); e.removeAttribute('data-plain'); });
  }
  /** Viste la vista que se ve ([v]: "home", "shop", "cart" o "track"; "" = una sin adornos). Sin temporada, la deja como siempre. */
  function decorate(v) {
    undecorate();
    var s = season; if (!s || !v) return;
    var b = document.body, navidad = s.template === 'navidad';
    b.classList.add('temporada'); b.setAttribute('data-temporada', s.template);
    var acc2 = lum(s.border) < 0.7 ? s.border : s.btn1;
    var vars = { '--ssn-bg': 'linear-gradient(135deg,' + s.bg1 + ',' + s.bg2 + ')', '--ssn-btn': 'linear-gradient(120deg,' + s.btn1 + ',' + s.btn2 + ')', '--ssn-acc': s.border, '--ssn-acc2': acc2,
      '--ssn-ink': HEXC.test(s.buttonInk || '') ? s.buttonInk : '#FFFFFF', '--ssn-n': s.btn1, '--ssn-bg1': s.bg1, '--ssn-sh': s.btn2 + '55', '--ssn-line': s.border + '88',
      '--ssn-soft': navidad ? 'linear-gradient(120deg,#FFF6E0,#FDEDEA)' : 'linear-gradient(120deg,' + mixHex(s.bg1, '#ffffff', 0.9) + ',' + mixHex(s.bg2, '#ffffff', 0.93) + ')',
      '--ssn-softb': navidad ? '#F1D9A6' : mixHex(s.bg2, '#ffffff', 0.7) };
    Object.keys(vars).forEach(function (k) { b.style.setProperty(k, vars[k]); });
    var corner = s.corner === 'emoji' || s.corner === 'badge' || s.corner === 'image';
    if (v === 'home') {
      var h = app.querySelector('.homehd'); if (!h) return;
      h.classList.add('ssnd'); if (corner) h.classList.add('ssnp');
      h.insertAdjacentHTML('afterbegin', seasonParticles(s, 16) + seasonCorner(s, 'home'));
      if (navidad) h.insertAdjacentHTML('afterend', '<div class="ssn ssn-gold"></div>');
      // El saludo con el mensaje de la temporada ("Felices fiestas, María ✨"); si es largo, va debajo.
      var msg = seasonMsg(s), first = me && me.name ? me.name.split(' ')[0] : '';
      var short = msg.replace(/^¡\s*/, '').replace(/\s*!$/, '');
      if (msg && short.length <= 24) retext(h.querySelector('.hello'), (first ? short + ', ' + first : msg) + ' ✨');
      else if (msg) retext(h.querySelector('.hello + .mut'), msg);
    } else if (v === 'shop') {
      var sh = app.querySelector('.shead');
      if (sh) { sh.classList.add('ssnd'); sh.insertAdjacentHTML('afterbegin', seasonParticles(s, 14) + seasonCorner(s, 'shop')); }
      var bc = app.querySelector('.bizcard'); if (bc) bc.classList.add('ssnc');
      decorateBar();
    } else if (v === 'cart') {
      var hd = app.querySelector('.hd'); if (!hd) return;
      hd.insertAdjacentHTML('beforebegin', navidad ? seasonLights() : '<span class="ssn ssn-strip' + (s.corner === 'flag' ? ' ssn-flagbar' : '') + '"></span>');
      hd.insertAdjacentHTML('afterend', '<div class="ssn ssn-hi"><span class="e">' + (navidad ? '🎁' : esc(seasonIcon(s))) + '</span><div><b>' + esc(seasonMsg(s)) + '</b> Gracias por comprar en tu barrio.</div></div>');
      var cb = app.querySelector('.actbar .btn');
      if (cb) { cb.classList.add('ssnb'); if (!cb.disabled) cb.insertAdjacentHTML('beforeend', '<span class="ssn"> ✨</span>'); }
    } else if (v === 'track') {
      var hero = app.querySelector('.hero2:not(.bad)');
      if (hero) { hero.classList.add('ssnd'); hero.insertAdjacentHTML('afterbegin', seasonParticles(s, 14) + seasonCorner(s, 'hero')); }
      var m = seasonMsg(s), foot = app.querySelector('.foot');
      if (foot && m) foot.insertAdjacentHTML('beforebegin', '<div class="ssn mut sm center ssn-bye">' + esc(seasonIcon(s)) + ' ' +
        (navidad && m === '¡Felices fiestas!' ? 'Vitrina Pedidos te desea una feliz Navidad' : /^¡/.test(m) ? 'Vitrina Pedidos te desea: ' + esc(m) : esc(m)) + '</div>');
    }
  }
  /** El botón "Ver carrito" del color de la temporada (con el lazo dorado en Navidad). */
  function decorateBar() {
    var s = season, bar = app.querySelector('.cartbar'); if (!s || !bar || curView !== 'shop') return;
    bar.classList.add('ssnb');
    if (s.bow) bar.insertAdjacentHTML('afterbegin', BOW);
  }
  /** Pinta la vista recién dibujada (y la recuerda: si la temporada empieza o se quita con la página abierta, cambia sola). */
  function dress(v) { curView = v; decorate(v); }

  // ---------- Carrito ----------
  function product(id) { if (!shop) return null; for (var i = 0; i < shop.products.length; i++) if (shop.products[i].id == id) return shop.products[i]; return null; }
  function items() { return Object.keys(cart).filter(function (id) { return cart[id] > 0; }).map(function (id) { return { productId: +id, qty: cart[id], note: noteOf(id) }; }); }
  function noteOf(id) { return String(notes[id] || '').replace(/\s+/g, ' ').trim().slice(0, NOTE_MAX); }
  function setNote(id, t) { t = String(t || '').replace(/\s+/g, ' ').trim().slice(0, NOTE_MAX); if (t) notes[id] = t; else delete notes[id]; save('notes', notes); }
  function count() { return items().reduce(function (n, i) { var p = product(i.productId); return n + (p && p.weighed ? 1 : Math.round(i.qty)); }, 0); }
  function estimate() { return items().reduce(function (t, i) { var p = product(i.productId); return t + (p ? Math.round(p.price * i.qty) : 0); }, 0); }
  function step(p) { return p.weighed ? 0.5 : 1; }
  function setQty(id, q) {
    var p = product(id); if (!p) return;
    q = Math.max(0, Math.min(p.max, Math.round(q / step(p)) * step(p)));
    if (q <= 0) { delete cart[id]; if (notes[id]) { delete notes[id]; save('notes', notes); } } else cart[id] = q;
    save('cart', cart); quote = null;
  }
  function addOne(id) { var p = product(id); if (!p) return; setQty(id, (cart[id] || 0) + (cart[id] ? step(p) : 1)); }
  function cleanCart() { Object.keys(cart).forEach(function (id) { if (!product(id)) { delete cart[id]; delete notes[id]; } }); save('cart', cart); save('notes', notes); }
  function emptyCart() { cart = {}; notes = {}; save('cart', cart); save('notes', notes); quote = null; }

  function getQuote(force) {
    // La nota no cambia el precio: cambiarla no vuelve a calcular el carrito.
    var key = JSON.stringify([items().map(function (i) { return [i.productId, i.qty]; }), form.zone]);
    if (!force && quote && key === quoteKey) return Promise.resolve(quote);
    return req('POST', '/cotizar', { items: items(), zone: form.zone || '' }).then(function (q) { quote = q; quoteKey = key; return q; });
  }

  // ---------- Vistas ----------
  function route() {
    clearInterval(pollTimer); clearInterval(featTimer);
    closeSheet();
    lastErr = '';
    curView = ''; undecorate(); loadSeasons();
    // La pantalla que se dibuja; si ya se estuvo en ella (atrás, o la misma pestaña), con lo que tenía y donde estaba.
    rendered = keyNow(); renderedHref = location.href;
    var p = pos[posKey()] || null; viewSaved = p;
    if (!inApp && p && p.tab != null && !parts[2] && !hashOf(location.hash)) { tab = p.tab; search = p.search || ''; }
    startRestore(p);
    if (inApp) return appRoute();
    var view = parts[2] || '';
    if (view === 'p') return showStatus(parts[3] || '');
    if (view === 'pago') return showPayResult((parts[3] || '').toUpperCase());
    if (view === 'privacidad' || view === 'terminos' || view === 'ayuda') return showDoc(view);
    var h = location.hash;
    if (!shop) return loadShop().then(route, function (e) { showNav(null); app.innerHTML = '<div class="empty"><div style="font-size:44px">🏪</div><h2>' + esc(e.message) + '</h2><p class="mut">Pídele al negocio su enlace otra vez.</p><a class="btnl" href="/pedidos">Ir a Vitrina Pedidos</a></div>'; });
    if (h === '#carrito') return showCart();
    if (h === '#pagar') return showCheckout();
    showShop();
    if (openFirst) openFromLink();
  }
  /** Abre la hoja del producto de ?p= (si este negocio lo vende aquí; si no, queda su página) y lo quita de la dirección. */
  function openFromLink() {
    var id = openFirst; openFirst = 0;
    try {
      var u = new URL(location.href); u.searchParams.delete('p');
      history.replaceState(history.state, '', u.pathname + u.search + u.hash);
      renderedHref = location.href;
    } catch (e) { }
    if (product(id)) openSheet(id);
  }

  function loadShop() {
    var qs = null, qp = null; try { var sp = new URLSearchParams(location.search); qs = sp.get('q'); qp = sp.get('p'); } catch (e) { }
    if (qs) search = qs.slice(0, 60);
    // ?p=<producto>: viene de "Pedir este" del catálogo en línea; al abrir la página se abre la hoja de ese producto.
    if (qp && /^\d{1,15}$/.test(qp)) openFirst = +qp;
    return req('GET', '/datos').then(function (s) {
      shop = s; document.title = s.name + ' · Pedidos';
      cleanCart(); visit(s.slug);
      if (s.zones.length && !s.zones.some(function (z) { return z.name === form.zone; })) form.zone = '';
      return loadMine();
    });
  }
  /** Fase 3: si su cuenta está vinculada con este negocio, sus puntos y su fiao disponible. */
  function loadMine() {
    if (!token) { mineInfo = null; return Promise.resolve(); }
    return req('GET', '/mi-cuenta').then(function (m) { mineInfo = m; }, function () { mineInfo = null; });
  }
  /** Los puntos que usa "Usar mis puntos": todos los disponibles sin pasar el total (0 si no llega al mínimo). */
  function pointsFor(total) {
    var m = mineInfo;
    if (!m || !m.linked || !m.pointsOn || !m.pointValue) return 0;
    var pts = Math.min(m.points, Math.floor(total / m.pointValue));
    return pts >= Math.max(1, m.minRedeem) ? pts : 0;
  }

  /** El cartel de la oferta destacada (Inicio: la de un negocio; en su página: la suya). */
  function featBanner(o, own, dots) {
    return '<a class="feat' + (own ? ' own' : '') + '" ' + (own ? '' : 'href="' + T + esc(o.slug) + '"') + '><span class="pill">' + (own ? 'OFERTA' : 'OFERTA DE HOY') + '</span>' +
      '<div class="t">' + esc(o.title) + (own ? '' : ' en ' + esc(o.business)) + '</div>' + (o.text ? '<div class="d">' + esc(o.text) + '</div>' : '') +
      '<div class="e">' + esc(o.emoji || cat(o.category).e) + '</div>' + (dots || '') + '</a>';
  }

  function shopHead() {
    var s = shop;
    var c = cat(s.category);
    var logo = s.logo ? '<img alt="" src="' + esc(s.logo) + '">' : esc(s.initials || '🛒');
    var fav = isFav(s.slug);
    var chips = ['⏱ ' + s.eta, '🛵 ' + (s.zones.length > 1 ? 'desde ' : '') + whole(s.fee), s.minimum > 0 ? 'Mín. ' + whole(s.minimum) : '', s.freeFrom > 0 ? 'Envío gratis desde ' + whole(s.freeFrom) : '']
      .filter(Boolean).map(function (t) { return '<span class="chip">' + esc(t) + '</span>'; }).join('');
    var mine = load('orders', []);
    return '<div class="shead"><div class="bar"><a class="cbtn" href="/pedidos" data-up="any" aria-label="Vitrina Pedidos">←</a><span class="sp"></span>' +
      (s.whatsapp ? '<button class="cbtn" data-a="wa" aria-label="WhatsApp">💬</button>' : '') +
      '<button data-a="fav" class="cbtn fav' + (fav ? ' on' : '') + '" aria-label="' + (fav ? 'Quitar de favoritos' : 'Guardar en favoritos') + '">' + (fav ? '♥' : '♡') + '</button>' +
      '<button class="cbtn" data-a="share" aria-label="Compartir">🔗</button></div><div class="em">' + c.e + '</div></div>' +
      '<div class="card bizcard"><div class="row"><div class="blogo">' + logo + '</div><div style="min-width:0"><div class="bname">' + esc(s.name) + '</div>' +
      '<div class="bopen' + (s.open ? '' : ' no') + '">● ' + esc(s.openText) + '</div></div></div><div class="chips">' + chips + '</div>' +
      (s.methodsText ? '<div class="mut sm" style="margin-top:8px">' + esc(s.methodsText) + '</div>' : '') + '</div>' +
      (!s.open ? '<div class="banner red"><span class="e">🕘</span><div><b>' + esc(s.openText) + '.</b> Puedes ver el catálogo; los pedidos se reciben en el horario: ' + esc(s.hours) + '.</div></div>' : '') +
      (s.busy ? '<div class="banner warn"><span class="e">⏳</span><div>Hay muchos pedidos ahora: el tiempo de entrega es un poco más largo.</div></div>' : '') +
      (s.featuredTitle ? featBanner({ title: s.featuredTitle, text: s.featuredText, category: s.category }, true) : '') +
      (mineInfo && mineInfo.linked && mineInfo.pointsOn && mineInfo.points > 0 ? '<div class="banner pts"><span class="e">⭐</span><div><b>Tienes ' + esc(whole(mineInfo.pointsMoney)) + ' en puntos</b> aquí · úsalos al pagar</div></div>' : '') +
      (!s.guest && !token ? '<div class="banner ok"><span class="e">👤</span><div>' + esc(s.name) + ' recibe pedidos de clientes con cuenta. <a href="/pedidos#entrar" data-back="1">Entra</a> o <a href="/pedidos#crear" data-back="1">crea tu cuenta</a>.</div></div>' : '') +
      (mine.length ? '<div class="banner ok"><span class="e">🧾</span><div>Tu pedido #' + esc(mine[0].number) + ' · <a href="' + T + esc(slug) + '/p/' + esc(mine[0].code) + '">Ver cómo va</a></div></div>' : '');
  }

  /** Las etiquetas de la foto: la oferta (−15%, 2x1…) y "⚖ Por libra". */
  function badges(p) {
    var t = p.badge === 'OFERTA' ? 'Oferta' : String(p.badge || '').replace(' %', '%');
    return (t ? '<span class="pill po">' + esc(t) + '</span>' : '') + (p.weighed ? '<span class="pill pg">⚖ Por ' + esc(p.unit === 'lb' ? 'libra' : p.unit) + '</span>' : '');
  }
  function pimg(p) { return p.photo ? '<img loading="lazy" alt="" src="' + esc(p.photo) + '">' : esc(p.emoji); }
  function stepper(id, q, unit) {
    return '<div class="qty"><button data-a="minus" data-id="' + id + '" aria-label="Menos">−</button><span>' + esc(qtyText(q)) + (unit ? ' ' + esc(unit) : '') + '</span><button data-a="plus" data-id="' + id + '" aria-label="Más">+</button></div>';
  }
  function card(p) {
    var q = cart[p.id] || 0;
    var unit = p.weighed ? '<span class="u">/' + esc(p.unit) + '</span>' : '';
    var ctl = q > 0 ? stepper(p.id, q) : '<button class="add" data-a="add" data-id="' + p.id + '" aria-label="Agregar ' + esc(p.name) + '">+</button>';
    var b = badges(p);
    return '<div class="pc" data-a="sheet" data-id="' + p.id + '"><div class="im" style="background:' + pastel(p.emoji + p.id) + '">' + pimg(p) + (b ? '<span class="bdg">' + b + '</span>' : '') + '</div>' +
      '<div class="nm">' + esc(p.name) + '</div><div class="pr"><b>' + esc(whole(p.price)) + unit + '</b>' +
      (p.price < p.regular ? '<span class="was">' + esc(plain(p.regular)) + '</span>' : '') + ctl + '</div></div>';
  }

  function visible() {
    var s = search.trim().toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '');
    return shop.products.filter(function (p) {
      if (s) return p.name.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').indexOf(s) >= 0;
      if (tab === 'OFERTAS') return p.offer;
      if (tab === 'ALL') return true;
      return String(p.cat) === tab;
    });
  }

  function showShop() {
    var s = shop;
    showNav('inicio');
    var hasOffers = s.products.some(function (p) { return p.offer; });
    if (tab === 'OFERTAS' && !hasOffers) tab = 'ALL';
    var tabs = '<button class="chip' + (tab === 'ALL' ? ' on' : '') + '" data-a="tab" data-t="ALL">Todo</button>' +
      (hasOffers ? '<button class="chip' + (tab === 'OFERTAS' ? ' on' : '') + '" data-a="tab" data-t="OFERTAS">🔥 Ofertas</button>' : '') +
      s.categories.map(function (c) { return '<button class="chip' + (tab === String(c.id) ? ' on' : '') + '" data-a="tab" data-t="' + c.id + '">' + esc(c.name) + '</button>'; }).join('');
    var promos = s.promos.length ? '<div class="banner promo"><span class="e">🏷️</span><div>' + s.promos.map(function (p, i) { return esc(p.icon) + ' ' + (i === 0 ? '<b>' + esc(p.text) + '</b>' : esc(p.text)); }).join(' · ') + '</div></div>' : '';
    app.innerHTML = shopHead() +
      '<label class="search">🔍<input id="q" type="search" placeholder="Buscar en ' + esc(s.name) + '…" value="' + esc(search) + '" autocomplete="off"></label>' +
      '<div class="tabs">' + tabs + '</div>' + promos + '<div class="grid" id="grid"></div>' + footer() + '<div id="bar"></div>';
    renderGrid(); renderBar(); dress('shop');
    document.getElementById('q').addEventListener('input', function (e) { search = e.target.value; renderGrid(); });
  }
  /** Tocar una categoría: la fila no se corre y la pantalla no salta. Si la fila ya iba pegada arriba, queda pegada arriba con los
   *  primeros productos de esa categoría debajo (aunque sean pocos). */
  function pickTab(t) {
    var row = app.querySelector('.tabs'), box = app.querySelector('label.search');
    var stuck = row && box && window.scrollY > 0 && row.getBoundingClientRect().top <= 1;
    var top = stuck ? box.getBoundingClientRect().bottom + window.scrollY + 12 : 0;
    tab = t; search = '';
    keepPlace(showShop);
    if (stuck) { var g = document.getElementById('grid'); if (g) g.style.minHeight = window.innerHeight + 'px'; window.scrollTo(0, top); }
    savePos();
  }
  function renderGrid() {
    var list = visible();
    var g = document.getElementById('grid'); if (!g) return;
    g.innerHTML = list.length ? list.slice(0, 400).map(card).join('') : '<div class="empty" style="grid-column:1/-1">' + (search ? 'No encontramos “' + esc(search) + '”.' : 'No hay productos aquí todavía.') + '</div>';
  }
  function renderBar() {
    var b = document.getElementById('bar'); if (!b) return;
    var n = count();
    b.innerHTML = n ? '<button class="cartbar" data-a="go" data-h="#carrito"><span class="n">' + n + '</span><span>Ver carrito</span><span class="sp"></span><span>' + esc(whole(estimate())) + '</span><span>→</span></button>' : '';
    decorateBar();
  }
  function footer() {
    var base = inApp ? '/pedidos#' : T + esc(slug) + '/';
    return '<div class="foot"><a href="' + base + 'ayuda">Ayuda</a>·<a href="' + base + 'privacidad">Privacidad</a>·<a href="' + base + 'terminos">Términos</a><br><span>Hecho con Vitrina POS</span></div>';
  }

  /** La cabecera con la flecha ←: vuelve a la pantalla de antes (en el carrito y al confirmar, siempre al paso anterior de la compra). */
  function header(title, sub, back, right) {
    var strict = back === '' || back === '#carrito';
    return '<div class="hd">' + (back != null ? '<button class="back" data-a="up" data-h="' + esc(back) + '"' + (strict ? ' data-s="1"' : '') + ' aria-label="Atrás">←</button>' : '') +
      '<div style="min-width:0"><h1>' + esc(title) + '</h1>' + (sub ? '<div class="sub">' + esc(sub) + '</div>' : '') + '</div>' + (right ? '<span class="sp"></span>' + right : '') + '</div>';
  }

  // ---------- La hoja del producto ----------
  function sheetChips(p) {
    var list = p.weighed ? [2, 4, 6] : [1, 2, 3, 6];
    return list.filter(function (v) { return v <= p.max; });
  }
  // Las notas rápidas de la hoja según la categoría del producto (carnes, frutas y vegetales, o la de siempre).
  var NOTE_CHIPS = [
    [/carne|pollo|res\b|cerdo|chuleta|embutido|pescado|marisco|carnicer/, ['Picado en presas', 'Sin pellejo', 'Bien limpio']],
    [/fruta|vegetal|verdura|viveres|legumbre|hortaliza|agricola|platano/, ['Maduro', 'Verde']],
  ];
  function plainText(t) { return String(t || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase(); }
  function noteChips(p) {
    var c = plainText((shop.categories.filter(function (x) { return x.id === p.cat; })[0] || {}).name);
    for (var i = 0; i < NOTE_CHIPS.length; i++) if (NOTE_CHIPS[i][0].test(c)) return NOTE_CHIPS[i][1];
    return ['Bien empacado'];
  }
  /** Una nota rápida se suma a lo escrito: "Picado en presas" + "Sin pellejo" = "Picado en presas, sin pellejo". */
  function addChip(t, chip) {
    t = String(t || '').trim();
    if (plainText(t).indexOf(plainText(chip)) >= 0) return t;
    return (t ? t.replace(/[\s,.;]+$/, '') + ', ' + chip.charAt(0).toLowerCase() + chip.slice(1) : chip).slice(0, NOTE_MAX);
  }
  function openSheet(id, toNote) {
    var p = product(id); if (!p) return;
    var q = cart[id] || (p.weighed ? Math.min(2, p.max) : 1);
    sheet = { id: p.id, q: q, other: sheetChips(p).indexOf(q) < 0, note: notes[p.id] || '' };
    renderSheet(); sheetStep();
    if (toNote) { var n = document.getElementById('snote'); if (n) { n.focus(); n.setSelectionRange(n.value.length, n.value.length); n.scrollIntoView({ block: 'center' }); } }
  }
  function closeSheet() { sheet = null; var o = document.getElementById('ov'); if (o) o.remove(); }
  function renderSheet() {
    var p = sheet && product(sheet.id); if (!p) return closeSheet();
    var o = document.getElementById('ov');
    if (!o) { o = document.createElement('div'); o.id = 'ov'; o.className = 'ov'; document.body.appendChild(o); }
    var catName = (shop.categories.filter(function (c) { return c.id === p.cat; })[0] || {}).name;
    var inCart = cart[p.id] > 0;
    var q = sheet.q;
    var amount = Math.round(p.price * q);
    var b = badges(p);
    o.innerHTML = '<div class="bg" data-a="sheetx"></div><div class="sheet" role="dialog" aria-label="' + esc(p.name) + '"><div class="grab"></div><button class="x" data-a="sheetx" aria-label="Cerrar">✕</button>' +
      '<div class="simg" style="background:' + pastel(p.emoji + p.id) + '">' + pimg(p) + '</div>' +
      '<div class="row" style="margin-top:14px;align-items:flex-start"><div class="st">' + esc(p.name) + '</div><span class="sp"></span><div class="spr">' + esc(whole(p.price)) +
      (p.weighed ? '<span class="u" style="font-size:13px">/' + esc(p.unit) + '</span>' : '') + '</div></div>' +
      '<div class="row" style="margin-top:3px;flex-wrap:wrap;gap:6px"><span class="mut sm">' + esc([catName, shop.name].filter(Boolean).join(' · ')) + '</span>' +
      (p.price < p.regular ? '<span class="was">' + esc(whole(p.regular)) + '</span>' : '') + b + '</div>' +
      (p.weighed ? '<div class="banner info" style="margin-top:12px"><span class="e">⚖️</span><div><b>Se pesa al prepararlo.</b> Pides unas libras y pagas lo que pese de verdad. Te avisamos el total.</div></div>' : '') +
      '<div class="q">' + (p.weighed ? '¿Cuántas ' + (p.unit === 'lb' ? 'libras' : esc(p.unit)) + '?' : '¿Cuántos?') + '</div><div class="chips">' +
      sheetChips(p).map(function (v) { return '<button class="chip' + (!sheet.other && q === v ? ' on' : '') + '" data-a="sq" data-v="' + v + '">' + v + (p.weighed ? ' ' + esc(p.unit) : '') + '</button>'; }).join('') +
      '<button class="chip' + (sheet.other ? ' on' : '') + '" data-a="sother">Otra</button></div>' +
      (sheet.other ? '<div class="other"><div class="qty"><button data-a="sminus" aria-label="Menos">−</button><span>' + esc(qtyText(q)) + (p.weighed ? ' ' + esc(p.unit) : '') + '</span><button data-a="splus" aria-label="Más">+</button></div>' +
        '<span class="mut sm">' + (p.weighed ? 'De media en media ' + esc(p.unit) : 'Hasta ' + esc(qtyText(p.max))) + '</span></div>' : '') +
      '<div class="snote"><label for="snote"><b>Nota para la tienda</b> <span class="mut">(opcional)</span></label>' +
      '<textarea id="snote" rows="2" maxlength="' + NOTE_MAX + '" placeholder="Ej.: ' + esc(noteChips(p)[0].toLowerCase()) + '">' + esc(sheet.note) + '</textarea>' +
      '<div class="nchips">' + noteChips(p).map(function (c) { return '<button class="chip" data-a="snchip" data-v="' + esc(c) + '">' + esc(c) + '</button>'; }).join('') + '</div></div>' +
      '<button class="btn split" data-a="sadd"><span>' + (inCart ? 'Cambiar en el carrito' : 'Agregar al carrito') + '</span><span>' + (p.weighed ? '≈ ' : '') + esc(whole(amount)) + '</span></button>' +
      (inCart ? '<button class="lnk" style="display:block;margin:8px auto 0" data-a="sdel">Quitar del carrito</button>' : '') + '</div>';
    var sn = document.getElementById('snote'); if (sn) sn.addEventListener('input', function () { sheet.note = sn.value; });
  }

  // ---------- El carrito ----------
  function showCart() {
    if (!items().length) { up(''); return; }
    barMode();
    // Con la cuenta: el sector de la dirección elegida en "Entregar en" (para el envío).
    var ca = me && curAddress();
    if (!form.zone && ca && ca.zone && shop.zones.some(function (z) { return z.name === ca.zone; })) form.zone = ca.zone;
    app.innerHTML = header('Tu carrito', shop.name, '') + '<div class="card"><div class="loading" style="padding:20px">Calculando…</div></div>';
    getQuote().then(renderCart, function (e) { app.innerHTML = header('Tu carrito', shop.name, '') + '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function zoneSelect() {
    if (!shop.zones.length) return '';
    return '<label class="f" style="margin-top:0;margin-bottom:10px"><span>¿A qué sector te lo llevamos?</span><select id="zone"><option value="">Elige tu sector…</option>' +
      shop.zones.map(function (z) { return '<option value="' + esc(z.name) + '"' + (z.name === form.zone ? ' selected' : '') + '>' + esc(z.name) + ' · envío ' + esc(whole(z.fee)) + ' · ' + esc(z.eta) + '</option>'; }).join('') + '</select></label>';
  }
  function totals(q) {
    return '<div class="ln"><span class="mut">Productos</span><span>' + esc(whole(q.products - q.savings)) + '</span></div>' +
      '<div class="ln"><span class="mut">Envío' + (q.zone ? ' a ' + esc(q.zone) : '') + '</span><span>' + (q.freeShipping ? '<b class="green">Gratis</b>' : esc(whole(q.fee))) + '</span></div>' +
      (q.taxAdded > 0 ? '<div class="ln"><span class="mut">ITBIS</span><span>' + esc(whole(q.taxAdded)) + '</span></div>' : '') +
      (q.savings > 0 ? '<div class="ln save"><span>Ya ahorraste en ofertas</span><span>' + esc(whole(q.savings)) + ' ✓</span></div>' : '') + '<hr>' +
      '<div class="tot"><span>' + (q.approx ? 'Total aproximado' : 'Total') + '</span><span>' + esc(whole(q.total)) + '</span></div>' +
      (q.approx ? '<div class="mut sm" style="margin-top:4px">Lo que se pesa: el total exacto te llega al prepararlo.</div>' : '') +
      (q.earn > 0 ? '<div class="earn">⭐ Con este pedido ganas <b>' + esc(group(q.earn)) + ' puntos</b>' + (token ? '' : ' (si tu cuenta está vinculada con el negocio)') + '</div>' : '');
  }
  function repeatNote() {
    var r = sget('repetir.' + slug); if (!r) return '';
    return '<div class="banner ok"><span class="e">🔁</span><div><b>Tu pedido de antes está en el carrito</b> con los precios de hoy.' +
      (r.missing && r.missing.length ? '<br>Ya no hay: ' + esc(r.missing.join(', ')) + '.' : '') +
      (r.changed && r.changed.length ? '<br>Cambió el precio: ' + esc(r.changed.join(' · ')) + '.' : '') + '</div></div>';
  }
  function cartRow(l) {
    var p = product(l.id) || { weighed: l.weighed, unit: l.unit, max: 50, emoji: '🛍️', photo: '', badge: '', id: l.id };
    var deal = !l.weighed && p.badge && p.badge !== 'OFERTA' && p.badge.indexOf('%') < 0 ? ' · ' + p.badge : '';
    var name = esc(l.name) + (l.weighed ? ' · ' + esc(qtyText(l.qty)) + ' ' + esc(l.unit) : esc(deal));
    var sub = l.weighed ? '≈ ' + esc(whole(l.amount)) + ' · se pesa'
      : (l.qty > 1 ? esc(qtyText(l.qty)) + ' × ' + esc(whole(/^(Oferta|Descuento)/.test(l.label || '') ? l.price : l.regular)) : esc(whole(l.amount))) +
        (l.saving > 0 ? ' · <span class="save">ahorras ' + esc(whole(l.saving)) + '</span>' : '');
    var n = noteOf(l.id);
    var note = n ? '<button class="cnote" data-a="cnote" data-id="' + l.id + '" aria-label="Cambiar la nota">📝 ' + esc(n) + '</button>'
      : '<button class="lnk addnote" data-a="cnote" data-id="' + l.id + '">+ Agregar nota</button>';
    return '<div class="crow"><div class="tile" style="background:' + pastel(p.emoji + p.id) + '">' + pimg(p) + '</div><div class="sp" style="min-width:0"><div class="cn">' + name + '</div>' +
      '<div class="mut sm">' + sub + '</div>' + note + '</div>' + stepper(l.id, cart[l.id] || l.qty) + '</div>';
  }
  function renderCart(q) {
    barMode();
    var miss = q.missing.length ? '<div class="err-msg">Ya no hay: ' + esc(q.missing.join(', ')) + '. Lo quitamos del carrito.</div>' : '';
    if (q.missing.length) { cleanCart(); }
    var min = q.shortOfMinimum > 0 ? '<div class="banner warn"><span class="e">🧺</span><div>El pedido mínimo es ' + esc(whole(shop.minimum)) + ': te faltan <b>' + esc(whole(q.shortOfMinimum)) + '</b>.</div></div>' : '';
    var free = shop.freeFrom > 0 && !q.freeShipping && q.products - q.savings < shop.freeFrom ? '<div class="mut sm" style="margin-top:8px">🛵 Te faltan ' + esc(whole(shop.freeFrom - (q.products - q.savings))) + ' para el envío gratis.</div>' : '';
    var n = count();
    app.innerHTML = header('Tu carrito', shop.name + ' · ' + arts(n), '') + repeatNote() + miss + '<div class="card list">' + q.lines.map(cartRow).join('') + '</div>' +
      '<div class="card"><div class="ct">Si algo se acabó, ¿qué hacemos?</div><div class="miss3">' +
      [['CAMBIAR', '🔄', 'Uno parecido'], ['LLAMAR', '📞', 'Llámame'], ['QUITAR', '✖️', 'Quítalo']].map(function (o) { return '<button data-a="miss" data-v="' + o[0] + '" class="' + (extra.ifMissing === o[0] ? 'on' : '') + '"><i>' + o[1] + '</i>' + o[2] + '</button>'; }).join('') +
      '</div><label class="f"><span>Nota para el negocio (opcional)</span><textarea id="note" rows="2" maxlength="300" placeholder="Ej.: toca el timbre del segundo piso">' + esc(extra.note) + '</textarea></label></div>' +
      '<div class="card sum">' + zoneSelect() + totals(q) + free + '</div>' + min +
      '<div class="actbar"><button class="btn" data-a="go" data-h="#pagar"' + (q.shortOfMinimum > 0 || !q.lines.length || !shop.open ? ' disabled' : '') + '>' +
      (shop.open ? 'Continuar · ' + esc(whole(q.total)) : esc(shop.openText)) + '</button></div>';
    var nt = document.getElementById('note'); if (nt) nt.addEventListener('input', function (e) { extra.note = e.target.value; });
    var z = document.getElementById('zone'); if (z) z.addEventListener('change', function (e) { form.zone = e.target.value; save('form', form); getQuote(true).then(renderCart); });
    dress('cart');
  }

  // ---------- Confirmar ----------
  function showCheckout() {
    if (!items().length) { up(''); return; }
    barMode();
    if (!extra.pay) extra.pay = shop.methods[0] || '';
    // Con cuenta: su nombre y teléfono, y la dirección elegida en "Entregar en".
    if (me) {
      if (!form.name) form.name = me.name;
      if (!form.phone) form.phone = me.phone;
      if (extra.addr == null && !extra.otherAddr && curAddress()) useAddress(curAddress());
      if (!me.addresses || !me.addresses.length) extra.otherAddr = true;
    }
    getQuote().then(renderCheckout, function (e) { app.innerHTML = header('Confirmar pedido', shop.name, '#carrito') + '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function useAddress(a) {
    extra.addr = a.id; extra.otherAddr = false;
    form.address = a.address; form.reference = a.reference;
    extra.lat = a.lat; extra.lng = a.lng;
    if (a.zone && shop.zones.some(function (z) { return z.name === a.zone; })) form.zone = a.zone;
  }
  function input(id, label, value, attrs) { return '<label class="f" id="f-' + id + '"><span>' + label + '</span><input id="' + id + '" value="' + esc(value) + '" ' + (attrs || '') + '></label>'; }
  function accountGate() {
    return '<div class="card gate"><div class="ct">👤 Entra con tu cuenta para pedir</div><div class="mut sm">' + esc(shop.name) + ' recibe pedidos de clientes con su cuenta de Vitrina Pedidos (con el correo confirmado). Es gratis y tarda un minuto.</div>' +
      '<div class="row2" style="margin-top:12px"><a class="btn" style="margin:0;padding:12px" href="/pedidos#crear" data-back="1">Crear cuenta</a><a class="btnl" href="/pedidos#entrar" data-back="1">Entrar</a></div></div>';
  }
  function stepsBar() {
    return '<div class="steps"><span class="n on">✓</span><span>Carrito</span><span class="ln on"></span><span class="n on">2</span><span>Entrega y pago</span><span class="ln"></span><span class="n">3</span><span class="mut">Listo</span></div>';
  }
  function whereCard() {
    var saved = me && me.addresses && me.addresses.length ? me.addresses : [];
    var other = extra.otherAddr || !saved.length;
    var opts = saved.map(function (a) {
      var on = !other && extra.addr === a.id;
      var sub = a.lat != null ? ' <span class="mut sm">· punto en el mapa ✓</span>' : '';
      return '<button class="opt addr' + (on ? ' on' : '') + '" data-a="addr" data-id="' + a.id + '"><span class="rad"></span><span style="min-width:0"><b>' + esc(a.label) + '</b>' + sub +
        '<div class="sm">' + esc(a.address) + '</div>' + (a.reference ? '<div class="mut sm">' + esc(a.reference) + '</div>' : '') + '</span></button>';
    }).join('');
    var who = me && !extra.editWho ? '<div class="who mut">Para <b>' + esc(form.name) + '</b> · ' + esc(form.phone) + ' <button class="lnk" data-a="editwho">Cambiar</button></div>'
      : '<div class="card" style="margin-top:0">' + input('name', 'Tu nombre', form.name, 'autocomplete="name" maxlength="60"') + input('phone', 'Teléfono (WhatsApp)', form.phone, 'type="tel" autocomplete="tel" maxlength="20" placeholder="809-555-0142"') + '</div>';
    var loc = extra.lat != null ? '<span class="green">📍 Ubicación lista ✓</span> <button class="lnk" data-a="loc">Cambiar</button>' : '<button class="lnk" data-a="loc">📍 Usar mi ubicación (ayuda al mensajero)</button>';
    var fields = other ? '<div class="card">' + input('address', 'Dirección', form.address, 'autocomplete="street-address" maxlength="200" placeholder="Calle 5 #12, Los Mina"') +
      input('reference', 'Referencia', form.reference, 'maxlength="160" placeholder="Casa verde, frente al colmado"') + '<div>' + loc + '</div>' +
      (me ? '<label class="sw" style="margin-top:4px"><span class="mut sm">Guardar esta dirección como</span><span class="savel"><select id="saveLabel">' +
        ['Casa', 'Trabajo', 'Otra'].map(function (l) { return '<option' + (extra.saveLabel === l ? ' selected' : '') + '>' + l + '</option>'; }).join('') +
        '</select><input id="saveAddr" type="checkbox"' + (extra.saveAddr ? ' checked' : '') + '></span></label>' : '') + '</div>' : '';
    var zoneNeeded = shop.zones.length && (other || !shop.zones.some(function (z) { return z.name === form.zone; }));
    return '<div class="h2">📍 ¿Dónde te lo llevamos?</div>' + who + (other ? '' : opts) +
      (saved.length ? (other ? '<button class="lnk" data-a="addr" data-id="" style="margin-left:4px">‹ Usar una dirección guardada</button>' : '<button class="lnk" data-a="other" style="margin-left:4px">+ Otra dirección</button>') : '') +
      fields + (zoneNeeded ? '<div class="card">' + zoneSelect().replace('margin-bottom:10px', 'margin-bottom:0') + '</div>' : '') +
      '<label class="hp" aria-hidden="true">No llenes esto<input id="website" tabindex="-1" autocomplete="off"></label>';
  }
  var PAYS = {
    EFECTIVO: ['💵', 'Efectivo', 'Al recibir · ¿con cuánto pagas?'], TARJETA: ['💳', 'Tarjeta al recibir', 'El mensajero lleva el verifone'],
    TARJETA_APP: ['📱', 'Tarjeta ahora', 'Pago seguro en línea'], TRANSFERENCIA: ['🏦', 'Transferencia', 'Te damos la cuenta'], FIAO: ['📒', 'Fiao', 'A tu cuenta'],
  };
  function renderCheckout(q) {
    barMode();
    var credit = mineInfo && mineInfo.linked && mineInfo.credit;
    var methods = shop.methods.filter(function (m) { return m !== 'FIAO' || credit; });
    if (extra.pay === 'TARJETA_APP' && !q.cardNow) extra.pay = methods.filter(function (m) { return m !== 'TARJETA_APP'; })[0] || '';
    if (methods.indexOf(extra.pay) < 0) extra.pay = methods[0] || '';
    var pts = extra.pay === 'FIAO' ? 0 : pointsFor(q.total);
    if (!pts) extra.usePoints = false;
    var ptsMoney = extra.usePoints ? pts * mineInfo.pointValue : 0;
    var due = Math.max(0, q.total - ptsMoney);
    var tiles = methods.map(function (m) {
      var d = PAYS[m] || ['💳', m, ''];
      var sub = m === 'FIAO' ? 'A tu cuenta · disponible ' + whole(mineInfo.creditAvailable) : d[2];
      if (m === 'TARJETA_APP' && !q.cardNow) return '<button class="ptile dis" disabled data-v="' + m + '"><span class="pe">' + d[0] + '</span><b>' + d[1] + '</b><span class="pd">' + esc(q.cardNote) + '</span></button>';
      return '<button class="ptile' + (extra.pay === m ? ' on' : '') + '" data-a="pay" data-v="' + m + '"><span class="pe">' + d[0] + '</span><b>' + d[1] + '</b><span class="pd">' + esc(sub) + '</span></button>';
    }).join('');
    var m = extra.pay, more = '';
    if (m === 'TARJETA_APP') more = '<div class="banner ok"><span class="e">🔒</span><div>Te llevamos a ' + (shop.cardName === 'Práctica' ? 'la página de práctica del negocio (no se cobra nada)' : 'la página segura de ' + esc(shop.cardName || 'tu banco')) + ' para pagar ' + esc(money(due)) + '. Tu tarjeta la recibe el banco: el negocio nunca ve sus números.</div></div>';
    if (m === 'EFECTIVO') more = '<div class="row2">' + input('change', '¿Con cuánto pagas? (' + esc(sym()) + ')', extra.changeFor, 'inputmode="numeric" placeholder="Ej.: 2,000"') + '<div class="mut sm" style="align-self:center;padding-top:10px">El mensajero lleva tu cambio.</div></div>';
    if (m === 'TARJETA') more = '<div class="mut sm" style="margin:8px 4px 0">💳 El mensajero lleva el verifone: pagas con tu tarjeta al recibir.</div>';
    if (m === 'FIAO') more = '<div class="mut sm" style="margin:8px 4px 0">📒 Se anota a tu cuenta en ' + esc(shop.name) + '.</div>';
    if (m === 'TRANSFERENCIA') more = '<div class="banner ok" style="white-space:pre-line"><span class="e">🏦</span><div>' + esc(shop.transferInfo) + '\nMonto: <b>' + esc(money(q.total)) + '</b>' + (q.approx ? ' (aprox.: el negocio te confirma el total final)' : '') + '</div></div>' +
      '<label class="btnl" style="margin-top:10px">📷 ' + (extra.photo ? 'Cambiar la foto del comprobante' : 'Subir la foto del comprobante') + '<input id="photo" type="file" accept="image/*" style="display:none"></label>' +
      (extra.photoUrl ? '<img class="photo" alt="Comprobante" src="' + esc(extra.photoUrl) + '">' : '');
    // "⭐ Usar mis puntos" (su cuenta vinculada): todos los disponibles sin pasar el total.
    var points = '';
    if (mineInfo && mineInfo.linked && mineInfo.pointsOn) points = pts > 0 || extra.pay === 'FIAO'
      ? '<div class="card"><div class="row"><span style="font-size:20px">⭐</span><div class="sp"><b>Usar mis puntos</b><div class="mut sm">' +
        (pts ? 'Tienes ' + esc(whole(mineInfo.pointsMoney)) + ' (' + esc(group(mineInfo.points)) + ' puntos)' + (pts < mineInfo.points ? ' · usas ' + esc(group(pts)) : '') : 'No se usan con fiao') + '</div></div>' +
        '<button class="toggle' + (extra.usePoints ? ' on' : '') + '"' + (pts ? ' data-a="pts"' : ' disabled') + ' aria-label="Usar mis puntos"></button></div>' +
        (extra.usePoints ? '<div class="sum" style="margin-top:10px"><div class="ln save"><span>Pagas con puntos</span><span>' + esc(whole(-ptsMoney)) + '</span></div></div>' : '') + '</div>'
      : mineInfo.points > 0 ? '<div class="mut sm" style="margin:10px 4px 0">⭐ Tienes ' + esc(group(mineInfo.points)) + ' puntos: se usan desde ' + esc(group(mineInfo.minRedeem)) + '.</div>' : '';
    var needAccount = !shop.guest && !token;
    var unverified = me && !me.verified;
    var totalLabel = extra.usePoints ? 'Total con puntos' : q.approx ? 'Total aproximado' : 'Total';
    app.innerHTML = header('Confirmar pedido', shop.name, '#carrito') + stepsBar() +
      (needAccount ? accountGate() : '') +
      (unverified ? '<div class="banner warn"><span class="e">✉️</span><div>Confirma tu correo para pedir con tu cuenta. <a href="/pedidos#verificar" data-back="1">Escribir el código</a></div></div>' : '') +
      whereCard() +
      '<div class="h2">💳 ¿Cómo vas a pagar?</div><div class="pays">' + tiles + '</div><div class="more">' + more + '</div>' + points +
      '<div class="card"><div class="sw"><div><b>Factura con RNC</b><div class="mut sm">Para crédito fiscal (comprobante fiscal)</div></div><button class="toggle' + (extra.rnc ? ' on' : '') + '" data-a="rnc" aria-label="Factura con RNC"></button></div>' +
      (extra.rnc ? '<div class="row2">' + input('rncNum', 'RNC o cédula', extra.rncNum, 'inputmode="numeric" maxlength="13"') + input('rncName', 'Nombre o razón social', extra.rncName, 'maxlength="120"') + '</div>' : '') + '</div>' +
      (!me ? '<label class="sw card"><span class="mut sm">Recordar mis datos en este celular</span><input id="remember" type="checkbox"' + (form.remember ? ' checked' : '') + '></label>' : '') +
      (lastErr ? '<div class="err-msg" id="err">' + esc(lastErr) + '</div>' : '') +
      (!me && shop.guest ? '<div class="mut sm center" style="margin-top:12px">¿Tienes cuenta? <a href="/pedidos#entrar" data-back="1"><b>Entra</b></a> y guarda tus direcciones y tus pedidos.</div>' : '') +
      '<div class="mut sm center" style="margin-top:10px">Al hacer el pedido aceptas los <a href="' + T + esc(slug) + '/terminos">términos</a> y la <a href="' + T + esc(slug) + '/privacidad">privacidad</a>.</div>' +
      '<div class="actbar"><div class="tl"><span class="mut">' + totalLabel + '</span><b>' + esc(whole(due)) + '</b></div><button class="btn" data-a="place"' + (busy || needAccount || unverified ? ' disabled' : '') + '>' +
      (busy ? 'Enviando…' : extra.pay === 'TARJETA_APP' ? '🔒 Pagar con tarjeta' : 'Hacer pedido') + '</button></div>';
    ['name', 'phone', 'address', 'reference'].forEach(function (k) { var e = document.getElementById(k); if (e) e.addEventListener('input', function () { form[k] = e.value; if (form.remember && !me) save('form', form); }); });
    var z = document.getElementById('zone'); if (z) z.addEventListener('change', function (e) { form.zone = e.target.value; save('form', form); keepFields(); getQuote(true).then(renderCheckout); });
    var c = document.getElementById('change'); if (c) c.addEventListener('input', function () { extra.changeFor = c.value; });
    var r1 = document.getElementById('rncNum'); if (r1) r1.addEventListener('input', function () { extra.rncNum = r1.value; });
    var r2 = document.getElementById('rncName'); if (r2) r2.addEventListener('input', function () { extra.rncName = r2.value; });
    var w = document.getElementById('website'); w.addEventListener('input', function () { extra.website = w.value; });
    var rem = document.getElementById('remember'); if (rem) rem.addEventListener('change', function () { form.remember = rem.checked; save('form', rem.checked ? form : { remember: false }); });
    var sa = document.getElementById('saveAddr'); if (sa) sa.addEventListener('change', function () { extra.saveAddr = sa.checked; });
    var sl = document.getElementById('saveLabel'); if (sl) sl.addEventListener('change', function () { extra.saveLabel = sl.value; });
    var ph = document.getElementById('photo'); if (ph) ph.addEventListener('change', function () { if (ph.files && ph.files[0]) uploadPhoto(ph.files[0]); });
    var e = document.getElementById('err'); if (e) e.scrollIntoView({ block: 'center' });
  }
  function keepFields() { ['name', 'phone', 'address', 'reference'].forEach(function (k) { var e = document.getElementById(k); if (e) form[k] = e.value; }); }

  /** La foto se achica en el celular (máximo 1600 px) antes de subirla. */
  function uploadPhoto(file) {
    var url = URL.createObjectURL(file);
    var img = new Image();
    img.onload = function () {
      var k = Math.min(1, 1600 / Math.max(img.width, img.height));
      var cv = document.createElement('canvas'); cv.width = Math.round(img.width * k); cv.height = Math.round(img.height * k);
      cv.getContext('2d').drawImage(img, 0, 0, cv.width, cv.height);
      cv.toBlob(function (blob) {
        toast('Subiendo la foto…');
        req('POST', '/comprobante', blob, true).then(function (r) { extra.photo = r.name; extra.photoUrl = URL.createObjectURL(blob); keepFields(); renderCheckout(quote); toast('Foto del comprobante lista'); },
          function (e) { toast(e.message); });
      }, 'image/jpeg', 0.82);
    };
    img.onerror = function () { toast('Esa foto no se pudo abrir'); };
    img.src = url;
  }

  function place() {
    if (busy) return;
    keepFields();
    var err = !form.name.trim() ? 'Escribe tu nombre' : form.phone.replace(/\D/g, '').length < 10 ? 'Escribe tu teléfono con el código de área (ej.: 809-555-0142)' :
      !form.address.trim() ? 'Escribe la dirección' : shop.zones.length && !form.zone ? 'Elige tu sector' :
      extra.pay === 'TRANSFERENCIA' && !extra.photo ? 'Sube la foto del comprobante de la transferencia' : extra.rnc && extra.rncNum.replace(/\D/g, '').length < 9 ? 'Revisa el RNC o la cédula' : '';
    if (err) { lastErr = err; renderCheckout(quote); return; }
    busy = true; lastErr = ''; renderCheckout(quote);
    var change = Math.round(parseFloat(String(extra.changeFor).replace(/[^\d.]/g, '')) * 100) || 0;
    var newAddr = me && (extra.otherAddr || !(me.addresses || []).length) && extra.saveAddr;
    req('POST', '/pedido', {
      items: items(), zone: form.zone || '', name: form.name, phone: form.phone, address: form.address, reference: form.reference, lat: extra.lat, lng: extra.lng,
      pay: extra.pay, changeFor: extra.pay === 'EFECTIVO' ? change : 0, ifMissing: extra.ifMissing, note: extra.note, rnc: extra.rnc ? extra.rncNum : '',
      rncName: extra.rnc ? extra.rncName : '', photo: extra.pay === 'TRANSFERENCIA' ? extra.photo : '', website: extra.website, token: shop.token,
      usePoints: !!extra.usePoints,
    }).then(function (r) {
      // "Tarjeta ahora": a la página segura del banco (el carrito se queda hasta que el pago se apruebe).
      if (r.pay) { sset('pago.' + slug, r.code); if (newAddr) cli('POST', '/direcciones', { label: extra.saveLabel, address: form.address, reference: form.reference, zone: form.zone || '', lat: extra.lat, lng: extra.lng }).then(setMe, function () { }); location.href = r.path; return; }
      var mine = load('orders', []).filter(function (o) { return o.code !== r.code; });
      mine.unshift({ code: r.code, number: r.number, at: Date.now() }); save('orders', mine.slice(0, 5));
      emptyCart(); sset('repetir.' + slug, null);
      if (!form.remember || me) save('form', { remember: form.remember, zone: form.zone });
      var go = function () { busy = false; toTrack(r.path); };
      if (newAddr) cli('POST', '/direcciones', { label: extra.saveLabel, address: form.address, reference: form.reference, zone: form.zone || '', lat: extra.lat, lng: extra.lng })
        .then(setMe, function () { }).then(go); else go();
    }, function (e) { busy = false; lastErr = e.message; renderCheckout(quote); });
  }

  /** Después de pedir: el seguimiento encima de la página del negocio (atrás no vuelve al carrito ni a confirmar, que ya se vaciaron). */
  function toTrack(path) {
    var m = st && mainD();
    if (m != null) travel(m, { url: path, mode: 'push' }); else if (st) travel(st.f || st.d, { url: path, mode: 'replace' }); else location.href = path;
  }

  // ---------- Seguimiento ----------
  function showStatus(code) {
    showNav(token ? 'pedidos' : 'inicio');
    var fetchIt = function () {
      return req('GET', '/p/' + encodeURIComponent(code)).then(function (s) { status = s; renderStatus(); if (s.done) clearInterval(pollTimer); },
        function (e) { if (!status) app.innerHTML = '<div class="empty"><div style="font-size:44px">🧾</div><h2>' + esc(e.message) + '</h2><a class="btnl" href="' + T + esc(slug) + '" data-up="1">Ir a la tienda</a></div>'; });
    };
    app.innerHTML = '<div class="loading">Buscando tu pedido…</div>';
    statusFetch = fetchIt;
    fetchIt();
    pollTimer = setInterval(fetchIt, 30000);
  }
  function renderStatus() {
    var s = status;
    var bad = s.status === 'ANULADO' || s.status === 'DEVUELTO' || s.steps.some(function (st) { return st.state === 'off'; });
    var wa = s.whatsapp ? 'https://wa.me/' + s.whatsapp + '?text=' + encodeURIComponent('Hola, es sobre mi pedido #' + s.number + ' de Vitrina Pedidos.') : '';
    var labels = s.steps.map(function (st) { return '<span class="' + (st.state === 'ok' || st.state === 'now' ? '' : 'off') + '">' + esc(st.title) + '</span>'; }).join('');
    var bar = s.steps.map(function (st) { return '<i class="' + (st.state === 'ok' || st.state === 'now' ? 'on' : '') + '"></i>'; }).join('');
    var hero = '<div class="hero2' + (bad ? ' bad' : s.done ? ' done' : '') + '"><div class="e">' + esc(s.emoji) + '</div><div class="t">' + esc(s.title) + '</div>' +
      (s.arrive && !s.done ? '<div class="l">Llega entre</div><div class="w">' + esc(s.arrive) + '</div>' : '<div class="s">' + esc(s.subtitle) + '</div>') +
      (bad ? '' : '<div class="prog">' + bar + '</div><div class="plab">' + labels + '</div>') + '</div>';
    var acts = [s.where ? '<a href="' + esc(s.where) + '" target="_blank" rel="noopener">📍<br>Ver dónde va</a>' : '', wa ? '<a href="' + esc(wa) + '" target="_blank" rel="noopener">💬<br>WhatsApp</a>' : '',
      s.whatsapp ? '<a href="tel:+' + esc(s.whatsapp) + '">📞<br>Llamar</a>' : ''].filter(Boolean);
    var courier = s.courier ? '<div class="card row courier"><div class="tile">🧑🏽</div><div class="sp"><b>' + esc(s.courier) + '</b> <span class="mut sm">· tu mensajero</span>' +
      (s.courierNote ? '<div class="mut sm">' + esc(s.courierNote) + '</div>' : '') + '</div></div>' : '';
    var actsHtml = acts.length ? '<div class="acts" style="grid-template-columns:repeat(' + acts.length + ',1fr)">' + acts.join('') + '</div>' : '';
    var lines = s.lines.map(function (l) {
      var byUnit = l.unit && l.unit !== 'und';
      return '<div class="ln"><span>' + esc(qtyText(l.qty)) + (byUnit ? ' ' + esc(l.unit) : ' ×') + ' ' + esc(l.name) + (l.weighed ? ' · se pesa' : '') +
        (l.note ? '<span class="cnote">📝 ' + esc(l.note) + '</span>' : '') + '</span><span>' + (l.weighed ? '≈ ' : '') + esc(whole(l.amount)) + '</span></div>';
    }).join('') + (s.fee > 0 ? '<div class="ln"><span>Envío' + (s.zone ? ' a ' + esc(s.zone) : '') + '</span><span>' + esc(whole(s.fee)) + '</span></div>' : '');
    var times = s.steps.filter(function (st) { return st.detail; }).map(function (st) { return '<div class="ln"><span>' + esc(st.title) + '</span><span class="mut">' + esc(st.detail) + '</span></div>'; }).join('');
    var payIcon = /Efectivo/.test(s.pay) ? '💵 ' : /Tarjeta|tarjeta/.test(s.pay) ? '💳 ' : /Transferencia/.test(s.pay) ? '🏦 ' : /Fiao/.test(s.pay) ? '📒 ' : '';
    // Con notas, "Tu pedido" sale abierto (para ver lo que se le pidió a la tienda).
    var summary = '<div class="card osum"><details' + (s.lines.some(function (l) { return l.note; }) ? ' open' : '') + '><summary><b>Tu pedido</b><span class="sp"></span><span class="mut sm">' + arts(s.lines.length) + ' ⌄</span></summary><hr>' + lines +
      (times ? '<hr><div class="tl2">' + times + '</div>' : '') + '</details><hr>' +
      '<div class="ln"><span>Pagas</span><span>' + payIcon + esc(s.pay) + '</span></div>' +
      (s.ifMissing ? '<div class="ln"><span>Si algo se acabó</span><span>' + esc(s.ifMissing) + '</span></div>' : '') +
      (s.points > 0 ? '<div class="ln"><span>⭐ Usas ' + esc(group(s.points)) + ' puntos</span><span class="green">' + esc(whole(-s.pointsMoney)) + '</span></div>' : '') +
      '<div class="ln tot"><span>' + esc(s.totalLabel) + '</span><span>' + esc(whole(s.total)) + '</span></div>' +
      (s.points > 0 ? '<div class="ln"><span>Por pagar al recibir</span><b>' + esc(whole(s.due)) + '</b></div>' : '') + '</div>';
    app.innerHTML = header('Pedido #' + s.number, s.business, token ? '/pedidos#pedidos' : T + slug, s.done ? '' : '<span class="pill live">● En vivo</span>') +
      hero + pushCard(s) + courier + actsHtml + summary +
      (!s.done ? '<div class="mut sm center" style="margin-top:12px">Esta pantalla se actualiza sola.' + (token ? ' La encuentras en <a href="/pedidos#pedidos"><b>Mis pedidos</b></a>.' : ' Guárdala para ver cómo va.') + '</div>'
        : '<a class="btn" href="' + T + esc(slug) + '" data-up="1">Hacer otro pedido</a>') + footer();
    dress('track');
    pushAuto(s);
  }

  // ---------- "Avísame en este celular" (avisos push) ----------
  // Se enciende una sola vez: el navegador pide el permiso, se suscribe con la llave del servidor y los pedidos siguientes de
  // este celular se suscriben solos (mientras no lo apague). Con cuenta, también quedan los avisos de todos sus pedidos.
  var statusFetch = null, pushBusy = false, pushMsg = '', pushTried = {};
  var PUSH_DENIED = 'Activa las notificaciones de Vitrina Pedidos en los ajustes del navegador';
  var PUSH_TEXT = 'Cuando salga, cuando llegue o si falta algo. Aunque cierres la app.';
  function pushOk() { return 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window; }
  function pushKey(code) { return slug + '/' + code; }
  function pushOn(code) {
    if (!pushOk() || Notification.permission !== 'granted') return false;
    return code ? gload('push.pedidos', []).indexOf(pushKey(code)) >= 0 || !!(token && gload('push.cuenta', null)) : !!(token && gload('push.cuenta', null));
  }
  function pushCard(s) {
    if (s.done) return '';
    if (!pushOk()) return isIOS() && !standalone() ? '<div class="card pushc"><div class="bell">🔔</div><div class="sp"><b>Avísame en este celular</b><div class="mut sm">En iPhone, primero agrégala a la pantalla de inicio: toca <b>Compartir</b> y después <b>Agregar a inicio</b>.</div></div></div>' : '';
    var on = pushOn(s.code), msg = pushMsg || (!on && Notification.permission === 'denied' ? PUSH_DENIED : '');
    return '<div class="card pushc"><div class="bell">🔔</div><div class="sp"><b>Avísame en este celular</b><div class="mut sm">' + PUSH_TEXT + '</div>' +
      (msg ? '<div class="pmsg">' + esc(msg) + '</div>' : '') + '</div><button class="toggle' + (on ? ' on' : '') + '" data-a="push" role="switch" aria-checked="' + on + '" aria-label="Avísame en este celular"' + (pushBusy ? ' disabled' : '') + '></button></div>';
  }
  function b64bytes(v) { v = v.replace(/-/g, '+').replace(/_/g, '/'); while (v.length % 4) v += '='; var r = atob(v), a = new Uint8Array(r.length); for (var i = 0; i < r.length; i++) a[i] = r.charCodeAt(i); return a; }
  function sameKey(sub, key) {
    try { var a = new Uint8Array(sub.options.applicationServerKey), b = b64bytes(key); if (a.length !== b.length) return false; for (var i = 0; i < a.length; i++) if (a[i] !== b[i]) return false; return true; } catch (e) { return true; }
  }
  // La suscripción del navegador (una por celular) con la llave del servidor: si era de otra llave, se hace otra.
  function swReady() {
    // Sin esperar para siempre: si el service worker no queda listo en 15 s, se dice y se puede volver a tocar.
    return navigator.serviceWorker.register('/sw-pedidos.js', { scope: '/pedidos' }).then(function () {
      return Promise.race([navigator.serviceWorker.ready, new Promise(function (ok, no) { setTimeout(function () { no(new Error('No se pudieron encender los avisos. Revisa tu internet e inténtalo otra vez.')); }, 15000); })]);
    });
  }
  function pushSub() {
    return swReady().then(function (reg) {
      return call('GET', '/v1/avisos/llave').then(function (k) {
        return reg.pushManager.getSubscription().then(function (sub) {
          if (sub && sameKey(sub, k.key)) return sub;
          return (sub ? sub.unsubscribe() : Promise.resolve()).then(function () { return reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64bytes(k.key) }); });
        });
      });
    });
  }
  function subBody(sub, code) { var j = sub.toJSON(), k = j.keys || {}; return { endpoint: j.endpoint, p256dh: k.p256dh || '', auth: k.auth || '', slug: code ? slug : '', code: code || '' }; }
  function pushEnable(code) {
    // El permiso se pide en el mismo toque (si no, el navegador no lo muestra).
    var ask = Notification.permission === 'granted' ? Promise.resolve('granted') : new Promise(function (ok) { var r = Notification.requestPermission(ok); if (r && r.then) r.then(ok); });
    return ask.then(function (p) { if (p !== 'granted') { var e = new Error(PUSH_DENIED); e.denied = true; throw e; } return pushSub(); })
      .then(function (sub) { return call('POST', '/v1/avisos/suscribir', subBody(sub, code)); })
      .then(function (r) {
        gsave('push', 1);
        if (code) gsave('push.pedidos', [pushKey(code)].concat(gload('push.pedidos', []).filter(function (k) { return k !== pushKey(code); })).slice(0, 20));
        if (r.account) gsave('push.cuenta', 1);
        return r;
      });
  }
  function pushDisable(code) {
    gsave('push', null); gsave('push.cuenta', null);
    if (code) gsave('push.pedidos', gload('push.pedidos', []).filter(function (k) { return k !== pushKey(code); }));
    return swReady().then(function (reg) { return reg.pushManager.getSubscription(); }).then(function (sub) {
      return sub ? call('POST', '/v1/avisos/quitar', subBody(sub, code)) : { message: 'Listo: ya no te avisamos en este celular' };
    });
  }
  function pushToggle(code, redraw) {
    if (pushBusy) return;
    pushBusy = true; pushMsg = '';
    var p = pushOn(code) ? pushDisable(code) : pushEnable(code);
    redraw();
    p.then(function (r) { pushBusy = false; toast(r.message); redraw(); }, function (e) { pushBusy = false; pushMsg = e.message; if (!code) toast(e.message); redraw(); });
  }
  // Ya lo encendió antes en este celular: el pedido nuevo se suscribe solo (sin preguntar otra vez).
  function pushAuto(s) {
    if (s.done || pushBusy || !pushOk() || !gload('push', null) || Notification.permission !== 'granted' || pushOn(s.code) || pushTried[s.code]) return;
    pushTried[s.code] = 1;
    pushEnable(s.code).then(function () { if (status && status.code === s.code) renderStatus(); }, function () { });
  }
  document.addEventListener('click', function (e) {
    var t = e.target.closest('[data-a=push],[data-a=pushacct]'); if (!t) return;
    if (t.getAttribute('data-a') === 'push' && status) pushToggle(status.code, function () { if (status && /\/p\//.test(location.pathname)) renderStatus(); });
    else if (t.getAttribute('data-a') === 'pushacct') pushToggle('', function () { if (location.hash === '#cuenta') showAccount(); });
  });
  // Llegó un aviso con la página del pedido abierta: se pone al día al momento.
  if ('serviceWorker' in navigator) navigator.serviceWorker.addEventListener('message', function (e) {
    if (e.data && e.data.vp === 'aviso' && statusFetch && status && e.data.url === location.pathname) statusFetch();
  });

  // ---------- Fase 3: el resultado de "Tarjeta ahora" (/pedidos/t/<enlace>/pago/<clave>) ----------
  function showPayResult(code) {
    showNav(token ? 'pedidos' : 'inicio');
    app.innerHTML = '<div class="loading">Revisando tu pago…</div>';
    var fetchIt = function () {
      return req('GET', '/pago/' + encodeURIComponent(code)).then(renderPay, function (e) { app.innerHTML = '<div class="empty"><div style="font-size:44px">💳</div><h2>' + esc(e.message) + '</h2><a class="btnl" href="' + T + esc(slug) + '">Ir a la tienda</a></div>'; });
    };
    fetchIt();
    pollTimer = setInterval(function () { if (status && status.state !== 'pendiente') clearInterval(pollTimer); else fetchIt(); }, 6000);
  }
  function renderPay(p) {
    status = p; curSym = p.currency || curSym;
    if (p.state === 'pagado') {
      clearInterval(pollTimer);
      if (sget('pago.' + slug) === p.code) { emptyCart(); sset('pago.' + slug, null); sset('repetir.' + slug, null); }
      var mine = load('orders', []).filter(function (o) { return o.code !== p.code; });
      mine.unshift({ code: p.code, number: p.number, at: Date.now() }); save('orders', mine.slice(0, 5));
    }
    var ok = p.state === 'pagado', bad = p.state === 'fallido' || p.state === 'vencido';
    var icon = ok ? '✓' : bad ? '!' : (p.title.indexOf('no aprobó') >= 0 ? '!' : '⏳');
    var cls = ok ? 'ok' : icon === '!' ? 'no' : 'wait';
    app.innerHTML = header('Pago con tarjeta', p.business + ' · ' + money(p.amount), T + slug) +
      '<div class="card bigc payres ' + cls + '"><div class="ring">' + icon + '</div><b>' + esc(p.title) + '</b><div class="mut" style="font-size:14.5px;margin-top:4px">' + esc(p.message) + '</div></div>' +
      (ok ? '<a class="btn" href="' + esc(p.path) + '">Ver mi pedido</a>' : '') +
      (p.canRetry ? '<a class="btn" href="' + esc(p.retry) + '">💳 Intentar otra vez</a><a class="btnl" style="margin-top:10px" href="' + T + esc(slug) + '#pagar">Elegir otra forma de pago</a>' : '') +
      (bad ? '<a class="btn" href="' + T + esc(slug) + '" data-up="1">Volver a la tienda</a>' : '') +
      '<div class="mut sm center" style="margin-top:14px">🔒 Tu tarjeta la recibe el banco del negocio. Vitrina Pedidos y el negocio nunca ven sus números.</div>' + footer();
  }

  // ---------- Privacidad, términos y ayuda ----------
  function docs(biz) {
    var accountP = '<h2>Si tienes cuenta</h2><p>Tu cuenta de Vitrina Pedidos guarda tu nombre, teléfono, correo, tus direcciones, tus negocios favoritos y la lista de tus pedidos para que pidas más rápido. La contraseña se guarda protegida (nadie la puede leer). ' +
      'En <b>Cuenta → Lo que guardamos de ti</b> ves todo eso en una página clara, la puedes <b>guardar en PDF</b> y puedes cerrar tu cuenta en otros equipos. También puedes <b>borrar tu cuenta</b> cuando quieras. Al borrarla, cada negocio conserva los pedidos que le hiciste para su contabilidad.</p>';
    return {
      privacidad: ['Privacidad', '<p>Cuando haces un pedido, le damos a <b>' + esc(biz) + '</b> solo lo necesario para preparártelo y llevártelo: tu nombre, tu teléfono, la dirección con su referencia, tu ubicación si decides mandarla, lo que pediste, cómo vas a pagar y, si la pides, el RNC para tu factura.</p>' +
        '<h2>Para qué se usan</h2><ul><li>Preparar y entregar tu pedido y llamarte o escribirte si hace falta.</li><li>Cobrar y hacer la factura.</li><li>Evitar pedidos falsos (por ejemplo, limitar los pedidos de un número nuevo).</li></ul>' +
        '<h2>Lo que no hacemos</h2><ul><li>No vendemos ni compartimos tus datos con otros negocios.</li><li>La página de seguimiento solo muestra tu primer nombre.</li><li>Tu ubicación solo se pide si tocas “Usar mi ubicación”.</li></ul>' +
        accountP + '<h2>En este celular</h2><p>Sin cuenta, si dejas marcado “Recordar mis datos”, tu nombre, teléfono y dirección se guardan solo en este celular para la próxima vez. “Mi RNC para facturas” también se guarda solo en este celular. Puedes quitarlo cuando quieras.</p>' +
        '<h2>Avisos en este celular</h2><p>Si enciendes <b>Avísame en este celular</b>, guardamos la dirección que tu navegador nos da para mandarte avisos (la de Google, Mozilla, Microsoft o Apple, según tu celular), dos llaves para cifrarlos, el tipo de celular (por ejemplo “Android · Chrome”) y de qué pedido o de qué cuenta son. El aviso va cifrado: solo tu celular lo puede leer. Los de un pedido se borran cuando el pedido termina; los de tu cuenta, cuando sales de tu cuenta. Los apagas con el mismo interruptor o quitando el permiso de notificaciones en el navegador.</p>' +
        '<h2>Tus derechos</h2><p>Puedes ver, corregir o borrar tus datos (Ley 172-13 de protección de datos personales de la República Dominicana): los de tu cuenta, en <b>Cuenta</b>; los de un pedido, pidiéndoselo a ' + esc(biz) + ' por WhatsApp.</p>' +
        (inApp ? '<p><a href="/pedidos#terminos"><b>Ver los términos</b></a></p>' : '')],
      terminos: ['Términos', '<ul><li>Los precios, ofertas y promociones son los del negocio en el momento de hacer el pedido.</li><li>Lo que se vende por peso (carnes, frutas, etc.) se pesa al preparar: el total final puede ser un poco más o menos que el aproximado.</li>' +
        '<li>Si algo se acabó, el negocio hace lo que elegiste: cambiarlo por uno parecido, llamarte o quitarlo.</li><li>El negocio puede aceptar o rechazar un pedido (por ejemplo, si está cerrando o no llega a tu zona) y te lo dice en la página de tu pedido.</li>' +
        '<li>Pagas al recibir en efectivo o con tarjeta, o por transferencia con la foto del comprobante (el negocio la confirma).</li><li>Hacer pedidos falsos puede hacer que el negocio bloquee tu número y tu cuenta.</li>' +
        '<li>Tu cuenta es personal: no compartas tu contraseña.</li><li>Cualquier problema con tu pedido lo resuelve directamente ' + esc(biz) + '. Vitrina POS solo da la página y la app.</li></ul>'],
      ayuda: ['Ayuda: cómo pedir', '<h2>¿Cómo pido?</h2><ol><li>Entra con el enlace o el QR de tu negocio, o búscalo en <b>Inicio</b> o en <b>Buscar</b>.</li><li>Toca <b>+</b> en lo que quieres, o toca el producto para verlo grande y elegir cuántas libras o unidades.</li><li>Toca <b>Ver carrito</b>, revisa las cantidades y elige qué hacemos <b>si algo se acabó</b>.</li><li>Toca <b>Continuar</b>, elige la dirección y cómo pagas, y toca <b>Hacer pedido</b>.</li></ol>' +
        '<h2>¿Para qué me sirve una cuenta?</h2><p>Con tu cuenta (correo y contraseña) guardas tus direcciones (Casa, Trabajo…), tus negocios favoritos (el ♡ arriba en la tienda), ves tus puntos y todos tus pedidos en <b>Mis pedidos</b>, con <b>🔁 Repetir</b>. Algunos negocios solo reciben pedidos de clientes con cuenta.</p>' +
        '<h2>¿Cómo sé cómo va?</h2><p>Después de pedir ves la hora en que llega (por ejemplo “Llega entre 4:50 – 5:05 p. m.”) y una barra con los pasos: Recibido, Preparando, En camino y Entregado. La pantalla se actualiza sola. También está en <b>Mis pedidos</b>.</p>' +
        '<h2>¿Me pueden avisar en el celular?</h2><p>Sí: en la página de tu pedido enciende <b>🔔 Avísame en este celular</b> y acepta las notificaciones. Te llega un aviso cuando aceptan tu pedido, cuando sale, cuando llega y si algo no había, aunque cierres la app. Se enciende una sola vez: tus próximos pedidos en este celular también avisan. Con cuenta, lo apagas o enciendes en <b>Cuenta → Avisos en este celular</b>. En iPhone, primero agrega Vitrina Pedidos a la pantalla de inicio (<b>Compartir → Agregar a inicio</b>) y ábrela desde ahí.</p>' +
        '<h2>¿La instalo en mi celular?</h2><p>Sí, sin Play Store: en Android abre el menú ⋮ del navegador y toca <b>Instalar app</b> (o <b>Agregar a la pantalla principal</b>). En iPhone toca <b>Compartir</b> y después <b>Agregar a inicio</b>. Queda como una app con el ícono de Vitrina Pedidos.</p>' +
        '<h2>¿Cómo salgo de la app?</h2><p>Pulsa <b>atrás</b> dos veces seguidas en Inicio, Buscar, Mis pedidos o Cuenta: la primera vez sale el aviso <b>Pulsa atrás otra vez para salir</b>. Dentro de la app, atrás te devuelve a la pantalla de antes y quedas donde estabas en la lista.</p>' +
        '<h2>¿Qué guardan de mí?</h2><p>En <b>Cuenta → Lo que guardamos de ti</b> ves todo lo que guarda tu cuenta: tus datos, tus direcciones, tus pedidos, tus favoritos y los equipos donde la tienes abierta. Toca <b>📄 Guardar en PDF</b> para quedarte con una copia.</p>' +
        '<h2>Olvidé mi contraseña</h2><p>En <b>Cuenta → Entrar</b> toca <b>Olvidé mi contraseña</b>: te llega un código de 6 números al correo para poner otra.</p>' +
        '<h2>¿Por qué dice “aproximado”?</h2><p>Lo que se vende por libra se pesa al preparar: pides unas libras y pagas lo que pese de verdad. El negocio te dice el total final en la página de tu pedido.</p>' +
        '<h2>¿Otra pregunta?</h2><p>Escríbele al negocio por WhatsApp desde el botón 💬 de su página.</p>'],
    };
  }
  function showDoc(which) {
    var biz = (shop && shop.name) || 'el negocio';
    var back = inApp ? '#cuenta' : T + slug;
    var d = docs(biz)[which];
    showNav(inApp ? 'cuenta' : null);
    app.innerHTML = header(d[0], inApp ? 'Vitrina Pedidos' : biz, back) + '<div class="card doc">' + d[1] + '</div>' + footer();
    if (!shop && !inApp) loadShop().then(function () { showDoc(which); }, function () { });
  }

  // ================= La app: /pedidos =================

  function appRoute() {
    document.title = 'Vitrina Pedidos';
    var h = (location.hash || '').replace('#', '');
    if (h === 'privacidad' || h === 'terminos' || h === 'ayuda') return showDoc(h);
    if (h === 'entrar' || h === 'crear') return token ? afterLogin() : showLogin(h);
    if (h === 'olvide') return showForgot();
    if (h === 'verificar') return showVerify();
    if (h === 'buscar') return showSearch();
    if (h === 'pedidos') return showOrders();
    if (h === 'cuenta') return token ? showAccount() : showLogin('entrar');
    if (h === 'favoritos') return token ? showFavorites() : showLogin('entrar');
    if (h === 'rnc') return showRnc();
    if (h === 'direcciones') return token ? showAddresses() : showLogin('entrar');
    if (h === 'mis-datos') return token ? showMyData() : showLogin('entrar');
    if (h.indexOf('direccion') === 0) return token ? showAddressForm(h.split('/')[1]) : showLogin('entrar');
    return showHome();
  }

  // ---------- Entrar y crear cuenta (c1) ----------
  var loginForm = { name: '', phone: '', email: '', password: '' };
  function brand() {
    return '<div class="brand"><div class="appicon"><img alt="" src="/tienda-app/icon-192.png"></div><h1>Vitrina Pedidos</h1><p>Pide a tu colmado, súper o ferretería<br>y recíbelo en tu casa</p></div>';
  }
  function field(id, label, value, attrs) { return '<label class="f"><span>' + label + '</span><input id="' + id + '" value="' + esc(value) + '" ' + (attrs || '') + '></label>'; }
  function showLogin(mode) {
    showNav(null);
    var create = mode === 'crear';
    app.innerHTML = brand() + '<div class="card login"><div class="seg"><button data-a="lmode" data-v="entrar" class="' + (create ? '' : 'on') + '">Entrar</button><button data-a="lmode" data-v="crear" class="' + (create ? 'on' : '') + '">Crear cuenta</button></div>' +
      (create ? field('l-name', 'Nombre', loginForm.name, 'autocomplete="name" maxlength="60"') + field('l-phone', 'Teléfono', loginForm.phone, 'type="tel" autocomplete="tel" maxlength="20" placeholder="809-555-0142"') : '') +
      field('l-email', 'Correo', loginForm.email, 'type="email" autocomplete="email" maxlength="120" autocapitalize="off"') +
      field('l-password', 'Contraseña', loginForm.password, 'type="password" maxlength="128" autocomplete="' + (create ? 'new-password' : 'current-password') + '"' + (create ? ' placeholder="Mínimo 8, con letras y números"' : '')) +
      '<label class="hp" aria-hidden="true">No llenes esto<input id="l-web" tabindex="-1" autocomplete="off"></label>' +
      (lastErr ? '<div class="err-msg">' + esc(lastErr) + '</div>' : '') +
      '<button class="btn" data-a="' + (create ? 'register' : 'login') + '"' + (busy ? ' disabled' : '') + '>' + (busy ? 'Un momento…' : create ? 'Crear cuenta' : 'Entrar') + '</button>' +
      (create ? '<p class="mut center">Te mandamos un código al correo para confirmar que es tuyo.<br>Al seguir aceptas los <a href="/pedidos#terminos"><b>términos</b></a> y la <a href="/pedidos#privacidad"><b>privacidad</b></a>.</p>'
        : '<p class="center"><a href="/pedidos#olvide"><b>Olvidé mi contraseña</b></a></p>') +
      '</div><p class="center" style="margin-top:18px"><a href="/pedidos" class="mut">Seguir sin cuenta</a></p>';
    lastErr = '';
    ['name', 'phone', 'email', 'password'].forEach(function (k) { var e = document.getElementById('l-' + k); if (e) e.addEventListener('input', function () { loginForm[k] = e.value; }); });
  }
  function afterLogin() {
    var back = sget('back'); sset('back', null);
    if (me && !me.verified) { goHash('verificar', /^#(entrar|crear|olvide)$/.test(location.hash) ? 'replace' : 'push'); return; }
    if (back) { up(back); return; } // al paso de antes (la tienda, el carrito…), sin apilar otro
    goTab('');
  }
  function doLogin(create) {
    if (busy) return;
    var web = document.getElementById('l-web');
    busy = true; showLogin(create ? 'crear' : 'entrar');
    var p = create ? cli('POST', '/registro', { name: loginForm.name, phone: loginForm.phone, email: loginForm.email, password: loginForm.password, website: web ? web.value : '' })
      : cli('POST', '/entrar', { email: loginForm.email, password: loginForm.password });
    p.then(function (r) { busy = false; setSession(r.token, r.me); loginForm.password = ''; toast(create ? 'Cuenta creada. Revisa tu correo.' : '¡Hola, ' + r.me.name.split(' ')[0] + '!'); afterLogin(); },
      function (e) { busy = false; lastErr = e.message; showLogin(create ? 'crear' : 'entrar'); });
  }

  function showVerify() {
    if (!token) return showLogin('entrar');
    showNav(null);
    if (me && me.verified) { afterLogin(); return; }
    app.innerHTML = brand() + '<div class="card login"><div class="ct">✉️ Confirma tu correo</div><p class="mut">Te mandamos un código de 6 números a <b>' + esc(me ? me.email : '') + '</b>. Si no lo ves, mira en la carpeta de spam.</p>' +
      field('v-code', 'Código', '', 'inputmode="numeric" autocomplete="one-time-code" maxlength="6" placeholder="123456"') +
      (lastErr ? '<div class="err-msg">' + esc(lastErr) + '</div>' : '') +
      '<button class="btn" data-a="verify">Confirmar</button><p class="center"><button class="lnk" data-a="resend">Mandar otro código</button> · <a href="/pedidos" class="mut">Después</a></p></div>';
    lastErr = '';
  }
  function showForgot() {
    showNav(null);
    var sent = sget('olvide');
    app.innerHTML = brand() + '<div class="card login"><div class="ct">🔑 Olvidé mi contraseña</div>' +
      (sent ? '<p class="mut">Escribe el código de 6 números que te llegó a <b>' + esc(sent) + '</b> y tu contraseña nueva.</p>' +
        field('r-code', 'Código', '', 'inputmode="numeric" autocomplete="one-time-code" maxlength="6"') + field('r-pass', 'Contraseña nueva', '', 'type="password" autocomplete="new-password" maxlength="128" placeholder="Mínimo 8, con letras y números"') +
        (lastErr ? '<div class="err-msg">' + esc(lastErr) + '</div>' : '') + '<button class="btn" data-a="reset">Cambiar la contraseña</button><p class="center"><button class="lnk" data-a="forgot-again">Mandar otro código</button></p>'
        : '<p class="mut">Te mandamos un código al correo de tu cuenta.</p>' + field('r-email', 'Correo', loginForm.email, 'type="email" autocomplete="email" maxlength="120" autocapitalize="off"') +
        (lastErr ? '<div class="err-msg">' + esc(lastErr) + '</div>' : '') + '<button class="btn" data-a="forgot">Mandarme el código</button>') +
      '<p class="center"><a href="/pedidos#entrar">Volver a Entrar</a></p></div>';
    lastErr = '';
  }

  // ---------- Inicio (c2) ----------
  /** La tarjeta chica (favoritos, donde has pedido, visitaste): el color de su categoría, el nombre y si está abierto. */
  function mini(b) {
    curSym = b.currency || curSym;
    var c = cat(b.category);
    var logo = b.logo ? '<span class="lgs"><img alt="" src="' + esc(b.logo) + '"></span>' : c.e;
    return '<a class="mini" href="' + T + esc(b.slug) + '"><div class="cv" style="background:' + c.grad + '">' + logo + (b.favorite ? '<span class="fav">♥</span>' : '') + '</div>' +
      '<div class="mb"><b>' + esc(b.name) + '</b><div class="sm ' + (b.open ? 'green' : 'mut') + '">' + (b.open ? '● Abierto · ' + esc(b.eta) : esc(b.taking ? b.openText.replace('Cerrado · a', 'A') : b.openText)) + '</div></div></a>';
  }
  function minis(title, list) { return list.length ? '<div class="sec"><b>' + esc(title) + '</b></div><div class="minis">' + list.map(mini).join('') + '</div>' : ''; }
  /** La tarjeta de un negocio con la franja de color (Cerca de ti, Buscar y Negocios favoritos). */
  function ncard(b) {
    curSym = b.currency || curSym;
    var c = cat(b.category || (b.categories && b.categories[0]));
    var logo = b.logo ? '<img alt="" src="' + esc(b.logo) + '">' : esc(b.initials || c.e);
    var on = b.open;
    var info = on ? ['⏱ ' + b.eta, '🛵 ' + whole(b.fee), b.distance || '', b.minimum > 0 ? 'Mín. ' + whole(b.minimum) : '', b.points ? '⭐ Puntos' : ''].filter(Boolean).join(' · ')
      : String(b.openText || '').replace('Cerrado · a', 'A');
    var sub = [b.kind, b.blurb].filter(Boolean).join(' · ');
    return '<a class="ncard' + (on ? '' : ' off') + '" href="' + T + esc(b.slug) + '"><div class="cover" style="background:' + c.grad + '"><span class="lg">' + logo + '</span>' + c.art + '</div>' +
      '<div class="nb"><div class="row"><b>' + esc(b.name) + '</b><span class="sp"></span>' + (b.favorite ? '<span style="color:#d6336c">♥</span>' : '') +
      (on ? '<span class="pill pg">● Abierto</span>' : '<span class="pill pred">Cerrado</span>') + '</div>' +
      (sub ? '<div class="mut sm">' + esc(sub) + '</div>' : '') + '<div class="mut sm">' + esc(info) + '</div></div></a>';
  }
  function againCard(o) {
    if (!o) return '';
    curSym = o.currency || curSym;
    var c = cat(o.category);
    return '<div class="sec"><b>Pide otra vez</b></div><div class="card again"><div class="tile" style="background:' + c.soft + '">' + c.e + '</div><div class="sp" style="min-width:0"><b>' + esc(o.business) + '</b>' +
      '<div class="mut sm">' + arts(o.items) + ' · ' + esc(whole(o.total)) + ' · ' + esc(ago(o.at)) + '</div></div><button class="btn sm" data-a="repeat" data-id="' + o.id + '">Repetir</button></div>';
  }
  // La oferta destacada de Inicio (de tus negocios y de los del directorio; si hay varias, van cambiando solas).
  var feats = [], featAt = 0;
  function addFeats(list) {
    list.forEach(function (o) { if (o && o.title && !feats.some(function (f) { return f.slug === o.slug; })) feats.push(o); });
    renderFeat();
    clearInterval(featTimer);
    if (feats.length > 1) featTimer = setInterval(function () { if (!document.getElementById('feat')) return clearInterval(featTimer); featAt = (featAt + 1) % feats.length; renderFeat(); }, 6000);
  }
  function renderFeat() {
    var el = document.getElementById('feat'); if (!el) return;
    if (!feats.length) { el.innerHTML = ''; return; }
    var o = feats[featAt % feats.length];
    var dots = feats.length > 1 ? '<span class="dots">' + feats.map(function (f, i) { return '<i class="' + (i === featAt % feats.length ? 'on' : '') + '"></i>'; }).join('') + '</span>' : '';
    el.innerHTML = featBanner(o, false, dots);
  }
  function showHome() {
    showNav('inicio');
    feats = []; featAt = 0;
    var visited = gload('visitados', []);
    var first = me && me.name ? me.name.split(' ')[0] : '';
    var addr = curAddress();
    var top = token ? '<div class="top"><button class="deliver" data-a="pickaddr"><span class="l">Entregar en</span><span class="a">📍 ' + (addr ? esc(addr.label) + ' · ' + esc(addr.address) : 'Agrega tu dirección') + ' <span class="mut">⌄</span></span></button>' +
      '<span class="sp"></span><a class="av" href="/pedidos#cuenta" aria-label="Mi cuenta">' + esc(initials(me && me.name)) + '</a></div>'
      : '<div class="top"><div class="appicon" style="width:36px;height:36px;border-radius:11px;margin:0"><img alt="" src="/tienda-app/icon-192.png"></div><b style="font-size:16px">Vitrina Pedidos</b><span class="sp"></span><a class="btn sm" href="/pedidos#entrar">Entrar</a></div>';
    // Lo de arriba va en .homehd: en las temporadas se pone sobre el degradado de la fecha (sin temporada se ve igual).
    app.innerHTML = '<div class="homehd">' + top + '<h1 class="hello">' + (first ? greet() + ', ' + esc(first) : '¡Hola!') + ' 👋</h1><div class="mut">¿Qué te llevamos hoy?</div>' +
      '<a class="search" href="/pedidos#buscar">🔍<span>Busca arroz, pollo, un negocio…</span></a></div><div id="feat"></div>' + catTiles() +
      (me && !me.verified ? '<div class="banner warn"><span class="e">✉️</span><div>Confirma tu correo para pedir con tu cuenta. <a href="/pedidos#verificar">Escribir el código</a></div></div>' : '') +
      (token ? '<div id="home"></div>' : '<div id="mine"></div>') + '<div id="dirlist"></div>' + installCard() +
      (token ? '' : '<div class="card"><div class="ct">🏪 ¿Tu negocio no sale aquí?</div><p class="mut sm" style="margin:0">Pídele su enlace o su QR (en el mostrador, en su WhatsApp o en sus redes). Ábrelo y pide: el negocio queda aquí en Inicio para la próxima vez.</p></div>' +
        '<div class="card"><div class="ct">👤 Crea tu cuenta (gratis)</div><p class="mut sm" style="margin:0">Guarda tus direcciones y tus negocios favoritos, mira todos tus pedidos, repite uno con un toque y usa tus puntos.</p>' +
        '<div class="row2" style="margin-top:12px"><a class="btn" style="margin:0;padding:12px" href="/pedidos#crear">Crear cuenta</a><a class="btnl" href="/pedidos#entrar">Entrar</a></div></div>') +
      footer();
    dress('home');
    loadDirectory();
    if (!token) {
      if (visited.length) cli('GET', '/negocios?enlaces=' + encodeURIComponent(visited.join(','))).then(function (list) {
        var m = document.getElementById('mine'); if (m) m.innerHTML = minis('Tus negocios', list);
        addFeats(list.filter(function (b) { return b.open; }).map(cardFeat));
      }, function () { });
      return;
    }
    cli('GET', '/inicio').then(function (h) {
      var shown = h.favorites.concat(h.recent).map(function (b) { return b.slug; });
      var rest = visited.filter(function (s) { return shown.indexOf(s) < 0; });
      var el = document.getElementById('home'); if (!el) return;
      el.innerHTML = againCard(h.last) + minis('Tus favoritos', h.favorites) + minis('Donde has pedido', h.recent) + '<div id="visited"></div>';
      addFeats(h.favorites.concat(h.recent).filter(function (b) { return b.open; }).map(cardFeat));
      if (rest.length) cli('GET', '/negocios?enlaces=' + encodeURIComponent(rest.join(','))).then(function (list) { var v = document.getElementById('visited'); if (v) v.innerHTML = minis('Visitaste', list); }, function () { });
    }, function (e) { if (!token) return showHome(); var el = document.getElementById('home'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
    refreshMe();
  }
  function cardFeat(b) { return { slug: b.slug, business: b.name, title: b.featuredTitle, text: b.featuredText, category: b.category, emoji: cat(b.category).e }; }
  /** "Entregar en": elegir otra dirección guardada (el directorio busca los que te llevan a ese sector). */
  function pickAddress() {
    var list = (me && me.addresses) || [];
    if (!list.length) { goHash('direccion/nueva', 'push'); return; }
    var cur = curAddress();
    var o = document.createElement('div'); o.id = 'ov'; o.className = 'ov';
    o.innerHTML = '<div class="bg" data-a="sheetx"></div><div class="sheet"><div class="grab"></div><button class="x" data-a="sheetx" aria-label="Cerrar">✕</button><div class="st">¿Dónde te lo llevamos?</div>' +
      list.map(function (a) {
        return '<button class="opt' + (cur && cur.id === a.id ? ' on' : '') + '" data-a="setaddr" data-id="' + a.id + '"><span class="rad"></span><span><b>' + esc(a.label) + '</b><div class="sm">' + esc(a.address) + '</div>' +
          (a.zone ? '<div class="mut sm">' + esc(a.zone) + '</div>' : '') + '</span></button>';
      }).join('') + '<a class="btnl" style="margin-top:12px" href="/pedidos#direcciones">Mis direcciones · agregar o cambiar</a></div>';
    closeSheet(); document.body.appendChild(o); sheetStep();
  }
  // ---------- Fase 3: el directorio (c2) ----------
  var CATS = [['COLMADO', 'Colmados'], ['SUPER', 'Súper'], ['PHARMACY', 'Farmacias'], ['HARDWARE', 'Ferreterías'], ['BAKERY', 'Panaderías']];
  function catTiles() {
    return '<div class="cats" id="cats">' + CATS.slice(0, 4).map(function (c) {
      return '<button class="cat' + (dirState.cat === c[0] ? ' on' : '') + '" data-a="dcat" data-v="' + c[0] + '"><span class="tile" style="background:' + cat(c[0]).soft + '">' + cat(c[0]).e + '</span>' + c[1] + '</button>';
    }).join('') + '<a class="cat' + (dirState.cat === 'BAKERY' ? ' on' : '') + '" href="/pedidos#buscar" style="color:inherit"><span class="tile" style="background:#F2F2F2;font-size:20px;font-weight:900">•••</span>Más</a></div>';
  }
  function catChips() {
    return '<div class="hscroll" id="cats">' + CATS.map(function (c) {
      return '<button class="chip' + (dirState.cat === c[0] ? ' on' : '') + '" data-a="dcat" data-v="' + c[0] + '">' + cat(c[0]).e + ' ' + c[1] + '</button>';
    }).join('') + openChip() + '</div>';
  }
  /** El sector y la ubicación de la dirección elegida (para "Te llevan a <sector>"). */
  function mySector() { var a = curAddress(); return a ? { sector: a.zone || '', lat: a.lat, lng: a.lng } : { sector: '', lat: null, lng: null }; }
  function dirQuery(q) {
    var w = mySector();
    return '/v1/tienda-directorio?cat=' + encodeURIComponent(dirState.cat) + '&q=' + encodeURIComponent(q || '') + (dirState.open ? '&abierto=1' : '') +
      '&sector=' + encodeURIComponent(w.sector) + (w.lat != null && w.lng != null ? '&lat=' + w.lat + '&lng=' + w.lng : '');
  }
  function openChip() { return '<button class="chip' + (dirState.open ? ' on' : '') + '" data-a="dopen">🟢 Abiertos ahora</button>'; }
  function loadDirectory() {
    var c = document.getElementById('cats'); if (c) c.outerHTML = catTiles();
    var el = document.getElementById('dirlist'); if (!el) return;
    call('GET', dirQuery('')).then(function (d) {
      var box = document.getElementById('dirlist'); if (!box) return;
      var cc = CATS.filter(function (x) { return x[0] === dirState.cat; })[0];
      box.innerHTML = '<div class="sec"><b>' + esc(cc ? cc[1] : 'Cerca de ti') + '</b><button class="lk' + (dirState.open ? ' on' : '') + '" data-a="dopen">' + (dirState.open ? '✓ Abiertos ahora' : 'Abiertos ahora ⌄') + '</button></div>' +
        (d.sector ? '<div class="mut sm" style="margin:-6px 2px 2px">🛵 Te llevan a ' + esc(d.sector) + '</div>' : '') +
        (d.businesses.length ? d.businesses.map(ncard).join('') : '<div class="card soon"><div class="mut sm">' + (dirState.open ? 'No hay negocios abiertos ahora con este filtro.' :
          d.sector ? 'Todavía no hay negocios del directorio que lleven a ' + esc(d.sector) + '.' : 'Todavía no hay negocios aquí.') + '</div></div>');
      addFeats(d.offers || []);
    }, function () { });
  }

  // ---------- Buscar ----------
  var allMine = null;
  var searchTimer = null, runSearch = function () { };
  function showSearch() {
    showNav('buscar');
    app.innerHTML = '<div class="hd big"><div><h1>Buscar</h1><div class="sub">Negocios y productos de Vitrina Pedidos</div></div></div>' +
      '<label class="search">🔍<input id="bq" type="search" placeholder="Busca arroz, pollo, un negocio…" autocomplete="off"></label>' + catChips() +
      '<div id="bres"></div><div id="dres"></div>';
    var box = document.getElementById('bq');
    var back = viewSaved; // volviendo a Buscar: con lo que estaba escrito
    if (back && back.q) box.value = back.q;
    runSearch = function () {
      // La fila de categorías se vuelve a dibujar en el mismo sitio: si estaba corrida a la derecha, sigue así.
      var c = document.getElementById('cats'); if (c) { var sl = c.scrollLeft; c.outerHTML = catChips(); var c2 = document.getElementById('cats'); if (c2) c2.scrollLeft = sl; }
      var q = box.value.trim();
      clearTimeout(searchTimer);
      searchTimer = setTimeout(function () {
        call('GET', dirQuery(q.length >= 2 ? q : '')).then(function (d) {
          var el = document.getElementById('dres'); if (!el || box.value.trim() !== q) return;
          var biz = d.businesses;
          el.innerHTML = (d.products.length ? '<div class="sec"><b>Productos</b></div><div class="card list">' + d.products.map(function (p) {
            curSym = p.currency || curSym;
            return '<a class="crow" style="color:inherit" href="' + T + esc(p.slug) + '?q=' + encodeURIComponent(p.name) + '"><div class="tile" style="background:' + pastel(p.name) + '">🛍️</div><div class="sp" style="min-width:0"><div class="cn">' + esc(p.name) + '</div>' +
              '<div class="mut sm">' + esc(p.business) + '</div></div><b>' + esc(whole(p.price)) + '</b></a>';
          }).join('') + '</div>' : '') +
            '<div class="sec"><b>' + esc(q ? 'Negocios' : d.title) + '</b></div>' + (biz.length ? biz.map(ncard).join('') : '<div class="empty" style="padding:20px">' + (q ? 'No encontramos “' + esc(q) + '” en el directorio.' : 'No hay negocios con este filtro.') + '</div>');
        }, function (e) { var el = document.getElementById('dres'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
      }, q ? 350 : 0);
    };
    box.addEventListener('input', runSearch);
    var render = function () {
      var q = box.value.trim().toLowerCase();
      var link = q.match(/\/t\/([a-z0-9-]+)/) || (q && /^[a-z0-9]+(-[a-z0-9]+)+$/.test(q) ? [q, q] : null);
      var list = (allMine || []).filter(function (b) { return q && (b.name.toLowerCase().indexOf(q) >= 0 || b.slug.indexOf(q) >= 0); });
      var r = document.getElementById('bres'); if (!r) return;
      r.innerHTML = (list.length ? '<div class="sec"><b>Tus negocios</b></div>' + list.map(ncard).join('') : '') +
        (link && !list.some(function (b) { return b.slug === link[1]; }) ? '<a class="btnl" style="margin-top:12px" href="' + T + esc(link[1]) + '">Ir a …/t/' + esc(link[1]) + '</a>' : '');
    };
    box.addEventListener('input', render);
    var visited = gload('visitados', []);
    var p = token ? cli('GET', '/inicio').then(function (h) { return h.favorites.concat(h.recent); }) : Promise.resolve([]);
    p.then(function (list) {
      var slugs = list.map(function (b) { return b.slug; });
      var rest = visited.filter(function (s) { return slugs.indexOf(s) < 0; });
      return rest.length ? cli('GET', '/negocios?enlaces=' + encodeURIComponent(rest.join(','))).then(function (more) { return list.concat(more); }) : list;
    }).then(function (list) { allMine = list; render(); }, function () { allMine = []; render(); });
    runSearch();
    if (!back) box.focus();
  }

  // ---------- Mis pedidos ----------
  function prog(n, cls) { var h = ''; for (var i = 0; i < 4; i++) h += '<i class="' + (i < n ? 'on' : '') + '"></i>'; return '<div class="' + cls + '">' + h + '</div>'; }
  function nowCard(o) {
    curSym = o.currency || curSym;
    var filled = o.step >= 4 ? 4 : o.step + 1;
    return '<div class="card now"><div class="row"><div class="tile" style="background:var(--gs)">' + esc(o.emoji) + '</div><div class="sp" style="min-width:0"><b>' + esc(o.business) + ' · #' + o.number + '</b>' +
      '<div class="sm green">' + esc(o.statusText) + (o.arrive ? ' · llega ' + esc(o.arrive) : '') + '</div></div></div>' + prog(filled, 'prog2') +
      '<a class="btn" style="padding:11px;font-size:14px;margin-top:12px" href="' + esc(o.path) + '">Ver seguimiento</a></div>';
  }
  function pastCard(o) {
    curSym = o.currency || curSym;
    var c = cat(o.category);
    var mark = o.step === 4 ? '✅ ' : '';
    return '<div class="card oc"><div class="row"><div class="tile" style="background:' + c.soft + '">' + c.e + '</div><div class="sp" style="min-width:0"><b>' + esc(o.business) + ' · #' + o.number + '</b>' +
      '<div class="mut sm">' + (mark || esc(o.emoji) + ' ') + esc(o.statusText) + ' · ' + esc(day(o.at)) + ' · ' + arts(o.items) + '</div></div><b>' + esc(whole(o.total)) + '</b></div>' +
      '<div class="two"><a href="' + esc(o.path) + '">🧾 Ver detalle</a>' + (o.canRepeat ? '<button class="rep" data-a="repeat" data-id="' + o.id + '">🔁 Repetir</button>' : '') + '</div></div>';
  }
  function localOrders() {
    var out = [];
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i); var m = k && k.match(/^vp\.([a-z0-9-]+)\.orders$/);
        if (m) (JSON.parse(localStorage.getItem(k)) || []).forEach(function (o) { out.push({ slug: m[1], code: o.code, number: o.number, at: o.at }); });
      }
    } catch (e) { }
    return out.sort(function (a, b) { return b.at - a.at; }).slice(0, 10);
  }
  function showOrders() {
    showNav('pedidos');
    var head = '<div class="hd big"><div><h1>Mis pedidos</h1><div class="sub">' + (token ? 'De todos tus negocios' : 'Los que hiciste en este celular') + '</div></div></div>';
    var local = localOrders();
    var localHtml = local.length ? local.map(function (o) {
      return '<div class="card oc"><div class="row"><div class="tile" style="background:var(--gs)">🧾</div><div class="sp" style="min-width:0"><b>Pedido #' + esc(o.number) + '</b><div class="mut sm">…/t/' + esc(o.slug) + ' · ' + esc(when(o.at)) + '</div></div></div>' +
        '<div class="two"><a href="' + T + esc(o.slug) + '/p/' + esc(o.code) + '">🧾 Ver cómo va</a></div></div>';
    }).join('') : '';
    if (!token) {
      app.innerHTML = head + (localHtml || '<div class="empty"><div style="font-size:44px">🧾</div>Todavía no has hecho pedidos en este celular.</div>') +
        '<div class="card"><div class="ct">👤 Con tu cuenta los ves todos</div><p class="mut sm" style="margin:0">Desde cualquier celular, con <b>🔁 Repetir</b>.</p><div class="row2" style="margin-top:12px"><a class="btn" style="margin:0;padding:12px" href="/pedidos#crear">Crear cuenta</a><a class="btnl" href="/pedidos#entrar">Entrar</a></div></div>';
      return;
    }
    app.innerHTML = head + '<div id="olist"><div class="loading">Cargando…</div></div>';
    cli('GET', '/pedidos').then(function (list) {
      var el = document.getElementById('olist'); if (!el) return;
      var open = list.filter(function (o) { return !o.done; }), past = list.filter(function (o) { return o.done; });
      el.innerHTML = !list.length ? '<div class="empty"><div style="font-size:44px">🧾</div>Todavía no has hecho pedidos con tu cuenta.<br>Busca tu negocio en <a href="/pedidos"><b>Inicio</b></a> y pide.</div>'
        : (open.length ? '<div class="sec"><b>En curso</b></div>' + open.map(nowCard).join('') : '') + (past.length ? '<div class="sec"><b>Anteriores</b></div>' + past.map(pastCard).join('') : '');
    }, function (e) { if (!token) return showOrders(); var el = document.getElementById('olist'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function repeatOrder(id) {
    toast('Buscando los precios de hoy…');
    cli('POST', '/repetir', { id: +id }).then(function (r) {
      if (!r.items.length) { toast('Ya no hay nada de ese pedido: ' + r.missing.join(', ')); return; }
      var c = {}, nn = {}; r.items.forEach(function (i) { c[i.productId] = i.qty; if (i.note) nn[i.productId] = i.note; });
      try {
        localStorage.setItem('vp.' + r.slug + '.cart', JSON.stringify(c));
        localStorage.setItem('vp.' + r.slug + '.notes', JSON.stringify(nn));
        var f = JSON.parse(localStorage.getItem('vp.' + r.slug + '.form') || '{}') || {};
        if (r.zone) { f.zone = r.zone; localStorage.setItem('vp.' + r.slug + '.form', JSON.stringify(f)); }
      } catch (e) { }
      sset('repetir.' + r.slug, { missing: r.missing, changed: r.changed, extra: { ifMissing: r.ifMissing || '', note: r.note || '' } });
      goUrl(T + r.slug + '#carrito', 'push');
    }, function (e) { toast(e.message); });
  }

  // ---------- Cuenta ----------
  function menuItem(href, icon, text, right, attrs) {
    var inner = '<span class="ic">' + icon + '</span><span class="tx">' + text + '</span><span class="mut sm">' + (right || '') + ' ›</span>';
    return href ? '<a href="' + href + '">' + inner + '</a>' : '<button ' + attrs + '>' + inner + '</button>';
  }
  function showAccount() {
    showNav('cuenta');
    var m = me || { name: '', email: '', phone: '', addresses: [], favorites: [] };
    app.innerHTML = '<div class="card prof" style="margin-top:calc(16px + env(safe-area-inset-top))"><div class="av">' + esc(initials(m.name)) + '</div><div class="nm">' + esc(m.name) + '</div>' +
      '<div class="mut sm">' + esc(m.phone) + (m.verified ? ' · ✓ verificada' : '') + '</div><div class="mut sm">' + esc(m.email) + '</div>' +
      (m.verified ? '' : '<a href="/pedidos#verificar" class="warnl">✉️ Confirmar mi correo</a>') + '</div>' +
      '<div id="pts"></div>' +
      '<div class="card menu">' + menuItem('/pedidos#direcciones', '📍', 'Mis direcciones', String((m.addresses || []).length)) +
      menuItem('/pedidos#favoritos', '♡', 'Negocios favoritos', String((m.favorites || []).length)) + menuItem('/pedidos#rnc', '🧾', 'Mi RNC para facturas', gload('rnc', null) ? '✓' : '') +
      (pushOk() ? menuItem('', '🔔', 'Avisos en este celular', pushBusy ? '…' : pushOn('') ? 'Encendidos' : 'Apagados', 'data-a="pushacct"') : '') +
      menuItem('/pedidos#ayuda', '❓', 'Ayuda: cómo pedir') + menuItem('/pedidos#privacidad', '📜', 'Privacidad y términos') + '</div>' +
      '<div id="editme"></div>' + installCard(true) +
      '<div class="card menu">' + menuItem('', '✏️', 'Mis datos', 'Nombre y teléfono', 'data-a="editme"') + menuItem('/pedidos#mis-datos', '🔒', 'Lo que guardamos de ti', 'Ver') +
      '<button data-a="delask" class="danger"><span class="ic">🗑️</span><span class="tx">Borrar mi cuenta</span></button></div><div id="del"></div>' +
      '<button class="out" data-a="logout">Salir de mi cuenta</button>' + footer();
    cli('GET', '/puntos').then(function (list) {
      var el = document.getElementById('pts'); if (!el || !list.length) return;
      el.innerHTML = '<div class="sec"><b>Mis puntos</b></div><div class="ptsrow">' + list.map(function (p) {
        curSym = p.currency || curSym;
        return '<a class="card" href="' + T + esc(p.slug) + '"><div class="sm b">' + esc(p.business) + '</div><div class="v">⭐ ' + esc(group(p.points)) + '</div><div class="mut sm">= ' + esc(whole(p.pointsMoney)) + '</div></a>';
      }).join('') + '</div>';
    }, function () { });
    if (sget('editme')) { sset('editme', null); editMe(); } // "Cambiar" en Lo que guardamos de ti
    refreshMe().then(function (n) { if (n && (n.name !== m.name || n.verified !== m.verified || (n.addresses || []).length !== (m.addresses || []).length || (n.favorites || []).length !== (m.favorites || []).length) && location.hash === '#cuenta') showAccount(); });
  }
  function editMe() {
    var el = document.getElementById('editme'); if (!el) return;
    el.innerHTML = '<div class="card"><div class="ct">Mis datos</div>' + field('e-name', 'Nombre', me.name, 'autocomplete="name" maxlength="60"') + field('e-phone', 'Teléfono', me.phone, 'type="tel" maxlength="20"') +
      '<div class="mut sm" style="margin-top:8px">El correo no se cambia aquí: es con el que entras.</div><button class="btn" data-a="saveme">Guardar</button></div>';
    el.scrollIntoView({ block: 'center' });
  }
  // ---------- Lo que guardamos de ti (Ley 172-13: ver lo que guarda la cuenta y quedarse con una copia en PDF) ----------
  var myData = null, closeAsk = 0;
  function maskMail(e) { e = String(e || ''); var i = e.indexOf('@'); if (i < 1) return e; var u = e.slice(0, i); return u.slice(0, u.length <= 3 ? 1 : 3) + '•••' + e.slice(i); }
  function longDay(ms) { try { return new Date(ms).toLocaleDateString('es-DO', { day: 'numeric', month: 'short', year: 'numeric' }).replace(/\./g, '').replace(/ de /g, ' '); } catch (e) { return ''; } }
  function clock(ms) { try { return new Date(ms).toLocaleTimeString('es-DO', { hour: 'numeric', minute: '2-digit' }); } catch (e) { return ''; } }
  /** "hoy 6:53 a. m.", "ayer 4:10 p. m." o "20 dic". */
  function lastUse(ms) {
    var d = new Date(ms), t = new Date(), y = new Date(); y.setDate(t.getDate() - 1);
    if (d.toDateString() === t.toDateString()) return 'hoy ' + clock(ms);
    if (d.toDateString() === y.toDateString()) return 'ayer ' + clock(ms);
    return new Date(ms).getFullYear() === t.getFullYear() ? day(ms) : longDay(ms);
  }
  function kv(k, v, cls) { return '<div class="kv' + (cls ? ' ' + cls : '') + '"><span>' + k + '</span><b>' + v + '</b></div>'; }
  function showMyData() {
    showNav('cuenta');
    closeAsk = 0;
    app.innerHTML = header('Lo que guardamos de ti', '', '#cuenta') + '<div id="md"><div class="loading">Cargando…</div></div>';
    cli('GET', '/mis-datos').then(function (d) { myData = d; renderMyData(); },
      function (e) { if (!token) return showLogin('entrar'); var el = document.getElementById('md'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function deviceRow(v) {
    var phone = /^(Android|iPhone)/.test(v.name);
    var sub = v.current ? 'Este equipo · en uso ahora' : 'Último uso: ' + lastUse(v.lastUse);
    var ask = closeAsk === v.id;
    return '<div class="dev' + (ask ? ' ask' : '') + '"><span class="de">' + (phone ? '📱' : '💻') + '</span><div class="sp" style="min-width:0"><div>' + esc(v.name) + '</div>' +
      '<div class="mut sm">' + esc(sub) + '<span class="pronly"> · abierta desde ' + esc(longDay(v.since)) + '</span></div></div>' +
      (v.current || ask ? '' : '<button class="xdev noprint" data-a="devask" data-id="' + v.id + '">Cerrar</button>') + '</div>' +
      (ask ? '<div class="devq noprint"><b>¿Cerrar tu cuenta en ' + esc(v.name) + '?</b><div class="mut sm">Ese equipo sale de tu cuenta. Para volver a usarla allí hay que entrar otra vez con tu correo y tu contraseña.</div>' +
        '<div class="row2"><button class="btn sm red" data-a="devclose" data-id="' + v.id + '">Sí, cerrar</button><button class="btnl" data-a="devno">No</button></div></div>' : '');
  }
  function renderMyData() {
    var el = document.getElementById('md'); if (!el || !myData) return;
    var d = myData, adr = d.addresses || [], fav = d.favorites || [], ords = d.orders || [];
    var mailOk = d.verified ? ' <span class="ok">✓</span>' : ' <span class="mut sm">(sin confirmar)</span>';
    var favNames = fav.map(function (f) { return f.name; });
    var favText = !fav.length ? 'Ninguno' : favNames.slice(0, 3).join(', ') + (fav.length > 3 ? ' y ' + (fav.length - 3) + ' más' : '');
    var ordText = !d.ordersCount ? 'Ninguno todavía' : d.ordersCount + (d.ordersCount === 1 ? ' pedido' : ' pedidos');
    el.innerHTML = '<div class="pronly prhead"><b>Vitrina Pedidos</b> · copia del ' + esc(longDay(Date.now())) + ', ' + esc(clock(Date.now())) + '</div>' +
      '<p class="mdintro">Esto es todo lo que Vitrina Pedidos guarda de tu cuenta. Solo se usa para que los negocios preparen y te lleven tus pedidos.</p>' +
      '<div class="card mdc"><div class="mdh"><b>Tu cuenta</b><button class="lnk noprint" data-a="mdedit">Cambiar</button></div>' +
      kv('Nombre', esc(d.name)) + kv('Teléfono', esc(d.phone)) +
      kv('Correo', '<span class="noprint">' + esc(maskMail(d.email)) + '</span><span class="pronly">' + esc(d.email) + '</span>' + mailOk) +
      kv('Desde', esc(longDay(d.since))) + '</div>' +
      '<div class="card mdc"><div class="mdh"><b>Direcciones (' + adr.length + ')</b><a class="lnk noprint" href="/pedidos#direcciones">Ver</a></div>' +
      (adr.length ? adr.map(function (a) {
        var zone = a.zone && a.address.toLowerCase().indexOf(a.zone.toLowerCase()) < 0 ? a.zone : ''; // sin repetir el sector
        return kv(esc(a.label), esc([a.address, zone].filter(Boolean).join(' · ')) +
          '<span class="pronly mut sm">' + esc([a.reference ? 'Referencia: ' + a.reference : '', a.lat != null ? 'punto en el mapa guardado' : ''].filter(Boolean).join(' · ')) + '</span>');
      }).join('') : '<div class="mut sm">No tienes direcciones guardadas.</div>') + '</div>' +
      '<div class="card mdc"><div class="mdh"><b>Pedidos y favoritos</b></div>' +
      '<a class="kv go" href="/pedidos#pedidos"><span>Pedidos</span><b>' + esc(ordText) + '</b><i class="noprint">›</i></a>' +
      '<a class="kv go" href="/pedidos#favoritos"><span>Favoritos</span><b><span class="noprint">' + esc(favText) + '</span><span class="pronly">' + esc(favNames.join(', ') || 'Ninguno') + '</span></b><i class="noprint">›</i></a></div>' +
      (ords.length ? '<div class="card mdc pronly"><div class="mdh"><b>Tus pedidos</b></div><table class="prt"><tr><th>Fecha</th><th>Negocio</th><th>Pedido</th><th>Total</th><th>Cómo quedó</th></tr>' +
        ords.map(function (o) { curSym = o.currency || curSym; return '<tr><td>' + esc(longDay(o.at)) + '</td><td>' + esc(o.business) + '</td><td>#' + esc(o.number) + '</td><td>' + esc(whole(o.total)) + '</td><td>' + esc(o.status) + '</td></tr>'; }).join('') +
        '</table>' + (d.ordersCount > ords.length ? '<div class="mut sm">Y ' + (d.ordersCount - ords.length) + ' más antiguos.</div>' : '') + '</div>' : '') +
      '<div class="card mdc"><div class="mdh"><b>Equipos con tu cuenta abierta</b></div>' + (d.devices || []).map(deviceRow).join('') + '</div>' +
      '<button class="btn dark noprint" data-a="mdpdf">📄 Guardar en PDF</button>' +
      '<p class="mdnote">' + esc(d.note) + '</p>';
  }
  function printData() {
    var t = document.title;
    document.title = 'Lo que guardamos de ti - Vitrina Pedidos';
    function back() { document.title = t; window.removeEventListener('afterprint', back); }
    window.addEventListener('afterprint', back);
    toast('Elige “Guardar como PDF” en la ventana que sale', 4000);
    setTimeout(function () { try { window.print(); } catch (e) { toast('Este navegador no puede guardar en PDF'); } }, 300);
  }
  function showFavorites() {
    showNav('cuenta');
    app.innerHTML = header('Negocios favoritos', 'Toca el ♡ arriba en la página de un negocio', '#cuenta') + '<div id="favs"><div class="loading">Cargando…</div></div>';
    cli('GET', '/inicio').then(function (h) {
      var el = document.getElementById('favs'); if (!el) return;
      el.innerHTML = h.favorites.length ? h.favorites.map(ncard).join('') : '<div class="empty"><div style="font-size:40px">♡</div>Todavía no tienes favoritos.<br>Abre un negocio y toca el ♡ de arriba.</div>';
    }, function (e) { var el = document.getElementById('favs'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  /** "Mi RNC para facturas": se guarda solo en este celular y sale lleno al pedir "Factura con RNC". */
  function showRnc() {
    showNav('cuenta');
    var r = gload('rnc', null) || { num: '', name: '' };
    app.innerHTML = header('Mi RNC para facturas', 'Para tu comprobante fiscal', '#cuenta') +
      '<div class="card"><div class="mut sm">Se guarda solo en este celular. Al confirmar un pedido, toca <b>Factura con RNC</b> y sale lleno.</div>' +
      field('rnc-num', 'RNC o cédula', r.num, 'inputmode="numeric" maxlength="13"') + field('rnc-name', 'Nombre o razón social', r.name, 'maxlength="120"') +
      '<button class="btn" data-a="rncsave">Guardar</button>' + (r.num ? '<button class="lnk" style="display:block;margin:8px auto 0" data-a="rncdel">Borrar</button>' : '') + '</div>';
  }

  function showAddresses() {
    showNav('cuenta');
    var list = (me && me.addresses) || [];
    app.innerHTML = header('Mis direcciones', 'Para pedir más rápido', '#cuenta') +
      (list.length ? '<div class="card list">' + list.map(function (a) {
        return '<div class="crow"><div class="tile" style="background:var(--gs);font-size:20px">' + (a.label === 'Trabajo' ? '💼' : a.label === 'Casa' ? '🏠' : '📍') + '</div><div class="sp" style="min-width:0"><div class="cn">' + esc(a.label) + '</div><div class="sm">' + esc(a.address) + '</div>' +
          '<div class="mut sm">' + esc([a.reference, a.zone, a.lat != null ? 'punto en el mapa ✓' : ''].filter(Boolean).join(' · ')) + '</div></div><a class="lnk" href="/pedidos#direccion/' + a.id + '">Cambiar</a></div>';
      }).join('') + '</div>' : '<div class="empty">Todavía no tienes direcciones guardadas.</div>') +
      '<a class="btn" href="/pedidos#direccion/nueva">+ Agregar una dirección</a>';
  }
  var addrForm = null;
  function showAddressForm(id) {
    showNav('cuenta');
    var a = ((me && me.addresses) || []).filter(function (x) { return String(x.id) === id; })[0];
    if (!addrForm || addrForm.key !== id) addrForm = a ? { key: id, id: a.id, label: a.label, address: a.address, reference: a.reference, zone: a.zone, lat: a.lat, lng: a.lng } : { key: id, id: 0, label: 'Casa', address: '', reference: '', zone: '', lat: null, lng: null };
    var f = addrForm;
    var labels = ['Casa', 'Trabajo'];
    var other = labels.indexOf(f.label) < 0;
    app.innerHTML = header(a ? 'Cambiar dirección' : 'Dirección nueva', 'Mis direcciones', '#direcciones') + '<div class="card">' +
      '<div class="seg">' + labels.concat(['Otra']).map(function (l) { var on = l === 'Otra' ? other : f.label === l; return '<button data-a="alabel" data-v="' + l + '" class="' + (on ? 'on' : '') + '">' + l + '</button>'; }).join('') + '</div>' +
      (other ? field('a-label', 'Nombre (ej.: Casa de mami)', f.label === 'Otra' ? '' : f.label, 'maxlength="30"') : '') +
      field('a-address', 'Dirección', f.address, 'autocomplete="street-address" maxlength="200" placeholder="Calle 5 #12, Los Mina"') +
      field('a-reference', 'Referencia', f.reference, 'maxlength="160" placeholder="Casa verde, frente al colmado"') +
      field('a-zone', 'Sector', f.zone, 'maxlength="60" placeholder="Los Mina"') +
      '<div>' + (f.lat != null ? '<span class="green">📍 Ubicación guardada ✓</span> <button class="lnk" data-a="aloc">Cambiar</button> <button class="lnk" data-a="anoloc">Quitar</button>' : '<button class="lnk" data-a="aloc">📍 Usar mi ubicación</button>') + '</div>' +
      (lastErr ? '<div class="err-msg">' + esc(lastErr) + '</div>' : '') +
      '<button class="btn" data-a="asave">Guardar</button>' + (a ? '<button class="btnl" style="margin-top:10px" data-a="adel">Borrar esta dirección</button>' : '') + '</div>';
    lastErr = '';
    ['label', 'address', 'reference', 'zone'].forEach(function (k) { var e = document.getElementById('a-' + k); if (e) e.addEventListener('input', function () { f[k] = e.value; }); });
  }

  // ---------- Toques ----------
  document.addEventListener('click', function (e) {
    var t = e.target.closest('[data-a],[data-back]'); if (!t || t.closest('#nav')) return;
    if (t.hasAttribute('data-back')) { sset('back', location.pathname + location.hash); if (!t.getAttribute('data-a')) return; }
    var a = t.getAttribute('data-a'), id = t.getAttribute('data-id');
    if (a === 'add' || a === 'plus') { if (a === 'add') addOne(id); else setQty(id, (cart[id] || 0) + step(product(id))); after(); }
    else if (a === 'minus') { setQty(id, (cart[id] || 0) - step(product(id))); after(); }
    else if (a === 'sheet') openSheet(id);
    else if (a === 'sheetx') dismissSheet();
    else if (a === 'sq') { sheet.q = +t.getAttribute('data-v'); sheet.other = false; renderSheet(); }
    else if (a === 'sother') { sheet.other = true; renderSheet(); }
    else if (a === 'sminus' || a === 'splus') { var sp = product(sheet.id); sheet.q = Math.max(step(sp), Math.min(sp.max, sheet.q + (a === 'splus' ? step(sp) : -step(sp)))); renderSheet(); }
    else if (a === 'snchip') { var sn = document.getElementById('snote'); if (sn) sheet.note = sn.value; sheet.note = addChip(sheet.note, t.getAttribute('data-v')); renderSheet(); }
    else if (a === 'sadd') { var had = cart[sheet.id] > 0; var sn2 = document.getElementById('snote'); if (sn2) sheet.note = sn2.value; setQty(sheet.id, sheet.q); setNote(sheet.id, sheet.note); dismissSheet(); after(); toast(had ? 'Listo: cambiado en el carrito' : 'Agregado al carrito'); }
    else if (a === 'cnote') openSheet(id, true);
    else if (a === 'sdel') { setQty(sheet.id, 0); dismissSheet(); after(); toast('Quitado del carrito'); }
    else if (a === 'tab') pickTab(t.getAttribute('data-t'));
    else if (a === 'go') goUrl(t.getAttribute('data-h'), 'push');
    else if (a === 'up') up(t.getAttribute('data-h'), !t.hasAttribute('data-s'));
    else if (a === 'miss') { extra.ifMissing = t.getAttribute('data-v'); renderCart(quote); }
    else if (a === 'pay') { keepFields(); extra.pay = t.getAttribute('data-v'); renderCheckout(quote); }
    else if (a === 'pts') { keepFields(); extra.usePoints = !extra.usePoints; renderCheckout(quote); }
    else if (a === 'dcat') { dirState.cat = dirState.cat === t.getAttribute('data-v') ? '' : t.getAttribute('data-v'); sset('dir', dirState); if (location.hash === '#buscar') runSearch(); else loadDirectory(); }
    else if (a === 'dopen') { dirState.open = !dirState.open; sset('dir', dirState); if (location.hash === '#buscar') runSearch(); else loadDirectory(); }
    else if (a === 'rnc') {
      keepFields(); extra.rnc = !extra.rnc;
      var saved = gload('rnc', null); if (extra.rnc && saved && !extra.rncNum) { extra.rncNum = saved.num; extra.rncName = saved.name; }
      renderCheckout(quote);
    }
    else if (a === 'addr') {
      keepFields();
      var found = ((me && me.addresses) || []).filter(function (x) { return String(x.id) === id; })[0] || curAddress();
      if (found) useAddress(found);
      getQuote(true).then(renderCheckout);
    }
    else if (a === 'other') { keepFields(); extra.otherAddr = true; extra.addr = null; form.address = ''; form.reference = ''; extra.lat = null; extra.lng = null; renderCheckout(quote); }
    else if (a === 'editwho') { extra.editWho = true; renderCheckout(quote); }
    else if (a === 'place') place();
    else if (a === 'loc') locate(function () { renderCheckout(quote); });
    else if (a === 'wa' && shop.whatsapp) window.open('https://wa.me/' + shop.whatsapp, '_blank', 'noopener');
    else if (a === 'fav') toggleFav();
    else if (a === 'share') {
      var url = location.origin + '/t/' + slug; // el enlace corto de siempre (el servidor lo abre en /pedidos/t/…)
      if (navigator.share) navigator.share({ title: shop.name, text: 'Pide a ' + shop.name + ' desde tu celular', url: url }).catch(function () { });
      else if (navigator.clipboard) navigator.clipboard.writeText(url).then(function () { toast('Enlace copiado'); });
    }
    // La app
    else if (a === 'pickaddr') pickAddress();
    else if (a === 'setaddr') { gsave('addr', +id); dismissSheet(); showHome(); }
    else if (a === 'lmode') { lastErr = ''; goHash(t.getAttribute('data-v'), 'replace'); }
    else if (a === 'login') doLogin(false);
    else if (a === 'register') doLogin(true);
    else if (a === 'verify') {
      var code = (document.getElementById('v-code') || {}).value || '';
      cli('POST', '/verificar', { code: code }).then(function (m) { setMe(m); toast('¡Correo confirmado!'); afterLogin(); }, function (er) { lastErr = er.message; showVerify(); });
    }
    else if (a === 'resend') cli('POST', '/verificar/otro').then(function (r) { toast(r.message); }, function (er) { toast(er.message); });
    else if (a === 'forgot' || a === 'forgot-again') {
      var em = a === 'forgot' ? (document.getElementById('r-email') || {}).value || '' : sget('olvide');
      cli('POST', '/olvide', { email: em }).then(function (r) { sset('olvide', em.trim()); loginForm.email = em; toast(r.message); showForgot(); }, function (er) { lastErr = er.message; showForgot(); });
    }
    else if (a === 'reset') {
      cli('POST', '/restablecer', { email: sget('olvide') || '', code: (document.getElementById('r-code') || {}).value || '', password: (document.getElementById('r-pass') || {}).value || '' })
        .then(function (r) { sset('olvide', null); setSession(r.token, r.me); toast('Listo: ya tienes tu contraseña nueva'); afterLogin(); }, function (er) { lastErr = er.message; showForgot(); });
    }
    else if (a === 'repeat') repeatOrder(id);
    else if (a === 'install' && installEvt) { installEvt.prompt(); installEvt.userChoice.then(function () { installEvt = null; var b = document.getElementById('install'); if (b) b.outerHTML = installCard(); }); }
    else if (a === 'noinstall') { gsave('noinstall', true); var b = document.getElementById('install'); if (b) b.outerHTML = '<span id="install"></span>'; }
    else if (a === 'editme') editMe();
    else if (a === 'saveme') cli('POST', '/yo', { name: document.getElementById('e-name').value, phone: document.getElementById('e-phone').value }).then(function (m) { setMe(m); toast('Guardado'); showAccount(); }, function (er) { toast(er.message); });
    else if (a === 'mdedit') { sset('editme', 1); up('#cuenta'); }
    else if (a === 'mdpdf') printData();
    else if (a === 'devask') { closeAsk = +id; renderMyData(); }
    else if (a === 'devno') { closeAsk = 0; renderMyData(); }
    else if (a === 'devclose') cli('DELETE', '/equipos/' + id).then(function (list) { closeAsk = 0; if (myData) myData.devices = list; renderMyData(); toast('Listo: se cerró tu cuenta en ese equipo'); },
      function (er) { closeAsk = 0; toast(er.message); cli('GET', '/equipos').then(function (list) { if (myData) { myData.devices = list; renderMyData(); } }, function () { }); });
    else if (a === 'rncsave') {
      var num = document.getElementById('rnc-num').value.trim(), nm = document.getElementById('rnc-name').value.trim();
      if (num.replace(/\D/g, '').length < 9) { toast('Revisa el RNC o la cédula'); return; }
      gsave('rnc', { num: num, name: nm }); toast('Guardado en este celular'); up('#cuenta');
    }
    else if (a === 'rncdel') { gsave('rnc', null); toast('Borrado'); showRnc(); }
    else if (a === 'logout') cli('POST', '/salir').then(null, function () { }).then(function () { setSession('', null); gsave('addr', null); toast('Saliste de tu cuenta'); goTab(''); });
    else if (a === 'delask') {
      var d = document.getElementById('del');
      d.innerHTML = '<div class="card danger-card"><div class="ct">¿Borrar tu cuenta?</div><p class="mut sm">Se borran tus datos, tus direcciones, tus favoritos y la lista de tus pedidos. No se puede deshacer. Cada negocio conserva los pedidos que le hiciste para su contabilidad.</p>' +
        field('d-pass', 'Tu contraseña', '', 'type="password" autocomplete="current-password" maxlength="128"') + '<button class="btn red" data-a="delete">Borrar mi cuenta</button></div>';
      d.scrollIntoView({ block: 'center' });
    }
    else if (a === 'delete') cli('POST', '/borrar', { password: document.getElementById('d-pass').value }).then(function () { setSession('', null); gsave('addr', null); toast('Tu cuenta se borró'); goTab(''); }, function (er) { toast(er.message); });
    else if (a === 'alabel') { var v = t.getAttribute('data-v'); addrForm.label = v; showAddressForm(addrForm.key); }
    else if (a === 'aloc') locate(function (la, ln) { addrForm.lat = la; addrForm.lng = ln; showAddressForm(addrForm.key); });
    else if (a === 'anoloc') { addrForm.lat = null; addrForm.lng = null; showAddressForm(addrForm.key); }
    else if (a === 'asave') {
      var f = addrForm;
      cli('POST', '/direcciones', { id: f.id, label: f.label === 'Otra' ? 'Otra' : f.label, address: f.address, reference: f.reference, zone: f.zone, lat: f.lat, lng: f.lng })
        .then(function (m) { setMe(m); addrForm = null; toast('Dirección guardada'); up('#direcciones'); }, function (er) { lastErr = er.message; showAddressForm(f.key); });
    }
    else if (a === 'adel') cli('DELETE', '/direcciones/' + addrForm.id).then(function (m) { setMe(m); addrForm = null; toast('Dirección borrada'); up('#direcciones'); }, function (er) { toast(er.message); });
  });
  document.addEventListener('keydown', function (e) { if (e.key === 'Escape' && document.getElementById('ov')) dismissSheet(); });
  function toggleFav() {
    if (!token) { sset('back', location.pathname); toast('Entra a tu cuenta para guardar tus favoritos'); goUrl('/pedidos#entrar', 'push'); return; }
    var on = !isFav(shop.slug);
    cli('POST', '/favoritos', { slug: shop.slug, on: on }).then(function (m) { setMe(m); toast(on ? 'Guardado en tus favoritos ♥' : 'Quitado de tus favoritos'); var b = app.querySelector('[data-a=fav]'); if (b) { b.textContent = on ? '♥' : '♡'; b.classList.toggle('on', on); } },
      function (er) { toast(er.message); });
  }
  function after() {
    if (location.hash === '#carrito') { if (!items().length) { up(''); return; } getQuote().then(renderCart, function (e) { toast(e.message); }); }
    else { renderGrid(); renderBar(); }
  }
  function locate(done) {
    if (!navigator.geolocation) { toast('Este celular no puede dar la ubicación'); return; }
    keepFields(); toast('Buscando tu ubicación…', 20000);
    function ok(p) { extra.lat = p.coords.latitude; extra.lng = p.coords.longitude; done(p.coords.latitude, p.coords.longitude); toast('Ubicación lista'); }
    // Cada falla con su porqué: sin permiso, con la ubicación del celular apagada o sin señal a tiempo.
    function fail(er) {
      var code = er && er.code;
      if (code === 1) toast(inApk() ? 'Sin permiso de ubicación: en Ajustes del celular → Apps → Vitrina Pedidos → Ubicación, elige "Permitir"' : 'Sin permiso de ubicación: dale permiso a esta página (el candado o los ⋮ de arriba → Permisos → Ubicación)', 6000);
      else if (code === 2) toast('Enciende la ubicación del celular (GPS) y vuelve a intentar, o escribe una buena referencia', 6000);
      else toast('La ubicación no llegó a tiempo. Vuelve a intentar o escribe una buena referencia', 6000);
    }
    // Primero la precisa; si no llega a tiempo, la aproximada (la de la red), que casi siempre llega.
    navigator.geolocation.getCurrentPosition(ok, function (er) {
      if (er && er.code === 1) return fail(er);
      navigator.geolocation.getCurrentPosition(ok, fail, { enableHighAccuracy: false, timeout: 15000, maximumAge: 120000 });
    }, { enableHighAccuracy: true, timeout: 12000 });
  }
  // Con la sesión abierta, los datos de la cuenta se refrescan al abrir (favoritos y direcciones al día).
  if (token && !inApp) refreshMe().then(function () { if (shop && !location.hash && !(parts[2])) keepPlace(showShop); });
  navInit();
  if (!pending()) route();
})();
