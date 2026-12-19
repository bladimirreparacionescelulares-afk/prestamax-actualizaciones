/* ¿Cómo va tu equipo?: el cliente escribe (o escanea) el código de su ticket y ve el estado y la fecha. Nada más. */
(function () {
  "use strict";
  function $(id) { return document.getElementById(id); }
  var id = (location.pathname.split("/")[2] || "").replace(/[^0-9a-z.]/g, "");
  var pidiendo = false, stream = null, detector = null;

  function mostrar(r) {
    $("negocio").textContent = r.business || "Reparaciones";
    $("cod").textContent = r.code;
    $("txt").textContent = r.status;
    $("cuando").textContent = "Actualizado el " + r.updated;
    ["p1", "p2", "p3"].forEach(function (p, i) { $(p).className = r.step >= i + 1 ? "si" : ""; });
    $("estado").className = "estado" + (r.step >= 2 ? " listo" : "");
    $("estado").hidden = false;
  }
  function buscar(codigo) {
    if (irAlEnlace(codigo)) return;
    var c = (codigo || "").trim().toUpperCase().replace(/\s+/g, "");
    if (!c) { $("error").textContent = "Escribe el código del ticket."; return; }
    if (pidiendo) return;
    pidiendo = true; $("ver").disabled = true; $("error").textContent = "";
    fetch("/v1/equipo/" + encodeURIComponent(id) + "/" + encodeURIComponent(c), { cache: "no-store" })
      .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
      .then(function (x) { if (!x.ok) throw new Error(x.j && x.j.error || "No se pudo"); mostrar(x.j); })
      .catch(function (e) { $("estado").hidden = true; $("error").textContent = e.message === "Failed to fetch" ? "Sin internet. Revisa la conexión." : e.message; })
      .then(function () { pidiendo = false; $("ver").disabled = false; });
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
    if ("BarcodeDetector" in window && navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
      try { detector = new window.BarcodeDetector({ formats: ["qr_code", "code_128", "code_39"] }); $("escanear").hidden = false; $("escanear").onclick = escanear; } catch (e) {}
    }
    var c = new URLSearchParams(location.search).get("c");
    if (c) { $("codigo").value = c.toUpperCase().slice(0, 12); buscar(c); }
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
