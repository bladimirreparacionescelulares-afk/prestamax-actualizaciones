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

    /** Práctica genérica (pago del plan): simular aprobado o rechazado, sin tarjeta. */
    fun practiceFor(to: String, concept: String, amount: String, action: String) = page("Pago de práctica", """
<div class="bh"><span>🔒 Pago de práctica</span><span>${esc(to)}</span></div><div class="c">
<div class="mut">${esc(concept)}</div><div class="amt">${esc(amount)}</div>
<div class="note"><b>Modo práctica:</b> no se cobra nada y no hace falta tarjeta. Elige qué quieres que pase:</div>
<form method="post" action="${esc(action)}"><input type="hidden" name="r" value="ok"><button class="ok" type="submit">Simular pago aprobado</button></form>
<form method="post" action="${esc(action)}"><input type="hidden" name="r" value="no"><button class="no" type="submit">Simular pago rechazado</button></form>
<form method="post" action="${esc(action.removeSuffix("/practica") + "/cancelado")}"><button class="btn" style="background:none;color:#5b6b7b" type="submit">Cancelar</button></form>
</div>""")

    /** Resultado del pago del plan: aprobado o no, y que vuelva a la app. */
    fun result(ok: Boolean, title: String, message: String) = page(title, """<div class="c ctr">
<div style="width:76px;height:76px;border-radius:50%;margin:40px auto 16px;display:grid;place-items:center;font-size:38px;font-weight:800;color:#fff;background:${if (ok) "#127a5c" else "#c2412d"}">${if (ok) "✓" else "!"}</div>
<h2>${esc(title)}</h2><p class="mut" style="font-size:15.5px;line-height:1.5">${esc(message)}</p></div>""")

    /** Un aviso con el botón para volver a la reserva. */
    fun back(link: String, message: String) = page("Tu reserva", """<div class="c ctr"><h2 style="margin-top:40px">${esc(message)}</h2>
<a class="btn go" href="${esc(link)}">Volver a mi reserva</a></div>""")
}
