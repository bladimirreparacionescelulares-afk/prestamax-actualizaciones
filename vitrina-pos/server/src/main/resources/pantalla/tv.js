/* Pantalla para los clientes (farmacia). Sin nada de afuera: la página pide sus datos a /v1/tv/… con su clave. */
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
  var token = "", negocio = "", clave = "";
  var datos = null, version = "", desfase = 0, vivo = { cart: null, turn: 0 };
  var stage, raiz, partes = {};

  function api(ruta) { return "/v1/tv/" + negocio + "/" + ruta + "?k=" + encodeURIComponent(clave); }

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

  /** [modo]: "largo" (columna ancha), "corto" (sin los :00) o "linea" (una línea por fila, para la franja). */
  function horario(modo) {
    if (!datos.hours.length) return null;
    function sinCeros(v) { return v.replace(/:00/g, ""); }
    var kids = datos.hours.map(function (h) {
      if (modo === "linea") return el("div", "linea3", [(h.short || h.label) + ": " + sinCeros(h.value)]);
      return fila(h.label, modo === "corto" ? sinCeros(h.value) : h.value);
    });
    var estado = modo === "linea" ? (datos.open ? "Abierto ahora" : "Cerrado ahora") : datos.openText;
    if (datos.openText) kids.push(el("div", "estado" + (datos.open ? "" : " cerrado"), ["● " + estado]));
    return tarjeta("ch", "Horario", kids);
  }
  function seguros(titulo) {
    if (!datos.insurers.length) return null;
    return tarjeta("cs", titulo, [el("div", "chips", datos.insurers.map(function (n) { return el("span", "", [n]); }))]);
  }
  function servicios() {
    if (!datos.services.length) return null;
    return tarjeta("cv", "Servicios", datos.services.map(function (s) {
      return fila(s.label, s.value, s.strong);
    }));
  }
  function ofertas() {
    if (!datos.offers.length) return null;
    return tarjeta("co", "Ofertas de la semana", datos.offers.map(function (o) {
      var img = null;
      if (o.photo) { img = el("img"); img.alt = ""; img.src = o.photo; }
      return el("div", "oferta", [img, el("span", "", [o.name]), el("b", "", [o.price])]);
    }));
  }
  function farmaceutico() {
    if (!datos.pharmacist) return null;
    return tarjeta("cf", "Farmacéutico de turno", [el("div", "persona", [datos.pharmacist]), el("div", "muted", ["Consúltele sus dudas"])]);
  }
  function qrImg(tam) { var q = el("div", "qr"); q.style.width = tam + "px"; q.style.height = tam + "px"; var i = el("img"); i.alt = "QR de WhatsApp"; i.src = datos.qr; q.appendChild(i); return q; }
  function domicilio(tam, titulo) {
    if (!datos.qr) return null;
    var c = tarjeta("cd", null, [el("div", "domicilio", [qrImg(tam), el("div", "", [el("b", "", [titulo]), el("small", "muted", ["Escanea y pide por WhatsApp"]), el("small", "muted", [datos.whatsapp])])])]);
    return c;
  }
  function domicilioGrande() {
    if (!datos.qr) return null;
    return tarjeta("cd", "A domicilio", [qrImg(118), el("div", "", ["WhatsApp " + datos.whatsapp])], "domicilio2");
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
  /** En la franja: los seguros que no caben se resumen en "+N". */
  function recortarChips() {
    if (!partes.franja) return;
    partes.franja.el.querySelectorAll(".cs").forEach(function (card) {
      var chips = card.querySelector(".chips"); if (!chips) return;
      var mas = chips.querySelector(".mas"); if (mas) mas.remove();
      var lista = Array.prototype.slice.call(chips.children);
      lista.forEach(function (c) { c.style.display = ""; });
      var ocultos = 0;
      while (card.scrollHeight > card.clientHeight + 1 && ocultos < lista.length - 1) {
        lista[lista.length - 1 - ocultos].style.display = "none"; ocultos++;
        mas = chips.querySelector(".mas") || chips.appendChild(el("span", "mas"));
        mas.textContent = "+" + ocultos;
      }
    });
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
  function acomodarTodo() { partes.columnas.forEach(acomodar); acomodarFranja(); recortarChips(); }
  function girar() {
    partes.columnas.forEach(function (c) { if (c.sobra) { c.giro++; acomodar(c); c.lista.forEach(function (p) { if (p.style.display !== "none") p.classList.add("aparece"); }); } });
    if (partes.franja && partes.franja.extra.length > 0) { partes.franja.giro++; acomodarFranja(true); recortarChips(); }
  }
  // Plantilla 3: la franja muestra el nombre y hasta 4 tarjetas; si hay más, se turnan.
  function acomodarFranja(animar) {
    var f = partes.franja; if (!f) return;
    var todas = f.base.concat(f.extra).filter(function (p) { return !p.hidden; });
    var max = 4;
    var g = todas.length > max ? f.giro % todas.length : 0;
    var ver = todas.length > max ? todas.slice(g).concat(todas.slice(0, g)).slice(0, max) : todas;
    todas.forEach(function (p) { p.style.display = "none"; });
    // Se mantiene el orden original para que no salten de lugar.
    todas.forEach(function (p) { if (ver.indexOf(p) >= 0) { p.style.display = ""; f.el.appendChild(p); if (animar) p.classList.add("aparece"); } });
  }

  // ---------- Plantillas ----------
  function plantilla1() {
    var reloj = el("b"), fecha = el("span");
    relojes.push(function (d, t) { reloj.textContent = t.n + " " + t.ap; fecha.textContent = fechaLarga(d, true); });
    var dir = [datos.address, datos.phone].filter(Boolean).join(" · ");
    var arriba = el("div", "arriba", [logo(), el("div", "", [el("div", "nombre", [datos.name]), dir ? el("div", "dir", [dir]) : null]), el("div", "hora", [reloj, fecha])]);
    var col = columna("col", [
      datos.cart ? cajaCompra() : null, datos.turns ? cajaTurno() : null, horario("largo"), seguros("Aceptamos su seguro"), servicios(), ofertas(), farmaceutico(),
      domicilio(74, "Servicio a domicilio"),
    ]);
    var l = letrero();
    return el("div", "T1" + (l ? "" : " sinletrero"), [arriba, el("div", "izq", [partes.video]), col, l]);
  }

  function plantilla2() {
    var reloj = el("b"), fecha = el("span");
    relojes.push(function (d, t) { reloj.textContent = t.n; fecha.textContent = t.ap + " · " + fechaCorta(d); });
    var marca = tarjeta("cf", null, [logo(), el("b", "", [datos.name])], "marca2 sinpunto fija");
    var relojC = tarjeta("cf", null, [reloj, fecha], "reloj sinpunto fija");
    var izq = columna("col", [marca, relojC, datos.turns ? cajaTurno() : null, horario("corto"), farmaceutico()]);
    var der = columna("col", [datos.cart ? cajaCompra() : null, seguros("Aceptamos su seguro"), servicios(), ofertas(), domicilioGrande()]);
    var l = letrero();
    return el("div", "T2" + (l ? "" : " sinletrero"), [izq, el("div", "centro", [partes.video]), der, l]);
  }

  function plantilla3() {
    var reloj = el("div", "hora"), fecha = el("div", "fecha");
    relojes.push(function (d, t) { reloj.textContent = t.n + " "; reloj.appendChild(el("small", "", [t.ap])); fecha.textContent = fechaLarga(d, false); });
    var marca = tarjeta("cf", null, [el("div", "fila3", [logo(), el("b", "", [datos.name])]), reloj, fecha], "marca3 sinpunto");
    var base = [horario("linea"), seguros("Seguros"), servicios(), domicilio(88, "A domicilio")].filter(Boolean);
    var extra = [ofertas(), farmaceutico()].filter(Boolean);
    if (datos.turns) extra.unshift(cajaTurno());
    var franja = el("div", "franja", [marca]);
    base.concat(extra).forEach(function (p) { franja.appendChild(p); });
    partes.franja = { el: franja, base: base, extra: extra, giro: 0 };
    var arriba = el("div", "arriba3", [partes.video, datos.cart ? cajaCompra("encima") : null]);
    var l = letrero();
    return el("div", "T3" + (l ? " conletrero" : ""), [arriba, franja, l]);
  }

  function pintar() {
    relojes = [];
    partes = { columnas: [], compras: [], turnos: [], letrero: null, franja: null, video: video.caja };
    var t = datos.template === 2 ? plantilla2() : datos.template === 3 ? plantilla3() : plantilla1();
    // El video sigue donde iba (se mueve en el mismo momento para que no se pause).
    stage.textContent = "";
    stage.appendChild(t);
    raiz = t;
    tic();
    pintarVivo();
    acomodarTodo();
    correrLetrero();
    video.seguir();
  }

  // ---------- Su compra y el turno, en vivo ----------
  function pintarVivo() {
    var c = vivo.cart;
    partes.compras.forEach(function (caja) {
      var antes = !caja.hidden;
      caja.textContent = "";
      caja.appendChild(el("h4", "", ["Su compra"]));
      if (!c || (!c.lines.length && c.state !== "PAID")) { caja.hidden = true; return; }
      if (c.state === "PAID") {
        caja.appendChild(el("div", "gracias", ["¡Gracias por su compra!"]));
        caja.appendChild(el("div", "total", [el("span", "", ["Total"]), el("span", "", [datos.currency + " " + dinero(c.total)])]));
      } else {
        var lineas = c.lines, max = 6;
        if (lineas.length > max) { caja.appendChild(el("div", "mas muted", ["+ " + (lineas.length - max) + " productos más"])); lineas = lineas.slice(-max); }
        lineas.forEach(function (l) { caja.appendChild(el("div", "linea", [el("span", "", [l.name + (cant(l.qty) !== 1 ? " x" + cant(l.qty) : "")]), el("span", "", [dinero(l.amount)])])); });
        if (c.discount > 0) caja.appendChild(el("div", "linea cubre", [el("span", "", ["Descuento"]), el("span", "", ["-" + dinero(c.discount)])]));
        if (c.covered > 0) caja.appendChild(el("div", "linea cubre", [el("span", "", ["Cubre " + (c.insurer || "el seguro")]), el("span", "", ["-" + dinero(c.covered)])]));
        caja.appendChild(el("div", "total", [el("span", "", ["Total"]), el("span", "", [datos.currency + " " + dinero(c.total)])]));
      }
      caja.hidden = false;
      if (!antes) caja.classList.add("aparece");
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
      var b = el("div", "bienvenida", [logo(), el("b", "", [datos.name]), el("span", "", ["¡Bienvenidos!"])]);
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
          try { if (v.readyState >= 2) ctx.drawImage(v, 0, 0, 64, 36); } catch (e) {}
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
        if (j.version !== version) { version = j.version; datos = j; video.cargar(j.media, !!j.sound); pintar(); }
        sinRed(false);
      });
    }).catch(function (e) { if (e !== "fin") sinRed(true); });
  }
  function pedirVivo() {
    if (!datos || (!datos.cart && !datos.turns)) return Promise.resolve();
    return fetch(api("vivo"), { cache: "no-store" }).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
      if (!j) return;
      var antes = JSON.stringify(vivo);
      vivo = { cart: j.cart || null, turn: j.turn || 0 };
      if (JSON.stringify(vivo) !== antes) { pintarVivo(); acomodarTodo(); }
    }).catch(function () {});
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
    var m = /^(\d+)\.([a-z0-9]{8,64})$/.exec(t);
    if (!m) { location.replace("/tv"); return; }
    token = t; negocio = m[1]; clave = m[2];
    guardar(GUARDADO, token);
    if (location.hash.slice(1) !== token) history.replaceState(null, "", "/tv/ver#" + token);
    pantalla();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
