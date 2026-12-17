/* Pantalla para los clientes (farmacia y todos los negocios que venden productos). Sin nada de afuera: la página pide
   sus datos a /v1/tv/… con su clave. La farmacia usa sus tarjetas de siempre; los demás, las de su tipo (datos.cards).
   Se dibuja a 1920 x 1080 y se agranda o achica para llenar la TV (720p, 1080p o 4K). */
(function () {
  "use strict";
  var GUARDADO = "vitrina-tv";
  var CACHE = "vitrina-tv-medios-1";
  var W = 1920, H = 1080;

  function $(id) { return document.getElementById(id); }
  function el(tag, cls, kids) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    (kids || []).forEach(function (k) { if (k == null || k === "") return; e.appendChild(typeof k === "string" ? document.createTextNode(k) : k); });
    return e;
  }
  function leer(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
  function guardar(k, v) { try { if (v == null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch (e) {} }

  // ================= Escribir el código =================
  function entrar(mensaje) {
    $("pantalla").hidden = true; $("aviso").hidden = true; $("entrar").hidden = false;
    var input = $("codigo"), btn = $("abrir"), err = $("error");
    err.textContent = mensaje || "";
    input.value = "";
    setTimeout(function () { try { input.focus(); } catch (e) {} }, 50);
    var enviando = false;
    function enviar() {
      var c = input.value.replace(/\D/g, "");
      if (c.length !== 4 || enviando) { if (c.length !== 4) err.textContent = "El código tiene 4 números."; return; }
      enviando = true; btn.disabled = true; err.textContent = "";
      fetch("/v1/tv/abrir", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ code: c }) })
        .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
        .then(function (x) {
          if (!x.ok) throw new Error(x.j && x.j.error || "No se pudo abrir");
          guardar(GUARDADO, x.j.token);
          location.replace("/tv/ver#" + x.j.token);
        })
        .catch(function (e) { err.textContent = e.message === "Failed to fetch" ? "Sin internet. Revisa la conexión de la TV." : e.message; input.value = ""; input.focus(); })
        .then(function () { enviando = false; btn.disabled = false; });
    }
    input.oninput = function () { input.value = input.value.replace(/\D/g, "").slice(0, 4); if (input.value.length === 4) enviar(); };
    $("forma").onsubmit = function (ev) { ev.preventDefault(); enviar(); };
  }

  function aviso(titulo, texto) {
    $("avisoTitulo").textContent = titulo; $("avisoTexto").textContent = texto; $("aviso").hidden = false;
  }

  // ================= La pantalla =================
  var token = "", negocio = "", clave = "", area = "";
  var datos = null, version = "", desfase = 0, vivo = { cart: null, turn: 0, turnAt: 0 };
  var stage, raiz, partes = {};
  /** Los negocios que no son farmacia: sus tarjetas vienen armadas en datos.cards. */
  var gen = false;

  // Áreas del negocio: la TV de un área lleva ".a2" al final de la dirección y muestra solo lo de esa área.
  function api(ruta) { return "/v1/tv/" + negocio + "/" + ruta + "?k=" + encodeURIComponent(clave) + (area ? "&area=" + area : ""); }

  function ajustar() {
    var k = Math.min(innerWidth / W, innerHeight / H);
    stage.style.transform = "translate(" + Math.round((innerWidth - W * k) / 2) + "px," + Math.round((innerHeight - H * k) / 2) + "px) scale(" + k + ")";
  }

  // ---------- Hora de República Dominicana (UTC-4 todo el año), con la hora del servidor ----------
  var DIAS = ["domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado"];
  var MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
  function ahora() { return new Date(Date.now() + desfase - 4 * 3600000); }
  function hora(d) { var h = d.getUTCHours(), m = d.getUTCMinutes(); return { n: ((h % 12) || 12) + ":" + (m < 10 ? "0" : "") + m, ap: h < 12 ? "a. m." : "p. m." }; }
  function mayus(s) { return s.charAt(0).toUpperCase() + s.slice(1); }
  function fechaLarga(d) { return mayus(DIAS[d.getUTCDay()]) + " " + d.getUTCDate() + " de " + MESES[d.getUTCMonth()]; }
  var relojes = [];
  function tic() {
    var d = ahora(), t = hora(d);
    relojes.forEach(function (r) { r(d, t); });
  }
  /** La hora: "4:47" y, si [conAp], "p. m." más pequeño al lado. */
  function reloj(cls, conAp) {
    var r = el("div", cls);
    relojes.push(function (d, t) { r.textContent = t.n; if (conAp) { r.appendChild(document.createTextNode(" ")); r.appendChild(el("small", "", [t.ap])); } });
    return r;
  }

  function dinero(c) {
    var neg = c < 0, v = Math.abs(Math.round(c)), e = Math.floor(v / 100), f = v % 100;
    var s = String(e).replace(/\B(?=(\d{3})+(?!\d))/g, ",") + "." + (f < 10 ? "0" : "") + f;
    return (neg ? "-" : "") + s;
  }
  function cant(q) { return Math.round(q * 1000) / 1000; }

  // ---------- Dibujitos y colores de los productos sin foto ----------
  function plano(s) { return (s || "").toLowerCase().replace(/[áàä]/g, "a").replace(/[éèë]/g, "e").replace(/[íìï]/g, "i").replace(/[óòö]/g, "o").replace(/[úùü]/g, "u").replace(/ñ/g, "n"); }
  var ICONOS = [
    [["mica", "protector", "cristal", "templado", "privacy", "hidrogel"], "🛡️"],
    [["cargador", "cable", "enchufe", "adaptador", "usb"], "🔌"],
    [["audifono", "auricular", "bocina", "airpod", "headphone", "parlante"], "🎧"],
    [["bateria", "powerbank", "power", "pila"], "🔋"],
    [["solar", "bloqueador", "crema", "locion", "shampoo", "champu", "jabon", "desodorante"], "🧴"],
    [["sim", "chip"], "💳"],
    [["reparacion", "servicio", "cambio", "software", "desbloqueo", "liberacion", "diagnostico", "taller", "arreglo"], "🛠️"],
    [["celular", "telefono", "iphone", "samsung", "galaxy", "xiaomi", "redmi", "motorola", "tablet"], "📱"],
    [["cover", "forro", "estuche", "case"], "📦"],
    [["reloj", "smartwatch"], "⌚"],
    [["masaje", "spa", "facial", "relajante"], "💆"],
    [["lavado", "lavada", "carro", "vehiculo", "jeepeta", "motor"], "🚗"],
    [["medic", "pastill", "tableta", "capsul", "jarabe", "vitamin", "farmac", "acetaminofen", "ibuprofen", "amoxicil", "losartan", "suero", "antibiot", "analgesic", "gotas"], "💊"],
    [["bebida", "refresco", "jugo"], "🥤"],
    [["carne", "embutido", "carnice"], "🍖"],
    [["lacteo"], "🥛"],
    [["limpieza", "higiene", "cuidado"], "🧴"],
    [["fruta", "vegetal", "verdura"], "🍌"],
    [["colmado", "comida", "alimento", "abarrote", "vivere", "despensa", "provision", "super"], "🛒"],
    [["ferreter", "herramient", "construc", "plomer", "electric"], "🔧"],
    [["ropa", "moda", "vestir"], "👕"],
    [["accesorio"], "🔌"],
  ];
  function icono(texto) {
    var ws = plano(texto).split(/[^a-z0-9]+/).filter(Boolean);
    for (var i = 0; i < ws.length; i++) for (var j = 0; j < ICONOS.length; j++) for (var k = 0; k < ICONOS[j][0].length; k++) if (ws[i].indexOf(ICONOS[j][0][k]) === 0) return ICONOS[j][1];
    return "";
  }
  function iconoProd(o) { return icono(o.name) || o.emoji || icono(o.cat) || (gen ? "🏷️" : "💊"); }
  var COLORES = ["#2563c9", "#7a4fd1", "#0e7c66", "#c0393b", "#d9682b", "#0b7f95", "#b7791f", "#c0336b", "#3949ab", "#556677"];
  function colorDe(k) { var h = 0, s = plano(k); for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0; return COLORES[h % COLORES.length]; }
  /** El cuadrito del producto: su foto o, si no tiene, un dibujito sobre el color de su categoría. */
  function cuadrito(o, cls, color) {
    var c = color || colorDe(o.cat || o.name);
    var t = el("div", cls, [iconoProd(o)]);
    t.style.background = cls === "ic" ? c + "55" : c;
    if (o.photo) {
      var im = el("img"); im.alt = "";
      im.onload = function () { t.textContent = ""; t.classList.add("foto"); t.style.background = "#fff"; t.appendChild(im); };
      im.src = o.photo;
    }
    return t;
  }

  // ---------- Piezas ----------
  function logo(cls) {
    var l = el("div", "logo" + (cls ? " " + cls : ""));
    function letras() { l.textContent = datos.initials || "F"; l.classList.add("letras"); }
    if (datos.logo) { var i = el("img"); i.alt = ""; i.src = datos.logo; i.onerror = letras; l.appendChild(i); } else letras();
    return l;
  }
  /** "● Abierto · cierra 6:00 p. m." o "● Cerrado · abre …" (del horario del negocio). */
  function pildora() {
    if (!datos.openText) return null;
    return el("span", "pill " + (datos.open ? "abierto" : "cerrado"), [el("i"), datos.openText]);
  }
  function tarjeta(color, titulo, kids, extra) {
    return el("div", "card " + color + (extra ? " " + extra : ""), [titulo ? el("h4", "", [titulo]) : null].concat(kids));
  }
  function fila(a, b, cls) { return el("div", "fila", [el("span", "", [a]), el("b", cls || "", [b])]); }
  /** Las filas de una tarjeta van en una lista: si no caben todas, se turnan (ver paginar). */
  function lista(kids) { return el("div", "lista", kids); }

  /** [modo]: "largo" (Lunes a sábado · 9:00 a. m. – 6:00 p. m.), "corto" (Lun – Sáb · 9 a. m. – 6 p. m.). Los días que no abre, "Cerrado". */
  function horario(modo) {
    if (!datos.hours.length) return null;
    function sinCeros(v) { return v.replace(/:00/g, ""); }
    var kids = datos.hours.map(function (h) { return modo === "corto" ? fila(h.short || h.label, sinCeros(h.value)) : fila(h.label, h.value); });
    (datos.hoursOff || []).forEach(function (h) { kids.push(fila(modo === "corto" ? h.short || h.label : h.label, "Cerrado", "rojo")); });
    return tarjeta("ch", "Horario", [lista(kids)], "k-HOURS");
  }
  /** El horario en una franja ("Horario: Lun – Sáb · 9 a. m. – 6 p. m."), debajo de las ofertas. */
  function horarioLinea() {
    if (!datos.hours.length) return null;
    return el("div", "hlinea", datos.hours.map(function (h, i) {
      return el("div", "", [i === 0 ? "Horario: " : "", (h.short || h.label) + " · " + h.value.replace(/:00/g, "")]);
    }));
  }
  function seguros(titulo) {
    if (!datos.insurers.length) return null;
    return tarjeta("cs", titulo, [el("div", "chips", datos.insurers.map(function (n) { return el("span", "", [n]); }))]);
  }
  function servicios() {
    if (!datos.services.length) return null;
    return tarjeta("cv", "Servicios", [lista(datos.services.map(function (s) { return fila(s.label, s.value, s.strong ? "ok" : ""); }))]);
  }
  /** La línea de abajo del producto: el precio de antes tachado, o la categoría y la unidad. */
  function detalle(o) {
    if (o.was) return el("small", "", ["Antes ", el("s", "", [o.was])]);
    // "la unidad" es lo normal: no hace falta decirlo.
    var t = [o.cat, o.note === "la unidad" ? "" : o.note].filter(Boolean).join(" · ");
    return t ? el("small", "", [t]) : null;
  }
  function filaProd(o) {
    return el("div", "o", [cuadrito(o, "th"), el("div", "n", [el("b", "", [o.name]), detalle(o)]),
      el("div", "p" + (o.price.length > 9 ? " largo" : ""), [o.price])]);
  }
  /** Las ofertas (o los destacados): el cuadrito, el nombre, la línea de abajo y el precio. */
  function ofertasLista(prods, titulo, color) {
    prods = prods || datos.offers;
    if (!prods.length) return null;
    return tarjeta(color || "co", titulo || "Ofertas de la semana", [lista(prods.map(filaProd))], "prods");
  }
  function farmaceutico() {
    if (!datos.pharmacist) return null;
    return tarjeta("cf", "Farmacéutico de turno", [el("div", "persona", [datos.pharmacist]), el("div", "muted", ["Consúltele sus dudas"])]);
  }
  /** Por si no hay nada más que poner: cómo encontrarnos y las gracias. */
  function contacto() {
    var kids = [];
    if (datos.address) kids.push(el("div", "persona", [datos.address]));
    if (datos.phone) kids.push(el("div", "muted", ["Teléfono " + datos.phone]));
    kids.push(el("div", "gracias2", ["¡Gracias por preferirnos!"]));
    return tarjeta("cf", "Estamos para servirle", kids, "contacto");
  }
  function esTel(t) { return /^[\d\s()+.\-]{7,}$/.test(t || ""); }
  /** Tarjeta con QR: el código, el título en color y debajo sus líneas (el teléfono, en grande). */
  function tarjetaQr(color, src, titulo, lineas, extra) {
    var q = el("div", "qr"), i = el("img"); i.alt = "Código QR"; i.src = src; q.appendChild(i);
    var txt = el("div", "", [el("b", "", [titulo])].concat(lineas.filter(Boolean).map(function (l) { return el(esTel(l) ? "em" : "small", "", [l]); })));
    return tarjeta(color, null, [el("div", "qb", [q, txt])], "qrc" + (extra ? " " + extra : ""));
  }
  function domicilio(titulo) {
    if (!datos.qr) return null;
    return tarjetaQr("cd", datos.qr, titulo, ["Escanea y pide por WhatsApp", datos.whatsapp]);
  }
  /** La tarjeta de la compra y la del turno se rellenan cada pocos segundos (ver pintarVivo). */
  function cajaCompra(extra) { var c = tarjeta("cf", "Su compra", [], "compra" + (extra ? " " + extra : "")); c.hidden = true; partes.compras.push(c); return c; }
  /**
   * "Ahora atendemos · Turno 23": fija, siempre en el mismo lugar de cada plantilla (no se mueve al llamar el siguiente).
   * Con el estilo del negocio: farmacia (cruz verde), masajes (lavanda), lavadero (azul, carro). [extra] "mini": en la esquina.
   */
  var ICONO_TURNO = { FARMACIA: "✚", SPA: "✿", CARWASH: "🚗" };
  function cajaTurno(extra) {
    var st = datos.turnStyle || "";
    var num = el("b", "num", [vivo.turn > 0 ? String(vivo.turn) : "—"]);
    var c = el("div", "card turnoc fija t-" + (st ? st.toLowerCase() : "base") + (extra ? " " + extra : ""), [
      el("div", "tic", [ICONO_TURNO[st] || "🔔"]),
      el("div", "ttx", [el("h4", "", ["Ahora atendemos"]), el("div", "turno", [el("span", "", ["Turno"]), num])])]);
    c._num = num;
    partes.turnos.push(c);
    return c;
  }
  /** Un timbre corto al llamar un turno (solo si la pantalla tiene el sonido encendido). */
  function timbre() {
    if (!datos.sound) return;
    try {
      var A = window.AudioContext || window.webkitAudioContext; if (!A) return;
      var ctx = timbre.ctx || (timbre.ctx = new A());
      [880, 660].forEach(function (f, i) {
        var o = ctx.createOscillator(), g = ctx.createGain(), t = ctx.currentTime + i * 0.2;
        o.frequency.value = f; o.connect(g); g.connect(ctx.destination);
        g.gain.setValueAtTime(0.0001, t); g.gain.exponentialRampToValueAtTime(0.22, t + 0.02); g.gain.exponentialRampToValueAtTime(0.0001, t + 0.4);
        o.start(t); o.stop(t + 0.45);
      });
    } catch (e) {}
  }

  // ---------- Las tarjetas entran en filas: cada cambio con una animación distinta (solo lo que cambia) ----------
  var VARIANTES = ["v-sube", "v-derecha", "v-escala", "v-flip"], vez = 0;
  /** [els] en orden; [paso]: ms entre uno y otro; [retraso](el, i): el retraso de cada uno (por defecto i × paso). */
  function animar(els, paso, retraso) {
    els = els.filter(function (e) { return e && !e.hidden && e.style.display !== "none"; });
    if (!els.length) return;
    var v = VARIANTES[vez++ % VARIANTES.length];
    els.forEach(function (e, i) {
      VARIANTES.forEach(function (c) { e.classList.remove(c); });
      e.classList.remove("aparece");
      void e.offsetWidth;
      e.style.animationDelay = (retraso ? retraso(e, i) : i * (paso || 75)) + "ms";
      e.classList.add(v);
    });
  }
  function visibles(l) { return l.filter(function (p) { return !p.hidden && p.style.display !== "none"; }); }

  /** El letrero de abajo: la etiqueta fija ("OFERTAS") y los mensajes que corren. */
  function letrero(etiqueta) {
    if (!datos.ticker.length) return null;
    var pista = el("div", "pista");
    partes.letrero = pista;
    return el("div", "letrero", [el("b", "etq", [etiqueta || (gen ? "OFERTAS" : "AVISOS")]), el("div", "via", [pista])]);
  }
  /** Los mensajes se repiten hasta llenar dos veces el ancho: así corren sin huecos. */
  function correrLetrero() {
    var p = partes.letrero; if (!p) return;
    function vuelta() { datos.ticker.forEach(function (t) { p.appendChild(el("span", "", [t])); }); }
    p.textContent = "";
    vuelta();
    var una = p.scrollWidth || 1, cabe = p.parentNode.clientWidth || W;
    var veces = Math.max(1, Math.ceil(cabe / una));
    for (var i = 1; i < veces * 2; i++) vuelta();
    p.style.animation = "corre " + Math.max(14, (una * veces) / 100) + "s linear infinite";
  }
  function sobra(card) { return card.scrollHeight > card.clientHeight + 1; }
  /** Los seguros que no caben en su tarjeta se resumen en "+N". */
  function recortarChips() {
    if (!raiz) return;
    raiz.querySelectorAll(".chips").forEach(function (chips) {
      var card = chips.closest(".card"); if (!card) return;
      var mas = chips.querySelector(".mas"); if (mas) mas.remove();
      var todos = Array.prototype.slice.call(chips.children);
      todos.forEach(function (c) { c.style.display = ""; });
      var ocultos = 0;
      while (sobra(card) && ocultos < todos.length - 1) {
        todos[todos.length - 1 - ocultos].style.display = "none"; ocultos++;
        mas = chips.querySelector(".mas") || chips.appendChild(el("span", "mas"));
        mas.textContent = "+" + ocultos;
      }
    });
  }
  /**
   * Las filas que no caben en su tarjeta (horario, servicios, ofertas) se turnan: se ven las que caben y a los 15
   * segundos las siguientes. [avanzar]: pasar a las siguientes.
   */
  function paginar(card, avanzar) {
    var l = card.querySelector(".lista"); if (!l) return;
    var filas = Array.prototype.slice.call(l.children); if (!filas.length) return;
    var p = card._pag || (card._pag = { desde: 0, hasta: filas.length, sobra: false });
    var paso = avanzar && p.sobra;
    if (paso) p.desde = p.hasta >= filas.length ? 0 : p.hasta;
    if (p.desde >= filas.length) p.desde = 0;
    filas.forEach(function (f, i) { f.style.display = i < p.desde ? "none" : ""; });
    var n = filas.length;
    // Lleno: la tarjeta se pasa de su alto o la lista se sale de su lugar (cuando la lista se estira para llenar).
    function lleno() { return sobra(card) || l.scrollHeight > l.clientHeight + 1; }
    for (var i = filas.length - 1; i > p.desde && lleno(); i--) { filas[i].style.display = "none"; n = i; }
    p.hasta = n;
    p.sobra = p.desde > 0 || n < filas.length;
    if (paso) animar(visibles(filas), 70);
  }
  function paginarTodo(avanzar) {
    if (!raiz) return;
    raiz.querySelectorAll(".card").forEach(function (c) { if (!c.classList.contains("compra") && !c.hidden && c.style.display !== "none") paginar(c, avanzar); });
  }
  /** "Su compra" en un lugar de alto fijo: si no caben todos los productos se ven los últimos y "+ N productos más". */
  function soltarCompra(caja) {
    caja.querySelectorAll(".lista > *").forEach(function (f) { f.style.display = ""; });
    caja.querySelectorAll(".nota,.ahorro").forEach(function (n) { n.style.display = ""; });
    var mas = caja.querySelector(".mas");
    if (mas) { var antes = +(caja.dataset.antes || 0); mas.hidden = antes <= 0; mas.textContent = "+ " + antes + " productos más"; }
  }
  function ajustarCompra(caja) {
    if (caja.hidden) return;
    soltarCompra(caja);
    var l = caja.querySelector(".lista"), mas = caja.querySelector(".mas");
    if (l && mas) {
      var filas = l.children, antes = +(caja.dataset.antes || 0), ocultas = 0;
      while (sobra(caja) && ocultas < filas.length - 1) {
        filas[ocultas].style.display = "none"; ocultas++;
        mas.hidden = false; mas.textContent = "+ " + (antes + ocultas) + " productos más";
      }
    }
    [".nota", ".ahorro"].forEach(function (k) { var n = caja.querySelector(k); if (n && sobra(caja)) n.style.display = "none"; });
  }
  /** Plantilla 1: si "Su compra" (o las ofertas) no tienen lugar, se esconden por un rato las tarjetas largas de la columna. */
  function ceder() {
    var c = partes.ceder; if (!c) return;
    c.cards.forEach(function (k) { k.hidden = false; });
    var vis = c.hueco.filter(function (k) { return !k.hidden; })[0]; if (!vis) return;
    var esCompra = vis.classList.contains("compra");
    if (esCompra) soltarCompra(vis);
    function falta() { return esCompra ? sobra(vis) : vis.clientHeight < 250; }
    for (var i = c.cards.length - 1; i >= 0 && falta(); i--) c.cards[i].hidden = true;
  }

  // ---------- Columnas: lo que no cabe se turna cada 15 segundos ----------
  function columna(cls, piezas) {
    var c = el("div", cls);
    var l = piezas.filter(Boolean);
    l.forEach(function (p) { c.appendChild(p); });
    partes.columnas.push({ el: c, lista: l, giro: 0 });
    return c;
  }
  function acomodar(col) {
    var fijas = col.lista.filter(function (p) { return p.classList.contains("compra") || p.classList.contains("fija"); });
    var otras = col.lista.filter(function (p) { return fijas.indexOf(p) < 0; });
    var g = otras.length ? col.giro % otras.length : 0;
    var orden = fijas.concat(otras.slice(g), otras.slice(0, g));
    orden.forEach(function (p) { col.el.appendChild(p); p.style.display = ""; });
    var alto = col.el.clientHeight, hay = false;
    orden.forEach(function (p) {
      if (p.hidden || fijas.indexOf(p) >= 0) return;
      var arriba = p.offsetTop - (p.offsetParent === col.el ? 0 : col.el.offsetTop);
      if (hay || arriba + p.offsetHeight > alto + 1) { p.style.display = "none"; hay = true; }
    });
    col.sobra = hay;
  }
  function acomodarTodo() {
    partes.columnas.forEach(acomodar);
    acomodarFranja();
    ceder();
    recortarChips();
    paginarTodo(false);
    partes.compras.forEach(ajustarCompra);
  }
  function girar() {
    partes.columnas.forEach(function (c) {
      if (!c.sobra) return;
      var antes = visibles(c.lista);
      c.giro++; acomodar(c);
      animar(visibles(c.lista).filter(function (p) { return antes.indexOf(p) < 0; }), 85);
    });
    if (partes.franja && partes.franja.base.length > (partes.franja.max || 4)) { partes.franja.giro++; acomodarFranja(true); recortarChips(); }
    paginarTodo(true);
    if (partes.precios && partes.precios.paginas > 1) { partes.precios.pagina++; pintarPrecios(true); }
  }
  // Abajo van hasta 3 (plantilla 1) o 4 (plantilla 3) tarjetas; si hay más, se turnan.
  function nuevas(l) { animar(l, 85); }
  function acomodarFranja(animar) {
    var f = partes.franja; if (!f) return;
    var todas = f.base.filter(function (p) { return !p.hidden; });
    var max = f.max || 4;
    var g = todas.length > max ? f.giro % todas.length : 0;
    var ver = todas.length > max ? todas.slice(g).concat(todas.slice(0, g)).slice(0, max) : todas;
    var antes = visibles(todas);
    todas.forEach(function (p) { p.style.display = "none"; });
    // Se mantiene el orden original para que no salten de lugar. Entran solo las que cambiaron.
    todas.forEach(function (p) { if (ver.indexOf(p) >= 0) { p.style.display = ""; f.el.appendChild(p); } });
    if (animar) window.setTimeout(function () { nuevas(ver.filter(function (p) { return antes.indexOf(p) < 0; })); }, 0);
  }
  /** El lugar de las ofertas: mientras se cobra lo toma "Su compra" y al terminar vuelven solas. */
  function hueco(normal, nota) {
    var compra = datos.cart ? cajaCompra("hueco") : null;
    if (compra && nota) compra.dataset.nota = "1";
    if (normal) normal.classList.add("hueco");
    partes.huecos.push({ normal: normal, compra: compra });
    return [normal, compra].filter(Boolean);
  }

  // ================= Las tarjetas de cada tipo (negocios que no son farmacia) =================
  // Cada tipo de tarjeta tiene su color fijo (c.css). Las de productos (ofertas, destacados) van en el lugar grande
  // (que toma "Su compra" mientras se cobra); las de listas largas, en la columna; las cortas, abajo.
  var LARGAS = { SERVICES: 1, REPAIRS: 1, HOURS: 1 };
  var PRODUCTOS = { OFFERS: 1, HIGHLIGHTS: 1 };

  function prodsDe(c) { return c.type === "OFFERS" ? datos.offers : c.products; }
  /** Producto estrella como tarjeta (cuando hay videos). */
  function estrella(c) {
    var o = c.products[0]; if (!o) return null;
    return tarjeta(c.css, c.title, [el("div", "estrella1", [cuadrito(o, "th"), el("div", "txt", [el("b", "", [o.name]), el("em", "", [o.price]), c.note ? el("small", "muted", [c.note]) : null])])]);
  }
  /** Producto estrella en grande, en el cuadro del video (cuando no hay videos ni fotos). */
  function estrellaGrande(c) {
    var o = c.products[0] || { name: datos.name, price: "" };
    var foto = null;
    if (o.photo) { foto = el("div", "efoto"); var im = el("img"); im.alt = ""; im.src = o.photo; foto.appendChild(im); }
    else foto = el("div", "efoto emoji", [iconoProd(o)]);
    return el("div", "bienvenida estrella", [el("div", "etxt", [el("small", "", ["Producto estrella"]), el("b", "", [o.name]),
      el("span", "", [[o.price, c.note].filter(Boolean).join(" · ")])]), foto]);
  }
  function tarjetaGen(c, modo) {
    var t;
    switch (c.type) {
      case "OFFERS": case "HIGHLIGHTS": t = ofertasLista(prodsDe(c), c.title, c.css); break;
      case "STAR": t = estrella(c); break;
      case "HOURS": t = horario(modo === "t3" ? "corto" : "largo"); break;
      case "DELIVERY": case "QUOTE": case "REPAIR_STATUS":
        t = tarjetaQr(c.css, c.qr, c.head, c.type === "REPAIR_STATUS" ? [modo === "t2" ? "Escanea el código de tu ticket de reparación" : "Escanea el código de tu ticket"] : c.lines); break;
      case "PAY":
        t = tarjeta(c.css, c.title, [el("div", "pagos", c.chips.map(function (x, i) { return el("span", "pago p" + (i % 3), [x]); })), c.note ? el("div", "muted nota2", [c.note]) : null]); break;
      case "RECHARGE": t = tarjeta(c.css, c.title, [lista(c.lines.map(function (l) { return el("div", "fila", [el("span", "", [l])]); }))]); break;
      case "SERVICES": case "REPAIRS": t = tarjeta(c.css, c.title, [lista(c.rows.map(function (r) { return fila(r.label, r.value, r.strong ? "ok" : ""); }))]); break;
      case "BRANDS": t = tarjeta(c.css, c.title, [el("div", "chips", c.chips.map(function (n) { return el("span", "", [n]); }))]); break;
      case "CREDIT": case "WARRANTY": t = tarjeta(c.css, c.title, [el("div", "texto", [c.text]), c.note ? el("div", "muted nota2", [c.note]) : null]); break;
    }
    if (t) t.classList.add("k-" + c.type);
    return t || null;
  }
  /** Las tarjetas encendidas, ya dibujadas: [{c, e}]. El producto estrella sin videos va en el cuadro del video. */
  function tarjetasGen(modo) {
    var sinVideos = !datos.media.length;
    return datos.cards.filter(function (c) { return c.type !== "LIVE" && !(c.type === "STAR" && sinVideos); }).map(function (c) {
      var e = tarjetaGen(c, modo);
      return e ? { c: c, e: e } : null;
    }).filter(Boolean);
  }
  function marcaTexto() { return gen ? datos.tagline || datos.address || datos.phone : [datos.address, datos.phone].filter(Boolean).join(" · "); }

  // ================= Plantillas =================

  // 1 · Columna y video (oscura): marca, hora y ofertas (con el horario) a la izquierda; el video y debajo 3 tarjetas.
  function plantilla1() {
    var marca = el("div", "card marca1 fija", [logo(), el("div", "txt", [el("b", "", [datos.name]), pildora()])]);
    var hora1 = el("div", "card reloj1 fija", [reloj("hora", true), el("div", "fecha")]);
    relojes.push(function (d) { hora1.lastChild.textContent = fechaLarga(d); });
    var largas = [], cortas = [], normal = null;
    if (gen) {
      var todas = tarjetasGen("t1");
      var prod = todas.filter(function (x) { return PRODUCTOS[x.c.type]; });
      largas = todas.filter(function (x) { return LARGAS[x.c.type] && x.c.type !== "HOURS"; }).map(function (x) { return x.e; });
      cortas = todas.filter(function (x) { return !LARGAS[x.c.type] && x !== prod[0]; }).map(function (x) { return x.e; });
      normal = prod.length ? prod[0].e : largas.length > 1 ? largas.pop() : cortas.length > 1 ? cortas.shift() : null;
    } else {
      cortas = [seguros("Aceptamos su seguro"), servicios(), domicilio("A domicilio"), farmaceutico()].filter(Boolean);
      largas = [];
      normal = ofertasLista(null, "Ofertas de la semana");
      if (!normal) normal = cortas.length > 1 ? cortas.shift() : null;
    }
    // El horario va en una franja debajo de las ofertas (o solo, al final de la columna).
    var horas = (!gen || datos.cards.some(function (c) { return c.type === "HOURS"; })) ? horarioLinea() : null;
    if (!normal) normal = horas ? tarjeta("ch", "Horario", [], "solohoras") : contacto();
    if (horas) normal.appendChild(horas);
    if (!cortas.length && largas.length) cortas.push(largas.pop());
    if (!cortas.length) cortas.push(contacto());
    var lugar = hueco(normal, false);
    partes.ceder = { cards: largas.filter(function (k) { return !k.classList.contains("turnoc"); }), hueco: lugar };
    var abajo = el("div", "abajo");
    cortas.forEach(function (p) { abajo.appendChild(p); });
    partes.franja = { el: abajo, base: cortas, giro: 0, max: 3 };
    var l = letrero();
    var turno = datos.turns ? cajaTurno() : null;
    return el("div", "T1 D" + (l ? "" : " sinletrero"), [el("div", "izq", [marca, turno, hora1].concat(largas, lugar).filter(Boolean)), partes.video, abajo, l]);
  }

  // 2 · Video y columna (clara): barra blanca arriba, el video grande y la columna de tarjetas a la derecha.
  function plantilla2() {
    var dir = marcaTexto();
    var arriba = el("div", "arriba", [logo(), el("div", "txt", [el("b", "", [datos.name]), dir ? el("small", "", [dir]) : null]),
      el("div", "der", [pildora(), reloj("hora", true)])]);
    var piezas;
    if (gen) {
      var todas = tarjetasGen("t2");
      var prod = todas.filter(function (x) { return PRODUCTOS[x.c.type]; })[0];
      piezas = [];
      if (!prod) piezas = piezas.concat(hueco(null, false));
      todas.forEach(function (x) { if (x === prod) { x.e.classList.add("fija"); piezas = piezas.concat(hueco(x.e, false)); } else piezas.push(x.e); });
    } else {
      var of = ofertasLista(null, "Ofertas de la semana");
      if (of) of.classList.add("fija");
      piezas = hueco(of, false).concat([horario("largo"), seguros("Aceptamos su seguro"), servicios(), farmaceutico(), domicilio("Servicio a domicilio")]);
    }
    if (datos.turns) piezas.unshift(cajaTurno());
    piezas = piezas.filter(Boolean);
    if (!piezas.some(function (p) { return !p.classList.contains("compra"); })) piezas.push(contacto());
    var col = columna("col", piezas);
    var l = letrero();
    return el("div", "T2 L" + (l ? "" : " sinletrero"), [arriba, partes.video, col, l]);
  }

  // 3 · Video, ofertas y fila de abajo (clara): el video con la marca y las ofertas a la derecha; abajo 4 tarjetas.
  function plantilla3() {
    var marca = el("div", "card marca3", [logo(), el("div", "txt", [el("b", "", [datos.name]), pildora()]), reloj("hora", false)]);
    var resto, normal;
    if (gen) {
      var todas = tarjetasGen("t3");
      var prod = todas.filter(function (x) { return PRODUCTOS[x.c.type]; });
      resto = todas.filter(function (x) { return x !== prod[0]; }).map(function (x) { return x.e; });
      normal = prod.length ? prod[0].e : null;
      if (!normal) {
        var larga = todas.filter(function (x) { return LARGAS[x.c.type]; })[0];
        if (larga && resto.length > 1) { resto.splice(resto.indexOf(larga.e), 1); normal = larga.e; } else normal = contacto();
      }
    } else {
      resto = [horario("corto"), seguros("Aceptamos su seguro"), servicios(), domicilio("A domicilio"), farmaceutico()].filter(Boolean);
      normal = ofertasLista(null, "Ofertas de la semana");
      if (!normal) normal = resto.length > 1 ? resto.pop() : contacto();
    }
    if (!resto.length) resto.push(contacto());
    var der = el("div", "der", [marca, datos.turns ? cajaTurno() : null].concat(hueco(normal, datos.offers.length > 0)).filter(Boolean));
    var abajo = el("div", "abajo");
    resto.forEach(function (p) { abajo.appendChild(p); });
    partes.franja = { el: abajo, base: resto, giro: 0, max: 4 };
    var l = letrero();
    return el("div", "T3 L" + (l ? "" : " sinletrero"), [partes.video, der, abajo, l]);
  }

  // 4 · Solo video, de borde a borde (y, si se eligió, el logo y la hora pequeños en la esquina).
  function plantilla4() {
    return el("div", "T4", [partes.video, datos.corner ? el("div", "esquina", [logo(), reloj("hora", true)]) : null, datos.turns ? cajaTurno("mini") : null]);
  }

  // 5 · Precios a la vista: el menú de precios, agrupado por categoría en hasta 3 columnas. Si no caben, se turnan.
  function plantilla5() {
    var arriba = el("div", "arriba", [logo(), el("div", "txt", [el("b", "", ["Precios de hoy"]), el("small", "", [datos.name + " · se actualizan solos desde la caja"])]),
      datos.turns ? cajaTurno("mini") : pildora(), reloj("hora", true)]);
    var menu = el("div", "menu");
    partes.precios = { el: menu, pagina: 0, paginas: 1, pags: null };
    var l = letrero("HOY");
    if (!datos.prices.length) menu.appendChild(el("div", "vacio", ["Elige en el programa los productos que salen aquí: Pantalla para clientes → Precios a la vista."]));
    return el("div", "T5" + (l ? "" : " sinletrero"), [arriba, menu, l]);
  }
  /** Los productos por categoría, en el orden en que los puso el dueño. Cada categoría con su color y su dibujito. */
  function grupos() {
    var gs = [], por = {};
    var hayCat = datos.prices.some(function (o) { return !!o.cat; });
    datos.prices.forEach(function (o, i) {
      var k = o.cat || (hayCat ? "Más productos" : "Precios");
      var g = por[k];
      if (!g) { g = por[k] = { nombre: k, items: [], color: COLORES[gs.length % 8], icono: icono(k) || (gen ? "🏷️" : "💊") }; gs.push(g); }
      g.items.push(i);
    });
    return gs;
  }
  function precioMenu(texto) {
    var cur = datos.currency || "", s = texto;
    if (cur && s.indexOf(cur) === 0) return el("div", "pr", [el("small", "", [cur]), s.slice(cur.length).trim()]);
    return el("div", "pr", [s]);
  }
  function filaPrecio(o, g) {
    // Con precio de oferta: el letrero con el por ciento y, debajo, el precio de antes tachado.
    var abajo = o.was ? el("small", "", ["Antes ", el("s", "", [o.was])].concat(o.note ? [" · " + o.note] : [])) : (o.note ? el("small", "", [o.note]) : null);
    return el("div", "row" + (o.offer ? " hot" : ""), [cuadrito(o, "ic", g.color),
      el("div", "nm", [el("div", "t", [o.name, o.offer ? el("span", "badge", [o.badge || "OFERTA"]) : null]), abajo]),
      precioMenu(o.price)]);
  }
  function cabeza(g, sigue) {
    var h = el("h3", "", [el("i", "", [g.icono]), el("span", "", [g.nombre])]);
    h.style.background = g.color;
    if (sigue) h.classList.add("sigue");
    return h;
  }
  /**
   * Arma las páginas midiendo de verdad: cada categoría empieza con su barra de color; si no cabe, sigue en la próxima
   * columna (con su barra otra vez) y, si se acaban las columnas, en la próxima página. [grande]: filas más grandes.
   */
  function armarPaginas(grande) {
    var menu = partes.precios.el, gs = grupos();
    var r = datos.prices.length, c = gs.length;
    var cols = Math.min(3, Math.max(c, Math.ceil(r / 5), 1));
    var tope = Math.ceil((r + c) / cols);
    menu.className = "menu c" + cols + (grande ? " grande" : "");
    var pags = [], pag, ci, col, colEl, unidades;
    function nuevaPagina() { menu.textContent = ""; pag = []; pags.push(pag); ci = -1; nuevaColumna(true); }
    function nuevaColumna(primera) {
      if (!primera && ci + 1 >= cols) { nuevaPagina(); return; }
      ci++; col = []; pag.push(col); colEl = el("div", "mcol"); menu.appendChild(colEl); unidades = 0;
    }
    function lleno() { return colEl.scrollHeight > colEl.clientHeight + 1; }
    nuevaPagina();
    gs.forEach(function (g, gi) {
      // Cada categoría en su columna si alcanzan las columnas que quedan para las categorías que faltan.
      if (col.length && (c - gi <= cols - 1 - ci || unidades >= tope)) nuevaColumna();
      g.items.forEach(function (idx, k) {
        for (var intento = 0; intento < 3; intento++) {
          var conCabeza = !col.length || col[col.length - 1].g !== gi;
          var h = null;
          if (conCabeza) { h = cabeza(g, k > 0); colEl.appendChild(h); }
          var f = filaPrecio(datos.prices[idx], g); colEl.appendChild(f);
          if (lleno() && (col.length || !conCabeza)) {
            colEl.removeChild(f); if (h) colEl.removeChild(h);
            nuevaColumna(); continue;
          }
          if (conCabeza) { col.push({ g: gi, items: [], sigue: k > 0 }); unidades++; }
          col[col.length - 1].items.push(idx); unidades++;
          if (unidades >= tope && ci + 1 < cols && k < g.items.length - 1 && g.items.length - 1 - k >= 1) nuevaColumna();
          break;
        }
      });
    });
    // La garantía (si está encendida), en la columna con más espacio de la última página.
    var gar = datos.cards.filter(function (x) { return x.type === "WARRANTY"; })[0];
    if (gar) {
      var best = -1, libre = 0;
      Array.prototype.slice.call(menu.children).forEach(function (m, i) {
        var u = m.lastElementChild, lb = m.clientHeight - (u ? u.offsetTop + u.offsetHeight : 0);
        if (lb > libre) { libre = lb; best = i; }
      });
      if (best >= 0 && libre > 110) pag[best].push({ nota: gar.text });
    }
    return { pags: pags.filter(function (p) { return p.some(function (k) { return k.length; }); }), grupos: gs, cls: menu.className };
  }
  function pintarPrecios(animar) {
    var p = partes.precios; if (!p || !datos.prices.length) return;
    if (!p.pags) {
      var a = datos.prices.length <= 12 ? armarPaginas(true) : null;
      if (!a || a.pags.length > 1) a = armarPaginas(false);
      p.pags = a.pags; p.grupos = a.grupos; p.cls = a.cls; p.paginas = a.pags.length;
    }
    var pag = p.pags[p.pagina % p.paginas], gs = p.grupos;
    p.el.className = p.cls; p.el.textContent = "";
    pag.forEach(function (col) {
      var c = el("div", "mcol");
      col.forEach(function (b) {
        if (b.nota) { c.appendChild(el("div", "mnota", ["✔ " + b.nota])); return; }
        var g = gs[b.g];
        c.appendChild(cabeza(g, b.sigue));
        b.items.forEach(function (idx) { c.appendChild(filaPrecio(datos.prices[idx], g)); });
      });
      p.el.appendChild(c);
    });
    // Página nueva: las filas entran de arriba a abajo (las tres columnas a la vez).
    if (animar) animar(Array.prototype.slice.call(p.el.querySelectorAll(".mcol > *")), 0, function (e) { return Array.prototype.indexOf.call(e.parentNode.children, e) * 70; });
  }

  function pintar() {
    relojes = [];
    partes = { columnas: [], compras: [], turnos: [], huecos: [], letrero: null, franja: null, ceder: null, precios: null, video: video.caja };
    var n = datos.template;
    gen = !!datos.kind && datos.kind !== "FARMACIA";
    // Solo la plantilla 2 (cuadro más alto que 16:9) llena los lados del video con la imagen borrosa.
    video.caja.classList.toggle("borroso", n === 2);
    var t = n === 2 ? plantilla2() : n === 3 ? plantilla3() : n === 4 ? plantilla4() : n === 5 ? plantilla5() : plantilla1();
    // El video sigue donde iba (se mueve en el mismo momento para que no se pause).
    stage.textContent = "";
    stage.appendChild(t);
    raiz = t;
    tic();
    pintarVivo();
    acomodarTodo();
    correrLetrero();
    if (partes.precios) pintarPrecios(false);
    video.seguir();
    // Cuando llega la letra, se vuelve a medir (cambian los anchos y altos).
    if (document.fonts && document.fonts.ready && !pintar.letra) {
      pintar.letra = true;
      document.fonts.ready.then(function () { if (partes.precios) { partes.precios.pags = null; pintarPrecios(false); } acomodarTodo(); correrLetrero(); });
    }
  }

  // ---------- Su compra y el turno, en vivo ----------
  function pintarVivo() {
    var c = vivo.cart;
    var hay = !!(c && (c.lines.length || c.state === "PAID" || c.weight));
    function total() { return el("div", "total", [el("span", "", ["Total"]), el("span", "", [datos.currency + " " + dinero(c.total)])]); }
    function ahorro(caja) { if (c.covered > 0) caja.appendChild(el("div", "ahorro", ["🎉 Su seguro le ahorró " + datos.currency + " " + dinero(c.covered)])); }
    partes.compras.forEach(function (caja) {
      var antes = !caja.hidden;
      caja.textContent = "";
      caja.appendChild(el("h4", "", ["Su compra"]));
      caja.dataset.antes = "0";
      if (!hay) { caja.hidden = true; return; }
      if (c.state === "PAID") {
        caja.appendChild(el("div", "gracias", ["¡Gracias por su compra!"]));
        caja.appendChild(total());
        ahorro(caja);
      } else {
        // El lugar es fijo: se ven los últimos productos que quepan y "+ N productos más".
        var lineas = c.lines, max = 40;
        var mas = el("div", "mas muted");
        mas.hidden = true;
        if (lineas.length > max) { caja.dataset.antes = String(lineas.length - max); mas.hidden = false; mas.textContent = "+ " + (lineas.length - max) + " productos más"; lineas = lineas.slice(-max); }
        // Lo que marca la báscula de la caja (si la caja eligió mostrarlo).
        if (c.weight) caja.appendChild(el("div", "peso", [el("span", "", ["⚖ En la báscula"]), el("b", "", [c.weight])]));
        caja.appendChild(mas);
        caja.appendChild(lista(lineas.map(function (l) { return el("div", "linea", [el("span", "", [l.name + (cant(l.qty) !== 1 ? " x" + cant(l.qty) : "")]), el("span", "", [dinero(l.amount)])]); })));
        if (c.discount > 0) caja.appendChild(el("div", "linea cubre", [el("span", "", ["Descuento"]), el("span", "", ["-" + dinero(c.discount)])]));
        if (c.covered > 0) caja.appendChild(el("div", "linea cubre", [el("span", "", ["Cubre " + (c.insurer || "el seguro")]), el("span", "", ["-" + dinero(c.covered)])]));
        if (c.lines.length) caja.appendChild(total());
        ahorro(caja);
        if (caja.dataset.nota) caja.appendChild(el("div", "nota muted", ["Al terminar de cobrar vuelven las ofertas."]));
      }
      caja.hidden = false;
      if (!antes) animar([caja]);
    });
    // Mientras se ve "Su compra", lo que va en ese lugar (las ofertas) se esconde; después vuelve.
    partes.huecos.forEach(function (h) {
      if (!h.normal || !h.compra) return;
      var antes = h.normal.hidden;
      h.normal.hidden = !h.compra.hidden;
      if (antes && !h.normal.hidden) animar([h.normal]);
    });
    // El turno: solo cambia el número; al llamar uno (o repetirlo) brilla unos segundos, sin moverse de su lugar.
    var llama = vivo.turnAt && vivo.turnAt !== pintarVivo.turnAt && pintarVivo.turnAt !== undefined && vivo.turn > 0;
    pintarVivo.turnAt = vivo.turnAt;
    partes.turnos.forEach(function (caja) {
      caja._num.textContent = vivo.turn > 0 ? String(vivo.turn) : "—";
      if (llama) { caja.classList.remove("llama"); void caja.offsetWidth; caja.classList.add("llama"); clearTimeout(caja._llama); caja._llama = setTimeout(function () { caja.classList.remove("llama"); }, 2600); }
    });
    if (llama) timbre();
  }

  // ================= Videos y fotos =================
  var objetos = {};   // archivo → dirección en memoria (blob)
  function llave(url) { return url.split("?")[0]; }
  function bajar(url) {
    var k = llave(url);
    if (objetos[k]) return Promise.resolve(objetos[k]);
    if (!window.caches || !window.URL || !URL.createObjectURL) return Promise.resolve(url);
    return caches.open(CACHE).then(function (cache) {
      return cache.match(k).then(function (r) {
        if (r) return r;
        return fetch(url).then(function (resp) {
          if (!resp.ok) throw new Error("HTTP " + resp.status);
          return cache.put(k, resp.clone()).then(function () { return resp; }, function () { return resp; });
        });
      });
    }).then(function (r) { return r.blob(); }).then(function (b) { objetos[k] = URL.createObjectURL(b); return objetos[k]; })
      .catch(function () { return url; });
  }
  /** Suelta de la memoria los archivos que no son [quedan] (siguen guardados en la caché del navegador). */
  function soltar(quedan) {
    Object.keys(objetos).forEach(function (k) { if (quedan.indexOf(k) < 0) { try { URL.revokeObjectURL(objetos[k]); } catch (e) {} delete objetos[k]; } });
  }
  /** Borra de la caché lo que ya no está en la lista. */
  function limpiarCache(l) {
    var quedan = l.map(function (m) { return llave(m.url); });
    soltar(quedan);
    if (!window.caches) return;
    caches.open(CACHE).then(function (c) { return c.keys().then(function (ks) { ks.forEach(function (r) { var u = new URL(r.url).pathname; if (quedan.indexOf(u) < 0) c.delete(r); }); }); }).catch(function () {});
  }

  /**
   * Los videos y fotos, sin barra ni controles: dos capas una encima de otra. La siguiente se prepara escondida (la foto
   * decodificada, el video ya corriendo sin sonido) y entonces se cruzan: la nueva aparece mientras la vieja se apaga
   * (0,7 s). Al terminar el cruce, la vieja se para y se suelta. Igual entre el logo (sin videos) y los videos.
   */
  var video = (function () {
    var FUNDIDO = 700;
    var caja = el("div", "video");
    var lista = [], i = -1, actual = null, timer = null, dibujo = null, clave = "", sonido = false, turno = 0, fallos = 0;

    function parar() { clearTimeout(timer); clearInterval(dibujo); timer = null; dibujo = null; }
    /** Quita una capa: para su video y suelta el archivo. */
    function quitar(capa) {
      if (!capa) return;
      var v = capa.querySelector("video");
      if (v) { try { v.pause(); v.removeAttribute("src"); v.load(); } catch (e) {} }
      capa.remove();
    }
    /** La capa nueva aparece y la vieja se apaga al mismo tiempo; después la vieja se quita. */
    function cruzar(capa, sinFundido) {
      var vieja = actual;
      actual = capa;
      if (capa.parentNode !== caja) caja.appendChild(capa);
      caja.querySelectorAll(".capa").forEach(function (c) { if (c !== capa && c !== vieja) quitar(c); });
      if (sinFundido) { capa.classList.add("ver", "ya"); quitar(vieja); return; }
      void capa.offsetWidth;
      capa.classList.add("ver");
      if (vieja) {
        vieja.classList.remove("ver");
        setTimeout(function () {
          quitar(vieja);
          // En memoria solo lo que se ve y lo que sigue.
          if (lista.length) soltar([llave(lista[i].url), llave(lista[(i + 1) % lista.length].url)]);
        }, FUNDIDO + 80);
      }
    }
    function capaBienvenida() {
      var b = gen && datos.star ? estrellaGrande(datos.star) : el("div", "bienvenida", [logo(), el("b", "", [datos.name]), el("span", "", ["¡Bienvenidos!"])]);
      return el("div", "capa logo-capa", [b]);
    }
    function bienvenida(sinFundido) {
      parar();
      turno++;
      if (!datos) return;
      var era = actual && actual.classList.contains("logo-capa");
      cruzar(capaBienvenida(), sinFundido || era);
    }
    function siguiente() {
      parar();
      if (!lista.length) { bienvenida(); return; }
      i = (i + 1) % lista.length;
      var m = lista[i], mio = ++turno;
      bajar(m.url).then(function (src) { if (mio === turno) preparar(m, src, mio); });
      // La que sigue se va bajando mientras tanto.
      if (lista.length > 1) bajar(lista[(i + 1) % lista.length].url);
    }
    function fallo(capa, mio) {
      quitar(capa);
      if (mio !== turno) return;
      fallos++;
      // Si ninguno abre, el logo; se vuelve a probar en un rato.
      if (fallos >= lista.length) { fallos = 0; if (!actual || !actual.querySelector("video,img.frente")) bienvenida(); timer = setTimeout(siguiente, 30000); return; }
      timer = setTimeout(siguiente, 300);
    }
    function preparar(m, src, mio) {
      var capa = el("div", "capa");
      var solo = lista.length === 1, listo = false;
      caja.appendChild(capa);
      var espera = setTimeout(function () { if (!listo) fallo(capa, mio); }, 15000);
      function mostrar() {
        if (listo || mio !== turno) return;
        listo = true; clearTimeout(espera); fallos = 0;
        cruzar(capa, !actual);
      }
      if (m.kind === "VIDEO") {
        var fondo = el("canvas", "fondo"); fondo.width = 64; fondo.height = 36;
        var v = el("video", "frente");
        v.muted = true; v.defaultMuted = true; v.playsInline = true; v.setAttribute("playsinline", ""); v.setAttribute("muted", "");
        v.controls = false; v.disablePictureInPicture = true; v.preload = "auto"; v.loop = solo;
        capa.appendChild(fondo); capa.appendChild(v);
        var ctx = fondo.getContext("2d");
        v.onerror = function () { clearTimeout(espera); if (!listo) fallo(capa, mio); else if (mio === turno) timer = setTimeout(siguiente, 800); };
        v.addEventListener("canplay", function arranca() {
          v.removeEventListener("canplay", arranca);
          var p = v.play();
          function corriendo() {
            if (sonido) { v.muted = false; var q = v.play(); if (q && q.catch) q.catch(function () { v.muted = true; v.play().catch(function () {}); }); }
            mostrar();
          }
          if (p && p.then) p.then(corriendo, function () { fallo(capa, mio); }); else corriendo();
        });
        // El que sigue empieza a cruzarse un poco antes de que este termine: nunca queda el último cuadro pegado.
        var pidio = false;
        v.addEventListener("timeupdate", function () {
          if (!solo && !pidio && mio === turno && v.duration && v.duration - v.currentTime < FUNDIDO / 1000 + 0.15) { pidio = true; siguiente(); }
        });
        v.onended = function () { if (!solo && !pidio && mio === turno) { pidio = true; siguiente(); } };
        dibujo = setInterval(function () {
          // El fondo borroso solo se dibuja donde se ve (plantilla 2).
          try { if (v.readyState >= 2 && caja.classList.contains("borroso")) ctx.drawImage(v, 0, 0, 64, 36); } catch (e) {}
        }, 250);
        v.src = src;
      } else {
        var f = el("img", "fondo"), fr = el("img", "frente");
        f.alt = ""; fr.alt = "";
        capa.appendChild(f); capa.appendChild(fr);
        fr.onerror = function () { clearTimeout(espera); fallo(capa, mio); };
        fr.onload = function () {
          var d = fr.decode ? fr.decode().catch(function () {}) : Promise.resolve();
          d.then(function () {
            mostrar();
            if (!solo && mio === turno) timer = setTimeout(siguiente, Math.max(3, m.seconds) * 1000);
          });
        };
        f.src = src; fr.src = src;
      }
    }
    return {
      caja: caja,
      cargar: function (nueva, conSonido) {
        var k = JSON.stringify(nueva) + conSonido;
        if (k === clave) return;
        clave = k; sonido = conSonido; lista = nueva; i = -1; fallos = 0;
        limpiarCache(lista);
        siguiente();
      },
      /** Después de mover el cuadro de lugar: que siga corriendo; el logo se vuelve a dibujar (por si cambió el nombre). */
      seguir: function () {
        var v = actual && actual.querySelector("video");
        if (v && v.paused && !v.ended) { var p = v.play(); if (p && p.catch) p.catch(function () {}); }
        if (!lista.length) bienvenida(true);
      },
    };
  })();

  // ================= Pedir los datos =================
  function sinRed(si) {
    var d = stage.querySelector(".sinred");
    if (si && !d) stage.appendChild(el("div", "sinred"));
    if (!si && d) d.remove();
  }
  /**
   * Pedido con tiempo límite (incidente del 11/12): si el servidor no contesta, la TV no deja pedidos colgados que se
   * van sumando cada 2 segundos; se corta y se vuelve a intentar en la próxima vuelta.
   */
  function pedirConLimite(url, ms) {
    if (!window.AbortController) return fetch(url, { cache: "no-store" });
    var ctl = new AbortController(), t = setTimeout(function () { ctl.abort(); }, ms);
    return fetch(url, { cache: "no-store", signal: ctl.signal }).then(function (r) { clearTimeout(t); return r; }, function (e) { clearTimeout(t); throw e; });
  }
  var datosEnCurso = false, vivoEnCurso = false;
  function pedirDatos() {
    // Uno a la vez: si el anterior todavía no contesta, no se pide otro encima.
    if (datosEnCurso) return Promise.resolve();
    datosEnCurso = true;
    return pedirConLimite(api("datos"), 20000).then(function (r) {
      return r.json().then(function (j) {
        if (r.status === 404) { guardar(GUARDADO, null); aviso("El código cambió", (j.error || "") + " En unos segundos sale para escribirlo."); setTimeout(function () { location.replace("/tv"); }, 12000); throw "fin"; }
        if (r.status === 410) { aviso("Pantalla apagada", j.error || "La pantalla no está activa."); throw "fin"; }
        if (!r.ok) throw new Error(j.error || "HTTP " + r.status);
        $("aviso").hidden = true;
        desfase = j.now - Date.now();
        // Con "Precios a la vista" no hay video: no se baja nada.
        if (j.version !== version) { version = j.version; datos = j; gen = !!j.kind && j.kind !== "FARMACIA"; pintar(); video.cargar(j.template === 5 ? [] : j.media, !!j.sound); }
        sinRed(false);
      });
    }).catch(function (e) { if (e !== "fin") sinRed(true); }).then(function () { datosEnCurso = false; });
  }
  function pedirVivo() {
    // Con solo video (plantilla 4) o los precios no se muestra la compra: no se pide. El turno y el llamado a caja sí.
    var compra = datos && datos.template !== 4 && datos.template !== 5 && datos.cart;
    if (!datos || (!compra && !datos.calls && !datos.turns)) return Promise.resolve();
    if (vivoEnCurso) return Promise.resolve();
    vivoEnCurso = true;
    return pedirConLimite(api("vivo"), 8000).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
      if (!j) return;
      pintarLlamado(j.call || null);
      if (!compra && !datos.turns) return;
      var antes = JSON.stringify(vivo);
      vivo = { cart: compra ? j.cart || null : null, turn: j.turn || 0, turnAt: j.turnAt || 0 };
      if (JSON.stringify(vivo) !== antes) { pintarVivo(); acomodarTodo(); }
    }).catch(function () {}).then(function () { vivoEnCurso = false; });
  }

  // ---------- Vender y cobrar en caja: "PASE A CAJA · P-0157 · Juan M." unos segundos sobre los anuncios ----------
  // El nombre llega ya abreviado (primer nombre e inicial del apellido): la TV la ve todo el local.
  var llamado = "";
  function pintarLlamado(c) {
    var k = c ? c.number + "|" + c.at + "|" + (c.name || "") : "";
    if (k === llamado) return;
    llamado = k;
    var viejo = stage.querySelector(".llamado");
    if (viejo) viejo.remove();
    if (!c) return;
    var piezas = [el("div", "ll-pase", ["PASE A CAJA"]), el("div", "ll-num", [c.number])];
    if (c.name) piezas.push(el("div", "ll-nom", [c.name]));
    piezas.push(el("div", "ll-caja", [c.station || "Caja"]));
    var d = el("div", "llamado", piezas);
    stage.appendChild(d);
    requestAnimationFrame(function () { d.classList.add("ver"); });
  }

  function pantalla() {
    $("entrar").hidden = true; $("pantalla").hidden = false;
    stage = $("stage");
    stage.addEventListener("animationend", function (e) { var t = e.target; if (VARIANTES.some(function (c) { return t.classList.contains(c); })) { VARIANTES.forEach(function (c) { t.classList.remove(c); }); t.style.animationDelay = ""; } });
    ajustar();
    addEventListener("resize", function () { ajustar(); });
    // Que la TV no se apague mientras muestra la pantalla.
    function despierta() { try { if (navigator.wakeLock) navigator.wakeLock.request("screen").catch(function () {}); } catch (e) {} }
    despierta();
    document.addEventListener("visibilitychange", function () { if (!document.hidden) despierta(); });
    pedirDatos().then(function () { pedirVivo(); });
    setInterval(pedirDatos, 60000);
    setInterval(pedirVivo, 2000);
    setInterval(tic, 5000);
    setInterval(girar, 15000);
    // Doble toque o la tecla "C": escribir otro código.
    document.addEventListener("keydown", function (ev) { if (ev.key === "c" || ev.key === "C") { guardar(GUARDADO, null); location.replace("/tv"); } });
  }

  function iniciar() {
    var ver = /\/tv\/ver\/?$/.test(location.pathname);
    var t = (location.hash || "").slice(1) || leer(GUARDADO) || "";
    if (!ver) {
      if (t && !/[?&]otro/.test(location.search)) { location.replace("/tv/ver#" + t); return; }
      entrar("");
      return;
    }
    var m = /^(\d+)\.([a-z0-9]{8,64})(?:\.a(\d+))?$/.exec(t);
    if (!m) { location.replace("/tv"); return; }
    token = t; negocio = m[1]; clave = m[2]; area = m[3] || "";
    guardar(GUARDADO, token);
    if (location.hash.slice(1) !== token) history.replaceState(null, "", "/tv/ver#" + token);
    pantalla();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
