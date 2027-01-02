// Fiados de equipos: la página del cliente (sus cuotas, "Pagar mi cuota" y "Pagué por transferencia").
(function () {
  "use strict";
  var parts = location.pathname.replace(/\/+$/, "").split("/");
  var id = encodeURIComponent(parts[2] || ""), code = encodeURIComponent(parts[3] || "");
  var api = "/v1/fiado/" + id + "/" + code;
  var app = document.getElementById("app");
  var data = null, showAll = false, timer = null;

  function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
  function money(c, sym) {
    var neg = c < 0; c = Math.abs(Math.round(c));
    var whole = Math.floor(c / 100), cents = c % 100;
    var s = String(whole).replace(/\B(?=(\d{3})+(?!\d))/g, ",");
    return (neg ? "-" : "") + (sym || "RD$") + s + (cents ? "." + String(cents).padStart(2, "0") : "");
  }
  function message(text) { app.innerHTML = ""; app.appendChild(el("div", "msg", text)); }

  function load(quiet) {
    fetch(api, { cache: "no-store" }).then(function (r) {
      return r.json().then(function (j) { return { ok: r.ok, j: j }; });
    }).then(function (res) {
      if (!res.ok) { message(res.j.error || "Este enlace no es válido."); return; }
      if (quiet && data && data.version === res.j.version) return;
      data = res.j; render();
    }).catch(function () { if (!quiet) message("No hay conexión. Vuelve a intentarlo en un momento."); });
  }

  function render() {
    var d = data, sym = d.sym;
    app.innerHTML = "";
    document.title = d.business + " · Tu fiado " + d.code;
    var hero = el("div", "hero"), neg = el("div", "neg"), logo = el("div", "logo");
    if (d.logo) { var img = el("img"); img.src = d.logo; img.alt = ""; logo.appendChild(img); logo.classList.add("has"); }
    else logo.textContent = d.business.split(/\s+/).map(function (w) { return w.charAt(0); }).join("").slice(0, 2).toUpperCase();
    var nd = el("div"); nd.appendChild(el("b", null, d.business)); nd.appendChild(el("small", null, "Tu fiado " + d.code));
    neg.appendChild(logo); neg.appendChild(nd); hero.appendChild(neg); app.appendChild(hero);

    var card = el("div", "card");
    var pct = d.count ? Math.round(d.paidCount * 100 / d.count) : 100;
    var ring = el("div", "ring");
    ring.style.background = "conic-gradient(#0f7a69 0 " + pct + "%, #e6ebe9 " + pct + "% 100%)";
    var ri = el("div"); ri.appendChild(el("b", null, d.paidCount + "/" + d.count)); ri.appendChild(el("small", null, "pagadas"));
    ring.appendChild(ri); card.appendChild(ring);
    card.appendChild(el("div", "hola", "Hola " + d.firstName + " · " + d.device));
    card.appendChild(el("div", "big", money(d.owed, sym)));
    card.appendChild(el("div", "lbl", d.owed > 0 ? (d.fees > 0 ? "te falta pagar (con " + money(d.fees, sym) + " de recargo)" : "te falta pagar") : "¡ya pagaste todo!"));
    if (d.status === "ACTIVO" && d.lateDays > 0) card.appendChild(el("div", "next late", "Tu cuota está atrasada " + d.lateDays + (d.lateDays === 1 ? " día" : " días")));
    else if (d.status === "ACTIVO" && d.nextText) card.appendChild(el("div", "next", d.nextText));
    else if (d.status === "SALDADO") card.appendChild(el("div", "next done", "Fiado saldado. ¡Gracias!"));
    else if (d.status === "ANULADO") card.appendChild(el("div", "next late", "Este fiado se anuló. Pregunta en el negocio."));
    else if (d.status === "RECUPERADO") card.appendChild(el("div", "next late", "El equipo volvió al negocio. Pregunta en el negocio por lo que falta."));
    if (d.pending > 0) card.appendChild(el("div", "pend", "Tu comprobante de " + money(d.pending, sym) + " está esperando a que el negocio lo revise."));
    if (d.canPay) {
      // Con atraso: el desglose (las cuotas, el recargo y "A pagar hoy"); el botón cobra todo junto.
      var withFee = d.payFee > 0 && d.payLines;
      if (withFee) {
        var box = el("div", "due");
        d.payLines.forEach(function (l) { var r = el("div", "li"); r.appendChild(el("span", null, l.label)); r.appendChild(el("b", null, money(l.amount, sym))); box.appendChild(r); });
        var fr = el("div", "li fee"); fr.appendChild(el("span", null, d.feeLabel || "Recargo por atraso")); fr.appendChild(el("b", null, money(d.payFee, sym))); box.appendChild(fr);
        var tr0 = el("div", "li tot"); tr0.appendChild(el("b", null, "A pagar hoy")); tr0.appendChild(el("b", null, money(d.payAmount, sym))); box.appendChild(tr0);
        card.appendChild(box);
      }
      var pay = el("button", "btn", withFee ? "💳 Pagar " + money(d.payAmount, sym) : "💳 Pagar mi cuota · " + money(d.payAmount, sym));
      pay.onclick = function () {
        pay.disabled = true; pay.textContent = "Abriendo el pago…";
        fetch(api + "/pagar", { method: "POST" }).then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
          .then(function (res) { if (res.ok && res.j.url) location.href = res.j.url; else { alert(res.j.error || "No se pudo abrir el pago"); render(); } })
          .catch(function () { alert("No hay conexión"); render(); });
      };
      card.appendChild(pay);
      card.appendChild(el("div", "note", "Al pagar se anota solo en tus cuotas"));
    }
    if (d.canPayAll && d.allTotal > 0) {
      // "Pagar todo hoy": lo que falta, el descuento por saldar antes (si el negocio lo tiene) y el total.
      var all = el("div", "all");
      all.appendChild(el("h4", null, "Pagar todo hoy"));
      var l1 = el("div", "li"); l1.appendChild(el("span", null, "Lo que falta")); l1.appendChild(el("b", null, money(d.allOwed, sym))); all.appendChild(l1);
      if (d.allDiscount > 0) { var l2 = el("div", "li off"); l2.appendChild(el("span", null, "Descuento por pagar antes")); l2.appendChild(el("b", null, "−" + money(d.allDiscount, sym))); all.appendChild(l2); }
      var payAll = el("button", "btn g", "Pagar todo · " + money(d.allTotal, sym));
      payAll.onclick = function () {
        payAll.disabled = true; payAll.textContent = "Abriendo el pago…";
        fetch(api + "/pagar?todo=1", { method: "POST" }).then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
          .then(function (res) { if (res.ok && res.j.url) location.href = res.j.url; else { alert(res.j.error || "No se pudo abrir el pago"); render(); } })
          .catch(function () { alert("No hay conexión"); render(); });
      };
      all.appendChild(payAll);
      card.appendChild(all);
    }
    if (d.transfer) {
      var tr = el("button", "link", "Pagué por transferencia · subir comprobante");
      tr.onclick = transferSheet; card.appendChild(tr);
    }
    app.appendChild(card);

    var panel = el("div", "panel"); panel.appendChild(el("h3", null, "Tus cuotas"));
    var tl = el("div", "tl"), list = d.cuotas;
    var firstOpen = list.findIndex(function (c) { return c.status !== "Pagada"; });
    var from = showAll ? 0 : Math.max(0, (firstOpen < 0 ? list.length : firstOpen) - 2);
    var shown = showAll ? list : list.slice(from, from + 5);
    shown.forEach(function (c) {
      var row = el("div", "ti " + c.status);
      // "Cuota 2" arriba y la fecha abajo: así la fecha no se parte en dos líneas en el celular.
      var dd = el("span", "d"); dd.appendChild(el("b", null, "Cuota " + c.n)); dd.appendChild(el("small", null, "Vence " + c.due)); row.appendChild(dd);
      row.appendChild(el("b", null, money(c.status === "Pagada" ? c.amount : c.left, sym)));
      row.appendChild(el("span", "chip", c.status));
      tl.appendChild(row);
    });
    panel.appendChild(tl);
    if (!showAll && list.length > shown.length) {
      var more = el("button", "more", "Ver las " + list.length + " cuotas");
      more.onclick = function () { showAll = true; render(); }; panel.appendChild(more);
    }
    app.appendChild(panel);
    if (d.statement) {
      var stb = el("button", "link block", "📄 Estado de cuenta (para guardar o imprimir)");
      stb.onclick = statement; app.appendChild(stb);
    }
    if (d.whatsapp) {
      var wa = el("a", "wa", "¿Dudas? 💬 Escríbenos por WhatsApp");
      wa.href = "https://wa.me/" + d.whatsapp + "?text=" + encodeURIComponent("Hola, es sobre mi fiado " + d.code);
      wa.rel = "noopener"; wa.target = "_blank"; app.appendChild(wa);
    }
  }

  function transferSheet() {
    var d = data, sym = d.sym, photo = "";
    var dim = el("div", "dim"), sh = el("div", "sheet");
    function close() { dim.remove(); sh.remove(); }
    dim.onclick = close;
    sh.appendChild(el("div", "grip"));
    sh.appendChild(el("h2", null, "Pagué por transferencia"));
    sh.appendChild(el("p", null, "Sube la foto del comprobante. El negocio lo revisa y te confirma; mientras tanto la cuota sigue pendiente."));
    if (d.transferInfo) sh.appendChild(el("div", "info", d.transferInfo));
    var fld = el("label", "fld"); fld.appendChild(el("small", null, "¿Cuánto transferiste?"));
    var amount = el("input"); amount.inputMode = "decimal"; amount.value = String(Math.round((d.payAmount || d.nextAmount || d.owed) / 100));
    fld.appendChild(amount); sh.appendChild(fld);
    var drop = el("label", "drop", "📷 Toca para elegir la foto del comprobante");
    var file = el("input"); file.type = "file"; file.accept = "image/*"; file.hidden = true;
    drop.appendChild(file); sh.appendChild(drop);
    var err = el("div", "err"); sh.appendChild(err);
    var send = el("button", "btn", "Enviar comprobante"); send.disabled = true; sh.appendChild(send);
    file.onchange = function () {
      var f = file.files && file.files[0]; if (!f) return;
      err.textContent = ""; drop.textContent = "Subiendo la foto…"; drop.appendChild(file);
      fetch(api + "/foto", { method: "PUT", body: f }).then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
        .then(function (res) {
          if (!res.ok) { drop.textContent = "📷 Toca para elegir otra foto"; drop.appendChild(file); err.textContent = res.j.error || "No se pudo subir la foto"; return; }
          photo = res.j.photo; drop.textContent = ""; var img = el("img"); img.src = URL.createObjectURL(f); drop.appendChild(img); drop.appendChild(file); send.disabled = false;
        }).catch(function () { err.textContent = "No hay conexión"; });
    };
    send.onclick = function () {
      var v = Math.round(parseFloat(String(amount.value).replace(/[^0-9.]/g, "")) * 100);
      if (!(v > 0)) { err.textContent = "Escribe cuánto transferiste"; return; }
      send.disabled = true; send.textContent = "Enviando…";
      fetch(api + "/comprobante", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ amount: v, photo: photo }) })
        .then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); })
        .then(function (res) {
          if (!res.ok) { err.textContent = res.j.error || "No se pudo enviar"; send.disabled = false; send.textContent = "Enviar comprobante"; return; }
          sh.innerHTML = ""; sh.appendChild(el("div", "grip")); sh.appendChild(el("h2", "ok", "¡Recibido!"));
          sh.appendChild(el("p", null, "El negocio revisa tu comprobante de " + money(v, sym) + " y te confirma."));
          var ok = el("button", "btn", "Listo"); ok.onclick = function () { close(); load(false); }; sh.appendChild(ok);
        }).catch(function () { err.textContent = "No hay conexión"; send.disabled = false; send.textContent = "Enviar comprobante"; });
    };
    document.body.appendChild(dim); document.body.appendChild(sh);
  }

  // El estado de cuenta: el negocio, el cliente, lo pagado y lo que falta, las cuotas con su estado y cada pago. Se imprime o se
  // guarda en PDF desde el navegador (una hoja carta, a lo ancho).
  function statement() {
    fetch(api + "/estado", { cache: "no-store" }).then(function (r) { return r.json().then(function (j) { return { ok: r.ok, j: j }; }); }).then(function (res) {
      if (!res.ok) { alert(res.j.error || "No se pudo abrir"); return; }
      var st = res.j, sym = st.sym, d = data;
      var dim = el("div", "dim"), sh = el("div", "sheet stmt");
      function close() { dim.remove(); sh.remove(); document.body.classList.remove("printing"); }
      dim.onclick = close;
      sh.appendChild(el("div", "grip"));
      var head = el("div", "sthead"), logo = el("div", "logo");
      if (d && d.logo) { var img = el("img"); img.src = d.logo; img.alt = ""; logo.appendChild(img); logo.classList.add("has"); }
      else logo.textContent = st.business.split(/\s+/).map(function (w) { return w.charAt(0); }).join("").slice(0, 2).toUpperCase();
      var hn = el("div"); hn.appendChild(el("b", null, st.business)); hn.appendChild(el("small", null, "Fiado " + st.code + " · " + st.date));
      head.appendChild(logo); head.appendChild(hn); sh.appendChild(head);
      sh.appendChild(el("h2", null, "Estado de cuenta"));
      sh.appendChild(el("p", "who", st.clientName + " · " + st.device));
      var facts = el("div", "facts");
      [["Pagado", money(st.paid, sym)], ["Falta", money(st.owed, sym)], ["Próxima", st.nextText || "—"]].forEach(function (f) {
        var x = el("div"); x.appendChild(el("small", null, f[0])); x.appendChild(el("b", null, f[1])); facts.appendChild(x);
      });
      sh.appendChild(facts);
      function table(cols, rows) {
        var tb = el("table"), hr = el("tr");
        cols.forEach(function (c) { hr.appendChild(el("th", c[1] || null, c[0])); }); tb.appendChild(hr);
        rows.forEach(function (r) { var tr = el("tr"); r.forEach(function (v) { tr.appendChild(el("td", v[1] || null, v[0])); }); tb.appendChild(tr); });
        return tb;
      }
      // Las cuotas: todas, con lo que vale cada una y cómo está.
      if (d && d.cuotas && d.cuotas.length) {
        sh.appendChild(el("h3", null, "Cuotas"));
        sh.appendChild(table([["Cuota"], ["Vence"], ["Monto", "r"], ["Estado", "r"]], d.cuotas.map(function (c) {
          return [[String(c.n)], [c.due], [money(c.status === "Pagada" ? c.amount : c.left, sym), "r"], [c.status, "r st " + c.status]];
        })));
      }
      sh.appendChild(el("h3", null, "Pagos"));
      if (st.lines.length) sh.appendChild(table([["Fecha"], ["Detalle"], ["Monto", "r"]], st.lines.map(function (l) {
        return [[l.date], [l.detail], [money(l.amount, sym), l.amount < 0 ? "r neg" : "r"]];
      })));
      else sh.appendChild(el("div", "none", "Todavía no hay pagos."));
      sh.appendChild(el("div", "foot", st.business + " · Estado de cuenta del " + st.date + ". Ante cualquier duda, escríbenos."));
      var pr = el("button", "btn", "🖨️ Imprimir o guardar en PDF");
      pr.onclick = function () { document.body.classList.add("printing"); window.print(); setTimeout(function () { document.body.classList.remove("printing"); }, 500); };
      sh.appendChild(pr);
      var cl = el("button", "link", "Cerrar"); cl.onclick = close; sh.appendChild(cl);
      document.body.appendChild(dim); document.body.appendChild(sh);
    }).catch(function () { alert("No hay conexión"); });
  }

  load(false);
  timer = setInterval(function () { if (!document.hidden) load(true); }, 30000);
})();
