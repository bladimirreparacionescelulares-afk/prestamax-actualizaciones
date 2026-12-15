/* Enlace de una orden del taller: abre el estado de esa orden sin escribir nada (equipo, estado y fechas). */
(function () {
  "use strict";
  function $(id) { return document.getElementById(id); }
  var parts = location.pathname.split("/");
  var id = (parts[2] || "").replace(/[^0-9a-z.]/gi, "");
  var orden = (parts[3] || "").replace(/[^0-9a-z.\-]/gi, "");
  var pidiendo = false;

  function aviso(ico, txt) {
    $("cargando").hidden = true; $("estado").hidden = true;
    $("avisoIco").textContent = ico; $("avisoTxt").textContent = txt; $("aviso").hidden = false;
  }
  function mostrar(r) {
    $("negocio").textContent = r.business || "Reparaciones";
    $("equipo").textContent = r.device;
    $("cod").textContent = r.code;
    $("txt").textContent = r.status;
    $("eta").textContent = r.estimated || "";
    $("filaEta").hidden = !r.estimated;
    $("cuando").textContent = r.updated;
    ["p0", "p1", "p2", "p3"].forEach(function (p, i) { $(p).className = r.step >= i ? "si" : ""; });
    var c = "tarjeta";
    if (r.kind === "DELIVERED") c += " entregado";
    else if (r.kind === "NOT_REPAIRED") c += " malo";
    else if (r.step >= 2) c += " listo";
    $("estado").className = c;
    $("cargando").hidden = true; $("aviso").hidden = true; $("estado").hidden = false;
  }
  function cargar() {
    if (pidiendo) return;
    pidiendo = true; $("otra").disabled = true;
    fetch("/v1/equipo-orden/" + encodeURIComponent(id) + "/" + encodeURIComponent(orden), { cache: "no-store" })
      .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, st: r.status, j: j }; }); })
      .then(function (x) {
        if (x.ok) { mostrar(x.j); return; }
        var msg = (x.j && x.j.error) || "No se pudo consultar.";
        aviso(x.st === 410 ? "🔒" : x.st === 429 ? "⏳" : "🔗", msg);
      })
      .catch(function () { aviso("📶", "Sin internet. Revisa la conexión y vuelve a abrir el enlace."); })
      .then(function () { pidiendo = false; $("otra").disabled = false; });
  }
  function iniciar() {
    $("otra").onclick = cargar;
    if (!id || !orden) { aviso("🔗", "Este enlace no es válido. Revisa que esté completo o escanea otra vez el QR de tu recibo."); return; }
    cargar();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", iniciar); else iniciar();
})();
