// Panel administrativo de Vitrina POS. Usa la API /admin/v1 del mismo servidor con la clave del panel.
"use strict";

const KEY = "vitrina.panel.clave";
const DAY = 86400000;
const MODULES = {
  ventas: "Ventas y caja", inventario: "Inventario", taller: "Taller", imei: "IMEI y serie", variantes: "Variantes",
  cotizaciones: "Cotizaciones", etiquetas: "Etiquetas", facturacion: "Facturación electrónica", actividad: "Actividad", multiequipo: "Varios equipos", spa: "Centro de masajes", carwash: "Lavadero",
  farmacia: "Farmacia", seguros: "Seguros (ARS)", pedido: "Pedido sugerido", reservas: "Reservas en línea", membresias: "Membresías",
  pantalla: "Pantalla de turnos", comisiones: "Comisiones",
};
const MOD_DESC = {
  inventario: "Compras, conteos, mermas y transferencias", taller: "Órdenes de reparación y garantía", imei: "Control por número de serie",
  variantes: "Tallas, colores y modelos", cotizaciones: "Cotizaciones que se vuelven venta", etiquetas: "Etiquetas con código de barras",
  facturacion: "e-CF ante la DGII desde la nube", actividad: "Quién hizo qué y cuándo", multiequipo: "Varias cajas y celulares a la vez",
  spa: "Paquetes, agenda y terapeutas", carwash: "Turnos con ticket, bahías, lavadores, reservas y pantalla de turnos",
  farmacia: "Lotes y vencimientos, equivalentes y libro de controlados", pedido: "Lo que hace falta pedir al proveedor",
  reservas: "El cliente reserva desde su celular", membresias: "Planes mensuales para clientes", pantalla: "Turnos en la TV del local", comisiones: "Comisiones de terapeutas", seguros: "Ventas con seguro, reclamaciones a las ARS, pagos y glosas",
};
const TYPES = { PHONES: "Celulares", REPAIR: "Taller", COLMADO: "Colmado", SUPER: "Supermercado", HARDWARE: "Ferretería", CLOTHES: "Ropa y calzado", PHARMACY: "Farmacia", SPA: "Centro de masajes", CARWASH: "Lavadero", OTHER: "Otro" };
const STATES = { TRIAL: "Prueba", ACTIVE: "Al día", GRACE: "Pago pendiente", READ_ONLY: "Vencido", SUSPENDED: "Suspendido" };
const ENVS = { TEST: "Pruebas", CERT: "Certificación", PROD: "Producción" };

const PLAN_KINDS = { GENERAL: "Generales", PHARMACY: "Farmacia", CARWASH: "Lavadero", SPA: "Masajes" };
/** Módulos de un tipo de negocio (los demás son generales). */
const MOD_KIND = { farmacia: ["PHARMACY"], seguros: ["PHARMACY"], pedido: ["PHARMACY"], carwash: ["CARWASH"], pantalla: ["CARWASH"], spa: ["SPA"], comisiones: ["SPA"], reservas: ["CARWASH", "SPA"], membresias: ["CARWASH", "SPA"] };
const kindModules = () => Object.entries(MODULES).filter(([k]) => !MOD_KIND[k] || MOD_KIND[k].includes(plansKind));
let plansKind = "GENERAL";
/** Meses gratis al pagar el año (igual que dice la página web: "2 meses gratis"). */
const FREE_MONTHS = 2;
const yearlyOf = (monthly) => Math.round(monthly * (12 - FREE_MONTHS) / 100) * 100;
let businesses = [], plans = [], backups = null, filter = "all", query = "";

// ---------- utilidades ----------
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const money = (c) => "RD$ " + ((c || 0) / 100).toLocaleString("es-DO", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const date = (ms) => ms ? new Date(ms).toLocaleDateString("es-DO", { day: "numeric", month: "short", year: "numeric" }) : "—";
const dateTime = (ms) => ms ? new Date(ms).toLocaleString("es-DO", { day: "numeric", month: "short", hour: "numeric", minute: "2-digit" }) : "—";
const days = (ms) => ms ? Math.ceil((ms - Date.now()) / DAY) : null;
const pill = (state) => `<span class="pill ${esc(state)}">${esc(STATES[state] || state)}</span>`;
/** Días desde que el negocio entró a la nube (su primer equipo). */
const age = (b) => b.created ? Math.max(0, Math.floor((Date.now() - b.created) / DAY)) : null;
const until = (b) => Math.max(b.paidUntil || 0, b.trialUntil || 0) || null;

function toast(msg) {
  const t = $("toast"); t.textContent = msg; t.classList.remove("hidden");
  clearTimeout(toast.timer); toast.timer = setTimeout(() => t.classList.add("hidden"), 3500);
}

function modal(html) { $("modal-card").innerHTML = html; $("modal").classList.remove("hidden"); }
function closeModal() { $("modal").classList.add("hidden"); }
$("modal").addEventListener("click", (e) => { if (e.target.id === "modal" || e.target.dataset.close !== undefined) closeModal(); });

async function api(path, opts = {}) {
  const key = sessionStorage.getItem(KEY);
  const res = await fetch("/admin/v1" + path, {
    method: opts.method || "GET",
    headers: { Authorization: "Bearer " + key, ...(opts.body ? { "Content-Type": "application/json" } : {}) },
    body: opts.body ? JSON.stringify(opts.body) : undefined,
  });
  if (res.status === 401) { logout(); throw new Error("Clave incorrecta"); }
  if (!res.ok) {
    let msg = "El servidor respondió " + res.status;
    try { msg = (await res.json()).error || msg; } catch (_) {}
    throw new Error(msg);
  }
  return opts.raw ? res : res.json();
}

// ---------- entrar / salir ----------
function logout() { sessionStorage.removeItem(KEY); $("app").classList.add("hidden"); $("login").classList.remove("hidden"); }

$("login-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("login-error").textContent = "";
  sessionStorage.setItem(KEY, $("login-key").value.trim());
  try {
    await load();
    $("login-key").value = "";
    $("login").classList.add("hidden"); $("app").classList.remove("hidden");
    show("resumen");
  } catch (err) { sessionStorage.removeItem(KEY); $("login-error").textContent = err.message; }
});
$("logout").addEventListener("click", logout);

async function load() {
  [businesses, plans] = await Promise.all([api("/negocios"), api("/planes")]);
  backups = await api("/copias").catch(() => null);
  loadBadges();
}

/** Números en las pestañas: problemas activos y errores sin resolver (2.7g). */
async function loadBadges() {
  try {
    const [v, errs, bill] = await Promise.all([api("/vigilancia"), api("/errores"), api("/cobros").catch(() => null)]);
    const setBadge = (id, n) => { const el = $(id); if (!el) return; el.textContent = n; el.classList.toggle("hidden", !n); };
    setBadge("vig-badge", v.health.problems.length); setBadge("err-badge", errs.length);
    if (bill) setBadge("pay-badge", bill.pending.length);
  } catch (_) { /* un servidor anterior no tiene vigilancia */ }
}

// ---------- navegación ----------
document.querySelectorAll(".tab").forEach((b) => b.addEventListener("click", () => show(b.dataset.tab)));
function show(tab) {
  document.querySelectorAll(".tab").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
  window.scrollTo(0, 0);
  ({ resumen: renderSummary, negocios: renderBusinesses, planes: renderPlans, cobros: renderBilling, vigilancia: renderVigilance, errores: renderErrors, versiones: renderVersions, copias: renderBackups, actividad: renderActivity })[tab]();
}

// ---------- Resumen ----------
function renderSummary() {
  const by = (s) => businesses.filter((b) => b.state === s);
  const soon = businesses.filter((b) => ["TRIAL", "ACTIVE"].includes(b.state) && until(b) && days(until(b)) <= 7)
    .sort((a, b) => until(a) - until(b));
  const late = businesses.filter((b) => ["GRACE", "READ_ONLY"].includes(b.state));
  const ecfIssues = businesses.filter((b) => ecfProblems(b).length);
  const monthly = by("ACTIVE").reduce((sum, b) => sum + (plans.find((p) => p.id === b.plan)?.monthly || 0), 0);
  $("view").innerHTML = `
    <h2>Resumen</h2>
    <div class="grid">
      ${stat(businesses.length, "Negocios", true)}
      ${stat(by("TRIAL").length, "En prueba")}
      ${stat(by("ACTIVE").length, "Al día (pagando)")}
      ${stat(by("GRACE").length, "Pago pendiente")}
      ${stat(by("READ_ONLY").length, "Vencidos")}
      ${stat(by("SUSPENDED").length, "Suspendidos")}
      ${stat(money(monthly), "Ingreso mensual (al día)")}
      ${stat(businesses.reduce((s, b) => s + b.devices, 0), "Equipos conectados")}
    </div>
    <h3>Vencen en los próximos 7 días</h3>
    ${soon.length ? `<div class="list">${soon.map(row).join("")}</div>` : `<p class="muted">Nada por vencer.</p>`}
    <h3>Con el pago atrasado</h3>
    ${late.length ? `<div class="list">${late.map(row).join("")}</div>` : `<p class="muted">Todos al día.</p>`}
    <h3>Facturación electrónica por revisar</h3>
    ${ecfIssues.length ? `<div class="list">${ecfIssues.map(row).join("")}</div>` : `<p class="muted">Sin comprobantes rechazados ni certificados por vencer.</p>`}
    <h3>Copias de seguridad</h3>
    ${backupProblems().length ? `<div class="card warn-card">${backupProblems().map((p) => `<div>⚠ ${esc(p)}</div>`).join("")}
      <div class="row-btns" style="margin-top:10px"><button class="btn small" id="go-backups">Ver copias</button></div></div>`
      : `<p class="muted">Todo copiado ${backups && backups.cloudConfigured ? "y fuera del servidor" : ""} (última vez: ${dateTime(backups && backups.lastRun)}).</p>`}`;
  bindRows();
  $("go-backups")?.addEventListener("click", () => show("copias"));
}

// ---------- Copias (2.7a) ----------
const fday = (d) => d ? new Date(d + "T12:00:00").toLocaleDateString("es-DO", { weekday: "short", day: "numeric", month: "short", year: "numeric" }) : "—";
const size = (b) => !b ? "—" : b < 1048576 ? Math.max(1, Math.round(b / 1024)) + " KB" : (b / 1048576).toFixed(1) + " MB";
const bizName = (id) => businesses.find((b) => b.id === +id)?.name || "Negocio " + id;

/** Lo que hay que revisar de las copias (vacío = todo bien). */
function backupProblems() {
  if (!backups) return ["El servidor no informa el estado de las copias."];
  const out = [];
  if (!backups.cloudConfigured) out.push("Las copias están solo en este servidor: configura Spaces con el comando vitrina-copias.");
  if (!backups.lastRun) out.push("Todavía no se ha hecho ninguna copia.");
  else if (Date.now() - backups.lastRun > 26 * 3600000) out.push("La última copia es del " + dateTime(backups.lastRun) + " (más de un día).");
  const c = backups.central;
  if (c && (!c.ok || (backups.cloudConfigured && !c.cloud))) out.push("Base central: " + (c.error || "sin copiar fuera del servidor"));
  const bad = Object.entries(backups.businesses || {}).filter(([, e]) => !e.ok || (backups.cloudConfigured && !e.cloud));
  if (bad.length) out.push(bad.length + (bad.length === 1 ? " negocio con la copia por revisar" : " negocios con la copia por revisar"));
  const t = backups.restoreTest;
  if (t && !t.ok) out.push("Falló la prueba semanal de restaurar: " + (t.detail || "una copia no se pudo abrir").split("\n")[0]);
  return out;
}

const okCell = (e, cloudOn) => !e ? `<span class="muted">—</span>`
  : !e.ok ? `<span style="color:var(--danger)">✗ ${esc(e.error || "Falló")}</span>`
  : cloudOn && !e.cloud ? `<span style="color:var(--warn)">Solo aquí · ${esc(e.error || "no subió")}</span>`
  : `<span style="color:var(--ok)">✓ Sana${cloudOn ? " · en Spaces" : ""}</span>`;

async function renderBackups() {
  try { backups = await api("/copias"); } catch (err) { $("view").innerHTML = `<h2>Copias</h2><p class="error">${esc(err.message)}</p>`; return; }
  const b = backups, entries = Object.entries(b.businesses || {}).sort((x, y) => bizName(x[0]).localeCompare(bizName(y[0])));
  const probs = backupProblems();
  $("view").innerHTML = `
    <h2>Copias de seguridad</h2>
    <p class="muted">Cada noche a las 3:00 a. m. se copia cada negocio y la base central (cuentas, planes y equipos). Cada copia se revisa entera${b.cloudConfigured ? ", se cifra y se guarda también fuera del servidor (Spaces)" : ""}.</p>
    <div class="grid">
      ${stat(b.cloudConfigured ? "Activas" : "No", "Fuera del servidor (Spaces)", b.cloudConfigured)}
      ${stat(b.lastRun ? dateTime(b.lastRun) : "Nunca", "Última copia" + (b.lastRunMs ? " · " + Math.max(1, Math.round(b.lastRunMs / 1000)) + " s" : ""))}
      ${stat(entries.filter(([, e]) => e.ok).length + " / " + entries.length, "Negocios copiados")}
      ${stat(probs.length ? probs.length : "✓", probs.length ? "Por revisar" : "Todo en orden")}
    </div>
    ${probs.length ? `<div class="card warn-card" style="margin-top:12px">${probs.map((p) => `<div>⚠ ${esc(p)}</div>`).join("")}</div>` : ""}
    <div class="row-btns" style="margin:14px 0">
      <button class="btn primary" id="bk-now" ${b.running ? "disabled" : ""}>${b.running ? "Haciendo las copias…" : "Hacer las copias ahora"}</button>
      <button class="btn" id="bk-test" ${b.cloudConfigured ? "" : "disabled"}>Probar Spaces</button>
    </div>
    <div class="card">
      <h2>Base central</h2>
      <table><tr><th>Última copia</th><th>Tamaño</th><th>Estado</th></tr>
      <tr><td>${esc(fday(b.central?.day))}</td><td>${size(b.central?.size)}</td><td>${okCell(b.central, b.cloudConfigured)}</td></tr></table>
    </div>
    <div class="card" style="margin-top:12px">
      <h2>Negocios</h2>
      ${entries.length ? `<table><tr><th>Negocio</th><th>Última copia</th><th>Tamaño</th><th>Estado</th></tr>${entries.map(([id, e]) =>
        `<tr data-biz="${esc(id)}" class="clickable"><td><b>${esc(bizName(id))}</b></td><td>${esc(fday(e.day))}</td><td>${size(e.size)}</td><td>${okCell(e, b.cloudConfigured)}</td></tr>`).join("")}</table>`
        : `<p class="muted">Todavía no hay copias.</p>`}
      <p class="small muted">Se guardan 7 días en el servidor${b.cloudConfigured ? " y, fuera de él, 7 diarias, 4 semanales y 6 mensuales" : ""}. Para restaurar, abre el negocio.</p>
      <p class="small muted">Prueba semanal de restaurar: ${!b.restoreTest ? "todavía no se ha hecho" : (b.restoreTest.ok ? "✓ bien" : "✗ falló") + " (" + dateTime(b.restoreTest.at) + ")"}.</p>
    </div>`;
  bindRows();
  $("bk-now").addEventListener("click", async () => {
    try { toast((await api("/copias/ahora", { method: "POST", body: {} })).message); setTimeout(renderBackups, 4000); } catch (err) { toast(err.message); }
  });
  $("bk-test").addEventListener("click", async () => {
    try { toast("Probando Spaces…"); toast((await api("/copias/probar", { method: "POST", body: {} })).message); } catch (err) { toast(err.message); }
  });
}

/** Copias de un negocio (en el detalle), con Restaurar. */
async function renderBusinessBackups(id) {
  const box = $("biz-backups");
  try {
    const l = await api(`/negocios/${id}/copias`);
    const daysAll = [...new Set([...l.local, ...l.cloud])].sort().reverse();
    box.innerHTML = daysAll.length ? `<table><tr><th>Fecha</th><th>Dónde</th><th></th></tr>${daysAll.map((d) =>
      `<tr><td><b>${esc(fday(d))}</b></td><td>${[l.local.includes(d) ? "Servidor" : "", l.cloud.includes(d) ? "Spaces" : ""].filter(Boolean).join(" y ")}</td>
       <td><button class="btn small" data-restore="${esc(d)}" data-cloud="${l.local.includes(d) ? "0" : "1"}">Restaurar</button></td></tr>`).join("")}</table>`
      + (l.cloudError ? `<p class="small" style="color:var(--danger)">Spaces: ${esc(l.cloudError)}</p>` : "")
      : `<p class="muted">Todavía no hay copias de este negocio.</p>`;
    box.querySelectorAll("[data-restore]").forEach((btn) => btn.addEventListener("click", () => askRestore(id, btn.dataset.restore, btn.dataset.cloud === "1")));
  } catch (err) { box.textContent = err.message; }
}

function askRestore(id, day, fromCloud) {
  modal(`<h2>Restaurar ${esc(bizName(id))}</h2>
    <p>El negocio vuelve a como estaba en la copia del <b>${esc(fday(day))}</b>${fromCloud ? " (se baja de Spaces)" : ""}.</p>
    <ul class="small">
      <li>Las ventas y cambios hechos después de esa fecha se pierden.</li>
      <li>Los comprobantes fiscales (e-CF) emitidos después <b>se conservan</b>: la DGII ya los tiene.</li>
      <li>Antes se guarda una copia de cómo está ahora, por si hay que volver atrás.</li>
      <li>Los equipos del negocio vuelven a bajar todos los datos solos.</li>
    </ul>
    <label>Escribe RESTAURAR para confirmar<input id="rs-confirm" autocomplete="off"></label>
    <div class="row-btns" style="margin-top:14px"><button class="btn" data-close>Cancelar</button><button class="btn danger" id="rs-go">Restaurar</button></div>`);
  $("rs-go").addEventListener("click", async () => {
    const confirm = $("rs-confirm").value.trim().toUpperCase();
    if (confirm !== "RESTAURAR") return toast("Escribe RESTAURAR para confirmar");
    $("rs-go").disabled = true; $("rs-go").textContent = "Restaurando…";
    try { const r = await api(`/negocios/${id}/restaurar`, { method: "POST", body: { day, fromCloud, confirm } }); closeModal(); toast(r.message); }
    catch (err) { toast(err.message); $("rs-go").disabled = false; $("rs-go").textContent = "Restaurar"; }
  });
}
/** Negocios con e-CF rechazados, comprobantes atascados o el certificado por vencer (30 días). */
function ecfProblems(b) {
  const out = [];
  if (!b.fiscalOn) return out;
  if (b.ecfRejected) out.push(`${b.ecfRejected} rechazado${b.ecfRejected === 1 ? "" : "s"} o por revisar`);
  if (b.ecfPending > 20) out.push(`${b.ecfPending} por enviar`);
  if (!b.certUntil) out.push("sin certificado en la nube");
  else if (days(b.certUntil) <= 30) out.push(days(b.certUntil) < 0 ? "certificado vencido" : `certificado vence en ${days(b.certUntil)} d`);
  return out;
}
const stat = (n, l, accent) => `<div class="card stat ${accent ? "accent" : ""}"><div class="num">${esc(n)}</div><div class="lbl">${esc(l)}</div></div>`;

// ---------- Negocios ----------
function row(b) {
  const u = until(b), d = days(u);
  return `<div class="card item" data-biz="${b.id}">
    <div class="main">
      <div class="name">${esc(b.name)}</div>
      <div class="sub">${b.origin === "web" ? "🌐 " : ""}${esc(b.email)} · Plan ${esc(plans.find((p) => p.id === b.plan)?.name || b.plan)} · ${b.devices} ${b.devices === 1 ? "equipo" : "equipos"} · ${b.branches} ${b.branches === 1 ? "sucursal" : "sucursales"}${b.fiscalOn ? " · e-CF" : ""}</div>
      ${ecfProblems(b).length ? `<div class="sub" style="color:var(--danger)">e-CF: ${esc(ecfProblems(b).join(" · "))}</div>` : ""}
    </div>
    <div class="right">${money(b.sales30)}<br>últimos 30 días</div>
    <div>${pill(b.state)}<div class="small muted" style="text-align:right">${u ? (d >= 0 ? "vence en " + d + " d" : "venció " + date(u)) : ""}</div></div>
  </div>`;
}
function bindRows() { document.querySelectorAll("[data-biz]").forEach((el) => el.addEventListener("click", () => renderDetail(+el.dataset.biz))); }

function renderBusinesses() {
  const q = query.toLowerCase();
  const list = businesses.filter((b) => (filter === "all" || b.state === filter) &&
    (!q || b.name.toLowerCase().includes(q) || b.email.toLowerCase().includes(q) || (b.ownerName || "").toLowerCase().includes(q) || (b.whatsapp || "").includes(q)));
  const chips = [["all", "Todos"], ...Object.entries(STATES)].map(([k, v]) =>
    `<button class="chip ${filter === k ? "on" : ""}" data-filter="${k}">${v} (${k === "all" ? businesses.length : businesses.filter((b) => b.state === k).length})</button>`).join("");
  $("view").innerHTML = `
    <h2>Negocios</h2>
    <div class="toolbar"><input id="search" placeholder="Buscar por nombre o correo" value="${esc(query)}"></div>
    <div class="toolbar">${chips}</div>
    ${list.length ? `<div class="list">${list.map(row).join("")}</div>` : `<p class="muted">No hay negocios con ese filtro.</p>`}`;
  $("search").addEventListener("input", (e) => { query = e.target.value; const pos = e.target.selectionStart; renderBusinesses(); $("search").focus(); $("search").setSelectionRange(pos, pos); });
  document.querySelectorAll("[data-filter]").forEach((c) => c.addEventListener("click", () => { filter = c.dataset.filter; renderBusinesses(); }));
  bindRows();
}

async function refresh(id) { await load(); renderDetail(id); }

async function act(id, fn, ok) {
  try { await fn(); toast(ok); await refresh(id); } catch (err) { toast(err.message); }
}

async function renderDetail(id) {
  const b = businesses.find((x) => x.id === id);
  if (!b) return renderBusinesses();
  const plan = plans.find((p) => p.id === b.plan);
  const u = until(b);
  const left = days(u);
  const stateText = { TRIAL: left > 0 ? `Prueba · quedan ${left} ${left === 1 ? "día" : "días"}` : "Prueba vencida", ACTIVE: "Al día · hasta " + date(b.paidUntil),
    GRACE: "Pago pendiente", READ_ONLY: "Vencido: solo consulta", SUSPENDED: "Suspendido" }[b.state] || STATES[b.state] || b.state;
  const extras = Object.keys(MODULES).filter((k) => k !== "ventas" && !plan?.modules.includes(k));
  const prices = b.extraPrices || {};
  const extraTotal = b.extras.filter((k) => !plan?.modules.includes(k)).reduce((t, k) => t + (prices[k] || 0), 0);
  const initials = b.name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0].toUpperCase()).join("") || "?";
  const meta = [b.ownerName, b.email, TYPES[b.type] || "", `${b.devices} ${b.devices === 1 ? "equipo" : "equipos"}`, `${b.users} ${b.users === 1 ? "usuario" : "usuarios"}`,
    b.branches > 1 ? `${b.branches} sucursales` : ""].filter(Boolean).join(" · ");
  $("view").innerHTML = `
    <button class="crumb" id="back">← Negocios</button>
    <div class="bhead">
      <div class="avatar">${esc(initials)}</div>
      <div class="grow"><h1>${esc(b.name)}</h1><div class="muted">${esc(meta)}</div>
        ${b.whatsapp ? `<div class="small"><a href="https://wa.me/${esc(waNumber(b.whatsapp))}" target="_blank" rel="noopener">WhatsApp ${esc(b.whatsapp)}</a>${b.origin === "web" ? ' <span class="muted">· se registró en la página web</span>' : ""}</div>` : ""}
        <div class="small muted">Ventas de los últimos 30 días: ${money(b.sales30)} (${b.sales30Count} ${b.sales30Count === 1 ? "venta" : "ventas"})${age(b) !== null && age(b) < 30 ? ` · en la nube desde hace ${age(b)} ${age(b) === 1 ? "día" : "días"} (${date(b.created)})` : ""} · último uso ${dateTime(b.lastUse)}</div></div>
      <span class="pill ${esc(b.state)}">${esc(stateText)}</span>
      <button class="btn solid" id="pay">Registrar pago</button>
    </div>
    <div class="cols2">
      <div class="card">
        <h2>Suscripción</h2><p class="small muted">Lo que paga este negocio cada mes.</p>
        <div class="plancur">
          <div class="grow"><div class="small muted">Plan</div><div class="nm">${esc(plan?.name || b.plan)}</div></div>
          <div class="right"><b>${money(plan?.monthly)}</b><div class="small muted">al mes</div></div>
          <button class="btn" id="change-plan">Cambiar plan</button>
        </div>
        <div class="kv3">
          <div><div class="small muted">Prueba hasta</div><b>${date(b.trialUntil)}</b></div>
          <div><div class="small muted">Pagado hasta</div><b>${date(b.paidUntil)}</b></div>
          <div><div class="small muted">Puede vender hasta</div><b>${date(u)}</b></div>
        </div>
        ${(() => { const q = plan?.maxPhotosMb || 0, used = (b.photosBytes || 0) / 1048576; const pct = q ? Math.min(100, used * 100 / q) : 0;
          return `<div class="fotos"><span>Fotos</span><div class="bar ${pct >= 90 ? "warn" : ""}"><span style="width:${q ? pct.toFixed(1) : 0}%"></span></div><b>${used.toFixed(0)} MB${q ? " de " + q + " MB" : " (sin límite)"}</b></div>`; })()}
        <div class="total">
          <div class="ln"><span>Plan ${esc(plan?.name || b.plan)}</span><span>${money(plan?.monthly)}</span></div>
          ${b.extras.filter((k) => !plan?.modules.includes(k)).map((k) => `<div class="ln"><span>${esc(MODULES[k] || k)} (extra)</span><span>${money(prices[k])}</span></div>`).join("")}
          <div class="ln big"><span>Total al mes</span><span>${money((plan?.monthly || 0) + extraTotal)}</span></div>
        </div>
        <div class="sect">Pagos y prueba</div>
        <div class="row-btns">${[1, 3, 6, 12].map((m) => `<button class="btn" data-pay="${m}">+${m} ${m === 1 ? "mes" : "meses"}</button>`).join("")}
          <span class="gap"></span><button class="btn" id="trial">Extender prueba</button></div>
      </div>
      <div class="card">
        <h2>Módulos</h2><p class="small muted">Lo que ve en la app. Al encender un extra, le aparece enseguida.</p>
        <div class="sect">Incluidos en ${esc(plan?.name || "su plan")}</div>
        <div class="mchips">${(plan?.modules || ["ventas"]).slice().sort((x, y) => Object.keys(MODULES).indexOf(x) - Object.keys(MODULES).indexOf(y))
          .map((k) => `<span class="mchip">✓ ${esc(MODULES[k] || k)}</span>`).join("")}</div>
        <div class="sect">Extras que le puedes vender</div>
        ${extras.length ? extras.map((k) => {
          const on = b.extras.includes(k);
          return `<div class="xrow">
            <div class="grow"><div class="nm">${esc(MODULES[k])}</div><div class="small muted">${esc(MOD_DESC[k] || "")}</div></div>
            <div class="money ${on ? "" : "off"}"><span>RD$</span><input type="number" min="0" step="1" data-mod-price="${k}" value="${on ? ((prices[k] || 0) / 100).toFixed(0) : ""}" ${on ? "" : "disabled"} placeholder="—"></div>
            <label class="sw"><input type="checkbox" data-mod="${k}" ${on ? "checked" : ""}><span></span></label>
          </div>`;
        }).join("") : `<p class="muted">Su plan ya trae todos los módulos.</p>`}
      </div>
    </div>
    <div class="card" style="margin-top:12px">
      <h2>Facturación electrónica</h2>
      ${b.fiscalOn ? `
        <div class="kv"><span>Estado</span><b>Activa · ${esc(ENVS[b.fiscalEnv] || b.fiscalEnv)}</b></div>
        <div class="kv"><span>Aceptados</span><span>${b.ecfAccepted}</span></div>
        <div class="kv"><span>Por enviar o en proceso</span><span>${b.ecfPending}</span></div>
        <div class="kv"><span>Rechazados o por revisar</span><span${b.ecfRejected ? ' style="color:var(--danger);font-weight:700"' : ""}>${b.ecfRejected}</span></div>
        <div class="kv"><span>Certificado</span><span>${b.certUntil ? esc(b.certHolder) + " · vence " + date(b.certUntil) : '<span style="color:var(--danger)">No está en la nube</span>'}</span></div>
        <p class="small muted">La nube firma y envía a la DGII. Los rechazos y el certificado los maneja el negocio desde la app (Facturación electrónica).</p>`
        : `<p class="muted">No la usa${b.certUntil ? " (tiene certificado en la nube: " + esc(b.certHolder) + ", vence " + date(b.certUntil) + ")" : ""}.</p>`}
    </div>
    <div class="card" style="margin-top:12px">
      <h2>Equipos</h2>
      <div id="devices" class="muted">Cargando…</div>
    </div>
    <div class="card" style="margin-top:12px">
      <h2>Copias de este negocio</h2>
      <div id="biz-backups" class="muted">Cargando…</div>
    </div>
    <div class="cols" style="margin-top:12px">
      <div class="card">
        <h2>Cuenta del dueño</h2>
        <p class="small muted">Si el dueño olvidó la contraseña y no le llega el correo, dale una temporal. Al entrar, la app le pide una nueva.</p>
        <button class="btn" id="temp-pass">Crear contraseña temporal</button>
      </div>
      <div class="card">
        <h2>Datos</h2>
        <p class="small muted">Copia completa de la base del negocio en este momento (además de las copias de cada noche).</p>
        <button class="btn" id="backup">Descargar respaldo</button>
      </div>
      <div class="card">
        <h2>${b.suspended ? "Negocio suspendido" : "Suspender"}</h2>
        <p class="small muted">${b.suspended ? "No puede usar la app hasta que lo reactives." : "Deja el negocio sin acceso (por ejemplo, por falta de pago). Sus datos se conservan."}</p>
        <button class="btn ${b.suspended ? "" : "danger"}" id="suspend">${b.suspended ? "Reactivar" : "Suspender negocio"}</button>
      </div>
    </div>`;

  $("back").addEventListener("click", () => show("negocios"));
  const pay = (months) => {
    const from = Math.max(Date.now(), b.paidUntil || 0), to = from + months * 30 * DAY;
    if (!confirm(`¿Registrar ${months} ${months === 1 ? "mes" : "meses"}? Quedará pagado hasta el ${date(to)}.`)) return;
    act(id, () => api(`/negocios/${id}/pagado`, { method: "POST", body: { until: to } }), "Pago registrado hasta el " + date(to));
  };
  document.querySelectorAll("[data-pay]").forEach((btn) => btn.addEventListener("click", () => pay(+btn.dataset.pay)));
  $("pay").addEventListener("click", () => {
    const total = (plan?.monthly || 0) + extraTotal;
    modal(`<h2>Registrar pago</h2><p class="muted">${esc(b.name)} · ${money(total)} al mes. Se suman a partir de hoy o de la fecha pagada, la que sea más tarde.</p>
      <div class="choices">${[1, 3, 6, 12].map((m) => `<button class="choice" data-m="${m}"><b>${m} ${m === 1 ? "mes" : "meses"}</b><span>${money(total * m)} · hasta ${date(Math.max(Date.now(), b.paidUntil || 0) + m * 30 * DAY)}</span></button>`).join("")}</div>
      <div class="row-btns end"><button class="btn" data-close>Cancelar</button></div>`);
    document.querySelectorAll(".choice[data-m]").forEach((c) => c.addEventListener("click", () => { closeModal(); pay(+c.dataset.m); }));
  });
  $("trial").addEventListener("click", () => {
    modal(`<h2>Extender la prueba</h2><p class="muted">Hoy ${b.trialUntil ? "la prueba va hasta el " + date(b.trialUntil) : "no tiene prueba"}.</p>
      <div class="choices">${[7, 14, 30].map((d) => `<button class="choice" data-d="${d}"><b>+${d} días</b><span>hasta ${date(Math.max(Date.now(), b.trialUntil || 0) + d * DAY)}</span></button>`).join("")}</div>
      <div class="row-btns end"><button class="btn" data-close>Cancelar</button></div>`);
    document.querySelectorAll(".choice[data-d]").forEach((c) => c.addEventListener("click", () => {
      closeModal(); act(id, () => api(`/negocios/${id}/prueba`, { method: "POST", body: { days: +c.dataset.d } }), "Prueba extendida");
    }));
  });
  $("change-plan").addEventListener("click", () => {
    modal(`<h2>Cambiar el plan</h2><p class="muted">${esc(b.name)} pasa al plan que elijas. Los extras que le vendiste se mantienen.</p>
      <div class="choices">${plans.map((p) => `<label class="choice radio"><input type="radio" name="np" value="${esc(p.id)}" ${p.id === b.plan ? "checked" : ""}>
        <b>${esc(p.name)}${p.public ? "" : ' <span class="tag">Oculto</span>'}</b><span>${money(p.monthly)} al mes · ${p.maxDevices} ${p.maxDevices === 1 ? "equipo" : "equipos"} · ${p.modules.length} módulos</span></label>`).join("")}</div>
      <div class="row-btns end"><button class="btn" data-close>Cancelar</button><button class="btn solid" id="np-save">Cambiar plan</button></div>`);
    $("np-save").addEventListener("click", () => {
      const v = document.querySelector('input[name="np"]:checked')?.value;
      closeModal();
      if (v && v !== b.plan) act(id, () => api(`/negocios/${id}/plan`, { method: "POST", body: { plan: v } }), "Plan cambiado");
    });
  });
  document.querySelectorAll("[data-mod]").forEach((c) => c.addEventListener("change", () => {
    const priceInput = document.querySelector(`[data-mod-price="${c.dataset.mod}"]`);
    const monthly = Math.max(0, Math.round(+(priceInput?.value || 0) * 100));
    act(id, () => api(`/negocios/${id}/modulos`, { method: "POST", body: { module: c.dataset.mod, add: c.checked, monthly } }),
      c.checked ? MODULES[c.dataset.mod] + " encendido: ya le aparece en la app" : MODULES[c.dataset.mod] + " apagado");
  }));
  document.querySelectorAll("[data-mod-price]").forEach((inp) => inp.addEventListener("change", () =>
    act(id, () => api(`/negocios/${id}/modulos`, { method: "POST", body: { module: inp.dataset.modPrice, add: true, monthly: Math.max(0, Math.round(+inp.value * 100)) } }), "Precio del módulo guardado")));
  $("suspend").addEventListener("click", () => {
    if (!b.suspended && !confirm("¿Suspender " + b.name + "? Nadie del negocio podrá usar la app.")) return;
    act(id, () => api(`/negocios/${id}/suspender`, { method: "POST", body: { suspended: !b.suspended } }), b.suspended ? "Negocio reactivado" : "Negocio suspendido");
  });
  $("temp-pass").addEventListener("click", async () => {
    if (!confirm("¿Crear una contraseña temporal para " + b.email + "? La actual deja de servir.")) return;
    try {
      const r = await api(`/cuentas/${b.accountId}/restablecer`, { method: "POST", body: {} });
      modal(`<h2>Contraseña temporal</h2><p class="muted">Dásela al dueño (${esc(r.email)}). Al entrar, la app le pide una nueva.</p>
        <div class="secret">${esc(r.temporaryPassword)}</div><div class="row-btns" style="margin-top:14px"><button class="btn" data-close>Listo</button></div>`);
    } catch (err) { toast(err.message); }
  });
  $("backup").addEventListener("click", async () => {
    try {
      toast("Preparando el respaldo…");
      const res = await api(`/negocios/${id}/respaldo`, { raw: true });
      const blob = await res.blob();
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = `negocio-${id}-${new Date().toISOString().slice(0, 10)}.db`;
      a.click(); URL.revokeObjectURL(a.href);
    } catch (err) { toast(err.message); }
  });
  renderBusinessBackups(id);
  try {
    const devs = await api(`/negocios/${id}/equipos`);
    const active = devs.filter((d) => !d.revoked);
    $("devices").innerHTML = active.length ? `<table><tr><th>Equipo</th><th>Sistema</th><th>Último uso</th><th></th></tr>${active.map((d) =>
      `<tr><td><b>${esc(d.name)}</b>${d.memberUserId ? ' <span class="small muted">(celular de empleado)</span>' : ""}</td><td>${esc(d.platform)}</td><td>${dateTime(d.lastUse)}</td>
       <td><button class="btn small danger" data-revoke="${esc(d.id)}">Quitar</button></td></tr>`).join("")}</table>` : "Sin equipos conectados.";
    document.querySelectorAll("[data-revoke]").forEach((btn) => btn.addEventListener("click", () => {
      if (!confirm("¿Quitarle el acceso a este equipo?")) return;
      act(id, () => api(`/negocios/${id}/equipos/${encodeURIComponent(btn.dataset.revoke)}/quitar`, { method: "POST", body: {} }), "Equipo quitado");
    }));
  } catch (err) { $("devices").textContent = err.message; }
}

// ---------- Planes ----------
let draft = null, plansNarrow = null, plansSel = null;

/** Copia editable de los planes: se cambia en pantalla y se guarda todo junto. */
function planDraft() {
  if (!draft) draft = Object.fromEntries(plans.map((p) => [p.id, { ...p, modules: [...p.modules] }]));
  return draft;
}

const FIELDS = { monthly: "precio mensual", yearly: "precio anual", maxDevices: "equipos", maxUsers: "usuarios", maxBranches: "sucursales", maxPhotosMb: "fotos (MB)" };
const isMoney = (f) => f === "monthly" || f === "yearly";
const fmtField = (f, v) => isMoney(f) ? money(v).replace(".00", "") : (v === 0 && f !== "maxDevices" ? "sin límite" : String(v));

/** Lo que cambió en pantalla y todavía no se guardó, en palabras. */
function planChanges() {
  const d = planDraft(), out = [];
  for (const p of plans) {
    const n = d[p.id]; if (!n) continue;
    const label = p.name;
    if (n.name !== p.name) out.push({ id: p.id, text: `${label}: nombre «${n.name}»` });
    if ((n.description || "") !== (p.description || "")) out.push({ id: p.id, text: `${label}: descripción` });
    if (n.public !== p.public) out.push({ id: p.id, text: `${label}: ${n.public ? "se ofrece al crear la cuenta" : "oculto al crear la cuenta"}` });
    for (const f of Object.keys(FIELDS)) if (n[f] !== p[f]) out.push({ id: p.id, f, text: `${label}: ${FIELDS[f]} ${fmtField(f, p[f])} → ${fmtField(f, n[f])}` });
    for (const m of Object.keys(MODULES)) {
      const was = p.modules.includes(m), is = n.modules.includes(m);
      if (was !== is) out.push({ id: p.id, m, text: `${label}: ${is ? "+" : "−"} ${MODULES[m]}` });
    }
  }
  return out;
}

function updateSaveBar() {
  const ch = planChanges(), bar = $("savebar");
  if (!bar) return;
  bar.classList.toggle("hidden", !ch.length);
  $("sb-text").innerHTML = ch.length ? `<b>${ch.length} ${ch.length === 1 ? "cambio" : "cambios"} sin guardar</b> · ${esc(ch[0].text)}${ch.length > 1 ? ` <span class="sb-more">y ${ch.length - 1} más</span>` : ""}` : "";
  document.querySelectorAll("[data-cell]").forEach((td) => {
    const [pid, f] = td.dataset.cell.split(":");
    td.classList.toggle("changed", ch.some((c) => c.id === pid && (c.f === f || c.m === f)));
  });
}

function renderPlans() {
  plansNarrow = window.innerWidth < 760;
  const d = planDraft();
  const kindOf = (p) => p.kind || "GENERAL";
  const shown = plans.filter((p) => kindOf(p) === plansKind);
  const count = (id) => businesses.filter((b) => b.plan === id).length;
  const head = `
    <div class="bhead"><div class="grow"><h1>Planes</h1><div class="muted">${plansNarrow ? "Elige un plan y cambia lo que necesites." : "Todo en una tabla: toca una casilla o un número para cambiarlo y guarda al final."} Aplica a todos los negocios de ese plan; 0 = sin límite.</div></div>
      <button class="btn solid" id="new-plan">+ Nuevo plan</button></div>
    <p class="small muted" style="margin:6px 0 0">El precio anual se calcula solo al cambiar el mensual: se pagan ${12 - FREE_MONTHS} meses (${FREE_MONTHS} gratis). Puedes ajustarlo a mano.
      <button class="btn ghost" id="fix-yearly" style="margin-left:6px">Calcular el anual de todos los planes</button></p>
    <div class="pselect" style="margin:6px 0 14px">${Object.entries(PLAN_KINDS).map(([k, v]) => `<button class="${k === plansKind ? "on" : ""}" data-kind="${k}">${esc(v)} · ${plans.filter((p) => kindOf(p) === k).length}</button>`).join("")}</div>`;
  const moneyIn = (p, f) => `<span class="cellin pre"><span>RD$</span><input type="number" min="0" step="1" data-p="${esc(p.id)}" data-f="${f}" value="${(d[p.id][f] / 100).toFixed(0)}"></span>`;
  const numIn = (p, f, min) => `<span class="cellin"><input type="number" min="${min}" step="1" data-p="${esc(p.id)}" data-f="${f}" value="${d[p.id][f]}"></span>`;
  const box = (p, m) => m === "ventas" ? `<span class="box lock" title="Ventas va en todos los planes">🔒</span>`
    : `<label class="box"><input type="checkbox" data-p="${esc(p.id)}" data-m="${m}" ${d[p.id].modules.includes(m) ? "checked" : ""}><span></span></label>`;
  let body;
  if (!plansNarrow) {
    const cols = shown.map((p) => {
      const n = d[p.id];
      return `<th class="ph"><div class="nm"><span>${esc(n.name)}</span><button class="icon" data-edit="${esc(p.id)}" title="Nombre y descripción">✎</button></div>
        <div class="d">${esc(n.description || "Sin descripción")}</div>
        <span class="pill ${n.public ? "ACTIVE" : ""}">${n.public ? "Se ofrece" : "Oculto"}</span>${p.recommended ? ' <span class="pill ACTIVE">Recomendado</span>' : ` <button class="icon" data-rec="${esc(p.id)}" title="Marcar como recomendado">☆</button>`}
        <div class="small muted" style="margin-top:6px">${((c) => c === 1 ? "1 negocio" : c + " negocios")(count(p.id))} en este plan</div></th>`;
    }).join("");
    const row = (label, cell) => `<tr><td>${label}</td>${shown.map((p) => `<td data-cell="${esc(p.id)}:${cell[1]}">${cell[0](p)}</td>`).join("")}</tr>`;
    const grp = (t) => `<tr class="grp"><td colspan="${shown.length + 1}">${t}</td></tr>`;
    body = `<div class="mxwrap"><table class="mx">
      <thead><tr><th></th>${cols}</tr></thead><tbody>
      ${grp("Precio")}${row("Mensual", [(p) => moneyIn(p, "monthly"), "monthly"])}${row("Anual", [(p) => moneyIn(p, "yearly"), "yearly"])}
      ${grp("Límites")}${row("Equipos", [(p) => numIn(p, "maxDevices", 1), "maxDevices"])}${row("Usuarios", [(p) => numIn(p, "maxUsers", 0), "maxUsers"])}${row("Sucursales", [(p) => numIn(p, "maxBranches", 0), "maxBranches"])}${row("Fotos (MB)", [(p) => numIn(p, "maxPhotosMb", 0), "maxPhotosMb"])}
      ${grp("Módulos")}${kindModules().map(([k, v]) => row(esc(v), [(p) => box(p, k), k])).join("")}
      </tbody></table></div>`;
  } else {
    if (!plansSel || !d[plansSel] || kindOf(d[plansSel]) !== plansKind) plansSel = shown[0]?.id;
    const p = shown.find((x) => x.id === plansSel), n = d[plansSel];
    body = `<div class="pselect">${shown.map((x) => `<button class="${x.id === plansSel ? "on" : ""}" data-sel="${esc(x.id)}">${esc(d[x.id].name)}</button>`).join("")}</div>
      ${p ? `<div class="card">
        <div class="title-row"><h2 style="margin:0">${esc(n.name)}</h2><span class="pill ${n.public ? "ACTIVE" : ""}">${n.public ? "Se ofrece" : "Oculto"}</span><button class="icon" data-edit="${esc(p.id)}">✎</button></div>
        <p class="small muted">${esc(n.description || "Sin descripción")} · ${count(p.id)} ${count(p.id) === 1 ? "negocio" : "negocios"}</p>
        <div class="g2"><label data-cell="${esc(p.id)}:monthly">Mensual (RD$)${moneyIn(p, "monthly")}</label><label data-cell="${esc(p.id)}:yearly">Anual (RD$)${moneyIn(p, "yearly")}</label></div>
        <div class="g3"><label data-cell="${esc(p.id)}:maxDevices">Equipos${numIn(p, "maxDevices", 1)}</label><label data-cell="${esc(p.id)}:maxUsers">Usuarios${numIn(p, "maxUsers", 0)}</label><label data-cell="${esc(p.id)}:maxBranches">Sucursales${numIn(p, "maxBranches", 0)}</label></div>
        <div class="g2"><label data-cell="${esc(p.id)}:maxPhotosMb">Fotos (MB)${numIn(p, "maxPhotosMb", 0)}</label></div>
        <div class="sect">Módulos</div>
        ${kindModules().map(([k, v]) => `<div class="mrow" data-cell="${esc(p.id)}:${k}"><span>${esc(v)}</span>${k === "ventas" ? '<span class="small muted">Siempre</span>'
          : `<label class="sw"><input type="checkbox" data-p="${esc(p.id)}" data-m="${k}" ${n.modules.includes(k) ? "checked" : ""}><span></span></label>`}</div>`).join("")}
      </div>` : ""}`;
  }
  // Negocios de este tipo que están en un plan general: siguen igual hasta pasarlos al plan de su tipo.
  const target = shown.find((p) => p.recommended) || shown[0];
  const famMods = Object.keys(MOD_KIND).filter((k) => MOD_KIND[k].includes(plansKind));
  const legacy = plansKind === "GENERAL" || !target ? [] : businesses.filter((b) => (b.type === plansKind || (b.extras || []).some((k) => famMods.includes(k)))
    && kindOf(plans.find((p) => p.id === b.plan) || {}) === "GENERAL");
  const legacyCard = legacy.length ? `<div class="card" style="margin-top:16px"><h2>Negocios de ${esc(PLAN_KINDS[plansKind].toLowerCase())} en un plan general</h2>
    <p class="small muted">Siguen igual hasta que los pases. Al pasarlos al plan ${esc(target.name)}, se les quitan los extras que ese plan ya trae.</p>
    ${legacy.map((b) => `<div class="mrow"><span><b>${esc(b.name)}</b> <span class="small muted">· ${esc(plans.find((p) => p.id === b.plan)?.name || b.plan)}${(b.extras || []).length ? " + extras" : ""}</span></span>
      <button class="btn ghost" data-tokind="${b.id}">Pasar a ${esc(target.name)} ›</button></div>`).join("")}</div>` : "";
  $("view").innerHTML = head + body + legacyCard + `
    <div id="savebar" class="savebar hidden"><span class="dot"></span><div id="sb-text" class="grow"></div>
      <button class="btn ghost" id="sb-discard">Descartar</button><button class="btn solid" id="sb-save">Guardar cambios</button></div>`;

  document.querySelectorAll("input[data-f]").forEach((inp) => inp.addEventListener("input", () => {
    const f = inp.dataset.f, n = d[inp.dataset.p];
    const v = Math.max(0, Math.round(+inp.value || 0));
    n[f] = isMoney(f) ? v * 100 : v;
    // Al cambiar el mensual, el anual se calcula solo: se pagan 10 meses (2 gratis). Se puede cambiar a mano después.
    if (f === "monthly") {
      n.yearly = yearlyOf(n.monthly);
      const y = document.querySelector(`input[data-p="${CSS.escape(inp.dataset.p)}"][data-f="yearly"]`);
      if (y) y.value = (n.yearly / 100).toFixed(0);
    }
    updateSaveBar();
  }));
  $("fix-yearly")?.addEventListener("click", () => {
    plans.forEach((p) => { const n = d[p.id]; if (n && n.monthly > 0) n.yearly = yearlyOf(n.monthly); });
    renderPlans(); updateSaveBar(); toast("Revisa los precios anuales y toca Guardar cambios");
  });
  document.querySelectorAll("input[data-m]").forEach((c) => c.addEventListener("change", () => {
    const n = d[c.dataset.p], m = c.dataset.m;
    n.modules = c.checked ? [...new Set([...n.modules, m])] : n.modules.filter((x) => x !== m);
    updateSaveBar();
  }));
  document.querySelectorAll("[data-sel]").forEach((btn) => btn.addEventListener("click", () => { plansSel = btn.dataset.sel; renderPlans(); }));
  document.querySelectorAll("[data-kind]").forEach((btn) => btn.addEventListener("click", () => { plansKind = btn.dataset.kind; plansSel = null; renderPlans(); }));
  document.querySelectorAll("[data-rec]").forEach((btn) => btn.addEventListener("click", async () => {
    const p = plans.find((x) => x.id === btn.dataset.rec); if (!p) return;
    try { plans = await api(`/planes/${p.id}/datos`, { method: "POST", body: { name: p.name, description: p.description || "", public: p.public, kind: kindOf(p), recommended: true } }); draft = null; renderPlans(); toast(`${p.name} queda como recomendado`); }
    catch (e) { toast(e.message); }
  }));
  document.querySelectorAll("[data-tokind]").forEach((btn) => btn.addEventListener("click", async () => {
    const b = businesses.find((x) => String(x.id) === btn.dataset.tokind);
    if (!b || !target || !confirm(`¿Pasar ${b.name} al plan ${target.name}? Lo que ese plan trae deja de cobrarse como extra.`)) return;
    try {
      await api(`/negocios/${b.id}/plan`, { method: "POST", body: { plan: target.id } });
      for (const k of (b.extras || []).filter((k) => target.modules.includes(k))) await api(`/negocios/${b.id}/modulos`, { method: "POST", body: { module: k, add: false, monthly: 0 } });
      await load(); renderPlans(); toast(`${b.name} pasó al plan ${target.name}`);
    } catch (e) { toast(e.message); }
  }));

  document.querySelectorAll("[data-edit]").forEach((btn) => btn.addEventListener("click", () => {
    const n = d[btn.dataset.edit];
    modal(`<h2>${esc(n.name)}</h2>
      <label>Nombre<input id="pe-name" maxlength="40" value="${esc(n.name)}"></label>
      <label>Para quién es (lo ve el cliente al crear la cuenta)<textarea id="pe-desc" rows="3" maxlength="200">${esc(n.description || "")}</textarea></label>
      <label class="check" style="margin-top:12px"><input type="checkbox" id="pe-pub" ${n.public ? "checked" : ""}> Se ofrece al crear la cuenta</label>
      <p class="small muted">Un plan oculto sigue valiendo para los negocios que ya lo tienen.</p>
      <div class="row-btns end"><button class="btn" data-close>Cancelar</button><button class="btn solid" id="pe-ok">Aplicar</button></div>`);
    $("pe-ok").addEventListener("click", () => {
      const name = $("pe-name").value.trim();
      if (!name) return toast("Escribe el nombre del plan");
      Object.assign(n, { name, description: $("pe-desc").value.trim(), public: $("pe-pub").checked });
      closeModal(); renderPlans();
    });
  }));
  $("sb-discard").addEventListener("click", () => { draft = null; renderPlans(); toast("Cambios descartados"); });
  $("sb-save").addEventListener("click", async () => {
    const ch = planChanges(), ids = [...new Set(ch.map((c) => c.id))];
    $("sb-save").disabled = true;
    try {
      for (const id of ids) {
        const p = plans.find((x) => x.id === id), n = d[id];
        if (n.name !== p.name || (n.description || "") !== (p.description || "") || n.public !== p.public)
          await api(`/planes/${id}/datos`, { method: "POST", body: { name: n.name, description: n.description || "", public: n.public } });
        if (n.monthly !== p.monthly || n.yearly !== p.yearly) await api(`/planes/${id}/precios`, { method: "POST", body: { monthly: n.monthly, yearly: n.yearly } });
        if (n.maxDevices !== p.maxDevices || n.maxUsers !== p.maxUsers || n.maxBranches !== p.maxBranches || n.maxPhotosMb !== p.maxPhotosMb)
          await api(`/planes/${id}/limites`, { method: "POST", body: { maxDevices: Math.max(1, n.maxDevices), maxUsers: n.maxUsers, maxBranches: n.maxBranches, maxPhotosMb: n.maxPhotosMb ?? 500 } });
        for (const m of Object.keys(MODULES)) {
          const was = p.modules.includes(m), is = n.modules.includes(m);
          if (was !== is) await api(`/planes/${id}/modulos`, { method: "POST", body: { module: m, include: is } });
        }
      }
      await load(); draft = null; renderPlans(); toast(ch.length === 1 ? "Cambio guardado" : `${ch.length} cambios guardados`);
    } catch (err) { toast(err.message); $("sb-save").disabled = false; }
  });
  $("new-plan").addEventListener("click", () => {
    if (planChanges().length && !confirm("Tienes cambios sin guardar en los planes. ¿Descartarlos y crear un plan nuevo?")) return;
    modal(`<h2>Plan nuevo</h2><p class="muted">Empieza oculto, con Ventas, 1 equipo y 2 usuarios. Después le pones precio, límites y módulos, y lo marcas para ofrecerlo.</p>
      <label>Nombre<input id="np-name" maxlength="40" placeholder="Por ejemplo: Taller, Farmacia, Mayorista"></label>
      <div class="row-btns end"><button class="btn" data-close>Cancelar</button><button class="btn solid" id="np-ok">Crear plan</button></div>`);
    $("np-name").focus();
    $("np-ok").addEventListener("click", async () => {
      const name = $("np-name").value.trim();
      if (!name) return toast("Escribe el nombre del plan");
      try { await api("/planes", { method: "POST", body: { name, kind: plansKind } }); closeModal(); await load(); draft = null; plansSel = null; renderPlans(); toast("Plan creado"); }
      catch (err) { toast(err.message); }
    });
  });
  updateSaveBar();
}
window.addEventListener("resize", () => {
  if (document.querySelector(".tab.active")?.dataset.tab === "planes" && (window.innerWidth < 760) !== plansNarrow) renderPlans();
});

// ---------- Cobros (2.8) ----------
const METHOD = { transferencia: "Transferencia", azul: "Tarjeta (Azul)", paypal: "PayPal", manual: "Registrado en el panel",
  "tarjeta-azul": "Tarjeta (Azul)", "tarjeta-cardnet": "Tarjeta (CardNET)", practica: "Práctica (no se cobró)" };
const ONLINE_STATE = { en_linea: '<span class="pill GRACE">Sin terminar</span>', cancelado: '<span class="pill READ_ONLY">Cancelado</span>', practica: '<span class="pill TRIAL">Práctica</span>' };
const usd = (c) => "US$ " + (c / 100).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const monthsTxt = (m) => m === 12 ? "1 año" : m === 1 ? "1 mes" : m + " meses";
const planName = (id) => plans.find((p) => p.id === id)?.name || id;

/** Estado de una renovación automática (panel → Cobros). */
const AUTO_STATE = { programado: ["Programado", ""], cobrado: ["Cobrado", "ACTIVE"], practica: ["Práctica", "TRIAL"], cobrando: ["Cobrando…", "GRACE"],
  sin_respuesta: ["Sin respuesta del banco", "GRACE"], fallo: ["Falló", "READ_ONLY"], apagada: ["Apagada", ""], vencida: ["Tarjeta vencida", "READ_ONLY"] };

/** Sección "Renovaciones automáticas" (Cobros 2): interruptor, cifras y una fila por negocio con tarjeta guardada. */
function autoSection(a) {
  if (!a) return "";
  const st = (r) => { const [t, c] = AUTO_STATE[r.state] || [r.state, ""]; return `<span class="pill ${c}">${esc(t)}${r.reason && r.state === "fallo" ? ": " + esc(r.reason.replace(/^La tarjeta está vencida$/, "tarjeta vencida").toLowerCase()) : ""}</span>`; };
  const canAct = (r) => r.state === "fallo" || r.state === "vencida" || r.state === "apagada";
  return `<div class="card auto" style="margin-top:14px">
    <div class="autohead"><h2>Renovaciones automáticas</h2><div class="autotags">
      ${a.practice ? '<span class="pill GRACE">Modo práctica</span>' : ""}
      <span class="autosw" title="Apagado: no se cobra nada solo; quedan los avisos de vencimiento"><label class="sw"><input type="checkbox" id="auto-on" ${a.on ? "checked" : ""}><span></span></label>
        <label for="auto-on" style="margin:0;font-size:13px"><b>${a.on ? "Cobro automático encendido" : "Cobro automático apagado"}</b></label></span></div></div>
    <p class="small muted">Los negocios que guardaron su tarjeta al pagar se cobran solos el día que vence su plan (con aviso por correo 3 días antes). Si falla, se intenta otra vez a los 2 y a los 4 días.${a.azulApi ? "" : " <b>Sin las claves del API de Azul</b> (vitrina-cobros azul) las tarjetas de Azul no se cobran solas: les llega el aviso con el enlace."}</p>
    <div class="health">
      <div class="hcard"><div class="k">Con tarjeta guardada</div><div class="v">${a.withCard}</div><div class="s">de ${a.businesses} ${a.businesses === 1 ? "negocio" : "negocios"}</div></div>
      <div class="hcard"><div class="k">Se cobran esta semana</div><div class="v">${a.weekCount}</div><div class="s">${money(a.weekAmount).replace(".00", "")}</div></div>
      <div class="hcard ${a.failed ? "red" : ""}"><div class="k">Fallidos</div><div class="v">${a.failed}</div><div class="s">${a.failed ? "se reintenta solo" : "ninguno"}</div></div>
      <div class="hcard blue"><div class="k">Cobrado este mes</div><div class="v">${money(a.paidMonth).replace(".00", "")}</div><div class="s">automático</div></div>
    </div>
    ${a.rows.length ? `<div class="tablewrap" style="margin-top:12px"><table class="autotable"><tr><th>Negocio</th><th>Plan</th><th>Tarjeta</th><th>Fecha</th><th class="num">Monto</th><th>Estado</th><th></th></tr>
      ${a.rows.map((r) => `<tr><td class="an"><b>${esc(r.business)}</b></td><td class="ap">${esc(r.plan)}</td><td class="ac">${esc(r.card)}</td><td class="af">${r.at ? esc(new Date(r.at).toLocaleDateString("es-DO", { day: "numeric", month: "short" })) : "—"}</td>
        <td class="num am">${money(r.amount)}</td><td class="ae">${st(r)}</td>
        <td class="acts">${canAct(r) ? `${r.state === "fallo" ? `<a href="#" data-auto-retry="${r.businessId}">Reintentar</a> · ` : ""}<a href="#" data-auto-link="${r.businessId}">Enviar enlace</a>` : ""}</td></tr>`).join("")}</table></div>`
      : `<p class="muted" style="margin-top:12px">Todavía ningún negocio guardó su tarjeta. Al pagar con tarjeta, la casilla «Guardar la tarjeta y renovar sola» viene marcada.</p>`}
  </div>`;
}

async function renderBilling() {
  $("view").innerHTML = `<p class="muted">Cargando…</p>`;
  let b;
  try { b = await api("/cobros"); } catch (err) { $("view").innerHTML = `<h2>Cobros</h2><p class="error">${esc(err.message)}</p>`; return; }
  const st = b.settings;
  const online = b.online || [];
  $("view").innerHTML = `
    <div class="health">
      <div class="hcard"><div class="k">Cobrado este mes</div><div class="v">${money(b.paidMonth).replace(".00", "")}</div><div class="s">${b.paidMonthCount} ${b.paidMonthCount === 1 ? "pago" : "pagos"}</div></div>
      <div class="hcard"><div class="k">Por cobrar este mes</div><div class="v">${money(b.dueMonth).replace(".00", "")}</div><div class="s">${b.dueMonthCount} ${b.dueMonthCount === 1 ? "negocio vence" : "negocios vencen"} este mes</div></div>
      <div class="hcard"><div class="k">En período de gracia</div><div class="v">${b.inGrace}</div><div class="s">pueden vender ${st.graceDays} días después de vencer</div></div>
      <div class="hcard"><div class="k">Comprobantes por revisar</div><div class="v" ${b.pending.length ? 'style="color:var(--warn)"' : ""}>${b.pending.length}</div><div class="s">transferencias</div></div>
    </div>
    ${autoSection(b.auto)}
    <div class="cols2" style="margin-top:14px">
      <div class="card">
        <h2>Comprobantes por revisar</h2><p class="small muted">Al aprobar, el plan se extiende solo y al cliente le llega el recibo.</p>
        ${b.pending.length ? b.pending.map((p) => `<div class="pend">
          <button class="thumb" data-receipt="${p.id}" title="Ver el comprobante">${p.hasReceipt ? "Ver foto" : "—"}</button>
          <div class="grow"><div class="t">${esc(p.businessName)} · ${money(p.amount)}</div><div class="small muted">${esc(METHOD[p.method] || p.method)}${p.reference ? " · ref. " + esc(p.reference) : ""} · ${planName(p.plan)} · ${monthsTxt(p.months)} · ${ago(p.at)}</div></div>
          <button class="btn small" data-reject="${p.id}">Rechazar</button><button class="btn solid small" data-approve="${p.id}">Aprobar</button></div>`).join("")
          : `<p class="muted">No hay comprobantes por revisar.</p>`}
      </div>
      <div class="card">
        <h2>Cómo te pagan</h2><p class="small muted">Lo que ve el cliente en “Pagar tu plan”. Al pagar con tarjeta o PayPal, el plan se extiende solo.</p>
        <div class="sect">Proveedores (las claves se ponen en el servidor)</div>
        <div class="gw"><span class="${st.azul ? "dotok" : "dotbad"}"></span><div class="grow"><b>Azul</b><div class="small muted">${st.azul ? "Claves puestas" : "Ponlas con: <code>vitrina-cobros azul</code>"}</div></div></div>
        <div class="gw"><span class="${st.cardnet ? "dotok" : "dotbad"}"></span><div class="grow"><b>CardNET</b><div class="small muted">${st.cardnet ? "Claves puestas" : "Ponlas con: <code>vitrina-cobros cardnet</code>"}</div></div></div>
        <div class="gw"><span class="${st.paypal ? "dotok" : "dotbad"}"></span><div class="grow"><b>PayPal</b><div class="small muted">${st.paypal ? "Claves puestas (cuenta de negocio)" : "Ponlas con: <code>vitrina-cobros paypal</code>"}</div></div></div>
        <div class="sect">Formas de pago</div>
        <label class="check"><input type="checkbox" id="bs-card" ${st.card ? "checked" : ""}> Tarjeta, cobrada con
          <select id="bs-prov" style="width:auto;margin:0 0 0 8px">${[["AZUL", "Azul"], ["CARDNET", "CardNET"], ["PRACTICE", "Práctica"]].map(([v, t]) => `<option value="${v}" ${st.cardProvider === v ? "selected" : ""}>${t}</option>`).join("")}</select></label>
        <label class="check"><input type="checkbox" id="bs-pp" ${st.paypalOn ? "checked" : ""}> PayPal (cobra en dólares)</label>
        <label class="check">Tasa del dólar: RD$ <input type="number" id="bs-rate" min="0" step="0.01" value="${st.rate ? (st.rate / 100).toFixed(2) : ""}" placeholder="59.35" style="width:110px;margin:0 6px"> por US$ 1</label>
        <p class="small muted" style="margin:-4px 0 8px">El cliente ve los dos montos, por ejemplo RD$ 1,890 = ${st.rate ? usd(Math.round(189000 * 100 / st.rate)) : "US$ —"}. Sin tasa, PayPal no se ofrece.</p>
        <label class="check"><input type="checkbox" id="bs-prac" ${st.practice ? "checked" : ""}> Modo práctica: pagos simulados para probar (no se cobra nada)</label>
        <div class="gw"><span class="${st.accounts ? "dotok" : "dotwarn"}"></span><div class="grow"><b>Transferencia o depósito</b><div class="small muted">${st.accounts ? st.accounts.split("\n").filter((l) => l.trim()).length + " cuentas · el cliente sube el comprobante" : "Escribe tus cuentas para activarla"}</div></div></div>
        <label>Tus cuentas (una por línea, así las ve el cliente)<textarea id="bs-accounts" rows="3" placeholder="Banco Popular · Ahorros · 812-345678-9 · A nombre de …">${esc(st.accounts)}</textarea></label>
        <div class="sect">Avisos de vencimiento</div>
        <label class="check"><input type="checkbox" id="bs-rem" ${st.reminders ? "checked" : ""}> En la app y por correo, 7, 3 y 1 día antes, y el día que vence</label>
        <label class="check">Días de gracia después de vencer <input type="number" id="bs-grace" min="0" max="60" value="${st.graceDays}" style="width:80px;margin:0 0 0 8px"></label>
        <div class="row-btns end"><button class="btn solid" id="bs-save">Guardar</button></div>
      </div>
    </div>
    <div class="card" style="margin-top:14px"><h2>Pagos en línea sin confirmar</h2>
      <p class="small muted">De los últimos 7 días. Cada 15 minutos se le pregunta a CardNET y a PayPal por los que no terminaron: si se cobraron, el plan se extiende solo. Azul no permite consultar: revísalo en su portal y apruébalo aquí.</p>
      ${online.length ? online.map((p) => `<div class="pend">
        <div class="grow"><div class="t">${esc(p.businessName)} · ${money(p.amount)}${p.usd ? " · " + usd(p.usd) : ""} ${ONLINE_STATE[p.state] || ""}</div>
          <div class="small muted">${esc(METHOD[p.method] || p.method)} · ${esc(planName(p.plan))} · ${monthsTxt(p.months)} · ${ago(p.at)}${p.order ? " · orden " + esc(p.order) : ""}${p.note ? " · " + esc(p.note) : ""}</div></div>
        ${p.state !== "practica" && (p.method === "tarjeta-cardnet" || p.method === "paypal") ? `<button class="btn small" data-verify="${p.id}">Verificar con el banco</button>` : ""}
        ${p.state !== "practica" ? `<button class="btn solid small" data-online-approve="${p.id}">Aprobar</button>` : ""}</div>`).join("")
        : `<p class="muted">No hay pagos en línea sin confirmar.</p>`}</div>
    <div class="card" style="margin-top:14px"><h2>Últimos pagos</h2>
      ${b.recent.length ? `<div class="tablewrap"><table><tr><th>Fecha</th><th>Negocio</th><th>Plan</th><th>Cómo</th><th>Monto</th><th>Estado</th><th>Hasta</th></tr>
      ${b.recent.map((p) => `<tr><td>${date(p.at)}</td><td><b>${esc(p.businessName)}</b></td><td>${esc(planName(p.plan))} · ${monthsTxt(p.months)}</td><td>${esc(METHOD[p.method] || p.method)}${p.card && p.card !== "PayPal" ? " · " + esc(p.card) : ""}${p.usd ? " · " + usd(p.usd) : ""}</td>
        <td>${money(p.amount)}</td><td>${p.state === "aprobado" ? '<span class="pill ACTIVE">Pagado</span>' : '<span class="pill READ_ONLY">Rechazado</span>'}</td><td>${date(p.until)}</td></tr>`).join("")}</table></div>`
      : `<p class="muted">Todavía no hay pagos.</p>`}</div>`;
  document.querySelectorAll("[data-approve]").forEach((btn) => btn.addEventListener("click", async () => {
    const p = b.pending.find((x) => x.id === +btn.dataset.approve);
    if (!confirm(`¿Aprobar ${money(p.amount)} de ${p.businessName}? Su plan se extiende ${monthsTxt(p.months)}.`)) return;
    try { await api(`/cobros/${p.id}/aprobar`, { method: "POST", body: {} }); toast("Pago aprobado: se le envió el recibo"); await load(); renderBilling(); } catch (err) { toast(err.message); }
  }));
  document.querySelectorAll("[data-verify]").forEach((btn) => btn.addEventListener("click", async () => {
    btn.disabled = true;
    try {
      const p = await api(`/cobros/${btn.dataset.verify}/verificar`, { method: "POST", body: {} });
      toast(p.state === "aprobado" ? "El banco confirmó el pago: el plan quedó extendido" : p.state === "cancelado" ? "El banco dice que no se cobró" : "El banco todavía no confirma el pago");
      renderBilling();
    } catch (err) { toast(err.message); btn.disabled = false; }
  }));
  document.querySelectorAll("[data-online-approve]").forEach((btn) => btn.addEventListener("click", async () => {
    const p = online.find((x) => x.id === +btn.dataset.onlineApprove);
    if (!confirm(`¿Ya viste en el portal del banco que se cobraron ${money(p.amount)} de ${p.businessName}${p.order ? " (orden " + p.order + ")" : ""}? Su plan se extiende ${monthsTxt(p.months)}.`)) return;
    try { await api(`/cobros/${p.id}/aprobar`, { method: "POST", body: {} }); toast("Pago aprobado: se le envió el recibo"); renderBilling(); } catch (err) { toast(err.message); }
  }));
  document.querySelectorAll("[data-reject]").forEach((btn) => btn.addEventListener("click", async () => {
    const note = prompt("¿Por qué lo rechazas? (le llega al cliente por correo)", "No encontramos la transferencia");
    if (note === null) return;
    try { await api(`/cobros/${btn.dataset.reject}/rechazar`, { method: "POST", body: { message: note } }); toast("Pago rechazado"); loadBadges(); renderBilling(); } catch (err) { toast(err.message); }
  }));
  document.querySelectorAll("[data-receipt]").forEach((btn) => btn.addEventListener("click", async () => {
    try {
      const res = await api(`/cobros/${btn.dataset.receipt}/comprobante`, { raw: true });
      const url = URL.createObjectURL(await res.blob());
      modal(`<h2>Comprobante</h2><img src="${url}" alt="Comprobante" style="width:100%;border-radius:12px;max-height:70vh;object-fit:contain"><div class="row-btns end"><button class="btn" data-close>Cerrar</button></div>`);
    } catch (err) { toast(err.message); }
  }));
  $("auto-on")?.addEventListener("change", async (e) => {
    const on = e.target.checked;
    if (!on && !confirm("¿Apagar el cobro automático? No se cobrará nada solo: a los negocios les llegarán los avisos de vencimiento para pagar.")) { e.target.checked = true; return; }
    try { await api("/cobros/auto", { method: "POST", body: { on } }); toast(on ? "Cobro automático encendido" : "Cobro automático apagado"); renderBilling(); }
    catch (err) { toast(err.message); e.target.checked = !on; }
  });
  document.querySelectorAll("[data-auto-retry]").forEach((a) => a.addEventListener("click", async (e) => {
    e.preventDefault();
    const r = b.auto.rows.find((x) => x.businessId === +a.dataset.autoRetry);
    if (!confirm(`¿Cobrar ahora ${money(r.amount)} a ${r.card} de ${r.business}?`)) return;
    try { const m = await api(`/cobros/auto/${r.businessId}/reintentar`, { method: "POST", body: {} }); toast(m.message); renderBilling(); } catch (err) { toast(err.message); }
  }));
  document.querySelectorAll("[data-auto-link]").forEach((a) => a.addEventListener("click", async (e) => {
    e.preventDefault();
    const r = b.auto.rows.find((x) => x.businessId === +a.dataset.autoLink);
    if (!confirm(`¿Enviarle a ${r.business} un correo con el enlace para pagar su plan?`)) return;
    try { const m = await api(`/cobros/auto/${r.businessId}/enlace`, { method: "POST", body: {} }); toast(m.message); } catch (err) { toast(err.message); }
  }));
  $("bs-save").addEventListener("click", async () => {
    try {
      await api("/cobros/ajustes", { method: "POST", body: { accounts: $("bs-accounts").value, graceDays: +$("bs-grace").value || 0, reminders: $("bs-rem").checked,
        card: $("bs-card").checked, cardProvider: $("bs-prov").value, paypalOn: $("bs-pp").checked, rate: Math.round((+$("bs-rate").value || 0) * 100), practice: $("bs-prac").checked } });
      toast("Ajustes de cobro guardados"); renderBilling();
    } catch (err) { toast(err.message); }
  });
}

// ---------- Vigilancia (2.7g) ----------
let vig = null;
const ago = (ms) => { const m = Math.round((Date.now() - ms) / 60000); return m < 1 ? "hace un momento" : m < 60 ? `hace ${m} ${m === 1 ? "minuto" : "minutos"}` : m < 1440 ? `hace ${Math.round(m / 60)} h` : `hace ${Math.round(m / 1440)} días`; };
const gb = (b) => (b / 1e9).toLocaleString("es-DO", { maximumFractionDigits: 1 }) + " GB";
const mbs = (b) => Math.round(b / 1048576) + " MB";
const PROBLEM = { disco: "el disco", memoria: "la memoria", copias: "las copias", ecf: "la facturación electrónica", errores: "los errores de la app" };
const ICON = { caida: "⏻", disco: "▤", memoria: "%", copias: "⧉", ecf: "!", errores: "⚠", prueba: "✓" };

async function renderVigilance(fresh) {
  if (!fresh) $("view").innerHTML = `<p class="muted">Cargando…</p>`;
  try { vig = fresh || await api("/vigilancia"); } catch (err) { $("view").innerHTML = `<h2>Vigilancia</h2><p class="error">${esc(err.message)}</p>`; return; }
  const h = vig.health, probs = h.problems;
  const dot = (bad, warn) => `<span class="${bad ? "dotbad" : warn ? "dotwarn" : "dotok"}"></span>`;
  const pct = (a, b) => b ? Math.round(a * 100 / b) : 0;
  const disk = pct(h.diskUsed, h.diskTotal), mem = pct(h.memUsed, h.memMax);
  const up = h.startedAt ? ago(h.startedAt).replace("hace ", "") : "—";
  $("view").innerHTML = `
    <div class="statusline ${probs.length ? "warn" : ""}">${dot(false, probs.length)}<div class="grow">${probs.length ? `${probs.length} ${probs.length === 1 ? "cosa" : "cosas"} por revisar: ${probs.map((p) => PROBLEM[p] || p).join(", ")}` : "Todo funciona bien"}
      <small>· revisado ${h.checkedAt ? ago(h.checkedAt) : "al arrancar"} · versión ${esc(h.version)} · encendido ${up}</small></div><button class="btn small" id="vig-check">Revisar ahora</button></div>
    <div class="health">
      <div class="hcard"><div class="k">${dot(probs.includes("disco"), disk >= 70)}Disco</div><div class="v">${disk} %</div><div class="s">${gb(h.diskUsed)} de ${gb(h.diskTotal)} usados</div><div class="bar ${disk >= 70 ? "warn" : ""}"><span style="width:${disk}%"></span></div></div>
      <div class="hcard"><div class="k">${dot(probs.includes("memoria"), mem >= 80)}Memoria de Java</div><div class="v">${mem} %</div><div class="s">${mbs(h.memUsed)} de ${mbs(h.memMax)} · ${h.openBusinesses} ${h.openBusinesses === 1 ? "negocio abierto" : "negocios abiertos"}</div><div class="bar ${mem >= 80 ? "warn" : ""}"><span style="width:${mem}%"></span></div></div>
      <div class="hcard"><div class="k">${dot(probs.includes("copias"), !h.backupsOn)}Copias de la noche</div><div class="v">${!h.backupsOn ? "Apagadas" : !h.backupLastRun ? "Sin copias" : h.backupOk ? "Sanas" : "Con fallas"}</div>
        <div class="s">${h.backupLastRun ? dateTime(h.backupLastRun) + " · " + h.backupCount + " copias" + (h.backupCloud ? " · en Spaces" : "") : "Todavía no se ha hecho ninguna"}${h.backupError ? " · " + esc(h.backupError) : ""}</div></div>
      <div class="hcard"><div class="k">${dot(probs.includes("ecf"), false)}Facturación electrónica</div><div class="v">${h.ecfRejected}</div><div class="s">rechazados o por revisar · ${h.ecfStuck} atascados${h.ecfCheckedAt ? " · contado " + ago(h.ecfCheckedAt) : ""}</div></div>
    </div>
    <div class="cols2" style="margin-top:14px">
      <div class="card">
        <h2>Alertas por correo</h2><p class="small muted">Te escribimos cuando algo necesita atención, y otra vez cuando se arregla.</p>
        <div class="mailrow"><label>Correo para las alertas<input id="vig-email" type="email" value="${esc(vig.email)}" placeholder="tucorreo@ejemplo.com"></label><button class="btn solid" id="vig-save">Guardar</button></div>
        <div class="okline">${vig.mailConfigured ? `<span class="dotok"></span> El servidor puede enviar correos (Resend).` : `<span class="dotbad"></span> El servidor todavía no puede enviar correos: en el servidor ejecuta <b>vitrina-correo</b>.`}
          <button class="linkbtn" id="vig-test" ${vig.email ? "" : "disabled"}>Enviar una prueba</button></div>
        <div class="sect">Avisar cuando</div>
        <div class="checks">${Object.entries({ caida: "El servidor no responde", disco: "El disco pasa del 85 %", copias: "Falla una copia de la noche", memoria: "La memoria pasa del 90 %", ecf: "Hay e-CF rechazados o atascados", errores: "La app da errores seguidos" })
          .map(([k, t]) => `<label class="check"><input type="checkbox" data-kind="${k}" ${vig.kinds[k] ? "checked" : ""}> ${esc(t)}</label>`).join("")}</div>
        <div class="tip">Si se apaga el Droplet completo, nadie dentro puede avisar. Para eso, crea un vigilante externo gratis (por ejemplo UptimeRobot) que abra <b>${esc(location.origin)}/salud</b> cada 5 minutos.</div>
      </div>
      <div class="card">
        <h2>Avisos recientes</h2><p class="small muted">Lo que se te avisó por correo.</p>
        ${vig.alerts.length ? vig.alerts.map((a) => `<div class="alrow">
          <div class="alicon ${a.kind === "prueba" || a.resolvedAt && a.kind !== "caida" ? "ok" : a.kind === "memoria" || a.kind === "disco" ? "warn" : "bad"}">${ICON[a.kind] || "!"}</div>
          <div class="grow"><div class="t">${esc(a.title)}</div><div class="small muted">${dateTime(a.at)}${a.resolvedAt ? (a.kind === "prueba" ? "" : " → se normalizó " + dateTime(a.resolvedAt)) : " · sigue pendiente"}${a.kind === "prueba" ? " · " + esc(a.detail) : ""}${!a.sent && a.kind !== "prueba" ? " · no se envió correo" : ""}</div></div>
          ${a.kind === "prueba" ? "" : a.resolvedAt ? '<span class="pill ACTIVE">Resuelto</span>' : '<span class="pill READ_ONLY">Activo</span>'}</div>`).join("")
          : `<p class="muted">Todavía no hay avisos.</p>`}
      </div>
    </div>`;
  $("vig-check").addEventListener("click", async () => { $("vig-check").disabled = true; try { renderVigilance(await api("/vigilancia/revisar", { method: "POST", body: {} })); loadBadges(); } catch (err) { toast(err.message); $("vig-check").disabled = false; } });
  $("vig-save").addEventListener("click", async () => { try { renderVigilance(await api("/vigilancia/correo", { method: "POST", body: { email: $("vig-email").value } })); toast("Correo de las alertas guardado"); } catch (err) { toast(err.message); } });
  $("vig-test").addEventListener("click", async () => { $("vig-test").disabled = true; try { renderVigilance(await api("/vigilancia/prueba", { method: "POST", body: {} })); toast("Prueba enviada: revisa tu correo"); } catch (err) { toast(err.message); $("vig-test").disabled = false; } });
  document.querySelectorAll("[data-kind]").forEach((c) => c.addEventListener("change", async () => {
    try { vig = await api("/vigilancia/avisos", { method: "POST", body: { kind: c.dataset.kind, on: c.checked } }); toast(c.checked ? "Se avisará" : "Ya no se avisará"); } catch (err) { toast(err.message); c.checked = !c.checked; }
  }));
}

// ---------- Errores de la app (2.7g) ----------
let errFilter = false, errSel = null;
async function renderErrors() {
  $("view").innerHTML = `<p class="muted">Cargando…</p>`;
  let list, other;
  try { [list, other] = await Promise.all([api(`/errores${errFilter ? "?resueltos=1" : ""}`), api(`/errores${errFilter ? "" : "?resueltos=1"}`)]); }
  catch (err) { $("view").innerHTML = `<h2>Errores de la app</h2><p class="error">${esc(err.message)}</p>`; return; }
  const open = errFilter ? other.length : list.length, solved = errFilter ? list.length : other.length;
  $("view").innerHTML = `
    <div class="bhead" style="margin-top:0"><div class="grow"><h1>Errores de la app</h1><div class="muted">Cuando la app se cierra por un error en un equipo, lo reporta al abrirla otra vez. Los iguales se juntan.</div></div>
      <div class="row-btns"><button class="chip ${errFilter ? "" : "on"}" data-ef="0">Sin resolver · ${open}</button><button class="chip ${errFilter ? "on" : ""}" data-ef="1">Resueltos · ${solved}</button></div></div>
    <div class="card">${list.length ? `<div class="tablewrap"><table class="errtable">
      <tr><th>Error</th><th>Veces</th><th>Negocios</th><th>Equipos</th><th>Última vez</th><th></th></tr>
      ${list.map((e) => `<tr><td><div class="errmsg">${esc(e.type)}</div><div class="errwhere">${esc([e.where, e.screen].filter(Boolean).join(" · "))}</div></td>
        <td><span class="count ${e.count < 3 ? "low" : ""}">${e.count}</span></td><td>${esc(e.businesses.join(", ") || "—")}</td>
        <td><span class="plat">${esc(e.platforms.join(", "))} ${esc(e.versions.join(", "))} · ${e.devices} ${e.devices === 1 ? "equipo" : "equipos"}</span></td>
        <td>${dateTime(e.last)}</td><td><button class="btn small" data-err="${esc(e.fingerprint)}">Ver</button></td></tr>`).join("")}</table></div>`
      : `<p class="muted">${errFilter ? "No hay errores resueltos." : "Ningún error sin resolver. 🎉"}</p>`}</div>
    <div id="err-detail"></div>`;
  document.querySelectorAll("[data-ef]").forEach((b) => b.addEventListener("click", () => { errFilter = b.dataset.ef === "1"; errSel = null; renderErrors(); }));
  document.querySelectorAll("[data-err]").forEach((b) => b.addEventListener("click", () => showError(b.dataset.err)));
  if (errSel) showError(errSel);
}

async function showError(fp) {
  errSel = fp;
  const box = $("err-detail"); if (!box) return;
  try {
    const e = await api(`/errores/${encodeURIComponent(fp)}`);
    box.innerHTML = `<div class="card" style="margin-top:14px">
      <div class="title-row"><h2>${esc(e.type.split(":")[0])}${e.screen ? " en " + esc(e.screen) : ""}</h2>${e.resolved ? '<span class="pill ACTIVE">Resuelto</span>' : '<button class="btn small" id="err-solve">Marcar resuelto</button>'}</div>
      <p class="small muted" style="margin:0">Primera vez: ${dateTime(e.first)} · ${e.count} veces · ${esc(e.platforms.join(", "))} ${esc(e.versions.join(", "))}${e.models.length ? " (" + esc(e.models.join(", ")) + ")" : ""} · ${esc(e.businesses.join(", ") || "—")}</p>
      <div class="stack">${esc(e.stack)}</div></div>`;
    box.scrollIntoView({ behavior: "smooth", block: "start" });
    $("err-solve")?.addEventListener("click", async () => {
      try { await api(`/errores/${encodeURIComponent(fp)}/resolver`, { method: "POST", body: {} }); errSel = null; toast("Marcado como resuelto: si vuelve a pasar, aparece otra vez"); renderErrors(); loadBadges(); }
      catch (err) { toast(err.message); }
    });
  } catch (err) { box.innerHTML = `<p class="error">${esc(err.message)}</p>`; }
}

// ---------- Versiones (versión mínima obligatoria) ----------
let verSel = null;
const dayWords = (ms) => new Date(ms).toLocaleDateString("es-DO", { weekday: "long", day: "numeric", month: "long", timeZone: "America/Santo_Domingo" });

async function renderVersions() {
  $("view").innerHTML = `<p class="muted">Cargando…</p>`;
  let req, view;
  try { [req, view] = await Promise.all([api("/version-minima"), api("/versiones")]); }
  catch (err) { $("view").innerHTML = `<h2>Versiones</h2><p class="error">${esc(err.message)}</p>`; return; }
  const left = req.deadline ? days(req.deadline) : null;
  const status = !req.minVersion ? `<p class="muted small" style="margin:2px 0 0">No se pide ninguna versión: todos los equipos cobran.</p>`
    : left > 0 ? `<p class="small" style="margin:2px 0 0">Desde el <b>${esc(dayWords(req.deadline))}</b> las versiones menores que <b>${esc(req.minVersion)}</b> no cobran. Faltan ${left} ${left === 1 ? "día" : "días"}: la app ya les avisa.</p>`
    : `<p class="small" style="margin:2px 0 0;color:var(--danger)"><b>Ya está activo:</b> las versiones menores que ${esc(req.minVersion)} no cobran ni guardan (pueden ver todo).</p>`;
  const latestNote = req.latest
    ? `Última publicada: <b>${esc(req.latest)}</b>. No se puede pedir una versión que todavía no está publicada.`
    : `⚠ No se pudo saber cuál es la última versión publicada. Revisa que la que pidas ya esté publicada.`;
  const behind = view.groups.filter((g) => g.version && !g.upToDate);
  const tag = (g) => !g.version ? `<span class="pill">Sin dato</span>` : g.upToDate ? `<span class="pill ACTIVE">Al día</span>` : `<span class="pill GRACE">Debe actualizar</span>`;
  $("view").innerHTML = `
    <div class="bhead" style="margin-top:0"><div class="grow"><h1>Versión mínima obligatoria</h1>${status}</div></div>
    <div class="cols2">
      <div class="card">
        <h2>Pedir actualizar</h2>
        <div class="vgrid">
          <label>Versión mínima<input id="v-min" placeholder="${esc(req.latest || "1.80.0")}" value="${esc(req.minVersion || "")}" inputmode="decimal" autocomplete="off"></label>
          <label>Desde (se deja de cobrar)<input id="v-day" type="date" value="${esc(req.deadlineDay || "")}"></label>
        </div>
        <label>Mensaje para los negocios (opcional)<input id="v-msg" maxlength="300" placeholder="Ej.: Arreglo del ITBIS en las notas de crédito." value="${esc(req.message || "")}"></label>
        <div class="row-btns" style="justify-content:flex-end;margin-top:14px">
          ${req.minVersion ? `<button class="btn" id="v-clear" style="color:var(--brand)">Quitar requisito</button>` : ""}
          <button class="btn solid" id="v-save">Guardar</button>
        </div>
        <p class="muted small" style="margin:12px 0 0">${latestNote}</p>
        <p class="muted small" style="margin:6px 0 0">Antes de la fecha la app avisa una vez al día. Desde la fecha, la versión vieja puede ver todo pero no cobrar; las ventas hechas sin internet entran igual.</p>
      </div>
      <div class="card">
        <h2>Equipos por versión</h2>
        ${view.groups.length ? `<div class="tablewrap"><table class="vtable">
          <tr><th>Versión</th><th class="num">Equipos</th><th class="num">Negocios</th><th></th></tr>
          ${view.groups.map((g) => `<tr class="clickable ${verSel === g.version ? "sel" : ""}" data-ver="${esc(g.version)}"><td><b>${esc(g.version || "Sin dato")}</b></td>
            <td class="num">${g.devices}</td><td class="num">${g.businesses}</td><td>${tag(g)}</td></tr>`).join("")}</table></div>
          <p class="muted small" style="margin:10px 0 0">Toca una versión para ver qué negocios la tienen y llamarlos. Equipos usados en los últimos ${view.days} días${behind.length ? ` · ${behind.reduce((s, g) => s + g.devices, 0)} deben actualizar` : ""}.</p>`
          : `<p class="muted">Todavía no hay equipos que hayan dicho su versión. Aparecen al abrir la app.</p>`}
        <div id="ver-detail"></div>
      </div>
    </div>`;
  const save = async (body, ok) => {
    try {
      const r = await api("/version-minima", { method: "POST", body });
      toast(r.warning || ok); renderVersions();
    } catch (err) { toast(err.message); }
  };
  $("v-save").addEventListener("click", () => {
    const minVersion = $("v-min").value.trim(), deadline = $("v-day").value;
    if (!/^\d{1,4}\.\d{1,4}\.\d{1,4}$/.test(minVersion)) { toast("Escribe la versión con tres números, por ejemplo 1.80.0"); $("v-min").focus(); return; }
    if (!deadline) { toast("Elige desde qué día se deja de cobrar"); $("v-day").focus(); return; }
    save({ minVersion, deadline, message: $("v-msg").value.trim() }, "Guardado: la app avisa a los equipos con una versión menor");
  });
  $("v-clear")?.addEventListener("click", () => {
    modal(`<h2>Quitar el requisito</h2><p>Todos los equipos vuelven a cobrar, tengan la versión que tengan.</p>
      <div class="row-btns" style="justify-content:flex-end"><button class="btn" data-close>Cancelar</button><button class="btn solid" id="v-clear-ok">Quitar</button></div>`);
    $("v-clear-ok").addEventListener("click", () => { closeModal(); save({ minVersion: null }, "Requisito quitado: todos cobran"); });
  });
  document.querySelectorAll("[data-ver]").forEach((tr) => tr.addEventListener("click", () => { verSel = verSel === tr.dataset.ver ? null : tr.dataset.ver; renderVersions(); }));
  const g = view.groups.find((x) => x.version === verSel);
  if (g) {
    const wa = (n) => waNumber(n) ? "https://wa.me/" + waNumber(n) : "";
    $("ver-detail").innerHTML = `<h3>${g.version ? "Versión " + esc(g.version) : "Sin dato de versión"} · ${g.businesses} ${g.businesses === 1 ? "negocio" : "negocios"}</h3>
      <div class="list">${g.list.map((b) => `<div class="card item vbiz" data-biz="${b.id}"><div class="main"><div class="name">${esc(b.name)}</div>
        <div class="sub">${b.devices} ${b.devices === 1 ? "equipo" : "equipos"} · último uso ${dateTime(b.lastUse)}</div></div>
        ${wa(b.whatsapp) ? `<a class="btn small" href="${wa(b.whatsapp)}" target="_blank" rel="noopener" data-stop>WhatsApp</a>` : `<span class="muted small">Sin WhatsApp</span>`}</div>`).join("")}</div>`;
    document.querySelectorAll("[data-stop]").forEach((a) => a.addEventListener("click", (e) => e.stopPropagation()));
    bindRows();
  }
}

// ---------- Actividad ----------
async function renderActivity() {
  $("view").innerHTML = `<h2>Actividad del panel</h2><p class="muted">Lo que se hizo desde este panel.</p><div id="act" class="muted">Cargando…</div>`;
  try {
    const list = await api("/actividad");
    $("act").innerHTML = list.length ? `<div class="card"><table><tr><th>Cuándo</th><th>Qué</th><th>Detalle</th></tr>${list.map((a) =>
      `<tr><td>${dateTime(a.at)}</td><td><b>${esc(a.action)}</b></td><td>${esc(a.detail)}</td></tr>`).join("")}</table></div>` : "Todavía no hay actividad.";
  } catch (err) { $("act").textContent = err.message; }
}

// ---------- inicio ----------
(async () => {
  if (!sessionStorage.getItem(KEY)) return logout();
  try { await load(); $("app").classList.remove("hidden"); show("resumen"); } catch (_) { logout(); }
})();

/** WhatsApp del dueño para wa.me: solo números; 10 dígitos de RD llevan el 1 delante. */
function waNumber(t) { const d = String(t || "").replace(/\D/g, ""); return d.length === 10 ? "1" + d : d; }
