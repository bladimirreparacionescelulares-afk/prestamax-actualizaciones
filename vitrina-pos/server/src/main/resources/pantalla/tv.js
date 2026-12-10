/* Pantalla para los clientes (farmacia y todos los negocios que venden productos). Sin nada de afuera: la página pide
   sus datos a /v1/tv/… con su clave. La farmacia usa sus tarjetas de siempre; los demás, las de su tipo (datos.cards). */
(function () {
  "use strict";
  var GUARDADO = "vitrina-tv";
  var CACHE = "vitrina-tv-medios-1";
  var W = 1280, H = 720;

  function $(id) { return document.getElementById(id); }
  function el(tag, cls, kids) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    (kids || []).forEach(function (k) { if (k == null) return; e.appendChild(typeof k === "string" ? document.createTextNode(k) : k); });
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
  var datos = null, version = "", desfase = 0, vivo = { cart: null, turn: 0 };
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
  function fechaLarga(d, anio) { return mayus(DIAS[d.getUTCDay()]) + " " + d.getUTCDate() + " de " + MESES[d.getUTCMonth()] + (anio ? " de " + d.getUTCFullYear() : ""); }
  function fechaCorta(d) { return DIAS[d.getUTCDay()] + " " + d.getUTCDate() + " " + MESES[d.getUTCMonth()].slice(0, 3); }
  var relojes = [];
  function tic() {
    var d = ahora(), t = hora(d);
    relojes.forEach(function (r) { r(d, t); });
  }

  function dinero(c) {
    var neg = c < 0, v = Math.abs(Math.round(c)), e = Math.floor(v / 100), f = v % 100;
    var s = String(e).replace(/\B(?=(\d{3})+(?!\d))/g, ",") + "." + (f < 10 ? "0" : "") + f;
    return (neg ? "-" : "") + s;
  }
  function cant(q) { return Math.round(q * 1000) / 1000; }

  // ---------- Piezas ----------
  function logo(cls) {
    var l = el("div", "logo" + (cls ? " " + cls : ""));
    if (datos.logo) { var i = el("img"); i.alt = ""; i.src = datos.logo; i.onerror = function () { l.textContent = datos.initials || "F"; }; l.appendChild(i); }
    else l.textContent = datos.initials || "F";
    return l;
  }
  function tarjeta(color, titulo, kids, extra) {
    var c = el("div", "card " + color + (extra ? " " + extra : ""), [titulo ? el("h4", "", [titulo]) : null].concat(kids));
    return c;
  }
  function fila(a, b, fuerte) { return el("div", "fila", [el("span", "", [a]), el("span", fuerte ? "fuerte" : "", [b])]); }
  /** Las filas de una tarjeta van en una lista: si no caben todas, se turnan (ver paginar). */
  function lista(kids) { return el("div", "lista", kids); }

  /** [modo]: "largo" (columna ancha), "corto" (días cortos y sin los :00) o "linea" (una línea por fila). */
  function horario(modo) {
    if (!datos.hours.length) return null;
    function sinCeros(v) { return v.replace(/:00/g, ""); }
    var kids = datos.hours.map(function (h) {
      if (modo === "linea") return el("div", "linea3", [(h.short || h.label) + ": " + sinCeros(h.value)]);
      return modo === "corto" ? fila(h.short || h.label, sinCeros(h.value)) : fila(h.label, h.value);
    });
    var piezas = [lista(kids)];
    if (datos.openText) piezas.push(el("div", "estado" + (datos.open ? "" : " cerrado"), ["● " + datos.openText]));
    return tarjeta("ch", "Horario", piezas);
  }
  function seguros(titulo) {
    if (!datos.insurers.length) return null;
    return tarjeta("cs", titulo, [el("div", "chips", datos.insurers.map(function (n) { return el("span", "", [n]); }))]);
  }
  function servicios() {
    if (!datos.services.length) return null;
    return tarjeta("cv", "Servicios", [lista(datos.services.map(function (s) { return fila(s.label, s.value, s.strong); }))]);
  }
  /** Plantilla 1: foto pequeña, nombre y precio. */
  function ofertas() {
    if (!datos.offers.length) return null;
    return tarjeta("co", "Ofertas de la semana", [lista(datos.offers.map(function (o) {
      var img = null;
      if (o.photo) { img = el("img"); img.alt = ""; img.src = o.photo; }
      return el("div", "oferta", [img, el("span", "", [o.name]), el("b", "", [o.price])]);
    }))]);
  }
  /** Plantillas 2 y 3: el cuadrito con la foto (o la inicial), el nombre, el precio anterior tachado y el precio. */
  function ofertasLista(siempreFoto, prods, titulo, color) {
    prods = prods || datos.offers;
    if (!prods.length) return null;
    var conFoto = siempreFoto || prods.some(function (o) { return !!o.photo; });
    return tarjeta(color || "co", titulo || "Ofertas de la semana", [lista(prods.map(function (o) {
      var foto = null;
      if (conFoto) {
        var inicial = (o.name || "").trim().charAt(0).toUpperCase();
        foto = el("div", "foto" + (o.emoji ? " emoji" : ""), [o.emoji || inicial]);
        if (o.photo) {
          var i = el("img"); i.alt = "";
          i.onload = function () { foto.textContent = ""; foto.appendChild(i); };
          i.src = o.photo;
        }
      }
      return el("div", "prod", [foto, el("b", "", [o.name]), el("div", "precio", [o.was ? el("s", "", [o.was]) : null, el("em", "", [o.price])])]);
    }))]);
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
  function qrImg(tam) { var q = el("div", "qr"); q.style.width = tam + "px"; q.style.height = tam + "px"; var i = el("img"); i.alt = "QR de WhatsApp"; i.src = datos.qr; q.appendChild(i); return q; }
  function domicilio(tam, titulo) {
    if (!datos.qr) return null;
    var c = tarjeta("cd", null, [el("div", "domicilio", [qrImg(tam), el("div", "", [el("b", "", [titulo]), el("small", "muted", ["Escanea y pide por WhatsApp"]), el("small", "muted", [datos.whatsapp])])])]);
    return c;
  }
  /** La tarjeta de la compra y la del turno se rellenan cada pocos segundos (ver pintarVivo). */
  function cajaCompra(extra) { var c = tarjeta("cf", "Su compra", [], "compra" + (extra ? " " + extra : "")); c.hidden = true; partes.compras.push(c); return c; }
  function cajaTurno() { var c = tarjeta("cf", "Ahora atendemos", []); c.hidden = true; partes.turnos.push(c); return c; }

  function letrero() {
    if (!datos.ticker.length) return null;
    var pista = el("div", "pista");
    var l = el("div", "letrero", [pista]);
    partes.letrero = pista;
    return l;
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
    p.style.animation = "corre " + Math.max(12, (una * veces) / 70) + "s linear infinite";
  }
  function sobra(card) { return card.scrollHeight > card.clientHeight + 1; }
  /** Los seguros que no caben en su tarjeta se resumen en "+N". */
  function recortarChips() {
    if (!raiz) return;
    raiz.querySelectorAll(".cs").forEach(function (card) {
      var chips = card.querySelector(".chips"); if (!chips) return;
      var mas = chips.querySelector(".mas"); if (mas) mas.remove();
      var lista = Array.prototype.slice.call(chips.children);
      lista.forEach(function (c) { c.style.display = ""; });
      var ocultos = 0;
      while (sobra(card) && ocultos < lista.length - 1) {
        lista[lista.length - 1 - ocultos].style.display = "none"; ocultos++;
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
    if (avanzar && p.sobra) { p.desde = p.hasta >= filas.length ? 0 : p.hasta; l.classList.remove("aparece"); void l.offsetWidth; l.classList.add("aparece"); }
    if (p.desde >= filas.length) p.desde = 0;
    filas.forEach(function (f, i) { f.style.display = i < p.desde ? "none" : ""; });
    var n = filas.length;
    for (var i = filas.length - 1; i > p.desde && sobra(card); i--) { filas[i].style.display = "none"; n = i; }
    p.hasta = n;
    p.sobra = p.desde > 0 || n < filas.length;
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
    if (caja.hidden || datos.template === 1) return;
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
  /**
   * Plantilla 2: la columna de la izquierda. Si "Su compra" (o las ofertas) no tienen lugar, se esconden por un rato
   * el farmacéutico y luego el horario.
   */
  function ceder() {
    var c = partes.ceder; if (!c) return;
    c.cards.forEach(function (k) { k.hidden = false; });
    var vis = c.hueco.filter(function (k) { return !k.hidden; })[0]; if (!vis) return;
    var esCompra = vis.classList.contains("compra");
    if (esCompra) soltarCompra(vis);
    function falta() { return esCompra ? sobra(vis) : vis.clientHeight < 130; }
    for (var i = c.cards.length - 1; i >= 0 && falta(); i--) c.cards[i].hidden = true;
  }

  // ---------- Columnas: lo que no cabe se turna cada 15 segundos ----------
  function columna(cls, piezas) {
    var c = el("div", cls);
    var lista = piezas.filter(Boolean);
    lista.forEach(function (p) { c.appendChild(p); });
    partes.columnas.push({ el: c, lista: lista, giro: 0 });
    return c;
  }
  function acomodar(col) {
    var fijas = col.lista.filter(function (p) { return p.classList.contains("compra") || p.classList.contains("fija"); });
    var otras = col.lista.filter(function (p) { return fijas.indexOf(p) < 0; });
    var g = otras.length ? col.giro % otras.length : 0;
    var orden = fijas.concat(otras.slice(g), otras.slice(0, g));
    orden.forEach(function (p) { col.el.appendChild(p); p.style.display = ""; });
    var alto = col.el.clientHeight - (parseFloat(getComputedStyle(col.el).paddingBottom) || 0), sobra = false;
    orden.forEach(function (p) {
      if (p.hidden) return;
      if (sobra || p.offsetTop - col.el.offsetTop + p.offsetHeight > alto + 1) { p.style.display = "none"; sobra = true; }
    });
    col.sobra = sobra;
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
    partes.columnas.forEach(function (c) { if (c.sobra) { c.giro++; acomodar(c); c.lista.forEach(function (p) { if (p.style.display !== "none") p.classList.add("aparece"); }); } });
    if (partes.franja && partes.franja.base.length + partes.franja.extra.length > (partes.franja.max || 4)) { partes.franja.giro++; acomodarFranja(true); recortarChips(); }
    paginarTodo(true);
    if (partes.precios && partes.precios.paginas > 1) { partes.precios.pagina++; pintarPrecios(true); }
  }
  // Plantilla 3: abajo van hasta 4 tarjetas; si hay más, se turnan.
  function acomodarFranja(animar) {
    var f = partes.franja; if (!f) return;
    var todas = f.base.concat(f.extra).filter(function (p) { return !p.hidden; });
    var max = f.max || 4;
    var g = todas.length > max ? f.giro % todas.length : 0;
    var ver = todas.length > max ? todas.slice(g).concat(todas.slice(0, g)).slice(0, max) : todas;
    todas.forEach(function (p) { p.style.display = "none"; });
    // Se mantiene el orden original para que no salten de lugar.
    todas.forEach(function (p) { if (ver.indexOf(p) >= 0) { p.style.display = ""; f.el.appendChild(p); if (animar) p.classList.add("aparece"); } });
  }

  // ---------- Plantillas ----------
  function plantilla1() {
    var reloj = el("b"), fecha = el("span");
    relojes.push(function (d, t) { reloj.textContent = t.n + " " + t.ap; fecha.textContent = fechaLarga(d, !gen); });
    var dir = gen && datos.tagline ? datos.tagline : [datos.address, datos.phone].filter(Boolean).join(" · ");
    var arriba = el("div", "arriba", [logo(), el("div", "", [el("div", "nombre", [datos.name]), dir ? el("div", "dir", [dir]) : null]), el("div", "hora", [reloj, fecha])]);
    var col = columna("col", gen ? [datos.cart ? cajaCompra() : null].concat(tarjetasGen("t1").map(function (x) { return x.e; })) : [
      datos.cart ? cajaCompra() : null, datos.turns ? cajaTurno() : null, horario("largo"), seguros("Aceptamos su seguro"), servicios(), ofertas(), farmaceutico(),
      domicilio(74, "Servicio a domicilio"),
    ]);
    var l = letrero();
    return el("div", "T1" + (gen ? " gen" : "") + (l ? "" : " sinletrero"), [arriba, el("div", "izq", [partes.video]), col, l]);
  }

  /** El reloj grande con la fecha (plantillas 2 y 3). */
  function relojYFecha() {
    var reloj = el("div", "hora"), fecha = el("div", "fecha muted");
    relojes.push(function (d, t) { reloj.textContent = t.n; reloj.appendChild(el("small", "", [t.ap])); fecha.textContent = fechaLarga(d, false); });
    return { reloj: reloj, fecha: fecha };
  }
  /** El lugar de las ofertas: mientras se cobra lo toma "Su compra" y al terminar vuelven solas. */
  function hueco(normal, nota) {
    var compra = datos.cart ? cajaCompra("hueco") : null;
    if (compra && nota) compra.dataset.nota = "1";
    if (normal) normal.classList.add("hueco");
    partes.huecos.push({ normal: normal, compra: compra });
    return [normal, compra].filter(Boolean);
  }

  // 2 · Oscuro: marca, hora, horario, farmacéutico y ofertas a la izquierda; el video 16:9 y debajo seguros, servicios y a domicilio.
  function plantilla2() {
    if (gen) return plantilla2Gen();
    var rf = relojYFecha();
    var dir = datos.address || datos.phone;
    var marca = tarjeta("cf", null, [logo(), el("div", "txt", [el("b", "", [datos.name]), dir ? el("small", "muted", [dir]) : null])], "marca2 sinpunto");
    var reloj = tarjeta("cf", null, [rf.reloj, rf.fecha], "reloj2 sinpunto");
    var h = horario("corto"), f = farmaceutico();
    var abajo = [seguros("Aceptamos su seguro"), servicios(), domicilio(80, "A domicilio")].filter(Boolean);
    var normal = ofertasLista(false);
    // Sin ofertas: sube la primera tarjeta de abajo (si abajo queda alguna) o la de contacto.
    if (!normal) normal = abajo.length > 1 ? abajo.shift() : contacto();
    var izq = [marca, reloj, datos.turns ? cajaTurno() : null, h, f].filter(Boolean);
    if (!abajo.length) [h, f].forEach(function (k) { if (k) { abajo.push(k); izq.splice(izq.indexOf(k), 1); } });
    if (!abajo.length) abajo.push(contacto());
    var lugar = hueco(normal, false);
    partes.ceder = { cards: [h, f].filter(function (k) { return k && izq.indexOf(k) >= 0; }), hueco: lugar };
    var l = letrero();
    return el("div", "T2" + (l ? "" : " sinletrero"), [el("div", "izq", izq.concat(lugar)), partes.video, el("div", "abajo", abajo), l]);
  }

  // 3 · Claro: el video 16:9 con la marca y las ofertas a la derecha; abajo horario, seguros, servicios y a domicilio.
  function plantilla3() {
    if (gen) return plantilla3Gen();
    var rf = relojYFecha();
    var marca = tarjeta("cf", null, [logo(), el("div", "txt", [el("b", "", [datos.name]), rf.fecha]), rf.reloj], "marca3 sinpunto");
    var base = [horario("corto"), seguros("Aceptamos su seguro"), servicios(), domicilio(100, "A domicilio")].filter(Boolean);
    var extra = [farmaceutico()].filter(Boolean);
    var normal = ofertasLista(true);
    if (!normal) normal = extra.length ? extra.shift() : base.length > 1 ? base.shift() : contacto();
    if (!base.length && !extra.length) base.push(contacto());
    var der = el("div", "der", [marca, datos.turns ? cajaTurno() : null].concat(hueco(normal, datos.offers.length > 0)).filter(Boolean));
    var abajo = el("div", "abajo");
    base.concat(extra).forEach(function (p) { abajo.appendChild(p); });
    partes.franja = { el: abajo, base: base, extra: extra, giro: 0 };
    var l = letrero();
    return el("div", "T3" + (l ? "" : " sinletrero"), [partes.video, der, abajo, l]);
  }

  // 4 · Pantalla completa: solo los videos y fotos.
  function plantilla4() { return el("div", "T4", [partes.video]); }

  // ================= Los negocios que no son farmacia: sus tarjetas =================
  // Cada tipo de tarjeta tiene su color fijo (c.css). Las de productos (ofertas, destacados) van en el lugar grande
  // (que toma "Su compra" mientras se cobra); las de listas largas, en la columna; las cortas, abajo.
  var LARGAS = { SERVICES: 1, REPAIRS: 1, HOURS: 1 };
  var PRODUCTOS = { OFFERS: 1, HIGHLIGHTS: 1 };

  function prodsDe(c) { return c.type === "OFFERS" ? datos.offers : c.products; }
  function fotoProd(o, i) {
    var inicial = (o.name || "").trim().charAt(0).toUpperCase();
    var f = el("div", "foto t" + (i % 6) + (o.emoji ? " emoji" : ""), [o.emoji || inicial]);
    if (o.photo) { var im = el("img"); im.alt = ""; im.onload = function () { f.textContent = ""; f.classList.remove("emoji"); f.appendChild(im); }; im.src = o.photo; }
    return f;
  }
  /** Plantilla 3: las ofertas en una cuadrícula de dos columnas que llena la tarjeta. */
  function rejilla(c) {
    var prods = prodsDe(c);
    var g = el("div", "rejilla" + (prods.length > 4 ? "" : " grande"), prods.map(function (o, i) {
      return el("div", "pc", [fotoProd(o, i), el("div", "txt", [el("b", "", [o.name]), el("div", "precio", [el("em", "", [o.price]), o.was ? el("s", "", [o.was]) : null])])]);
    }));
    return tarjeta(c.css, c.title, [g], "conrejilla");
  }
  function productos(c, modo) {
    var prods = prodsDe(c);
    if (!prods.length) return null;
    if (modo === "t3" && prods.length > 3) return rejilla(c);
    var conFoto = modo !== "t2" && prods.some(function (o) { return o.photo || o.emoji; });
    return ofertasLista(conFoto, prods, c.title, c.css);
  }
  function qrCard(c, tam) {
    var q = el("div", "qr"); q.style.width = tam + "px"; q.style.height = tam + "px";
    var i = el("img"); i.alt = "Código QR"; i.src = c.qr; q.appendChild(i);
    return tarjeta(c.css, null, [el("div", "domicilio", [q, el("div", "", [el("b", "", [c.head])].concat(c.lines.map(function (l) { return el("small", "muted", [l]); })))])], "qrc sinpunto");
  }
  /** Producto estrella como tarjeta (cuando hay videos). */
  function estrella(c) {
    var o = c.products[0]; if (!o) return null;
    return tarjeta(c.css, c.title, [el("div", "estrella1", [fotoProd(o, 0), el("div", "txt", [el("b", "", [o.name]), el("em", "", [o.price]), c.note ? el("small", "muted", [c.note]) : null])])]);
  }
  /** Producto estrella en grande, en el cuadro del video (cuando no hay videos ni fotos). */
  function estrellaGrande(c) {
    var o = c.products[0] || { name: datos.name, price: "" };
    var foto = null;
    if (o.photo) { foto = el("div", "efoto"); var im = el("img"); im.alt = ""; im.src = o.photo; foto.appendChild(im); }
    else if (o.emoji) foto = el("div", "efoto emoji", [o.emoji]);
    return el("div", "bienvenida estrella", [el("div", "etxt", [el("small", "", ["Producto estrella"]), el("b", "", [o.name]),
      el("span", "", [[o.price, c.note].filter(Boolean).join(" · ")])]), foto]);
  }
  function tarjetaGen(c, modo) {
    switch (c.type) {
      case "OFFERS": case "HIGHLIGHTS": return productos(c, modo);
      case "STAR": return estrella(c);
      case "HOURS": var h = horario(modo === "t1" ? "largo" : "corto"); return h;
      case "DELIVERY": case "QUOTE": case "REPAIR_STATUS": return qrCard(c, modo === "t1" ? 74 : modo === "t2" ? 76 : 84);
      case "PAY":
        return tarjeta(c.css, c.title, [el("div", "pagos", c.chips.map(function (t, i) { return el("span", "pago p" + (i % 3), [t]); })), c.note ? el("div", "muted nota2", [c.note]) : null]);
      case "RECHARGE": return tarjeta(c.css, c.title, [lista(c.lines.map(function (l) { return el("div", "fila", [el("span", "", [l])]); }))]);
      case "SERVICES": case "REPAIRS": return tarjeta(c.css, c.title, [lista(c.rows.map(function (r) { return fila(r.label, r.value, r.strong); }))]);
      case "BRANDS": return tarjeta(c.css, c.title, [el("div", "chips", c.chips.map(function (n) { return el("span", "", [n]); }))]);
      case "CREDIT": case "WARRANTY": return tarjeta(c.css, c.title, [el("div", "texto", [c.text]), c.note ? el("div", "muted nota2", [c.note]) : null]);
    }
    return null;
  }
  /** Las tarjetas encendidas, ya dibujadas: [{c, e}]. El producto estrella sin videos va en el cuadro del video. */
  function tarjetasGen(modo) {
    var sinVideos = !datos.media.length;
    return datos.cards.filter(function (c) { return c.type !== "LIVE" && !(c.type === "STAR" && sinVideos); }).map(function (c) {
      var e = tarjetaGen(c, modo);
      if (e && c.type === "OFFERS" && modo === "t1") e.classList.add("llena");
      return e ? { c: c, e: e } : null;
    }).filter(Boolean);
  }
  function marcaTexto() { return datos.tagline || datos.address || datos.phone; }

  // 2 · Oscuro: marca, hora y las listas largas a la izquierda; abajo de todo, las ofertas (o "Su compra"); el video y
  // debajo las tarjetas cortas (hasta 3; si hay más, se turnan).
  function plantilla2Gen() {
    var rf = relojYFecha();
    var dir = marcaTexto();
    var marca = tarjeta("cf", null, [logo(), el("div", "txt", [el("b", "", [datos.name]), dir ? el("small", "muted", [dir]) : null])], "marca2 sinpunto");
    var reloj = tarjeta("cf", null, [rf.reloj, rf.fecha], "reloj2 sinpunto");
    var todas = tarjetasGen("t2");
    var prod = todas.filter(function (x) { return PRODUCTOS[x.c.type]; });
    var largas = todas.filter(function (x) { return LARGAS[x.c.type]; }).map(function (x) { return x.e; });
    var cortas = todas.filter(function (x) { return !PRODUCTOS[x.c.type] && !LARGAS[x.c.type]; }).map(function (x) { return x.e; });
    // Los productos que no van en el lugar grande (destacados, si hay ofertas) se turnan abajo.
    prod.slice(1).forEach(function (x) { cortas.push(x.e); });
    var normal = prod.length ? prod[0].e : largas.length > 1 ? largas.pop() : cortas.length > 1 ? cortas.shift() : contacto();
    if (!cortas.length && largas.length) cortas.push(largas.pop());
    if (!cortas.length) cortas.push(contacto());
    var lugar = hueco(normal, false);
    partes.ceder = { cards: largas.slice(), hueco: lugar };
    var abajo = el("div", "abajo");
    cortas.forEach(function (p) { abajo.appendChild(p); });
    partes.franja = { el: abajo, base: cortas, extra: [], giro: 0, max: 3 };
    var l = letrero();
    return el("div", "T2 gen" + (l ? "" : " sinletrero"), [el("div", "izq", [marca, reloj].concat(largas, lugar)), partes.video, abajo, l]);
  }

  // 3 · Claro: el video con la marca y las ofertas (en cuadrícula) a la derecha; abajo las demás tarjetas (hasta 4; se turnan).
  function plantilla3Gen() {
    var rf = relojYFecha();
    var sub = datos.openText ? el("div", "fecha muted", [datos.openText.replace("Abierto · hasta", "Abierto hasta las").replace(":00 ", " ")]) : rf.fecha;
    var marca = tarjeta("cf", null, [logo(), el("div", "txt", [el("b", "", [datos.name]), sub]), rf.reloj], "marca3 sinpunto");
    var todas = tarjetasGen("t3");
    var prod = todas.filter(function (x) { return PRODUCTOS[x.c.type]; });
    var resto = todas.filter(function (x) { return !PRODUCTOS[x.c.type]; }).map(function (x) { return x.e; });
    prod.slice(1).forEach(function (x) { resto.push(x.e); });
    var normal = prod.length ? prod[0].e : null;
    if (!normal) {
      var larga = todas.filter(function (x) { return LARGAS[x.c.type]; })[0];
      if (larga && resto.length > 1) { resto.splice(resto.indexOf(larga.e), 1); normal = larga.e; } else normal = contacto();
    }
    if (!resto.length) resto.push(contacto());
    var der = el("div", "der", [marca].concat(hueco(normal, datos.offers.length > 0)).filter(Boolean));
    var abajo = el("div", "abajo");
    resto.forEach(function (p) { abajo.appendChild(p); });
    partes.franja = { el: abajo, base: resto, extra: [], giro: 0, max: 4 };
    var l = letrero();
    return el("div", "T3 gen" + (l ? "" : " sinletrero"), [partes.video, der, abajo, l]);
  }

  // 5 · Precios a la vista: los productos que elige el dueño con su precio en grande (hasta 8 a la vez; si hay más, se turnan).
  function plantilla5() {
    var hora5 = el("div", "hora");
    relojes.push(function (d, t) { hora5.textContent = t.n + " "; hora5.appendChild(el("small", "", [t.ap])); });
    var arriba = el("div", "arriba", [logo(), el("div", "txt", [el("b", "", [datos.name]), el("small", "", ["Precios de hoy · se actualizan solos desde la caja"])]), hora5]);
    var rej = el("div", "precios");
    var n = datos.prices.length, paginas = Math.max(1, Math.ceil(n / 8));
    partes.precios = { el: rej, pagina: 0, paginas: paginas, por: Math.ceil(n / paginas) };
    var l = letrero();
    if (!n) rej.appendChild(el("div", "vacio", ["Elige en el programa los productos que salen aquí: Pantalla para clientes → Precios a la vista."]));
    return el("div", "T5" + (l ? "" : " sinletrero"), [arriba, rej, l]);
  }
  /** Los colores de fondo de cada producto (degradados), siempre en el mismo orden. */
  function pintarPrecios(animar) {
    var p = partes.precios; if (!p || !datos.prices.length) return;
    var desde = (p.pagina % p.paginas) * p.por;
    var ver = datos.prices.slice(desde, desde + p.por);
    var n = ver.length, cols = n <= 3 ? n : n === 4 ? 2 : n <= 6 ? 3 : 4, filas = n <= 3 ? 1 : 2;
    p.el.style.gridTemplateColumns = "repeat(" + cols + ",1fr)";
    p.el.style.gridTemplateRows = "repeat(" + filas + ",1fr)";
    p.el.className = "precios" + (n <= 4 ? " pocos" : "");
    p.el.textContent = "";
    ver.forEach(function (o, k) {
      var i = desde + k, arriba;
      if (o.photo) { arriba = el("div", "pfoto"); var im = el("img"); im.alt = ""; im.src = o.photo; arriba.appendChild(im); }
      else arriba = el("div", "pemoji", [o.emoji || (o.name || "").trim().charAt(0).toUpperCase()]);
      var t = el("div", "pv g" + (i % 8) + (animar ? " aparece" : ""), [o.offer ? el("div", "tag", ["OFERTA"]) : null, arriba,
        el("div", "pie", [el("b", "", [o.name]), el("div", "p", [o.price]), o.note ? el("small", "", [o.note]) : null])]);
      p.el.appendChild(t);
    });
  }

  function pintar() {
    relojes = [];
    partes = { columnas: [], compras: [], turnos: [], huecos: [], letrero: null, franja: null, ceder: null, precios: null, video: video.caja };
    var n = datos.template;
    gen = !!datos.kind && datos.kind !== "FARMACIA";
    // Solo la plantilla 1 llena los lados del video con la imagen borrosa.
    video.caja.classList.toggle("borroso", n === 1 || !n);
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
  }

  // ---------- Su compra y el turno, en vivo ----------
  function pintarVivo() {
    var c = vivo.cart;
    var hay = !!(c && (c.lines.length || c.state === "PAID" || c.weight));
    var t1 = datos.template === 1;
    function total() { return el("div", "total", [el("span", "", ["Total"]), el("span", "", [datos.currency + " " + dinero(c.total)])]); }
    function ahorro(caja) { if (!t1 && c.covered > 0) caja.appendChild(el("div", "ahorro", ["🎉 Su seguro le ahorró " + datos.currency + " " + dinero(c.covered)])); }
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
        // En la plantilla 1 la tarjeta crece: hasta 6 productos. En las demás el lugar es fijo y se ven los que quepan.
        var lineas = c.lines, max = t1 ? 6 : 40;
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
      if (!antes) caja.classList.add("aparece");
    });
    // Mientras se ve "Su compra", lo que va en ese lugar (las ofertas) se esconde; después vuelve.
    partes.huecos.forEach(function (h) {
      if (!h.normal || !h.compra) return;
      var antes = h.normal.hidden;
      h.normal.hidden = !h.compra.hidden;
      if (antes && !h.normal.hidden) h.normal.classList.add("aparece");
    });
    partes.turnos.forEach(function (caja) {
      caja.textContent = "";
      caja.appendChild(el("h4", "", ["Ahora atendemos"]));
      caja.appendChild(el("div", "turno", ["Turno " + vivo.turn]));
      caja.hidden = !(vivo.turn > 0);
    });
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
  /** Borra de la caché lo que ya no está en la lista. */
  function limpiarCache(lista) {
    var quedan = lista.map(function (m) { return llave(m.url); });
    Object.keys(objetos).forEach(function (k) { if (quedan.indexOf(k) < 0) { try { URL.revokeObjectURL(objetos[k]); } catch (e) {} delete objetos[k]; } });
    if (!window.caches) return;
    caches.open(CACHE).then(function (c) { return c.keys().then(function (ks) { ks.forEach(function (r) { var u = new URL(r.url).pathname; if (quedan.indexOf(u) < 0) c.delete(r); }); }); }).catch(function () {});
  }

  var video = (function () {
    var caja = el("div", "video"), avance = el("i"), barra = el("div", "avance", [avance]);
    var lista = [], i = -1, actual = null, timer = null, dibujo = null, clave = "", sonido = false;
    caja.appendChild(barra);

    function bienvenida() {
      parar();
      caja.querySelectorAll(".capa,.bienvenida").forEach(function (n) { n.remove(); });
      if (!datos) return;
      var b = gen && datos.star ? estrellaGrande(datos.star) : el("div", "bienvenida", [logo(), el("b", "", [datos.name]), el("span", "", ["¡Bienvenidos!"])]);
      caja.insertBefore(b, barra);
      barra.hidden = true;
    }
    function parar() { clearTimeout(timer); clearInterval(dibujo); timer = null; dibujo = null; }
    function siguiente() {
      parar();
      if (!lista.length) { bienvenida(); return; }
      i = (i + 1) % lista.length;
      var m = lista[i];
      bajar(m.url).then(function (src) { mostrar(m, src); });
      // La que sigue se va bajando mientras tanto.
      if (lista.length > 1) bajar(lista[(i + 1) % lista.length].url);
    }
    function mostrar(m, src) {
      var capa = el("div", "capa");
      var viejo = actual;
      barra.hidden = false;
      caja.querySelectorAll(".bienvenida").forEach(function (n) { n.remove(); });
      if (m.kind === "VIDEO") {
        var fondo = el("canvas", "fondo"); fondo.width = 64; fondo.height = 36;
        var v = el("video", "frente");
        v.muted = !sonido; v.playsInline = true; v.setAttribute("playsinline", ""); v.preload = "auto";
        v.loop = lista.length === 1;
        v.src = src;
        capa.appendChild(fondo); capa.appendChild(v);
        var ctx = fondo.getContext("2d");
        dibujo = setInterval(function () {
          // El fondo borroso solo se dibuja donde se ve (plantilla 1).
          try { if (v.readyState >= 2 && caja.classList.contains("borroso")) ctx.drawImage(v, 0, 0, 64, 36); } catch (e) {}
          if (v.duration) avance.style.width = (100 * v.currentTime / v.duration) + "%";
        }, 200);
        v.onended = function () { if (!v.loop) siguiente(); };
        v.onerror = function () { timer = setTimeout(siguiente, 1500); };
        var intento = v.play();
        if (intento && intento.catch) intento.catch(function () { v.muted = true; v.play().catch(function () { timer = setTimeout(siguiente, 3000); }); });
      } else {
        var f = el("img", "fondo"), fr = el("img", "frente");
        f.alt = ""; fr.alt = ""; f.src = src; fr.src = src;
        capa.appendChild(f); capa.appendChild(fr);
        avance.style.transition = "none"; avance.style.width = "0";
        setTimeout(function () { avance.style.transition = "width " + m.seconds + "s linear"; avance.style.width = "100%"; }, 30);
        timer = setTimeout(function () { avance.style.transition = "none"; siguiente(); }, m.seconds * 1000);
        if (lista.length === 1) { clearTimeout(timer); timer = null; avance.style.transition = "none"; avance.style.width = "100%"; }
      }
      caja.insertBefore(capa, barra);
      actual = capa;
      requestAnimationFrame(function () { capa.classList.add("ver"); });
      if (viejo) setTimeout(function () { var vv = viejo.querySelector("video"); if (vv) { vv.pause(); vv.removeAttribute("src"); vv.load(); } viejo.remove(); }, 800);
    }
    return {
      caja: caja,
      cargar: function (nueva, conSonido) {
        var k = JSON.stringify(nueva) + conSonido;
        if (k === clave) return;
        clave = k; sonido = conSonido; lista = nueva; i = -1;
        limpiarCache(lista);
        if (actual) { var viejo = actual; actual = null; setTimeout(function () { viejo.remove(); }, 50); }
        siguiente();
      },
      /** Después de mover el video de lugar: que siga corriendo. */
      seguir: function () { var v = caja.querySelector(".capa.ver video"); if (v && v.paused && !v.ended) { var p = v.play(); if (p && p.catch) p.catch(function () {}); } if (!lista.length) bienvenida(); },
    };
  })();

  // ================= Pedir los datos =================
  function sinRed(si) {
    var d = stage.querySelector(".sinred");
    if (si && !d) stage.appendChild(el("div", "sinred"));
    if (!si && d) d.remove();
  }
  function pedirDatos() {
    return fetch(api("datos"), { cache: "no-store" }).then(function (r) {
      return r.json().then(function (j) {
        if (r.status === 404) { guardar(GUARDADO, null); aviso("El código cambió", (j.error || "") + " En unos segundos sale para escribirlo."); setTimeout(function () { location.replace("/tv"); }, 12000); throw "fin"; }
        if (r.status === 410) { aviso("Pantalla apagada", j.error || "La pantalla no está activa."); throw "fin"; }
        if (!r.ok) throw new Error(j.error || "HTTP " + r.status);
        $("aviso").hidden = true;
        desfase = j.now - Date.now();
        // Con "Precios a la vista" no hay video: no se baja nada.
        if (j.version !== version) { version = j.version; datos = j; gen = !!j.kind && j.kind !== "FARMACIA"; video.cargar(j.template === 5 ? [] : j.media, !!j.sound); pintar(); }
        sinRed(false);
      });
    }).catch(function (e) { if (e !== "fin") sinRed(true); });
  }
  function pedirVivo() {
    // Con la pantalla completa (plantilla 4) no se muestra la compra ni el turno: no se piden. El llamado a caja sí (sale encima de todo).
    var compra = datos && datos.template !== 4 && datos.template !== 5 && (datos.cart || datos.turns);
    if (!datos || (!compra && !datos.calls)) return Promise.resolve();
    return fetch(api("vivo"), { cache: "no-store" }).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
      if (!j) return;
      pintarLlamado(j.call || null);
      if (!compra) return;
      var antes = JSON.stringify(vivo);
      vivo = { cart: j.cart || null, turn: j.turn || 0 };
      if (JSON.stringify(vivo) !== antes) { pintarVivo(); acomodarTodo(); }
    }).catch(function () {});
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
    var partes = [el("div", "ll-pase", ["PASE A CAJA"]), el("div", "ll-num", [c.number])];
    if (c.name) partes.push(el("div", "ll-nom", [c.name]));
    partes.push(el("div", "ll-caja", [c.station || "Caja"]));
    var d = el("div", "llamado", partes);
    stage.appendChild(d);
    requestAnimationFrame(function () { d.classList.add("ver"); });
  }

  function pantalla() {
    $("entrar").hidden = true; $("pantalla").hidden = false;
    stage = $("stage");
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
