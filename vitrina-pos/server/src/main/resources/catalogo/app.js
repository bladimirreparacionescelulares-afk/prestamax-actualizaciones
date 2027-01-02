// Catálogo en línea (…/c/<enlace>): los productos del negocio, para ver y preguntar por WhatsApp. Sin cuenta y sin carrito.
// Todo el texto se pone con textContent (nunca HTML armado con lo que escribió el negocio).
// La ficha de cada producto tiene su dirección (#p/<id>): se comparte y abre directo. Atrás cierra la ficha (como en
// Vitrina Pedidos): abrirla suma un paso y, si se abrió directo desde un enlace, queda el catálogo debajo.
(function () {
  'use strict';
  var app = document.getElementById('app');
  var slug = (location.pathname.split('/')[2] || '').toLowerCase();
  var PAGE = 48, OTROS = -1, SVC = 'svc';
  var data = null, catNames = {}, byId = {}, optOf = {}, svcById = {};
  var savedMode = 'grid';
  try { savedMode = localStorage.getItem('catalogo-vista') === 'list' ? 'list' : 'grid'; } catch (e) { }
  var view = { q: '', cat: null, ids: null, idsLabel: '', limit: PAGE, mode: savedMode, sort: 'top', avail: false, offer: false, range: null };
  var refs = {}, io = null, sheetOpen = false, ownStep = false;

  // ---------- Ayudas ----------
  function h(tag, attrs, kids) {
    var e = document.createElement(tag);
    if (attrs) for (var k in attrs) {
      var v = attrs[k];
      if (v == null || v === false) continue;
      if (k === 'class') e.className = v;
      else if (k === 'text') e.textContent = v;
      else if (k === 'style') e.setAttribute('style', v);
      else if (k.slice(0, 2) === 'on') e.addEventListener(k.slice(2), v);
      else e.setAttribute(k, v === true ? '' : v);
    }
    (kids || []).forEach(function (c) { if (c == null || c === false) return; e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return e;
  }
  function norm(s) { return (s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim(); }
  function money(c) {
    var neg = c < 0; c = Math.abs(c);
    var whole = Math.floor(c / 100), cents = c % 100;
    var t = String(whole).replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    return (neg ? '-' : '') + data.currency + t + (cents ? '.' + String(cents).padStart(2, '0') : '');
  }
  function pct(p, old) { return old > p && p > 0 ? Math.round((old - p) * 100 / old) : 0; }
  function toast(msg) {
    var t = h('div', { class: 'toast', text: msg, role: 'status' });
    document.body.appendChild(t);
    setTimeout(function () { t.remove(); }, 2200);
  }
  function link(id) { return location.origin + '/c/' + data.slug + (id ? '#p/' + id : ''); }
  function waUrl(text) { return 'https://wa.me/' + data.whatsapp + '?text=' + encodeURIComponent(text); }
  function tone(id) { return 'g' + (Math.abs(id || 0) % 6); }

  // ---------- Los datos ----------
  function load() {
    fetch('/v1/c/' + encodeURIComponent(slug) + '/datos', { headers: { Accept: 'application/json' } }).then(function (r) {
      if (!r.ok) throw new Error(r.status === 404 ? 'Este catálogo no está disponible' : 'No se pudo abrir el catálogo. Revisa tu internet e inténtalo otra vez.');
      return r.json();
    }).then(function (d) {
      data = d;
      d.categories.forEach(function (c) { catNames[c.id] = c.name; });
      d.items.forEach(function (it) {
        byId[it.id] = it;
        it._k = norm([it.name, catNames[it.cat] || '', it.desc.slice(0, 160)].concat((it.opts || []).map(function (o) { return o.name; })).join(' '));
        (it.opts || []).forEach(function (o) { optOf[o.id] = it.id; });
      });
      d.services = d.services || [];
      d.services.forEach(function (sv) { svcById[sv.id] = sv; sv._k = norm([sv.name, sv.desc.slice(0, 160)].join(' ')); });
      render();
      fromHash(true);
    }, function (e) {
      app.textContent = '';
      app.appendChild(h('main', { class: 'gone' }, [h('div', { class: 'gone-ico', text: '🛍️' }), h('h1', { text: e.message }),
        h('p', { text: 'Pídele al negocio su enlace otra vez.' })]));
    });
  }

  // ---------- La página ----------
  function render() {
    var d = data;
    var root = document.documentElement.style;
    root.setProperty('--c1', d.colors[0]); root.setProperty('--c2', d.colors[1]); root.setProperty('--c3', d.colors[2]);
    if (d.colors[1] === '#141a1f') document.body.classList.add('neg');
    app.textContent = '';
    // Cabecera: logo, nombre, eslogan y lo que se sabe (abierto, dónde, domicilio).
    var chips = [];
    if (d.hours) chips.push(h('span', { class: 'hc ' + (d.open ? 'ok' : 'off'), text: d.hours }));
    if (d.place) chips.push(h('span', { class: 'hc', text: '📍 ' + d.place }));
    if (d.delivery) chips.push(h('span', { class: 'hc', text: '🚚 Pedidos a domicilio' }));
    function logo() { return d.logo ? h('img', { src: d.logo, alt: '' }) : h('span', { text: d.initials || '•' }); }
    var hero = h('header', { class: 'hero' + (d.cover ? ' cover' : '') }, [h('div', { class: 'wrap' }, [
      h('div', { class: 'top' }, [h('div', { class: 'lg' }, [logo()]), h('div', null, [h('h1', { text: d.name }), d.tagline ? h('small', { text: d.tagline }) : null])]),
      chips.length ? h('div', { class: 'chips' }, chips) : null,
    ])]);
    if (d.cover) hero.style.backgroundImage = 'url("' + d.cover.replace(/["\\]/g, '') + '")';
    app.appendChild(hero);
    // Buscador (filtra mientras se escribe, sin acentos). En el celular, al bajar queda una barra fija arriba con el logo
    // chico y el mismo buscador.
    var boxes = [];
    function searchBox(ph) {
      var input = h('input', { type: 'search', placeholder: ph, 'aria-label': 'Buscar en el catálogo', autocomplete: 'off', enterkeyhint: 'search' });
      var clr = h('button', { class: 'clr', 'aria-label': 'Borrar', text: '✕', hidden: true });
      function set(v, from) { view.q = v; boxes.forEach(function (b) { if (b.input !== from) b.input.value = v; b.clr.hidden = !v; }); view.limit = PAGE; drawGrid(); }
      input.addEventListener('input', function () { set(input.value, input); toTop(); });
      input.addEventListener('keydown', function (e) { if (e.key === 'Enter') input.blur(); });
      clr.addEventListener('click', function () { set('', null); input.focus(); });
      boxes.push({ input: input, clr: clr });
      return [h('span', { class: 'ic', text: '🔎' }), input, clr];
    }
    refs.search = h('div', { class: 'search' }, searchBox('Buscar en el catálogo…'));
    app.appendChild(refs.search);
    refs.bar = h('div', { class: 'sbar', 'aria-hidden': 'true' }, [h('div', { class: 'mini' }, [logo()]), h('div', { class: 'search s2' }, searchBox('Buscar en ' + d.name + '…'))]);
    app.appendChild(refs.bar);
    var main = h('main', { class: 'main wrap' });
    app.appendChild(main);
    // Ofertas de la semana.
    if (d.offers.length) {
      var allIds = [];
      d.offers.forEach(function (o) { o.ids.forEach(function (i) { if (allIds.indexOf(i) < 0) allIds.push(i); }); });
      main.appendChild(h('div', { class: 'sec' }, [h('h2', { text: 'Ofertas de la semana' }),
        allIds.length > 1 ? h('button', { class: 'lnk', text: 'Ver todas', onclick: function () { showIds(allIds, 'Ofertas'); } }) : null]));
      main.appendChild(h('div', { class: 'feat' }, d.offers.map(function (o) {
        return h('button', { class: 'fc t' + o.tone, onclick: function () { if (o.ids.length === 1) openSheet(o.ids[0]); else showIds(o.ids, o.title); } }, [
          h('small', { text: o.small }), h('b', { text: o.title }), o.tag ? h('span', { class: 'tag', text: o.tag }) : null,
          o.photo ? h('img', { class: 'ph', src: o.photo, alt: '', loading: 'lazy' }) : h('span', { class: 'em', text: o.emoji, 'aria-hidden': 'true' }),
        ]);
      })));
    }
    // Catálogo: la fila de categorías arriba (fija al bajar), el panel de la izquierda (fijo: ordenar, filtrar y los datos
    // del negocio; en el celular, botones rápidos debajo de las categorías) y todos los productos en Cuadros o Lista.
    refs.cats = h('div', { class: 'cats', role: 'tablist', 'aria-label': 'Categorías' });
    refs.mfil = h('div', { class: 'mfil' });
    refs.catbar = h('div', { class: 'catbar', id: 'catalogo' }, [refs.cats, refs.mfil]);
    main.appendChild(refs.catbar);
    refs.side = h('aside', { class: 'side', 'aria-label': 'Ordenar y filtrar' });
    refs.title = h('h2', { text: 'Todos los productos' });
    refs.count = h('span', { class: 'cnt' });
    refs.vt = toggle();
    refs.grid = h('div', { class: 'grid' });
    main.appendChild(h('div', { class: 'lay' }, [refs.side, h('div', { class: 'cont' }, [
      h('div', { class: 'tool' }, [refs.title, refs.count, h('span', { class: 'sp' }), refs.vt]),
      refs.grid, refs.extra = h('div'), refs.more = h('div', { class: 'more' })])]));
    var foot = [d.prices ? d.taxNote + ' · ' : '', 'Catálogo hecho con ', h('a', { href: '/', target: '_blank', rel: 'noopener', text: 'Vitrina' })];
    main.appendChild(h('footer', { class: 'foot' }, foot));
    // WhatsApp: el botón flotante (pregunta general) y, dentro de cada producto, "Preguntar por WhatsApp" con ese producto.
    if (d.whatsapp) app.appendChild(h('a', { class: 'wa', href: waUrl('Hola, vi su catálogo y quiero preguntar por un producto.'), target: '_blank', rel: 'noopener',
      'aria-label': 'Pregúntanos por WhatsApp', title: 'Pregúntanos por WhatsApp', onclick: function () { ev('whatsapp'); } }, [h('span', { text: '💬', 'aria-hidden': 'true' })]));
    cuts = priceCuts();
    drawCats(); drawFilters(); drawGrid();
    // Más productos al bajar (de 48 en 48): un catálogo de miles abre rápido.
    if ('IntersectionObserver' in window) {
      io = new IntersectionObserver(function (es) { if (es[0].isIntersecting) more(); }, { rootMargin: '600px' });
      io.observe(refs.more);
      // La barra fija del celular: sale cuando el buscador de arriba ya no se ve.
      new IntersectionObserver(function (es) {
        var stuck = !es[0].isIntersecting && es[0].boundingClientRect.top < 0;
        document.body.classList.toggle('stuck', stuck);
        refs.bar.setAttribute('aria-hidden', stuck ? 'false' : 'true');
      }).observe(refs.search);
    } else { view.limit = 100000; }
    visit();
  }

  /** Cuadros o Lista (se recuerda en este navegador). En el celular solo el dibujito. */
  function toggle() {
    function b(mode, ico, label) {
      return h('button', { 'data-m': mode, class: view.mode === mode ? 'on' : '', 'aria-label': label, title: label, 'aria-pressed': view.mode === mode ? 'true' : 'false',
        onclick: function () { setMode(mode); } }, [ico, h('span', { class: 'w', text: ' ' + label })]);
    }
    return h('div', { class: 'vt', role: 'group', 'aria-label': 'Cómo se ven' }, [b('grid', '▦', 'Cuadros'), b('list', '☰', 'Lista')]);
  }
  function setMode(m) {
    view.mode = m;
    try { localStorage.setItem('catalogo-vista', m); } catch (e) { }
    Array.prototype.forEach.call(refs.vt.children, function (b) { var on = b.getAttribute('data-m') === m; b.className = on ? 'on' : ''; b.setAttribute('aria-pressed', on ? 'true' : 'false'); });
    drawGrid();
  }

  /** Si ya se bajó más allá del catálogo, sube hasta la fila de categorías (al cambiar de categoría, filtrar o buscar). */
  function toTop() {
    var top = refs.catbar.getBoundingClientRect().top + window.scrollY - (innerWidth < 900 ? 64 : 0);
    if (window.scrollY > top + 4) window.scrollTo(0, top);
  }

  /** "CELULARES" se ve "Celulares" (lo escrito todo en mayúsculas); "USB" o "Audio" quedan como están. */
  function pretty(name) {
    var n = name || '';
    return n.length > 4 && n === n.toUpperCase() && n !== n.toLowerCase() ? n.charAt(0) + n.slice(1).toLowerCase() : n;
  }

  function drawCats() {
    var d = data, total = d.items.length + d.services.length;
    refs.cats.textContent = '';
    function on(c) { return view.ids ? c === 'ids' : view.cat === c; }
    function add(c, label, n, ic) {
      refs.cats.appendChild(h('button', { class: 'cat' + (on(c) ? ' on' : ''), role: 'tab', 'aria-selected': on(c) ? 'true' : 'false', title: label,
        onclick: function () { pick(c === 'ids' ? null : c); } }, [h('span', { class: 'e', text: ic, 'aria-hidden': 'true' }), h('span', { class: 'l', text: label }),
        n != null ? h('small', { text: n.toLocaleString('es-DO') }) : null]));
    }
    if (view.ids) add('ids', view.idsLabel, view.ids.length, '✕');
    add(null, 'Todo', total, '🛍️');
    d.categories.forEach(function (c) { add(c.id, pretty(c.name), c.count, c.ic || '🛍️'); });
    var others = d.items.filter(function (it) { return it.cat == null || !catNames[it.cat]; }).length;
    if (others && d.categories.length) add(OTROS, 'Otros', others, '📦');
    if (d.services.length) add(SVC, 'Servicios', d.services.length, '🔧');
    var cur = refs.cats.querySelector('.on');
    if (cur && cur.scrollIntoView && refs.cats.scrollWidth > refs.cats.clientWidth) {
      var l = cur.offsetLeft - refs.cats.offsetLeft - 24;
      refs.cats.scrollTo({ left: Math.max(0, l), behavior: 'smooth' });
    }
  }
  function pick(c) { view.cat = c; view.ids = null; view.limit = PAGE; drawCats(); drawGrid(); toTop(); }

  // ---------- Ordenar y filtrar ----------
  var SORTS = [['top', 'Destacados'], ['asc', 'Precio: menor a mayor'], ['desc', 'Precio: mayor a menor'], ['new', 'Lo más nuevo']];
  var cuts = null;
  /** Tres rangos de precio con números redondos (un tercio de los productos en cada uno, más o menos). */
  function priceCuts() {
    if (!data.prices) return null;
    var ps = data.items.map(function (it) { return it.price; }).filter(function (p) { return p > 0; }).sort(function (a, b) { return a - b; });
    if (ps.length < 6) return null;
    function round(c) {
      var v = c / 100, k = Math.pow(10, Math.floor(Math.log(v) / Math.LN10)), best = k;
      [1, 2, 2.5, 5, 10].forEach(function (m) { if (Math.abs(m * k - v) < Math.abs(best - v)) best = m * k; });
      return Math.round(best) * 100;
    }
    var a = round(ps[Math.floor(ps.length / 3)]), b = round(ps[Math.floor(ps.length * 2 / 3)]);
    if (!(a > 0) || b <= a) return null;
    return [a, b];
  }
  function rangeLabel(r) {
    var a = cuts[0], b = cuts[1];
    return r === 'a' ? 'Hasta ' + money(a) : r === 'b' ? money(a) + ' – ' + money(b).replace(data.currency, '') : 'Más de ' + money(b);
  }
  function setFilter(k, v) { view[k] = v; view.limit = PAGE; drawFilters(); drawGrid(); toTop(); }
  function filtersOn() { return view.avail || view.offer || view.range; }

  /** El panel de la izquierda (computadora) y los botones rápidos debajo de las categorías (celular). */
  function drawFilters() {
    var d = data;
    refs.side.textContent = ''; refs.mfil.textContent = '';
    function box(title, kids) { return h('div', { class: 'box' }, [h('h4', { text: title })].concat(kids)); }
    if (d.prices) refs.side.appendChild(box('Ordenar', SORTS.map(function (s) {
      var on = view.sort === s[0];
      return h('button', { class: 'opt' + (on ? ' on' : ''), role: 'radio', 'aria-checked': on ? 'true' : 'false', onclick: function () { setFilter('sort', s[0]); } },
        [h('span', { class: 'r', 'aria-hidden': 'true' }), s[1]]);
    })));
    var anyOffer = d.items.some(function (it) { return it.old > it.price || it.tag; }), anyOut = d.items.some(function (it) { return it.out; });
    function sw(label, key) {
      var on = !!view[key];
      return h('button', { class: 'tg', role: 'switch', 'aria-checked': on ? 'true' : 'false', onclick: function () { setFilter(key, !view[key]); } },
        [h('span', { text: label }), h('span', { class: 'sw' + (on ? ' on' : ''), 'aria-hidden': 'true' })]);
    }
    var shows = [anyOut ? sw('Solo disponibles', 'avail') : null, anyOffer ? sw('En oferta', 'offer') : null].filter(Boolean);
    if (shows.length) refs.side.appendChild(box('Mostrar', shows));
    if (cuts) refs.side.appendChild(box('Precio', [h('div', { class: 'pr' }, ['a', 'b', 'c'].map(function (r) {
      return h('button', { class: view.range === r ? 'on' : '', 'aria-pressed': view.range === r ? 'true' : 'false', text: rangeLabel(r), onclick: function () { setFilter('range', view.range === r ? null : r); } });
    }))]));
    if (filtersOn()) refs.side.appendChild(h('button', { class: 'clrf', text: 'Quitar filtros', onclick: clearFilters }));
    // Los datos del negocio (sin otro botón de WhatsApp: está el flotante y el de cada producto).
    var info = [];
    if (d.hours) info.push(h('p', { class: d.open ? 'ok' : 'off', text: d.hours }));
    if (d.place) info.push(h('p', { text: '📍 ' + d.place }));
    if (d.delivery) info.push(h('p', { text: '🚚 Pedidos a domicilio' }));
    if (info.length) refs.side.appendChild(box('El negocio', info));

    // Celular: Ordenar (lista del teléfono), Solo disponibles, En oferta y los precios, en una fila que se desliza.
    if (d.prices) {
      var sel = h('select', { 'aria-label': 'Ordenar', onchange: function (e) { setFilter('sort', e.target.value); } }, SORTS.map(function (s) {
        var o = h('option', { value: s[0], text: s[1] }); if (view.sort === s[0]) o.selected = true; return o;
      }));
      refs.mfil.appendChild(h('label', { class: 'chip sel' + (view.sort !== 'top' ? ' on' : '') }, [h('span', { text: '⇅ ' + (view.sort === 'top' ? 'Ordenar' : SORTS.filter(function (s) { return s[0] === view.sort; })[0][1]) }), sel]));
    }
    function chip(label, on, fn) { refs.mfil.appendChild(h('button', { class: 'chip' + (on ? ' on' : ''), 'aria-pressed': on ? 'true' : 'false', text: (on ? '✓ ' : '') + label, onclick: fn })); }
    if (anyOut) chip('Solo disponibles', view.avail, function () { setFilter('avail', !view.avail); });
    if (anyOffer) chip('En oferta', view.offer, function () { setFilter('offer', !view.offer); });
    if (cuts) ['a', 'b', 'c'].forEach(function (r) { chip(rangeLabel(r), view.range === r, function () { setFilter('range', view.range === r ? null : r); }); });
    refs.mfil.hidden = !refs.mfil.firstChild;
  }
  function clearFilters() { view.avail = false; view.offer = false; view.range = null; view.limit = PAGE; drawFilters(); drawGrid(); }

  /** De 48 en 48 mientras el final de la lista esté a la vista. */
  function more() {
    if (view.limit >= filtered().length) return;
    view.limit += PAGE;
    drawGrid(true);
    requestAnimationFrame(function () { if (refs.more.getBoundingClientRect().top < innerHeight + 600) more(); });
  }

  function showIds(ids, label) {
    view.ids = ids; view.idsLabel = label || 'Ofertas'; view.cat = null; view.limit = PAGE;
    drawCats(); drawGrid();
    refs.catbar.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  function catOf(it) { return it.cat != null && catNames[it.cat] ? it.cat : OTROS; }
  var listCache = null;
  function filtered() {
    var key = [view.q, view.cat, view.ids ? view.ids.join(',') : '', view.avail, view.offer, view.range, view.sort].join('|');
    if (listCache && listCache.key === key) return listCache.list;
    var q = norm(view.q), words = q ? q.split(/\s+/) : [];
    var list = view.cat === SVC && !view.ids ? [] : data.items.filter(function (it) {
      if (view.ids && view.ids.indexOf(it.id) < 0) return false;
      if (!view.ids && view.cat != null && catOf(it) !== view.cat) return false;
      if (view.avail && it.out) return false;
      if (view.offer && !(it.old > it.price || it.tag)) return false;
      if (view.range && cuts) {
        if (view.range === 'a' && it.price > cuts[0]) return false;
        if (view.range === 'b' && (it.price < cuts[0] || it.price > cuts[1])) return false;
        if (view.range === 'c' && it.price < cuts[1]) return false;
      }
      for (var i = 0; i < words.length; i++) if (it._k.indexOf(words[i]) < 0) return false;
      return true;
    });
    // "Destacados" es el orden de la nube (lo rebajado, lo que tiene foto y por nombre); lo agotado siempre al final.
    var out = function (it) { return it.out ? 1 : 0; };
    if (view.sort === 'asc') list = list.slice().sort(function (a, b) { return out(a) - out(b) || a.price - b.price; });
    else if (view.sort === 'desc') list = list.slice().sort(function (a, b) { return out(a) - out(b) || b.price - a.price; });
    else if (view.sort === 'new') list = list.slice().sort(function (a, b) { return out(a) - out(b) || (a.age || 0) - (b.age || 0); });
    else list = list.slice().sort(function (a, b) { return out(a) - out(b); });
    listCache = { key: key, list: list };
    return list;
  }
  /** Los servicios que van: todos en "Servicios"; en "Todo", debajo de los productos (sin filtros de precio u oferta). */
  function svcFiltered() {
    if (view.ids || (view.cat != null && view.cat !== SVC)) return [];
    if (view.cat !== SVC && (view.offer || view.range)) return [];
    var q = norm(view.q), words = q ? q.split(/\s+/) : [];
    return data.services.filter(function (s) { for (var i = 0; i < words.length; i++) if (s._k.indexOf(words[i]) < 0) return false; return true; });
  }
  // ---------- Tarjetas, filas y servicios ----------
  function thumb(it, big) {
    var src = it.mini || (it.photos && it.photos[0]);
    if (src) return h('img', { src: src, alt: '', loading: 'lazy', decoding: 'async' });
    var cat = it.cat != null && catNames[it.cat];
    return h('span', { class: 'ph' }, [h('span', { class: 'ic', text: it.ic || '🛍️', 'aria-hidden': 'true' }), big && cat ? h('span', { class: 'cn', text: cat }) : null]);
  }
  function badge(it) {
    var off = pct(it.price, it.old);
    return it.out ? h('span', { class: 'bd ag', text: 'Agotado' }) : off ? h('span', { class: 'bd', text: '-' + off + '%' }) : it.tag ? h('span', { class: 'bd pr', text: it.tag })
      : it.nw ? h('span', { class: 'bd nw', text: 'Nuevo' }) : null;
  }
  function priceEl(it, cls) {
    return data.prices
      ? h('div', { class: cls }, [it.from ? h('small', { text: 'Desde' }) : null, money(it.price), it.old > it.price ? h('s', { text: money(it.old) }) : null])
      : h('div', { class: cls + ' ask', text: 'Pregunta el precio' });
  }
  /** La tarjeta de Cuadros: la foto cuadrada, la categoría [withCat] (en "Todo" y al buscar), el nombre y el precio. */
  function card(it, withCat) {
    var cat = withCat && it.cat != null && catNames[it.cat] ? pretty(catNames[it.cat]) : '';
    return h('button', { class: 'pc' + (it.out ? ' out' : ''), onclick: function () { openSheet(it.id); } }, [
      h('div', { class: 'im ' + tone(it.cat != null ? it.cat : it.id) }, [badge(it), thumb(it, false)]),
      h('div', { class: 't' }, [cat ? h('span', { class: 'c', text: cat }) : null, h('div', { class: 'n', text: it.name }), priceEl(it, 'p')]),
    ]);
  }
  function row(it) {
    var cat = it.cat != null && catNames[it.cat] ? pretty(catNames[it.cat]) : '';
    var sub = it.out ? 'Agotado' : cat;
    return h('button', { class: 'li', onclick: function () { openSheet(it.id); } }, [
      h('span', { class: 'th ' + tone(it.cat != null ? it.cat : it.id) }, [thumb(it, false)]),
      h('span', { class: 'nm' }, [h('span', { class: 'n', text: it.name }), sub ? h('small', { class: it.out ? 'no' : '', text: sub }) : null]),
      priceEl(it, 'pr2'),
    ]);
  }
  function svcPrice(s) {
    if (s.kind === 'consultar') return h('b', { class: 'sp ask', text: 'Consultar' });
    return h('b', { class: 'sp' }, [s.kind === 'desde' ? h('small', { text: 'Desde' }) : null, money(s.price)]);
  }
  function svcCard(s) {
    return h('button', { class: 'svc', onclick: function () { openSheet(s.id); } }, [
      h('span', { class: 'th' }, [s.mini ? h('img', { src: s.mini, alt: '', loading: 'lazy' }) : h('span', { text: s.ic, 'aria-hidden': 'true' })]),
      h('span', { class: 'nm' }, [h('span', { class: 'n', text: s.name }), s.sub ? h('small', { text: s.sub }) : null]),
      svcPrice(s),
    ]);
  }

  function drawGrid(append) {
    var box = refs.grid;
    var list = filtered(), svcs = svcFiltered();
    var onlySvc = view.cat === SVC && !view.ids;
    refs.title.textContent = view.ids ? view.idsLabel : onlySvc ? 'Servicios' : view.cat === OTROS ? 'Otros' : view.cat != null ? pretty(catNames[view.cat]) : view.q.trim() ? 'Lo que encontramos' : 'Todos los productos';
    refs.count.textContent = onlySvc ? countText(svcs.length, true) : countText(list.length, false);
    refs.vt.hidden = onlySvc;
    var wantClass = onlySvc ? 'flat' : view.mode === 'list' ? 'list' : 'grid';
    var from = append && box.className === wantClass ? box.childElementCount : 0;
    if (!from) { box.textContent = ''; box.className = wantClass; refs.extra.textContent = ''; }
    if (onlySvc) {
      box.appendChild(h('div', { class: 'svcs all' }, svcs.map(svcCard)));
      return;
    }
    if (!list.length && !svcs.length) {
      box.className = 'grid';
      var msg = view.q ? 'No encontramos “' + view.q.trim() + '”. Prueba con otra palabra' + (data.whatsapp ? ' o pregúntanos por WhatsApp.' : '.')
        : filtersOn() ? 'No hay productos con estos filtros.' : 'No hay productos aquí todavía.';
      box.appendChild(h('div', { class: 'empty' }, [h('div', { text: msg }), filtersOn() ? h('button', { class: 'clrf', text: 'Quitar filtros', onclick: clearFilters }) : null]));
      return;
    }
    if (!list.length) box.className = '';
    var showCat = view.cat == null || view.ids;
    var frag = document.createDocumentFragment();
    list.slice(from, view.limit).forEach(function (it) { frag.appendChild(view.mode === 'list' ? row(it) : card(it, showCat)); });
    box.appendChild(frag);
    // Los servicios, debajo de todos los productos (en "Todo" o lo que se buscó).
    if (svcs.length && view.limit >= list.length && !refs.extra.firstChild)
      refs.extra.appendChild(h('div', { class: 'svcres' }, [h('div', { class: 'gh' }, [h('h3', { text: 'Servicios' }), h('span', { class: 'cnt', text: countText(svcs.length, true) })]),
        h('div', { class: 'svcs all' }, svcs.slice(0, 60).map(svcCard))]));
  }
  function countText(n, svc) { return n === 1 ? (svc ? '1 servicio' : '1 producto') : n.toLocaleString('es-DO') + (svc ? ' servicios' : ' productos'); }

  // ---------- "Cómo le va a tu catálogo" (solo cuentas: nada de la persona) ----------
  function ev(k, p) {
    var body = JSON.stringify(p ? { k: k, p: p } : { k: k }), url = '/v1/c/' + encodeURIComponent(slug) + '/evento';
    try { if (navigator.sendBeacon && navigator.sendBeacon(url, body)) return; } catch (e) { }
    try { fetch(url, { method: 'POST', body: body, keepalive: true, headers: { 'Content-Type': 'text/plain' } }).catch(function () { }); } catch (e) { }
  }
  function today() { var t = new Date(); return t.getFullYear() + '-' + (t.getMonth() + 1) + '-' + t.getDate(); }
  /** Una visita por persona al día: lo recuerda este navegador. */
  function visit() {
    var k = 'catalogo-visita-' + slug;
    try { if (localStorage.getItem(k) === today()) return; localStorage.setItem(k, today()); } catch (e) { }
    ev('visita');
  }
  /** La ficha de un producto cuenta una vez por visita. */
  function viewed(id) {
    var k = 'catalogo-vistos-' + slug, seen = [];
    try { seen = JSON.parse(sessionStorage.getItem(k) || '[]'); } catch (e) { }
    if (seen.indexOf(id) >= 0) return;
    seen.push(id);
    try { sessionStorage.setItem(k, JSON.stringify(seen.slice(-300))); } catch (e) { }
    ev('vista', id);
  }

  // ---------- La ficha ----------
  function fromHash(first) {
    var m = /^#p\/(\d+)/.exec(location.hash);
    var id = m ? +m[1] : 0;
    var itemId = byId[id] ? id : optOf[id] || (svcById[id] ? id : 0);
    if (itemId) {
      // Abierta directo (un enlace compartido): el catálogo queda debajo, así atrás la cierra y no sale de la página.
      if (first) { history.replaceState({ cat: 1 }, '', location.pathname + location.search); history.pushState({ sheet: 1 }, '', '#p/' + id); ownStep = true; }
      show(itemId, id);
    } else closeSheetUi();
  }

  function show(itemId, selId) {
    if (svcById[itemId] && !byId[itemId]) renderSvcSheet(svcById[itemId]); else renderSheet(byId[itemId], selId);
    viewed(itemId);
  }

  function openSheet(id) {
    var itemId = byId[id] ? id : optOf[id] || (svcById[id] ? id : 0);
    if (!itemId) return;
    if (sheetOpen && ownStep) history.replaceState({ sheet: 1 }, '', '#p/' + id);
    else { history.pushState({ sheet: 1 }, '', '#p/' + id); ownStep = true; }
    show(itemId, id);
  }

  function closeSheet() {
    if (!sheetOpen) return;
    if (ownStep && history.state && history.state.sheet) history.back();
    else { history.replaceState({ cat: 1 }, '', location.pathname + location.search); closeSheetUi(); }
  }

  function closeSheetUi() {
    var o = document.getElementById('ov');
    if (o) o.remove();
    sheetOpen = false;
    document.body.style.overflow = '';
  }

  window.addEventListener('popstate', function () { if (data) fromHash(false); });
  document.addEventListener('keydown', function (e) { if (e.key === 'Escape' && sheetOpen) closeSheet(); });

  /** La hoja (abajo en el celular, al centro en la computadora) con la galería [gal] y el cuerpo [body]. */
  function sheet(label, gal, body) {
    var old = document.getElementById('ov');
    if (old) old.remove();
    sheetOpen = true;
    document.body.style.overflow = 'hidden';
    var sh = h('div', { class: 'sh', role: 'dialog', 'aria-modal': 'true', 'aria-label': label }, [
      h('button', { class: 'x', 'aria-label': 'Cerrar', text: '✕', onclick: closeSheet }), gal, body,
    ]);
    document.body.appendChild(h('div', { class: 'ov', id: 'ov' }, [h('div', { class: 'bg', onclick: closeSheet }), sh]));
    sh.scrollTop = 0;
  }

  /** "Te puede interesar": de la misma categoría (primero lo que hay), hasta 8, sin el mismo. */
  function related(it) {
    if (it.cat == null || !catNames[it.cat]) return null;
    var list = data.items.filter(function (o) { return o.cat === it.cat && o.id !== it.id; });
    list = list.filter(function (o) { return !o.out; }).concat(list.filter(function (o) { return o.out; })).slice(0, 8);
    if (!list.length) return null;
    return h('div', { class: 'rel' }, [h('h4', { text: 'Te puede interesar' }), h('div', { class: 'row' }, list.map(function (o) { return card(o, false); }))]);
  }

  function renderSheet(it, selId) {
    var d = data;
    var opts = it.opts || [];
    var sel = opts.filter(function (o) { return o.id === selId; })[0] || opts.filter(function (o) { return !o.out; })[0] || opts[0] || null;
    var photos = it.photos.length ? it.photos : [];
    var big = h('div', { class: 'big' }, photos.length ? photos.map(function (src) { return h('div', null, [h('img', { src: src, alt: it.name })]); })
      : [h('div', { class: tone(it.cat != null ? it.cat : it.id) }, [h('span', { class: 'bigic', text: it.ic || '🛍️', 'aria-hidden': 'true' })])]);
    var dots = null;
    if (photos.length > 1) {
      dots = h('div', { class: 'dots' }, photos.map(function (_, i) {
        return h('button', { 'aria-label': 'Foto ' + (i + 1), class: i === 0 ? 'on' : '', onclick: function () { big.scrollTo({ left: i * big.clientWidth, behavior: 'smooth' }); } });
      }));
      big.addEventListener('scroll', function () {
        var i = Math.round(big.scrollLeft / Math.max(1, big.clientWidth));
        Array.prototype.forEach.call(dots.children, function (b, k) { b.className = k === i ? 'on' : ''; });
      }, { passive: true });
    }
    var title = h('h3', { text: it.name });
    var priceBox = h('div', { class: 'prc' });
    var stock = h('div', { class: 'st' });
    var btns = h('div');
    function current() { return sel ? { id: sel.id, price: sel.price, old: sel.old, out: sel.out, name: it.name + ' · ' + sel.name } : { id: it.id, price: it.price, old: it.old, out: it.out, name: it.name }; }
    function paint() {
      var c = current();
      priceBox.textContent = '';
      if (d.prices) {
        priceBox.appendChild(h('b', { text: money(c.price) }));
        if (c.old > c.price) { priceBox.appendChild(h('s', { text: money(c.old) })); priceBox.appendChild(h('span', { class: 'off', text: '-' + pct(c.price, c.old) + '%' })); }
      } else priceBox.appendChild(h('span', { class: 'ask', text: 'Pregunta el precio' + (d.whatsapp ? ' por WhatsApp' : '') }));
      stock.className = 'st' + (c.out ? ' no' : '');
      stock.textContent = c.out ? 'Agotado por ahora' : '✓ Disponible en la tienda';
      btns.textContent = '';
      var url = link(c.id);
      // "Pedir este" abre este mismo producto en Vitrina Pedidos (si el negocio lo vende ahí; si no, su página).
      var order = d.delivery && d.shopUrl && !c.out;
      var row = h('div', { class: 'bt' });
      if (d.whatsapp) row.appendChild(h('a', { class: 'b1', target: '_blank', rel: 'noopener', onclick: function () { ev('whatsapp'); },
        href: waUrl('Hola, me interesa: ' + c.name + (d.prices ? ' (' + money(c.price) + ')' : '') + ' — ' + url), text: order ? '💬 WhatsApp' : '💬 Preguntar por WhatsApp' }));
      if (order) row.appendChild(h('a', { class: 'b2', href: d.shopUrl + '?p=' + c.id, onclick: function () { ev('pedir', c.id); }, text: '🛒 Pedir este' }));
      row.appendChild(h('button', { class: 'b3', 'aria-label': 'Compartir', title: 'Compartir', text: '↗', onclick: function () { share(c.name, url); } }));
      btns.appendChild(row);
      if (sel && photos.length > 1 && sel.photo) {
        var k = photos.indexOf(sel.photo);
        if (k >= 0) big.scrollTo({ left: k * big.clientWidth });
      }
    }
    var chips = opts.length ? h('div', { class: 'op', role: 'radiogroup', 'aria-label': 'Opciones' }, opts.map(function (o) {
      return h('button', { class: (o === sel ? 'on' : '') + (o.out ? ' out' : ''), role: 'radio', 'aria-checked': o === sel ? 'true' : 'false', text: o.name, onclick: function (e) {
        sel = o;
        Array.prototype.forEach.call(e.currentTarget.parentNode.children, function (b) { b.classList.remove('on'); b.setAttribute('aria-checked', 'false'); });
        e.currentTarget.classList.add('on'); e.currentTarget.setAttribute('aria-checked', 'true');
        history.replaceState({ sheet: 1 }, '', '#p/' + o.id);
        paint();
      } });
    })) : null;
    var body = h('div', { class: 'bd2' }, [title, priceBox, chips, stock, it.desc ? h('div', { class: 'ds', text: it.desc }) : null, btns, related(it)]);
    sheet(it.name, h('div', { class: 'gal' }, [big, dots]), body);
    paint();
  }

  /** La ficha de un servicio: su precio (o "Consultar"), lo que dice y WhatsApp; sin "Pedir" (se coordina con el negocio). */
  function renderSvcSheet(s) {
    var d = data;
    var gal = h('div', { class: 'gal' }, [h('div', { class: 'big' }, [s.photo ? h('div', null, [h('img', { src: s.photo, alt: s.name })])
      : h('div', { class: 'g2' }, [h('span', { class: 'bigic', text: s.ic, 'aria-hidden': 'true' })])])]);
    var price = s.kind === 'consultar' ? h('span', { class: 'ask', text: 'Consultar precio' + (d.whatsapp ? ' por WhatsApp' : '') })
      : h('b', null, [s.kind === 'desde' ? h('small', { class: 'from', text: 'Desde ' }) : null, money(s.price)]);
    var url = link(s.id);
    var row = h('div', { class: 'bt' });
    if (d.whatsapp) row.appendChild(h('a', { class: 'b1', target: '_blank', rel: 'noopener', onclick: function () { ev('whatsapp'); },
      href: waUrl('Hola, me interesa el servicio: ' + s.name + ' — ' + url), text: '💬 Preguntar por WhatsApp' }));
    row.appendChild(h('button', { class: 'b3', 'aria-label': 'Compartir', title: 'Compartir', text: '↗', onclick: function () { share(s.name, url); } }));
    var body = h('div', { class: 'bd2' }, [h('div', { class: 'kind', text: '🔧 Servicio' }), h('h3', { text: s.name }), h('div', { class: 'prc' }, [price]),
      s.desc ? h('div', { class: 'ds', text: s.desc }) : null, row]);
    sheet(s.name, gal, body);
  }

  function share(name, url) {
    if (navigator.share) { navigator.share({ title: name + ' · ' + data.name, text: name, url: url }).catch(function () { }); return; }
    var done = function () { toast('Enlace copiado'); };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(url).then(done, function () { prompt('Copia el enlace:', url); });
    else prompt('Copia el enlace:', url);
  }

  load();
})();
