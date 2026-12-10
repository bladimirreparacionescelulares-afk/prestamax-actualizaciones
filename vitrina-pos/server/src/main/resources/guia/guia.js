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

  var texts = secs.map(function (s) { return norm(s.textContent); });
  function run() {
    var q = norm((input.value || '').trim());
    var words = q.split(/\s+/).filter(function (w) { return w.length > 1; });
    unmark();
    if (!words.length) {
      body.classList.remove('buscando');
      secs.forEach(function (s) { s.hidden = false; });
      parts.forEach(function (p) { p.hidden = false; });
      none.hidden = true;
      return;
    }
    body.classList.add('buscando');
    var found = 0;
    secs.forEach(function (s, i) {
      var ok = words.every(function (w) { return texts[i].indexOf(w) >= 0; });
      s.hidden = !ok;
      // Se marcan las palabras de 3 letras o más (marcar "no" pintaría pedazos de otras palabras).
      if (ok) { found++; mark(s, words.filter(function (w) { return w.length > 2; })); }
    });
    parts.forEach(function (p) { p.hidden = !p.querySelector('.sec:not([hidden])'); });
    none.hidden = found > 0;
    window.scrollTo(0, 0);
  }
  if (input) {
    var t = null;
    input.addEventListener('input', function () { clearTimeout(t); t = setTimeout(run, 120); });
    input.addEventListener('keydown', function (e) { if (e.key === 'Escape') { input.value = ''; run(); } });
    // Al tocar un enlace mientras se busca, se vuelve a ver toda la guía.
    document.addEventListener('click', function (e) {
      var a = e.target.closest && e.target.closest('a[href^="#"]');
      if (a && body.classList.contains('buscando')) { input.value = ''; run(); }
    });
  }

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
      });
    }, { rootMargin: '-90px 0px -65% 0px' });
    secs.forEach(function (s) { io.observe(s); });
  }
})();
