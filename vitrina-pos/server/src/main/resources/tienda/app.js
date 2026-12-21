// Vitrina Pedidos: la app de los clientes. Sin nada de afuera; los datos vienen de /v1/tienda/<enlace>/… y /v1/clientes/…
// Fase 1, la página de cada negocio (/t/<enlace>): la tienda, el carrito (#carrito), confirmar (#pagar), el seguimiento
// (/t/<enlace>/p/<clave>) y privacidad, términos y ayuda.
// Fase 2, la app (/pedidos): Inicio (favoritos, donde has pedido y "Repetir tu último pedido"), Buscar, Mis pedidos y
// Cuenta (entrar, crear cuenta, confirmar el correo, direcciones, descargar mis datos, borrar la cuenta). Se instala desde
// el navegador (Android "Instalar app", iPhone "Agregar a inicio").
// Fase 3: el directorio de los negocios en Inicio y Buscar (categorías, "Abierto ahora", "Te llevan a <sector>" y buscar
// productos), "Tarjeta ahora" (paga en la pasarela del negocio: /t/<enlace>/pago/<clave> es el resultado), "Usar mis puntos",
// "⭐ Ganarás N puntos" y el fiao de los clientes vinculados.
(function () {
  'use strict';
  var parts = location.pathname.split('/').filter(Boolean); // ["t", slug, ...] o ["pedidos"]
  var inApp = parts[0] === 'pedidos';
  var slug = inApp ? '' : (parts[1] || '').toLowerCase();
  var api = '/v1/tienda/' + encodeURIComponent(slug);
  var app = document.getElementById('app');
  var nav = document.getElementById('nav');
  var shop = null, quote = null, quoteKey = '', status = null, pollTimer = null, busy = false, lastErr = '';
  var tab = 'ALL', search = '';
  var mineInfo = null; // fase 3: la cuenta en este negocio (vinculada, puntos, fiao)
  var dirState = { cat: '', open: false };
  var KEY = 'vp.' + slug;
  function load(k, d) { try { var v = localStorage.getItem(KEY + '.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  function save(k, v) { try { localStorage.setItem(KEY + '.' + k, JSON.stringify(v)); } catch (e) { } }
  // Lo de la cuenta y la app va en llaves comunes (no por negocio).
  function gload(k, d) { try { var v = localStorage.getItem('vp:' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  function gsave(k, v) { try { if (v == null) localStorage.removeItem('vp:' + k); else localStorage.setItem('vp:' + k, JSON.stringify(v)); } catch (e) { } }
  function sget(k) { try { var v = sessionStorage.getItem('vp:' + k); return v ? JSON.parse(v) : null; } catch (e) { return null; } }
  function sset(k, v) { try { if (v == null) sessionStorage.removeItem('vp:' + k); else sessionStorage.setItem('vp:' + k, JSON.stringify(v)); } catch (e) { } }

  var cart = load('cart', {}); // id -> qty
  var form = Object.assign({ name: '', phone: '', address: '', reference: '', zone: '', remember: true }, load('form', {}) || {});
  var extra = { ifMissing: 'CAMBIAR', note: '', pay: '', changeFor: '', rnc: false, rncNum: '', rncName: '', lat: null, lng: null, photo: '', photoUrl: '', website: '',
    addr: null, otherAddr: false, saveAddr: true, saveLabel: 'Casa', editWho: false };

  // La sesión de la cuenta (la ficha la da el servidor; aquí solo se guarda para mandarla).
  var token = gload('ses', '');
  var me = token ? gload('me', null) : null;

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  var curSym = 'RD$';
  function sym() { return (shop && shop.currency) || (status && status.currency) || curSym; }
  function group(n) { return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ','); }
  function money(c) { var neg = c < 0; c = Math.abs(Math.round(c)); return (neg ? '−' : '') + sym() + group(Math.floor(c / 100)) + '.' + String(c % 100).padStart(2, '0'); }
  function whole(c) { return c % 100 === 0 ? sym() + group(Math.round(c / 100)) : money(c); }
  function plain(c) { return group(Math.floor(Math.round(c) / 100)) + '.' + String(Math.round(c) % 100).padStart(2, '0'); }
  function qtyText(q) { return (Math.round(q * 1000) / 1000).toString(); }
  function toast(t) { var d = document.createElement('div'); d.className = 'toast'; d.textContent = t; document.body.appendChild(d); setTimeout(function () { d.remove(); }, 2800); }
  function when(ms) {
    try { return new Date(ms).toLocaleString('es-DO', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' }); } catch (e) { return ''; }
  }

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

  function setSession(t, m) { token = t || ''; me = t ? m : null; gsave('ses', token || null); gsave('me', me); }
  function setMe(m) { me = m; gsave('me', m); }
  function refreshMe() { if (!token) return Promise.resolve(null); return cli('GET', '/yo').then(function (m) { setMe(m); return m; }, function () { return me; }); }
  function isFav(s) { return !!(me && me.favorites && me.favorites.indexOf(s) >= 0); }

  // Los negocios que abrió en este celular (para Inicio sin cuenta).
  function visit(s) { var v = gload('visitados', []).filter(function (x) { return x !== s; }); v.unshift(s); gsave('visitados', v.slice(0, 12)); }

  // ---------- Instalar la app ----------
  var installEvt = null;
  window.addEventListener('beforeinstallprompt', function (e) { e.preventDefault(); installEvt = e; var b = document.getElementById('install'); if (b) b.outerHTML = installCard(); });
  function isIOS() { return /iPhone|iPad|iPod/.test(navigator.userAgent); }
  function standalone() { return (window.matchMedia && window.matchMedia('(display-mode: standalone)').matches) || navigator.standalone === true; }
  function installCard(always) {
    if (standalone() || (!always && gload('noinstall', false))) return '<span id="install"></span>';
    var x = always ? '' : '<button class="x" data-a="noinstall" aria-label="No mostrar">✕</button>';
    if (installEvt) return '<div class="card install" id="install">' + x + '<div class="ic">📲</div><div><b>Instala Vitrina Pedidos</b><div class="mut">Ábrela desde tu pantalla como una app, más rápido.</div></div>' +
      '<button class="pill" data-a="install">Instalar</button></div>';
    if (isIOS()) return '<div class="card install" id="install">' + x + '<div class="ic">📲</div><div><b>Ponla en tu pantalla de inicio</b><div class="mut">Toca <b>Compartir</b> <span class="shr">⬆︎</span> abajo y después <b>Agregar a inicio</b>.</div></div></div>';
    if (always) return '<div class="card install" id="install"><div class="ic">📲</div><div><b>Instala Vitrina Pedidos</b><div class="mut">En Android: menú ⋮ del navegador → <b>Instalar app</b> (o <b>Agregar a la pantalla principal</b>). En iPhone: <b>Compartir</b> → <b>Agregar a inicio</b>.</div></div></div>';
    return '<span id="install"></span>';
  }
  if ('serviceWorker' in navigator) window.addEventListener('load', function () { navigator.serviceWorker.register('/sw-pedidos.js', { scope: '/' }).catch(function () { }); });

  // ---------- La barra de abajo: Inicio · Buscar · Mis pedidos · Cuenta ----------
  function showNav(active) {
    if (!active) { nav.hidden = true; document.body.classList.remove('has-nav'); return; }
    var items = [['inicio', '🏠', 'Inicio', '/pedidos'], ['buscar', '🔎', 'Buscar', '/pedidos#buscar'], ['pedidos', '🧾', 'Mis pedidos', '/pedidos#pedidos'], ['cuenta', '👤', 'Cuenta', '/pedidos#cuenta']];
    nav.innerHTML = items.map(function (i) { return '<a href="' + i[3] + '" class="' + (i[0] === active ? 'on' : '') + '"><span>' + i[1] + '</span>' + i[2] + '</a>'; }).join('');
    nav.hidden = false; document.body.classList.add('has-nav');
  }
  nav.addEventListener('click', function (e) {
    var a = e.target.closest('a'); if (!a) return;
    // Dentro de /pedidos solo cambia la vista (sin volver a cargar la página).
    if (inApp && a.getAttribute('href').indexOf('/pedidos') === 0) { e.preventDefault(); var h = a.getAttribute('href').replace('/pedidos', '') || '#'; if (location.hash === h || (h === '#' && !location.hash)) route(); else location.hash = h; window.scrollTo(0, 0); }
  });

  // ---------- Carrito ----------
  function product(id) { if (!shop) return null; for (var i = 0; i < shop.products.length; i++) if (shop.products[i].id == id) return shop.products[i]; return null; }
  function items() { return Object.keys(cart).filter(function (id) { return cart[id] > 0; }).map(function (id) { return { productId: +id, qty: cart[id] }; }); }
  function count() { return items().reduce(function (n, i) { var p = product(i.productId); return n + (p && p.weighed ? 1 : Math.round(i.qty)); }, 0); }
  function estimate() { return items().reduce(function (t, i) { var p = product(i.productId); return t + (p ? Math.round(p.price * i.qty) : 0); }, 0); }
  function step(p) { return p.weighed ? 0.5 : 1; }
  function setQty(id, q) {
    var p = product(id); if (!p) return;
    q = Math.max(0, Math.min(p.max, Math.round(q / step(p)) * step(p)));
    if (q <= 0) delete cart[id]; else cart[id] = q;
    save('cart', cart); quote = null;
  }
  function addOne(id) { var p = product(id); if (!p) return; setQty(id, (cart[id] || 0) + (cart[id] ? step(p) : 1)); }
  function cleanCart() { Object.keys(cart).forEach(function (id) { if (!product(id)) delete cart[id]; }); save('cart', cart); }

  function getQuote(force) {
    var key = JSON.stringify([items(), form.zone]);
    if (!force && quote && key === quoteKey) return Promise.resolve(quote);
    return req('POST', '/cotizar', { items: items(), zone: form.zone || '' }).then(function (q) { quote = q; quoteKey = key; return q; });
  }

  // ---------- Vistas ----------
  function route() {
    clearInterval(pollTimer);
    lastErr = '';
    if (inApp) return appRoute();
    var view = parts[2] || '';
    if (view === 'p') return showStatus(parts[3] || '');
    if (view === 'pago') return showPayResult((parts[3] || '').toUpperCase());
    if (view === 'privacidad' || view === 'terminos' || view === 'ayuda') return showDoc(view);
    var h = location.hash;
    if (!shop) return loadShop().then(route, function (e) { showNav(null); app.innerHTML = '<div class="empty"><div style="font-size:44px">🏪</div><h2>' + esc(e.message) + '</h2><p class="mut">Pídele al negocio su enlace otra vez.</p><a class="btnl" href="/pedidos">Ir a Vitrina Pedidos</a></div>'; });
    if (h === '#carrito') return showCart();
    if (h === '#pagar') return showCheckout();
    return showShop();
  }

  function loadShop() {
    var qs = null; try { qs = new URLSearchParams(location.search).get('q'); } catch (e) { }
    if (qs) search = qs.slice(0, 60);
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

  function hero() {
    var s = shop;
    var logo = s.logo ? '<img alt="" src="' + esc(s.logo) + '">' : (s.initials ? esc(s.initials) : '🛒');
    var line1 = [s.openText, '🛵 ' + s.eta, 'Envío ' + (s.zones.length > 1 ? 'desde ' : '') + whole(s.fee)].join(' · ');
    var line2 = [s.minimum > 0 ? 'Pedido mínimo ' + whole(s.minimum) : '', s.methodsText].filter(Boolean).join(' · ');
    var mine = load('orders', []);
    var fav = isFav(s.slug);
    return '<div class="hero"><div class="top"><a class="back" href="/pedidos" aria-label="Vitrina Pedidos">←</a><span>' +
      (s.whatsapp ? '<button data-a="wa" aria-label="WhatsApp">💬</button>' : '') +
      '<button data-a="fav" class="fav' + (fav ? ' on' : '') + '" aria-label="' + (fav ? 'Quitar de favoritos' : 'Guardar en favoritos') + '">' + (fav ? '♥' : '♡') + '</button>' +
      '<button data-a="share" aria-label="Compartir">🔗</button></span></div>' +
      '<div class="biz"><div class="logo">' + logo + '</div><div><h1>' + esc(s.name) + '</h1><div class="info">' + esc(line1) + '</div><div class="info">' + esc(line2) + '</div>' +
      (s.freeFrom > 0 ? '<span class="pillw">Envío gratis desde ' + esc(whole(s.freeFrom)) + '</span>' : '') + '</div></div></div>' +
      (!s.open ? '<div class="banner red"><b>' + esc(s.openText) + '.</b> Puedes ver el catálogo; los pedidos se reciben en el horario: ' + esc(s.hours) + '.</div>' : '') +
      (s.busy ? '<div class="banner warn">⏳ Hay muchos pedidos ahora: el tiempo de entrega es un poco más largo.</div>' : '') +
      (!s.guest && !token ? '<div class="banner ok">👤 ' + esc(s.name) + ' recibe pedidos de clientes con cuenta. <a href="/pedidos#entrar" data-back="1">Entra</a> o <a href="/pedidos#crear" data-back="1">crea tu cuenta</a>.</div>' : '') +
      (mine.length ? '<div class="banner ok">🧾 Tu pedido #' + esc(mine[0].number) + ' · <a href="/t/' + esc(slug) + '/p/' + esc(mine[0].code) + '">Ver cómo va</a></div>' : '') +
      (mineInfo && mineInfo.linked && mineInfo.pointsOn && mineInfo.points > 0 ? '<div class="banner ok">⭐ Tienes <b>' + esc(group(mineInfo.points)) + ' puntos</b> (' + esc(whole(mineInfo.pointsMoney)) + ') en ' + esc(s.name) + '. Úsalos al pagar.</div>' : '');
  }

  function card(p) {
    var q = cart[p.id] || 0;
    var img = p.photo ? '<img loading="lazy" alt="" src="' + esc(p.photo) + '">' : esc(p.emoji);
    var unit = p.weighed ? ' <span class="u">/ ' + esc(p.unit) + '</span>' : '';
    var ctl = q > 0 ? '<div class="stepper"><button data-a="minus" data-id="' + p.id + '" aria-label="Menos">−</button><span>' + esc(qtyText(q)) + '</span><button data-a="plus" data-id="' + p.id + '" aria-label="Más">+</button></div>'
      : '<button class="add" data-a="add" data-id="' + p.id + '" aria-label="Agregar ' + esc(p.name) + '">+</button>';
    return '<div class="pc"><div class="im">' + img + '</div>' + (p.badge ? '<span class="badge">' + esc(p.badge) + '</span>' : '') + ctl +
      '<div class="bd"><div class="nm">' + esc(p.name) + '</div><div class="pr' + (p.price < p.regular ? ' off' : '') + '">' + esc(money(p.price)) + unit +
      (p.price < p.regular ? ' <span class="was">' + esc(plain(p.regular)) + '</span>' : '') + '</div></div></div>';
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
    var tabs = (hasOffers ? '<button class="tab' + (tab === 'OFERTAS' ? ' on' : '') + '" data-a="tab" data-t="OFERTAS">🔥 Ofertas</button>' : '') +
      '<button class="tab' + (tab === 'ALL' ? ' on' : '') + '" data-a="tab" data-t="ALL">Todo</button>' +
      s.categories.map(function (c) { return '<button class="tab' + (tab === String(c.id) ? ' on' : '') + '" data-a="tab" data-t="' + c.id + '">' + esc(c.name) + '</button>'; }).join('');
    var promos = s.promos.length ? '<div class="banner promo">' + s.promos.map(function (p, i) { return esc(p.icon) + ' ' + (i === 0 ? '<b>' + esc(p.text) + '</b>' : esc(p.text)); }).join(' · ') + '</div>' : '';
    app.innerHTML = hero() +
      '<label class="search">🔎<input id="q" type="search" placeholder="Buscar en ' + esc(s.name) + '…" value="' + esc(search) + '" autocomplete="off"></label>' +
      '<div class="tabs">' + tabs + '</div>' + promos + '<div class="grid" id="grid"></div>' + footer() + '<div id="bar"></div>';
    renderGrid(); renderBar();
    document.getElementById('q').addEventListener('input', function (e) { search = e.target.value; renderGrid(); });
  }
  function renderGrid() {
    var list = visible();
    var g = document.getElementById('grid'); if (!g) return;
    g.innerHTML = list.length ? list.slice(0, 400).map(card).join('') : '<div class="empty" style="grid-column:1/-1">' + (search ? 'No encontramos “' + esc(search) + '”.' : 'No hay productos aquí todavía.') + '</div>';
  }
  function renderBar() {
    var b = document.getElementById('bar'); if (!b) return;
    var n = count();
    b.innerHTML = n ? '<button class="cartbar" data-a="go" data-h="#carrito"><span>🛒 Ver carrito · ' + n + ' ' + (n === 1 ? 'artículo' : 'artículos') + '</span><span>' + esc(whole(estimate())) + '</span></button>' : '';
  }
  function footer() {
    var base = inApp ? '/pedidos#' : '/t/' + esc(slug) + '/';
    return '<div class="foot"><a href="' + base + 'ayuda">Ayuda</a>·<a href="' + base + 'privacidad">Privacidad</a>·<a href="' + base + 'terminos">Términos</a><br><span>Hecho con Vitrina POS</span></div>';
  }

  function header(title, sub, back) {
    return '<div class="hd"><button data-a="go" data-h="' + esc(back) + '" aria-label="Atrás">←</button><div><h1>' + esc(title) + '</h1><div class="sub">' + esc(sub) + '</div></div></div>';
  }

  function showCart() {
    if (!items().length) { location.hash = ''; return; }
    showNav('inicio');
    app.innerHTML = header('Tu carrito', shop.name, '') + '<div class="card"><div class="loading" style="padding:20px">Calculando…</div></div>';
    getQuote().then(renderCart, function (e) { app.innerHTML = header('Tu carrito', shop.name, '') + '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function zoneSelect(cls) {
    if (!shop.zones.length) return '';
    return '<label class="f ' + (cls || '') + '"><span>¿A qué sector te lo llevamos?</span><select id="zone"><option value="">Elige tu sector…</option>' +
      shop.zones.map(function (z) { return '<option value="' + esc(z.name) + '"' + (z.name === form.zone ? ' selected' : '') + '>' + esc(z.name) + ' · envío ' + esc(whole(z.fee)) + ' · ' + esc(z.eta) + '</option>'; }).join('') + '</select></label>';
  }
  function totals(q) {
    var zoneTxt = q.zone ? ' a ' + q.zone : '';
    return '<div class="li"><span>Productos</span><span>' + esc(money(q.products)) + '</span></div>' +
      (q.savings > 0 ? '<div class="li"><span>Ahorraste</span><span class="green" style="font-size:16px;font-weight:400">' + esc(money(-q.savings)) + '</span></div>' : '') +
      '<div class="li"><span>Envío' + esc(zoneTxt) + '</span><span>' + (q.freeShipping ? '<b class="green">Gratis</b>' : esc(money(q.fee))) + '</span></div>' +
      (q.taxAdded > 0 ? '<div class="li"><span>ITBIS</span><span>' + esc(money(q.taxAdded)) + '</span></div>' : '') +
      '<div class="tot"><span>' + (q.approx ? 'Total aprox.' : 'Total') + '</span><span>' + esc(money(q.total)) + '</span></div>' +
      (q.approx ? '<div class="mut">Lo que se vende por peso se pesa al preparar: el total puede cambiar un poco.</div>' : '') +
      (q.earn > 0 ? '<div class="earn">⭐ Ganarás <b>' + esc(group(q.earn)) + ' puntos</b> con este pedido' + (token ? '' : ' (si tu cuenta está vinculada con el negocio)') + '</div>' : '');
  }
  function repeatNote() {
    var r = sget('repetir.' + slug); if (!r) return '';
    return '<div class="banner ok">🔁 <b>Tu pedido de antes está en el carrito</b> con los precios de hoy.' +
      (r.missing && r.missing.length ? '<br>Ya no hay: ' + esc(r.missing.join(', ')) + '.' : '') +
      (r.changed && r.changed.length ? '<br>Cambió el precio: ' + esc(r.changed.join(' · ')) + '.' : '') + '</div>';
  }
  function renderCart(q) {
    var lines = q.lines.map(function (l) {
      var p = product(l.id) || { weighed: l.weighed, unit: l.unit, max: 50 };
      var sub = l.weighed ? '<div class="mut">Se pesa al preparar</div>' : (l.label ? '<div class="green">' + (l.label.indexOf('Oferta') === 0 || l.label.indexOf('Descuento') === 0 ? '' : '🏷️ ') + esc(l.label) + '</div>' : '');
      var name = esc(l.name) + (l.weighed ? ' (aprox. ' + esc(qtyText(l.qty)) + ' ' + esc(l.unit) + ')' : '');
      return '<div class="li"><span class="q">' + esc(qtyText(l.qty)) + (l.weighed ? '' : '×') + '</span><span class="nm">' + name + sub +
        '<div class="qty"><button data-a="minus" data-id="' + l.id + '" aria-label="Menos">−</button><span>' + esc(qtyText(cart[l.id] || l.qty)) + (p.weighed ? ' ' + esc(p.unit) : '') +
        '</span><button data-a="plus" data-id="' + l.id + '" aria-label="Más">+</button></div></span><span class="am">' + (l.weighed ? '~' : '') + esc(plain(l.amount)) + '</span></div>';
    }).join('');
    var miss = q.missing.length ? '<div class="err-msg">Ya no hay: ' + esc(q.missing.join(', ')) + '. Lo quitamos del carrito.</div>' : '';
    if (q.missing.length) { cleanCart(); }
    var min = q.shortOfMinimum > 0 ? '<div class="banner warn">El pedido mínimo es ' + esc(whole(shop.minimum)) + ': te faltan <b>' + esc(whole(q.shortOfMinimum)) + '</b>.</div>' : '';
    var free = shop.freeFrom > 0 && !q.freeShipping && q.products - q.savings < shop.freeFrom ? '<div class="mut" style="margin-top:6px">Te faltan ' + esc(whole(shop.freeFrom - (q.products - q.savings))) + ' para el envío gratis.</div>' : '';
    app.innerHTML = header('Tu carrito', shop.name, '') + repeatNote() + miss + '<div class="card" style="padding-top:6px">' + lines + '</div>' +
      '<div class="card"><div class="ct">Si algo no hay…</div><div class="seg">' +
      [['CAMBIAR', 'Cámbialo por uno parecido'], ['LLAMAR', 'Llámame'], ['QUITAR', 'Quítalo']].map(function (o) { return '<button data-a="miss" data-v="' + o[0] + '" class="' + (extra.ifMissing === o[0] ? 'on' : '') + '">' + o[1] + '</button>'; }).join('') +
      '</div><label class="f"><span>Nota para el negocio</span><textarea id="note" rows="2" maxlength="300" placeholder="Ej.: el pollo picado en presas">' + esc(extra.note) + '</textarea></label></div>' +
      '<div class="card">' + zoneSelect() + totals(q) + free + '</div>' + min +
      '<button class="btn" data-a="go" data-h="#pagar"' + (q.shortOfMinimum > 0 || !q.lines.length || !shop.open ? ' disabled' : '') + '>' +
      (shop.open ? 'Seguir al pago · ' + esc(whole(q.total)) : esc(shop.openText)) + '</button>';
    var n = document.getElementById('note'); if (n) n.addEventListener('input', function (e) { extra.note = e.target.value; });
    var z = document.getElementById('zone'); if (z) z.addEventListener('change', function (e) { form.zone = e.target.value; save('form', form); getQuote(true).then(renderCart); });
  }

  function showCheckout() {
    if (!items().length) { location.hash = ''; return; }
    showNav('inicio');
    if (!extra.pay) extra.pay = shop.methods[0] || '';
    // Con cuenta: su nombre y teléfono, y la primera dirección guardada.
    if (me) {
      if (!form.name) form.name = me.name;
      if (!form.phone) form.phone = me.phone;
      if (extra.addr == null && !extra.otherAddr && me.addresses && me.addresses.length) useAddress(me.addresses[0]);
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
    return '<div class="card gate"><div class="ct">👤 Entra con tu cuenta para pedir</div><div class="mut">' + esc(shop.name) + ' recibe pedidos de clientes con su cuenta de Vitrina Pedidos (con el correo confirmado). Es gratis y tarda un minuto.</div>' +
      '<div class="row2" style="margin-top:12px"><a class="btn" style="margin:0;padding:12px" href="/pedidos#crear" data-back="1">Crear cuenta</a><a class="btnl" href="/pedidos#entrar" data-back="1">Entrar</a></div></div>';
  }
  function whereCard() {
    var saved = me && me.addresses && me.addresses.length ? me.addresses : [];
    var opts = saved.map(function (a) {
      var on = !extra.otherAddr && extra.addr === a.id;
      var sub = [a.reference, a.lat != null ? 'punto en el mapa ✓' : ''].filter(Boolean).join(' · ');
      return '<button class="opt addr' + (on ? ' on' : '') + '" data-a="addr" data-id="' + a.id + '"><span class="rad"></span><span><b>' + esc(a.label) + '</b> · ' + esc(a.address) +
        (sub ? '<br><span class="mut">' + esc(sub) + '</span>' : '') + '</span></button>';
    }).join('');
    var who = me && !extra.editWho ? '<div class="who mut">Para <b>' + esc(form.name) + '</b> · ' + esc(form.phone) + ' <button class="lnk" data-a="editwho">Cambiar</button></div>'
      : input('name', 'Tu nombre', form.name, 'autocomplete="name" maxlength="60"') + input('phone', 'Teléfono (WhatsApp)', form.phone, 'type="tel" autocomplete="tel" maxlength="20" placeholder="809-555-0142"');
    var loc = extra.lat != null ? '<span class="green">📍 Ubicación lista ✓</span> <button class="lnk" data-a="loc">Cambiar</button>' : '<button class="lnk" data-a="loc">📍 Usar mi ubicación (ayuda al mensajero)</button>';
    var other = extra.otherAddr || !saved.length;
    var fields = other ? input('address', 'Dirección', form.address, 'autocomplete="street-address" maxlength="200" placeholder="Calle 5 #12, Los Mina"') +
      input('reference', 'Referencia', form.reference, 'maxlength="160" placeholder="Casa verde, frente al colmado"') + '<div>' + loc + '</div>' +
      (me ? '<label class="sw" style="margin-top:8px"><span class="mut">Guardar esta dirección como</span><span class="savel"><select id="saveLabel">' +
        ['Casa', 'Trabajo', 'Otra'].map(function (l) { return '<option' + (extra.saveLabel === l ? ' selected' : '') + '>' + l + '</option>'; }).join('') +
        '</select><input id="saveAddr" type="checkbox"' + (extra.saveAddr ? ' checked' : '') + '></span></label>' : '') : '';
    var zoneNeeded = shop.zones.length && (other || !shop.zones.some(function (z) { return z.name === form.zone; }));
    return '<div class="card"><div class="ct">📍 ¿Dónde te lo llevamos?</div>' + who + (other ? '' : opts) +
      (saved.length ? (other ? '<button class="lnk" data-a="addr" data-id="">‹ Usar una dirección guardada</button>' : '<button class="lnk" data-a="other">+ Otra dirección</button>') : '') +
      fields + (zoneNeeded ? zoneSelect() : '') +
      '<label class="hp" aria-hidden="true">No llenes esto<input id="website" tabindex="-1" autocomplete="off"></label></div>';
  }
  function renderCheckout(q) {
    var credit = mineInfo && mineInfo.linked && mineInfo.credit;
    var methods = shop.methods.filter(function (m) { return m !== 'FIAO' || credit; });
    if (extra.pay === 'TARJETA_APP' && !q.cardNow) extra.pay = methods.filter(function (m) { return m !== 'TARJETA_APP'; })[0] || '';
    if (methods.indexOf(extra.pay) < 0) extra.pay = methods[0] || '';
    var pts = extra.pay === 'FIAO' ? 0 : pointsFor(q.total);
    if (!pts) extra.usePoints = false;
    var ptsMoney = extra.usePoints ? pts * mineInfo.pointValue : 0;
    var due = Math.max(0, q.total - ptsMoney);
    var pays = methods.map(function (m) {
      var t = m === 'EFECTIVO' ? '<b>Efectivo al recibir</b>' : m === 'TARJETA' ? '<b>Tarjeta al recibir</b> <span class="mut">· el mensajero lleva el verifone</span>' :
        m === 'TARJETA_APP' ? '<b>Tarjeta ahora</b> <span class="mut">· pago seguro del negocio</span>' :
        m === 'FIAO' ? '<b>📒 Fiao</b> <span class="mut">· a tu cuenta · disponible ' + esc(whole(mineInfo.creditAvailable)) + '</span>' : '<b>Transferencia</b> <span class="mut">· subes el comprobante</span>';
      var more = '';
      if (m === 'TARJETA_APP' && !q.cardNow) return '<button class="opt dis" disabled data-v="' + m + '"><span class="rad"></span><span>' + t + '<br><span class="mut">' + esc(q.cardNote) + '</span></span></button>';
      if (m === 'TARJETA_APP' && extra.pay === m) more = '<div class="banner ok">🔒 Te llevamos a ' + (shop.cardName === 'Práctica' ? 'la página de práctica del negocio (no se cobra nada)' : 'la página segura de ' + esc(shop.cardName || 'tu banco')) + ' para pagar ' + esc(money(due)) + '. Tu tarjeta la recibe el banco: el negocio nunca ve sus números.</div>';
      if (m === 'EFECTIVO' && extra.pay === m) more = '<div class="row2">' + input('change', 'Llevo cambio de (' + esc(sym()) + ')', extra.changeFor, 'inputmode="numeric" placeholder="Ej.: 3,000"') + '<div></div></div>';
      if (m === 'TRANSFERENCIA' && extra.pay === m) more = '<div class="banner ok" style="white-space:pre-line">' + esc(shop.transferInfo) + '\nMonto: <b>' + esc(money(q.total)) + '</b>' + (q.approx ? ' (aprox.: el negocio te confirma el total final)' : '') + '</div>' +
        '<label class="btnl" style="margin-top:10px">📷 ' + (extra.photo ? 'Cambiar la foto del comprobante' : 'Subir la foto del comprobante') + '<input id="photo" type="file" accept="image/*" style="display:none"></label>' +
        (extra.photoUrl ? '<img class="photo" alt="Comprobante" src="' + esc(extra.photoUrl) + '">' : '');
      return '<button class="opt' + (extra.pay === m ? ' on' : '') + '" data-a="pay" data-v="' + m + '"><span class="rad"></span><span>' + t + '</span></button>' + more;
    }).join('');
    // "⭐ Usar mis puntos" (su cuenta vinculada): todos los disponibles sin pasar el total.
    if (mineInfo && mineInfo.linked && mineInfo.pointsOn) pays += pts > 0 || extra.pay === 'FIAO'
      ? '<button class="opt chk' + (extra.usePoints ? ' on' : '') + (pts ? '' : ' dis') + '"' + (pts ? ' data-a="pts"' : ' disabled') + '><span class="box">' + (extra.usePoints ? '✓' : '') + '</span><span>⭐ <b>Usar mis puntos</b> <span class="mut">· ' +
        (pts ? 'tienes ' + esc(group(mineInfo.points)) + ' (' + esc(whole(mineInfo.pointsMoney)) + ')' + (pts < mineInfo.points ? ' · usas ' + esc(group(pts)) : '') : 'no se usan con fiao') + '</span></span></button>' +
        (extra.usePoints ? '<div class="li"><span>Pagas con puntos</span><span class="green" style="font-size:16px">' + esc(money(-ptsMoney)) + '</span></div><div class="li"><span><b>Te queda por pagar</b></span><b>' + esc(money(due)) + '</b></div>' : '')
      : mineInfo.points > 0 ? '<div class="mut" style="margin-top:10px">⭐ Tienes ' + esc(group(mineInfo.points)) + ' puntos: se usan desde ' + esc(group(mineInfo.minRedeem)) + '.</div>' : '';
    var needAccount = !shop.guest && !token;
    var unverified = me && !me.verified;
    app.innerHTML = header('Confirmar pedido', shop.name + ' · ' + money(due), '#carrito') +
      (needAccount ? accountGate() : '') +
      (unverified ? '<div class="banner warn">✉️ Confirma tu correo para pedir con tu cuenta. <a href="/pedidos#verificar" data-back="1">Escribir el código</a></div>' : '') +
      whereCard() +
      '<div class="card"><div class="ct">💳 ¿Cómo vas a pagar?</div>' + pays + '</div>' +
      '<div class="card"><div class="sw"><div><div>Factura con RNC</div><div class="mut">Para crédito fiscal (comprobante fiscal)</div></div><button class="toggle' + (extra.rnc ? ' on' : '') + '" data-a="rnc" aria-label="Factura con RNC"></button></div>' +
      (extra.rnc ? '<div class="row2">' + input('rncNum', 'RNC o cédula', extra.rncNum, 'inputmode="numeric" maxlength="13"') + input('rncName', 'Nombre o razón social', extra.rncName, 'maxlength="120"') + '</div>' : '') + '</div>' +
      (!me ? '<label class="sw" style="margin-top:14px"><span class="mut">Recordar mis datos en este celular</span><input id="remember" type="checkbox"' + (form.remember ? ' checked' : '') + '></label>' : '') +
      (lastErr ? '<div class="err-msg" id="err">' + esc(lastErr) + '</div>' : '') +
      '<button class="btn" data-a="place"' + (busy || needAccount || unverified ? ' disabled' : '') + '>' + (busy ? 'Enviando…' : (extra.pay === 'TARJETA_APP' ? '🔒 Pagar con tarjeta · ' : 'Hacer pedido · ') + esc(whole(due))) + '</button>' +
      (!me && shop.guest ? '<div class="mut" style="text-align:center;margin-top:10px">¿Tienes cuenta? <a href="/pedidos#entrar" data-back="1">Entra</a> y guarda tus direcciones y tus pedidos.</div>' : '') +
      '<div class="mut" style="text-align:center;margin-top:10px">Al hacer el pedido aceptas los <a href="/t/' + esc(slug) + '/terminos">términos</a> y la <a href="/t/' + esc(slug) + '/privacidad">privacidad</a>.</div>';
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
      cart = {}; save('cart', cart); quote = null; sset('repetir.' + slug, null);
      if (!form.remember || me) save('form', { remember: form.remember, zone: form.zone });
      var go = function () { busy = false; location.href = r.path; };
      if (newAddr) cli('POST', '/direcciones', { label: extra.saveLabel, address: form.address, reference: form.reference, zone: form.zone || '', lat: extra.lat, lng: extra.lng })
        .then(setMe, function () { }).then(go); else go();
    }, function (e) { busy = false; lastErr = e.message; renderCheckout(quote); });
  }

  // ---------- Seguimiento ----------
  function showStatus(code) {
    showNav(token ? 'pedidos' : 'inicio');
    var fetchIt = function () {
      return req('GET', '/p/' + encodeURIComponent(code)).then(function (s) { status = s; renderStatus(); if (s.done) clearInterval(pollTimer); },
        function (e) { if (!status) app.innerHTML = '<div class="empty"><div style="font-size:44px">🧾</div><h2>' + esc(e.message) + '</h2><a class="btnl" href="/t/' + esc(slug) + '">Ir a la tienda</a></div>'; });
    };
    app.innerHTML = '<div class="loading">Buscando tu pedido…</div>';
    fetchIt();
    pollTimer = setInterval(fetchIt, 30000);
  }
  function renderStatus() {
    var s = status;
    var bad = s.status === 'ANULADO' || s.status === 'DEVUELTO';
    var steps = s.steps.map(function (st, i) {
      var cls = st.state === 'ok' ? 'ok' : st.state === 'now' ? 'now' : st.state === 'off' ? 'off' : '';
      var mark = st.state === 'ok' ? '✓' : st.state === 'off' ? '✕' : (i + 1);
      return '<div class="st"><span class="dot ' + cls + '">' + mark + '</span><span><b>' + esc(st.title) + '</b>' + (st.detail ? '<br><span class="mut">' + esc(st.detail) + '</span>' : '') + '</span></div>';
    }).join('');
    var wa = s.whatsapp ? 'https://wa.me/' + s.whatsapp + '?text=' + encodeURIComponent('Hola, es sobre mi pedido #' + s.number + ' de Vitrina Pedidos.') : '';
    var courier = s.courier || s.courierNote || s.where ? '<div class="card">' + (s.courier ? '<b style="font-size:17px">🛵 ' + esc(s.courier) + '</b>' : '') +
      (s.courierNote ? '<div class="mut">' + esc(s.courierNote) + '</div>' : '') +
      '<div class="row2" style="margin-top:12px">' + (s.where ? '<a class="btn" style="margin:0;padding:12px" href="' + esc(s.where) + '" target="_blank" rel="noopener">📍 Ver dónde va</a>' : '<span></span>') +
      (wa ? '<a class="btnl" href="' + esc(wa) + '" target="_blank" rel="noopener">💬 WhatsApp</a>' : '') + '</div></div>'
      : (wa ? '<div class="card"><a class="btnl" href="' + esc(wa) + '" target="_blank" rel="noopener">💬 Escribirle a ' + esc(s.business) + '</a></div>' : '');
    var lines = s.lines.map(function (l) { var byUnit = l.unit && l.unit !== 'und'; return '<div class="li"><span class="q">' + esc(qtyText(l.qty)) + (byUnit ? ' ' + esc(l.unit) : '×') + '</span><span class="nm">' + esc(l.name) + (l.weighed ? ' <span class="mut">· se pesa</span>' : '') + '</span><span class="am">' + (l.weighed ? '~' : '') + esc(plain(l.amount)) + '</span></div>'; }).join('') +
      (s.fee > 0 ? '<div class="li"><span class="q"></span><span class="nm">Envío' + (s.zone ? ' ' + esc(s.zone) : '') + '</span><span class="am">' + esc(plain(s.fee)) + '</span></div>' : '');
    app.innerHTML = header('Pedido #' + s.number, s.business + ' · ' + money(s.total), token ? '/pedidos#pedidos' : '/t/' + slug) +
      '<div class="card big' + (bad ? ' bad' : '') + '"><div class="e">' + esc(s.emoji) + '</div><b>' + esc(s.title) + '</b><div class="mut" style="font-size:15px">' + esc(s.subtitle) + '</div></div>' +
      '<div class="card steps">' + steps + '</div>' + courier +
      '<div class="card"><div class="li"><span>' + esc(s.totalLabel) + '</span><b>' + esc(money(s.total)) + '</b></div><div class="li"><span>Pagas</span><span>' + esc(s.pay) + '</span></div>' +
      (s.points > 0 ? '<div class="li"><span>⭐ Usas ' + esc(group(s.points)) + ' puntos</span><span class="green" style="font-size:16px">' + esc(money(-s.pointsMoney)) + '</span></div><div class="li"><span>Por pagar al recibir</span><b>' + esc(money(s.due)) + '</b></div>' : '') +
      (s.ifMissing ? '<div class="li"><span>Si algo no hay</span><span>' + esc(s.ifMissing) + '</span></div>' : '') + '</div>' +
      '<div class="card"><div class="ct">Tu pedido</div>' + lines + '</div>' +
      (!s.done ? '<div class="mut" style="text-align:center;margin-top:12px">Esta página se actualiza sola. ' + (token ? 'Lo encuentras en <a href="/pedidos#pedidos">Mis pedidos</a>.' : 'Guárdala para ver cómo va.') + '</div>'
        : '<a class="btn" href="/t/' + esc(slug) + '">Hacer otro pedido</a>') + footer();
  }

  // ---------- Fase 3: el resultado de "Tarjeta ahora" (/t/<enlace>/pago/<clave>) ----------
  function showPayResult(code) {
    showNav(token ? 'pedidos' : 'inicio');
    app.innerHTML = '<div class="loading">Revisando tu pago…</div>';
    var fetchIt = function () {
      return req('GET', '/pago/' + encodeURIComponent(code)).then(renderPay, function (e) { app.innerHTML = '<div class="empty"><div style="font-size:44px">💳</div><h2>' + esc(e.message) + '</h2><a class="btnl" href="/t/' + esc(slug) + '">Ir a la tienda</a></div>'; });
    };
    fetchIt();
    pollTimer = setInterval(function () { if (status && status.state !== 'pendiente') clearInterval(pollTimer); else fetchIt(); }, 6000);
  }
  function renderPay(p) {
    status = p; curSym = p.currency || curSym;
    if (p.state === 'pagado') {
      clearInterval(pollTimer);
      if (sget('pago.' + slug) === p.code) { cart = {}; save('cart', cart); quote = null; sset('pago.' + slug, null); sset('repetir.' + slug, null); }
      var mine = load('orders', []).filter(function (o) { return o.code !== p.code; });
      mine.unshift({ code: p.code, number: p.number, at: Date.now() }); save('orders', mine.slice(0, 5));
    }
    var ok = p.state === 'pagado', bad = p.state === 'fallido' || p.state === 'vencido';
    var icon = ok ? '✓' : bad ? '!' : (p.title.indexOf('no aprobó') >= 0 ? '!' : '⏳');
    var cls = ok ? 'ok' : icon === '!' ? 'no' : 'wait';
    app.innerHTML = header('Pago con tarjeta', p.business + ' · ' + money(p.amount), '/t/' + slug) +
      '<div class="card big payres ' + cls + '"><div class="ring">' + icon + '</div><b>' + esc(p.title) + '</b><div class="mut" style="font-size:15px;margin-top:4px">' + esc(p.message) + '</div></div>' +
      (ok ? '<a class="btn" href="' + esc(p.path) + '">Ver mi pedido</a>' : '') +
      (p.canRetry ? '<a class="btn" href="' + esc(p.retry) + '">💳 Intentar otra vez</a><a class="btnl" style="margin-top:10px" href="/t/' + esc(slug) + '#pagar">Elegir otra forma de pago</a>' : '') +
      (bad ? '<a class="btn" href="/t/' + esc(slug) + '">Volver a la tienda</a>' : '') +
      '<div class="mut" style="text-align:center;margin-top:14px">🔒 Tu tarjeta la recibe el banco del negocio. Vitrina Pedidos y el negocio nunca ven sus números.</div>' + footer();
  }

  // ---------- Privacidad, términos y ayuda ----------
  function docs(biz) {
    var accountP = '<h2>Si tienes cuenta</h2><p>Tu cuenta de Vitrina Pedidos guarda tu nombre, teléfono, correo, tus direcciones, tus negocios favoritos y la lista de tus pedidos para que pidas más rápido. La contraseña se guarda protegida (nadie la puede leer). ' +
      'En <b>Cuenta</b> puedes <b>descargar tus datos</b> o <b>borrar tu cuenta</b> cuando quieras. Al borrarla, cada negocio conserva los pedidos que le hiciste para su contabilidad.</p>';
    return {
      privacidad: ['Privacidad', '<p>Cuando haces un pedido, le damos a <b>' + esc(biz) + '</b> solo lo necesario para preparártelo y llevártelo: tu nombre, tu teléfono, la dirección con su referencia, tu ubicación si decides mandarla, lo que pediste, cómo vas a pagar y, si la pides, el RNC para tu factura.</p>' +
        '<h2>Para qué se usan</h2><ul><li>Preparar y entregar tu pedido y llamarte o escribirte si hace falta.</li><li>Cobrar y hacer la factura.</li><li>Evitar pedidos falsos (por ejemplo, limitar los pedidos de un número nuevo).</li></ul>' +
        '<h2>Lo que no hacemos</h2><ul><li>No vendemos ni compartimos tus datos con otros negocios.</li><li>La página de seguimiento solo muestra tu primer nombre.</li><li>Tu ubicación solo se pide si tocas “Usar mi ubicación”.</li></ul>' +
        accountP + '<h2>En este celular</h2><p>Sin cuenta, si dejas marcado “Recordar mis datos”, tu nombre, teléfono y dirección se guardan solo en este celular para la próxima vez. Puedes quitarlo cuando quieras.</p>' +
        '<h2>Tus derechos</h2><p>Puedes ver, corregir o borrar tus datos (Ley 172-13 de protección de datos personales de la República Dominicana): los de tu cuenta, en <b>Cuenta</b>; los de un pedido, pidiéndoselo a ' + esc(biz) + ' por WhatsApp.</p>'],
      terminos: ['Términos', '<ul><li>Los precios, ofertas y promociones son los del negocio en el momento de hacer el pedido.</li><li>Lo que se vende por peso (carnes, frutas, etc.) se pesa al preparar: el total final puede ser un poco más o menos que el aproximado.</li>' +
        '<li>Si algo no hay, el negocio hace lo que elegiste: cambiarlo por uno parecido, llamarte o quitarlo.</li><li>El negocio puede aceptar o rechazar un pedido (por ejemplo, si está cerrando o no llega a tu zona) y te lo dice en la página de tu pedido.</li>' +
        '<li>Pagas al recibir en efectivo o con tarjeta, o por transferencia con la foto del comprobante (el negocio la confirma).</li><li>Hacer pedidos falsos puede hacer que el negocio bloquee tu número y tu cuenta.</li>' +
        '<li>Tu cuenta es personal: no compartas tu contraseña.</li><li>Cualquier problema con tu pedido lo resuelve directamente ' + esc(biz) + '. Vitrina POS solo da la página y la app.</li></ul>'],
      ayuda: ['Ayuda', '<h2>¿Cómo pido?</h2><ol><li>Entra con el enlace o el QR de tu negocio (o desde <b>Inicio</b> si ya pediste ahí o lo tienes en favoritos).</li><li>Toca <b>+</b> en lo que quieres. Usa la búsqueda o las pestañas.</li><li>Toca <b>Ver carrito</b>, revisa las cantidades y elige qué hacemos si algo no hay.</li><li>Toca <b>Seguir al pago</b>, elige la dirección, cómo pagas y toca <b>Hacer pedido</b>.</li></ol>' +
        '<h2>¿Para qué me sirve una cuenta?</h2><p>Con tu cuenta (correo y contraseña) guardas tus direcciones (Casa, Trabajo…), tus negocios favoritos (el ♡ arriba en la tienda) y ves todos tus pedidos en <b>Mis pedidos</b>, con <b>🔁 Repetir pedido</b>. Algunos negocios solo reciben pedidos de clientes con cuenta.</p>' +
        '<h2>¿Cómo sé cómo va?</h2><p>Después de pedir verás tu pedido con sus pasos: Recibido, Preparando, En camino y Entregado. La página se actualiza sola. También está en <b>Mis pedidos</b>.</p>' +
        '<h2>¿La instalo en mi celular?</h2><p>Sí, sin Play Store: en Android abre el menú ⋮ del navegador y toca <b>Instalar app</b> (o <b>Agregar a la pantalla principal</b>). En iPhone toca <b>Compartir</b> y después <b>Agregar a inicio</b>. Queda como una app con el ícono de Vitrina Pedidos.</p>' +
        '<h2>Olvidé mi contraseña</h2><p>En <b>Cuenta → Entrar</b> toca <b>Olvidé mi contraseña</b>: te llega un código de 6 números al correo para poner otra.</p>' +
        '<h2>¿Por qué dice “aprox.”?</h2><p>Lo que se vende por libra se pesa al preparar. El negocio te dice el total final en la página de tu pedido.</p>' +
        '<h2>¿Otra pregunta?</h2><p>Escríbele al negocio por WhatsApp desde el botón 💬 de su página.</p>'],
    };
  }
  function showDoc(which) {
    var biz = (shop && shop.name) || 'el negocio';
    var back = inApp ? '/pedidos#cuenta' : '/t/' + slug;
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
    if (h === 'direcciones') return token ? showAddresses() : showLogin('entrar');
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
    app.innerHTML = brand() + '<div class="card login"><div class="seg tabs2"><button data-a="lmode" data-v="entrar" class="' + (create ? '' : 'on') + '">Entrar</button><button data-a="lmode" data-v="crear" class="' + (create ? 'on' : '') + '">Crear cuenta</button></div>' +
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
    if (me && !me.verified) { location.hash = 'verificar'; return; }
    if (back) { location.href = back; return; }
    if (location.hash === '#' || !location.hash) route(); else location.hash = '';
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
  function bizCard(b) {
    var logo = b.logo ? '<img alt="" src="' + esc(b.logo) + '">' : esc(b.initials || '🏪');
    curSym = b.currency || curSym;
    var info = b.taking ? ['🛵 ' + b.eta, 'Envío ' + whole(b.fee), b.minimum > 0 ? 'Mín. ' + whole(b.minimum) : ''].filter(Boolean).join(' · ') : b.openText;
    var pill = b.open ? '<span class="state ok">Abierto</span>' : '<span class="state no">Cerrado</span>';
    return '<a class="bcard" href="/t/' + esc(b.slug) + '"><div class="blogo">' + logo + '</div><div class="bt"><b>' + esc(b.name) + '</b>' +
      (b.kind ? '<div class="mut">' + esc(b.kind) + (b.favorite ? ' · ♥' : '') + '</div>' : '') + '<div class="bi">' + esc(b.open || !b.taking ? info : b.openText) + '</div></div>' + pill + '</a>';
  }
  function section(title, list) { return list.length ? '<div class="sect">' + esc(title) + '</div>' + list.map(bizCard).join('') : ''; }
  function repeatCard(o) {
    if (!o) return '';
    curSym = o.currency || curSym;
    return '<div class="repeat"><div><b>🔁 Repetir tu último pedido</b><div class="mut">' + esc(o.business) + ' · ' + o.items + ' ' + (o.items === 1 ? 'artículo' : 'artículos') + ' · ' + esc(whole(o.total)) + '</div></div>' +
      '<button class="pill" data-a="repeat" data-id="' + o.id + '">Repetir</button></div>';
  }
  function showHome() {
    showNav('inicio');
    var visited = gload('visitados', []);
    if (!token) {
      app.innerHTML = brand() + '<a class="search" href="/pedidos#buscar">🔎<span class="ph">Busca un negocio o un producto…</span></a>' + catChips() + installCard() +
        '<div id="mine"></div><div id="dirlist"></div>' +
        '<div class="card"><div class="ct">🏪 ¿Tu negocio no sale aquí?</div><p class="mut">Pídele su enlace o su QR (en el mostrador, en su WhatsApp o en sus redes). Ábrelo y pide: ' +
        'el negocio queda aquí en Inicio para la próxima vez.</p></div>' +
        '<div class="card"><div class="ct">👤 Crea tu cuenta (gratis)</div><p class="mut">Guarda tus direcciones y tus negocios favoritos, mira todos tus pedidos, repite uno con un toque y usa tus puntos.</p>' +
        '<div class="row2" style="margin-top:10px"><a class="btn" style="margin:0;padding:12px" href="/pedidos#crear">Crear cuenta</a><a class="btnl" href="/pedidos#entrar">Entrar</a></div></div>' +
        footer();
      loadDirectory();
      if (visited.length) cli('GET', '/negocios?enlaces=' + encodeURIComponent(visited.join(','))).then(function (list) {
        var m = document.getElementById('mine'); if (m) m.innerHTML = section('Tus negocios', list);
      }, function () { });
      return;
    }
    var addr = me && me.addresses && me.addresses[0];
    app.innerHTML = '<div class="hhead"><a href="/pedidos#direcciones" class="deliver"><span class="mut">Entregar en</span><b>📍 ' + (addr ? esc(addr.label) + ' · ' + esc(addr.address) : 'Agrega tu dirección') + ' ▾</b></a></div>' +
      '<a class="search" href="/pedidos#buscar">🔎<span class="ph">Busca un negocio o un producto…</span></a>' + catChips() +
      (me && !me.verified ? '<div class="banner warn">✉️ Confirma tu correo para pedir con tu cuenta. <a href="/pedidos#verificar">Escribir el código</a></div>' : '') +
      installCard() + '<div id="home"><div class="loading">Cargando…</div></div><div id="dirlist"></div>' + footer();
    loadDirectory();
    cli('GET', '/inicio').then(function (h) {
      var shown = h.favorites.concat(h.recent).map(function (b) { return b.slug; });
      var rest = visited.filter(function (s) { return shown.indexOf(s) < 0; });
      var el = document.getElementById('home'); if (!el) return;
      el.innerHTML = repeatCard(h.last) + section('Tus favoritos', h.favorites) + section('Donde has pedido', h.recent) + '<div id="visited"></div>';
      if (rest.length) cli('GET', '/negocios?enlaces=' + encodeURIComponent(rest.join(','))).then(function (list) { var v = document.getElementById('visited'); if (v) v.innerHTML = section('Visitaste', list); }, function () { });
    }, function (e) { if (!token) return showHome(); var el = document.getElementById('home'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
    refreshMe();
  }
  // ---------- Fase 3: el directorio (c2) ----------
  var CATS = [['COLMADO', '🏪', 'Colmados'], ['SUPER', '🛒', 'Súper'], ['HARDWARE', '🔩', 'Ferreterías'], ['PHARMACY', '💊', 'Farmacias'], ['BAKERY', '🥖', 'Panaderías']];
  function catChips() {
    return '<div class="cats" id="cats">' + CATS.map(function (c) {
      return '<button class="cat' + (dirState.cat === c[0] ? ' on' : '') + '" data-a="dcat" data-v="' + c[0] + '"><span class="ce">' + c[1] + '</span>' + c[2] + '</button>';
    }).join('') + '</div>';
  }
  /** El sector y la ubicación de su primera dirección guardada (para "Te llevan a <sector>"). */
  function mySector() { var a = me && me.addresses && me.addresses[0]; return a ? { sector: a.zone || '', lat: a.lat, lng: a.lng } : { sector: '', lat: null, lng: null }; }
  function dirQuery(q) {
    var w = mySector();
    return '/v1/tienda-directorio?cat=' + encodeURIComponent(dirState.cat) + '&q=' + encodeURIComponent(q || '') + (dirState.open ? '&abierto=1' : '') +
      '&sector=' + encodeURIComponent(w.sector) + (w.lat != null && w.lng != null ? '&lat=' + w.lat + '&lng=' + w.lng : '');
  }
  function dirCard(b) {
    curSym = b.currency || curSym;
    var logo = b.logo ? '<img alt="" src="' + esc(b.logo) + '">' : esc(b.emoji || '🏪');
    var sub = [b.kind, b.distance || (b.zone ? '' : b.sector)].filter(Boolean).join(' · ');
    var info = b.open ? ['🛵 ' + b.eta, 'Envío ' + whole(b.fee), b.minimum > 0 ? 'Mín. ' + whole(b.minimum) : '', b.points ? '⭐ Puntos' : ''].filter(Boolean).join(' · ') : b.openText.replace('Cerrado · a', 'A');
    return '<a class="bcard" href="/t/' + esc(b.slug) + '"><div class="blogo k-' + esc((b.categories[0] || 'X').toLowerCase()) + '">' + logo + '</div><div class="bt"><b>' + esc(b.name) + '</b>' +
      (sub ? '<div class="mut">' + esc(sub) + '</div>' : '') + '<div class="bi">' + esc(info) + '</div></div>' +
      (b.open ? '<span class="state ok">Abierto</span>' : '<span class="state no">Cerrado</span>') + '</a>';
  }
  function openChip() { return '<button class="dchip' + (dirState.open ? ' on' : '') + '" data-a="dopen">🟢 Abierto ahora</button>'; }
  function loadDirectory() {
    var c = document.getElementById('cats'); if (c) c.outerHTML = catChips();
    var el = document.getElementById('dirlist'); if (!el) return;
    call('GET', dirQuery('')).then(function (d) {
      var box = document.getElementById('dirlist'); if (!box) return;
      var cat = CATS.filter(function (x) { return x[0] === dirState.cat; })[0];
      box.innerHTML = '<div class="secrow"><div class="sect">' + esc(cat ? cat[2] + (d.sector ? ' · te llevan a ' + d.sector : '') : d.title) + '</div>' + openChip() + '</div>' +
        (d.businesses.length ? d.businesses.map(dirCard).join('') : '<div class="card soon"><div class="mut">' + (dirState.open ? 'No hay negocios abiertos ahora con este filtro.' :
          d.sector ? 'Todavía no hay negocios del directorio que lleven a ' + esc(d.sector) + '.' : 'Todavía no hay negocios aquí.') + '</div></div>');
    }, function () { });
  }

  // ---------- Buscar ----------
  var allMine = null;
  var searchTimer = null, runSearch = function () { };
  function showSearch() {
    showNav('buscar');
    app.innerHTML = '<div class="hd nob"><div><h1>Buscar</h1><div class="sub">Negocios y productos de Vitrina Pedidos</div></div></div>' +
      '<label class="search">🔎<input id="bq" type="search" placeholder="Busca un negocio o un producto…" autocomplete="off"></label>' + catChips() +
      '<div class="secrow"><span></span>' + openChip() + '</div><div id="bres"></div><div id="dres"></div>';
    var box = document.getElementById('bq');
    runSearch = function () {
      var c = document.getElementById('cats'); if (c) c.outerHTML = catChips();
      var o = app.querySelector('[data-a=dopen]'); if (o) o.outerHTML = openChip();
      var q = box.value.trim();
      clearTimeout(searchTimer);
      searchTimer = setTimeout(function () {
        call('GET', dirQuery(q.length >= 2 ? q : '')).then(function (d) {
          var el = document.getElementById('dres'); if (!el || box.value.trim() !== q) return;
          var biz = d.businesses;
          el.innerHTML = (d.products.length ? '<div class="sect">Productos</div><div class="card prods">' + d.products.map(function (p) {
            curSym = p.currency || curSym;
            return '<a class="prod" href="/t/' + esc(p.slug) + '?q=' + encodeURIComponent(p.name) + '"><span><b>' + esc(p.name) + '</b><span class="mut">' + esc(p.business) + '</span></span><span class="am">' + esc(whole(p.price)) + '</span></a>';
          }).join('') + '</div>' : '') +
            '<div class="sect">' + esc(q ? 'Negocios' : d.title) + '</div>' + (biz.length ? biz.map(dirCard).join('') : '<div class="empty" style="padding:20px">' + (q ? 'No encontramos “' + esc(q) + '” en el directorio.' : 'No hay negocios con este filtro.') + '</div>');
        }, function (e) { var el = document.getElementById('dres'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
      }, q ? 350 : 0);
    };
    box.addEventListener('input', runSearch);
    var render = function () {
      var q = box.value.trim().toLowerCase();
      var link = q.match(/\/t\/([a-z0-9-]+)/) || (q && /^[a-z0-9]+(-[a-z0-9]+)+$/.test(q) ? [q, q] : null);
      var list = (allMine || []).filter(function (b) { return q && (b.name.toLowerCase().indexOf(q) >= 0 || b.slug.indexOf(q) >= 0); });
      var r = document.getElementById('bres'); if (!r) return;
      r.innerHTML = (list.length ? '<div class="sect">Tus negocios</div>' + list.map(bizCard).join('') : '') +
        (link && !list.some(function (b) { return b.slug === link[1]; }) ? '<a class="btnl" style="margin-top:12px" href="/t/' + esc(link[1]) + '">Ir a …/t/' + esc(link[1]) + '</a>' : '');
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
    box.focus();
  }

  // ---------- Mis pedidos ----------
  function orderCard(o) {
    curSym = o.currency || curSym;
    return '<div class="ocard"><a href="' + esc(o.path) + '"><span class="oe">' + esc(o.emoji) + '</span><span class="ot"><b>' + esc(o.business) + ' · #' + o.number + '</b><span class="mut">' + esc(o.statusText) + ' · ' + esc(when(o.at)) + '</span></span>' +
      '<span class="oa">' + esc(whole(o.total)) + '<span class="mut">' + o.items + ' art.</span></span></a>' +
      (o.done && o.canRepeat ? '<button class="lnk" data-a="repeat" data-id="' + o.id + '">🔁 Repetir pedido</button>' : '') + '</div>';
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
    var head = '<div class="hd nob"><div><h1>Mis pedidos</h1><div class="sub">' + (token ? 'De todos tus negocios' : 'Los que hiciste en este celular') + '</div></div></div>';
    var local = localOrders();
    var localHtml = local.length ? local.map(function (o) { return '<div class="ocard"><a href="/t/' + esc(o.slug) + '/p/' + esc(o.code) + '"><span class="oe">🧾</span><span class="ot"><b>Pedido #' + esc(o.number) + '</b><span class="mut">…/t/' + esc(o.slug) + ' · ' + esc(when(o.at)) + '</span></span><span class="oa">Ver ›</span></a></div>'; }).join('') : '';
    if (!token) {
      app.innerHTML = head + (localHtml || '<div class="empty">Todavía no has hecho pedidos en este celular.</div>') +
        '<div class="card"><div class="ct">👤 Con tu cuenta los ves todos</div><p class="mut">Desde cualquier celular, con <b>🔁 Repetir pedido</b>.</p><div class="row2" style="margin-top:10px"><a class="btn" style="margin:0;padding:12px" href="/pedidos#crear">Crear cuenta</a><a class="btnl" href="/pedidos#entrar">Entrar</a></div></div>';
      return;
    }
    app.innerHTML = head + '<div id="olist"><div class="loading">Cargando…</div></div>';
    cli('GET', '/pedidos').then(function (list) {
      var el = document.getElementById('olist'); if (!el) return;
      el.innerHTML = list.length ? list.map(orderCard).join('') : '<div class="empty"><div style="font-size:44px">🧾</div>Todavía no has hecho pedidos con tu cuenta.<br>Abre el enlace de tu negocio y pide.</div>';
    }, function (e) { if (!token) return showOrders(); var el = document.getElementById('olist'); if (el) el.innerHTML = '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function repeatOrder(id) {
    toast('Buscando los precios de hoy…');
    cli('POST', '/repetir', { id: +id }).then(function (r) {
      if (!r.items.length) { toast('Ya no hay nada de ese pedido: ' + r.missing.join(', ')); return; }
      var c = {}; r.items.forEach(function (i) { c[i.productId] = i.qty; });
      try {
        localStorage.setItem('vp.' + r.slug + '.cart', JSON.stringify(c));
        var f = JSON.parse(localStorage.getItem('vp.' + r.slug + '.form') || '{}') || {};
        if (r.zone) { f.zone = r.zone; localStorage.setItem('vp.' + r.slug + '.form', JSON.stringify(f)); }
      } catch (e) { }
      sset('repetir.' + r.slug, { missing: r.missing, changed: r.changed });
      location.href = '/t/' + r.slug + '#carrito';
    }, function (e) { toast(e.message); });
  }

  // ---------- Cuenta ----------
  function showAccount() {
    showNav('cuenta');
    var m = me || { name: '', email: '', phone: '', addresses: [] };
    app.innerHTML = '<div class="hd nob"><div><h1>Cuenta</h1><div class="sub">Vitrina Pedidos</div></div></div>' +
      '<div class="card prof"><div class="av">' + esc((m.name || '?').charAt(0).toUpperCase()) + '</div><div><b>' + esc(m.name) + '</b><div class="mut">' + esc(m.email) + '</div><div class="mut">' + esc(m.phone) + '</div>' +
      (m.verified ? '<span class="green">✓ Correo confirmado</span>' : '<a href="/pedidos#verificar" class="warnl">✉️ Confirmar mi correo</a>') + '</div></div>' +
      '<div class="card menu">' +
      '<button data-a="editme"><span>✏️ Mis datos</span><span class="mut">Nombre y teléfono ›</span></button>' +
      '<a href="/pedidos#direcciones"><span>📍 Mis direcciones</span><span class="mut">' + (m.addresses || []).length + ' guardadas ›</span></a>' +
      '<a href="/pedidos#pedidos"><span>🧾 Mis pedidos</span><span class="mut">›</span></a>' +
      '</div><div id="editme"></div>' + installCard(true) +
      '<div class="card menu"><a href="/pedidos#ayuda"><span>❓ Ayuda</span><span class="mut">›</span></a><a href="/pedidos#privacidad"><span>🔒 Privacidad</span><span class="mut">›</span></a><a href="/pedidos#terminos"><span>📄 Términos</span><span class="mut">›</span></a></div>' +
      '<div class="card menu"><button data-a="mydata"><span>⬇️ Descargar mis datos</span><span class="mut">Archivo JSON ›</span></button>' +
      '<button data-a="logout"><span>🚪 Salir de mi cuenta</span><span></span></button>' +
      '<button data-a="delask" class="danger"><span>🗑️ Borrar mi cuenta</span><span></span></button></div><div id="del"></div>' + footer();
    refreshMe().then(function (n) { if (n && (n.name !== m.name || n.verified !== m.verified || (n.addresses || []).length !== (m.addresses || []).length)) showAccount(); });
  }
  function editMe() {
    var el = document.getElementById('editme'); if (!el) return;
    el.innerHTML = '<div class="card"><div class="ct">Mis datos</div>' + field('e-name', 'Nombre', me.name, 'autocomplete="name" maxlength="60"') + field('e-phone', 'Teléfono', me.phone, 'type="tel" maxlength="20"') +
      '<div class="mut" style="margin-top:8px">El correo no se cambia aquí: es con el que entras.</div><button class="btn" data-a="saveme">Guardar</button></div>';
    el.scrollIntoView({ block: 'center' });
  }
  function downloadData() {
    fetch('/v1/clientes/mis-datos', { headers: { Authorization: 'Bearer ' + token } }).then(function (r) {
      if (!r.ok) throw new Error('No se pudo bajar. Inténtalo otra vez.');
      return r.blob();
    }).then(function (b) {
      var a = document.createElement('a'); a.href = URL.createObjectURL(b); a.download = 'mis-datos-vitrina-pedidos.json'; document.body.appendChild(a); a.click(); a.remove();
      toast('Listo: se bajó el archivo con tus datos');
    }, function (e) { toast(e.message); });
  }

  function showAddresses() {
    showNav('cuenta');
    var list = (me && me.addresses) || [];
    app.innerHTML = header('Mis direcciones', 'Para pedir más rápido', '#cuenta') +
      (list.length ? '<div class="card">' + list.map(function (a) {
        return '<div class="li"><span class="nm"><b>' + esc(a.label) + '</b> · ' + esc(a.address) + '<br><span class="mut">' + esc([a.reference, a.zone, a.lat != null ? 'punto en el mapa ✓' : ''].filter(Boolean).join(' · ')) + '</span></span>' +
          '<span><a class="lnk" href="/pedidos#direccion/' + a.id + '">Cambiar</a></span></div>';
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
  app.addEventListener('click', function (e) {
    var t = e.target.closest('[data-a],[data-back]'); if (!t) return;
    if (t.hasAttribute('data-back')) { sset('back', location.pathname + location.hash); if (!t.getAttribute('data-a')) return; }
    var a = t.getAttribute('data-a'), id = t.getAttribute('data-id');
    if (a === 'add' || a === 'plus') { if (a === 'add') addOne(id); else setQty(id, (cart[id] || 0) + step(product(id))); after(); }
    else if (a === 'minus') { setQty(id, (cart[id] || 0) - step(product(id))); after(); }
    else if (a === 'tab') { tab = t.getAttribute('data-t'); search = ''; showShop(); }
    else if (a === 'go') { var h = t.getAttribute('data-h'); if (h.charAt(0) === '/') location.href = h; else { location.hash = h; } window.scrollTo(0, 0); }
    else if (a === 'miss') { extra.ifMissing = t.getAttribute('data-v'); renderCart(quote); }
    else if (a === 'pay') { keepFields(); extra.pay = t.getAttribute('data-v'); renderCheckout(quote); }
    else if (a === 'pts') { keepFields(); extra.usePoints = !extra.usePoints; renderCheckout(quote); }
    else if (a === 'dcat') { dirState.cat = dirState.cat === t.getAttribute('data-v') ? '' : t.getAttribute('data-v'); if (location.hash === '#buscar') runSearch(); else loadDirectory(); }
    else if (a === 'dopen') { dirState.open = !dirState.open; if (location.hash === '#buscar') runSearch(); else loadDirectory(); }
    else if (a === 'rnc') { keepFields(); extra.rnc = !extra.rnc; renderCheckout(quote); }
    else if (a === 'addr') {
      keepFields();
      var found = ((me && me.addresses) || []).filter(function (x) { return String(x.id) === id; })[0] || (me && me.addresses && me.addresses[0]);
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
      var url = location.origin + '/t/' + slug;
      if (navigator.share) navigator.share({ title: shop.name, text: 'Pide a ' + shop.name + ' desde tu celular', url: url }).catch(function () { });
      else if (navigator.clipboard) navigator.clipboard.writeText(url).then(function () { toast('Enlace copiado'); });
    }
    // La app
    else if (a === 'lmode') { lastErr = ''; location.hash = t.getAttribute('data-v'); }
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
    else if (a === 'mydata') downloadData();
    else if (a === 'logout') cli('POST', '/salir').then(null, function () { }).then(function () { setSession('', null); toast('Saliste de tu cuenta'); location.hash = ''; });
    else if (a === 'delask') {
      var d = document.getElementById('del');
      d.innerHTML = '<div class="card danger-card"><div class="ct">¿Borrar tu cuenta?</div><p class="mut">Se borran tus datos, tus direcciones, tus favoritos y la lista de tus pedidos. No se puede deshacer. Cada negocio conserva los pedidos que le hiciste para su contabilidad.</p>' +
        field('d-pass', 'Tu contraseña', '', 'type="password" autocomplete="current-password" maxlength="128"') + '<button class="btn red" data-a="delete">Borrar mi cuenta</button></div>';
      d.scrollIntoView({ block: 'center' });
    }
    else if (a === 'delete') cli('POST', '/borrar', { password: document.getElementById('d-pass').value }).then(function () { setSession('', null); toast('Tu cuenta se borró'); location.hash = ''; }, function (er) { toast(er.message); });
    else if (a === 'alabel') { var v = t.getAttribute('data-v'); addrForm.label = v; showAddressForm(addrForm.key); }
    else if (a === 'aloc') locate(function (la, ln) { addrForm.lat = la; addrForm.lng = ln; showAddressForm(addrForm.key); });
    else if (a === 'anoloc') { addrForm.lat = null; addrForm.lng = null; showAddressForm(addrForm.key); }
    else if (a === 'asave') {
      var f = addrForm;
      cli('POST', '/direcciones', { id: f.id, label: f.label === 'Otra' ? 'Otra' : f.label, address: f.address, reference: f.reference, zone: f.zone, lat: f.lat, lng: f.lng })
        .then(function (m) { setMe(m); addrForm = null; toast('Dirección guardada'); location.hash = 'direcciones'; }, function (er) { lastErr = er.message; showAddressForm(f.key); });
    }
    else if (a === 'adel') cli('DELETE', '/direcciones/' + addrForm.id).then(function (m) { setMe(m); addrForm = null; toast('Dirección borrada'); location.hash = 'direcciones'; }, function (er) { toast(er.message); });
  });
  function toggleFav() {
    if (!token) { sset('back', location.pathname); toast('Entra a tu cuenta para guardar tus favoritos'); location.href = '/pedidos#entrar'; return; }
    var on = !isFav(shop.slug);
    cli('POST', '/favoritos', { slug: shop.slug, on: on }).then(function (m) { setMe(m); toast(on ? 'Guardado en tus favoritos ♥' : 'Quitado de tus favoritos'); var b = app.querySelector('[data-a=fav]'); if (b) { b.textContent = on ? '♥' : '♡'; b.classList.toggle('on', on); } },
      function (er) { toast(er.message); });
  }
  function after() {
    if (location.hash === '#carrito') { if (!items().length) { location.hash = ''; return; } getQuote().then(renderCart, function (e) { toast(e.message); }); }
    else { renderGrid(); renderBar(); }
  }
  function locate(done) {
    if (!navigator.geolocation) { toast('Este celular no puede dar la ubicación'); return; }
    keepFields(); toast('Buscando tu ubicación…');
    navigator.geolocation.getCurrentPosition(function (p) { extra.lat = p.coords.latitude; extra.lng = p.coords.longitude; done(p.coords.latitude, p.coords.longitude); toast('Ubicación lista'); },
      function () { toast('No se pudo: dale permiso de ubicación al navegador o escribe una buena referencia'); }, { enableHighAccuracy: true, timeout: 15000 });
  }
  window.addEventListener('hashchange', route);
  // Con la sesión abierta, los datos de la cuenta se refrescan al abrir (favoritos y direcciones al día).
  if (token && !inApp) refreshMe().then(function () { if (shop && !location.hash && !(parts[2])) showShop(); });
  route();
})();
