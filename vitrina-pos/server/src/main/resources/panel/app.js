// Panel Vitrina: el panel del dueño de Vitrina POS. Usa la API /admin/v1 del mismo servidor: con la clave del panel (y el
// código de la app de códigos, si está encendido) se pide una sesión corta que se cierra a los 15 minutos sin uso.
// En el celular: menú abajo (Inicio, Negocios, Cobros, Planes, Más). En la computadora: menú a la izquierda.
"use strict";

/** La sesión del panel (no la clave): se guarda solo en esta pestaña y cada pedido la renueva. */
const KEY = "vitrina.panel.sesion";
sessionStorage.removeItem("vitrina.panel.clave"); // la de antes guardaba la clave del panel
const IDLE_MS = 15 * 60000;
const DAY = 86400000;
const MODULES = {
  ventas: "Ventas y caja", inventario: "Inventario", taller: "Taller", imei: "IMEI y serie", variantes: "Variantes",
  cotizaciones: "Cotizaciones", etiquetas: "Etiquetas", facturacion: "Facturación electrónica", actividad: "Actividad", spa: "Centro de masajes", carwash: "Lavadero",
  farmacia: "Farmacia", seguros: "Seguros (ARS)", pedido: "Pedido sugerido", reservas: "Reservas en línea", membresias: "Membresías",
  pantalla: "Pantalla en la TV", comisiones: "Comisiones",
};
const MOD_DESC = {
  inventario: "Compras, conteos, mermas y transferencias", taller: "Órdenes de reparación y garantía", imei: "Control por número de serie",
  variantes: "Tallas, colores y modelos", cotizaciones: "Cotizaciones que se vuelven venta", etiquetas: "Etiquetas con código de barras",
  facturacion: "e-CF ante la DGII desde la nube", actividad: "Quién hizo qué y cuándo",
  spa: "Paquetes, agenda y terapeutas", carwash: "Turnos con ticket, bahías, lavadores, reservas y pantalla de turnos",
  farmacia: "Lotes y vencimientos, equivalentes y libro de controlados", pedido: "Lo que hace falta pedir al proveedor",
  reservas: "El cliente reserva desde su celular", membresias: "Planes mensuales para clientes", pantalla: "TV para clientes: ofertas, precios y turnos", comisiones: "Comisiones de terapeutas", seguros: "Ventas con seguro, reclamaciones a las ARS, pagos y glosas",
};
const TYPES = { PHONES: "Celulares", REPAIR: "Taller", COLMADO: "Colmado", SUPER: "Supermercado", HARDWARE: "Ferretería", CLOTHES: "Ropa y calzado", PHARMACY: "Farmacia", SPA: "Centro de masajes", CARWASH: "Lavadero", OTHER: "Otro" };
const STATES = { TRIAL: "Prueba", ACTIVE: "Al día", GRACE: "Pago pendiente", READ_ONLY: "Vencido", SUSPENDED: "Suspendido" };
const STATE_CLS = { TRIAL: "cb", ACTIVE: "cg", GRACE: "cw", READ_ONLY: "cr", SUSPENDED: "cr" };
const ENVS = { TEST: "Pruebas", CERT: "Certificación", PROD: "Producción" };
const PLAN_KINDS = { GENERAL: "Generales", PHARMACY: "Farmacia", CARWASH: "Lavadero", SPA: "Masajes" };
/** Módulos de un tipo de negocio (los demás son generales). */
const MOD_KIND = { farmacia: ["PHARMACY"], seguros: ["PHARMACY"], pedido: ["PHARMACY"], carwash: ["CARWASH"], spa: ["SPA"], comisiones: ["SPA"], reservas: ["CARWASH", "SPA"], membresias: ["CARWASH", "SPA"] };
/** Módulos que van siempre en todos los planes (Ventas y caja). */
const ALWAYS = new Set(["ventas"]);
const kindModules = (kind) => Object.keys(MODULES).filter((k) => !MOD_KIND[k] || MOD_KIND[k].includes(kind));
/** Meses gratis al pagar el año (igual que dice la página web: "2 meses gratis"). */
const FREE_MONTHS = 2;
const yearlyOf = (monthly) => Math.round(monthly * (12 - FREE_MONTHS) / 100) * 100;
const METHOD = { transferencia: "Transferencia", azul: "Tarjeta (Azul)", paypal: "PayPal", manual: "Registrado en el panel",
  "tarjeta-azul": "Tarjeta (Azul)", "tarjeta-cardnet": "Tarjeta (CardNET)", practica: "Práctica (no se cobró)" };
const AUTO_STATE = { programado: ["Programado", "cm"], cobrado: ["Cobrado", "cg"], practica: ["Práctica", "cb"], cobrando: ["Cobrando…", "cw"],
  sin_respuesta: ["Sin respuesta del banco", "cw"], fallo: ["Falló", "cr"], apagada: ["Apagada", "cm"], vencida: ["Tarjeta vencida", "cr"] };
const MON = ["ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic"];
const MONTH = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
const WD = ["Domingo", "Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado"];

let businesses = [], plans = [];
/** Lo que se carga aparte (Inicio, el menú Más y los números del menú). */
const S = { home: null, vig: null, backups: null, bill: null, errors: null, seasons: null, tab: "inicio", path: "", stack: [], dirty: null };
let query = "", filter = "all", plansKind = "GENERAL", actFilter = "all", errFilter = false, verSel = null, installEvent = null;

// ---------- utilidades ----------
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
/** "RD$ 3,490" (con centavos solo si los hay). */
const rd = (c) => { const v = (c || 0) / 100; return "RD$ " + v.toLocaleString("en-US", { minimumFractionDigits: v % 1 ? 2 : 0, maximumFractionDigits: 2 }); };
const usd = (c) => "US$ " + (c / 100).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const dS = (ms) => { if (!ms) return "—"; const d = new Date(ms); return `${d.getDate()} ${MON[d.getMonth()]}`; };
const dY = (ms) => { if (!ms) return "—"; const d = new Date(ms); return `${d.getDate()} ${MON[d.getMonth()]} ${d.getFullYear()}`; };
const hm = (ms) => new Date(ms).toLocaleTimeString("es-DO", { hour: "numeric", minute: "2-digit" });
const dT = (ms) => ms ? `${dS(ms)} · ${hm(ms)}` : "—";
const fday = (iso) => { if (!iso) return "—"; const d = new Date(iso + "T12:00:00"); return `${WD[d.getDay()].slice(0, 3).toLowerCase()} ${d.getDate()} ${MON[d.getMonth()]} ${d.getFullYear()}`; };
const sod = (ms) => { const d = new Date(ms); d.setHours(0, 0, 0, 0); return d.getTime(); };
/** Días de calendario desde hoy (0 = hoy, 1 = mañana, -1 = ayer). */
const dd = (ms) => ms ? Math.round((sod(ms) - sod(Date.now())) / DAY) : null;
const ago = (ms) => { const m = Math.round((Date.now() - ms) / 60000); return m < 1 ? "hace un momento" : m < 60 ? `hace ${m} ${m === 1 ? "minuto" : "minutos"}` : m < 1440 ? `hace ${Math.round(m / 60)} h` : `hace ${Math.round(m / 1440)} ${Math.round(m / 1440) === 1 ? "día" : "días"}`; };
const plural = (n, one, many) => `${n} ${n === 1 ? one : many}`;
const until = (b) => Math.max(b.paidUntil || 0, b.trialUntil || 0) || null;
const planOf = (b) => plans.find((p) => p.id === b.plan);
const planName = (id) => plans.find((p) => p.id === id)?.name || id || "—";
const monthsTxt = (m) => m === 12 ? "1 año" : m === 1 ? "1 mes" : m + " meses";
// Un pago de cambio de plan dice "Cambio a <plan>" (para verlo claro al aprobar); los demás, el plan.
const payPlan = (p) => p.changeTo ? "Cambio a " + planName(p.changeTo) : planName(p.plan);
const STOP = new Set(["y", "e", "de", "del", "la", "el", "los", "las", "and", "&"]);
const initials = (name) => String(name || "").replace(/[^\p{L}\p{N}\s]/gu, " ").split(/\s+/).filter((w) => w && !STOP.has(w.toLowerCase())).slice(0, 2).map((w) => w[0].toUpperCase()).join("") || "?";
const bizName = (id) => businesses.find((b) => b.id === +id)?.name || "Negocio " + id;
const size = (b) => !b ? "—" : b < 1048576 ? Math.max(1, Math.round(b / 1024)) + " KB" : (b / 1048576).toFixed(1) + " MB";
const gb = (b) => (b / 1e9).toLocaleString("es-DO", { maximumFractionDigits: 1 });
const isDesk = () => window.matchMedia("(min-width: 900px)").matches;
/** Color del cuadrito con las iniciales: rojo si está suspendido o vencido; si no, uno fijo según el nombre. */
function avCls(b) {
  if (b.state === "SUSPENDED" || b.state === "READ_ONLY") return "cr";
  let h = 0; for (const ch of String(b.name)) h = (h * 31 + ch.codePointAt(0)) >>> 0;
  return ["cg", "cw", "cb", "cp"][h % 4];
}
const av = (b, big) => `<span class="av ${big ? "big " : ""}${avCls(b)}" aria-hidden="true">${esc(initials(b.name))}</span>`;
/** "Suspendido · falta de pago" / "Suspendido · otra razón". */
const suspText = (b) => "Suspendido · " + (b.suspendedReason === "pago" ? "falta de pago" : "otra razón");
const stateChip = (state, b) => `<span class="chip ${STATE_CLS[state] || "cm"}">${esc(b && state === "SUSPENDED" ? suspText(b) : STATES[state] || state)}</span>`;
function leftText(b) {
  if (b.state === "SUSPENDED") return b.suspendedSince ? "desde " + dS(b.suspendedSince) : "";
  const d = dd(until(b));
  if (d === null) return "";
  return d > 1 ? `${d} días` : d === 1 ? "1 día" : d === 0 ? "hoy" : `hace ${plural(-d, "día", "días")}`;
}
const soonText = (d) => d <= 0 ? "hoy" : d === 1 ? "mañana" : `en ${d} días`;
const waNumber = (t) => { const d = String(t || "").replace(/\D/g, ""); return d.length === 10 ? "1" + d : d; };
/** Lo que paga al mes: plan + extras. */
function monthlyOf(b) {
  const plan = planOf(b), prices = b.extraPrices || {};
  return (plan?.monthly || 0) + (b.extras || []).filter((k) => !plan?.modules.includes(k)).reduce((t, k) => t + (prices[k] || 0), 0);
}

function toast(msg) {
  const t = $("toast"); t.textContent = msg; t.classList.remove("hidden");
  clearTimeout(toast.timer); toast.timer = setTimeout(() => t.classList.add("hidden"), 3800);
}
/** [bottom]: en el celular sale como hoja desde abajo (formularios largos); en la computadora, igual que las demás. */
function modal(html, bottom = false) {
  $("modal-card").innerHTML = (bottom ? '<div class="grab" aria-hidden="true"></div>' : "") + html;
  $("modal").classList.toggle("bottom", bottom); $("modal").classList.remove("hidden");
  setTimeout(() => ($("modal-card").querySelector("[autofocus], input, button.btn") || $("modal-card")).focus?.(), 30);
}
function closeModal() { $("modal").classList.add("hidden"); }
$("modal").addEventListener("click", (e) => { if (e.target.id === "modal" || e.target.closest("[data-close]")) closeModal(); });
document.addEventListener("keydown", (e) => { if (e.key === "Escape") { closeModal(); closeSheet(); } });
/** Preguntar antes de algo que no se deshace fácil. */
function ask(title, text, ok = "Sí", danger = false) {
  return new Promise((resolve) => {
    modal(`<h2>${esc(title)}</h2><p class="mu">${text}</p>
      <div class="end"><button class="btn2" data-close id="ask-no">Cancelar</button><button class="${danger ? "btn2 danger" : "btn"}" id="ask-yes">${esc(ok)}</button></div>`);
    $("ask-yes").addEventListener("click", () => { closeModal(); resolve(true); });
    $("ask-no").addEventListener("click", () => resolve(false));
  });
}
function askText(title, text, value, ok) {
  return new Promise((resolve) => {
    modal(`<h2>${esc(title)}</h2><p class="mu">${text}</p><label for="ask-in">Mensaje</label><textarea id="ask-in" rows="3">${esc(value)}</textarea>
      <div class="end"><button class="btn2" data-close id="ask-no">Cancelar</button><button class="btn" id="ask-yes">${esc(ok)}</button></div>`);
    $("ask-yes").addEventListener("click", () => { const v = $("ask-in").value; closeModal(); resolve(v); });
    $("ask-no").addEventListener("click", () => resolve(null));
  });
}

/** Último uso del panel (tocar, escribir) y último pedido al servidor: para cerrar la sesión a los 15 minutos sin uso. */
let lastUse = Date.now(), lastCall = Date.now();
async function api(path, opts = {}) {
  const key = sessionStorage.getItem(KEY);
  const res = await fetch("/admin/v1" + path, {
    method: opts.method || "GET", cache: "no-store",
    headers: { Authorization: "Bearer " + key, ...(opts.body ? { "Content-Type": "application/json" } : {}) },
    body: opts.body ? JSON.stringify(opts.body) : undefined,
  });
  // Cada pedido bueno trae la sesión renovada (otros 15 minutos).
  const renewed = res.headers.get("X-Panel-Sesion");
  if (renewed && sessionStorage.getItem(KEY)) { sessionStorage.setItem(KEY, renewed); lastCall = Date.now(); }
  if (res.status === 401) { logout(sessionStorage.getItem(KEY) ? "closed" : ""); throw new Error("La sesión del panel se cerró"); }
  if (!res.ok) {
    let msg = "El servidor respondió " + res.status;
    try { msg = (await res.json()).error || msg; } catch (_) {}
    throw new Error(msg);
  }
  return opts.raw ? res : res.json();
}
const post = (path, body = {}) => api(path, { method: "POST", body });

// ---------- entrar / salir ----------
const LOGOUT_NOTE = {
  idle: "La sesión del panel se cerró porque pasaron 15 minutos sin uso. Entra otra vez.",
  closed: "La sesión del panel se cerró. Entra otra vez.",
};
/** [why]: "idle" (15 minutos sin uso), "closed" (el servidor la cerró) o nada (tocó Salir). */
function logout(why) {
  sessionStorage.removeItem(KEY); $("app").classList.add("hidden"); closeSheet(); closeModal();
  const note = typeof why === "string" ? LOGOUT_NOTE[why] : "";
  $("login-note").textContent = note || ""; $("login-note").classList.toggle("hidden", !note);
  $("login").classList.remove("hidden");
  loginInfo();
}
/** Si el servidor pide el código de la app (vitrina-panel-2fa), se muestran los 6 cuadritos. */
let needCode = false;
async function loginInfo() {
  try {
    const r = await fetch("/admin/v1/entrar", { cache: "no-store" });
    if (r.status === 403) { $("login-error").textContent = "El panel no está disponible desde esta conexión."; return; }
    needCode = !!(await r.json()).twoFactor;
  } catch (_) { needCode = true; }
  $("login-2fa").classList.toggle("hidden", !needCode);
}
const codeBoxes = () => [...$("code-boxes").querySelectorAll("input")];
const codeValue = () => codeBoxes().map((i) => i.value).join("");
function fillCode(digits, from = 0) {
  const boxes = codeBoxes();
  [...digits].slice(0, 6 - from).forEach((d, i) => { boxes[from + i].value = d; });
  const next = boxes.find((b) => !b.value);
  (next || boxes[5]).focus();
  if (!next && $("login-key").value.trim()) $("login-form").requestSubmit();
}
codeBoxes().forEach((box, i) => {
  box.addEventListener("input", () => {
    const d = box.value.replace(/\D/g, "");
    box.value = "";
    if (d) fillCode(d, i);
  });
  box.addEventListener("keydown", (e) => {
    if (e.key === "Backspace" && !box.value && i > 0) { e.preventDefault(); const p = codeBoxes()[i - 1]; p.value = ""; p.focus(); }
    else if (e.key === "ArrowLeft" && i > 0) codeBoxes()[i - 1].focus();
    else if (e.key === "ArrowRight" && i < 5) codeBoxes()[i + 1].focus();
  });
  box.addEventListener("paste", (e) => {
    const d = (e.clipboardData?.getData("text") || "").replace(/\D/g, "");
    if (d) { e.preventDefault(); codeBoxes().forEach((b) => (b.value = "")); fillCode(d, 0); }
  });
});
$("login-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("login-error").textContent = "";
  const code = codeValue();
  if (needCode && code.length !== 6) { $("login-error").textContent = "Escribe los 6 números de tu app de códigos."; (codeBoxes().find((b) => !b.value) || codeBoxes()[0]).focus(); return; }
  $("login-go").disabled = true;
  try {
    const res = await fetch("/admin/v1/entrar", { method: "POST", cache: "no-store", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ token: $("login-key").value.trim(), code }) });
    let body = {};
    try { body = await res.json(); } catch (_) {}
    if (!res.ok) throw new Error(body.error || "No se pudo entrar (" + res.status + ")");
    sessionStorage.setItem(KEY, body.token);
    lastUse = lastCall = Date.now();
    await load();
    $("login-key").value = ""; codeBoxes().forEach((b) => (b.value = ""));
    $("login-note").classList.add("hidden");
    $("login").classList.add("hidden"); $("app").classList.remove("hidden");
    route(); loadSide();
  } catch (err) {
    sessionStorage.removeItem(KEY); $("login-error").textContent = err.message;
    codeBoxes().forEach((b) => (b.value = ""));
    if (needCode) codeBoxes()[0].focus();
  } finally { $("login-go").disabled = false; }
});
// 15 minutos sin tocar el panel: se cierra solo. Mientras se usa, cada 4 minutos se le avisa al servidor (renueva la sesión).
const loggedIn = () => !!sessionStorage.getItem(KEY) && !$("app").classList.contains("hidden");
function checkIdle() { if (loggedIn() && Date.now() - lastUse >= IDLE_MS) logout("idle"); }
for (const ev of ["pointerdown", "keydown", "wheel", "touchstart"]) {
  document.addEventListener(ev, () => {
    if (!loggedIn()) return;
    checkIdle();
    if (!loggedIn()) return;
    lastUse = Date.now();
    if (lastUse - lastCall > 4 * 60000) { lastCall = lastUse; api("/sesion").catch(() => {}); }
  }, { passive: true, capture: true });
}
setInterval(checkIdle, 20000);
document.addEventListener("visibilitychange", () => { if (!document.hidden) checkIdle(); });
for (const id of ["side-logout", "sheet-logout"]) $(id).addEventListener("click", () => logout());
for (const id of ["side-install", "sheet-install"]) $(id).addEventListener("click", installApp);

async function load() {
  let mods;
  [businesses, plans, mods] = await Promise.all([api("/negocios"), api("/planes"), api("/modulos").catch(() => null)]);
  if (mods && mods.length) applyModules(mods);
}
/** Los módulos y sus nombres vienen del servidor: uno nuevo aparece solo en los planes y en los extras. */
function applyModules(list) {
  for (const k of Object.keys(MODULES)) delete MODULES[k];
  for (const k of Object.keys(MOD_KIND)) delete MOD_KIND[k];
  const sorted = [...list.filter((m) => m.siempre), ...list.filter((m) => !m.siempre)];
  for (const m of sorted) {
    MODULES[m.key] = m.nombre || m.key;
    if (m.descripcion) MOD_DESC[m.key] = m.descripcion;
    if (m.tipos && m.tipos.length) MOD_KIND[m.key] = m.tipos;
  }
  ALWAYS.clear(); sorted.filter((m) => m.siempre).forEach((m) => ALWAYS.add(m.key));
}

/** Lo de Inicio y del menú Más: se carga aparte para que la pantalla salga enseguida. */
async function loadSide() {
  const [home, vig, backups, errors, bill] = await Promise.allSettled([api("/inicio"), api("/vigilancia"), api("/copias"), api("/errores"), api("/cobros")]);
  const v = (r) => r.status === "fulfilled" ? r.value : null;
  S.home = v(home); S.vig = v(vig); S.backups = v(backups); S.errors = v(errors); S.bill = v(bill);
  renderNav();
  if (S.tab === "inicio" && S.path === "inicio") renderHome();
  if (!$("sheet").classList.contains("hidden")) fillSheet();
}
const reviewCount = () => S.bill ? S.bill.pending.length + (S.bill.online || []).filter((p) => p.state === "en_linea").length : 0;

// ---------- navegación ----------
const ROUTES = [
  [/^inicio$/, () => renderHome(), "inicio"],
  [/^negocios$/, () => renderBusinesses(), "negocios"],
  [/^negocio\/(\d+)$/, (id) => renderDetail(+id), "negocios"],
  [/^negocio\/(\d+)\/modulos$/, (id) => renderBizModules(+id), "negocios"],
  [/^planes$/, () => renderPlans(), "planes"],
  [/^plan\/(.+)$/, (id) => renderPlanEdit(id), "planes"],
  [/^cobros$/, () => renderBilling(), "cobros"],
  [/^cobros\/ajustes$/, () => renderBillingSettings(), "cobros"],
  [/^vigilancia$/, () => renderVigilance(), "vigilancia"],
  [/^copias$/, () => renderBackups(), "copias"],
  [/^errores$/, () => renderErrors(), "errores"],
  [/^error\/(.+)$/, (fp) => renderError(fp), "errores"],
  [/^versiones$/, () => renderVersions(), "versiones"],
  [/^temporadas$/, () => renderSeasons(), "temporadas"],
  [/^actividad$/, () => renderActivity(), "actividad"],
  [/^ajustes$/, () => renderSettings(), "ajustes"],
  [/^seguridad$/, () => renderSecurity(), "seguridad"],
];
const MORE = ["temporadas", "vigilancia", "copias", "errores", "versiones", "actividad", "seguridad", "ajustes"];

function route() {
  const path = decodeURIComponent(location.hash.replace(/^#\/?/, "")) || "inicio";
  // Un plan con cambios sin guardar: preguntar antes de salir.
  if (S.dirty && S.dirty !== path) {
    if (!confirm("Tienes cambios sin guardar en este plan. ¿Salir sin guardar?")) { history.replaceState(null, "", "#/" + S.dirty); return; }
    S.dirty = null;
  }
  const hit = ROUTES.map(([re, fn, tab]) => [path.match(re), fn, tab]).find(([m]) => m) || [["inicio"], ROUTES[0][1], "inicio"];
  if (S.stack[S.stack.length - 2] === path) S.stack.pop(); else if (S.stack[S.stack.length - 1] !== path) S.stack.push(path);
  S.path = path; S.tab = hit[2];
  closeSheet(); closeModal(); renderNav();
  window.scrollTo(0, 0);
  hit[1](...hit[0].slice(1));
}
window.addEventListener("hashchange", route);
function go(path) { if (location.hash === "#/" + path) route(); else location.hash = "#/" + path; }
function goBack(fallback) { if (S.stack.length > 1) history.back(); else go(fallback); }
document.addEventListener("click", (e) => {
  const g = e.target.closest("[data-go]");
  if (g) { e.preventDefault(); if (g.dataset.filter) filter = g.dataset.filter; go(g.dataset.go); }
});

function renderNav() {
  const pay = reviewCount(), errs = S.errors?.length || 0, probs = S.vig?.health.problems.length || 0;
  const main = [["inicio", "🏠", "Inicio"], ["negocios", "🏪", "Negocios"], ["cobros", "💳", "Cobros", pay], ["planes", "📦", "Planes"]];
  const server = [["vigilancia", "🩺", "Vigilancia", probs], ["copias", "💾", "Copias"], ["errores", "🐞", "Errores", errs], ["versiones", "📲", "Versiones"], ["actividad", "🕑", "Actividad"], ["seguridad", "🛡️", "Seguridad"], ["ajustes", "⚙️", "Ajustes"]];
  const si = ([k, i, t, n]) => `<a class="si ${S.tab === k ? "on" : ""}" href="#/${k}" ${S.tab === k ? 'aria-current="page"' : ""}><span aria-hidden="true">${i}</span>${t}${n ? `<span class="chip ${k === "cobros" ? "cb" : "cr"}">${n}</span>` : ""}</a>`;
  const apps = [["temporadas", "🎄", "Temporadas"]];
  $("side-nav").innerHTML = main.map(si).join("") + `<div class="sep">Apps</div>` + apps.map(si).join("") + `<div class="sep">Servidor</div>` + server.map(si).join("");
  const more = MORE.includes(S.tab);
  $("bnav").innerHTML = main.map(([k, i, t, n]) => `<button type="button" class="${S.tab === k ? "on" : ""}" data-go="${k}" ${S.tab === k ? 'aria-current="page"' : ""}><span aria-hidden="true">${i}</span>${t}${n ? `<i>${n}</i>` : ""}</button>`).join("")
    + `<button type="button" class="${more ? "on" : ""}" id="nav-more" aria-haspopup="dialog"><span aria-hidden="true">☰</span>Más${probs + errs ? `<i style="background:var(--r)">${probs + errs}</i>` : ""}</button>`;
  $("nav-more").addEventListener("click", openSheet);
}

/** Encabezado de cada pantalla: título, flecha atrás, buscador (computadora) y botones. */
function setTop({ title, sub = "", back = null, backDesk = false, logo = false, actions = "" }) {
  $("top").innerHTML = `
    ${back ? `<button class="back ${backDesk ? "" : "mobonly"}" id="top-back" type="button" aria-label="Atrás">←</button>` : logo ? `<span class="lg" aria-hidden="true">V</span>` : ""}
    <div class="tt"><h1>${esc(title)}</h1>${sub ? `<small>${esc(sub)}</small>` : ""}</div>
    <div class="tsrch srch"><label class="sr" for="top-q">Buscar negocio</label><input id="top-q" type="search" placeholder="Buscar negocio, correo o RNC" value="${esc(query)}" autocomplete="off"></div>
    ${actions}`;
  document.title = title === "Panel Vitrina" ? "Panel Vitrina" : `${title} · Panel Vitrina`;
  $("top-back")?.addEventListener("click", () => goBack(back));
  $("top-q").addEventListener("input", (e) => {
    query = e.target.value;
    if (S.path !== "negocios") { filter = "all"; go("negocios"); setTimeout(() => { const q = $("top-q"); q.focus(); q.setSelectionRange(q.value.length, q.value.length); }, 0); }
    else { const m = $("biz-q"); if (m) m.value = query; renderBizList(); }
  });
}
const loading = (title) => { $("view").innerHTML = `<div class="loading">Cargando…</div>`; };
const failed = (err) => { $("view").innerHTML = `<div class="cd"><p class="error">${esc(err.message)}</p><button class="btn2" type="button" id="retry">Intentar otra vez</button></div>`; $("retry").addEventListener("click", route); };

// ---------- Más (hoja de abajo) ----------
function openSheet() { fillSheet(); $("sheet").classList.remove("hidden"); $("sheet").setAttribute("aria-hidden", "false"); setTimeout(() => $("sheet-tiles").querySelector("button")?.focus(), 30); }
function closeSheet() { $("sheet").classList.add("hidden"); $("sheet").setAttribute("aria-hidden", "true"); }
$("sheet").addEventListener("click", (e) => { if (e.target.id === "sheet") closeSheet(); });
function fillSheet() {
  const probs = S.vig?.health.problems.length, errs = S.errors?.length, bk = backupProblems();
  const tile = (k, i, t, chip) => `<button type="button" data-go="${k}"><span aria-hidden="true">${i}</span>${t}${chip || ""}</button>`;
  $("sheet-tiles").innerHTML = [
    tile("temporadas", "🎄", "Temporadas"),
    tile("vigilancia", "🩺", "Vigilancia", S.vig ? (probs ? `<span class="chip cw">${plural(probs, "aviso", "avisos")}</span>` : `<span class="chip cg">Todo bien</span>`) : ""),
    tile("copias", "💾", "Copias", S.backups ? (bk.length ? `<span class="chip cw">Revisar</span>` : `<span class="chip cg">${esc(S.backups.lastRun ? hm(S.backups.lastRun) : "—")}</span>`) : ""),
    tile("errores", "🐞", "Errores", S.errors ? `<span class="chip ${errs ? "cr" : "cm"}">${errs}</span>` : ""),
    tile("versiones", "📲", "Versiones", S.vig ? `<span class="chip cm">${esc(S.vig.health.version)}</span>` : ""),
    tile("actividad", "🕑", "Actividad"),
    tile("seguridad", "🛡️", "Seguridad"),
    tile("ajustes", "⚙️", "Ajustes"),
  ].join("");
  $("sheet-install").textContent = standalone() ? "✅ El panel ya está instalado como app" : "⬇️ Instalar el panel como app";
}

// ---------- Instalar como app (PWA) ----------
const standalone = () => window.matchMedia("(display-mode: standalone)").matches || navigator.standalone === true;
window.addEventListener("beforeinstallprompt", (e) => { e.preventDefault(); installEvent = e; });
window.addEventListener("appinstalled", () => { installEvent = null; toast("Listo: el panel quedó instalado como app"); });
async function installApp() {
  closeSheet();
  if (standalone()) return toast("El panel ya está abierto como app");
  if (installEvent) {
    const e = installEvent; installEvent = null;
    e.prompt();
    try { const r = await e.userChoice; if (r.outcome !== "accepted") toast("No se instaló. Puedes hacerlo cuando quieras."); } catch (_) {}
    return;
  }
  const ios = /iPhone|iPad|iPod/i.test(navigator.userAgent);
  const chrome = `<li><b>Android (Chrome):</b> toca el menú <b>⋮</b> arriba a la derecha y elige <b>“Agregar a la pantalla principal”</b> (o “Instalar app”).</li>`;
  const iphone = `<li><b>iPhone (Safari):</b> toca <b>Compartir</b> (el cuadrito con la flecha) y elige <b>“Agregar a inicio”</b>.</li>`;
  const pc = `<li><b>Computadora (Chrome o Edge):</b> toca el ícono de instalar en la barra de la dirección, o el menú <b>⋮</b> → <b>“Instalar Panel Vitrina”</b>.</li>`;
  modal(`<h2>Instalar el panel como app</h2><p class="mu">Queda un ícono “Panel Vitrina” como cualquier app y abre a pantalla completa.</p>
    <ul>${ios ? iphone + chrome : chrome + iphone}${pc}</ul>
    <div class="end"><button class="btn" data-close>Entendido</button></div>`);
}
if ("serviceWorker" in navigator) window.addEventListener("load", () => navigator.serviceWorker.register("/panel/sw.js", { scope: "/panel/" }).catch(() => {}));

// ---------- Inicio ----------
/** Lo que hay que revisar de las copias (vacío = todo bien). */
function backupProblems() {
  const b = S.backups;
  if (!b) return [];
  const out = [];
  if (!b.cloudConfigured) out.push("Las copias están solo en este servidor: configura Spaces con el comando vitrina-copias.");
  if (!b.lastRun) out.push("Todavía no se ha hecho ninguna copia.");
  else if (Date.now() - b.lastRun > 26 * 3600000) out.push("La última copia es del " + dT(b.lastRun) + " (más de un día).");
  const c = b.central;
  if (c && (!c.ok || (b.cloudConfigured && !c.cloud))) out.push("Base central: " + (c.error || "sin copiar fuera del servidor"));
  const bad = Object.entries(b.businesses || {}).filter(([, e]) => !e.ok || (b.cloudConfigured && !e.cloud));
  if (bad.length) out.push(bad.length === 1 ? "1 negocio con la copia por revisar" : bad.length + " negocios con la copia por revisar");
  const t = b.restoreTest;
  if (t && !t.ok) out.push("Falló la prueba semanal de restaurar: " + (t.detail || "una copia no se pudo abrir").split("\n")[0]);
  return out;
}
/** e-CF rechazados, atascados o el certificado por vencer (30 días). */
function ecfProblems(b) {
  const out = [];
  if (!b.fiscalOn) return out;
  if (b.ecfRejected) out.push(`${b.ecfRejected} rechazado${b.ecfRejected === 1 ? "" : "s"} o por revisar`);
  if (b.ecfPending > 20) out.push(`${b.ecfPending} por enviar`);
  if (!b.certUntil) out.push("sin certificado en la nube");
  else { const d = dd(b.certUntil); if (d <= 30) out.push(d < 0 ? "certificado vencido" : `certificado vence en ${d} d`); }
  return out;
}
const soonList = () => businesses.filter((b) => ["TRIAL", "ACTIVE"].includes(b.state) && until(b) && dd(until(b)) >= 0 && dd(until(b)) <= 7).sort((a, b) => until(a) - until(b));
const names = (list, n = 2) => list.slice(0, n).map((b) => b.name).join(", ") + (list.length > n ? "…" : "");

/** Lo que necesita al dueño, en filas que llevan a donde se arregla. */
function attention() {
  const out = [];
  const trials = soonList().filter((b) => b.state === "TRIAL");
  if (trials.length) out.push({ i: "⏳", c: "cw", t: trials.length === 1 ? "1 prueba vence esta semana" : `${trials.length} pruebas vencen esta semana`, s: names(trials) + " · llama o escribe", go: "negocios", f: "semana" });
  if (S.bill) {
    const pend = S.bill.pending, online = (S.bill.online || []).filter((p) => p.state === "en_linea"), all = [...pend, ...online];
    if (all.length) {
      const what = !pend.length ? (all.length === 1 ? "pago en línea" : "pagos en línea") : !online.length ? (all.length === 1 ? "comprobante" : "comprobantes") : (all.length === 1 ? "pago" : "pagos");
      out.push({ i: "🧾", c: "cb", t: `${all.length} ${what} por revisar`, s: `${all[0].businessName} · ${rd(all[0].amount)}${all.length > 1 ? ` y ${all.length - 1} más` : ""}`, go: "cobros" });
    }
    if (S.bill.auto?.failed) out.push({ i: "💳", c: "cr", t: plural(S.bill.auto.failed, "cobro automático falló", "cobros automáticos fallaron"), s: "Se reintenta solo · puedes mandar el enlace", go: "cobros" });
    // Tasa del dólar automática: saltó 5 % o más (no se puso sola) o hoy no se pudo leer.
    const tz = S.bill.tasa;
    if (tz?.auto && tz.pending) out.push({ i: "💱", c: "cw", t: `La tasa del dólar ${tz.pendingPct >= 0 ? "subió" : "bajó"} ${Math.abs(tz.pendingPct).toFixed(1)} %`,
      s: `${RATE_SRC[tz.source]?.[1] || "Banco Central"}: ${r2(tz.base)} → ${r2(tz.pending)} · no se puso sola`, go: "cobros/ajustes" });
    else if (tz?.failed) out.push({ i: "💱", c: "cr", t: "Hoy no se pudo leer la tasa del dólar", s: `Se sigue usando RD$ ${r2(tz.rate)}${tz.retry ? " · se vuelve a intentar cada hora" : ""}`, go: "cobros/ajustes" });
  }
  const late = businesses.filter((b) => ["GRACE", "READ_ONLY"].includes(b.state));
  if (late.length) out.push({ i: "⌛", c: "cw", t: plural(late.length, "negocio con el pago atrasado", "negocios con el pago atrasado"), s: names(late), go: "negocios", f: "late" });
  const susp = businesses.filter((b) => b.state === "SUSPENDED");
  if (susp.length) out.push({ i: "⛔", c: "cr", t: plural(susp.length, "negocio suspendido", "negocios suspendidos"), s: susp.length === 1 ? susp[0].name + (susp[0].suspendedSince ? " · desde el " + dS(susp[0].suspendedSince) : "") : names(susp), go: "negocios", f: "SUSPENDED" });
  const ecf = businesses.filter((b) => ecfProblems(b).length);
  if (ecf.length) out.push({ i: "🧾", c: "cr", t: ecf.length === 1 ? "1 negocio con e-CF por revisar" : `${ecf.length} negocios con e-CF por revisar`, s: `${ecf[0].name}: ${ecfProblems(ecf[0])[0]}`, go: "negocios", f: "ecf" });
  const bk = backupProblems();
  if (bk.length) out.push({ i: "💾", c: "cr", t: "Las copias necesitan revisión", s: bk[0], go: "copias" });
  const probs = S.vig?.health.problems || [];
  if (probs.length) out.push({ i: "🩺", c: "cw", t: plural(probs.length, "aviso del servidor", "avisos del servidor"), s: probs.map((p) => PROBLEM[p] || p).join(", "), go: "vigilancia" });
  if (S.errors?.length) out.push({ i: "🐞", c: "cr", t: plural(S.errors.length, "error de la app sin resolver", "errores de la app sin resolver"), s: S.errors[0].type, go: "errores" });
  return out;
}
const PROBLEM = { disco: "el disco", memoria: "la memoria", copias: "las copias", ecf: "la facturación electrónica", errores: "los errores de la app", caida: "el servidor no respondía", colas: "los correos y avisos por salir", servicios: "un banco o servicio de afuera" };

function renderHome() {
  const now = new Date();
  const att = attention();
  setTop({ logo: true, title: isDesk() ? "Inicio" : "Panel Vitrina", sub: `${WD[now.getDay()]} ${now.getDate()} de ${MONTH[now.getMonth()]}`,
    actions: `<button class="ic" type="button" id="bell" aria-label="${att.length ? plural(att.length, "cosa necesita", "cosas necesitan") + " tu atención" : "Nada necesita tu atención"}">🔔${att.length ? `<i>${att.length}</i>` : ""}</button>` });
  const by = (s) => businesses.filter((b) => b.state === s).length;
  const devices = businesses.reduce((s, b) => s + b.devices, 0);
  const h = S.home;
  const monthly = h ? h.monthly : businesses.filter((b) => b.state === "ACTIVE").reduce((s, b) => s + monthlyOf(b), 0);
  const paying = h ? h.paying : by("ACTIVE");
  let change = "";
  if (h && h.monthlyPrev !== null && h.monthlyPrev !== undefined) {
    const diff = monthly - h.monthlyPrev;
    change = diff > 0 ? `▲ ${rd(diff)} más que ${h.prevMonthName}` : diff < 0 ? `▼ ${rd(-diff)} menos que ${h.prevMonthName}` : `Igual que ${h.prevMonthName}`;
  }
  const vigOk = S.vig && !S.vig.health.problems.length, bk = backupProblems();
  const ecfBad = businesses.filter((b) => ecfProblems(b).length).length;
  const pillTxt = {
    srv: !S.vig ? ["m", "…"] : vigOk ? ["", "Funciona"] : ["w", plural(S.vig.health.problems.length, "aviso", "avisos")],
    bk: !S.backups ? ["m", "…"] : bk.length ? ["r", "Revisar"] : ["", S.backups.lastRun ? hm(S.backups.lastRun) : "—"],
    ecf: ecfBad ? ["r", plural(ecfBad, "por revisar", "por revisar")] : ["", "Sin errores"],
  };
  const pill = (k, label, go, f) => `<button class="pill" type="button" data-go="${go}" ${f ? `data-filter="${f}"` : ""}><span class="dot ${pillTxt[k][0]}"></span>${label}<b>${esc(pillTxt[k][1])}</b></button>`;
  const soon = soonList();
  $("view").innerHTML = `
    <div class="home-top">
      <div class="cd hero"><div class="l">Ingreso de este mes</div><div class="v">${rd(monthly)}</div>
        <div class="s">${esc([change, plural(paying, "negocio pagando", "negocios pagando")].filter(Boolean).join(" · "))}</div>
        <div class="g3"><div><b>${businesses.length}</b><span>negocios</span></div><div><b>${by("TRIAL")}</b><span>en prueba</span></div><div><b>${devices}</b><span>equipos</span></div></div></div>
      <div class="cd dstats dstat"><div class="k">Negocios</div><b>${businesses.length}</b><small>${by("TRIAL")} en prueba · ${paying} pagando</small></div>
      <div class="cd dstats dstat"><div class="k">Equipos conectados</div><b>${h ? h.devices7d : devices}</b><small>${h ? "en los últimos 7 días" : "con acceso"}</small></div>
      <div class="cd dstats dstat click" data-go="vigilancia"><div class="k">Servidor</div><b class="sm ${vigOk ? "g" : S.vig ? "w" : ""}">● ${!S.vig ? "…" : vigOk ? "Funciona" : "Revisar"}</b>
        <small>${bk.length ? "copias por revisar" : "copias " + esc(pillTxt.bk[1])} · e-CF ${ecfBad ? "por revisar" : "sin errores"}</small></div>
    </div>
    <div class="st home">${pill("srv", "Servidor", "vigilancia")}${pill("bk", "Copias", "copias")}${pill("ecf", "e-CF", ecfBad ? "negocios" : "vigilancia", ecfBad ? "ecf" : "")}</div>
    <div class="grid2">
      <div id="attention"><div class="h">Necesita tu atención</div>
        <div class="cd ls">${att.length ? att.map((a) => `<button class="it" type="button" data-go="${a.go}" ${a.f ? `data-filter="${a.f}"` : ""}>
          <span class="av ${a.c}" aria-hidden="true">${a.i}</span><span class="t"><b>${esc(a.t)}</b><small>${esc(a.s)}</small></span><span class="chev" aria-hidden="true">›</span></button>`).join("")
          : `<div class="it"><span class="av cg" aria-hidden="true">✅</span><span class="t"><b>Todo en orden</b><small>Nada necesita tu atención ahora</small></span></div>`}</div></div>
      <div><div class="h">Vencen pronto</div>
        <div class="cd ls">${soon.length ? soon.map((b) => `<a class="it" href="#/negocio/${b.id}">${av(b)}<span class="t"><b>${esc(b.name)}</b>
          <small>${esc([planName(b.plan), b.state === "TRIAL" ? "prueba" : "al día", b.devices ? plural(b.devices, "equipo", "equipos") : "", isDesk() ? b.email : ""].filter(Boolean).join(" · "))}</small></span>
          <span class="chip ${dd(until(b)) <= 1 ? "cw" : "cm"}">${soonText(dd(until(b)))}</span></a>`).join("")
          : `<p class="empty">Nada vence en los próximos 7 días.</p>`}</div></div>
    </div>`;
  $("bell").addEventListener("click", () => $("attention").scrollIntoView({ behavior: "smooth", block: "start" }));
}

// ---------- Negocios ----------
const FILTERS = {
  semana: ["Vencen esta semana", (b) => soonList().includes(b)],
  late: ["Pago atrasado", (b) => ["GRACE", "READ_ONLY"].includes(b.state)],
  ecf: ["e-CF por revisar", (b) => ecfProblems(b).length > 0],
};
function matches(b) {
  const q = query.trim().toLowerCase();
  const okF = filter === "all" || (FILTERS[filter] ? FILTERS[filter][1](b) : b.state === filter);
  if (!okF) return false;
  if (!q) return true;
  const digits = q.replace(/\D/g, "");
  return [b.name, b.email, b.ownerName, b.rnc].some((x) => String(x || "").toLowerCase().includes(q))
    || (digits.length >= 3 && [b.whatsapp, b.phone, b.rnc].some((x) => String(x || "").replace(/\D/g, "").includes(digits)));
}
function bizRow(b) {
  const plan = planName(b.plan);
  const sub = [plan, b.devices ? plural(b.devices, "equipo", "equipos") : "sin equipos", b.branches > 1 ? `${b.branches} sucursales` : "", b.origin === "web" ? "web" : "", isDesk() ? b.email : ""].filter(Boolean).join(" · ");
  const ecf = ecfProblems(b);
  return `<a class="it" href="#/negocio/${b.id}">${av(b)}<span class="t"><b>${esc(b.name)}</b><small>${esc(sub)}</small>${ecf.length ? `<small class="rd">e-CF: ${esc(ecf.join(" · "))}</small>` : ""}</span>
    <span class="r">${stateChip(b.state, b)}<small>${esc(leftText(b))}</small></span></a>`;
}
function renderBusinesses() {
  const devices = businesses.reduce((s, b) => s + b.devices, 0);
  setTop({ title: "Negocios", sub: `${plural(businesses.length, "negocio", "negocios")} · ${plural(devices, "equipo", "equipos")}` });
  const count = (k) => businesses.filter((b) => k === "all" || (FILTERS[k] ? FILTERS[k][1](b) : b.state === k)).length;
  const chips = [["all", "Todos"], ...Object.entries(STATES), ...Object.entries(FILTERS).map(([k, v]) => [k, v[0]])]
    .filter(([k]) => k === "all" || k === filter || (count(k) > 0 && !FILTERS[k]) || (FILTERS[k] && k === filter))
    .map(([k, v]) => `<button type="button" class="${filter === k ? "on" : ""}" data-f="${k}" aria-pressed="${filter === k}">${esc(v)} ${count(k)}</button>`).join("");
  $("view").innerHTML = `
    <div class="srch mob"><label class="sr" for="biz-q">Buscar negocio</label><input id="biz-q" type="search" placeholder="Buscar por nombre, correo o RNC" value="${esc(query)}" autocomplete="off"></div>
    <div class="fl" role="group" aria-label="Filtrar">${chips}</div>
    <div id="biz-list"></div>`;
  $("biz-q").addEventListener("input", (e) => { query = e.target.value; const t = $("top-q"); if (t) t.value = query; renderBizList(); });
  document.querySelectorAll("[data-f]").forEach((c) => c.addEventListener("click", () => { filter = c.dataset.f; renderBusinesses(); }));
  renderBizList();
}
function renderBizList() {
  const list = businesses.filter(matches);
  $("biz-list").innerHTML = list.length ? `<div class="cd ls">${list.map(bizRow).join("")}</div>`
    : `<div class="cd"><p class="empty">${query ? `Ningún negocio con «${esc(query)}».` : "No hay negocios con ese filtro."}</p></div>`;
}

async function act(id, fn, ok) {
  try { await fn(); toast(ok); await load(); route(); loadSide(); } catch (err) { toast(err.message); }
}

// ---------- Editar datos del negocio ----------
/** Tipo de plan que le toca a un tipo de negocio (farmacia, lavadero y masajes tienen los suyos). */
const typeKind = (t) => ["PHARMACY", "CARWASH", "SPA"].includes(t) ? t : "GENERAL";
/** Un plan de un tipo, en una palabra: "Cambiar a un plan Farmacia", "Negocio (general)". */
const KIND_ONE = { GENERAL: "general", PHARMACY: "Farmacia", CARWASH: "Lavadero", SPA: "Masajes" };
const KIND_FOR = { GENERAL: "general", PHARMACY: "para farmacias", CARWASH: "para lavaderos", SPA: "para centros de masajes" };
const digits = (t) => String(t || "").replace(/\D/g, "");
const EMAIL_RE = /^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/;
const clean = (t) => String(t || "").trim().replace(/\s+/g, " ");

/**
 * Ficha → Editar datos: nombre, tipo, dueño, correo, WhatsApp, teléfono y RNC. Al cambiar el tipo, si el plan no es de
 * su familia, sugiere el del mismo nivel (Farmacia → Negocio) y ofrece quitar los extras del tipo de antes, todo en el
 * mismo paso. Guarda solo lo que cambió; el correo, el tipo y el RNC con certificado se confirman antes.
 * [v]: lo escrito (al volver de la confirmación o si el servidor dijo que no), [errMsg]: el error a mostrar.
 */
function editBusiness(b, v = null, errMsg = "") {
  const orig = { name: b.name, type: b.type || "", ownerName: b.ownerName || "", email: b.email || "", whatsapp: b.whatsapp || "", phone: b.phone || "", rnc: b.rnc || "" };
  v = v || { ...orig, plan: b.plan, removeExtras: null };
  const others = businesses.filter((x) => x.accountId === b.accountId && x.id !== b.id).length;
  const ecfCert = b.fiscalOn && b.certUntil;
  modal(`<h2>Editar datos</h2><p class="mu small">${esc(b.name)} · lo que cambies le llega a la app del negocio al sincronizar.</p>
    <label for="ed-name">Nombre del negocio</label><input id="ed-name" maxlength="80" value="${esc(v.name)}" autocomplete="off">
    <label for="ed-type">Tipo de negocio</label>
    <select id="ed-type">${TYPES[orig.type] ? "" : `<option value="" ${v.type ? "" : "selected"}>Sin elegir</option>`}${Object.entries(TYPES).map(([k, t]) => `<option value="${k}" ${k === v.type ? "selected" : ""}>${esc(t)}</option>`).join("")}</select>
    <div id="ed-typex"></div>
    <label for="ed-owner">Dueño</label><input id="ed-owner" maxlength="80" value="${esc(v.ownerName)}" autocomplete="off" placeholder="Nombre del dueño">
    <label for="ed-email">Correo del dueño</label><input id="ed-email" type="email" inputmode="email" maxlength="120" value="${esc(v.email)}" autocomplete="off" autocapitalize="off" spellcheck="false">
    <p class="note">Con este correo entra a la app${others ? `, también en ${plural(others, "negocio más", "negocios más")}` : ""}.</p>
    <div class="row2 mt"><div><label for="ed-wa">WhatsApp</label><input id="ed-wa" type="tel" inputmode="tel" maxlength="30" value="${esc(v.whatsapp)}" autocomplete="off" placeholder="809 555 0100"></div>
      <div><label for="ed-phone">Teléfono</label><input id="ed-phone" type="tel" inputmode="tel" maxlength="30" value="${esc(v.phone)}" autocomplete="off" placeholder="809 555 0100"></div></div>
    <label for="ed-rnc">RNC</label><input id="ed-rnc" inputmode="numeric" maxlength="20" value="${esc(v.rnc)}" autocomplete="off" placeholder="9 números (11 si es cédula)">
    ${ecfCert ? `<p class="note w">Factura electrónicamente con certificado: cambiar el RNC cambia sus facturas.</p>` : ""}
    <p class="error" id="ed-err" role="alert">${esc(errMsg)}</p>
    <div class="end sticky"><button class="btn2" type="button" data-close>Cancelar</button><button class="btn" type="button" id="ed-save">Guardar</button></div>`, true);

  // El tipo nuevo: qué pasa en la app, el plan de su familia (con el del mismo nivel elegido) y los extras del tipo de antes.
  const typeExtra = () => {
    const t = $("ed-type").value, box = $("ed-typex");
    if (!t || t === orig.type) { box.innerHTML = ""; return; }
    const cur = planOf(b), kind = typeKind(t), mismatch = cur && kindOf(cur) !== kind;
    const fam = plans.filter((p) => kindOf(p) === kind).sort((x, y) => (y.public - x.public) || (x.monthly - y.monthly));
    const want = v.type === t && v.plan ? v.plan : mismatch ? (b.planFor?.[kind] || fam.find((p) => p.public)?.id || b.plan) : b.plan;
    const oldExtras = (b.extras || []).filter((k) => MOD_KIND[k] && !MOD_KIND[k].includes(kind));
    const prices = b.extraPrices || {};
    box.innerHTML = `<p class="note">La app cambia su menú y sus módulos a ${esc(TYPES[t])}, como si se hubiera registrado así. Lo de ${esc(TYPES[orig.type] || "antes")} no se borra: queda escondido.</p>
      ${mismatch ? `<div class="sub"><b>Plan</b><p class="note">El plan ${esc(cur.name)} es ${esc(KIND_FOR[kindOf(cur)])}. Te sugerimos el del mismo nivel para ${esc(TYPES[t])}:</p>
        <div class="choices">${fam.map((p) => `<label class="choice radio"><input type="radio" name="ed-plan" value="${esc(p.id)}" ${p.id === want ? "checked" : ""}>
          <b>${esc(p.name)}${p.id === b.planFor?.[kind] ? ' <span class="chip cg">Sugerido</span>' : ""}${p.public ? "" : ' <span class="chip cm">Oculto</span>'}</b><span>${rd(p.monthly)} al mes · ${plural(p.maxDevices, "equipo", "equipos")}</span></label>`).join("")}
          <label class="choice radio"><input type="radio" name="ed-plan" value="${esc(b.plan)}" ${want === b.plan ? "checked" : ""}><b>Dejar ${esc(cur.name)}</b><span>No es de este tipo de negocio</span></label></div></div>` : ""}
      ${oldExtras.length ? `<div class="sub"><b>Extras de ${esc(TYPES[orig.type] || "antes")}</b>
        ${oldExtras.map((k) => `<label class="check"><input type="checkbox" name="ed-extra" value="${esc(k)}" ${!v.removeExtras || v.type !== t || v.removeExtras.includes(k) ? "checked" : ""}> Quitar ${esc(MODULES[k] || k)}${prices[k] ? ` · ${rd(prices[k])}/mes` : ""}</label>`).join("")}
        <p class="note">Deja de cobrarse. Lo anotado no se borra.</p></div>` : ""}`;
  };
  typeExtra();
  $("ed-type").addEventListener("change", typeExtra);

  const read = () => ({
    name: clean($("ed-name").value), type: $("ed-type").value, ownerName: clean($("ed-owner").value), email: $("ed-email").value.trim().toLowerCase(),
    whatsapp: clean($("ed-wa").value), phone: clean($("ed-phone").value), rnc: $("ed-rnc").value.trim(),
    plan: document.querySelector('input[name="ed-plan"]:checked')?.value || b.plan,
    removeExtras: [...document.querySelectorAll('input[name="ed-extra"]:checked')].map((c) => c.value),
  });
  const fail = (msg, el) => { $("ed-err").textContent = msg; if (el) $(el).focus(); };
  const save = () => {
    const n = read(), body = {};
    if (n.name.length < 2 || n.name.length > 80) return fail("El nombre lleva de 2 a 80 letras", "ed-name");
    if (n.ownerName !== clean(orig.ownerName) && (n.ownerName.length < 2 || n.ownerName.length > 80)) return fail("El nombre del dueño lleva de 2 a 80 letras", "ed-owner");
    if (!EMAIL_RE.test(n.email)) return fail("Escribe un correo válido", "ed-email");
    if (n.whatsapp && (digits(n.whatsapp).length < 10 || digits(n.whatsapp).length > 15)) return fail("Revisa el WhatsApp: lleva de 10 a 15 números", "ed-wa");
    if (n.phone && (digits(n.phone).length < 7 || digits(n.phone).length > 15)) return fail("Revisa el teléfono: lleva de 7 a 15 números", "ed-phone");
    if (![0, 9, 11].includes(digits(n.rnc).length)) return fail("El RNC lleva 9 números (o 11 si es una cédula)", "ed-rnc");
    for (const k of ["name", "ownerName", "email", "whatsapp", "phone"]) if (n[k] !== clean(orig[k])) body[k] = n[k];
    if (n.type && n.type !== orig.type) {
      body.type = n.type;
      if (n.plan !== b.plan) body.plan = n.plan;
      if (n.removeExtras.length) body.removeExtras = n.removeExtras;
    }
    if (digits(n.rnc) !== digits(orig.rnc)) body.rnc = digits(n.rnc);
    if (!Object.keys(body).length) { closeModal(); toast("No cambiaste nada"); return; }
    const rncRisk = "rnc" in body && ecfCert;
    if (!body.type && !body.email && !rncRisk) return send(body, n);
    // Lo que cambia cómo entra el dueño, su menú o sus facturas: se revisa antes.
    const box = (title, text) => `<div class="cfm"><b>${title}</b><p>${text}</p></div>`;
    modal(`<h2>Revisa antes de guardar</h2>
      ${body.type ? box(`Tipo: ${esc(TYPES[orig.type] || "Sin elegir")} → ${esc(TYPES[body.type])}`, `La app del negocio cambia su menú y sus módulos al sincronizar. Lo de ${esc(TYPES[orig.type] || "antes")} no se borra: queda escondido.`) : ""}
      ${body.plan ? box(`Plan: ${esc(planName(b.plan))} → ${esc(planName(body.plan))}`, `Desde hoy paga ${rd(plans.find((p) => p.id === body.plan)?.monthly || 0)} al mes. La fecha pagada no cambia.`) : ""}
      ${body.removeExtras ? box("Extras que se quitan", esc(body.removeExtras.map((k) => MODULES[k] || k).join(", ")) + ". Dejan de cobrarse; lo anotado no se borra.") : ""}
      ${body.email ? box(`Correo para entrar: ${esc(orig.email)} → ${esc(body.email)}`, `Desde ahora el dueño entra a la app con el correo nuevo y la misma contraseña${others ? ", también en sus otros negocios" : ""}. Sus equipos siguen funcionando. Le avisamos a los dos correos.`) : ""}
      ${rncRisk ? box(`RNC: ${esc(orig.rnc || "sin RNC")} → ${esc(body.rnc || "sin RNC")}`, `Este negocio factura electrónicamente con certificado${b.certHolder ? ` (${esc(b.certHolder)})` : ""}. Las facturas nuevas salen con el RNC nuevo: el certificado y la DGII tienen que estar a ese RNC.`) : ""}
      <p class="error" id="ed-err" role="alert"></p>
      <div class="end sticky"><button class="btn2" type="button" id="cf-back">Volver</button><button class="btn" type="button" id="ed-save">Sí, guardar</button></div>`, true);
    $("cf-back").addEventListener("click", () => editBusiness(b, n));
    $("ed-save").addEventListener("click", () => send(body, n));
  };
  const send = async (body, n) => {
    const btn = $("ed-save"); btn.disabled = true; btn.textContent = "Guardando…";
    try {
      const r = await api(`/negocios/${b.id}/datos`, { method: "PUT", body });
      closeModal(); toast(r.warning ? `${r.message}. ${r.warning}` : r.message);
      await load(); route(); loadSide();
    } catch (err) { editBusiness(b, n, err.message); }
  };
  $("ed-save").addEventListener("click", save);
  $("modal-card").querySelectorAll("input:not([type=radio]):not([type=checkbox])").forEach((i) => i.addEventListener("keydown", (e) => { if (e.key === "Enter") save(); }));
}

// ---------- Ficha del negocio ----------
function renderDetail(id) {
  const b = businesses.find((x) => x.id === id);
  if (!b) { toast("Ese negocio ya no está"); return go("negocios"); }
  const plan = planOf(b), u = until(b), d = dd(u), total = monthlyOf(b);
  setTop({ back: "negocios", backDesk: true, title: b.name, sub: b.email, actions: `<button class="ic" type="button" id="rename" aria-label="Editar datos" title="Editar datos">✏️</button>` });
  const head = b.state === "SUSPENDED" ? suspText(b) : b.state === "READ_ONLY" ? "Vencido: solo consulta" : b.state === "GRACE" ? (d < 0 ? `Venció hace ${plural(-d, "día", "días")}` : "Pago pendiente")
    : d === null ? STATES[b.state] : d < 0 ? (b.state === "TRIAL" ? "Prueba vencida" : `Venció hace ${plural(-d, "día", "días")}`) : d === 0 ? "Vence hoy" : d === 1 ? "Vence mañana" : `Vence en ${d} días`;
  const headSub = [b.state === "SUSPENDED" ? (b.suspendedSince ? "Desde el " + dS(b.suspendedSince) : "") : dY(u), "Plan " + (plan?.name || b.plan), rd(total) + "/mes"].filter(Boolean).join(" · ");
  const wa = waNumber(b.whatsapp || b.phone);
  const extras = (b.extras || []).filter((k) => !plan?.modules.includes(k));
  const q = plan?.maxPhotosMb || 0, used = (b.photosBytes || 0) / 1048576;
  const created = b.registered || b.created;
  const kv = (k, v, cls = "") => `<div class="kv ${cls}"><span>${esc(k)}</span><b>${v}</b></div>`;
  const ecf = ecfProblems(b);
  const TYPE_ICON = { PHONES: "📱", REPAIR: "🔧", COLMADO: "🛒", SUPER: "🛒", HARDWARE: "🔩", CLOTHES: "👕", PHARMACY: "💊", SPA: "💆", CARWASH: "🚗", OTHER: "🏪" };
  // La franja del estado: roja si no puede trabajar, amarilla si está por vencer o debe, verde al día, azul en prueba.
  const tone = b.state === "SUSPENDED" || b.state === "READ_ONLY" || (d !== null && d < 0) ? "bad" : b.state === "GRACE" || (d !== null && d <= 5) ? "warn" : b.state === "TRIAL" ? "info" : "ok";
  const why = b.state === "SUSPENDED" ? (b.suspendedReason === "pago" ? "Se reactiva solo cuando pague" : "Solo tú lo reactivas")
    : b.state === "READ_ONLY" ? (b.paidUntil ? "Se le venció lo pagado: puede ver sus datos, pero no vender" : "La prueba gratis terminó y no ha pagado")
    : b.state === "GRACE" ? "Tiene unos días de gracia para pagar" : b.state === "TRIAL" ? "Está probando gratis" : "Su plan está pagado";
  const bandTitle = b.state === "READ_ONLY" ? `Solo consulta desde el ${dY(u)}` : head;
  const mismatch = plan && kindOf(plan) !== typeKind(b.type);
  const lastDays = b.lastUse ? Math.floor((Date.now() - b.lastUse) / DAY) : null;
  const pct = (n, max) => max ? Math.min(100, Math.round(n * 100 / max)) : 0;
  const tile = (label, value, extra = "", cls = "") => `<div class="tile"><small>${esc(label)}</small><b class="${cls}">${value}</b>${extra}</div>`;
  const bar = (p) => `<div class="bar"><i style="width:${Math.max(p, 2)}%"></i></div>`;
  const extraLine = (k) => `${esc(MODULES[k] || k)} · ${b.extraPrices?.[k] ? rd(b.extraPrices[k]) + "/mes" : "sin costo"}`;
  const tabs = [["resumen", "Resumen", ""], ["plan", "Plan y pagos", ""], ["equipos", `Equipos (${b.devices})`, ""], ["copias", "Copias", "pc-only"], ["cuenta", "Cuenta y cuidado", "pc-only"], ["mas", "Más", "cel-only"]];
  const tab = S.bizTab && tabs.some(([k]) => k === S.bizTab) ? S.bizTab : "resumen";
  $("view").innerHTML = `
    <div class="cd bhead"><div class="fx">${av(b, true)}<div class="tt"><div class="bn">${esc(b.name)}</div>
      <div class="mu small">${TYPE_ICON[b.type] || "🏪"} ${esc([TYPES[b.type] || b.type || "Otro tipo", b.ownerName, created ? "Cliente desde el " + dY(created) + (b.origin === "web" ? " (desde la página)" : "") : ""].filter(Boolean).join(" · "))}</div></div></div>
      <div class="acts contact">
        ${wa ? `<a class="btn2" href="https://wa.me/${esc(wa)}" target="_blank" rel="noopener">💬 WhatsApp</a>` : `<button class="btn2" type="button" disabled title="No dejó WhatsApp ni teléfono">💬 Sin WhatsApp</button>`}
        <a class="btn2" href="mailto:${esc(b.email)}?subject=${encodeURIComponent("Vitrina POS · " + b.name)}">✉️ Correo</a>
        ${b.phone || b.whatsapp ? `<a class="btn2" href="tel:${esc((b.phone || b.whatsapp).replace(/[^\d+]/g, ""))}" title="Llamar">📞<span class="pc-only"> Llamar</span></a>` : ""}
      </div></div>
    <div class="band ${tone}">${stateChip(b.state, b)}<div class="t"><b>${esc(bandTitle)}</b><span>${esc([why, "Plan " + (plan?.name || b.plan), rd(total) + "/mes"].join(" · "))}</span></div>
      <div class="acts"><button class="btn" type="button" id="pay">Registrar pago</button><button class="btn2" type="button" id="trial">Dar más días</button></div></div>
    ${mismatch ? `<div class="alert"><span aria-hidden="true">⚠️</span><div class="t"><b>El plan no es de su tipo.</b> Tiene el plan ${esc(plan.name)} (${esc(KIND_FOR[kindOf(plan)])}) y el negocio es de tipo ${esc(TYPES[b.type] || "otro")}: no ve lo de su negocio.</div>
      <button class="btn2 sm" type="button" id="fix-plan">Cambiar a un plan ${esc(KIND_ONE[typeKind(b.type)] || "de su tipo")}</button></div>` : ""}
    ${ecf.length ? `<div class="alert"><span aria-hidden="true">⚠️</span><div class="t"><b>Facturación electrónica:</b> ${esc(ecf.join(" · "))}</div></div>` : ""}
    <div class="tiles">
      ${tile("Equipos", `${b.devices} de ${plan?.maxDevices ?? "—"}`, bar(pct(b.devices, plan?.maxDevices)))}
      ${tile("Usuarios", `${b.users}${plan?.maxUsers ? " de " + plan.maxUsers : ""}`, plan?.maxUsers ? bar(pct(b.users, plan.maxUsers)) : "")}
      ${tile("Ventas (30 días)", esc(rd(b.sales30)), `<small>${esc(plural(b.sales30Count, "venta", "ventas"))}</small>`)}
      ${tile("Última conexión", esc(b.lastUse ? ago(b.lastUse) : "nunca"), "", lastDays === null || lastDays > 7 ? "w" : "")}
      ${tile("Fotos", esc(`${used.toFixed(0)} MB${q ? " de " + q + " MB" : ""}`), q ? bar(pct(used, q)) : `<small>sin límite</small>`)}
    </div>
    <div class="tabs" role="tablist">${tabs.map(([k, t, c]) => `<button type="button" role="tab" class="tab ${c} ${k === tab ? "on" : ""}" data-tab="${k}" aria-selected="${k === tab}">${esc(t)}</button>`).join("")}</div>

    <div class="pane grid2" data-pane="resumen">
      <div>
        <div class="cd kvs"><div class="ch">Datos del negocio<button class="linkbtn" type="button" id="edit-data">✏️ Editar</button></div>
          ${kv("Nombre", esc(b.name))}
          ${kv("Tipo", esc(TYPES[b.type] || b.type || "—"))}
          ${kv("RNC", b.rnc ? esc(b.rnc) : '<span class="mu">Sin RNC</span>')}
          ${kv("Sucursales", String(b.branches))}</div>
        <div class="cd kvs"><div class="ch">Dueño y contacto</div>
          ${kv("Dueño", esc(b.ownerName || "—"))}
          ${kv("Correo", esc(b.email))}
          ${kv("WhatsApp", esc(b.whatsapp || "—"))}
          ${kv("Teléfono", esc(b.phone || "—"))}</div>
      </div>
      <div>
        <div class="cd kvs"><div class="ch">Plan en pocas palabras<button class="linkbtn" type="button" data-tab="plan">Ver todo ›</button></div>
          ${kv("Plan", esc(`${plan?.name || b.plan} · ${rd(plan?.monthly || 0)}/mes`))}
          ${kv("Extras", extras.length ? extras.map(extraLine).join("<br>") : '<span class="mu">Ninguno</span>')}
          ${kv("Prueba hasta", esc(dY(b.trialUntil)))}
          ${kv("Pagado hasta", b.paidUntil ? esc(dY(b.paidUntil)) : '<span class="mu">Nunca ha pagado</span>')}</div>
        <div class="cd kvs"><div class="ch">Facturación electrónica</div>${b.fiscalOn ? `
          ${kv("Estado", esc("Activa · " + (ENVS[b.fiscalEnv] || b.fiscalEnv)))}
          ${kv("Aceptados", String(b.ecfAccepted))}
          ${kv("Por enviar o en proceso", String(b.ecfPending))}
          ${kv("Rechazados o por revisar", `<span class="${b.ecfRejected ? "rd" : ""}">${b.ecfRejected}</span>`)}
          ${kv("Certificado", b.certUntil ? esc(dY(b.certUntil)) : '<span class="rd">No está en la nube</span>')}`
          : `<p class="note">No la usa${b.certUntil ? esc(` (tiene certificado en la nube: ${b.certHolder}, vence ${dY(b.certUntil)})`) : ""}.</p>`}</div>
        <div class="cd kvs"><div class="ch">Errores de la app</div><div id="biz-errors"><p class="note">Cargando…</p></div></div>
      </div>
    </div>

    <div class="pane grid2" data-pane="plan">
      <div>
        <div class="cd kvs"><div class="ch">Plan<button class="linkbtn" type="button" id="change-plan">Cambiar plan ›</button></div>
          ${kv("Plan", esc(`${plan?.name || b.plan}${plan ? " (" + (KIND_ONE[kindOf(plan)] || "").toLowerCase() + ")" : ""}`))}
          ${kv("Precio", esc(rd(plan?.monthly || 0) + "/mes"))}
          <div id="biz-scheduled">${kv("Cambio programado", '<span class="mu">…</span>')}</div>
          ${kv("Prueba hasta", esc(dY(b.trialUntil)))}
          ${kv("Pagado hasta", b.paidUntil ? esc(dY(b.paidUntil)) : '<span class="mu">—</span>')}
          ${kv("Total al mes", esc(rd(total)))}</div>
        <div class="cd ls"><div class="ch">Módulos extra<button class="linkbtn" type="button" data-go="negocio/${b.id}/modulos">＋ Agregar</button></div>
          ${extras.length ? extras.map((k) => `<div class="it"><span class="av cm" aria-hidden="true">🧩</span><span class="t"><b>${esc(MODULES[k] || k)}</b><small>${esc(b.extraPrices?.[k] ? rd(b.extraPrices[k]) + " al mes" : "Sin costo")}</small></span>
            <button class="btn2 sm danger" type="button" data-unextra="${esc(k)}">Quitar</button></div>`).join("") : `<p class="empty">Ninguno. Con "Agregar" le sumas un módulo que su plan no trae.</p>`}</div>
      </div>
      <div>
        <div class="cd ls"><div class="ch">Pagos de este negocio</div><div id="biz-payments"><p class="empty">Cargando…</p></div></div>
      </div>
    </div>

    <div class="pane" data-pane="equipos">
      <div class="cd ls" id="devices"><p class="empty">Cargando…</p></div>
      <p class="note">Quitar un equipo le cierra la sesión: para volver a entrar necesita el correo y la contraseña del dueño.</p>
    </div>

    <div class="pane grid2" data-pane="copias mas">
      <div>
        <div class="h">Copias de este negocio</div>
        <div class="cd ls" id="biz-backups"><p class="empty">Cargando…</p></div>
      </div>
      <div>
        <div class="h">Respaldo</div>
        <div class="cd"><p class="note" style="margin-top:0">Baja una copia completa de su base de datos de hoy, para guardarla o revisarla.</p>
          <div class="acts mt"><button class="btn2" type="button" id="backup">Descargar respaldo</button></div></div>
      </div>
    </div>

    <div class="pane grid2" data-pane="cuenta mas">
      <div>
        <div class="h">Cuenta del dueño</div>
        <div class="cd"><p class="note" style="margin-top:0">Si el dueño olvidó su contraseña: le creas una temporal y, al entrar, la app le pide una nueva.</p>
          <div class="acts mt"><button class="btn2" type="button" id="temp-pass">Contraseña temporal</button></div></div>
      </div>
      <div>
        <div class="h">Cuidado</div>
        <div class="cd danger-zone"><div class="acts">
          <button class="btn2 ${b.suspended ? "ok" : "warn"}" type="button" id="suspend">${b.suspended ? "Reactivar" : "Suspender"}</button>
          <button class="btn2 danger" type="button" id="delete">Borrar negocio</button></div>
          <p class="note">${b.suspended ? (b.suspendedReason === "pago" ? "Suspendido por falta de pago: el dueño ve «Pagar y reactivar» en la app y se reactiva solo al pagar (por transferencia, cuando la apruebes). También puedes reactivarlo tú." : "Suspendido: nadie del negocio puede usar la app hasta que lo reactives.") : "Suspender deja el negocio sin acceso (por ejemplo, por falta de pago). Sus datos se conservan."}</p></div>
      </div>
    </div>`;
  // Pestañas: se recuerda la última mientras el panel esté abierto. "Más" (celular) junta Copias y Cuenta y cuidado.
  const showTab = (k) => {
    S.bizTab = k;
    document.querySelectorAll(".tabs .tab").forEach((t) => { const on = t.dataset.tab === k; t.classList.toggle("on", on); t.setAttribute("aria-selected", on); });
    document.querySelectorAll("[data-pane]").forEach((p) => p.classList.toggle("hidden", !p.dataset.pane.split(" ").includes(k)));
  };
  document.querySelectorAll("[data-tab]").forEach((t) => t.addEventListener("click", () => { showTab(t.dataset.tab); if (!t.classList.contains("tab")) window.scrollTo({ top: document.querySelector(".tabs").offsetTop - 70, behavior: "smooth" }); }));
  showTab(tab);
  $("fix-plan")?.addEventListener("click", () => $("change-plan").click());
  document.querySelectorAll("[data-unextra]").forEach((btn) => btn.addEventListener("click", async () => {
    const k = btn.dataset.unextra;
    if (!(await ask(`¿Quitarle ${esc(MODULES[k] || k)}?`, "Deja de verlo en la app y se deja de cobrar con el plan.", "Quitar", true))) return;
    act(id, () => post(`/negocios/${id}/modulos`, { module: k, add: false, monthly: 0 }), "Módulo quitado");
  }));

  const doPay = (months) => {
    const to = Math.max(Date.now(), b.paidUntil || 0) + months * 30 * DAY;
    act(id, () => post(`/negocios/${id}/pagado`, { until: to, months, amount: total * months }), "Pago registrado hasta el " + dY(to));
  };
  $("pay").addEventListener("click", () => {
    modal(`<h2>Registrar pago</h2><p class="mu">${esc(b.name)} · ${rd(total)} al mes. Se suman a partir de hoy o de la fecha pagada, la que sea más tarde.</p>
      <div class="choices">${[1, 3, 6, 12].map((m) => `<button class="choice" type="button" data-m="${m}">${monthsTxt(m)}<span>${rd(total * m)} · hasta el ${dY(Math.max(Date.now(), b.paidUntil || 0) + m * 30 * DAY)}</span></button>`).join("")}</div>
      <div class="end"><button class="btn2" data-close>Cancelar</button></div>`);
    document.querySelectorAll(".choice[data-m]").forEach((c) => c.addEventListener("click", () => { closeModal(); doPay(+c.dataset.m); }));
  });
  $("trial").addEventListener("click", () => {
    modal(`<h2>Dar más días</h2><p class="mu">Se alarga la prueba gratis. Hoy ${b.trialUntil ? "va hasta el " + dY(b.trialUntil) : "no tiene prueba"}.</p>
      <div class="choices">${[7, 14, 30].map((n) => `<button class="choice" type="button" data-d="${n}">+${n} días<span>hasta el ${dY(Math.max(Date.now(), b.trialUntil || 0) + n * DAY)}</span></button>`).join("")}</div>
      <div class="end"><button class="btn2" data-close>Cancelar</button></div>`);
    document.querySelectorAll(".choice[data-d]").forEach((c) => c.addEventListener("click", () => {
      closeModal(); act(id, () => post(`/negocios/${id}/prueba`, { days: +c.dataset.d }), `Listo: ${c.dataset.d} días más de prueba`);
    }));
  });
  $("change-plan").addEventListener("click", () => {
    modal(`<h2>Cambiar el plan</h2><p class="mu">${esc(b.name)} pasa al plan que elijas. Los extras que le vendiste se mantienen.</p>
      <div class="choices">${[...plans].sort((x, y) => (kindOf(x) !== typeKind(b.type)) - (kindOf(y) !== typeKind(b.type))).map((p) => `<label class="choice radio"><input type="radio" name="np" value="${esc(p.id)}" ${p.id === b.plan ? "checked" : ""}>
        <b>${esc(p.name)}${p.public ? "" : ' <span class="chip cm">Oculto</span>'}${kindOf(p) !== typeKind(b.type) ? ` <span class="chip cw">${esc(PLAN_KINDS[kindOf(p)])}</span>` : ""}</b><span>${rd(p.monthly)} al mes · ${plural(p.maxDevices, "equipo", "equipos")} · ${p.modules.length} módulos</span></label>`).join("")}</div>
      <div class="end"><button class="btn2" data-close>Cancelar</button><button class="btn" id="np-save">Cambiar plan</button></div>`);
    $("np-save").addEventListener("click", () => {
      const v = document.querySelector('input[name="np"]:checked')?.value;
      closeModal();
      if (v && v !== b.plan) act(id, () => post(`/negocios/${id}/plan`, { plan: v }), "Plan cambiado a " + planName(v));
    });
  });
  $("rename").addEventListener("click", () => editBusiness(b));
  $("edit-data").addEventListener("click", () => editBusiness(b));
  $("suspend").addEventListener("click", () => {
    if (b.suspended) return act(id, () => post(`/negocios/${id}/suspender`, { suspended: false }), "Negocio reactivado");
    // ¿Por qué? Por falta de pago (viene marcada): el dueño puede pagar desde la app y se reactiva solo. Por otra razón: solo tú lo reactivas.
    modal(`<h2>Suspender ${esc(b.name)}</h2>
      <div class="choices">
        <label class="choice radio"><input type="radio" name="sp-why" value="pago" checked><b>Por falta de pago</b><span>Ve la tarjeta roja con "Pagar y reactivar". Al pagar con tarjeta o PayPal se reactiva solo; por transferencia, cuando la apruebes.</span></label>
        <label class="choice radio"><input type="radio" name="sp-why" value="otra"><b>Por otra razón</b><span>No puede pagar para reactivarlo: ve "Escribir a Vitrina POS". Solo tú lo reactivas aquí.</span></label>
      </div>
      <div class="end"><button class="btn2" data-close>Cancelar</button><button class="btn" id="sp-go" style="background: var(--r); color: #fff">Suspender</button></div>`);
    $("sp-go").addEventListener("click", () => {
      const why = document.querySelector('input[name="sp-why"]:checked')?.value || "pago";
      closeModal();
      act(id, () => post(`/negocios/${id}/suspender`, { suspended: true, reason: why }), "Negocio suspendido por " + (why === "pago" ? "falta de pago" : "otra razón"));
    });
  });
  $("delete").addEventListener("click", () => {
    modal(`<h2>Borrar ${esc(b.name)}</h2>
      <p class="mu">Para cuentas de prueba o repetidas. Se quita de la nube: sus equipos dejan de entrar y no aparece más en el panel.</p>
      <ul class="small mu"><li>Un negocio con pagos registrados no se borra: suspéndelo.</li><li>Su base no se pierde del todo: queda apartada en el servidor y en las copias de la noche.</li>
      <li>Si la cuenta del dueño no tiene otro negocio, se borra también (el correo queda libre).</li></ul>
      <label for="del-confirm">Escribe el nombre del negocio para confirmar</label><input id="del-confirm" autocomplete="off" placeholder="${esc(b.name)}">
      <div class="end"><button class="btn2" data-close>Cancelar</button><button class="btn2 danger" id="del-go">Borrar negocio</button></div>`);
    $("del-go").addEventListener("click", async () => {
      $("del-go").disabled = true;
      try { const r = await post(`/negocios/${id}/borrar`, { confirm: $("del-confirm").value }); closeModal(); toast(r.message); await load(); go("negocios"); loadSide(); }
      catch (err) { toast(err.message); $("del-go").disabled = false; }
    });
  });
  $("temp-pass").addEventListener("click", async () => {
    if (!(await ask("¿Crear una contraseña temporal?", `Para ${esc(b.email)}. La contraseña actual deja de servir; al entrar, la app le pide una nueva.`, "Crear"))) return;
    try {
      const r = await post(`/cuentas/${b.accountId}/restablecer`);
      modal(`<h2>Contraseña temporal</h2><p class="mu">Dásela al dueño (${esc(r.email)}). Al entrar, la app le pide una nueva.</p>
        <div class="secret">${esc(r.temporaryPassword)}</div><div class="end"><button class="btn" data-close>Listo</button></div>`);
    } catch (err) { toast(err.message); }
  });
  $("backup").addEventListener("click", async () => {
    try {
      toast("Preparando el respaldo…");
      const res = await api(`/negocios/${id}/respaldo`, { raw: true });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(await res.blob());
      a.download = `negocio-${id}-${new Date().toISOString().slice(0, 10)}.db`;
      a.click(); URL.revokeObjectURL(a.href);
    } catch (err) { toast(err.message); }
  });
  loadDevices(b); loadBizBackups(b); loadBizFile(b);
}

/** Lo que la ficha carga aparte: pagos del negocio, cambio de plan programado y errores de su app. */
async function loadBizFile(b) {
  let f;
  try { f = await api(`/negocios/${b.id}/ficha`); }
  catch (err) { ["biz-payments", "biz-errors"].forEach((k) => { const x = $(k); if (x) x.innerHTML = `<p class="empty">${esc(err.message)}</p>`; }); return; }
  const kv = (k, v) => `<div class="kv"><span>${esc(k)}</span><b>${v}</b></div>`;
  const sch = $("biz-scheduled");
  if (sch) sch.innerHTML = kv("Cambio programado", f.scheduledPlan ? esc(`Baja a ${planName(f.scheduledPlan)}${f.scheduledFrom ? " el " + dY(f.scheduledFrom) : ""}`) : '<span class="mu">Ninguno</span>');
  const PAY_STATE = { aprobado: ["Aprobado", "cg"], pendiente: ["Por revisar", "cb"], rechazado: ["Rechazado", "cr"] };
  const pays = $("biz-payments");
  if (pays) {
    pays.innerHTML = f.payments.length ? f.payments.map((p, i) => `<button class="it" type="button" data-pi="${i}"><span class="av cm" aria-hidden="true">${p.method === "paypal" ? "🅿️" : p.method === "transferencia" ? "🏦" : "💳"}</span>
      <span class="t"><b>${esc(rd(p.amount))} · ${esc(payPlan(p))} ${esc(monthsTxt(p.months))}</b><small>${esc([dS(p.at), METHOD[p.method] || p.method, p.card && p.card !== "PayPal" ? p.card : "", p.auto ? "automático" : ""].filter(Boolean).join(" · "))}</small></span>
      <span class="chip ${(PAY_STATE[p.state] || ["", "cm"])[1]}">${esc((PAY_STATE[p.state] || [p.state])[0])}</span></button>`).join("")
      : `<div class="it"><span class="av cm" aria-hidden="true">💳</span><span class="t"><b>Todavía no ha pagado</b><small class="wrap">Aquí salen sus pagos (tarjeta, PayPal o transferencia) con su comprobante.</small></span></div>`;
    pays.querySelectorAll("[data-pi]").forEach((x) => x.addEventListener("click", () => { const p = f.payments[+x.dataset.pi]; showPay(p, p.state === "pendiente" ? "pending" : "done"); }));
  }
  const errs = $("biz-errors");
  if (errs) errs.innerHTML = f.errors.length ? f.errors.slice(0, 5).map((e) => `<a class="it" href="#/error/${encodeURIComponent(e.fingerprint)}"><span class="av ${e.count >= 3 ? "cr" : "cw"}" aria-hidden="true">${e.count}</span>
      <span class="t"><b>${esc(e.type)}</b><small>${esc([e.screen ? "En " + e.screen : "", e.versions.join(", "), "última vez " + ago(e.last)].filter(Boolean).join(" · "))}</small></span><span class="chev" aria-hidden="true">›</span></a>`).join("")
    : `<p class="note">Ninguno sin resolver.</p>`;
}

async function loadDevices(b) {
  try {
    const devs = (await api(`/negocios/${b.id}/equipos`)).filter((x) => !x.revoked);
    const box = $("devices"); if (!box) return;
    box.innerHTML = devs.length ? devs.map((x) => `<div class="it"><span class="av cm" aria-hidden="true">${/android|ios|iphone/i.test(x.platform) ? "📱" : "💻"}</span>
      <span class="t"><b>${esc(x.name)}</b><small>${esc([x.platform, x.memberUserId ? "celular de empleado" : "", "último uso " + (x.lastUse ? ago(x.lastUse) : "nunca")].filter(Boolean).join(" · "))}</small></span>
      <button class="btn2 sm danger" type="button" data-revoke="${esc(x.id)}">Quitar</button></div>`).join("") : `<p class="empty">Sin equipos conectados.</p>`;
    box.querySelectorAll("[data-revoke]").forEach((btn) => btn.addEventListener("click", async () => {
      if (!(await ask("¿Quitarle el acceso a este equipo?", "Tendrá que entrar otra vez con el correo y la contraseña del dueño.", "Quitar", true))) return;
      act(b.id, () => post(`/negocios/${b.id}/equipos/${encodeURIComponent(btn.dataset.revoke)}/quitar`), "Equipo quitado");
    }));
  } catch (err) { const box = $("devices"); if (box) box.innerHTML = `<p class="empty">${esc(err.message)}</p>`; }
}

async function loadBizBackups(b) {
  const box = () => $("biz-backups");
  try {
    const l = await api(`/negocios/${b.id}/copias`);
    if (!box()) return;
    const all = [...new Set([...l.local, ...l.cloud])].sort().reverse();
    box().innerHTML = (all.length ? all.slice(0, 10).map((d) => `<div class="it"><span class="av cm" aria-hidden="true">💾</span><span class="t"><b>${esc(fday(d))}</b>
      <small>${[l.local.includes(d) ? "Servidor" : "", l.cloud.includes(d) ? "Spaces" : ""].filter(Boolean).join(" y ")}</small></span>
      <button class="btn2 sm" type="button" data-restore="${esc(d)}" data-cloud="${l.local.includes(d) ? "0" : "1"}">Restaurar</button></div>`).join("")
      : `<p class="empty">Todavía no hay copias de este negocio.</p>`) + (l.cloudError ? `<p class="note rd">Spaces: ${esc(l.cloudError)}</p>` : "");
    box().querySelectorAll("[data-restore]").forEach((btn) => btn.addEventListener("click", () => askRestore(b.id, btn.dataset.restore, btn.dataset.cloud === "1")));
  } catch (err) { if (box()) box().innerHTML = `<p class="empty">${esc(err.message)}</p>`; }
}

function askRestore(id, day, fromCloud) {
  modal(`<h2>Restaurar ${esc(bizName(id))}</h2>
    <p>El negocio vuelve a como estaba en la copia del <b>${esc(fday(day))}</b>${fromCloud ? " (se baja de Spaces)" : ""}.</p>
    <ul class="small mu">
      <li>Las ventas y cambios hechos después de esa fecha se pierden.</li>
      <li>Los comprobantes fiscales (e-CF) emitidos después <b>se conservan</b>: la DGII ya los tiene.</li>
      <li>Antes se guarda una copia de cómo está ahora, por si hay que volver atrás.</li>
      <li>Los equipos del negocio vuelven a bajar todos los datos solos.</li>
    </ul>
    <label for="rs-confirm">Escribe RESTAURAR para confirmar</label><input id="rs-confirm" autocomplete="off">
    <div class="end"><button class="btn2" data-close>Cancelar</button><button class="btn2 danger" id="rs-go">Restaurar</button></div>`);
  $("rs-go").addEventListener("click", async () => {
    const confirm = $("rs-confirm").value.trim().toUpperCase();
    if (confirm !== "RESTAURAR") return toast("Escribe RESTAURAR para confirmar");
    $("rs-go").disabled = true; $("rs-go").textContent = "Restaurando…";
    try { const r = await post(`/negocios/${id}/restaurar`, { day, fromCloud, confirm }); closeModal(); toast(r.message); }
    catch (err) { toast(err.message); $("rs-go").disabled = false; $("rs-go").textContent = "Restaurar"; }
  });
}

/** Módulos de un negocio: lo que trae su plan y los extras que se le venden (con su precio). */
function renderBizModules(id) {
  const b = businesses.find((x) => x.id === id);
  if (!b) return go("negocios");
  const plan = planOf(b), prices = b.extraPrices || {};
  setTop({ back: "negocio/" + id, backDesk: true, title: "Módulos", sub: `${b.name} · plan ${plan?.name || b.plan}` });
  const included = (plan?.modules || [...ALWAYS]).slice().sort((x, y) => Object.keys(MODULES).indexOf(x) - Object.keys(MODULES).indexOf(y));
  const extras = Object.keys(MODULES).filter((k) => !ALWAYS.has(k) && !plan?.modules.includes(k));
  $("view").innerHTML = `<div class="narrow">
    <div class="h">Incluidos en ${esc(plan?.name || "su plan")}</div>
    <div class="cd"><div class="fl" style="margin:0">${included.map((k) => `<span class="chip cg">✓ ${esc(MODULES[k] || k)}</span>`).join(" ")}</div></div>
    <div class="h">Extras que le puedes vender</div>
    <div class="cd kvs">${extras.length ? extras.map((k) => {
      const on = b.extras.includes(k);
      return `<div class="tg"><span><b>${esc(MODULES[k])}</b><small>${esc(MOD_DESC[k] || "")}</small></span><span class="xp">
        <span class="moneyin sm ${on ? "" : "off"}"><label class="sr" for="mp-${k}">Precio al mes de ${esc(MODULES[k])}</label><input id="mp-${k}" type="number" inputmode="numeric" min="0" step="1" data-mod-price="${k}" value="${on ? ((prices[k] || 0) / 100).toFixed(0) : ""}" ${on ? "" : "disabled"} placeholder="—"></span>
        <label class="sw"><span class="sr">${esc(MODULES[k])}</span><input type="checkbox" data-mod="${k}" ${on ? "checked" : ""}><span></span></label></span></div>`;
    }).join("") : `<p class="empty">Su plan ya trae todos los módulos.</p>`}</div>
    <div class="cd kvs"><div class="kv"><span>Plan ${esc(plan?.name || b.plan)}</span><b>${rd(plan?.monthly)}</b></div>
      ${b.extras.filter((k) => !plan?.modules.includes(k)).map((k) => `<div class="kv"><span>${esc(MODULES[k] || k)} (extra)</span><b>${rd(prices[k])}</b></div>`).join("")}
      <div class="kv"><span><b style="color:var(--ink)">Total al mes</b></span><b>${rd(monthlyOf(b))}</b></div></div>
    <p class="note">Al encender un extra, le aparece enseguida en la app. El precio es lo que paga al mes por ese módulo.</p></div>`;
  document.querySelectorAll("[data-mod]").forEach((c) => c.addEventListener("change", () => {
    const monthly = Math.max(0, Math.round(+(document.querySelector(`[data-mod-price="${c.dataset.mod}"]`)?.value || 0) * 100));
    act(id, () => post(`/negocios/${id}/modulos`, { module: c.dataset.mod, add: c.checked, monthly }),
      c.checked ? MODULES[c.dataset.mod] + " encendido: ya le aparece en la app" : MODULES[c.dataset.mod] + " apagado");
  }));
  document.querySelectorAll("[data-mod-price]").forEach((inp) => inp.addEventListener("change", () =>
    act(id, () => post(`/negocios/${id}/modulos`, { module: inp.dataset.modPrice, add: true, monthly: Math.max(0, Math.round(+inp.value * 100)) }), "Precio del módulo guardado")));
}

// ---------- Planes ----------
const kindOf = (p) => p.kind || "GENERAL";
const usersOf = (id) => businesses.filter((b) => b.plan === id).length;
function limitsText(p) {
  return [plural(p.maxDevices, "equipo", "equipos"), p.maxUsers ? plural(p.maxUsers, "usuario", "usuarios") : "usuarios sin límite",
    p.maxBranches ? plural(p.maxBranches, "sucursal", "sucursales") : "sucursales sin límite", p.maxPhotosMb ? p.maxPhotosMb + " MB fotos" : "fotos sin límite"].join(" · ");
}
function renderPlans() {
  setTop({ title: "Planes", sub: "Precios y lo que incluye cada uno", actions: `<button class="ic" type="button" id="new-plan" aria-label="Plan nuevo">＋</button>` });
  const shown = plans.filter((p) => kindOf(p) === plansKind);
  const offYearly = plans.filter((p) => p.monthly > 0 && p.yearly !== yearlyOf(p.monthly));
  // Negocios de este tipo que están en un plan general: siguen igual hasta pasarlos al plan de su tipo.
  const target = shown.find((p) => p.recommended) || shown[0];
  const famMods = Object.keys(MOD_KIND).filter((k) => MOD_KIND[k].includes(plansKind));
  const legacy = plansKind === "GENERAL" || !target ? [] : businesses.filter((b) => (b.type === plansKind || (b.extras || []).some((k) => famMods.includes(k)))
    && kindOf(plans.find((p) => p.id === b.plan) || {}) === "GENERAL");
  $("view").innerHTML = `
    <div class="fl" role="group" aria-label="Tipo de plan">${Object.entries(PLAN_KINDS).map(([k, v]) => `<button type="button" class="${k === plansKind ? "on" : ""}" data-kind="${k}" aria-pressed="${k === plansKind}">${esc(v)}</button>`).join("")}</div>
    <div class="grid3">${shown.map((p) => { const n = usersOf(p.id); return `<a class="cd plan click ${p.recommended ? "rec" : ""}" href="#/plan/${encodeURIComponent(p.id)}" style="display:block;color:inherit;text-decoration:none">
      <div class="top2"><div><b class="nm">${esc(p.name)}</b><div class="d">${esc(p.description || "Sin descripción")}</div></div>
        <div class="chips">${p.public ? '<span class="chip cg">Se ofrece</span>' : '<span class="chip cm">Oculto</span>'}${p.recommended ? '<span class="chip cb">Recomendado</span>' : ""}</div></div>
      <div class="pr"><b>${rd(p.monthly)}</b><span>/mes · ${rd(p.yearly)}/año</span></div>
      <div class="lim">${esc(limitsText(p))} · <b>${plural(n, "negocio", "negocios")}</b></div></a>`; }).join("") || `<div class="cd"><p class="empty">Todavía no hay planes de este tipo.</p></div>`}</div>
    <p class="note c">Toca un plan para cambiar su precio, límites y módulos.</p>
    ${offYearly.length ? `<p class="note c">${plural(offYearly.length, "plan tiene", "planes tienen")} el precio anual distinto de ${12 - FREE_MONTHS} meses. <button class="linkbtn" type="button" id="fix-yearly">Calcular el anual de todos</button></p>` : ""}
    ${legacy.length ? `<div class="h">Negocios de ${esc(PLAN_KINDS[plansKind].toLowerCase())} en un plan general</div>
      <div class="cd ls">${legacy.map((b) => `<div class="it">${av(b)}<span class="t"><b>${esc(b.name)}</b><small>${esc(planName(b.plan))}${(b.extras || []).length ? " + extras" : ""}</small></span>
        <button class="btn2 sm" type="button" data-tokind="${b.id}">Pasar a ${esc(target.name)}</button></div>`).join("")}</div>
      <p class="note">Siguen igual hasta que los pases. Al pasarlos al plan ${esc(target.name)}, se les quitan los extras que ese plan ya trae.</p>` : ""}`;
  document.querySelectorAll("[data-kind]").forEach((btn) => btn.addEventListener("click", () => { plansKind = btn.dataset.kind; renderPlans(); }));
  $("fix-yearly")?.addEventListener("click", async () => {
    if (!(await ask("¿Calcular el precio anual?", offYearly.map((p) => `${esc(p.name)}: ${rd(p.yearly)} → <b>${rd(yearlyOf(p.monthly))}</b>`).join("<br>"), "Cambiar"))) return;
    try { for (const p of offYearly) await post(`/planes/${p.id}/precios`, { monthly: p.monthly, yearly: yearlyOf(p.monthly) }); await load(); renderPlans(); toast("Precios anuales calculados"); }
    catch (err) { toast(err.message); }
  });
  document.querySelectorAll("[data-tokind]").forEach((btn) => btn.addEventListener("click", async () => {
    const b = businesses.find((x) => String(x.id) === btn.dataset.tokind);
    if (!b || !target || !(await ask(`¿Pasar ${b.name} al plan ${target.name}?`, "Lo que ese plan trae deja de cobrarse como extra.", "Pasar"))) return;
    try {
      await post(`/negocios/${b.id}/plan`, { plan: target.id });
      for (const k of (b.extras || []).filter((k) => target.modules.includes(k))) await post(`/negocios/${b.id}/modulos`, { module: k, add: false, monthly: 0 });
      await load(); renderPlans(); toast(`${b.name} pasó al plan ${target.name}`);
    } catch (e) { toast(e.message); }
  }));
  $("new-plan").addEventListener("click", () => {
    modal(`<h2>Plan nuevo</h2><p class="mu">Empieza oculto, con Ventas, 1 equipo y 2 usuarios, en ${esc(PLAN_KINDS[plansKind])}. Después le pones precio, límites y módulos, y lo marcas para ofrecerlo.</p>
      <label for="np-name">Nombre</label><input id="np-name" maxlength="40" placeholder="Por ejemplo: Taller, Mayorista" autofocus>
      <div class="end"><button class="btn2" data-close>Cancelar</button><button class="btn" id="np-ok">Crear plan</button></div>`);
    $("np-ok").addEventListener("click", async () => {
      const name = $("np-name").value.trim();
      if (!name) return toast("Escribe el nombre del plan");
      try { const before = new Set(plans.map((p) => p.id)); const after = await post("/planes", { name, kind: plansKind }); closeModal(); await load();
        const made = after.find((p) => !before.has(p.id)); toast("Plan creado"); if (made) go("plan/" + made.id); else renderPlans(); }
      catch (err) { toast(err.message); }
    });
  });
}

/** Editar un plan: precio, límites (− / +), fotos, módulos y si se ofrece. Se guarda todo junto. */
function renderPlanEdit(id) {
  const p = plans.find((x) => x.id === id);
  if (!p) { toast("Ese plan no existe"); return go("planes"); }
  const n = { ...p, modules: [...p.modules] };
  const users = usersOf(p.id);
  setTop({ back: "planes", backDesk: true, title: "Plan " + p.name, sub: users ? `${plural(users, "negocio lo usa", "negocios lo usan")}` : "Ningún negocio lo usa todavía",
    actions: `<button class="btn sm" type="button" id="pe-save" disabled>Guardar</button>` });
  const mods = kindModules(kindOf(p)).filter((k) => !ALWAYS.has(k));
  const always = Object.keys(MODULES).filter((k) => ALWAYS.has(k));
  const ordered = [...mods.filter((k) => p.modules.includes(k)), ...mods.filter((k) => !p.modules.includes(k))];
  const SHOW = 6;
  const modRow = (k, hidden) => `<div class="tg ${hidden ? "more hidden" : ""}"><label for="m-${k}" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">${esc(MODULES[k])}</label>
    <label class="sw"><input type="checkbox" id="m-${k}" data-m="${k}" ${n.modules.includes(k) ? "checked" : ""}><span></span></label></div>`;
  const step = (f, label, min, stepBy, unit) => `<div class="tg"><span id="l-${f}">${esc(label)}${f !== "maxDevices" ? `<small id="h-${f}">${n[f] ? "" : "sin límite"}</small>` : ""}</span>
    <span class="step"><button type="button" data-dec="${f}" aria-label="Menos ${esc(label.toLowerCase())}">−</button>
    <input type="number" inputmode="numeric" class="${unit ? "wide" : ""}" min="${min}" step="${stepBy}" data-f="${f}" value="${n[f]}" aria-labelledby="l-${f}">
    <button type="button" data-inc="${f}" aria-label="Más ${esc(label.toLowerCase())}">+</button></span></div>`;
  $("view").innerHTML = `<div class="grid2">
    <div>
      <div class="h">Precio</div>
      <div class="cd"><div class="row2">
        <div><label for="pe-monthly">Mensual</label><div class="moneyin"><input id="pe-monthly" type="number" inputmode="numeric" min="0" step="1" value="${(n.monthly / 100).toFixed(0)}"></div></div>
        <div><label for="pe-yearly">Anual (${12 - FREE_MONTHS} meses)</label><div class="moneyin"><input id="pe-yearly" type="number" inputmode="numeric" min="0" step="1" value="${(n.yearly / 100).toFixed(0)}"></div></div>
      </div><p class="note">Al cambiar el mensual, el anual se calcula solo (${FREE_MONTHS} meses gratis). Puedes ajustarlo a mano.</p></div>
      <div class="h">Límites <span>· 0 = sin límite</span></div>
      <div class="cd kvs">${step("maxDevices", "Equipos", 1, 1)}${step("maxUsers", "Usuarios", 0, 1)}${step("maxBranches", "Sucursales", 0, 1)}${step("maxPhotosMb", "Fotos (MB)", 0, 50, true)}</div>
    </div>
    <div>
      <div class="h" id="mod-h">Módulos · ${n.modules.filter((k) => mods.includes(k)).length + always.length} de ${mods.length + always.length}</div>
      <div class="cd kvs">${always.map((k) => `<div class="tg"><span>${esc(MODULES[k])}</span><span class="mu small">siempre</span></div>`).join("")}
        ${ordered.map((k, i) => modRow(k, i >= SHOW)).join("")}
        ${ordered.length > SHOW ? `<button class="kv" type="button" id="mod-more"><span>Ver los ${ordered.length - SHOW} restantes</span><b>›</b></button>` : ""}</div>
      <div class="h">Datos</div>
      <div class="cd kvs">
        <button class="kv" type="button" id="pe-name"><span>Nombre y descripción</span><b>${esc(n.name)} ›</b></button>
        <div class="tg"><label for="pe-pub" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">Se ofrece a los clientes nuevos<small>Un plan oculto sigue valiendo para quien ya lo tiene</small></label>
          <label class="sw"><input type="checkbox" id="pe-pub" ${n.public ? "checked" : ""}><span></span></label></div>
        <div class="kv"><span>Recomendado</span>${p.recommended ? "<b class='g'>Sí</b>" : `<button class="linkbtn" type="button" id="pe-rec">Marcar como recomendado</button>`}</div>
      </div>
      <p class="note">Los cambios valen para todos los negocios de este plan${users ? ` (${plural(users, "negocio", "negocios")})` : ""}.</p>
      <button class="btn wide" type="button" id="pe-save2" disabled style="margin-top:12px">Guardar</button>
    </div></div>`;

  const changed = () => n.monthly !== p.monthly || n.yearly !== p.yearly || ["maxDevices", "maxUsers", "maxBranches", "maxPhotosMb"].some((f) => n[f] !== p[f])
    || n.public !== p.public || n.name !== p.name || (n.description || "") !== (p.description || "") || n.modules.length !== p.modules.length || n.modules.some((m) => !p.modules.includes(m));
  const mark = () => { const c = changed(); S.dirty = c ? "plan/" + id : null; $("pe-save").disabled = !c; $("pe-save2").disabled = !c;
    $("mod-h").textContent = `Módulos · ${n.modules.filter((k) => mods.includes(k)).length + always.length} de ${mods.length + always.length}`; };
  $("pe-monthly").addEventListener("input", (e) => {
    n.monthly = Math.max(0, Math.round(+e.target.value || 0)) * 100; n.yearly = yearlyOf(n.monthly);
    $("pe-yearly").value = (n.yearly / 100).toFixed(0); mark();
  });
  $("pe-yearly").addEventListener("input", (e) => { n.yearly = Math.max(0, Math.round(+e.target.value || 0)) * 100; mark(); });
  const setF = (f, v) => {
    const min = f === "maxDevices" ? 1 : 0;
    n[f] = Math.max(min, Math.round(+v || 0));
    const inp = document.querySelector(`input[data-f="${f}"]`); if (+inp.value !== n[f]) inp.value = n[f];
    const hint = $("h-" + f); if (hint) hint.textContent = n[f] ? "" : "sin límite";
    mark();
  };
  document.querySelectorAll("input[data-f]").forEach((inp) => inp.addEventListener("input", () => setF(inp.dataset.f, inp.value)));
  document.querySelectorAll("[data-dec]").forEach((b) => b.addEventListener("click", () => { const f = b.dataset.dec; setF(f, n[f] - (f === "maxPhotosMb" ? 50 : 1)); }));
  document.querySelectorAll("[data-inc]").forEach((b) => b.addEventListener("click", () => { const f = b.dataset.inc; setF(f, n[f] + (f === "maxPhotosMb" ? 50 : 1)); }));
  document.querySelectorAll("input[data-m]").forEach((c) => c.addEventListener("change", () => {
    n.modules = c.checked ? [...new Set([...n.modules, c.dataset.m])] : n.modules.filter((x) => x !== c.dataset.m); mark();
  }));
  $("mod-more")?.addEventListener("click", (e) => { document.querySelectorAll(".tg.more").forEach((r) => r.classList.remove("hidden")); e.currentTarget.remove(); });
  $("pe-pub").addEventListener("change", (e) => { n.public = e.target.checked; mark(); });
  $("pe-name").addEventListener("click", () => {
    modal(`<h2>Nombre y descripción</h2>
      <label for="pn-name">Nombre</label><input id="pn-name" maxlength="40" value="${esc(n.name)}">
      <label for="pn-desc">Para quién es (lo ve el cliente al crear la cuenta)</label><textarea id="pn-desc" rows="3" maxlength="200">${esc(n.description || "")}</textarea>
      <div class="end"><button class="btn2" data-close>Cancelar</button><button class="btn" id="pn-ok">Aplicar</button></div>`);
    $("pn-ok").addEventListener("click", () => {
      const name = $("pn-name").value.trim();
      if (!name) return toast("Escribe el nombre del plan");
      n.name = name; n.description = $("pn-desc").value.trim(); closeModal();
      $("pe-name").querySelector("b").textContent = name + " ›"; mark();
    });
  });
  $("pe-rec")?.addEventListener("click", async () => {
    try { plans = await post(`/planes/${p.id}/datos`, { name: p.name, description: p.description || "", public: p.public, kind: kindOf(p), recommended: true }); toast(`${p.name} queda como recomendado`); S.dirty = null; renderPlanEdit(id); }
    catch (e) { toast(e.message); }
  });
  const save = async () => {
    $("pe-save").disabled = true; $("pe-save2").disabled = true;
    try {
      if (n.name !== p.name || (n.description || "") !== (p.description || "") || n.public !== p.public)
        await post(`/planes/${id}/datos`, { name: n.name, description: n.description || "", public: n.public });
      if (n.monthly !== p.monthly || n.yearly !== p.yearly) await post(`/planes/${id}/precios`, { monthly: n.monthly, yearly: n.yearly });
      if (["maxDevices", "maxUsers", "maxBranches", "maxPhotosMb"].some((f) => n[f] !== p[f]))
        await post(`/planes/${id}/limites`, { maxDevices: Math.max(1, n.maxDevices), maxUsers: n.maxUsers, maxBranches: n.maxBranches, maxPhotosMb: n.maxPhotosMb ?? 500 });
      for (const m of Object.keys(MODULES)) {
        const was = p.modules.includes(m), is = n.modules.includes(m);
        if (was !== is) await post(`/planes/${id}/modulos`, { module: m, include: is });
      }
      S.dirty = null; await load(); toast("Plan guardado"); renderPlanEdit(id);
    } catch (err) { toast(err.message); mark(); }
  };
  $("pe-save").addEventListener("click", save); $("pe-save2").addEventListener("click", save);
}

// ---------- Cobros ----------
function payDetail(p, online) {
  return `<div class="cd kvs">
    <div class="kv"><span>Negocio</span><b>${esc(p.businessName)}</b></div>
    <div class="kv"><span>Monto</span><b>${rd(p.amount)}${p.usd ? " · " + usd(p.usd) : ""}</b></div>
    <div class="kv"><span>Cómo</span><b>${esc(METHOD[p.method] || p.method)}${p.card && p.card !== "PayPal" ? " · " + esc(p.card) : ""}</b></div>
    <div class="kv"><span>Plan</span><b>${esc(payPlan(p))} · ${monthsTxt(p.months)}</b></div>
    <div class="kv"><span>Cuándo</span><b>${esc(dT(p.at))}</b></div>
    ${p.reference ? `<div class="kv"><span>Referencia</span><b>${esc(p.reference)}</b></div>` : ""}
    ${p.order ? `<div class="kv"><span>Orden</span><b>${esc(p.order)}</b></div>` : ""}
    ${p.until ? `<div class="kv"><span>Pagado hasta</span><b>${esc(dY(p.until))}</b></div>` : ""}
    ${p.note ? `<div class="kv wrap"><span>Nota</span><b>${esc(p.note)}</b></div>` : ""}
  </div>`;
}
const ONLINE_CHIP = { en_linea: '<span class="chip cw">Sin terminar</span>', cancelado: '<span class="chip cr">Cancelado</span>', practica: '<span class="chip cb">Práctica</span>' };

async function approve(p, online) {
  const text = online ? `¿Ya viste en el portal del banco que se cobraron ${rd(p.amount)} de ${esc(p.businessName)}${p.order ? " (orden " + esc(p.order) + ")" : ""}? ${p.changeTo ? `Cambia al plan ${esc(planName(p.changeTo))} desde hoy, por ${monthsTxt(p.months)}.` : `Su plan se extiende ${monthsTxt(p.months)}.`}`
    : `${p.changeTo ? `Cambia al plan ${esc(planName(p.changeTo))} desde hoy, por ${monthsTxt(p.months)},` : `Su plan se extiende ${monthsTxt(p.months)}`} y al cliente le llega el recibo.`;
  if (!(await ask(`¿Aprobar ${rd(p.amount)} de ${p.businessName}?`, text, "Aprobar"))) return;
  try { await post(`/cobros/${p.id}/aprobar`); toast("Pago aprobado: se le envió el recibo"); await load(); route(); loadSide(); } catch (err) { toast(err.message); }
}
async function verify(p) {
  try {
    const r = await post(`/cobros/${p.id}/verificar`);
    toast(r.state === "aprobado" ? "El banco confirmó el pago: el plan quedó extendido" : r.state === "cancelado" ? "El banco dice que no se cobró" : "El banco todavía no confirma el pago");
    route(); loadSide();
  } catch (err) { toast(err.message); }
}
async function reject(p) {
  const note = await askText("Rechazar el pago", `${esc(p.businessName)} · ${rd(p.amount)}. El mensaje le llega al cliente por correo.`, "No encontramos la transferencia", "Rechazar");
  if (note === null) return;
  try { await post(`/cobros/${p.id}/rechazar`, { message: note }); toast("Pago rechazado"); route(); loadSide(); } catch (err) { toast(err.message); }
}
async function showPay(p, kind) {
  let img = "";
  if (kind === "pending" && p.hasReceipt) {
    try { const res = await api(`/cobros/${p.id}/comprobante`, { raw: true }); img = `<img src="${URL.createObjectURL(await res.blob())}" alt="Comprobante" style="width:100%;border-radius:12px;max-height:55vh;object-fit:contain;margin:6px 0 10px">`; }
    catch (err) { img = `<p class="note rd">${esc(err.message)}</p>`; }
  }
  const canVerify = kind === "online" && p.state !== "practica" && (p.method === "tarjeta-cardnet" || p.method === "paypal");
  modal(`<h2>${kind === "pending" ? "Comprobante" : kind === "online" ? "Pago en línea" : "Pago"}</h2>${img}${payDetail(p)}
    <div class="end">${kind === "pending" ? `<button class="btn2 danger" id="pd-reject">Rechazar</button><button class="btn" id="pd-approve">Aprobar</button>`
      : kind === "online" && p.state !== "practica" ? `${canVerify ? '<button class="btn2" id="pd-verify">Verificar con el banco</button>' : ""}<button class="btn" id="pd-approve">Aprobar</button>`
      : '<button class="btn" data-close>Cerrar</button>'}</div>`);
  $("pd-reject")?.addEventListener("click", () => { closeModal(); reject(p); });
  $("pd-approve")?.addEventListener("click", () => { closeModal(); approve(p, kind === "online"); });
  $("pd-verify")?.addEventListener("click", () => { closeModal(); verify(p); });
}

async function renderBilling() {
  const now = new Date();
  setTop({ title: "Cobros", sub: `${MONTH[now.getMonth()][0].toUpperCase()}${MONTH[now.getMonth()].slice(1)} ${now.getFullYear()}`,
    actions: `<button class="ic" type="button" data-go="cobros/ajustes" aria-label="Ajustes de cobro">⚙️</button>` });
  if (!S.bill) loading();
  try { S.bill = await api("/cobros"); renderNav(); } catch (err) { return failed(err); }
  if (S.path !== "cobros") return;
  const b = S.bill, a = b.auto;
  const review = [...b.pending.map((p) => ["pending", p]), ...(b.online || []).filter((p) => p.state === "en_linea").map((p) => ["online", p])];
  const canAct = (r) => r.state === "fallo" || r.state === "vencida" || r.state === "apagada";
  $("view").innerHTML = `
    <div class="cd hero"><div class="l">Cobrado este mes</div><div class="v">${rd(b.paidMonth)}</div>
      <div class="s">${esc([plural(b.paidMonthCount, "pago", "pagos"), `por cobrar ${rd(b.dueMonth)} de ${plural(b.dueMonthCount, "negocio", "negocios")}`, b.inGrace ? `${b.inGrace} en período de gracia` : ""].filter(Boolean).join(" · "))}</div></div>
    <div class="grid2"><div>
      <div class="h">Por revisar · ${review.length}</div>
      ${review.length ? review.map(([k, p]) => `<div class="cd">
        <div class="it" style="padding-top:0;min-height:0"><span class="av cb" aria-hidden="true">${k === "pending" ? "🧾" : "💳"}</span>
          <span class="t"><b>${esc(p.businessName)} · ${rd(p.amount)}</b><small>${esc([METHOD[p.method] || p.method, p.reference ? "ref. " + p.reference : "", ago(p.at), k === "online" ? "no se completó" : payPlan(p) + " · " + monthsTxt(p.months)].filter(Boolean).join(" · "))}</small></span></div>
        <div class="acts" style="margin-top:8px"><button class="btn2" type="button" data-show="${k}:${p.id}">Ver detalle</button><button class="btn" type="button" data-ok="${k}:${p.id}">Aprobar</button></div></div>`).join("")
        : `<div class="cd"><p class="empty">Nada por revisar. Las transferencias con comprobante y los pagos en línea sin terminar salen aquí.</p></div>`}
      ${a ? `<div class="h">Renovación automática</div>
      <div class="cd kvs">
        <div class="tg"><label for="auto-on" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">Cobrar solo con la tarjeta guardada<small>${a.on ? "Encendido: se cobra el día que vence" : "Apagado: solo se mandan los avisos"}</small></label>
          <label class="sw"><input type="checkbox" id="auto-on" ${a.on ? "checked" : ""}><span></span></label></div>
        <div class="kv"><span>Con tarjeta guardada</span><b>${a.withCard} de ${a.businesses}</b></div>
        <div class="kv"><span>Se cobran esta semana</span><b>${a.weekCount}${a.weekCount ? " · " + rd(a.weekAmount) : ""}</b></div>
        <div class="kv"><span>Fallidos</span><b class="${a.failed ? "rd" : ""}">${a.failed ? a.failed + " · se reintenta solo" : "ninguno"}</b></div>
        <div class="kv"><span>Cobrado automático</span><b>${rd(a.paidMonth)}</b></div>
        ${a.practice ? `<div class="kv"><span><span class="chip cw">Modo práctica</span></span><span class="mu small" style="font-weight:600">no se cobra nada de verdad</span></div>` : ""}
        ${a.azulApi ? "" : `<p class="note">Sin las claves del API de Azul (<code>vitrina-cobros azul</code>) las tarjetas de Azul no se cobran solas: les llega el aviso con el enlace.</p>`}
      </div>
      ${a.rows.length ? `<div class="cd ls">${a.rows.map((r) => { const [t, c] = AUTO_STATE[r.state] || [r.state, "cm"]; return `<div class="it">
        <span class="av cm" aria-hidden="true">💳</span><span class="t"><b>${esc(r.business)}</b><small>${esc([r.plan, r.card, r.at ? dS(r.at) : ""].filter(Boolean).join(" · "))}</small>
        ${r.reason && r.state === "fallo" ? `<small class="rd">${esc(r.reason)}</small>` : ""}
        ${canAct(r) ? `<span class="fx" style="gap:14px;margin-top:4px;justify-content:flex-start">${r.state === "fallo" ? `<button class="linkbtn" type="button" data-auto-retry="${r.businessId}">Reintentar</button>` : ""}<button class="linkbtn" type="button" data-auto-link="${r.businessId}">Enviar enlace</button></span>` : ""}</span>
        <span class="r"><b>${rd(r.amount)}</b><small><span class="chip ${c}">${esc(t)}</span></small></span></div>`; }).join("")}</div>` : ""}` : ""}
    </div><div>
      <div class="h">Últimos pagos</div>
      <div class="cd ls">${b.recent.length ? b.recent.map((p, i) => `<button class="it" type="button" data-recent="${i}">
        <span class="av ${avCls({ name: p.businessName, state: "" })}" aria-hidden="true">${esc(initials(p.businessName))}</span>
        <span class="t"><b>${esc(p.businessName)}</b><small>${esc([dS(p.at), METHOD[p.method] || p.method, p.card && p.card !== "PayPal" ? p.card : "", payPlan(p) + " " + monthsTxt(p.months)].filter(Boolean).join(" · "))}</small></span>
        <span class="r"><b>${rd(p.amount)}</b><small>${p.state === "aprobado" ? '<span class="chip cg">Pagado</span>' : '<span class="chip cr">Rechazado</span>'}</small></span></button>`).join("")
        : `<p class="empty">Todavía no hay pagos.</p>`}</div>
    </div></div>`;
  const find = (v) => { const [k, id] = v.split(":"); return [k, (k === "pending" ? b.pending : b.online).find((x) => x.id === +id)]; };
  document.querySelectorAll("[data-show]").forEach((x) => x.addEventListener("click", () => { const [k, p] = find(x.dataset.show); showPay(p, k); }));
  document.querySelectorAll("[data-ok]").forEach((x) => x.addEventListener("click", () => { const [k, p] = find(x.dataset.ok); approve(p, k === "online"); }));
  document.querySelectorAll("[data-recent]").forEach((x) => x.addEventListener("click", () => showPay(b.recent[+x.dataset.recent], "recent")));
  $("auto-on")?.addEventListener("change", async (e) => {
    const on = e.target.checked;
    if (!on && !(await ask("¿Apagar el cobro automático?", "No se cobrará nada solo: a los negocios les llegarán los avisos de vencimiento para pagar.", "Apagar", true))) { e.target.checked = true; return; }
    try { await post("/cobros/auto", { on }); toast(on ? "Cobro automático encendido" : "Cobro automático apagado"); renderBilling(); }
    catch (err) { toast(err.message); e.target.checked = !on; }
  });
  document.querySelectorAll("[data-auto-retry]").forEach((x) => x.addEventListener("click", async () => {
    const r = a.rows.find((y) => y.businessId === +x.dataset.autoRetry);
    if (!(await ask("¿Cobrar ahora?", `${rd(r.amount)} a ${esc(r.card)} de ${esc(r.business)}.`, "Cobrar"))) return;
    try { toast((await post(`/cobros/auto/${r.businessId}/reintentar`)).message); renderBilling(); } catch (err) { toast(err.message); }
  }));
  document.querySelectorAll("[data-auto-link]").forEach((x) => x.addEventListener("click", async () => {
    const r = a.rows.find((y) => y.businessId === +x.dataset.autoLink);
    if (!(await ask("¿Enviar el enlace de pago?", `A ${esc(r.business)} le llega un correo con el enlace para pagar su plan.`, "Enviar"))) return;
    try { toast((await post(`/cobros/auto/${r.businessId}/enlace`)).message); } catch (err) { toast(err.message); }
  }));
}

/** Ajustes de cobro (detrás del ⚙️): proveedores, formas de pago, tasa, cuentas, avisos, gracia y pagos en línea. */
async function renderBillingSettings() {
  setTop({ back: "cobros", backDesk: true, title: "Ajustes de cobro", sub: "Lo que ve el cliente en “Pagar tu plan”", actions: `<button class="btn sm" type="button" id="bs-save-top">Guardar</button>` });
  if (!S.bill) loading();
  try { S.bill = await api("/cobros"); } catch (err) { return failed(err); }
  if (S.path !== "cobros/ajustes") return;
  const b = S.bill, st = b.settings, online = b.online || [];
  const gw = (on, name, cmd) => `<div class="it" style="min-height:52px"><span class="dot ${on ? "" : "r"}"></span><span class="t"><b>${name}</b><small>${on ? "Claves puestas" : `Ponlas en el servidor con: ${cmd}`}</small></span></div>`;
  const accounts = st.accounts.split("\n").filter((l) => l.trim()).length;
  $("view").innerHTML = `<div class="grid2"><div>
    <div class="h">Proveedores <span>· las claves se ponen en el servidor</span></div>
    <div class="cd ls">${gw(st.azul, "Azul", "vitrina-cobros azul")}${gw(st.cardnet, "CardNET", "vitrina-cobros cardnet")}${gw(st.paypal, "PayPal", "vitrina-cobros paypal")}</div>
    <div class="h">Formas de pago</div>
    <div class="cd kvs">
      <div class="tg"><label for="bs-card" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">Tarjeta</label><label class="sw"><input type="checkbox" id="bs-card" ${st.card ? "checked" : ""}><span></span></label></div>
      <div class="tg"><label for="bs-prov" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">Se cobra con</label>
        <select id="bs-prov" style="width:auto;margin:0;min-width:130px">${[["AZUL", "Azul"], ["CARDNET", "CardNET"], ["PRACTICE", "Práctica"]].map(([v, t]) => `<option value="${v}" ${st.cardProvider === v ? "selected" : ""}>${t}</option>`).join("")}</select></div>
      <div class="tg"><label for="bs-pp" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">PayPal<small>Cobra en dólares</small></label><label class="sw"><input type="checkbox" id="bs-pp" ${st.paypalOn ? "checked" : ""}><span></span></label></div>
      <div class="tg"><label for="bs-prac" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">Modo práctica<small>Pagos simulados para probar: no se cobra nada</small></label><label class="sw"><input type="checkbox" id="bs-prac" ${st.practice ? "checked" : ""}><span></span></label></div>
    </div>
    <div class="h">Tasa del dólar</div>
    <div class="cd kvs" id="bs-tasa"></div>
    <div class="h">Transferencia o depósito</div>
    <div class="cd">
      <div class="fx" style="justify-content:flex-start;gap:6px"><span class="dot ${st.accounts ? "" : "w"}"></span><span class="small mu">${st.accounts ? plural(accounts, "cuenta", "cuentas") + " · el cliente sube el comprobante" : "Escribe tus cuentas para activarla"}</span></div>
      <label for="bs-accounts">Tus cuentas (una por línea, así las ve el cliente)</label>
      <textarea id="bs-accounts" rows="4" placeholder="Banco Popular · Ahorros · 812-345678-9 · A nombre de …">${esc(st.accounts)}</textarea>
    </div>
    <div class="h">Avisos y gracia</div>
    <div class="cd kvs">
      <div class="tg"><label for="bs-rem" style="margin:0;color:var(--ink);font-size:14px;font-weight:600">Avisos de vencimiento<small>En la app y por correo, 7, 3 y 1 día antes, y el día que vence</small></label><label class="sw"><input type="checkbox" id="bs-rem" ${st.reminders ? "checked" : ""}><span></span></label></div>
      <div class="tg"><span id="l-grace">Días de gracia<small>Pueden vender después de vencer</small></span>
        <span class="step"><button type="button" id="g-dec" aria-label="Menos días">−</button><input type="number" id="bs-grace" min="0" max="60" value="${st.graceDays}" aria-labelledby="l-grace"><button type="button" id="g-inc" aria-label="Más días">+</button></span></div>
      <div class="kv"><span>En período de gracia ahora</span><b>${plural(b.inGrace, "negocio", "negocios")}</b></div>
    </div>
    <button class="btn wide" type="button" id="bs-save" style="margin-top:4px">Guardar ajustes</button>
  </div><div>
    <div class="h">Comprobantes por revisar</div>
    <div class="cd kvs"><button class="kv" type="button" data-go="cobros"><span>Transferencias esperando</span><b>${b.pending.length} ›</b></button></div>
    <div class="h">Pagos en línea sin confirmar <span>· últimos 7 días</span></div>
    <div class="cd ls">${online.length ? online.map((p) => `<button class="it" type="button" data-online="${p.id}"><span class="av cb" aria-hidden="true">💳</span>
      <span class="t"><b>${esc(p.businessName)} · ${rd(p.amount)}</b><small>${esc([METHOD[p.method] || p.method, payPlan(p), monthsTxt(p.months), ago(p.at)].join(" · "))}</small>${p.note ? `<small>${esc(p.note)}</small>` : ""}</span>
      <span class="r">${ONLINE_CHIP[p.state] || ""}</span></button>`).join("") : `<p class="empty">No hay pagos en línea sin confirmar.</p>`}</div>
    <p class="note">Cada 15 minutos se le pregunta a CardNET y a PayPal por los que no terminaron: si se cobraron, el plan se extiende solo. Azul no permite consultar: revísalo en su portal y apruébalo aquí.</p>
  </div></div>`;
  const tz = renderRateCard(b);
  const g = (d) => { $("bs-grace").value = Math.min(60, Math.max(0, (+$("bs-grace").value || 0) + d)); };
  $("g-dec").addEventListener("click", () => g(-1)); $("g-inc").addEventListener("click", () => g(1));
  document.querySelectorAll("[data-online]").forEach((x) => x.addEventListener("click", () => showPay(online.find((p) => p.id === +x.dataset.online), "online")));
  const save = async () => {
    try {
      S.bill = await post("/cobros/ajustes", { accounts: $("bs-accounts").value, graceDays: +$("bs-grace").value || 0, reminders: $("bs-rem").checked,
        card: $("bs-card").checked, cardProvider: $("bs-prov").value, paypalOn: $("bs-pp").checked, practice: $("bs-prac").checked, ...tz.values() });
      toast("Ajustes de cobro guardados"); renderBillingSettings();
    } catch (err) { toast(err.message); }
  };
  $("bs-save").addEventListener("click", save); $("bs-save-top").addEventListener("click", save);
}

/** "61.26" */
const r2 = (c) => ((c || 0) / 100).toFixed(2);
const RATE_SRC = { bc: ["Banco Central · venta", "Banco Central"], mercado: ["Otra fuente de mercado", "Mercado"] };
/** "hoy 7:00 a. m.", "ayer 7:00 a. m." o "26 dic 7:00 a. m.". */
const whenTxt = (ms) => { const d = (sod(Date.now()) - sod(ms)) / 86400000; return `${d === 0 ? "hoy" : d === 1 ? "ayer" : dS(ms)} ${hm(ms)}`; };

/**
 * Tasa del dólar en Ajustes de cobro (maqueta aprobada, frames A y B): "Actualizarla sola cada día", "De dónde", "Margen",
 * la tasa de hoy con los últimos 5 días y los avisos (saltó 5 % o más, no se pudo leer). Apagada, la tasa a mano como antes
 * con "Banco Central hoy: X · Usar esa". Se guarda con el botón Guardar de la pantalla; "Usar" y "Seguir" van enseguida.
 */
function renderRateCard(b) {
  const st = b.settings;
  const t = b.tasa || { auto: false, source: "bc", margin: 3, rate: st.rate, base: 0, appliedAt: 0, pending: 0, today: 0, todayAt: 0, days: [] };
  const f = { auto: t.auto, src: t.source, margin: t.margin, rate: st.rate ? r2(st.rate) : "" };
  const lbl = 'style="margin:0;color:var(--ink);font-size:14px;font-weight:600"';
  const short = (src) => RATE_SRC[src]?.[1] || "Banco Central";
  const lastTxt = () => t.appliedAt && sod(Date.now()) - sod(t.appliedAt) === 86400000 ? "la de ayer" : "la última";
  // La lectura con que se calcula lo que se ve: la aplicada (encendida) o la más nueva (al encenderla sin guardar).
  const base = () => f.src !== t.source ? 0 : t.auto && t.base ? t.base : t.today;
  const fin = (r) => Math.round(r * (100 + f.margin) / 100);
  const draw = () => {
    const box = $("bs-tasa");
    const sw = `<div class="tg"><label for="bs-tauto" ${lbl}>Actualizarla sola cada día<small>A las 7:00 a. m. Apagado: la escribes tú</small></label><label class="sw"><input type="checkbox" id="bs-tauto" ${f.auto ? "checked" : ""}><span></span></label></div>`;
    if (!f.auto) {
      box.innerHTML = sw + `<div class="tg"><label for="bs-rate" ${lbl}>Tasa del dólar<small>RD$ por US$ 1</small></label>
        <input type="number" id="bs-rate" min="0" step="0.01" inputmode="decimal" value="${f.rate}" placeholder="59.35" style="width:120px;margin:0;text-align:right"></div>
        <p class="note" style="margin-bottom:8px"><span id="bs-rate-ex"></span>${t.today ? `<br>${short(t.source)} ${sod(t.todayAt) === sod(Date.now()) ? "hoy" : "el " + dS(t.todayAt)}: ${r2(t.today)} · <button class="lk" type="button" id="tz-take">Usar esa</button>` : ""}</p>`;
      const ex = () => { const r = Math.round((+$("bs-rate").value || 0) * 100); $("bs-rate-ex").textContent = r ? `El cliente ve los dos montos, por ejemplo RD$ 1,890 = ${usd(Math.round(189000 * 100 / r))}.` : "Sin tasa, PayPal no se ofrece."; };
      ex();
      $("bs-rate").addEventListener("input", (e) => { f.rate = e.target.value; ex(); });
      $("tz-take")?.addEventListener("click", () => { f.rate = r2(t.today); $("bs-rate").value = f.rate; ex(); });
    } else {
      let warn = "";
      if (t.auto && t.pending && f.src === t.source) {
        const up = t.pendingPct >= 0, since = t.appliedAt && sod(Date.now()) - sod(t.appliedAt) <= 86400000 ? " de ayer a hoy" : t.appliedAt ? " desde el " + dS(t.appliedAt) : "";
        warn = `<div class="tasa-aviso ojo"><b>La tasa ${up ? "subió" : "bajó"} ${Math.abs(t.pendingPct).toFixed(1)} %${since}</b>
          <span>${short(t.source)}: ${r2(t.base)} → ${r2(t.pending)}. No se puso sola: el cliente sigue viendo RD$ ${r2(t.rate)}.</span>
          <div class="tasa-bts"><button class="btn sm" type="button" id="tz-use">Usar ${r2(t.pendingRate)} (${r2(t.pending)} + ${t.margin} %)</button><button class="btn2 sm" type="button" id="tz-keep">Seguir con ${r2(t.rate)}</button></div></div>`;
      } else if (t.auto && t.failed) {
        warn = `<div class="tasa-aviso mal"><b>Hoy no se pudo leer la tasa</b>
          <span>Se sigue usando ${lastTxt()}, RD$ ${r2(t.rate)}. ${t.retry ? "Se vuelve a intentar cada hora." : "Se vuelve a intentar mañana a las 7:00 a. m."}</span>
          <div class="tasa-bts"><button class="btn2 sm" type="button" id="tz-manual">Escribirla a mano</button></div></div>`;
      }
      const r = base(), now = r ? fin(r) : 0;
      const applied = t.auto && f.src === t.source && t.appliedAt && f.margin === t.margin ? "actualizada " + whenTxt(t.appliedAt) : "se pone al guardar";
      const sees = now ? `el cliente ve RD$ 1,890 = ${usd(Math.round(189000 * 100 / now))}` : "";
      box.innerHTML = sw + warn + `
        <div class="tg"><label for="bs-tsrc" ${lbl}>De dónde</label>
          <select id="bs-tsrc" style="width:auto;margin:0;min-width:130px">${Object.entries(RATE_SRC).map(([v, [n]]) => `<option value="${v}" ${f.src === v ? "selected" : ""}>${n}</option>`).join("")}</select></div>
        <div class="tg"><span id="l-tmar">Margen<small>Para la comisión de PayPal y el retiro</small></span>
          <span class="step"><button type="button" id="tm-dec" aria-label="Menos margen">−</button><input type="number" id="bs-tmar" min="0" max="10" value="${f.margin}" aria-labelledby="l-tmar" style="width:38px;padding:8px 2px;text-align:right"><b class="pct" aria-hidden="true">%</b><button type="button" id="tm-inc" aria-label="Más margen">+</button></span></div>
        <div class="tasa-hoy">
          <div class="mu small">Tasa de hoy</div>
          ${now ? `<div class="tasa-big">RD$ ${r2(now)} <span>por US$ 1</span></div>
          <div class="mu small">${short(f.src)} ${r2(r)} + ${f.margin} % · ${applied}${isDesk() ? " · " + sees : ""}</div>
          ${isDesk() ? "" : `<div class="mu small" style="margin-top:6px">${sees.replace(/^el/, "El")}</div>`}`
          : `<div class="mu small" style="margin-top:4px">Todavía no se ha leído de ${RATE_SRC[f.src][0]}: se lee al guardar y cada mañana a las 7:00 a. m.</div>`}
          ${f.src === t.source && t.days.length ? `<div class="tasa-dias">${t.days.map((d) => `<span>${esc(d.label)}<b>${r2(d.rate)}</b></span>`).join("")}</div>` : ""}
        </div>`;
      $("bs-tsrc").addEventListener("change", (e) => { f.src = e.target.value; draw(); });
      const m = (d) => { f.margin = Math.min(10, Math.max(0, (+$("bs-tmar").value || 0) + d)); draw(); };
      $("tm-dec").addEventListener("click", () => m(-1)); $("tm-inc").addEventListener("click", () => m(1));
      $("bs-tmar").addEventListener("change", () => m(0));
      const decide = async (use) => {
        try { S.bill = await post("/cobros/tasa", { use }); toast(use ? "Listo: se puso la tasa nueva" : "Se sigue con la tasa de antes"); renderBillingSettings(); } catch (err) { toast(err.message); }
      };
      $("tz-use")?.addEventListener("click", () => decide(true));
      $("tz-keep")?.addEventListener("click", () => decide(false));
      $("tz-manual")?.addEventListener("click", () => { f.auto = false; draw(); $("bs-rate").focus(); });
    }
    $("bs-tauto").addEventListener("change", (e) => { f.auto = e.target.checked; draw(); });
  };
  draw();
  return { values: () => ({ rateAuto: f.auto, rateSource: f.src, rateMargin: f.margin, rate: f.auto ? st.rate : Math.round((+f.rate || 0) * 100) }) };
}

// ---------- Vigilancia ----------
const ALERT_KINDS = { caida: "El servidor no responde", disco: "El disco pasa del 85 %", copias: "Falla una copia de la noche", memoria: "La memoria pasa del 90 %", ecf: "Hay e-CF rechazados o atascados", errores: "La app da errores seguidos", colas: "Se atrasan los correos o avisos por salir", servicios: "Un banco, el correo, WhatsApp o la DGII no contesta" };
const ALERT_ICON = { caida: ["⚠️", "cr"], disco: ["💽", "cw"], memoria: ["🧠", "cw"], copias: ["💾", "cr"], ecf: ["🧾", "cr"], errores: ["🐞", "cr"], colas: ["📨", "cw"], servicios: ["🔌", "cr"], prueba: ["✉️", "cg"] };
function span(from, to) {
  const m = Math.max(1, Math.round((to - from) / 60000));
  const len = m < 60 ? `${m} min` : m < 1440 ? `${Math.round(m / 6) / 10} h`.replace(".0 h", " h") : plural(Math.round(m / 1440), "día", "días");
  return sod(from) === sod(to) ? `${dS(from)} · ${hm(from).replace(/ [ap]\. m\./, "")} → ${hm(to)} (${len})` : `${dT(from)} → ${dT(to)} (${len})`;
}
async function renderVigilance(fresh, editing) {
  setTop({ back: "inicio", title: "Vigilancia", sub: S.vig?.health.checkedAt ? "Revisado " + ago(S.vig.health.checkedAt) : "",
    actions: `<button class="ic" type="button" id="vig-check" aria-label="Revisar ahora">↻</button>` });
  if (!fresh && !S.vig) loading();
  try { S.vig = fresh || await api("/vigilancia"); renderNav(); } catch (err) { return failed(err); }
  if (S.path !== "vigilancia") return;
  const v = S.vig, h = v.health, probs = h.problems;
  $("top").querySelector("small")?.replaceChildren(document.createTextNode(h.checkedAt ? "Revisado " + ago(h.checkedAt) : "Revisado al arrancar"));
  const pct = (a, b) => b ? Math.round(a * 100 / b) : 0;
  const disk = pct(h.diskUsed, h.diskTotal), mem = pct(h.memUsed, h.memMax);
  const kinds = Object.keys(ALERT_KINDS), on = kinds.filter((k) => v.kinds[k]).length;
  const bk = !h.backupsOn ? ["Apagadas", "rd"] : !h.backupLastRun ? ["Sin copias", "w"] : h.backupOk ? ["Sanas · " + hm(h.backupLastRun), "g"] : ["Con fallas · " + hm(h.backupLastRun), "rd"];
  $("view").innerHTML = `<div class="grid2"><div>
    <div class="cd hero ${probs.length ? "warn" : ""}"><div class="l">● ${probs.length ? plural(probs.length, "cosa", "cosas") + " por revisar: " + esc(probs.map((p) => PROBLEM[p] || p).join(", ")) : "Todo funciona bien"}</div>
      <div class="v" style="font-size:24px">Versión ${esc(h.version)}</div><div class="s">${h.startedAt ? "Encendido " + ago(h.startedAt) : ""}</div></div>
    <div class="cd kvs">
      <div class="kv"><span>💽 Disco</span><b class="${probs.includes("disco") ? "rd" : disk >= 70 ? "w" : ""}">${disk} % · ${gb(h.diskUsed)} de ${gb(h.diskTotal)} GB</b></div>
      <div class="kv"><span>🧠 Memoria</span><b class="${probs.includes("memoria") ? "rd" : mem >= 80 ? "w" : ""}">${mem} % · ${plural(h.openBusinesses, "negocio abierto", "negocios abiertos")}</b></div>
      <div class="kv"><span>💾 Copias de la noche</span><b class="${bk[1]}">${esc(bk[0])}</b></div>
      <div class="kv"><span>🧾 Facturación electrónica</span><b class="${h.ecfRejected || h.ecfStuck ? "rd" : "g"}">${h.ecfRejected} por revisar${h.ecfStuck ? ` · ${h.ecfStuck} atascados` : ""}</b></div>
      ${(() => { const m = (h.queues || []).find((q) => q.name === "correo"); if (!m) return ""; const n = m.waiting + m.saved;
        return `<div class="kv"><span>📨 Correos por salir</span><b class="${probs.includes("colas") ? "rd" : n ? "w" : "g"}">${n ? `${n} en la fila${m.saved ? ` · ${m.saved} guardados` : ""}${m.oldestMs >= 60000 ? ` · el más viejo de hace ${Math.round(m.oldestMs / 60000)} min` : ""}` : "Ninguno"}</b></div>`; })()}
      ${(() => { const down = (h.services || []).filter((x) => x.state !== "cerrado");
        return `<div class="kv"><span>🔌 Bancos y servicios</span><b class="${down.length ? "rd" : probs.includes("servicios") ? "w" : "g"}">${down.length ? esc(down.map((x) => x.label + (x.state === "abierto" ? " (cortado)" : " (probando)")).join(", ")) : probs.includes("servicios") ? "Contestan (hubo un corte hace poco)" : "Contestan"}</b></div>`; })()}
    </div>
    <div class="h">Avisos recientes</div>
    <div class="cd ls">${v.alerts.length ? v.alerts.slice(0, 12).map((a) => {
      const ic = ALERT_ICON[a.kind] || ["!", "cr"];
      const [i, c] = a.kind === "prueba" ? ALERT_ICON.prueba : a.resolvedAt && a.kind !== "caida" ? [ic[0], "cg"] : ic;
      return `<div class="tl">
      <span class="e ${c}" aria-hidden="true">${i}</span><span class="x"><b>${esc(a.title)}</b>
      <small>${esc(a.kind === "prueba" ? dT(a.at) + " · " + a.detail : a.resolvedAt ? span(a.at, a.resolvedAt) : dT(a.at) + " · sigue pendiente")}${!a.sent && a.kind !== "prueba" ? " · no se envió correo" : ""}</small></span>
      ${a.kind === "prueba" ? "" : a.resolvedAt ? '<span class="chip cg">Resuelto</span>' : '<span class="chip cr">Activo</span>'}</div>`; }).join("") : `<p class="empty">Todavía no hay avisos.</p>`}</div>
  </div><div>
    <div class="h">Alertas por correo</div>
    <div class="cd kvs">
      <button class="kv" type="button" data-edit><span>Se envían a</span><b>${esc(v.email || "nadie todavía")} ›</b></button>
      <button class="kv" type="button" data-edit><span>Avisar cuando</span><b>${on} de ${kinds.length} ›</b></button>
      <div class="kv"><span>Correos</span>${v.mailConfigured ? `<b class="g">Funcionan · <button class="linkbtn" type="button" id="vig-test" ${v.email ? "" : "disabled"}>Probar</button></b>` : `<b class="rd">No salen: ejecuta vitrina-correo</b>`}</div>
    </div>
    <div class="cd ${editing ? "" : "hidden"}" id="vig-edit">
      <label for="vig-email" style="margin-top:0">Correo para las alertas</label>
      <div class="fx" style="gap:8px"><input id="vig-email" type="email" value="${esc(v.email)}" placeholder="tucorreo@ejemplo.com" style="margin:0"><button class="btn" type="button" id="vig-save">Guardar</button></div>
      <div class="h" style="margin-top:14px">Avisar cuando</div>
      ${kinds.map((k) => `<label class="check"><input type="checkbox" data-kind="${k}" ${v.kinds[k] ? "checked" : ""}> ${esc(ALERT_KINDS[k])}</label>`).join("")}
      <div class="tip">Si se apaga el Droplet completo, nadie dentro puede avisar. Para eso, crea un vigilante externo gratis (por ejemplo UptimeRobot) que abra <b>${esc(location.origin)}/salud</b> cada 5 minutos.</div>
    </div>
    <p class="note">Te escribimos cuando algo necesita atención, y otra vez cuando se arregla.</p>
  </div></div>`;
  $("vig-check").addEventListener("click", async (e) => { e.currentTarget.disabled = true; try { renderVigilance(await post("/vigilancia/revisar"), !$("vig-edit").classList.contains("hidden")); loadSide(); toast("Revisado"); } catch (err) { toast(err.message); } });
  document.querySelectorAll("[data-edit]").forEach((x) => x.addEventListener("click", () => { $("vig-edit").classList.toggle("hidden"); if (!$("vig-edit").classList.contains("hidden")) $("vig-email").focus(); }));
  $("vig-save").addEventListener("click", async () => { try { renderVigilance(await post("/vigilancia/correo", { email: $("vig-email").value }), true); toast("Correo de las alertas guardado"); } catch (err) { toast(err.message); } });
  $("vig-test")?.addEventListener("click", async (e) => { e.currentTarget.disabled = true; try { renderVigilance(await post("/vigilancia/prueba")); toast("Prueba enviada: revisa tu correo"); } catch (err) { toast(err.message); } });
  document.querySelectorAll("[data-kind]").forEach((c) => c.addEventListener("change", async () => {
    try { S.vig = await post("/vigilancia/avisos", { kind: c.dataset.kind, on: c.checked }); toast(c.checked ? "Se avisará" : "Ya no se avisará"); renderVigilance(S.vig, true); } catch (err) { toast(err.message); c.checked = !c.checked; }
  }));
}

// ---------- Copias ----------
async function renderBackups() {
  setTop({ back: "inicio", title: "Copias", sub: "Cada noche a las 3:00 a. m." });
  if (!S.backups) loading();
  try { S.backups = await api("/copias"); } catch (err) { return failed(err); }
  if (S.path !== "copias") return;
  const b = S.backups, entries = Object.entries(b.businesses || {}).sort((x, y) => bizName(x[0]).localeCompare(bizName(y[0])));
  const probs = backupProblems(), okN = entries.filter(([, e]) => e.ok).length;
  const st = (e) => !e ? '<span class="chip cm">—</span>' : !e.ok ? '<span class="chip cr">Falló</span>' : b.cloudConfigured && !e.cloud ? '<span class="chip cw">Solo aquí</span>' : `<span class="chip cg">Sana${b.cloudConfigured ? " · Spaces" : ""}</span>`;
  $("view").innerHTML = `<div class="grid2"><div>
    <div class="cd hero ${probs.length ? "warn" : ""}"><div class="l">● ${probs.length ? plural(probs.length, "cosa", "cosas") + " por revisar" : "Todo en orden"}</div>
      <div class="v" style="font-size:24px">${b.lastRun ? "Última: " + esc(dT(b.lastRun)) : "Todavía sin copias"}</div>
      <div class="s">${okN} de ${plural(entries.length, "negocio", "negocios")} copiados${b.cloudConfigured ? " · cifradas y fuera del servidor (Spaces)" : ""}</div></div>
    ${probs.length ? `<div class="cd">${probs.map((p) => `<div class="tl"><span class="e cw" aria-hidden="true">⚠️</span><span class="x"><b>${esc(p)}</b></span></div>`).join("")}</div>` : ""}
    <div class="acts mb"><button class="btn" type="button" id="bk-now" ${b.running ? "disabled" : ""}>${b.running ? "Haciendo las copias…" : "Copiar ahora"}</button>
      <button class="btn2" type="button" id="bk-test" ${b.cloudConfigured ? "" : "disabled"}>Probar Spaces</button></div>
    <div class="cd kvs">
      <div class="kv"><span>Fuera del servidor (Spaces)</span><b class="${b.cloudConfigured ? "g" : "rd"}">${b.cloudConfigured ? "Activas" : "No"}</b></div>
      <div class="kv"><span>Última copia</span><b>${b.lastRun ? esc(dT(b.lastRun)) + (b.lastRunMs ? ` · ${Math.max(1, Math.round(b.lastRunMs / 1000))} s` : "") : "Nunca"}</b></div>
      <div class="kv"><span>Base central</span><b>${esc(fday(b.central?.day))} · ${size(b.central?.size)}</b></div>
      <div class="kv"><span>Estado de la base central</span>${st(b.central)}</div>
      <div class="kv"><span>Prueba semanal de restaurar</span><b class="${b.restoreTest && !b.restoreTest.ok ? "rd" : ""}">${!b.restoreTest ? "todavía no" : (b.restoreTest.ok ? "bien" : "falló") + " · " + esc(dS(b.restoreTest.at))}</b></div>
    </div>
    <p class="note">Cada noche se copia cada negocio y la base central (cuentas, planes y equipos). Cada copia se revisa entera. Se guardan 7 días en el servidor${b.cloudConfigured ? " y, fuera de él, 7 diarias, 4 semanales y 6 mensuales" : ""}. Para restaurar, abre el negocio.</p>
  </div><div>
    <div class="h">Negocios · ${entries.length}</div>
    <div class="cd ls">${entries.length ? entries.map(([id, e]) => { const bz = businesses.find((x) => x.id === +id) || { name: bizName(id), state: "" }; return `<a class="it" href="#/negocio/${esc(id)}">${av(bz)}
      <span class="t"><b>${esc(bz.name)}</b><small>${esc(fday(e.day))} · ${size(e.size)}${e.error ? " · " + esc(e.error) : ""}</small></span><span class="r">${st(e)}</span></a>`; }).join("") : `<p class="empty">Todavía no hay copias.</p>`}</div>
  </div></div>`;
  $("bk-now").addEventListener("click", async () => { try { toast((await post("/copias/ahora")).message); setTimeout(() => { if (S.path === "copias") renderBackups(); }, 4000); } catch (err) { toast(err.message); } });
  $("bk-test").addEventListener("click", async () => { try { toast("Probando Spaces…"); toast((await post("/copias/probar")).message); } catch (err) { toast(err.message); } });
}

// ---------- Errores de la app ----------
async function renderErrors() {
  setTop({ back: "inicio", title: "Errores de la app", sub: "Cuando la app se cierra por un error en un equipo" });
  loading();
  let open, solved;
  try { [open, solved] = await Promise.all([api("/errores"), api("/errores?resueltos=1")]); } catch (err) { return failed(err); }
  if (S.path !== "errores") return;
  S.errors = open; renderNav();
  const list = errFilter ? solved : open;
  $("view").innerHTML = `
    <div class="fl" role="group" aria-label="Filtrar"><button type="button" class="${errFilter ? "" : "on"}" data-ef="0" aria-pressed="${!errFilter}">Sin resolver · ${open.length}</button><button type="button" class="${errFilter ? "on" : ""}" data-ef="1" aria-pressed="${errFilter}">Resueltos · ${solved.length}</button></div>
    <div class="cd ls">${list.length ? list.map((e) => `<a class="it" href="#/error/${encodeURIComponent(e.fingerprint)}"><span class="av ${e.count >= 3 ? "cr" : "cm"}" aria-hidden="true">${e.count}</span>
      <span class="t"><b>${esc(e.type)}</b><small class="code">${esc([e.where, e.screen].filter(Boolean).join(" · ") || "—")}</small>
      <small>${esc([e.businesses.join(", "), [e.platforms.join(", "), e.versions.join(", ")].filter(Boolean).join(" "), plural(e.devices, "equipo", "equipos")].filter(Boolean).join(" · "))}</small></span>
      <span class="r"><small>${esc(dS(e.last))}</small></span></a>`).join("") : `<p class="empty">${errFilter ? "No hay errores resueltos." : "Ningún error sin resolver. 🎉"}</p>`}</div>
    <p class="note">Al abrir la app otra vez, el equipo reporta el error con el que se cerró. Los iguales se juntan.</p>`;
  document.querySelectorAll("[data-ef]").forEach((b) => b.addEventListener("click", () => { errFilter = b.dataset.ef === "1"; renderErrors(); }));
}
async function renderError(fp) {
  setTop({ back: "errores", backDesk: true, title: "Error", sub: "" });
  loading();
  let e;
  try { e = await api(`/errores/${encodeURIComponent(fp)}`); } catch (err) { return failed(err); }
  setTop({ back: "errores", backDesk: true, title: e.type.split(":")[0], sub: e.screen ? "En " + e.screen : e.where || "" });
  $("view").innerHTML = `<div class="narrow" style="max-width:900px">
    <div class="cd kvs">
      <div class="kv wrap"><span>Error</span><b>${esc(e.type)}</b></div>
      <div class="kv"><span>Veces</span><b>${e.count}</b></div>
      <div class="kv"><span>Primera vez</span><b>${esc(dT(e.first))}</b></div>
      <div class="kv wrap"><span>Negocios</span><b>${esc(e.businesses.join(", ") || "—")}</b></div>
      <div class="kv wrap"><span>Equipos</span><b>${esc([e.platforms.join(", "), e.versions.join(", "), e.models.join(", ")].filter(Boolean).join(" · ") || "—")}</b></div>
      <div class="kv"><span>Estado</span>${e.resolved ? '<span class="chip cg">Resuelto</span>' : '<span class="chip cr">Sin resolver</span>'}</div>
    </div>
    ${e.resolved ? "" : `<button class="btn wide" type="button" id="err-solve">Marcar resuelto</button>`}
    <div class="h">Detalle técnico</div><div class="stack">${esc(e.stack)}</div></div>`;
  $("err-solve")?.addEventListener("click", async () => {
    try { await post(`/errores/${encodeURIComponent(fp)}/resolver`); toast("Marcado como resuelto: si vuelve a pasar, aparece otra vez"); loadSide(); go("errores"); } catch (err) { toast(err.message); }
  });
}

// ---------- Versiones ----------
const dayWords = (ms) => new Date(ms).toLocaleDateString("es-DO", { weekday: "long", day: "numeric", month: "long", timeZone: "America/Santo_Domingo" });
async function renderVersions() {
  setTop({ back: "inicio", title: "Versiones", sub: "Qué versión tiene cada equipo" });
  loading();
  let req, view;
  try { [req, view] = await Promise.all([api("/version-minima"), api("/versiones")]); } catch (err) { return failed(err); }
  if (S.path !== "versiones") return;
  if (req.latest) setTop({ back: "inicio", title: "Versiones", sub: "Última publicada: " + req.latest });
  const left = req.deadline ? dd(req.deadline) : null;
  const status = !req.minVersion ? `<p class="note" style="margin-top:0">No se pide ninguna versión: todos los equipos cobran.</p>`
    : left > 0 ? `<p class="note" style="margin-top:0">Desde el <b>${esc(dayWords(req.deadline))}</b> las versiones menores que <b>${esc(req.minVersion)}</b> no cobran. Faltan ${plural(left, "día", "días")}: la app ya les avisa.</p>`
    : `<p class="note rd" style="margin-top:0"><b>Ya está activo:</b> las versiones menores que ${esc(req.minVersion)} no cobran ni guardan (pueden ver todo).</p>`;
  const behind = view.groups.filter((g) => g.version && !g.upToDate);
  const tag = (g) => !g.version ? '<span class="chip cm">Sin dato</span>' : g.upToDate ? '<span class="chip cg">Al día</span>' : '<span class="chip cw">Debe actualizar</span>';
  const wa = (n) => waNumber(n) ? "https://wa.me/" + waNumber(n) : "";
  $("view").innerHTML = `<div class="grid2"><div>
    <div class="h">Versión mínima obligatoria</div>
    <div class="cd">${status}
      <div class="row2" style="margin-top:6px"><div><label for="v-min">Versión mínima</label><input id="v-min" placeholder="${esc(req.latest || "1.80.0")}" value="${esc(req.minVersion || "")}" inputmode="decimal" autocomplete="off"></div>
        <div><label for="v-day">Desde (se deja de cobrar)</label><input id="v-day" type="date" value="${esc(req.deadlineDay || "")}"></div></div>
      <label for="v-msg">Mensaje para los negocios (opcional)</label><input id="v-msg" maxlength="300" placeholder="Ej.: Arreglo del ITBIS en las notas de crédito." value="${esc(req.message || "")}">
      <div class="${req.minVersion ? "acts" : ""}" style="margin-top:12px">${req.minVersion ? `<button class="btn2" type="button" id="v-clear">Quitar requisito</button>` : ""}<button class="btn ${req.minVersion ? "" : "wide"}" type="button" id="v-save">Guardar</button></div>
      <p class="note">${req.latest ? `Última publicada: <b>${esc(req.latest)}</b>. No se puede pedir una versión que todavía no está publicada.` : "⚠ No se pudo saber cuál es la última versión publicada. Revisa que la que pidas ya esté publicada."}</p>
      <p class="note">Antes de la fecha la app avisa una vez al día. Desde la fecha, la versión vieja puede ver todo pero no cobrar; las ventas hechas sin internet entran igual.</p>
      <p class="note">También aplica a los negocios sin nube que tengan internet.</p>
    </div>
  </div><div>
    <div class="h">Equipos por versión</div>
    <div class="cd ls">${view.groups.length ? view.groups.map((g) => `<button class="it" type="button" data-ver="${esc(g.version)}" aria-expanded="${verSel === g.version}">
      <span class="av cm" aria-hidden="true">📲</span><span class="t"><b>${esc(g.version || "Sin dato")}</b><small>${plural(g.devices, "equipo", "equipos")} · ${plural(g.businesses, "negocio", "negocios")}</small></span><span class="r">${tag(g)}</span></button>
      ${verSel === g.version ? g.list.map((b) => `<div class="it" style="padding-left:20px"><span class="t"><a href="#/negocio/${b.id}" style="color:inherit;text-decoration:none"><b>${esc(b.name)}</b></a>
        <small>${plural(b.devices, "equipo", "equipos")} · último uso ${esc(dT(b.lastUse))}</small></span>
        ${wa(b.whatsapp) ? `<a class="btn2 sm" href="${wa(b.whatsapp)}" target="_blank" rel="noopener">WhatsApp</a>` : `<span class="mu small">Sin WhatsApp</span>`}</div>`).join("") : ""}`).join("")
      : `<p class="empty">Todavía no hay equipos que hayan dicho su versión. Aparecen al abrir la app.</p>`}</div>
    <p class="note">Toca una versión para ver qué negocios la tienen y llamarlos. Equipos usados en los últimos ${view.days} días${behind.length ? ` · ${behind.reduce((s, g) => s + g.devices, 0)} deben actualizar` : ""}.</p>
  </div></div>`;
  const save = async (body, ok) => { try { const r = await post("/version-minima", body); toast(r.warning || ok); renderVersions(); } catch (err) { toast(err.message); } };
  $("v-save").addEventListener("click", () => {
    const minVersion = $("v-min").value.trim(), deadline = $("v-day").value;
    if (!/^\d{1,4}\.\d{1,4}\.\d{1,4}$/.test(minVersion)) { toast("Escribe la versión con tres números, por ejemplo 1.80.0"); $("v-min").focus(); return; }
    if (!deadline) { toast("Elige desde qué día se deja de cobrar"); $("v-day").focus(); return; }
    save({ minVersion, deadline, message: $("v-msg").value.trim() }, "Guardado: la app avisa a los equipos con una versión menor");
  });
  $("v-clear")?.addEventListener("click", async () => { if (await ask("¿Quitar el requisito?", "Todos los equipos vuelven a cobrar, tengan la versión que tengan.", "Quitar")) save({ minVersion: null }, "Requisito quitado: todos cobran"); });
  document.querySelectorAll("[data-ver]").forEach((x) => x.addEventListener("click", () => { verSel = verSel === x.dataset.ver ? null : x.dataset.ver; renderVersions(); }));
}

// ---------- Temporadas ----------
// Diseños para fechas especiales (Navidad, Semana Santa, Día de las Madres…). Cada una tiene su desde y su hasta, y se
// quita sola al terminar el día de fin (hora de RD). La vista previa es el carrito de la caja (opción B aprobada):
// el ticket con el corte de serrucho, el talón del total con el degradado y el botón Cobrar del color de la temporada.
let seasonEdit = null;
const SEASON_WHERE = { pos: "🛒 Caja de Vitrina POS: el carrito", pedidos: "🛍️ Vitrina Pedidos" };
const rdDay = (iso) => { if (!iso) return "—"; const [y, m, d] = iso.split("-").map(Number); return `${d} ${MON[m - 1]} ${y}`; };
const rdDayShort = (iso) => { if (!iso) return "—"; const [, m, d] = iso.split("-").map(Number); return `${d} ${MON[m - 1]}`; };
const rdRange = (a, b) => { const [ya, ma] = a.split("-").map(Number), [yb, mb] = b.split("-").map(Number);
  return ya === yb && ma === mb ? `${+a.slice(8)} → ${rdDay(b)}` : ya === yb ? `${rdDayShort(a)} → ${rdDay(b)}` : `${rdDay(a)} → ${rdDay(b)}`; };
const addDaysIso = (iso, n) => { const d = new Date(iso + "T12:00:00Z"); d.setUTCDate(d.getUTCDate() + n); return d.toISOString().slice(0, 10); };

// Colores de "Crear la mía": los mismos que pone el servidor (Seasons.resolve), para ver la vista previa al momento.
const hexRgb = (h) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16));
const rgbHex = (r) => "#" + r.map((v) => Math.max(0, Math.min(255, Math.trunc(v))).toString(16).padStart(2, "0")).join("").toUpperCase();
const mixHex = (a, b, t) => { const x = hexRgb(a), y = hexRgb(b); return rgbHex(x.map((v, i) => v + (y[i] - v) * t)); };
const lum = (h) => { const c = hexRgb(h).map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]; };
const readable = (h) => { let c = h; for (let i = 0; i < 20 && 1.05 / (lum(c) + 0.05) < 3; i++) c = mixHex(c, "#000000", 0.08); return c; };
const okHex = (h) => /^#[0-9A-Fa-f]{6}$/.test(h || "");
function customInfo(e) {
  const c1 = readable(okHex(e.color1) ? e.color1.toUpperCase() : "#0E7C6B");
  const c2 = readable(okHex(e.color2) ? e.color2.toUpperCase() : mixHex(c1, "#FFFFFF", 0.25));
  const b1 = mixHex(c1, "#000000", 0.18);
  const img = e.image || (e.hasImage && !e.removeImage ? e.imageUrl : "");
  return { template: "mia", name: e.name || "Temporada especial", icon: e.emoji || "⭐", bg1: c1, bg2: c2, border: mixHex(c2, "#FFFFFF", 0.55), btn1: b1, btn2: c1,
    frame: c1, talon1: c1, talon2: c2, button1: b1, button2: c1, buttonInk: lum(c1) > 0.36 ? "#1F1A10" : "#FFFFFF",
    particle: "sparks", particleColor: "#FFFFFF", corner: img ? "image" : "emoji", emoji: e.emoji || "", image: img, message: e.message || "", bow: false };
}

// ---------- Dibujos (suaves, no tapan nada) ----------
function seasonParticles(kind, color, n) {
  if (!kind) return "";
  const ch = kind === "snow" ? "✻" : kind === "hearts" ? "♥" : "✦";
  let out = "";
  for (let i = 0; i < n; i++) {
    const r = (k) => { const v = Math.sin(i * 12.9898 + k * 78.233 + n) * 43758.5453; return v - Math.floor(v); };
    out += `<text x="${(r(1) * 100).toFixed(1)}%" y="${(8 + r(2) * 88).toFixed(1)}%" font-size="${(7 + r(3) * 6).toFixed(0)}" fill="${color}" opacity="${kind === "sparks" ? 0.35 : 0.22}">${ch}</text>`;
  }
  return `<svg class="tp-pt" aria-hidden="true">${out}</svg>`;
}
const SEASON_BRANCH = (w) => `<svg class="tp-br" width="${w}" height="${Math.round(w * 0.62)}" viewBox="0 0 150 93" aria-hidden="true">
  <path d="M150 6 C110 10 80 4 40 16" stroke="#2E6B3A" stroke-width="4" fill="none"/>
  ${[...Array(11)].map((_, i) => { const x = 148 - i * 10.5, y = 6 + i * 0.9; return `<path d="M${x} ${y} l-7 -6 M${x} ${y} l-6 7 M${x} ${y} l-9 1" stroke="#3E8A4B" stroke-width="2.2" stroke-linecap="round"/>`; }).join("")}
  <line x1="118" y1="8" x2="118" y2="40" stroke="#E9C46A" stroke-width="1"/><circle cx="118" cy="46" r="7" fill="#C1272D"/><circle cx="116" cy="44" r="2" fill="#fff" opacity=".6"/>
  <line x1="88" y1="9" x2="88" y2="28" stroke="#E9C46A" stroke-width="1"/><circle cx="88" cy="33" r="5.5" fill="#E9C46A"/><circle cx="86.5" cy="31.5" r="1.6" fill="#fff" opacity=".7"/>
  <line x1="62" y1="12" x2="62" y2="52" stroke="#E9C46A" stroke-width="1"/><circle cx="62" cy="58" r="6" fill="#C1272D"/><circle cx="60.5" cy="56.5" r="1.8" fill="#fff" opacity=".6"/></svg>`;
const SEASON_BOW = `<svg class="tp-bow" width="30" height="23" viewBox="0 0 34 26" aria-hidden="true"><path d="M17 13 C8 2 1 6 3 12 C5 18 12 16 17 13 Z" fill="#E9C46A"/><path d="M17 13 C26 2 33 6 31 12 C29 18 22 16 17 13 Z" fill="#E9C46A"/><path d="M15 13 l-5 12 l4 -2 l3 3 Z M19 13 l5 12 l-4 -2 l-3 3 Z" fill="#D4A63E"/><circle cx="17" cy="13" r="3.2" fill="#C99A2E"/></svg>`;
function seasonCorner(i, w = 120) {
  if (i.corner === "branch") return SEASON_BRANCH(w);
  if (i.corner === "flag") return `<span class="tp-flag" aria-hidden="true"></span>`;
  if (i.corner === "badge") return `<span class="tp-badge" aria-hidden="true">OFERTAS</span>`;
  if (i.corner === "image" && i.image) return `<img class="tp-img" src="${esc(i.image)}" alt="">`;
  return i.emoji ? `<span class="tp-emo" aria-hidden="true">${esc(i.emoji)}</span>` : "";
}

/**
 * El carrito de la caja con la temporada (como en Vitrina POS). [full]: con "Venta actual" y el ticket de los productos;
 * si no, solo el total y el botón Cobrar.
 */
function seasonCart(i, full = true) {
  const vars = `--f:${i.frame};--t1:${i.talon1};--t2:${i.talon2};--b1:${i.button1};--b2:${i.button2};--bi:${i.buttonInk}`;
  const ln = (q, n, sub, t) => `<div class="tp-ln"><span class="q">${q}×</span><span class="n">${n}${sub ? `<small>${sub}</small>` : ""}</span><span class="d"></span><b>${t}</b></div>`;
  return `<div class="tp-cart ${full ? "" : "mini"} k-${esc(i.corner)}" style="${vars}">${seasonCorner(i, full ? 120 : 104)}
    ${full ? `<div class="tp-hd"><b>Venta actual</b><span>👤 Consumidor final</span></div>
    <div class="tp-tk"><div class="tp-paper">${ln(2, "Audífonos Bluetooth", "RD$1,250 c/u", "2,500.00")}${ln(1, "Reloj inteligente", "", "350.00")}</div><div class="tp-zzb"></div></div>` : ""}
    <div class="tp-tk tp-tl"><div class="tp-zzt"></div><div class="tp-talon">${seasonParticles(i.particle, i.particleColor, full ? 9 : 7)}
      <div class="tp-kv"><span>Subtotal</span><span>RD$2,850.00</span></div><div class="tp-kv"><span>ITBIS incluido</span><span>RD$434.75</span></div>
      <div class="tp-dash"></div><div class="tp-tot"><b>Total</b><b>RD$2,850.00</b></div></div></div>
    <div class="tp-cobrar">${i.bow ? SEASON_BOW : ""}Cobrar RD$2,850.00</div>
    ${i.message ? `<div class="tp-msg">“${esc(i.message)}”</div>` : ""}</div>`;
}
const seasonSwatch = (i) => `<span class="tp-sw" style="background:linear-gradient(135deg,${i.talon1},${i.talon2});border-color:${i.border}" aria-hidden="true"></span>`;
const seasonWhere = (x) => [x.pos ? "🛒 Caja (Vender)" : "", x.pedidos ? "🛍️ Vitrina Pedidos" : ""].filter(Boolean);

async function renderSeasons() {
  setTop({ back: "inicio", title: "Temporadas", sub: "Diseños para fechas especiales" });
  loading();
  let v;
  try { v = await api("/temporadas"); } catch (err) { return failed(err); }
  if (S.path !== "temporadas") return;
  S.seasons = v;
  drawSeasons();
}

function drawSeasons() {
  const v = S.seasons;
  const a = v.active;
  const editing = !!seasonEdit;
  const list = `
    <div class="tp-intro"><p class="mu">Decora Vitrina POS y Vitrina Pedidos en fechas especiales. <b>Cada una se quita sola</b> el día que pongas, aunque se te olvide.</p>
      <button class="btn" type="button" id="ts-new">+ Programar temporada</button></div>
    ${a ? `<div class="cd tp-now">
      <div class="fx" style="justify-content:flex-start"><span class="chip cg">● AHORA</span><span class="mu small">Se ve en ${plural(v.businesses, "negocio", "negocios")} con la caja de Vitrina POS (cada negocio la puede apagar)</span></div>
      <div class="tp-nowrow"><div class="tp-nowprev">${seasonCart(a.info, false)}</div>
        <div class="tp-nowtx"><div class="big">${esc(a.icon)} ${esc(a.name)}</div>
          <div>${esc(rdDay(a.startsOn))} → <b>${esc(rdDay(a.endsOn))}</b></div>
          <div class="mu small">⏳ Se quita sola ${a.daysLeft === 0 ? "<b class='w'>esta noche</b>" : `en <b class="w">${plural(a.daysLeft, "día", "días")}</b>`} (${esc(rdDayShort(a.endsOn))}, 11:59 p. m.)</div>
          <div class="tp-chips">${seasonWhere(a).map((t) => `<span class="chip cm">${t}</span>`).join("")}</div>
          ${a.info.message ? `<div class="mu" style="margin-top:6px">Mensaje: <b style="color:var(--ink)">“${esc(a.info.message)}”</b></div>` : ""}
          <div class="tp-acts"><button class="btn2 sm" type="button" data-ts-edit="${a.id}">✏️ Editar</button><button class="btn2 sm" type="button" data-ts-see="${a.id}">👁 Ver cómo se ve</button><button class="btn2 sm danger" type="button" data-ts-off="${a.id}">Quitar ya</button></div>
        </div></div></div>`
      : `<div class="cd"><p class="empty" style="padding:4px 2px">Ahora no hay ninguna temporada puesta: la caja se ve como siempre.</p></div>`}
    <div class="h">Programadas <span>· se ponen y se quitan solas</span></div>
    <div class="cd ls">${v.scheduled.length ? v.scheduled.map((x) => `<div class="it">${seasonSwatch(x.info)}<span class="t"><b>${esc(x.icon)} ${esc(x.name)}</b><small>${esc(rdRange(x.startsOn, x.endsOn))} · ${seasonWhere(x).join(" · ")}</small></span>
        <span class="chip cb mobh">Programada</span><button class="btn2 sm" type="button" data-ts-edit="${x.id}">Editar</button></div>`).join("")
      : `<p class="empty">No hay ninguna programada. Usa las sugerencias de abajo o “Programar temporada”.</p>`}</div>
    <div class="h">💡 Sugerencias del calendario <span>· fechas de RD que todavía no programas</span></div>
    <div class="cd ls">${v.suggestions.length ? v.suggestions.map((x, k) => `<div class="it">${seasonSwatch(x.info)}<span class="t"><b>${esc(x.icon)} ${esc(x.name)}</b><small>${esc(rdRange(x.startsOn, x.endsOn))}</small></span>
        <button class="btn2 sm ok" type="button" data-ts-sug="${k}">+ Programar</button></div>`).join("")
      : `<p class="empty">Ya programaste todas las fechas que vienen.</p>`}</div>
    <p class="note">Las fechas son de República Dominicana: cada temporada se pone a las 12:00 a. m. del día de inicio y se quita a las 11:59 p. m. del día de fin. Dos temporadas no pueden cruzarse.</p>`;
  $("view").innerHTML = editing ? (isDesk() ? `<div class="tp-grid"><div>${list}</div><div class="cd tp-ed" id="ts-ed"></div></div>` : `<div class="cd tp-ed" id="ts-ed"></div>`) : `<div class="narrow2">${list}</div>`;
  if (editing) drawSeasonEditor();
  $("ts-new")?.addEventListener("click", () => openSeasonEditor(null));
  document.querySelectorAll("[data-ts-edit]").forEach((b) => b.addEventListener("click", () => openSeasonEditor(+b.dataset.tsEdit)));
  document.querySelectorAll("[data-ts-sug]").forEach((b) => b.addEventListener("click", () => {
    const x = v.suggestions[+b.dataset.tsSug];
    openSeasonEditor(null, { template: x.template, startsOn: x.startsOn, endsOn: x.endsOn, message: x.message });
  }));
  document.querySelectorAll("[data-ts-see]").forEach((b) => b.addEventListener("click", () => {
    const x = [v.active, ...v.scheduled].find((s) => s && s.id === +b.dataset.tsSee);
    if (x) modal(`<h2>${esc(x.icon)} ${esc(x.name)}</h2><p class="mu">Así se ve el carrito en la caja de Vitrina POS (en tema claro). Fuera de las fechas, la caja se ve como siempre.</p>
      <div class="tp-see">${seasonCart(x.info, true)}</div><div class="end"><button class="btn" data-close>Entendido</button></div>`);
  }));
  document.querySelectorAll("[data-ts-off]").forEach((b) => b.addEventListener("click", async () => {
    if (!(await ask("¿Quitar la temporada ya?", "La caja y Vitrina Pedidos vuelven a verse como siempre en unos minutos. Puedes programarla otra vez cuando quieras.", "Quitar ya", true))) return;
    try { S.seasons = await post(`/temporadas/${b.dataset.tsOff}/quitar`); toast("Listo: la temporada se quitó"); drawSeasons(); } catch (err) { toast(err.message); }
  }));
}

function openSeasonEditor(id, preset) {
  const v = S.seasons;
  const x = id ? [v.active, ...v.scheduled].find((s) => s && s.id === id) : null;
  const today = v.today;
  if (x) seasonEdit = { id: x.id, template: x.template, startsOn: x.startsOn, endsOn: x.endsOn, message: x.message, pos: x.pos, pedidos: x.pedidos,
    color1: x.color1 || "#0E7C6B", color2: x.color2 || "", emoji: x.emoji, name: x.customName, hasImage: x.hasImage, imageUrl: x.info.image, image: null, removeImage: false };
  else {
    const t = v.templates[0];
    seasonEdit = { id: null, template: t.key, startsOn: today, endsOn: addDaysIso(today, 7), message: "", pos: true, pedidos: true,
      color1: "#0E7C6B", color2: "#3CCFA3", emoji: "⭐", name: "", hasImage: false, imageUrl: "", image: null, removeImage: false, ...(preset || {}) };
    if (!preset) { const sug = v.suggestions.find((s) => s.template === t.key); if (sug) Object.assign(seasonEdit, { startsOn: sug.startsOn, endsOn: sug.endsOn }); }
  }
  drawSeasons();
  setTimeout(() => (isDesk() ? $("ts-ed") : $("view"))?.scrollIntoView({ block: "start", behavior: "smooth" }), 30);
}

function seasonEditInfo() {
  const e = seasonEdit;
  if (e.template === "mia") return customInfo(e);
  const t = S.seasons.templates.find((k) => k.key === e.template);
  return { ...t.info, message: e.message.trim() || t.info.message };
}

function drawSeasonEditor() {
  const e = seasonEdit, v = S.seasons;
  const tiles = v.templates.map((t) => `<button type="button" class="tp-tpl ${e.template === t.key ? "on" : ""}" data-tpl="${t.key}" aria-pressed="${e.template === t.key}">
      <span style="background:linear-gradient(135deg,${t.info.talon1},${t.info.talon2});border-color:${t.info.border}"></span>${esc(t.name)}<small>${esc(t.suggested)}</small></button>`).join("")
    + `<button type="button" class="tp-tpl ${e.template === "mia" ? "on" : ""}" data-tpl="mia" aria-pressed="${e.template === "mia"}"><span class="mine">🎨</span>Crear la mía<small>tus colores</small></button>`;
  const mine = e.template === "mia" ? `<div class="tp-mine">
      <label for="ts-name">Nombre (para ti)</label><input id="ts-name" maxlength="40" placeholder="Ej.: Aniversario del negocio" value="${esc(e.name)}">
      <div class="row2"><div><label for="ts-c1">Color principal</label><input id="ts-c1" type="color" value="${esc(okHex(e.color1) ? e.color1 : "#0E7C6B")}"></div>
        <div><label for="ts-c2">Segundo color</label><input id="ts-c2" type="color" value="${esc(okHex(e.color2) ? e.color2 : "#3CCFA3")}"></div></div>
      <div class="row2"><div><label for="ts-emo">Adorno (un emoji)</label><input id="ts-emo" maxlength="8" placeholder="🎂" value="${esc(e.emoji)}"></div>
        <div><label for="ts-img">O una imagen PNG (300 KB)</label><input id="ts-img" type="file" accept="image/png"></div></div>
      ${e.image || (e.hasImage && !e.removeImage) ? `<button class="linkbtn" type="button" id="ts-noimg" style="margin-top:8px">Quitar la imagen (usar el emoji)</button>` : ""}
      <p class="note">Vitrina cuida que el texto se lea: si un color es muy claro, lo oscurece un poco. El adorno va en una esquina, sin tapar nada.</p></div>` : "";
  $("ts-ed").innerHTML = `<div class="fx"><h2 class="tp-edt">${e.id ? "Cambiar temporada" : "Programar temporada"}</h2><button class="back" type="button" id="ts-x" aria-label="Cerrar" style="margin:0">✕</button></div>
    <label>Plantilla</label><div class="tp-tpls">${tiles}</div>${mine}
    <div class="row2"><div><label for="ts-from">Desde</label><input id="ts-from" type="date" value="${esc(e.startsOn)}" min="${esc(v.today)}"></div>
      <div><label for="ts-to">Hasta</label><input id="ts-to" type="date" value="${esc(e.endsOn)}" min="${esc(v.today)}"></div></div>
    <p class="note" id="ts-off"></p>
    <label for="ts-msg">Mensaje corto (opcional)</label><input id="ts-msg" maxlength="60" placeholder="${esc(e.template === "mia" ? "Ej.: ¡Gracias por 10 años!" : (v.templates.find((t) => t.key === e.template)?.info.message || ""))}" value="${esc(e.message)}">
    <label>Dónde se ve</label>
    <div class="tp-where">${Object.entries(SEASON_WHERE).map(([k, t]) => `<label class="check"><input type="checkbox" id="ts-${k}" ${e[k] ? "checked" : ""}>${t}</label>`).join("")}</div>
    <p class="note" style="margin-top:2px">En Vitrina Pedidos el diseño sale cuando esté listo su nuevo diseño. Cada negocio puede apagar el de su caja en Configuración → Ventas.</p>
    <label>Así se verá</label><div id="ts-prev" class="tp-prev"></div>
    <div class="tp-end"><button class="btn2" type="button" id="ts-cancel">Cancelar</button><button class="btn" type="button" id="ts-save">Guardar</button></div>`;
  const refresh = () => {
    $("ts-prev").innerHTML = seasonCart(seasonEditInfo(), true);
    const to = seasonEdit.endsOn;
    $("ts-off").innerHTML = to ? `⏳ Se quita sola el <b style="color:var(--ink)">${esc(rdDayShort(to))} a las 11:59 p. m.</b> aunque se te olvide.` : "";
  };
  refresh();
  const close = () => { seasonEdit = null; drawSeasons(); };
  $("ts-x").addEventListener("click", close);
  $("ts-cancel").addEventListener("click", close);
  document.querySelectorAll("[data-tpl]").forEach((b) => b.addEventListener("click", () => {
    const k = b.dataset.tpl;
    if (k === seasonEdit.template) return;
    seasonEdit.template = k;
    // Una plantilla nueva sin fechas cambiadas a mano: las sugeridas del calendario.
    const sug = v.templates.find((t) => t.key === k);
    if (!seasonEdit.id && sug) { seasonEdit.startsOn = sug.info.startsOn < v.today ? v.today : sug.info.startsOn; seasonEdit.endsOn = sug.info.endsOn; }
    drawSeasonEditor();
  }));
  const bind = (id, key, f = (x) => x) => $(id)?.addEventListener("input", (ev) => { seasonEdit[key] = f(ev.target.value); refresh(); });
  bind("ts-from", "startsOn"); bind("ts-to", "endsOn"); bind("ts-msg", "message"); bind("ts-name", "name"); bind("ts-c1", "color1"); bind("ts-c2", "color2"); bind("ts-emo", "emoji", (x) => x.trim());
  for (const k of Object.keys(SEASON_WHERE)) $("ts-" + k).addEventListener("change", (ev) => { seasonEdit[k] = ev.target.checked; });
  $("ts-noimg")?.addEventListener("click", () => { seasonEdit.image = null; seasonEdit.removeImage = true; drawSeasonEditor(); });
  $("ts-img")?.addEventListener("change", (ev) => {
    const f = ev.target.files[0];
    if (!f) return;
    if (f.type !== "image/png") { toast("La imagen tiene que ser PNG"); ev.target.value = ""; return; }
    if (f.size > 300 * 1024) { toast("La imagen pesa más de 300 KB: usa una más pequeña"); ev.target.value = ""; return; }
    const r = new FileReader();
    r.onload = () => { seasonEdit.image = r.result; seasonEdit.removeImage = false; drawSeasonEditor(); };
    r.readAsDataURL(f);
  });
  $("ts-save").addEventListener("click", async () => {
    const x = seasonEdit;
    if (!x.startsOn || !x.endsOn) return toast("Elige desde y hasta qué día");
    if (x.endsOn < x.startsOn) return toast("El día de fin tiene que ser el mismo día de inicio o después");
    if (!x.pos && !x.pedidos) return toast("Elige dónde se ve");
    const body = { template: x.template, startsOn: x.startsOn, endsOn: x.endsOn, message: x.message.trim(), pos: x.pos, pedidos: x.pedidos };
    if (x.template === "mia") Object.assign(body, { color1: x.color1, color2: x.color2, emoji: x.emoji, name: x.name.trim(), image: x.image || null, removeImage: x.removeImage });
    $("ts-save").disabled = true;
    try {
      S.seasons = await post(x.id ? `/temporadas/${x.id}` : "/temporadas", body);
      seasonEdit = null;
      toast(`Guardado: se pone el ${rdDayShort(body.startsOn)} y se quita sola el ${rdDayShort(body.endsOn)}`);
      drawSeasons();
    } catch (err) { toast(err.message); const b = $("ts-save"); if (b) b.disabled = false; }
  });
}

// ---------- Actividad ----------
const ACT_BG = { "💵": "cg", "✅": "cg", "⛔": "cr", "✖️": "cr", "🗑️": "cr", "📵": "cr", "📏": "cw", "⏳": "cw", "🧩": "cp", "🏷️": "cb", "📦": "cb", "✏️": "cb", "🔁": "cb", "⚙️": "cm", "💾": "cm", "🔔": "cm", "🔑": "cw", "♻️": "cw", "⬇️": "cm", "✉️": "cb" };
async function renderActivity() {
  setTop({ back: "inicio", title: "Actividad", sub: "Lo que se hizo desde el panel" });
  loading();
  let list;
  try { list = await api("/actividad"); } catch (err) { return failed(err); }
  if (S.path !== "actividad") return;
  const shown = list.filter((a) => actFilter === "all" || a.kind === actFilter);
  const groups = [];
  for (const a of shown) { const k = sod(a.at); if (!groups.length || groups[groups.length - 1][0] !== k) groups.push([k, []]); groups[groups.length - 1][1].push(a); }
  const dayTitle = (ms) => { const d = dd(ms); if (d === 0) return "Hoy"; if (d === -1) return "Ayer"; const x = new Date(ms); return `${x.getDate()} de ${MONTH[x.getMonth()]}${x.getFullYear() !== new Date().getFullYear() ? " de " + x.getFullYear() : ""}`; };
  $("view").innerHTML = `<div class="narrow">
    <div class="fl" role="group" aria-label="Filtrar">${[["all", "Todo"], ["pagos", "Pagos"], ["planes", "Planes"], ["negocios", "Negocios"]].map(([k, t]) => `<button type="button" class="${actFilter === k ? "on" : ""}" data-af="${k}" aria-pressed="${actFilter === k}">${t}</button>`).join("")}</div>
    ${groups.length ? groups.map(([k, rows]) => `<div class="h">${esc(dayTitle(k))}</div><div class="cd ls">${rows.map((a) => {
      const text = a.text || a.action, sub = a.text ? a.sub : a.detail, icon = a.icon || "•";
      return `<div class="tl"><span class="e ${ACT_BG[icon] || "cm"}" aria-hidden="true">${esc(icon)}</span><span class="x"><b>${esc(text)}</b><small>${esc([sub, hm(a.at)].filter(Boolean).join(" · "))}</small></span></div>`;
    }).join("")}</div>`).join("") : `<div class="cd"><p class="empty">${list.length ? "Nada con ese filtro." : "Todavía no hay actividad."}</p></div>`}</div>`;
  document.querySelectorAll("[data-af]").forEach((b) => b.addEventListener("click", () => { actFilter = b.dataset.af; renderActivity(); }));
}

// ---------- Ajustes ----------
function renderSettings() {
  setTop({ back: "inicio", title: "Ajustes", sub: "Del panel y del servidor" });
  $("view").innerHTML = `<div class="narrow">
    <div class="h">Cobros y avisos</div>
    <div class="cd kvs">
      <button class="kv" type="button" data-go="cobros/ajustes"><span>Ajustes de cobro</span><b>Formas de pago, cuentas, gracia ›</b></button>
      <button class="kv" type="button" id="set-alerts"><span>Alertas por correo</span><b>${esc(S.vig?.email || "Configurar")} ›</b></button>
      <button class="kv" type="button" data-go="versiones"><span>Versión mínima obligatoria</span><b>›</b></button>
    </div>
    <div class="h">Este panel</div>
    <div class="cd kvs">
      <button class="kv" type="button" data-go="seguridad"><span>Seguridad del panel</span><b>Código, lugares y registro ›</b></button>
      <button class="kv" type="button" id="set-install"><span>Instalar el panel como app</span><b>${standalone() ? "Ya instalado" : "›"}</b></button>
      <div class="kv"><span>Versión del servidor</span><b>${esc(S.vig?.health.version || "—")}</b></div>
      <button class="kv" type="button" id="set-out"><span class="rd">Salir</span><b></b></button>
    </div>
    <p class="note">La clave del panel no se guarda en el navegador: al entrar se abre una sesión que se cierra a los 15 minutos sin uso.</p></div>`;
  $("set-alerts").addEventListener("click", () => { go("vigilancia"); setTimeout(() => $("vig-edit")?.classList.remove("hidden"), 400); });
  $("set-install").addEventListener("click", installApp);
  $("set-out").addEventListener("click", logout);
}

// ---------- Seguridad del panel ----------
/** "hoy 2:44 p. m.", "ayer 9:10 p. m." o "28 dic · 9:10 p. m.". */
const whenText = (ms) => { const d = dd(ms); return d === 0 ? "hoy " + hm(ms) : d === -1 ? "ayer " + hm(ms) : dT(ms); };
const cmd = (t) => `<code class="cmd">${esc(t)}</code>`;
async function renderSecurity() {
  setTop({ back: "ajustes", title: "Seguridad", sub: "Quién entra al panel y lo que se hizo" });
  loading();
  let v;
  try { v = await api("/seguridad"); } catch (err) { return failed(err); }
  if (S.path !== "seguridad") return;
  const place = v.ips.length ? v.ips.join(", ") : "Cualquier lugar";
  const last = v.lastLogin ? [whenText(v.lastLogin.at), v.lastLogin.place].filter(Boolean).join(" · ") : "—";
  $("view").innerHTML = `<div class="grid2 sec"><div>
    <div class="h">🛡️ Seguridad del panel</div>
    <div class="cd kvs">
      <div class="kv"><span>Verificación en dos pasos</span><b>${v.twoFactor ? '<span class="chip cg">Encendida</span>' : '<span class="chip cr">Apagada</span>'}</b></div>
      <div class="kv"><span>Entrar solo desde</span><b>${esc(place)} · <button type="button" class="lnk" id="sec-limit">${v.ips.length ? "cambiar" : "limitar"}</button></b></div>
      <div class="kv"><span>Último ingreso</span><b>${esc(last)}</b></div>
      <div class="kv"><span>Intentos fallidos (24 h)</span><b class="${v.failed24h ? "rd" : ""}">${v.failed24h}</b></div>
    </div>
    ${v.twoFactor ? `<p class="note">Para entrar hacen falta la clave del panel y el código de tu app de códigos. La sesión se cierra a los ${v.idleMinutes} minutos sin uso.</p>`
      : `<div class="cd sec-off"><b>Enciende el código del panel</b><p class="mu">Así, aunque alguien consiga la clave del panel, no puede entrar sin tu celular. Se hace una sola vez en el servidor:</p>
      <ol><li>Entra al servidor (la consola de DigitalOcean o SSH).</li><li>Escribe ${cmd("vitrina-panel-2fa")} y escanea el QR con tu app de códigos.</li><li>Escribe el código que te muestra la app para confirmar.</li></ol>
      <p class="mu small">El código nunca pasa por el chat ni por este panel.</p></div>`}
  </div><div>
    <div class="h">📜 Lo que se hizo en el panel</div>
    <div class="cd kvs log">${v.log.length ? v.log.map((r) => `<div class="kv"><span>${esc(whenText(r.at))}</span><b title="${esc([r.detail, r.place].filter(Boolean).join(" · "))}">${esc(r.action)}</b></div>`).join("")
      : `<p class="empty">Todavía no hay nada anotado.</p>`}</div>
    <p class="note">Se anota cada entrada al panel y cada cambio (pagos, planes, precios, contraseñas, suspensiones). Nunca se anotan claves ni contraseñas.</p>
  </div></div>`;
  $("sec-limit").addEventListener("click", () => modal(`<h2>Entrar solo desde tus lugares</h2>
    <p class="mu">Si lo limitas, el panel solo abre desde las direcciones de internet que escribas (la de tu casa o tu oficina). Se cambia en el servidor, no desde aquí:</p>
    <div class="cmds">
      <p>Solo desde esta conexión</p>${cmd("vitrina-panel-ips " + (v.yourIp || "TU-DIRECCIÓN"))}
      <p>Desde varias direcciones</p>${cmd("vitrina-panel-ips 1.2.3.4,5.6.7.8")}
      <p>Volver a cualquier lugar</p>${cmd("vitrina-panel-ips todos")}
    </div>
    ${v.yourIp ? `<p class="note">Tu dirección ahora: <b>${esc(v.yourIp)}</b>. Si tu internet cambia de dirección, el panel no abrirá: entra al servidor y escríbela otra vez.</p>` : ""}
    <div class="end"><button class="btn" data-close type="button">Entendido</button></div>`));
}

// Al pasar de celular a computadora (o al revés) se acomoda Inicio.
let wasDesk = isDesk();
window.addEventListener("resize", () => { if (isDesk() !== wasDesk) { wasDesk = isDesk(); if (S.path === "inicio" && !$("app").classList.contains("hidden")) renderHome(); if (S.path === "temporadas" && S.seasons && !$("app").classList.contains("hidden")) drawSeasons(); } });

// ---------- arranque ----------
(async () => {
  if (!sessionStorage.getItem(KEY)) return logout();
  try { await load(); $("app").classList.remove("hidden"); route(); loadSide(); } catch (_) { logout(); }
})();
