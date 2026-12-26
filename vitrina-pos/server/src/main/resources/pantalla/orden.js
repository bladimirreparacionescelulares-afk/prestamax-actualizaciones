/*
 * Enlace de una orden del taller: abre el estado de esa orden sin escribir nada (equipo, estado, sus cambios y fechas).
 *
 * Al instante: cada consulta manda la huella de lo que ya se ve (?v=…&esperar=1) y el servidor se queda esperando
 * hasta que el negocio cambie algo de la orden (o pasen 25 s). Así el cliente ve el cambio de estado en uno o dos
 * segundos, y la página pregunta menos que antes. Con la página escondida no pide nada; al volver, pide al momento.
 * Si falla la conexión, se queda con lo último que llegó, lo dice arriba ("Sin conexión") y reintenta sola.
 */
(function () {
  "use strict";
  var REINTENTO = 15000, ESPERA_429 = 60000, MIN_VUELTA = 4000, CORTE = 40000, MIN_TOQUE = 3000;
  function $(id) { return document.getElementById(id); }
  var parts = location.pathname.split("/");
  var id = (parts[2] || "").replace(/[^0-9a-z.]/gi, "");
  var orden = (parts[3] || "").replace(/[^0-9a-z.\-]/gi, "");
  var pidiendo = false, hay = false, fin = false, fallando = false;
  var version = "", antes = null, ultimoBien = 0, ultimoPedido = 0, reloj = null, segundero = null, corte = null, peticion = 0, enCurso = null;

  var SVG = {
    recibido: '<path d="M4 13l2.5-7h11L20 13"/><path d="M4 13v6h16v-6h-5l-1.5 2h-3L9 13z"/>',
    lupa: '<circle cx="11" cy="11" r="6.5"/><path d="M20 20l-4.2-4.2"/>',
    llave: '<path d="M14.7 6.3a4 4 0 0 0-5.4 5.4L3 18l3 3 6.3-6.3a4 4 0 0 0 5.4-5.4l-2.6 2.6-2.4-.6-.6-2.4z"/>',
    caja: '<path d="M3 7l9-4 9 4-9 4-9-4z"/><path d="M3 7v10l9 4 9-4V7"/><path d="M12 11v10"/>',
    reloj: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/>',
    listo: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
    no: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5v5.5M12 16.5v.01"/>',
    entregado: '<path d="M6 8h12l-1 12H7z"/><path d="M9 8a3 3 0 0 1 6 0"/>'
  };
  // El dibujito del tipo de equipo (el que se eligió al recibirlo en el taller), cuando no hay foto.
  var EQUIPO = {
    TELEFONO: '<rect x="6.5" y="2.5" width="11" height="19" rx="2.5"/><path d="M11 18.5h2"/>',
    TABLET: '<rect x="4" y="2.5" width="16" height="19" rx="2.5"/><path d="M11 18.5h2"/>',
    LAPTOP: '<rect x="4.5" y="5" width="15" height="10" rx="1.5"/><path d="M2.5 19h19l-1.5-4h-16z"/>',
    PC: '<rect x="3" y="4" width="18" height="12" rx="1.5"/><path d="M9 20h6M12 16v4"/>',
    OTRO: '<path d="M14.7 6.3a4 4 0 0 0-5.4 5.4L3 18l3 3 6.3-6.3a4 4 0 0 0 5.4-5.4l-2.6 2.6-2.4-.6-.6-2.4z"/>'
  };
  var LLAVE = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + EQUIPO.OTRO + "</svg>";
  var puesto = { logo: null, dev: null };
  function imagen(src, alt) { var i = document.createElement("img"); i.src = src; i.alt = alt; i.decoding = "async"; return i; }
  /** El logo del negocio arriba (o la llave si no tiene) y la foto del equipo (o el dibujito de su tipo). Solo si cambió. */
  function fotos(r) {
    var l = $("logo"), d = $("dev");
    if (puesto.logo !== (r.logo || "")) {
      puesto.logo = r.logo || "";
      if (puesto.logo) {
        var li = imagen(puesto.logo, r.business || "Logo");
        li.onerror = function () { l.className = "logo"; l.innerHTML = LLAVE; };
        l.className = "logo img"; l.innerHTML = ""; l.appendChild(li);
      } else { l.className = "logo"; l.innerHTML = LLAVE; }
    }
    var tipo = EQUIPO[r.deviceKind] ? r.deviceKind : "TELEFONO";
    var clave = (r.photo || "") + "|" + tipo;
    if (puesto.dev === clave) return;
    puesto.dev = clave;
    var dibujo = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="var(--c1)" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + EQUIPO[tipo] + "</svg>";
    if (r.photo) {
      var di = imagen(r.photo, "Foto de tu equipo");
      di.onerror = function () { d.className = "dev"; d.innerHTML = dibujo; d.onclick = null; };
      d.className = "dev foto"; d.innerHTML = ""; d.appendChild(di);
      d.onclick = function () { verFoto(r.photo); };
    } else { d.className = "dev"; d.innerHTML = dibujo; d.onclick = null; }
  }
  /** La foto del equipo en grande (se cierra tocando cualquier parte). */
  function verFoto(src) {
    var v = document.createElement("div");
    v.className = "verfoto"; v.setAttribute("role", "dialog"); v.setAttribute("aria-label", "Foto de tu equipo");
    v.appendChild(imagen(src, "Foto de tu equipo"));
    v.onclick = function () { v.remove(); };
    document.body.appendChild(v);
  }

  function icono(nombre) {
    return '<svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="' + (nombre === "listo" ? 2.6 : 2) +
      '" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + SVG[nombre] + "</svg>";
  }

  /** El título grande, la frase de abajo y el ícono, según el estado de la orden. */
  function cabeza(r) {
    var nombre = (r.stepLabel || "").trim(), n = nombre.toLowerCase();
    if (r.kind === "READY") return ["¡Listo!", "Tu equipo ya está listo. Puedes pasar a buscarlo.", "listo"];
    if (r.kind === "NOT_REPAIRED") return ["No se pudo reparar", "Puedes pasar a buscarlo. En el negocio te explican los detalles.", "no"];
    if (r.kind === "DELIVERED") return ["Entregado", "Ya lo entregamos. ¡Gracias por confiar en nosotros!", "entregado"];
    if (r.step === 0) return ["Recibido", "Recibimos tu equipo. Pronto empezamos a revisarlo.", "recibido"];
    var t = nombre || "En proceso";
    if (/pieza|repuesto/.test(n)) return [t, "Pedimos la pieza que necesita. Te avisamos cuando llegue.", "caja"];
    if (/aprob|presupuesto|cotiz|autoriz/.test(n)) return [t, "Esperamos tu aprobación del presupuesto para seguir.", "reloj"];
    if (r.kind === "WAIT") return [t, "Estamos esperando algo para seguir. Te avisamos en cuanto avance.", "reloj"];
    if (/diagn|revis/.test(n)) return [t, "Estamos revisando tu equipo para saber qué tiene.", "lupa"];
    if (/prueba|calidad/.test(n)) return [t, "Lo estamos probando para que te llegue bien.", "lupa"];
    return [t, "Estamos trabajando en tu equipo.", "llave"];
  }

  /** "miércoles 23 de diciembre, 4:32 p. m." → "Mié 23 dic · 4:32 p. m." (cabe en la cajita sin partirse). */
  function corto(txt) {
    var dias = { lunes: "Lun", martes: "Mar", "miércoles": "Mié", jueves: "Jue", viernes: "Vie", "sábado": "Sáb", domingo: "Dom" };
    return String(txt || "")
      .replace(/^(lunes|martes|miércoles|jueves|viernes|sábado|domingo)\b/i, function (d) { return dias[d.toLowerCase()] || d; })
      .replace(/ de (\p{L}{3})\p{L}*/u, " $1")
      .replace(/, /, " · ");
  }

  function aviso(ico, txt) {
    $("cargando").hidden = true; $("estado").hidden = true; $("btns").hidden = true;
    $("avisoIco").textContent = ico; $("avisoTxt").textContent = txt; $("aviso").hidden = false;
    $("titulo").textContent = "¿Cómo va tu equipo?"; $("frase").textContent = ""; $("ico").innerHTML = icono("llave");
  }

  function historial(lista, animar) {
    var ol = $("historial"), ahora = false;
    while (ol.firstChild) ol.removeChild(ol.firstChild);
    (lista || []).forEach(function (h, i) {
      var li = document.createElement("li"), dot = document.createElement("i"), d = document.createElement("div");
      var b = document.createElement("b"), s = document.createElement("small");
      b.textContent = h.status; s.textContent = h.at;
      d.appendChild(b); d.appendChild(s); li.appendChild(dot); li.appendChild(d);
      // Una novedad del taller: su texto (solo texto, en dos líneas como mucho). El estado de ahora sigue resaltado.
      if (h.text) {
        var p = document.createElement("p");
        p.textContent = h.text;
        d.appendChild(p); li.classList.add("nov");
      } else if (!ahora) { ahora = true; li.classList.add("act"); }
      if (animar && i === 0) li.classList.add("nuevo");
      ol.appendChild(li);
    });
    return ol.childNodes.length > 0;
  }

  /** Las iniciales de quien mandó la novedad ("Bladimir" → "BL"). */
  function iniciales(nombre) {
    var p = String(nombre || "").trim().split(/\s+/).filter(Boolean);
    if (!p.length) return "💬";
    return (p.length > 1 ? p[0].charAt(0) + p[1].charAt(0) : p[0].slice(0, 2)).toUpperCase();
  }

  /** "Mensaje del taller": la última novedad, quién la mandó y cuándo (solo si la orden tiene). Todo como texto. */
  function mensaje(n, animar) {
    var m = $("msj");
    m.hidden = !n;
    $("cuandoTxt").textContent = n ? "Última novedad" : "Último cambio";
    if (!n) return;
    // "hoy 3:20 p. m." sin partirse en dos renglones.
    var cuando = String(n.at || "").replace(/ ([ap])\. m\./, "\u00a0$1.\u00a0m.");
    if (n.by) cuando = cuando.charAt(0).toLowerCase() + cuando.slice(1);
    $("msjAva").textContent = iniciales(n.by);
    $("msjQuien").textContent = [n.by, n.role, cuando].filter(Boolean).join(" · ");
    $("msjNuevo").hidden = !n.fresh;
    $("msjTxt").textContent = n.text || "";
    if (animar) { m.classList.remove("nuevo"); void m.offsetWidth; m.classList.add("nuevo"); }
  }

  function boton(href, txt, cls) {
    var a = document.createElement("a");
    a.className = "btn" + (cls ? " " + cls : ""); a.href = href; a.textContent = txt;
    if (/^https?:/.test(href)) { a.target = "_blank"; a.rel = "noopener noreferrer"; }
    return a;
  }
  function botones(r) {
    var b = $("btns");
    while (b.firstChild) b.removeChild(b.firstChild);
    var listo = r.kind === "READY" || r.kind === "NOT_REPAIRED";
    var llegar = r.mapUrl && /^(https?:|geo:)/.test(r.mapUrl) ? boton(r.mapUrl, "📍 Cómo llegar") : null;
    var llamar = r.phone ? boton("tel:" + r.phone, "📞 Llamar") : null;
    var wa = r.whatsapp ? boton("https://wa.me/" + r.whatsapp + "?text=" + encodeURIComponent("Hola, pregunto por mi equipo " + r.code + "."), "💬 WhatsApp", "wa") : null;
    var otros = (listo ? [llegar, llamar] : [llamar, llegar]).filter(Boolean);
    var lista = wa ? otros.slice(0, 1).concat([wa]) : otros.slice(0, 2);
    if (r.kind === "DELIVERED") lista = wa ? [wa] : lista.slice(0, 1);
    lista.forEach(function (x) { b.appendChild(x); });
    b.hidden = lista.length === 0;
  }

  function confeti() {
    var c = $("confeti"), colores = ["#ffd54a", "#ffffff", "#9df5c2"];
    while (c.firstChild) c.removeChild(c.firstChild);
    for (var i = 0; i < 26; i++) {
      var p = document.createElement("b");
      p.style.left = Math.round(Math.random() * 100) + "%";
      p.style.background = colores[i % 3];
      p.style.animationDelay = (Math.random() * 0.9).toFixed(2) + "s";
      p.style.transform = "rotate(" + Math.round(Math.random() * 180) + "deg)";
      c.appendChild(p);
    }
    setTimeout(function () { while (c.firstChild) c.removeChild(c.firstChild); }, 4000);
  }

  function mostrar(r) {
    var cambio = !!antes && (antes.kind !== r.kind || antes.step !== r.step || antes.stepLabel !== r.stepLabel || antes.status !== r.status);
    var h = cabeza(r);
    $("raiz").className = "k-" + (r.step === 0 && r.kind !== "WAIT" ? "WORK" : r.kind);
    $("tema").setAttribute("content", getComputedStyle($("raiz")).getPropertyValue("--c2").trim() || "#26318a");
    $("negocio").textContent = r.business || "Reparaciones";
    $("titulo").textContent = h[0];
    $("frase").textContent = h[1];
    $("ico").innerHTML = icono(h[2]);
    fotos(r);
    $("equipo").textContent = r.device;
    $("tipo").textContent = r.deviceType || "";
    $("tipo").hidden = !r.deviceType;
    $("cod").textContent = r.code;
    // El 2.º paso dice en qué va ahora ("En diagnóstico", "Esperando pieza"…).
    $("p1t").textContent = r.step === 1 ? (r.stepLabel || "En proceso") : r.step > 1 ? "Reparación" : "En proceso";
    $("p2t").textContent = r.kind === "NOT_REPAIRED" ? "Sin reparar" : "Listo";
    ["p0", "p1", "p2", "p3"].forEach(function (p, i) {
      var ahora = r.step === i, fin_ = ahora && (r.kind === "READY" || r.kind === "NOT_REPAIRED" || r.kind === "DELIVERED");
      $(p).className = "paso" + (r.step >= i ? " si" : "") + (ahora ? " ahora" : "") + (ahora && !fin_ && i > 0 ? " va" : "");
    });
    $("barra").style.width = (Math.min(r.step, 3) * 25) + "%";
    $("eta").textContent = corto(r.estimated);
    $("cajaEta").hidden = !r.estimated;
    $("cajas").className = "cajas" + (r.estimated ? "" : " una");
    $("cuando").textContent = r.history && r.history.length ? r.history[0].at : corto(r.updated);
    var otroMensaje = !!antes && !!r.news && (!antes.news || antes.news.text !== r.news.text || antes.news.at !== r.news.at);
    mensaje(r.news || null, otroMensaje);
    $("pasado").hidden = !historial(r.history, cambio || otroMensaje);
    botones(r);
    document.title = h[0] + " · " + r.code;
    $("cargando").hidden = true; $("aviso").hidden = true; $("estado").hidden = false;
    if (cambio) {
      var c = $("cabeza"); c.classList.remove("salta"); void c.offsetWidth; c.classList.add("salta");
      if (navigator.vibrate) { try { navigator.vibrate(r.kind === "READY" ? [90, 60, 90] : 80); } catch (e) { /* sin vibración */ } }
    }
    if (r.kind === "READY" && (cambio || !antes)) confeti();
    antes = r;
  }

  function hace() {
    if (!ultimoBien) { $("hace").textContent = ""; return; }
    var s = Math.max(0, Math.floor((Date.now() - ultimoBien) / 1000));
    $("hace").textContent = fallando ? "Sin conexión · reintentando" :
      s < 5 ? "Actualizado ahora mismo" : s < 60 ? "Actualizado hace " + (s - s % 5) + " s" : "Actualizado hace " + Math.floor(s / 60) + " min";
  }
  function franja() {
    var v = $("vivo");
    v.hidden = !hay || fin;
    v.className = "vivo" + (fallando ? " sin" : "");
    $("vivoTxt").textContent = fallando ? "Sin conexión" : "En vivo";
    v.setAttribute("aria-label", (fallando ? "Sin conexión, reintentando." : "En vivo: se actualiza sola.") + " Toca para actualizar ahora.");
    hace();
  }
  function visible() { return document.visibilityState !== "hidden"; }
  function programar(ms) {
    clearTimeout(reloj); reloj = null;
    if (!fin && visible()) reloj = setTimeout(function () { cargar(true); }, ms);
  }

  /** Pide el estado; con [esperar] (y algo ya mostrado) el servidor contesta cuando cambie o a los 25 s. */
  function cargar(esperar) {
    if (fin) return;
    var mia = ++peticion, inicio = Date.now();
    pidiendo = true; ultimoPedido = inicio;
    var q = esperar && version ? "?v=" + encodeURIComponent(version) + "&esperar=1" : "";
    var ctl = window.AbortController ? new AbortController() : null;
    // Una sola consulta a la vez: la que estaba esperando se suelta (al volver a la página o al tocar "En vivo").
    if (enCurso) { try { enCurso.abort(); } catch (e) { /* ya terminó */ } }
    enCurso = ctl;
    clearTimeout(corte);
    if (ctl) corte = setTimeout(function () { ctl.abort(); }, CORTE);
    fetch("/v1/equipo-orden/" + encodeURIComponent(id) + "/" + encodeURIComponent(orden) + q, { cache: "no-store", signal: ctl ? ctl.signal : undefined })
      .then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) { return { ok: r.ok, st: r.status, j: j }; }); })
      .then(function (x) {
        if (mia !== peticion) return null;
        if (x.ok) {
          var igual = x.j.version && x.j.version === version;
          if (!igual) mostrar(x.j);
          version = x.j.version || "";
          hay = true; fallando = false; ultimoBien = Date.now();
          // Contestó "sigue igual" muy rápido (servidor lleno o de antes): espera un poco para no preguntar sin parar.
          return igual && Date.now() - inicio < 2000 ? MIN_VUELTA * 3 : 0;
        }
        var msg = (x.j && x.j.error) || "No se pudo consultar.";
        // El enlace ya no sirve o el negocio apagó la consulta: eso sí reemplaza la tarjeta y se deja de preguntar.
        if (x.st === 404 || x.st === 410) { fin = true; aviso(x.st === 410 ? "🔒" : "🔗", msg); return null; }
        if (hay) fallando = true; else aviso(x.st === 429 ? "⏳" : "📶", msg);
        return x.st === 429 ? ESPERA_429 : REINTENTO;
      })
      .catch(function () {
        if (mia !== peticion) return null;
        if (!visible()) return null;
        if (hay) fallando = true; else aviso("📶", "Sin internet. Revisa la conexión: lo seguimos intentando.");
        return REINTENTO;
      })
      .then(function (ms) {
        if (mia !== peticion) return;
        clearTimeout(corte);
        pidiendo = false; franja();
        if (ms !== null) programar(ms);
      });
  }

  /** Al volver a la página (otra pestaña, pantalla apagada): pide ya y sigue esperando cambios. */
  function alVolver() {
    if (!visible()) { clearTimeout(reloj); reloj = null; clearInterval(segundero); segundero = null; return; }
    if (!segundero) segundero = setInterval(hace, 1000);
    if (!pidiendo || Date.now() - ultimoPedido > MIN_TOQUE) cargar(false);
  }
  function iniciar() {
    $("ico").innerHTML = icono("llave");
    $("vivo").onclick = function () { if (Date.now() - ultimoPedido > MIN_TOQUE || fallando) cargar(false); };
    if (!id || !orden) { aviso("🔗", "Este enlace no es válido. Revisa que esté completo o escanea otra vez el QR de tu recibo."); return; }
    document.addEventListener("visibilitychange", alVolver);
    window.addEventListener("pageshow", function (e) { if (e.persisted) alVolver(); });
    segundero = setInterval(hace, 1000);
    cargar(false);
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
