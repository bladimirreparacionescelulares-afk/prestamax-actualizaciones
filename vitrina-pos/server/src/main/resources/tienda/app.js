// Vitrina Pedidos (fase 1): la página de pedidos de un negocio. Sin nada de afuera; los datos vienen de /v1/tienda/<enlace>/…
// Vistas: la tienda, el carrito (#carrito), confirmar (#pagar), el seguimiento (/t/<enlace>/p/<clave>) y privacidad, términos y ayuda.
(function () {
  'use strict';
  var parts = location.pathname.split('/').filter(Boolean); // ["t", slug, ...]
  var slug = (parts[1] || '').toLowerCase();
  var api = '/v1/tienda/' + encodeURIComponent(slug);
  var app = document.getElementById('app');
  var shop = null, quote = null, quoteKey = '', status = null, pollTimer = null, busy = false, lastErr = '';
  var tab = 'ALL', search = '';
  var KEY = 'vp.' + slug;
  function load(k, d) { try { var v = localStorage.getItem(KEY + '.' + k); return v ? JSON.parse(v) : d; } catch (e) { return d; } }
  function save(k, v) { try { localStorage.setItem(KEY + '.' + k, JSON.stringify(v)); } catch (e) { } }
  var cart = load('cart', {}); // id -> qty
  var form = load('form', { name: '', phone: '', address: '', reference: '', zone: '', remember: true });
  var extra = { ifMissing: 'CAMBIAR', note: '', pay: '', changeFor: '', rnc: false, rncNum: '', rncName: '', lat: null, lng: null, photo: '', photoUrl: '', website: '' };

  document.getElementById('manifest').setAttribute('href', '/t/' + slug + '/manifest.webmanifest');

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  function sym() { return (shop && shop.currency) || (status && status.currency) || 'RD$'; }
  function group(n) { return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ','); }
  function money(c) { var neg = c < 0; c = Math.abs(Math.round(c)); return (neg ? '−' : '') + sym() + group(Math.floor(c / 100)) + '.' + String(c % 100).padStart(2, '0'); }
  function whole(c) { return c % 100 === 0 ? sym() + group(Math.round(c / 100)) : money(c); }
  function plain(c) { return group(Math.floor(Math.round(c) / 100)) + '.' + String(Math.round(c) % 100).padStart(2, '0'); }
  function qtyText(q) { return (Math.round(q * 1000) / 1000).toString(); }
  function toast(t) { var d = document.createElement('div'); d.className = 'toast'; d.textContent = t; document.body.appendChild(d); setTimeout(function () { d.remove(); }, 2600); }

  function req(method, path, body, raw) {
    var o = { method: method, headers: {} };
    if (body !== undefined) {
      if (raw) { o.body = body; o.headers['Content-Type'] = 'application/octet-stream'; }
      else { o.body = JSON.stringify(body); o.headers['Content-Type'] = 'application/json'; }
    }
    return fetch(api + path, o).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (j) {
        if (!r.ok) throw new Error(j.error || 'No se pudo. Revisa tu internet e inténtalo otra vez.');
        return j;
      });
    }, function () { throw new Error('No hay internet. Revisa tu conexión e inténtalo otra vez.'); });
  }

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
  function addOne(id) { var p = product(id); if (!p) return; setQty(id, (cart[id] || 0) + (cart[id] ? step(p) : (p.weighed ? 1 : 1))); }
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
    var view = parts[2] || '';
    if (view === 'p') return showStatus(parts[3] || '');
    if (view === 'privacidad' || view === 'terminos' || view === 'ayuda') return showDoc(view);
    var h = location.hash;
    if (!shop) return loadShop().then(route, function (e) { app.innerHTML = '<div class="empty"><div style="font-size:44px">🏪</div><h2>' + esc(e.message) + '</h2><p class="mut">Pídele al negocio su enlace otra vez.</p></div>'; });
    if (h === '#carrito') return showCart();
    if (h === '#pagar') return showCheckout();
    return showShop();
  }

  function loadShop() {
    return req('GET', '/datos').then(function (s) {
      shop = s; document.title = s.name + ' · Pedidos';
      cleanCart();
      if (s.zones.length && !s.zones.some(function (z) { return z.name === form.zone; })) form.zone = '';
    });
  }

  function hero() {
    var s = shop;
    var logo = s.logo ? '<img alt="" src="' + esc(s.logo) + '">' : (s.initials ? esc(s.initials) : '🛒');
    var line1 = [s.openText, '🛵 ' + s.eta, 'Envío ' + (s.zones.length > 1 ? 'desde ' : '') + whole(s.fee)].join(' · ');
    var line2 = [s.minimum > 0 ? 'Pedido mínimo ' + whole(s.minimum) : '', s.methodsText].filter(Boolean).join(' · ');
    var mine = load('orders', []);
    return '<div class="hero"><div class="top"><span></span><span>' + (s.whatsapp ? '<button data-a="wa" aria-label="WhatsApp">💬</button>' : '') +
      '<button data-a="share" aria-label="Compartir">🔗</button></span></div>' +
      '<div class="biz"><div class="logo">' + logo + '</div><div><h1>' + esc(s.name) + '</h1><div class="info">' + esc(line1) + '</div><div class="info">' + esc(line2) + '</div>' +
      (s.freeFrom > 0 ? '<span class="pillw">Envío gratis desde ' + esc(whole(s.freeFrom)) + '</span>' : '') + '</div></div></div>' +
      (!s.open ? '<div class="banner red"><b>' + esc(s.openText) + '.</b> Puedes ver el catálogo; los pedidos se reciben en el horario: ' + esc(s.hours) + '.</div>' : '') +
      (s.busy ? '<div class="banner warn">⏳ Hay muchos pedidos ahora: el tiempo de entrega es un poco más largo.</div>' : '') +
      (mine.length ? '<div class="banner ok">🧾 Tu pedido #' + esc(mine[0].number) + ' · <a href="/t/' + esc(slug) + '/p/' + esc(mine[0].code) + '">Ver cómo va</a></div>' : '');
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
    return '<div class="foot"><a href="/t/' + esc(slug) + '/ayuda">Ayuda</a>·<a href="/t/' + esc(slug) + '/privacidad">Privacidad</a>·<a href="/t/' + esc(slug) + '/terminos">Términos</a><br><span>Hecho con Vitrina POS</span></div>';
  }

  function header(title, sub, back) {
    return '<div class="hd"><button data-a="go" data-h="' + esc(back) + '" aria-label="Atrás">←</button><div><h1>' + esc(title) + '</h1><div class="sub">' + esc(sub) + '</div></div></div>';
  }

  function showCart() {
    if (!items().length) { location.hash = ''; return; }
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
      (q.approx ? '<div class="mut">Lo que se vende por peso se pesa al preparar: el total puede cambiar un poco.</div>' : '');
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
    app.innerHTML = header('Tu carrito', shop.name, '') + miss + '<div class="card" style="padding-top:6px">' + lines + '</div>' +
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
    if (!extra.pay) extra.pay = shop.methods[0] || '';
    getQuote().then(renderCheckout, function (e) { app.innerHTML = header('Confirmar pedido', shop.name, '#carrito') + '<div class="err-msg">' + esc(e.message) + '</div>'; });
  }
  function input(id, label, value, attrs) { return '<label class="f" id="f-' + id + '"><span>' + label + '</span><input id="' + id + '" value="' + esc(value) + '" ' + (attrs || '') + '></label>'; }
  function renderCheckout(q) {
    var pays = shop.methods.map(function (m) {
      var t = m === 'EFECTIVO' ? '<b>Efectivo al recibir</b>' : m === 'TARJETA' ? '<b>Tarjeta al recibir</b> <span class="mut">· el mensajero lleva el verifone</span>' : '<b>Transferencia</b> <span class="mut">· subes el comprobante</span>';
      var more = '';
      if (m === 'EFECTIVO' && extra.pay === m) more = '<div class="row2">' + input('change', 'Llevo cambio de (' + esc(sym()) + ')', extra.changeFor, 'inputmode="numeric" placeholder="Ej.: 3,000"') + '<div></div></div>';
      if (m === 'TRANSFERENCIA' && extra.pay === m) more = '<div class="banner ok" style="white-space:pre-line">' + esc(shop.transferInfo) + '\nMonto: <b>' + esc(money(q.total)) + '</b>' + (q.approx ? ' (aprox.: el negocio te confirma el total final)' : '') + '</div>' +
        '<label class="btnl" style="margin-top:10px">📷 ' + (extra.photo ? 'Cambiar la foto del comprobante' : 'Subir la foto del comprobante') + '<input id="photo" type="file" accept="image/*" style="display:none"></label>' +
        (extra.photoUrl ? '<img class="photo" alt="Comprobante" src="' + esc(extra.photoUrl) + '">' : '');
      return '<button class="opt' + (extra.pay === m ? ' on' : '') + '" data-a="pay" data-v="' + m + '"><span class="rad"></span><span>' + t + '</span></button>' + more;
    }).join('');
    var loc = extra.lat != null ? '<span class="green">📍 Ubicación lista ✓</span> <button class="lnk" data-a="loc">Cambiar</button>' : '<button class="lnk" data-a="loc">📍 Usar mi ubicación (ayuda al mensajero)</button>';
    app.innerHTML = header('Confirmar pedido', shop.name + ' · ' + money(q.total), '#carrito') +
      '<div class="card"><div class="ct">📍 ¿Dónde te lo llevamos?</div>' +
      input('name', 'Tu nombre', form.name, 'autocomplete="name" maxlength="60"') +
      input('phone', 'Teléfono (WhatsApp)', form.phone, 'type="tel" autocomplete="tel" maxlength="20" placeholder="809-555-0142"') +
      input('address', 'Dirección', form.address, 'autocomplete="street-address" maxlength="200" placeholder="Calle 5 #12, Los Mina"') +
      input('reference', 'Referencia', form.reference, 'maxlength="160" placeholder="Casa verde, frente al colmado"') +
      zoneSelect() + '<div>' + loc + '</div>' +
      '<label class="hp" aria-hidden="true">No llenes esto<input id="website" tabindex="-1" autocomplete="off"></label></div>' +
      '<div class="card"><div class="ct">💳 ¿Cómo vas a pagar?</div>' + pays + '</div>' +
      '<div class="card"><div class="sw"><div><div>Factura con RNC</div><div class="mut">Para crédito fiscal (comprobante fiscal)</div></div><button class="toggle' + (extra.rnc ? ' on' : '') + '" data-a="rnc" aria-label="Factura con RNC"></button></div>' +
      (extra.rnc ? '<div class="row2">' + input('rncNum', 'RNC o cédula', extra.rncNum, 'inputmode="numeric" maxlength="13"') + input('rncName', 'Nombre o razón social', extra.rncName, 'maxlength="120"') + '</div>' : '') + '</div>' +
      '<label class="sw" style="margin-top:14px"><span class="mut">Recordar mis datos en este celular</span><input id="remember" type="checkbox"' + (form.remember ? ' checked' : '') + '></label>' +
      (lastErr ? '<div class="err-msg" id="err">' + esc(lastErr) + '</div>' : '') +
      '<button class="btn" data-a="place"' + (busy ? ' disabled' : '') + '>' + (busy ? 'Enviando…' : 'Hacer pedido · ' + esc(whole(q.total))) + '</button>' +
      '<div class="mut" style="text-align:center;margin-top:10px">Al hacer el pedido aceptas los <a href="/t/' + esc(slug) + '/terminos">términos</a> y la <a href="/t/' + esc(slug) + '/privacidad">privacidad</a>.</div>';
    ['name', 'phone', 'address', 'reference'].forEach(function (k) { var e = document.getElementById(k); e.addEventListener('input', function () { form[k] = e.value; if (form.remember) save('form', form); }); });
    var z = document.getElementById('zone'); if (z) z.addEventListener('change', function (e) { form.zone = e.target.value; save('form', form); keepFields(); getQuote(true).then(renderCheckout); });
    var c = document.getElementById('change'); if (c) c.addEventListener('input', function () { extra.changeFor = c.value; });
    var r1 = document.getElementById('rncNum'); if (r1) r1.addEventListener('input', function () { extra.rncNum = r1.value; });
    var r2 = document.getElementById('rncName'); if (r2) r2.addEventListener('input', function () { extra.rncName = r2.value; });
    var w = document.getElementById('website'); w.addEventListener('input', function () { extra.website = w.value; });
    var rem = document.getElementById('remember'); rem.addEventListener('change', function () { form.remember = rem.checked; save('form', rem.checked ? form : { remember: false }); });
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
    req('POST', '/pedido', {
      items: items(), zone: form.zone || '', name: form.name, phone: form.phone, address: form.address, reference: form.reference, lat: extra.lat, lng: extra.lng,
      pay: extra.pay, changeFor: extra.pay === 'EFECTIVO' ? change : 0, ifMissing: extra.ifMissing, note: extra.note, rnc: extra.rnc ? extra.rncNum : '',
      rncName: extra.rnc ? extra.rncName : '', photo: extra.pay === 'TRANSFERENCIA' ? extra.photo : '', website: extra.website, token: shop.token,
    }).then(function (r) {
      var mine = load('orders', []).filter(function (o) { return o.code !== r.code; });
      mine.unshift({ code: r.code, number: r.number, at: Date.now() }); save('orders', mine.slice(0, 5));
      cart = {}; save('cart', cart); quote = null; busy = false;
      if (!form.remember) save('form', { remember: false });
      location.href = r.path;
    }, function (e) { busy = false; lastErr = e.message; renderCheckout(quote); });
  }

  // ---------- Seguimiento ----------
  function showStatus(code) {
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
    app.innerHTML = header('Pedido #' + s.number, s.business + ' · ' + money(s.total), '/t/' + slug) +
      '<div class="card big' + (bad ? ' bad' : '') + '"><div class="e">' + esc(s.emoji) + '</div><b>' + esc(s.title) + '</b><div class="mut" style="font-size:15px">' + esc(s.subtitle) + '</div></div>' +
      '<div class="card steps">' + steps + '</div>' + courier +
      '<div class="card"><div class="li"><span>' + esc(s.totalLabel) + '</span><b>' + esc(money(s.total)) + '</b></div><div class="li"><span>Pagas</span><span>' + esc(s.pay) + '</span></div>' +
      (s.ifMissing ? '<div class="li"><span>Si algo no hay</span><span>' + esc(s.ifMissing) + '</span></div>' : '') + '</div>' +
      '<div class="card"><div class="ct">Tu pedido</div>' + lines + '</div>' +
      (!s.done ? '<div class="mut" style="text-align:center;margin-top:12px">Esta página se actualiza sola. Guárdala para ver cómo va.</div>' : '<a class="btn" href="/t/' + esc(slug) + '">Hacer otro pedido</a>') + footer();
  }

  // ---------- Privacidad, términos y ayuda ----------
  function showDoc(which) {
    var biz = (shop && shop.name) || 'el negocio';
    var back = '/t/' + slug;
    var docs = {
      privacidad: ['Privacidad', '<p>Cuando haces un pedido, le damos a <b>' + esc(biz) + '</b> solo lo necesario para preparártelo y llevártelo: tu nombre, tu teléfono, la dirección con su referencia, tu ubicación si decides mandarla, lo que pediste, cómo vas a pagar y, si la pides, el RNC para tu factura.</p>' +
        '<h2>Para qué se usan</h2><ul><li>Preparar y entregar tu pedido y llamarte o escribirte si hace falta.</li><li>Cobrar y hacer la factura.</li><li>Evitar pedidos falsos (por ejemplo, limitar los pedidos de un número nuevo).</li></ul>' +
        '<h2>Lo que no hacemos</h2><ul><li>No vendemos ni compartimos tus datos con otros negocios.</li><li>La página de seguimiento solo muestra tu primer nombre.</li><li>Tu ubicación solo se pide si tocas “Usar mi ubicación”.</li></ul>' +
        '<h2>En este celular</h2><p>Si dejas marcado “Recordar mis datos”, tu nombre, teléfono y dirección se guardan solo en este celular para la próxima vez. Puedes quitarlo cuando quieras.</p>' +
        '<h2>Tus derechos</h2><p>Puedes pedirle a ' + esc(biz) + ' ver, corregir o borrar tus datos (Ley 172-13 de protección de datos personales de la República Dominicana). Escríbele por WhatsApp.</p>'],
      terminos: ['Términos', '<ul><li>Los precios, ofertas y promociones son los del negocio en el momento de hacer el pedido.</li><li>Lo que se vende por peso (carnes, frutas, etc.) se pesa al preparar: el total final puede ser un poco más o menos que el aproximado.</li>' +
        '<li>Si algo no hay, el negocio hace lo que elegiste: cambiarlo por uno parecido, llamarte o quitarlo.</li><li>El negocio puede aceptar o rechazar un pedido (por ejemplo, si está cerrando o no llega a tu zona) y te lo dice en la página de tu pedido.</li>' +
        '<li>Pagas al recibir en efectivo o con tarjeta, o por transferencia con la foto del comprobante (el negocio la confirma).</li><li>Hacer pedidos falsos puede hacer que el negocio bloquee tu número.</li>' +
        '<li>Cualquier problema con tu pedido lo resuelve directamente ' + esc(biz) + '. Vitrina POS solo da la página.</li></ul>'],
      ayuda: ['Ayuda', '<h2>¿Cómo pido?</h2><ol><li>Toca <b>+</b> en lo que quieres. Usa la búsqueda o las pestañas.</li><li>Toca <b>Ver carrito</b>, revisa las cantidades y elige qué hacemos si algo no hay.</li><li>Toca <b>Seguir al pago</b>, escribe tu dirección, elige cómo pagas y toca <b>Hacer pedido</b>.</li></ol>' +
        '<h2>¿Cómo sé cómo va?</h2><p>Después de pedir verás tu pedido con sus pasos: Recibido, Preparando, En camino y Entregado. La página se actualiza sola. Si vuelves a la tienda, arriba sale “Ver cómo va”.</p>' +
        '<h2>¿Lo pongo en mi pantalla?</h2><p>En Android: menú ⋮ del navegador → <b>Agregar a la pantalla principal</b>. En iPhone: botón compartir → <b>Agregar a inicio</b>. Así abres la tienda como una app.</p>' +
        '<h2>¿Por qué dice “aprox.”?</h2><p>Lo que se vende por libra se pesa al preparar. El negocio te dice el total final en la página de tu pedido.</p>' +
        '<h2>¿Otra pregunta?</h2><p>Escríbele al negocio por WhatsApp desde el botón 💬 de arriba.</p>'],
    };
    var d = docs[which];
    app.innerHTML = header(d[0], biz, back) + '<div class="card doc">' + d[1] + '</div>' + footer();
    if (!shop) loadShop().then(function () { showDoc(which); }, function () { });
  }

  // ---------- Toques ----------
  app.addEventListener('click', function (e) {
    var t = e.target.closest('[data-a]'); if (!t) return;
    var a = t.getAttribute('data-a'), id = t.getAttribute('data-id');
    if (a === 'add' || a === 'plus') { if (a === 'add') addOne(id); else setQty(id, (cart[id] || 0) + step(product(id))); after(); }
    else if (a === 'minus') { setQty(id, (cart[id] || 0) - step(product(id))); after(); }
    else if (a === 'tab') { tab = t.getAttribute('data-t'); search = ''; showShop(); }
    else if (a === 'go') { var h = t.getAttribute('data-h'); if (h.charAt(0) === '/') location.href = h; else { location.hash = h; } window.scrollTo(0, 0); }
    else if (a === 'miss') { extra.ifMissing = t.getAttribute('data-v'); renderCart(quote); }
    else if (a === 'pay') { keepFields(); extra.pay = t.getAttribute('data-v'); renderCheckout(quote); }
    else if (a === 'rnc') { keepFields(); extra.rnc = !extra.rnc; renderCheckout(quote); }
    else if (a === 'place') place();
    else if (a === 'loc') locate();
    else if (a === 'wa' && shop.whatsapp) window.open('https://wa.me/' + shop.whatsapp, '_blank', 'noopener');
    else if (a === 'share') {
      var url = location.origin + '/t/' + slug;
      if (navigator.share) navigator.share({ title: shop.name, text: 'Pide a ' + shop.name + ' desde tu celular', url: url }).catch(function () { });
      else if (navigator.clipboard) navigator.clipboard.writeText(url).then(function () { toast('Enlace copiado'); });
    }
  });
  function after() {
    if (location.hash === '#carrito') { if (!items().length) { location.hash = ''; return; } getQuote().then(renderCart, function (e) { toast(e.message); }); }
    else { renderGrid(); renderBar(); }
  }
  function locate() {
    if (!navigator.geolocation) { toast('Este celular no puede dar la ubicación'); return; }
    keepFields(); toast('Buscando tu ubicación…');
    navigator.geolocation.getCurrentPosition(function (p) { extra.lat = p.coords.latitude; extra.lng = p.coords.longitude; renderCheckout(quote); toast('Ubicación lista'); },
      function () { toast('No se pudo: dale permiso de ubicación al navegador o escribe una buena referencia'); }, { enableHighAccuracy: true, timeout: 15000 });
  }
  window.addEventListener('hashchange', route);
  route();
})();
