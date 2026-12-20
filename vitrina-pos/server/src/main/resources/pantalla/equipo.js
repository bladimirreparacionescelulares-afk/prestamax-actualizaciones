/*
 * ¿Cómo va tu equipo?: el cliente escribe (o escanea) el código de su ticket y ve el estado, sus cambios y las fechas.
 * Nada más. No se refresca sola con un reloj (cada consulta gasta el límite estricto de los códigos escritos): vuelve
 * a pedir al volver a la página o al tocar "Al día".
 */
(function () {
  "use strict";
  function $(id) { return document.getElementById(id); }
  var id = (location.pathname.split("/")[2] || "").replace(/[^0-9a-z.]/g, "");
  var pidiendo = false, stream = null, detector = null, actual = "", ultimoBien = 0, ultimoPedido = 0;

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
  function hace() {
    if (!ultimoBien) { $("hace").textContent = ""; return; }
    var s = Math.max(0, Math.floor((Date.now() - ultimoBien) / 1000));
    $("hace").textContent = s < 5 ? "ahora mismo" : s < 60 ? "hace " + (s - s % 5) + " s" : "hace " + Math.floor(s / 60) + " min";
  }
  function mostrar(r) {
    $("negocio").textContent = r.business || "Reparaciones";
    $("cod").textContent = r.code;
    $("txt").textContent = r.status;
    $("cuando").textContent = "Actualizado el " + r.updated;
    // El 1.er paso dice en qué va ahora ("En reparación", "Esperando repuesto"…); "En proceso" si no hay nombre.
    $("p1t").textContent = r.step === 1 && r.stepLabel ? r.stepLabel : "En proceso";
    ["p1", "p2", "p3"].forEach(function (p, i) { $(p).className = (r.step >= i + 1 ? "si" : "") + (r.step === i + 1 ? " ahora" : ""); });
    $("pasado").hidden = !historial(r.history);
    // Sin reparar va en rojo (como en la página de la orden), no en verde de "listo".
    $("p2").firstChild.textContent = r.kind === "NOT_REPAIRED" ? "Sin reparar" : "Listo";
    $("estado").className = "estado" + (r.kind === "NOT_REPAIRED" ? " malo" : r.step >= 2 ? " listo" : "");
    $("estado").hidden = false;
    actual = r.code; ultimoBien = Date.now(); hace();
  }
  function buscar(codigo) {
    if (irAlEnlace(codigo)) return;
    var c = (codigo || "").trim().toUpperCase().replace(/\s+/g, "");
    if (!c) { $("error").textContent = "Escribe el código del ticket."; return; }
    if (pidiendo) return;
    pidiendo = true; ultimoPedido = Date.now(); $("ver").disabled = true; $("aldia").disabled = true; $("error").textContent = "";
    fetch("/v1/equipo/" + encodeURIComponent(id) + "/" + encodeURIComponent(c), { cache: "no-store" })
      .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
      .then(function (x) { if (!x.ok) throw new Error(x.j && x.j.error || "No se pudo"); mostrar(x.j); })
      .catch(function (e) { if (c !== actual) $("estado").hidden = true; $("error").textContent = e.message === "Failed to fetch" ? "Sin internet. Revisa la conexión." : e.message; })
      .then(function () { pidiendo = false; $("ver").disabled = false; $("aldia").disabled = false; });
  }
  /** El QR nuevo del recibo es el enlace de la orden: se abre directo. */
  function irAlEnlace(t) {
    var m = /\/equipo\/[0-9]+\.[0-9a-f]+\/REP-?[0-9]+\.[0-9a-f]+/i.exec(t || "");
    if (!m) return false;
    location.href = m[0];
    return true;
  }
  function parar() {
    if (stream) stream.getTracks().forEach(function (t) { t.stop(); });
    stream = null; $("camara").hidden = true;
  }
  function escanear() {
    if (stream) { parar(); return; }
    navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } }).then(function (s) {
      stream = s; var v = $("camara"); v.srcObject = s; v.hidden = false; v.play();
      (function mirar() {
        if (!stream) return;
        detector.detect(v).then(function (codes) {
          var t = codes && codes[0] && codes[0].rawValue;
          if (t && irAlEnlace(t)) { parar(); return; }
          if (t) { parar(); $("codigo").value = t.trim().toUpperCase().slice(0, 12); buscar(t); } else setTimeout(mirar, 300);
        }).catch(function () { setTimeout(mirar, 500); });
      })();
    }).catch(function () { $("error").textContent = "No se pudo abrir la cámara. Escribe el código."; });
  }
  function iniciar() {
    $("forma").onsubmit = function (ev) { ev.preventDefault(); buscar($("codigo").value); };
    $("aldia").onclick = function () { if (actual && Date.now() - ultimoPedido > 3000) buscar(actual); };
    // Al volver a la página (otra pestaña, pantalla apagada) se mira otra vez la orden que se estaba viendo.
    document.addEventListener("visibilitychange", function () {
      if (document.visibilityState === "visible" && actual && !$("estado").hidden && Date.now() - ultimoPedido > 30000) buscar(actual);
    });
    setInterval(hace, 1000);
    if ("BarcodeDetector" in window && navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
      try { detector = new window.BarcodeDetector({ formats: ["qr_code", "code_128", "code_39"] }); $("escanear").hidden = false; $("escanear").onclick = escanear; } catch (e) {}
    }
    var c = new URLSearchParams(location.search).get("c");
    if (c) { $("codigo").value = c.toUpperCase().slice(0, 12); buscar(c); }
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
