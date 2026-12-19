/*
 * Enlace de una orden del taller: abre el estado de esa orden sin escribir nada (equipo, estado, sus cambios y fechas).
 * Se actualiza sola cada 30 s mientras la página está a la vista (y al volver a ella); con la página escondida no pide
 * nada. Si falla la conexión, se queda con lo último que llegó y avisa abajo que está reintentando.
 */
(function () {
  "use strict";
  var CADA = 30000, REINTENTO = 15000, MIN_TOQUE = 3000;
  function $(id) { return document.getElementById(id); }
  var parts = location.pathname.split("/");
  var id = (parts[2] || "").replace(/[^0-9a-z.]/gi, "");
  var orden = (parts[3] || "").replace(/[^0-9a-z.\-]/gi, "");
  var pidiendo = false, hay = false, fin = false, fallando = false;
  var ultimoBien = 0, ultimoPedido = 0, reloj = null, segundero = null;

  function aviso(ico, txt) {
    $("cargando").hidden = true; $("estado").hidden = true;
    $("avisoIco").textContent = ico; $("avisoTxt").textContent = txt; $("aviso").hidden = false;
  }
  function historial(lista) {
    var ol = $("historial");
    while (ol.firstChild) ol.removeChild(ol.firstChild);
    (lista || []).forEach(function (h) {
      var li = document.createElement("li"), b = document.createElement("b"), s = document.createElement("span");
      b.textContent = h.status; s.textContent = h.at;
      li.appendChild(b); li.appendChild(s); ol.appendChild(li);
    });
    return ol.childNodes.length > 0;
  }
  function mostrar(r) {
    $("negocio").textContent = r.business || "Reparaciones";
    $("equipo").textContent = r.device;
    $("cod").textContent = r.code;
    $("txt").textContent = r.status;
    $("eta").textContent = r.estimated || "";
    $("filaEta").hidden = !r.estimated;
    $("cuando").textContent = r.updated;
    // El 2.º paso dice en qué va ahora ("En reparación", "Esperando repuesto"…); "En proceso" si no hay nombre.
    $("p1t").textContent = r.step === 1 && r.stepLabel ? r.stepLabel : "En proceso";
    $("p2").firstChild.textContent = r.kind === "NOT_REPAIRED" ? "Sin reparar" : "Listo";
    ["p0", "p1", "p2", "p3"].forEach(function (p, i) { $(p).className = (r.step >= i ? "si" : "") + (r.step === i ? " ahora" : ""); });
    var conHistorial = historial(r.history);
    $("pasado").hidden = !conHistorial;
    $("filaCuando").hidden = conHistorial;
    $("datos").hidden = conHistorial && !r.estimated;
    $("pasado").style.borderTop = $("datos").hidden ? "1px solid #edf1ef" : "";
    $("pasado").style.paddingTop = $("datos").hidden ? "12px" : "";
    var c = "tarjeta";
    if (r.kind === "DELIVERED") c += " entregado";
    else if (r.kind === "NOT_REPAIRED") c += " malo";
    else if (r.step >= 2) c += " listo";
    $("estado").className = c;
    document.title = r.status + " · " + r.code;
    $("cargando").hidden = true; $("aviso").hidden = true; $("estado").hidden = false;
  }
  function hace() {
    if (!ultimoBien) { $("hace").textContent = ""; return; }
    var s = Math.max(0, Math.floor((Date.now() - ultimoBien) / 1000));
    $("hace").textContent = s < 5 ? "ahora mismo" : s < 60 ? "hace " + (s - s % 5) + " s" : "hace " + Math.floor(s / 60) + " min";
  }
  function franja() {
    var a = $("aldia");
    a.className = "aldia" + (fallando ? " sin" : "") + (pidiendo ? " pide" : "");
    $("aldiaTxt").innerHTML = fallando ? "<b>Sin conexión</b> · reintentando" : "<b>Al día</b> · se actualiza sola mientras la tengas abierta";
    a.setAttribute("aria-label", (fallando ? "Sin conexión, reintentando." : "Al día.") + " Toca para actualizar ahora.");
    hace();
  }
  function visible() { return document.visibilityState !== "hidden"; }
  function programar(ms) {
    clearTimeout(reloj); reloj = null;
    if (!fin && visible()) reloj = setTimeout(cargar, ms);
  }
  function cargar() {
    if (pidiendo || fin) return;
    pidiendo = true; ultimoPedido = Date.now(); franja();
    fetch("/v1/equipo-orden/" + encodeURIComponent(id) + "/" + encodeURIComponent(orden), { cache: "no-store" })
      .then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) { return { ok: r.ok, st: r.status, j: j }; }); })
      .then(function (x) {
        if (x.ok) { mostrar(x.j); hay = true; fallando = false; ultimoBien = Date.now(); return; }
        var msg = (x.j && x.j.error) || "No se pudo consultar.";
        // El enlace ya no sirve o el negocio apagó la consulta: eso sí reemplaza la tarjeta y se deja de preguntar.
        if (x.st === 404 || x.st === 410) { fin = true; aviso(x.st === 410 ? "🔒" : "🔗", msg); return; }
        if (hay) fallando = true; else aviso(x.st === 429 ? "⏳" : "📶", msg);
      })
      .catch(function () {
        if (hay) fallando = true; else aviso("📶", "Sin internet. Revisa la conexión: lo seguimos intentando.");
      })
      .then(function () { pidiendo = false; franja(); programar(fallando || !hay ? REINTENTO : CADA); });
  }
  /** Al volver a la página (otra pestaña, pantalla apagada): pide ya si hace rato que no, y sigue el reloj. */
  function alVolver() {
    if (!visible()) { clearTimeout(reloj); reloj = null; clearInterval(segundero); segundero = null; return; }
    if (!segundero) segundero = setInterval(hace, 1000);
    if (Date.now() - ultimoPedido > MIN_TOQUE) cargar(); else if (!reloj && !pidiendo) programar(CADA);
  }
  function iniciar() {
    $("aldia").onclick = function () { if (Date.now() - ultimoPedido > MIN_TOQUE) cargar(); };
    if (!id || !orden) { aviso("🔗", "Este enlace no es válido. Revisa que esté completo o escanea otra vez el QR de tu recibo."); return; }
    document.addEventListener("visibilitychange", alVolver);
    window.addEventListener("focus", alVolver);
    window.addEventListener("pageshow", function (e) { if (e.persisted) alVolver(); });
    segundero = setInterval(hace, 1000);
    franja();
    cargar();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
