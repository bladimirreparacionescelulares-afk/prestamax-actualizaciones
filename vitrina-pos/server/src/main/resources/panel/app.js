// Panel administrativo de Vitrina POS. Usa la API /admin/v1 del mismo servidor con la clave del panel.
"use strict";

const KEY = "vitrina.panel.clave";
const DAY = 86400000;
const MODULES = {
  ventas: "Ventas y caja", inventario: "Inventario", taller: "Taller", imei: "IMEI y serie", variantes: "Variantes",
  cotizaciones: "Cotizaciones", etiquetas: "Etiquetas", facturacion: "Facturación electrónica", actividad: "Actividad", multiequipo: "Varios equipos", spa: "Centro de masajes",
};
const STATES = { TRIAL: "Prueba", ACTIVE: "Al día", GRACE: "Pago pendiente", READ_ONLY: "Vencido", SUSPENDED: "Suspendido" };
const ENVS = { TEST: "Pruebas", CERT: "Certificación", PROD: "Producción" };

let businesses = [], plans = [], backups = null, filter = "all", query = "";

// ---------- utilidades ----------
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const money = (c) => "RD$ " + ((c || 0) / 100).toLocaleString("es-DO", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const date = (ms) => ms ? new Date(ms).toLocaleDateString("es-DO", { day: "numeric", month: "short", year: "numeric" }) : "—";
const dateTime = (ms) => ms ? new Date(ms).toLocaleString("es-DO", { day: "numeric", month: "short", hour: "numeric", minute: "2-digit" }) : "—";
const days = (ms) => ms ? Math.ceil((ms - Date.now()) / DAY) : null;
const pill = (state) => `<span class="pill ${esc(state)}">${esc(STATES[state] || state)}</span>`;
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
}

// ---------- navegación ----------
document.querySelectorAll(".tab").forEach((b) => b.addEventListener("click", () => show(b.dataset.tab)));
function show(tab) {
  document.querySelectorAll(".tab").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
  window.scrollTo(0, 0);
  ({ resumen: renderSummary, negocios: renderBusinesses, planes: renderPlans, copias: renderBackups, actividad: renderActivity })[tab]();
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
      <div class="sub">${esc(b.email)} · Plan ${esc(plans.find((p) => p.id === b.plan)?.name || b.plan)} · ${b.devices} ${b.devices === 1 ? "equipo" : "equipos"} · ${b.branches} ${b.branches === 1 ? "sucursal" : "sucursales"}${b.fiscalOn ? " · e-CF" : ""}</div>
      ${ecfProblems(b).length ? `<div class="sub" style="color:var(--danger)">e-CF: ${esc(ecfProblems(b).join(" · "))}</div>` : ""}
    </div>
    <div class="right">${money(b.sales30)}<br>en 30 días</div>
    <div>${pill(b.state)}<div class="small muted" style="text-align:right">${u ? (d >= 0 ? "vence en " + d + " d" : "venció " + date(u)) : ""}</div></div>
  </div>`;
}
function bindRows() { document.querySelectorAll("[data-biz]").forEach((el) => el.addEventListener("click", () => renderDetail(+el.dataset.biz))); }

function renderBusinesses() {
  const q = query.toLowerCase();
  const list = businesses.filter((b) => (filter === "all" || b.state === filter) &&
    (!q || b.name.toLowerCase().includes(q) || b.email.toLowerCase().includes(q) || (b.ownerName || "").toLowerCase().includes(q)));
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
  $("view").innerHTML = `
    <button class="btn ghost small" id="back">← Negocios</button>
    <div class="detail-head" style="margin-top:10px">
      <div class="grow">
        <h1>${esc(b.name)}</h1>
        <div class="muted">${esc(b.ownerName)} · ${esc(b.email)}</div>
      </div>
      <div>${pill(b.state)}</div>
    </div>
    <div class="grid">
      ${stat(money(b.sales30), "Ventas en 30 días (" + b.sales30Count + ")")}
      ${stat(b.devices, "Equipos")}
      ${stat(b.branches, b.branches === 1 ? "Sucursal" : "Sucursales")}
      ${stat(b.users, "Usuarios activos")}
    </div>
    <div class="cols" style="margin-top:12px">
      <div class="card">
        <h2>Plan y pago</h2>
        <div class="kv"><span>Plan</span><b>${esc(plan?.name || b.plan)}</b></div>
        <div class="kv"><span>Prueba hasta</span><span>${date(b.trialUntil)}</span></div>
        <div class="kv"><span>Pagado hasta</span><span>${date(b.paidUntil)}</span></div>
        <div class="kv"><span>Puede vender hasta</span><span>${date(u)}</span></div>
        <div class="kv"><span>Último uso</span><span>${dateTime(b.lastUse)}</span></div>
        <label>Cambiar de plan
          <select id="plan">${plans.map((p) => `<option value="${esc(p.id)}" ${p.id === b.plan ? "selected" : ""}>${esc(p.name)} · ${money(p.monthly)}/mes</option>`).join("")}</select>
        </label>
        <div class="row-btns" style="margin-top:8px"><button class="btn small" id="save-plan">Guardar plan</button></div>
        <h3>Registrar un pago</h3>
        <p class="small muted">Suma los meses a partir de hoy o de la fecha pagada, la que sea más tarde.</p>
        <div class="row-btns">${[1, 3, 6, 12].map((m) => `<button class="btn small" data-pay="${m}">${m} ${m === 1 ? "mes" : "meses"}</button>`).join("")}</div>
        <h3>Extender la prueba</h3>
        <div class="row-btns">${[7, 14, 30].map((d) => `<button class="btn small" data-trial="${d}">+${d} días</button>`).join("")}</div>
      </div>
      <div class="card">
        <h2>Módulos</h2>
        <p class="small muted">Los del plan vienen incluidos. Marca los extra que le vendes aparte y su precio al mes: al marcarlo, le aparece encendido en la app.</p>
        ${Object.entries(MODULES).map(([k, v]) => {
          const inPlan = plan?.modules.includes(k), extra = b.extras.includes(k);
          const price = ((b.extraPrices || {})[k] || 0) / 100;
          return `<div class="mod-row"><label class="check"><input type="checkbox" data-mod="${k}" ${inPlan || extra ? "checked" : ""} ${inPlan ? "disabled" : ""}> ${esc(v)} ${inPlan ? '<span class="small muted">(del plan)</span>' : extra ? '<span class="tag">extra</span>' : ""}</label>
            ${extra && !inPlan ? `<label class="mod-price">RD$ <input type="number" min="0" step="1" data-mod-price="${k}" value="${price.toFixed(0)}"> /mes</label>` : ""}</div>`;
        }).join("")}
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
  $("save-plan").addEventListener("click", () => act(id, () => api(`/negocios/${id}/plan`, { method: "POST", body: { plan: $("plan").value } }), "Plan cambiado"));
  document.querySelectorAll("[data-pay]").forEach((btn) => btn.addEventListener("click", () => {
    const months = +btn.dataset.pay, from = Math.max(Date.now(), b.paidUntil || 0);
    const to = from + months * 30 * DAY;
    if (!confirm(`¿Registrar ${months} ${months === 1 ? "mes" : "meses"}? Quedará pagado hasta el ${date(to)}.`)) return;
    act(id, () => api(`/negocios/${id}/pagado`, { method: "POST", body: { until: to } }), "Pago registrado hasta el " + date(to));
  }));
  document.querySelectorAll("[data-trial]").forEach((btn) => btn.addEventListener("click", () =>
    act(id, () => api(`/negocios/${id}/prueba`, { method: "POST", body: { days: +btn.dataset.trial } }), "Prueba extendida")));
  document.querySelectorAll("[data-mod]").forEach((c) => c.addEventListener("change", () =>
    act(id, () => api(`/negocios/${id}/modulos`, { method: "POST", body: { module: c.dataset.mod, add: c.checked, monthly: 0 } }), c.checked ? "Módulo agregado: ya le aparece en la app" : "Módulo quitado")));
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
function renderPlans() {
  $("view").innerHTML = `
    <div class="title-row"><h2>Planes</h2><button class="btn" id="new-plan">+ Nuevo plan</button></div>
    <p class="muted">Precios, límites y módulos de cada plan. Los cambios aplican a todos los negocios de ese plan (los equipos lo ven en menos de una hora). 0 usuarios o 0 sucursales = sin límite.
      Los marcados con <b>Se ofrece al crear la cuenta</b> son los que el cliente ve y elige al registrarse (con la prueba gratis); los ocultos siguen valiendo para quien ya los tiene.</p>
    <div class="cols">${plans.map((p) => `
      <div class="card" data-plan="${esc(p.id)}">
        <div class="title-row"><h2>${esc(p.name)}</h2>${p.public ? '<span class="tag ok">Se ofrece</span>' : '<span class="tag">Oculto</span>'}</div>
        <label>Nombre<input type="text" maxlength="40" data-f="name" value="${esc(p.name)}"></label>
        <label>Para quién es (lo ve el cliente al crear la cuenta)<textarea rows="2" maxlength="200" data-f="description">${esc(p.description || "")}</textarea></label>
        <label class="check"><input type="checkbox" data-f="public" ${p.public ? "checked" : ""}> Se ofrece al crear la cuenta</label>
        <div class="cols" style="grid-template-columns:1fr 1fr;gap:8px">
          <label>Precio mensual (RD$)<input type="number" min="0" step="1" data-f="monthly" value="${(p.monthly / 100).toFixed(0)}"></label>
          <label>Precio anual (RD$)<input type="number" min="0" step="1" data-f="yearly" value="${(p.yearly / 100).toFixed(0)}"></label>
          <label>Equipos<input type="number" min="1" data-f="maxDevices" value="${p.maxDevices}"></label>
          <label>Usuarios<input type="number" min="0" data-f="maxUsers" value="${p.maxUsers}"></label>
          <label>Sucursales<input type="number" min="0" data-f="maxBranches" value="${p.maxBranches}"></label>
        </div>
        <h3>Módulos incluidos</h3>
        ${Object.entries(MODULES).map(([k, v]) => `<label class="check"><input type="checkbox" data-pmod="${k}" ${p.modules.includes(k) ? "checked" : ""} ${k === "ventas" ? "disabled" : ""}> ${esc(v)}</label>`).join("")}
        <div class="row-btns" style="margin-top:10px"><button class="btn" data-save-plan="${esc(p.id)}">Guardar ${esc(p.name)}</button></div>
        <p class="small muted">${((n) => n === 1 ? "1 negocio" : n + " negocios")(businesses.filter((b) => b.plan === p.id).length)} en este plan.</p>
      </div>`).join("")}</div>`;
  document.querySelectorAll("[data-save-plan]").forEach((btn) => btn.addEventListener("click", async () => {
    const id = btn.dataset.savePlan, card = document.querySelector(`[data-plan="${CSS.escape(id)}"]`);
    const val = (f) => +card.querySelector(`[data-f="${f}"]`).value;
    const p = plans.find((x) => x.id === id);
    try {
      btn.disabled = true;
      await api(`/planes/${id}/datos`, { method: "POST", body: { name: card.querySelector('[data-f="name"]').value, description: card.querySelector('[data-f="description"]').value, public: card.querySelector('[data-f="public"]').checked } });
      await api(`/planes/${id}/precios`, { method: "POST", body: { monthly: Math.round(val("monthly") * 100), yearly: Math.round(val("yearly") * 100) } });
      await api(`/planes/${id}/limites`, { method: "POST", body: { maxDevices: val("maxDevices"), maxUsers: val("maxUsers"), maxBranches: val("maxBranches") } });
      for (const c of card.querySelectorAll("[data-pmod]")) {
        const had = p.modules.includes(c.dataset.pmod);
        if (c.checked !== had) await api(`/planes/${id}/modulos`, { method: "POST", body: { module: c.dataset.pmod, include: c.checked } });
      }
      await load(); renderPlans(); toast("Plan " + p.name + " guardado");
    } catch (err) { toast(err.message); btn.disabled = false; }
  }));
  $("new-plan").addEventListener("click", async () => {
    const name = (prompt("Nombre del plan nuevo (por ejemplo: Taller, Farmacia, Anual):") || "").trim();
    if (!name) return;
    try {
      await api("/planes", { method: "POST", body: { name } });
      await load(); renderPlans(); toast("Plan creado: ajústale precio, límites y módulos, y márcalo para ofrecerlo");
    } catch (err) { toast(err.message); }
  });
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
