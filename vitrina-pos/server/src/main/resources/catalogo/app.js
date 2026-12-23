// Catálogo en línea (…/c/<enlace>): los productos del negocio, para ver y preguntar por WhatsApp. Sin cuenta y sin carrito.
// Todo el texto se pone con textContent (nunca HTML armado con lo que escribió el negocio).
// La ficha de cada producto tiene su dirección (#p/<id>): se comparte y abre directo. Atrás cierra la ficha (como en
// Vitrina Pedidos): abrirla suma un paso y, si se abrió directo desde un enlace, queda el catálogo debajo.
(function () {
  'use strict';
  var app = document.getElementById('app');
  var slug = (location.pathname.split('/')[2] || '').toLowerCase();
  var PAGE = 48;
  var data = null, catNames = {}, byId = {}, optOf = {};
  var view = { q: '', cat: null, ids: null, idsLabel: '', limit: PAGE };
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
  function initial(it) { var n = it.cat != null && catNames[it.cat] ? catNames[it.cat] : it.name; return (n || '?').trim().charAt(0).toUpperCase(); }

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
    var logo = d.logo ? h('img', { src: d.logo, alt: '' }) : h('span', { text: d.initials || '•' });
    var hero = h('header', { class: 'hero' + (d.cover ? ' cover' : '') }, [h('div', { class: 'wrap' }, [
      h('div', { class: 'top' }, [h('div', { class: 'lg' }, [logo]), h('div', null, [h('h1', { text: d.name }), d.tagline ? h('small', { text: d.tagline }) : null])]),
      chips.length ? h('div', { class: 'chips' }, chips) : null,
    ])]);
    if (d.cover) hero.style.backgroundImage = 'url("' + d.cover.replace(/["\\]/g, '') + '")';
    app.appendChild(hero);
    // Buscador (filtra mientras se escribe, sin acentos).
    var input = h('input', { type: 'search', placeholder: 'Buscar en el catálogo…', 'aria-label': 'Buscar en el catálogo', autocomplete: 'off', enterkeyhint: 'search' });
    var clr = h('button', { class: 'clr', 'aria-label': 'Borrar', text: '✕', hidden: true });
    input.addEventListener('input', function () { view.q = input.value; clr.hidden = !input.value; view.limit = PAGE; drawGrid(); });
    input.addEventListener('keydown', function (e) { if (e.key === 'Enter') input.blur(); });
    clr.addEventListener('click', function () { input.value = ''; view.q = ''; clr.hidden = true; view.limit = PAGE; drawGrid(); input.focus(); });
    app.appendChild(h('div', { class: 'search' }, [h('span', { class: 'ic', text: '🔎' }), input, clr]));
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
    // Catálogo: categorías (chips en el celular, lista a la izquierda en la computadora) y la cuadrícula.
    refs.count = h('button', { class: 'lnk', tabindex: '-1' });
    refs.sec = h('div', { class: 'sec', id: 'catalogo' }, [h('h2', { text: 'Catálogo' }), refs.count]);
    main.appendChild(refs.sec);
    refs.cats = h('div', { class: 'cats', role: 'tablist' });
    main.appendChild(refs.cats);
    refs.side = h('nav', { class: 'side', 'aria-label': 'Categorías' });
    refs.grid = h('div', { class: 'grid' });
    main.appendChild(h('div', { class: 'lay' }, [refs.side, h('div', null, [refs.grid, refs.more = h('div', { class: 'more' })])]));
    var foot = [d.prices ? d.taxNote + ' · ' : '', 'Catálogo hecho con ', h('a', { href: '/', target: '_blank', rel: 'noopener', text: 'Vitrina' })];
    main.appendChild(h('footer', { class: 'foot' }, foot));
    if (d.whatsapp) app.appendChild(h('a', { class: 'wa', href: waUrl('Hola, vi su catálogo y quiero preguntar por un producto.'), target: '_blank', rel: 'noopener' },
      [h('span', { class: 'sm-t', text: '💬 Pregúntanos' }), h('span', { class: 'lg-t', text: '💬 Pregúntanos por WhatsApp' })]));
    drawCats(); drawGrid();
    // Más productos al bajar (de 48 en 48): un catálogo de miles abre rápido.
    if ('IntersectionObserver' in window) {
      io = new IntersectionObserver(function (es) { if (es[0].isIntersecting) more(); }, { rootMargin: '600px' });
      io.observe(refs.more);
    } else view.limit = 100000;
  }

  function drawCats() {
    var d = data, total = d.items.length;
    refs.cats.textContent = ''; refs.side.textContent = '';
    function on(c) { return view.ids ? c === 'ids' : view.cat === c; }
    function pick(c) { view.cat = c; view.ids = null; view.limit = PAGE; drawCats(); drawGrid(); }
    if (view.ids) {
      refs.cats.appendChild(h('button', { class: 'cat on', text: view.idsLabel + '  ✕', onclick: function () { pick(null); } }));
      refs.side.appendChild(h('button', { class: 'on', onclick: function () { pick(null); } }, [h('span', { text: view.idsLabel }), h('small', { text: '✕' })]));
    }
    refs.cats.appendChild(h('button', { class: 'cat' + (on(null) ? ' on' : ''), text: 'Todo', onclick: function () { pick(null); } }));
    refs.side.appendChild(h('button', { class: on(null) ? 'on' : '', onclick: function () { pick(null); } }, [h('span', { text: 'Todo' }), h('small', { text: String(total) })]));
    d.categories.forEach(function (c) {
      refs.cats.appendChild(h('button', { class: 'cat' + (on(c.id) ? ' on' : ''), text: c.name, onclick: function () { pick(c.id); } }));
      refs.side.appendChild(h('button', { class: on(c.id) ? 'on' : '', onclick: function () { pick(c.id); } }, [h('span', { text: c.name }), h('small', { text: String(c.count) })]));
    });
  }

  /** De 48 en 48 mientras el final de la lista esté a la vista (en una pantalla grande puede hacer falta más de una vez). */
  function more() {
    if (view.limit >= filtered().length) return;
    view.limit += PAGE; drawGrid(true);
    requestAnimationFrame(function () { if (refs.more.getBoundingClientRect().top < innerHeight + 600) more(); });
  }

  function showIds(ids, label) {
    view.ids = ids; view.idsLabel = label || 'Ofertas'; view.cat = null; view.limit = PAGE;
    drawCats(); drawGrid();
    refs.sec.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  function filtered() {
    var q = norm(view.q), words = q ? q.split(/\s+/) : [];
    return data.items.filter(function (it) {
      if (view.ids && view.ids.indexOf(it.id) < 0) return false;
      if (!view.ids && view.cat != null && it.cat !== view.cat) return false;
      for (var i = 0; i < words.length; i++) if (it._k.indexOf(words[i]) < 0) return false;
      return true;
    });
  }

  function card(it) {
    var off = pct(it.price, it.old);
    var badge = it.out ? h('span', { class: 'bd ag', text: 'Agotado' }) : off ? h('span', { class: 'bd', text: '-' + off + '%' }) : it.tag ? h('span', { class: 'bd pr', text: it.tag }) : null;
    var img = it.photos.length ? h('img', { src: it.photos[0], alt: '', loading: 'lazy', decoding: 'async' }) : h('span', { class: 'ini', text: initial(it), 'aria-hidden': 'true' });
    var price = data.prices
      ? h('div', { class: 'p' }, [it.from ? h('small', { text: 'Desde' }) : null, money(it.price), it.old > it.price ? h('s', { text: money(it.old) }) : null])
      : h('div', { class: 'p ask', text: 'Pregunta el precio' });
    return h('button', { class: 'pc', onclick: function () { openSheet(it.id); } }, [
      h('div', { class: 'im ' + tone(it.cat != null ? it.cat : it.id) }, [badge, img]),
      h('div', { class: 't' }, [h('div', { class: 'n', text: it.name }), price]),
    ]);
  }

  function drawGrid(append) {
    var list = filtered();
    var n = list.length;
    refs.count.textContent = n === 1 ? '1 producto' : n.toLocaleString('es-DO') + ' productos';
    var from = append ? refs.grid.childElementCount : 0;
    if (!append) refs.grid.textContent = '';
    if (!n) {
      refs.grid.appendChild(h('div', { class: 'empty', text: view.q ? 'No encontramos “' + view.q.trim() + '”. Prueba con otra palabra o pregúntanos por WhatsApp.' : 'No hay productos aquí todavía.' }));
      return;
    }
    var frag = document.createDocumentFragment();
    list.slice(from, view.limit).forEach(function (it) { frag.appendChild(card(it)); });
    refs.grid.appendChild(frag);
  }

  // ---------- La ficha ----------
  function fromHash(first) {
    var m = /^#p\/(\d+)/.exec(location.hash);
    var id = m ? +m[1] : 0;
    var itemId = byId[id] ? id : optOf[id];
    if (itemId) {
      // Abierta directo (un enlace compartido): el catálogo queda debajo, así atrás la cierra y no sale de la página.
      if (first) { history.replaceState({ cat: 1 }, '', location.pathname + location.search); history.pushState({ sheet: 1 }, '', '#p/' + id); ownStep = true; }
      renderSheet(byId[itemId], id);
    } else closeSheetUi();
  }

  function openSheet(id) {
    var it = byId[id] || byId[optOf[id]];
    if (!it) return;
    if (sheetOpen && ownStep) history.replaceState({ sheet: 1 }, '', '#p/' + id);
    else { history.pushState({ sheet: 1 }, '', '#p/' + id); ownStep = true; }
    renderSheet(it, id);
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

  function renderSheet(it, selId) {
    var d = data;
    var opts = it.opts || [];
    var sel = opts.filter(function (o) { return o.id === selId; })[0] || opts.filter(function (o) { return !o.out; })[0] || opts[0] || null;
    var old = document.getElementById('ov');
    if (old) old.remove();
    sheetOpen = true;
    document.body.style.overflow = 'hidden';
    var photos = it.photos.length ? it.photos : [];
    var big = h('div', { class: 'big' }, photos.length ? photos.map(function (src) { return h('div', null, [h('img', { src: src, alt: it.name })]); })
      : [h('div', { class: tone(it.cat != null ? it.cat : it.id) }, [h('span', { class: 'ini', text: initial(it), 'aria-hidden': 'true' })])]);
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
      var row = h('div', { class: 'bt' });
      var url = link(c.id);
      if (d.whatsapp) row.appendChild(h('a', { class: 'b1', target: '_blank', rel: 'noopener',
        href: waUrl('Hola, me interesa: ' + c.name + (d.prices ? ' (' + money(c.price) + ')' : '') + ' — ' + url), text: '💬 Preguntar por WhatsApp' }));
      row.appendChild(h('button', { class: 'b3', 'aria-label': 'Compartir', title: 'Compartir', text: '↗', onclick: function () { share(c.name, url); } }));
      btns.appendChild(row);
      if (d.delivery && d.shopUrl && !c.out) btns.appendChild(h('div', { class: 'bt', style: 'margin-top:10px' }, [
        h('a', { class: 'b2', href: d.shopUrl + '?q=' + encodeURIComponent(it.name.slice(0, 60)), text: '🛒 Pedir a domicilio' })]));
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
    var body = h('div', { class: 'bd2' }, [title, priceBox, chips, stock, it.desc ? h('div', { class: 'ds', text: it.desc }) : null, btns]);
    var ov = h('div', { class: 'ov', id: 'ov' }, [
      h('div', { class: 'bg', onclick: closeSheet }),
      h('div', { class: 'sh', role: 'dialog', 'aria-modal': 'true', 'aria-label': it.name }, [
        h('button', { class: 'x', 'aria-label': 'Cerrar', text: '✕', onclick: closeSheet }),
        h('div', { class: 'gal' }, [big, dots]), body,
      ]),
    ]);
    document.body.appendChild(ov);
    paint();
  }

  function share(name, url) {
    if (navigator.share) { navigator.share({ title: name + ' · ' + data.name, text: name, url: url }).catch(function () { }); return; }
    var done = function () { toast('Enlace copiado'); };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(url).then(done, function () { prompt('Copia el enlace:', url); });
    else prompt('Copia el enlace:', url);
  }

  load();
})();
