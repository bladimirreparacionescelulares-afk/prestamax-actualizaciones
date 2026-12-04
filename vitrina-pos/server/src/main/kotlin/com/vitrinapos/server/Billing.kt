package com.vitrinapos.server

import com.vitrinapos.net.BillingView
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PaymentInfo
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.time.Instant
import java.time.ZonedDateTime

/** Ajustes de cobro del panel. */
@Serializable data class BillingSettings(val accounts: String = "", val graceDays: Int = 5, val reminders: Boolean = true, val azul: Boolean = false, val paypal: Boolean = false)

/** Pestaña Cobros del panel. */
@Serializable
data class AdminBilling(
    val paidMonth: Long, val paidMonthCount: Int, val dueMonth: Long, val dueMonthCount: Int, val inGrace: Int,
    val pending: List<PaymentInfo>, val recent: List<PaymentInfo>, val settings: BillingSettings,
)

/**
 * Cobro del servicio (2.8): cuánto paga cada negocio (plan + módulos extra), pagos por transferencia con comprobante
 * (se aprueban en el panel), que el pago extienda el plan solo, recibos y avisos de vencimiento por correo.
 * Tarjeta (Azul) y PayPal usan este mismo camino: al confirmarse el pago se llama a [approve].
 */
class Billing(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("cobros")
    private val control get() = s.control
    private val receipts get() = File(s.config.dataDir, "comprobantes").apply { mkdirs() }

    fun graceDays(): Int = control.setting("cobro.gracia")?.toIntOrNull()?.coerceIn(0, 60) ?: Rules.GRACE_DAYS
    fun accounts(): String = control.setting("cobro.cuentas").orEmpty()
    fun remindersOn(): Boolean = control.setting("cobro.avisos") != "0"
    fun azulOn(): Boolean = System.getenv("AZUL_MERCHANT_ID").isNullOrBlank().not()
    fun paypalOn(): Boolean = System.getenv("PAYPAL_CLIENT_ID").isNullOrBlank().not()

    fun settings() = BillingSettings(accounts(), graceDays(), remindersOn(), azulOn(), paypalOn())
    fun saveSettings(r: BillingSettings) {
        control.setSetting("cobro.cuentas", r.accounts.trim().take(1000))
        control.setSetting("cobro.gracia", r.graceDays.coerceIn(0, 60).toString())
        control.setSetting("cobro.avisos", if (r.reminders) "1" else "0")
    }

    /** Plan y extras activos (no incluidos en el plan) con su precio mensual. */
    private fun charges(business: Long): Triple<PlanInfo?, Long, List<Pair<String, Long>>> {
        val sub = control.subscription(business)
        val plan = sub?.let { control.plan(it.planId) }
        val extras = control.extraPrices(business).filter { (m, _) -> plan == null || m !in plan.modules }.toList()
        return Triple(plan, plan?.monthly ?: 0, extras)
    }

    /** Monto de [months] meses: el año usa el precio anual del plan (los extras también con 2 meses gratis). */
    fun amount(business: Long, months: Int): Long {
        val (plan, monthly, extras) = charges(business)
        val ex = extras.sumOf { it.second }
        return if (months == 12 && plan != null && plan.yearly > 0) plan.yearly + ex * 10 else (monthly + ex) * months
    }

    /** Hasta cuándo queda pagado: los meses se suman al final de lo pagado o de la prueba (lo que sea más tarde), o desde hoy. */
    fun newUntil(business: Long, months: Int, now: Long = System.currentTimeMillis()): Long {
        val sub = control.subscription(business)
        val base = maxOf(now, sub?.paidUntil ?: 0, sub?.trialUntil ?: 0)
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli(base), Tenants.ZONE).plusMonths(months.toLong()).toInstant().toEpochMilli()
    }

    fun view(business: Long): BillingView {
        val e = s.entitlements(business)
        val (plan, monthly, extras) = charges(business)
        val options = listOf(1, 3, 12).map { m ->
            val a = amount(business, m)
            PayOption(m, a, newUntil(business, m), saving = ((monthly + extras.sumOf { it.second }) * m - a).coerceAtLeast(0))
        }
        val methods = listOfNotNull("azul".takeIf { azulOn() }, "paypal".takeIf { paypalOn() }, "transferencia".takeIf { accounts().isNotBlank() })
        return BillingView(plan?.id.orEmpty(), plan?.name.orEmpty(), e.state, e.until, monthly + extras.sumOf { it.second }, monthly,
            extras.map { (m, p) -> (MODULE_NAMES[m] ?: m) to p }, options, methods, accounts(), graceDays(), control.paymentsOf(business))
    }

    /** El dueño manda el comprobante de una transferencia: queda por revisar y se te avisa por correo. */
    fun transfer(business: Long, months: Int, reference: String, image: ByteArray): PaymentInfo {
        if (months !in listOf(1, 3, 12)) throw ApiError(HttpStatusCode.BadRequest, "Elige 1, 3 o 12 meses")
        if (accounts().isBlank()) throw ApiError(HttpStatusCode.BadRequest, "El pago por transferencia no está disponible")
        if (image.size < 1_000 || image.size > 8 * 1024 * 1024) throw ApiError(HttpStatusCode.BadRequest, "Sube la foto del comprobante (hasta 8 MB)")
        val plan = control.subscription(business)?.planId.orEmpty()
        val name = "pago-" + Secure.token(12).filter { it.isLetterOrDigit() } + ".jpg"
        File(receipts, name).writeBytes(image)
        val id = control.addPayment(business, plan, months, amount(business, months), "transferencia", reference, name)
        val p = control.payment(id)!!
        notifyAdmin("Comprobante por revisar: ${p.businessName}", "${p.businessName} envió un comprobante de ${money(p.amount)} (${months(months)}).\nRevísalo en el panel → Cobros.")
        return p
    }

    fun receiptFile(id: Long): File? = control.paymentReceipt(id)?.let { File(receipts, File(it).name) }?.takeIf { it.exists() }

    /** Aprueba un pago: extiende el plan y le manda el recibo al dueño. Si ya estaba resuelto, no hace nada. */
    @Synchronized
    fun approve(id: Long, note: String = ""): PaymentInfo {
        val p = control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        if (p.state != "pendiente") return p
        val until = newUntil(p.businessId, p.months)
        if (!control.resolvePayment(id, true, note, until)) return control.payment(id)!!
        control.setPaidUntil(p.businessId, until)
        val done = control.payment(id)!!
        ownerEmail(p.businessId)?.let { to ->
            s.mailer.send(to, "Vitrina POS · Recibo de pago", """
                |¡Gracias! Recibimos tu pago.
                |
                |Negocio: ${p.businessName}
                |Plan: ${control.plan(p.plan)?.name ?: p.plan} · ${months(p.months)}
                |Monto: ${money(p.amount)} (ITBIS incluido)
                |Forma de pago: ${METHOD[p.method] ?: p.method}${if (p.reference.isNotBlank()) " · ref. ${p.reference}" else ""}
                |Pagado hasta: ${date(until)}
                |Recibo n.º ${p.id}
                |""".trimMargin())
        }
        log.info("Pago {} aprobado: negocio {} hasta {}", id, p.businessId, date(until))
        return done
    }

    fun reject(id: Long, note: String): PaymentInfo {
        val p = control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        if (!control.resolvePayment(id, false, note, null)) return p
        ownerEmail(p.businessId)?.let { to ->
            s.mailer.send(to, "Vitrina POS · No pudimos confirmar tu pago",
                "No pudimos confirmar el comprobante de ${money(p.amount)} de ${p.businessName}.\n${if (note.isNotBlank()) "Motivo: $note\n" else ""}Puedes enviar otro desde la app: Más → Trabajo en red → Pagar.")
        }
        return control.payment(id)!!
    }

    fun admin(now: Long = System.currentTimeMillis()): AdminBilling {
        val monthStart = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), Tenants.ZONE).withDayOfMonth(1).toLocalDate().atStartOfDay(Tenants.ZONE)
        val monthEnd = monthStart.plusMonths(1).toInstant().toEpochMilli()
        val (paid, count) = control.paidSince(monthStart.toInstant().toEpochMilli())
        var due = 0L; var dueCount = 0; var grace = 0
        for (b in control.allBusinesses()) {
            val sub = control.subscription(b.id) ?: continue
            val until = maxOf(sub.paidUntil ?: 0, sub.trialUntil ?: 0)
            if (until in now..monthEnd) { due += runCatching { amount(b.id, 1) }.getOrDefault(0); dueCount++ }
            if (Rules.state(sub, b.suspended, now, graceDays()) == PlanState.GRACE) grace++
        }
        return AdminBilling(paid, count, due, dueCount, grace, control.payments("pendiente"), control.payments(null, 30).filter { it.state != "pendiente" }, settings())
    }

    /**
     * Avisos de vencimiento (cada día): 7, 3 y 1 día antes, y el día que vence (con los días de gracia).
     * Cada aviso se manda una sola vez por fecha de vencimiento.
     */
    fun sendReminders(now: Long = System.currentTimeMillis()): Int {
        if (!remindersOn()) return 0
        var sent = 0
        for (b in control.allBusinesses()) {
            if (b.suspended) continue
            val sub = control.subscription(b.id) ?: continue
            val until = maxOf(sub.paidUntil ?: 0, sub.trialUntil ?: 0).takeIf { it > 0 } ?: continue
            val left = Math.ceil((until - now) / 86_400_000.0).toInt()
            val step = listOf(7, 3, 1, 0).firstOrNull { left in (if (it == 0) -graceDays()..0 else (if (it == 1) 1..1 else if (it == 3) 2..3 else 4..7)) } ?: continue
            if (!control.markReminder(b.id, until, step)) continue
            val to = ownerEmail(b.id) ?: continue
            val trial = (sub.paidUntil ?: 0) < until
            val what = if (trial) "Tu prueba gratis de Vitrina POS" else "Tu plan de Vitrina POS"
            val subject = if (step == 0) "$what venció" else "$what vence en $left ${if (left == 1) "día" else "días"}"
            val body = if (step == 0)
                "$what de ${b.name} venció el ${date(until)}. Puedes seguir vendiendo ${graceDays()} días más; después solo podrás consultar.\nPaga desde la app: Más → Trabajo en red → Pagar (${money(runCatching { amount(b.id, 1) }.getOrDefault(0))} al mes)."
            else "$what de ${b.name} vence el ${date(until)}.\nPaga desde la app para seguir sin cortes: Más → Trabajo en red → Pagar (${money(runCatching { amount(b.id, 1) }.getOrDefault(0))} al mes)."
            if (s.mailer.send(to, "Vitrina POS · $subject", body)) sent++
        }
        if (sent > 0) log.info("Avisos de vencimiento enviados: {}", sent)
        return sent
    }

    private fun ownerEmail(business: Long): String? = control.business(business)?.let { control.account(it.accountId)?.email }

    private fun notifyAdmin(subject: String, text: String) {
        val to = control.setting(Monitor.EMAIL_KEY)?.takeIf { it.isNotBlank() } ?: return
        s.mailer.send(to, "Vitrina POS · $subject", text)
    }

    companion object {
        val MODULE_NAMES = mapOf("inventario" to "Inventario", "taller" to "Taller", "imei" to "IMEI y serie", "variantes" to "Variantes",
            "cotizaciones" to "Cotizaciones", "etiquetas" to "Etiquetas", "facturacion" to "Facturación electrónica", "actividad" to "Actividad",
            "multiequipo" to "Varios equipos", "spa" to "Centro de masajes", "carwash" to "Lavadero")
        val METHOD = mapOf("transferencia" to "Transferencia o depósito", "azul" to "Tarjeta (Azul)", "paypal" to "PayPal", "manual" to "Registrado en el panel")
        fun money(c: Long) = "RD$ " + String.format(java.util.Locale.US, "%,.2f", c / 100.0)
        fun months(m: Int) = if (m == 12) "1 año" else if (m == 1) "1 mes" else "$m meses"
        fun date(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", java.util.Locale.forLanguageTag("es-DO"))
            .format(Instant.ofEpochMilli(ms).atZone(Tenants.ZONE))
    }
}
