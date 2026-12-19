package com.vitrinapos.server

import com.vitrinapos.data.Money
import com.vitrinapos.db.Payment

/** Páginas cortas del pago: el paso al banco, la práctica y los avisos. Sin nada de afuera (solo /reservas-app/pago.js). */
object PayHtml {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(title: String, body: String) = """<!doctype html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><title>${esc(title)}</title>
<style>
*{box-sizing:border-box}body{margin:0;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;background:#f1f4f8;color:#14202b}
.w{max-width:440px;margin:0 auto;min-height:100vh;background:#f1f4f8}
.bh{background:#1c3d6e;color:#fff;padding:15px 18px;font-weight:700;display:flex;justify-content:space-between;gap:10px}
.c{padding:22px 18px}.mut{color:#5b6b7b;font-size:14px}.amt{font-size:32px;font-weight:800;margin:4px 0 18px}
.note{background:#fff6dd;border:1.5px solid #f0d58a;color:#6b4f00;border-radius:12px;padding:12px 14px;font-size:14.5px;line-height:1.45;margin-bottom:18px}
button,.btn{display:block;width:100%;border:0;border-radius:12px;padding:15px;font-size:16.5px;font-weight:800;cursor:pointer;text-align:center;text-decoration:none;margin-bottom:10px;font-family:inherit}
.ok{background:#127a5c;color:#fff}.no{background:#fff;color:#b3261e;border:2px solid #e3b4b0}.go{background:#1c3d6e;color:#fff}
.spin{width:42px;height:42px;border:4px solid #cfd9e6;border-top-color:#1c3d6e;border-radius:50%;margin:40px auto 18px;animation:r 1s linear infinite}
@keyframes r{to{transform:rotate(360deg)}}.ctr{text-align:center}
.card{background:#fff;border-radius:18px;padding:20px 18px;margin:18px 14px;box-shadow:0 2px 10px rgba(20,32,43,.08)}
.card h1{font-size:21px;margin:0 0 2px}.save{display:flex;gap:12px;align-items:flex-start;background:#e2f3ee;border-radius:14px;padding:14px;margin:16px 0;cursor:pointer}
.save input{width:22px;height:22px;margin:1px 0 0;accent-color:#11796a;flex:none}.save b{display:block;font-size:15px}.save span{display:block;font-size:13px;color:#4b5b57;margin-top:3px;line-height:1.4}
.pay{background:#11796a;color:#fff}.lock{font-size:12.5px;color:#5b6b7b;text-align:center;line-height:1.45;margin:4px 6px 0}
select{width:100%;font-size:15.5px;padding:12px;border-radius:12px;border:1.5px solid #cfd9e6;margin-bottom:12px;background:#fff;font-family:inherit}
</style></head><body><div class="w">$body</div></body></html>"""

    /** Lleva al cliente a la página del banco con el formulario firmado (se envía solo; si no hay JavaScript, con el botón). */
    fun redirect(bank: String, action: String, fields: Map<String, String>): String {
        val inputs = fields.entries.joinToString("") { (k, v) -> """<input type="hidden" name="${esc(k)}" value="${esc(v)}">""" }
        return page("Pago seguro · $bank", """<div class="bh"><span>🔒 Pago seguro · ${esc(bank)}</span></div><div class="c ctr">
<div class="spin"></div><h2>Te llevamos a la página segura de ${esc(bank)}…</h2>
<p class="mut">Ahí escribes tu tarjeta. El negocio nunca ve tus datos. Al terminar vuelves solo a tu reserva.</p>
<form id="pago" method="post" action="${esc(action)}">$inputs<button class="go" type="submit">Continuar al pago</button></form>
<script src="/reservas-app/pago.js"></script></div>""")
    }

    /** Página de práctica: se ve como la del banco, pero no pide tarjeta ni cobra nada. */
    fun practice(business: String, p: Payment, currency: String, action: String) = page("Pago de práctica", """
<div class="bh"><span>🔒 Pago de práctica</span><span>${esc(business)}</span></div><div class="c">
<div class="mut">Pagando a <b>${esc(business)}</b> · ${esc(p.concept)}${if (p.usd > 0) " · con PayPal" else ""}</div>
<div class="amt">${esc(if (p.usd > 0) "US$" + String.format(java.util.Locale.US, "%,.2f", p.usd / 100.0) else Money.format(p.amount, currency))}</div>
${if (p.usd > 0) "<div class=\"mut\" style=\"margin:-12px 0 16px\">Equivale a ${esc(Money.format(p.amount, currency))}</div>" else ""}
<div class="note"><b>Modo práctica:</b> no se cobra nada y no hace falta tarjeta. Sirve para que el negocio pruebe las reservas con depósito
antes de conectar su cuenta del banco. Elige qué quieres que pase:</div>
<form method="post" action="${esc(action)}"><input type="hidden" name="r" value="ok"><button class="ok" type="submit">Simular pago aprobado</button></form>
<form method="post" action="${esc(action)}"><input type="hidden" name="r" value="no"><button class="no" type="submit">Simular tarjeta rechazada</button></form>
<form method="post" action="${esc(action.removeSuffix("/practica") + "/cancelado")}"><button class="btn" style="background:none;color:#5b6b7b" type="submit">Cancelar y volver</button></form>
</div>""")

    /**
     * Práctica genérica (pago del plan): simular aprobado o rechazado, sin tarjeta. Con [cards] (guardar la tarjeta para renovar)
     * se elige una tarjeta de prueba: cada una simula algo distinto al renovar (aprobada, fondos insuficientes, vencida).
     */
    fun practiceFor(to: String, concept: String, amount: String, action: String, cards: List<Pair<String, String>> = emptyList()) = page("Pago de práctica", """
<div class="bh"><span>🔒 Pago de práctica</span><span>${esc(to)}</span></div><div class="c">
<div class="mut">${esc(concept)}</div><div class="amt">${esc(amount)}</div>
<div class="note"><b>Modo práctica:</b> no se cobra nada y no hace falta tarjeta. Elige qué quieres que pase:</div>
<form method="post" action="${esc(action)}"><input type="hidden" name="r" value="ok">${if (cards.isEmpty()) "" else
    "<label class=\"mut\" for=\"tarjeta\">Tarjeta de prueba que se guarda</label><select id=\"tarjeta\" name=\"tarjeta\">" +
        cards.joinToString("") { (v, t) -> "<option value=\"${esc(v)}\">${esc(t)}</option>" } + "</select>"}<button class="ok" type="submit">Simular pago aprobado</button></form>
<form method="post" action="${esc(action)}"><input type="hidden" name="r" value="no"><button class="no" type="submit">Simular pago rechazado</button></form>
<form method="post" action="${esc(action.removeSuffix("/practica") + "/cancelado")}"><button class="btn" style="background:none;color:#5b6b7b" type="submit">Cancelar</button></form>
</div>""")

    /**
     * "Pagar tu plan" (Cobros 2): antes de ir al banco, la casilla "Guardar la tarjeta y renovar sola cada mes" (marcada).
     * Si el dueño la desmarca, se paga igual y no se guarda nada.
     */
    fun payPlan(concept: String, consent: String, paypal: Boolean, bank: String, action: String): String {
        // Lo que se ve es exactamente el texto que se guarda como consentimiento.
        val title = consent.substringBefore(". ")
        val lock = if (paypal) "🔒 Entras a tu cuenta de PayPal: Vitrina POS no ve tus datos. PayPal nos da una clave para volver a cobrar."
            else "🔒 Los números de tu tarjeta los recibe el banco (${bank.replaceFirstChar { it.uppercase() }}), no Vitrina POS. Nosotros solo guardamos una clave para volver a cobrar."
        return page("Pagar tu plan", """<div class="card"><h1>Pagar tu plan</h1><div class="mut">${esc(concept)}</div>
<form method="post" action="${esc(action)}">
<label class="save"><input type="checkbox" name="guardar" value="1" checked><div><b>${esc(title)}</b>
<span>${esc(consent.substringAfter(". "))}</span></div></label>
<button class="pay" type="submit">${if (paypal) "Pagar con PayPal" else "Pagar con tarjeta"}</button></form>
<p class="lock">${esc(lock)}</p></div>""")
    }

    /** "Cambiar tarjeta": guardar otra tarjeta para renovar, sin cobrar nada. */
    fun saveCard(old: String?, consent: String, practice: Boolean, action: String) = page("Cambiar tarjeta", """<div class="card"><h1>Cambiar tarjeta</h1>
<div class="mut">${esc(if (old != null) "Ahora renueva con tu $old. La nueva la reemplaza." else "Guarda una tarjeta para que tu plan se renueve solo.")} No se cobra nada ahora.</div>
<form method="post" action="${esc(action)}">
<label class="save"><input type="checkbox" name="acepto" value="1" checked><div><b>${esc(consent.substringBefore(". "))}</b>
<span>${esc(consent.substringAfter(". "))}</span></div></label>
<button class="pay" type="submit">Guardar la tarjeta</button></form>
<p class="lock">${esc(if (practice) "Modo práctica: no se pide tarjeta ni se cobra nada." else "🔒 Los números de tu tarjeta los recibe el banco (Azul), no Vitrina POS. Nosotros solo guardamos una clave para volver a cobrar.")}</p></div>""")

    /**
     * Membresías que se cobran solas (Cobros 2 · Parte B): la página del enlace que el negocio le manda al cliente por WhatsApp.
     * La casilla "Guardar mi tarjeta para renovar sola cada mes" va marcada; el texto que se ve es el que se guarda como consentimiento.
     * [payNow] = el botón de pagar la renovación ahora (con la tarjeta); [saveOnly] = guardar sin cobrar (Azul o práctica);
     * [paypal] = el botón de PayPal con su monto en dólares (vacío = no se ofrece).
     */
    fun memberCard(business: String, plan: String, price: String, client: String, next: String, consent: String, payNow: String?, saveOnly: Boolean,
        paypal: String, practice: Boolean, current: String, action: String) = page("Renovar sola · $business", """
<div class="bh"><span>🔒 ${esc(business)}</span></div><div class="card"><h1>Membresía ${esc(plan)}</h1>
<div class="mut">${esc(price)} al mes${if (client.isNotBlank()) " · " + esc(client) else ""}</div>
${if (next.isNotBlank()) "<div class=\"mut\" style=\"margin-top:4px\">${esc(next)}</div>" else ""}
${if (current.isNotBlank()) "<div class=\"note\" style=\"margin:14px 0 0\">${esc(current)}</div>" else ""}
<form method="post" action="${esc(action)}">
<label class="save"><input type="checkbox" name="guardar" value="1" checked><div><b>${esc(consent.substringBefore(". "))}</b>
<span>${esc(consent.substringAfter(". "))}</span></div></label>
${if (payNow != null) "<button class=\"pay\" type=\"submit\" name=\"accion\" value=\"pagar\">${esc(payNow)}</button>" else ""}
${if (saveOnly) "<button class=\"btn\" style=\"background:#fff;color:#11796a;border:2px solid #9fd3c7\" type=\"submit\" name=\"accion\" value=\"guardar\">Solo guardar mi tarjeta<span style=\"display:block;font-size:13px;font-weight:600;margin-top:2px\">hoy no se cobra nada</span></button>" else ""}
${if (paypal.isNotBlank()) "<button class=\"btn go\" type=\"submit\" name=\"accion\" value=\"paypal\">${esc(paypal)}</button>" else ""}
</form>
<p class="lock">🔒 Los números de tu tarjeta los recibe el banco, no el negocio ni Vitrina POS. Solo se guarda una clave del banco para volver a cobrar.</p>
${if (practice) "<p class=\"lock\" style=\"color:#8a6100\">Modo práctica: no se pide tarjeta ni se cobra nada.</p>" else ""}
</div>""")

    /** Resultado del pago del plan: aprobado o no, y que vuelva a la app. */
    fun result(ok: Boolean, title: String, message: String) = page(title, """<div class="c ctr">
<div style="width:76px;height:76px;border-radius:50%;margin:40px auto 16px;display:grid;place-items:center;font-size:38px;font-weight:800;color:#fff;background:${if (ok) "#127a5c" else "#c2412d"}">${if (ok) "✓" else "!"}</div>
<h2>${esc(title)}</h2><p class="mut" style="font-size:15.5px;line-height:1.5">${esc(message)}</p></div>""")

    /** Un aviso con el botón para volver a la reserva. */
    fun back(link: String, message: String) = page("Tu reserva", """<div class="c ctr"><h2 style="margin-top:40px">${esc(message)}</h2>
<a class="btn go" href="${esc(link)}">Volver a mi reserva</a></div>""")
}
