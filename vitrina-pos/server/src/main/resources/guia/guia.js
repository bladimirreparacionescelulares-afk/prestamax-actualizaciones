// Guía de uso de Vitrina POS: buscador (en el navegador), guardar en PDF y la sección actual en el índice de la izquierda.
(function () {
  function norm(s) { return s.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase(); }
  var body = document.body;
  var secs = [].slice.call(document.querySelectorAll('.sec'));
  var parts = [].slice.call(document.querySelectorAll('.parte'));
  var none = document.getElementById('sin-resultados');
  var input = document.getElementById('buscar');

  // ---- Marcar las palabras encontradas (y quitarlas al borrar la búsqueda) ----
  function unmark() {
    [].slice.call(document.querySelectorAll('mark[data-g]')).forEach(function (m) {
      m.parentNode.replaceChild(document.createTextNode(m.textContent), m);
    });
    secs.forEach(function (s) { s.normalize(); });
  }
  function mark(root, words) {
    var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
    var nodes = [];
    while (walker.nextNode()) nodes.push(walker.currentNode);
    nodes.forEach(function (n) {
      var text = n.nodeValue, low = norm(text), hits = [];
      words.forEach(function (w) {
        var i = low.indexOf(w);
        while (i >= 0) { hits.push([i, i + w.length]); i = low.indexOf(w, i + w.length); }
      });
      if (!hits.length || low.length !== text.length) return;
      hits.sort(function (a, b) { return a[0] - b[0]; });
      var frag = document.createDocumentFragment(), at = 0;
      hits.forEach(function (h) {
        if (h[0] < at) return;
        frag.appendChild(document.createTextNode(text.slice(at, h[0])));
        var m = document.createElement('mark'); m.setAttribute('data-g', '1'); m.textContent = text.slice(h[0], h[1]);
        frag.appendChild(m); at = h[1];
      });
      frag.appendChild(document.createTextNode(text.slice(at)));
      n.parentNode.replaceChild(frag, n);
    });
  }

  // ---- Buscar: una lista con primero las secciones que TRATAN del tema (la palabra en el título) y después las que
  // solo lo MENCIONAN (ordenadas por cuántas veces sale). Al tocar una se vuelve a toda la guía y se va ahí, marcada.
  var res = document.getElementById('resultados');
  function esc(t) { return t.replace(/[&<>"]/g, function (ch) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[ch]; }); }
  var info = secs.map(function (s) {
    var h = s.querySelector('.band h2');
    var num = s.id, title = h ? h.textContent.replace(num, '').trim() : num;
    var body = s.querySelector('.cuerpo');
    var raw = (body ? body.textContent : '').replace(/\s+/g, ' ');
    var part = s.closest('.parte');
    var ptitle = part ? (part.querySelector('.abre h2') || {}).textContent || '' : '';
    return { s: s, num: num, title: title, nt: norm(title), raw: raw, nb: norm(raw), part: part, ptitle: ptitle, pn: num.split('.')[0] };
  });
  function count(hay, w) { var n = 0, i = hay.indexOf(w); while (i >= 0) { n++; i = hay.indexOf(w, i + w.length); } return n; }
  function hl(text, words) {
    var low = norm(text), out = '', at = 0, hits = [];
    if (low.length !== text.length) return esc(text);
    words.forEach(function (w) { var i = low.indexOf(w); while (i >= 0) { hits.push([i, i + w.length]); i = low.indexOf(w, i + w.length); } });
    hits.sort(function (a, b) { return a[0] - b[0]; });
    hits.forEach(function (h) { if (h[0] < at) return; out += esc(text.slice(at, h[0])) + '<mark>' + esc(text.slice(h[0], h[1])) + '</mark>'; at = h[1]; });
    return out + esc(text.slice(at));
  }
  function snippet(it, words) {
    var i = -1;
    words.some(function (w) { i = it.nb.indexOf(w); return i >= 0; });
    if (i < 0) return '';
    var a = Math.max(0, i - 45), b = Math.min(it.raw.length, i + 95);
    if (a > 0) { var sp = it.raw.indexOf(' ', a); if (sp > 0 && sp < i) a = sp + 1; }
    if (b < it.raw.length) { var sp2 = it.raw.lastIndexOf(' ', b); if (sp2 > i) b = sp2; }
    return (a > 0 ? '…' : '') + hl(it.raw.slice(a, b), words) + (b < it.raw.length ? '…' : '');
  }
  var lastWords = [], showAll = false;
  function item(it, words, kind, first) {
    var st = it.part ? it.part.getAttribute('style') : '';
    var x = kind === 'trata' ? snippet(it, words) : '';
    return '<a class="res ' + (kind === 'trata' ? 'trata' : 'menciona') + (first ? ' primero' : '') + '" href="#' + it.num + '" style="' + st + '" data-n="' + it.num + '">' +
      '<div class="t"><i>' + it.num + '</i>' + hl(it.title, words) + (first ? '<em>' + esc(it.pn + ' · ' + it.ptitle) + '</em>' : '') + '</div>' +
      (x ? '<div class="x">' + x + '</div>' : '') + '</a>';
  }
  var navParts = [].slice.call(document.querySelectorAll('.lp[data-p]'));
  function run() {
    var q = norm((input.value || '').trim());
    var words = q.split(/\s+/).filter(function (w) { return w.length > 1; });
    unmark();
    lastWords = words;
    if (!words.length) {
      body.classList.remove('buscando');
      if (res) { res.hidden = true; res.innerHTML = ''; }
      none.hidden = true;
      navSearch(null);
      return;
    }
    body.classList.add('buscando');
    var trata = [], menciona = [];
    info.forEach(function (it) {
      var all = it.nt + ' ' + it.nb;
      if (!words.every(function (w) { return all.indexOf(w) >= 0; })) return;
      it.score = words.reduce(function (n, w) { return n + count(it.nb, w); }, 0);
      if (words.every(function (w) { return it.nt.indexOf(w) >= 0; })) trata.push(it); else menciona.push(it);
    });
    menciona.sort(function (a, b) { return b.score - a.score; });
    var total = trata.length + menciona.length;
    none.hidden = total > 0;
    if (res) {
      var html = '';
      if (total) {
        html += '<p class="cuantos"><b>' + total + (total === 1 ? ' resultado' : ' resultados') + '</b> para "' + esc(input.value.trim()) + '"</p>';
        var list = trata.length ? trata : menciona.slice(0, 3);
        var rest = trata.length ? menciona : menciona.slice(3);
        html += '<h3>' + (trata.length ? 'Tratan de esto' : 'Donde más se menciona') + '</h3>';
        list.forEach(function (it, i) { html += item(it, words, 'trata', i === 0); });
        if (rest.length) {
          var shown = showAll ? rest : rest.slice(0, 6);
          html += '<h3 class="otros">' + (trata.length ? 'También se menciona en' : 'También en') + '</h3>';
          shown.forEach(function (it) { html += item(it, words, 'menciona', false); });
          if (rest.length > shown.length) html += '<button type="button" class="mas">Ver ' + (rest.length - shown.length) + ' más ›</button>';
        }
      }
      res.innerHTML = html;
      res.hidden = !total;
    }
    navSearch(trata.concat(menciona));
    window.scrollTo(0, 0);
  }
  // El índice de la izquierda mientras se busca: solo las partes con resultados, cuántos hay y sus secciones.
  function navSearch(found) {
    var byNum = {};
    (found || []).forEach(function (it) { byNum[it.num] = true; });
    navParts.forEach(function (lp) {
      var ct = lp.querySelector('.ct');
      var ls = [].slice.call(lp.querySelectorAll('.ls'));
      if (!found) {
        lp.hidden = false; if (ct) ct.hidden = true;
        ls.forEach(function (a) { a.hidden = false; });
        return;
      }
      var n = 0;
      ls.forEach(function (a) { var ok = !!byNum[a.getAttribute('href').slice(1)]; a.hidden = !ok; if (ok) n++; });
      lp.hidden = n === 0;
      if (ct) { ct.hidden = n === 0; ct.textContent = n; }
      lp.classList.toggle('abierta', n > 0);
    });
    if (!found) syncOpen();
  }
  // Ir a un resultado: se vuelve a ver toda la guía, con la palabra marcada en esa sección.
  function go(num) {
    var words = lastWords.filter(function (w) { return w.length > 2; });
    input.value = ''; showAll = false; run();
    var it = info.filter(function (x) { return x.num === num; })[0];
    if (!it) return;
    if (words.length) mark(it.s, words);
    jump(num);
  }
  // Ir a una sección sin animación, y otra vez cuando cargan las capturas de arriba (empujan la sección hacia abajo).
  function jump(id) {
    var el = document.getElementById(id);
    if (!el) return false;
    if (history.replaceState) history.replaceState(null, '', '#' + id); else location.hash = id;
    var to = function () { el.scrollIntoView({ behavior: 'instant', block: 'start' }); };
    to(); [150, 500, 1200, 2500].forEach(function (ms) { setTimeout(to, ms); });
    return true;
  }
  // Los enlaces de la guía (índice, "ver 3.1"…) y abrir /guia#2.1 llegan justo a la sección.
  document.addEventListener('click', function (e) {
    if (body.classList.contains('buscando') || e.defaultPrevented) return;
    var a = e.target.closest && e.target.closest('a[href^="#"]');
    if (!a) return;
    var id = decodeURIComponent(a.getAttribute('href').slice(1));
    if (id && document.getElementById(id) && jump(id)) e.preventDefault();
  });
  if (location.hash.length > 1) window.addEventListener('load', function () { jump(decodeURIComponent(location.hash.slice(1))); });
  if (input) {
    var t = null;
    input.addEventListener('input', function () { clearTimeout(t); showAll = false; t = setTimeout(run, 150); });
    input.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') { input.value = ''; run(); }
      if (e.key === 'Enter') {
        e.preventDefault(); clearTimeout(t); run();
        var first = res && res.querySelector('.res');
        if (first) go(first.getAttribute('data-n'));
      }
    });
    if (res) res.addEventListener('click', function (e) {
      if (e.target.closest('.mas')) { showAll = true; run(); return; }
      var a = e.target.closest('.res');
      if (a) { e.preventDefault(); go(a.getAttribute('data-n')); }
    });
    // Al tocar un enlace del índice mientras se busca: igual, a esa sección con la palabra marcada.
    document.addEventListener('click', function (e) {
      var a = e.target.closest && e.target.closest('a[href^="#"]');
      if (!a || !body.classList.contains('buscando') || (res && res.contains(a))) return;
      var id = a.getAttribute('href').slice(1);
      if (info.some(function (x) { return x.num === id; })) { e.preventDefault(); go(id); } else { input.value = ''; run(); }
    });
  }

  // ---- El índice de la izquierda por partes: se abre la parte que se está leyendo; las demás, con un toque ----
  body.classList.add('con-js');
  var openAll = false, current = null;
  function syncOpen() {
    navParts.forEach(function (lp) { lp.classList.toggle('abierta', openAll || lp.getAttribute('data-p') === current); upd(lp); });
  }
  function upd(lp) { var b = lp.querySelector('.lh'); if (b) b.setAttribute('aria-expanded', lp.classList.contains('abierta') ? 'true' : 'false'); }
  navParts.forEach(function (lp) {
    var b = lp.querySelector('.lh');
    if (b) b.addEventListener('click', function () { lp.classList.toggle('abierta'); upd(lp); });
  });
  var ab = document.getElementById('abrir-todas'), ce = document.getElementById('cerrar-todas');
  if (ab) ab.addEventListener('click', function () { openAll = true; syncOpen(); });
  if (ce) ce.addEventListener('click', function () { openAll = false; navParts.forEach(function (lp) { lp.classList.remove('abierta'); upd(lp); }); });
  syncOpen();

  // ---- Guardar en PDF (la impresión del navegador) ----
  var btn = document.getElementById('imprimir');
  if (btn) btn.addEventListener('click', function () { window.print(); });
  if (body.classList.contains('imprimir') && location.hash === '#pdf') {
    window.addEventListener('load', function () { setTimeout(function () { window.print(); }, 500); });
  }

  // ---- La sección que se está leyendo, marcada en el índice de la izquierda ----
  var links = {};
  [].slice.call(document.querySelectorAll('.ls')).forEach(function (a) { links[a.getAttribute('href').slice(1)] = a; });
  if ('IntersectionObserver' in window && Object.keys(links).length) {
    var on = null;
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (en) {
        if (!en.isIntersecting) return;
        var a = links[en.target.id];
        if (!a || a === on) return;
        if (on) on.classList.remove('on');
        on = a; a.classList.add('on');
        var p = en.target.id.split('.')[0];
        if (p !== current && !body.classList.contains('buscando')) { current = p; syncOpen(); }
        var box = document.querySelector('.lateral');
        if (box && a.offsetParent) { var r = a.getBoundingClientRect(), br = box.getBoundingClientRect(); if (r.top < br.top || r.bottom > br.bottom) box.scrollTop += r.top - br.top - 80; }
      });
    }, { rootMargin: '-90px 0px -65% 0px' });
    secs.forEach(function (s) { io.observe(s); });
  }
})();
