package com.vitrinapos.server

import com.vitrinapos.net.BillingView
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PaymentInfo
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import com.vitrinapos.data.Payments
import com.vitrinapos.net.PlanPayStart
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.io.File
import java.time.Instant
import java.time.ZonedDateTime

/** Ajustes de cobro del panel. */
@Serializable data class BillingSettings(
    val accounts: String = "", val graceDays: Int = 5, val reminders: Boolean = true,
    /** Claves puestas en el servidor (con vitrina-cobros): Azul, PayPal y CardNET. */
    val azul: Boolean = false, val paypal: Boolean = false, val cardnet: Boolean = false,
    /** Cobrar con tarjeta y con qué (AZUL, CARDNET o PRACTICE); PayPal encendido; tasa (centavos de RD$ por US$1); práctica. */
    val card: Boolean = true, val cardProvider: String = "AZUL", val paypalOn: Boolean = true, val rate: Long = 0, val practice: Boolean = false,
    /** Tasa del dólar automática: "Actualizarla sola cada día", "De dónde" y "Margen" (null = no cambia: un panel de antes no los manda). */
    val rateAuto: Boolean? = null, val rateSource: String? = null, val rateMargin: Int? = null,
)

/** Pestaña Cobros del panel. */
@Serializable
data class AdminBilling(
    val paidMonth: Long, val paidMonthCount: Int, val dueMonth: Long, val dueMonthCount: Int, val inGrace: Int,
    val pending: List<PaymentInfo>, val recent: List<PaymentInfo>, val settings: BillingSettings,
    /** Pagos en línea sin terminar, cancelados o de práctica de los últimos días (para verificarlos con el banco o aprobarlos a mano). */
    val online: List<PaymentInfo> = emptyList(),
    /** Renovaciones automáticas (Cobros 2). */
    val auto: AutoAdmin? = null,
    /** La tasa del dólar automática (lo leído, el aviso de un salto y los últimos días). */
    val tasa: TasaAdmin? = null,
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
    /** Variables del servidor (las pone vitrina-cobros); se cambia en las pruebas. */
    var env: (String) -> String? = { System.getenv(it) }
    private fun e(k: String) = env(k)?.trim()?.takeIf { it.isNotEmpty() }

    /** Claves de Vitrina POS (no las de los negocios) para cobrar los planes. */
    fun platformCreds(provider: String): PayCreds? = when (provider) {
        Payments.AZUL -> e("AZUL_MERCHANT_ID")?.let { id -> e("AZUL_AUTH_KEY")?.let { key ->
            PayCreds(provider, if (e("AZUL_ENV").equals("REAL", true)) PayEngine.REAL else PayEngine.TEST,
                mapOf("merchantId" to id, "merchantName" to (e("AZUL_MERCHANT_NAME") ?: "VITRINA POS"), "authKey" to key)) } }
        Payments.CARDNET -> e("CARDNET_MERCHANT_NUMBER")?.let { n -> e("CARDNET_TERMINAL")?.let { t ->
            PayCreds(provider, if (e("CARDNET_ENV").equals("REAL", true)) PayEngine.REAL else PayEngine.TEST,
                mapOf("merchantNumber" to n, "merchantTerminal" to t, "merchantType" to (e("CARDNET_MCC") ?: "7372"), "merchantName" to (e("CARDNET_NAME") ?: "VITRINA POS"))) } }
        else -> null
    }
    private fun paypalCreds(): Pair<String, String>? = e("PAYPAL_CLIENT_ID")?.let { id -> e("PAYPAL_SECRET")?.let { id to it } }
    private fun paypalLive() = e("PAYPAL_ENV").equals("live", true)

    fun azulOn(): Boolean = platformCreds(Payments.AZUL) != null
    fun cardnetOn(): Boolean = platformCreds(Payments.CARDNET) != null
    fun paypalOn(): Boolean = paypalCreds() != null
    private fun flag(k: String, def: Boolean) = control.setting(k)?.let { it == "1" } ?: def
    fun rate(): Long = control.setting("cobro.tasa")?.toLongOrNull()?.coerceAtLeast(0) ?: 0
    fun practiceOn() = flag("cobro.practica", false)
    fun cardProvider(): String = control.setting("cobro.tarjetaProv")?.takeIf { it in Payments.providers } ?: Payments.AZUL

    /** ¿Se puede cobrar con tarjeta ahora? (el proveedor elegido tiene claves, o es la práctica encendida). */
    fun cardReady() = flag("cobro.tarjeta", true) && cardProvider().let { if (it == Payments.PRACTICE) practiceOn() else platformCreds(it) != null }
    private fun paypalReady() = flag("cobro.paypal", true) && rate() > 0 && (paypalOn() || practiceOn())

    fun settings() = BillingSettings(accounts(), graceDays(), remindersOn(), azulOn(), paypalOn(), cardnetOn(),
        flag("cobro.tarjeta", true), cardProvider(), flag("cobro.paypal", true), rate(), practiceOn(), s.tasa.auto(), s.tasa.source(), s.tasa.margin())
    fun saveSettings(r: BillingSettings) {
        control.setSetting("cobro.cuentas", r.accounts.trim().take(1000))
        control.setSetting("cobro.gracia", r.graceDays.coerceIn(0, 60).toString())
        control.setSetting("cobro.avisos", if (r.reminders) "1" else "0")
        control.setSetting("cobro.tarjeta", if (r.card) "1" else "0")
        control.setSetting("cobro.tarjetaProv", r.cardProvider.takeIf { it in Payments.providers } ?: Payments.AZUL)
        control.setSetting("cobro.paypal", if (r.paypalOn) "1" else "0")
        // Con la tasa sola, la pone la nube cada mañana: lo que trae el formulario (la de cuando se abrió) no la pisa.
        if (!(r.rateAuto ?: s.tasa.auto())) control.setSetting("cobro.tasa", r.rate.coerceIn(0, 100_000_00).toString())
        control.setSetting("cobro.practica", if (r.practice) "1" else "0")
    }

    /** Lo que cuesta en dólares (centavos) con la tasa del panel. */
    fun usd(amount: Long): Long = rate().let { r -> if (r <= 0) 0 else Math.round(amount * 100.0 / r) }

    /** Plan y extras activos (no incluidos en el plan) con su precio mensual. [planId]: otro plan (al cambiar de plan). */
    private fun charges(business: Long, planId: String? = null): Triple<PlanInfo?, Long, List<Pair<String, Long>>> {
        val sub = control.subscription(business)
        val plan = (planId ?: sub?.planId)?.let { control.plan(it) }
        val extras = control.extraPrices(business).filter { (m, _) -> plan == null || m !in plan.modules }.toList()
        return Triple(plan, plan?.monthly ?: 0, extras)
    }

    /** Monto de [months] meses: el año usa el precio anual del plan (los extras también con 2 meses gratis). */
    fun amount(business: Long, months: Int, planId: String? = null): Long {
        val (plan, monthly, extras) = charges(business, planId)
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
            PayOption(m, a, newUntil(business, m), saving = ((monthly + extras.sumOf { it.second }) * m - a).coerceAtLeast(0), usd = usd(a))
        }
        val auto = s.autoRenew
        return BillingView(plan?.id.orEmpty(), plan?.name.orEmpty(), e.state, e.until, monthly + extras.sumOf { it.second }, monthly,
            extras.map { (m, p) -> (MODULE_NAMES[m] ?: m) to p }, options, methods(), accounts(), graceDays(), control.paymentsOf(business),
            if (paypalReady()) rate() else 0, Payments.providerName(cardProvider()),
            autoRenew = runCatching { auto.info(business) }.getOrNull(), autoAvailable = canSaveCard() || canSavePaypal(),
            cardChange = if (canChangeCardFree()) "sin-cobro" else "proximo-pago", entitlements = e)
    }

    // ---------- Guardar la tarjeta para renovar solo (Cobros 2) ----------

    /** ¿Al pagar con tarjeta se puede ofrecer "Guardar la tarjeta y renovar sola"? (Azul con el API para cobrar después, o la práctica). CardNET no guarda tarjetas. */
    fun canSaveCard(): Boolean = s.autoRenew.on() && cardReady() && when (cardProvider()) {
        Payments.AZUL -> s.autoRenew.ready(Payments.AZUL)
        Payments.PRACTICE -> practiceOn()
        else -> false
    }
    fun canSavePaypal(): Boolean = s.autoRenew.on() && paypalReady() && (s.autoRenew.ready(Payments.PAYPAL) || practiceOn())
    /** "Cambiar tarjeta" sin cobrar nada: Azul (guardar sin venta) o la práctica. */
    fun canChangeCardFree(): Boolean = canSaveCard()

    private fun offerSave(p: PaymentInfo): Boolean = p.state == "en_linea" && when (p.method) {
        "tarjeta-azul" -> canSaveCard()
        "paypal" -> canSavePaypal() && paypalOn()
        "practica" -> s.autoRenew.on() && practiceOn()
        else -> false
    }

    fun paypalKeysOrNull(): PayEngine.PaypalKeys? = paypalCreds()?.let { (id, secret) -> PayEngine.PaypalKeys(id, secret, paypalLive()) }

    fun methods(): List<String> = listOfNotNull("tarjeta".takeIf { cardReady() }, "paypal".takeIf { paypalReady() }, "transferencia".takeIf { accounts().isNotBlank() })

    // ---------- Pago del plan en línea: tarjeta (Azul o CardNET), PayPal (en dólares) o práctica ----------

    private fun sign(text: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(s.config.tokenSecret, "HmacSHA256"))
        return mac.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
    private fun token(id: Long) = "$id.${sign("pago-plan|$id")}"
    private fun paymentOf(token: String): PaymentInfo {
        val id = token.substringBefore('.').toLongOrNull()
        if (id == null || !Secure.same(token.substringAfter('.'), sign("pago-plan|$id"))) throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        return control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
    }

    /**
     * El dueño toca "Pagar": se crea el pago y se devuelve la página que lo lleva al banco o a PayPal.
     * [change]: un cambio de plan ([PlanChanges]): se cobra lo que dice la cotización y el pago queda con el plan nuevo.
     */
    fun startOnline(business: Long, months: Int, method: String, origin: String, change: com.vitrinapos.net.PlanQuote? = null): PlanPayStart {
        if (months !in listOf(1, 3, 12)) throw ApiError(HttpStatusCode.BadRequest, "Elige 1, 3 o 12 meses")
        if (method !in methods() || method == "transferencia") throw ApiError(HttpStatusCode.BadRequest, "Esa forma de pago no está disponible ahora")
        Suspension.checkCanPay(control, business)
        val amount = change?.toPay ?: amount(business, months)
        if (amount <= 0) throw ApiError(HttpStatusCode.BadRequest, "Tu plan no tiene precio: escríbenos")
        val plan = change?.plan ?: control.subscription(business)?.planId.orEmpty()
        val how = when {
            method == "paypal" -> if (paypalOn()) "paypal" else "practica"
            cardProvider() == Payments.PRACTICE -> "practica"
            else -> "tarjeta-" + cardProvider().lowercase()
        }
        val id = control.addOnlinePayment(business, plan, months, amount, how, s.pay.newOrder(), if (method == "paypal") usd(amount) else 0)
        if (change != null) s.planChanges.markPayment(id, change)
        return PlanPayStart("$origin/v1/pago-plan/${token(id)}", id)
    }

    /** Resultado de abrir la página de pago: HTML o una dirección a la que ir (PayPal). */
    class Page(val html: String? = null, val redirect: String? = null)

    fun page(tok: String, origin: String, ip: String): Page {
        val p = paymentOf(tok)
        if (p.state != "en_linea") return Page(resultPage(p))
        // Primero la página "Pagar tu plan" con la casilla "Guardar la tarjeta y renovar sola" (marcada). Al tocar Pagar se sigue en [go].
        if (offerSave(p)) {
            val paypal = p.method == "paypal" || (p.method == "practica" && p.usd > 0)
            val bank = when (p.method) { "tarjeta-azul" -> "Azul"; "paypal" -> "PayPal"; else -> "práctica" }
            return Page(PayHtml.payPlan("Plan ${control.plan(p.plan)?.name ?: p.plan} · ${months(p.months)} · " + (if (p.usd > 0) usdText(p.usd) + " (" + money(p.amount) + ")" else money(p.amount)),
                if (paypal) AutoRenew.consentTextPaypal(p.months) else AutoRenew.consentText(p.months), paypal, bank, "/v1/pago-plan/$tok/ir"))
        }
        return proceed(p, tok, origin, ip, false)
    }

    /** El dueño tocó Pagar en la página del plan: se anota si pidió guardar la tarjeta (con su IP y el texto que vio) y se sigue al banco. */
    fun go(tok: String, origin: String, ip: String, save: Boolean): Page {
        val p = paymentOf(tok)
        if (p.state != "en_linea") return Page(resultPage(p))
        val keep = save && offerSave(p)
        val paypal = p.method == "paypal" || (p.method == "practica" && p.usd > 0)
        control.setPaymentSave(p.id, keep, ip, if (!keep) "" else if (paypal) AutoRenew.consentTextPaypal(p.months) else AutoRenew.consentText(p.months))
        return proceed(p, tok, origin, ip, keep)
    }

    private fun proceed(p: PaymentInfo, tok: String, origin: String, ip: String, save: Boolean): Page {
        val back = "$origin/v1/pago-plan/$tok"
        val who = control.business(p.businessId)?.name.orEmpty()
        val concept = "Plan ${control.plan(p.plan)?.name ?: p.plan} · ${months(p.months)}"
        return when (p.method) {
            "practica" -> Page(PayHtml.practiceFor("Vitrina POS", "$concept · $who", if (p.usd > 0) usdText(p.usd) + " (" + money(p.amount) + ")" else money(p.amount), "$back/practica",
                cards = if (save && p.usd == 0L) AutoRenew.PRACTICE_CARDS else emptyList()))
            "tarjeta-azul" -> {
                val c = platformCreds(Payments.AZUL) ?: throw ApiError(HttpStatusCode.Gone, "El pago con tarjeta no está disponible ahora")
                Page(PayHtml.redirect("Azul", PayEngine.azulPage(c.env), PayEngine.azulForm(c, p.order, p.amount, "$back/aprobado", "$back/rechazado", "$back/cancelado", save)))
            }
            "tarjeta-cardnet" -> {
                val c = platformCreds(Payments.CARDNET) ?: throw ApiError(HttpStatusCode.Gone, "El pago con tarjeta no está disponible ahora")
                val (session, sk) = s.pay.cardnetSession(c, p.order, p.amount, "$back/vuelta", "$back/cancelado", ip)
                control.setPaymentSession(p.id, "$session|$sk")
                Page(PayHtml.redirect("CardNET", PayEngine.cardnetBase(c.env) + "/authorize", linkedMapOf("SESSION" to session)))
            }
            "paypal" -> {
                val (orderId, approve) = s.pay.paypalCreate(paypalKeys(), p.order, p.usd, "$concept · $who", "$back/vuelta", "$back/cancelado", vault = save)
                control.setPaymentSession(p.id, orderId)
                Page(redirect = approve)
            }
            else -> Page(resultPage(p))
        }
    }

    /** El cliente vuelve del banco o de PayPal: se revisa la respuesta y, si pagó, el plan se extiende al momento. */
    fun back(tok: String, res: String, params: Map<String, String>): String {
        val p = paymentOf(tok)
        // Un pago cancelado todavía puede recibir una aprobación comprobada (el banco cobró aunque la vuelta falló).
        if (p.state != "en_linea" && p.state != "cancelado") return resultPage(p)
        val o: PayOutcome? = when {
            p.method == "practica" -> if (res == "cancelado") PayOutcome(Payments.DECLINED, message = "Cancelaste el pago")
                else if (!practiceOn()) PayOutcome(Payments.DECLINED, message = "La práctica está apagada")
                else if (params["r"] == "ok") {
                    // Práctica con "guardar la tarjeta": se guarda una clave simulada de la tarjeta de prueba elegida.
                    val v = if (control.paymentSave(p.id) != null) (if (p.usd > 0) VaultCard("PRUEBA-PP-" + Secure.code(10), "PayPal", "(práctica)", "") else AutoRenew.practiceVault(params["tarjeta"].orEmpty())) else null
                    PayOutcome(Payments.APPROVED, "PR" + Secure.digits(4), if (p.usd > 0) "PayPal (práctica)" else v?.let { "Visa ••${it.last4}" } ?: "Visa ••1111", "PRACTICA", vault = v)
                }
                else PayOutcome(Payments.DECLINED, message = "Fondos insuficientes (práctica)")
            // Volvió por "cancelar": se le pregunta al banco por si igual se cobró (Azul no tiene consulta).
            res == "cancelado" -> gatewayStatus(p)?.takeIf { it.status == Payments.APPROVED } ?: PayOutcome(Payments.DECLINED, message = "Cancelaste el pago")
            p.method == "tarjeta-azul" -> platformCreds(Payments.AZUL)?.let { PayEngine.azulCheck(it, params, p.order, p.amount) }
            p.method == "tarjeta-cardnet" -> gatewayStatus(p)
            p.method == "paypal" -> {
                val orderId = control.paymentSession(p.id)
                if (orderId.isBlank() || params["token"]?.let { it != orderId } == true) PayOutcome(Payments.DECLINED, message = "La respuesta de PayPal no corresponde a este pago", verified = false)
                else paypalCapture(orderId, p.usd)
            }
            else -> null
        }?.takeIf { it.verified }
        if (o == null) return PayHtml.result(false, "No pudimos confirmar el pago", "Si te cobraron, escríbenos con la hora del pago y lo revisamos.")
        // Ya cancelado, solo cuenta una aprobación; "todavía no se completó" deja el pago abierto para la revisión de fondo.
        if ((p.state == "cancelado" && o.status != Payments.APPROVED) || o.status == Payments.PENDING) return resultPage(p)
        settle(p, o)
        return resultPage(control.payment(p.id)!!)
    }

    /**
     * Anota lo que dijo el banco de un pago del plan. La práctica nunca extiende el plan (queda como 'practica').
     * La aprobación es una sola vez por pago: [ControlStore.onlineApproved] y [approve] solo cambian un pago que no se había resuelto.
     */
    private fun settle(p: PaymentInfo, o: PayOutcome) {
        if (o.status == Payments.APPROVED) {
            if (p.method == "practica") { if (control.onlinePractice(p.id, o.card, o.ref)) keepCard(p, o); return }
            if (control.onlineApproved(p.id, o.card, o.ref.ifBlank { o.authCode })) {
                keepCard(p, o)
                approve(p.id, "Pagado en línea" + (if (o.authCode.isNotBlank()) " · autorización ${o.authCode}" else ""))
            }
        } else control.onlineFailed(p.id, o.message)
    }

    /** Si el dueño dejó marcada "Guardar la tarjeta", se guarda la clave que devolvió el banco (nunca el número). */
    private fun keepCard(p: PaymentInfo, o: PayOutcome) {
        if (o.vault != null) runCatching { s.autoRenew.saveFromPayment(p.id, o) }.onFailure { log.error("No se pudo guardar la tarjeta del pago {}", p.id, it) }
    }

    /** Pregunta al banco cómo terminó un pago del plan (CardNET o PayPal; sin cobrar nada). null = no se pudo saber o no hay consulta (Azul). */
    private fun gatewayStatus(p: PaymentInfo): PayOutcome? = runCatching {
        when (p.method) {
            "tarjeta-cardnet" -> {
                val c = platformCreds(Payments.CARDNET) ?: return null
                val (session, sk) = control.paymentSession(p.id).split('|').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
                if (session.isBlank()) PayOutcome(Payments.EXPIRED, message = "No llegó a la página del banco") else s.pay.cardnetResult(c, session, sk)
            }
            "paypal" -> {
                val orderId = control.paymentSession(p.id)
                if (orderId.isBlank()) PayOutcome(Payments.EXPIRED, message = "No llegó a PayPal") else s.pay.paypalOrder(paypalKeys(), orderId, p.usd)
            }
            else -> null
        }
    }.getOrNull()

    /**
     * Revisión de fondo (cada 15 minutos y al arrancar): los pagos en línea que el cliente no terminó de ver (cerró la pestaña,
     * falló la consulta, PayPal tardó) se le preguntan al banco y, si se cobraron, el plan se extiende una sola vez.
     * Los que el banco ya aprobó pero no se aplicaron (se cortó entre los dos pasos) se aplican. Azul no tiene consulta:
     * quedan en el panel para revisarlos a mano. Devuelve cuántos pagos se aprobaron.
     */
    fun reconcile(now: Long = System.currentTimeMillis()): Int {
        var approved = 0
        for (p in control.onlineToCheck(now - 7 * 86_400_000L, now - 48 * 3_600_000L)) {
            runCatching { if (reconcileOne(p, now)) approved++ }.onFailure { log.warn("No se pudo revisar el pago {}: {}", p.id, it.message) }
        }
        if (approved > 0) log.info("Revisión de pagos en línea: {} aprobados", approved)
        return approved
    }

    /** Revisa un pago con el banco. Devuelve si quedó aprobado en esta revisión. */
    private fun reconcileOne(p: PaymentInfo, now: Long): Boolean {
        if (p.state == "pendiente") {
            if (p.method !in ONLINE) return false
            return approve(p.id, "Pagado en línea (confirmado por el banco)").state == "aprobado"
        }
        if (p.method == "practica") {
            // La práctica que nadie terminó se cierra a la hora.
            if (p.state == "en_linea" && now - p.at > 3_600_000L) control.onlineFailed(p.id, "No se completó (práctica)")
            return false
        }
        val o = gatewayStatus(p) ?: return false
        if (o.status == Payments.APPROVED) {
            if (!control.onlineApproved(p.id, o.card, o.ref.ifBlank { o.authCode })) return false
            keepCard(p, o)
            return approve(p.id, "Pagado en línea · confirmado por la revisión" + (if (o.authCode.isNotBlank()) " · autorización ${o.authCode}" else "")).state == "aprobado"
        }
        // El banco dice que no se cobró: se cierra (después de una hora, por si el cliente todavía está en la página del banco).
        if (p.state == "en_linea" && now - p.at > 3_600_000L) control.onlineFailed(p.id, o.message.ifBlank { "No se completó" })
        return false
    }

    /** El panel pide revisar ahora con el banco un pago en línea. */
    fun verify(id: Long): PaymentInfo {
        val p = control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        if (p.method !in ONLINE || p.state !in setOf("en_linea", "cancelado", "pendiente")) throw ApiError(HttpStatusCode.Conflict, "Ese pago no se revisa con el banco")
        if (p.method == "tarjeta-azul" && p.state != "pendiente")
            throw ApiError(HttpStatusCode.Conflict, "Azul no permite consultar el pago: revísalo en su portal y, si se cobró, apruébalo aquí")
        reconcileOne(p, System.currentTimeMillis())
        return control.payment(id)!!
    }

    private fun resultPage(p: PaymentInfo): String = when (p.state) {
        "aprobado" -> PayHtml.result(true, "¡Pago recibido!", (if (Suspension.reactivated(p.note)) "Tu negocio se reactivó y está pagado hasta el " else "Tu plan quedó pagado hasta el ") + "${p.until?.let { date(it) }.orEmpty()}. " +
            "Te llegó el recibo por correo. Ya puedes cerrar esta página y volver a Vitrina POS.")
        "en_linea" -> PayHtml.result(false, "Este pago no terminó", "Vuelve a Vitrina POS y toca Pagar otra vez.")
        "practica" -> PayHtml.result(true, "Pago de práctica aprobado", "Era una prueba: no se cobró nada y tu plan no cambió.")
        else -> PayHtml.result(false, "Tu pago no pasó", (p.note.ifBlank { "El banco no aprobó el pago" }) + ". Vuelve a Vitrina POS e inténtalo otra vez o con otra forma de pago.")
    }

    /** Claves de PayPal de Vitrina POS para cobrar los planes. */
    private fun paypalKeys(): PayEngine.PaypalKeys = paypalCreds()?.let { (id, secret) -> PayEngine.PaypalKeys(id, secret, paypalLive()) }
        ?: throw ApiError(HttpStatusCode.Gone, "PayPal no está disponible ahora")
    fun paypalCreate(order: String, usd: Long, description: String, returnUrl: String, cancelUrl: String) =
        s.pay.paypalCreate(paypalKeys(), order, usd, description, returnUrl, cancelUrl)
    fun paypalCapture(orderId: String, usd: Long) = s.pay.paypalCapture(paypalKeys(), orderId, usd)

    // ---------- Cambiar la tarjeta guardada sin cobrar (Azul "guardar sin venta" o práctica) ----------

    private fun cardTok(business: Long, exp: Long) = "$business.$exp.${sign("tarjeta-plan|$business|$exp")}"
    private fun cardTokBusiness(tok: String, now: Long = System.currentTimeMillis()): Long {
        val parts = tok.split('.')
        val biz = parts.getOrNull(0)?.toLongOrNull(); val exp = parts.getOrNull(1)?.toLongOrNull()
        if (parts.size != 3 || biz == null || exp == null || !Secure.same(parts[2], sign("tarjeta-plan|$biz|$exp")))
            throw ApiError(HttpStatusCode.NotFound, "Ese enlace no existe")
        if (exp < now) throw ApiError(HttpStatusCode.Gone, "Este enlace venció: vuelve a Vitrina POS y toca Cambiar tarjeta otra vez")
        return biz
    }

    /** "Cambiar tarjeta": devuelve la página para guardar otra tarjeta (vale 1 hora). */
    fun startCardChange(business: Long, origin: String): PlanPayStart {
        if (!canChangeCardFree()) throw ApiError(HttpStatusCode.Conflict, "Para cambiar la tarjeta, paga tu próximo mes con la tarjeta nueva y deja marcada la casilla «Guardar la tarjeta»")
        return PlanPayStart("$origin/v1/tarjeta-plan/${cardTok(business, System.currentTimeMillis() + 3_600_000L)}", 0)
    }

    private fun renewMonths(business: Long) = control.savedCard(business)?.months
        ?: control.paymentsOf(business).firstOrNull { it.state == "aprobado" }?.months?.let { if (it == 12) 12 else 1 } ?: 1

    fun cardPage(tok: String): String {
        val biz = cardTokBusiness(tok)
        val m = renewMonths(biz)
        val old = control.savedCard(biz)?.let { AutoRenew.label(it.brand, it.last4) }
        return PayHtml.saveCard(old, AutoRenew.consentText(m), cardProvider() == Payments.PRACTICE, "/v1/tarjeta-plan/$tok/ir")
    }

    /** El dueño aceptó: se anota su consentimiento (IP y hora) y se va a guardar la tarjeta (al banco o a la práctica). */
    fun cardGo(tok: String, origin: String, ip: String, accepted: Boolean): String {
        val biz = cardTokBusiness(tok)
        if (!accepted) return PayHtml.result(false, "No se guardó la tarjeta", "Para guardarla hay que marcar la casilla. Vuelve a Vitrina POS y toca Cambiar tarjeta otra vez.")
        if (!canChangeCardFree()) throw ApiError(HttpStatusCode.Gone, "Guardar la tarjeta no está disponible ahora")
        control.setSetting("tarjeta.acepto.$biz", "${tok.split('.')[1]}|${ip.take(60)}|${System.currentTimeMillis()}")
        val back = "$origin/v1/tarjeta-plan/$tok"
        return when (cardProvider()) {
            Payments.AZUL -> {
                val c = platformCreds(Payments.AZUL) ?: throw ApiError(HttpStatusCode.Gone, "El pago con tarjeta no está disponible ahora")
                PayHtml.redirect("Azul", PayEngine.azulTokenPage(c.env), PayEngine.azulTokenForm(c, "$back/aprobado", "$back/rechazado", "$back/cancelado"))
            }
            else -> PayHtml.practiceFor("Vitrina POS", "Guardar una tarjeta nueva · no se cobra nada", "RD$ 0.00", "$back/practica", cards = AutoRenew.PRACTICE_CARDS)
        }
    }

    /** Vuelta del banco (o de la práctica) al guardar la tarjeta. */
    fun cardBack(tok: String, res: String, params: Map<String, String>): String {
        val biz = cardTokBusiness(tok, System.currentTimeMillis() - 3_600_000L)
        val consent = control.setting("tarjeta.acepto.$biz")?.split('|')?.takeIf { it.size == 3 && it[0] == tok.split('.')[1] }
            ?: return PayHtml.result(false, "No se guardó la tarjeta", "Vuelve a Vitrina POS y toca Cambiar tarjeta otra vez.")
        val o: PayOutcome = when {
            res == "cancelado" -> return PayHtml.result(false, "No se cambió la tarjeta", "Cancelaste. Tu tarjeta guardada sigue igual.")
            res == "practica" && cardProvider() == Payments.PRACTICE && practiceOn() ->
                if (params["r"] == "ok") PayOutcome(Payments.APPROVED, vault = AutoRenew.practiceVault(params["tarjeta"].orEmpty()))
                else PayOutcome(Payments.DECLINED, message = "La tarjeta no se pudo guardar (práctica)")
            res == "aprobado" || res == "rechazado" -> platformCreds(Payments.AZUL)?.let { PayEngine.azulTokenCheck(it, params) }
                ?: PayOutcome(Payments.DECLINED, message = "Azul no está disponible", verified = false)
            else -> PayOutcome(Payments.DECLINED, message = "Respuesta desconocida", verified = false)
        }
        if (!o.verified) return PayHtml.result(false, "No pudimos confirmar la tarjeta", "Vuelve a Vitrina POS e inténtalo otra vez.")
        val v = o.vault
        if (o.status != Payments.APPROVED || v == null) return PayHtml.result(false, "No se guardó la tarjeta", o.message.ifBlank { "El banco no la aceptó" } + ". Tu tarjeta guardada sigue igual.")
        val provider = if (cardProvider() == Payments.PRACTICE) Payments.PRACTICE else Payments.AZUL
        s.autoRenew.store(biz, provider, v, renewMonths(biz), consent[1], AutoRenew.consentText(renewMonths(biz)), consent[2].toLongOrNull() ?: System.currentTimeMillis())
        control.setSetting("tarjeta.acepto.$biz", "")
        return PayHtml.result(true, "Tarjeta guardada", "Desde ahora tu plan se renueva con tu ${AutoRenew.label(v.brand, v.last4)}. No se cobró nada. Ya puedes volver a Vitrina POS.")
    }

    /** El dueño manda el comprobante de una transferencia: queda por revisar y se te avisa por correo. */
    fun transfer(business: Long, months: Int, reference: String, image: ByteArray, change: com.vitrinapos.net.PlanQuote? = null): PaymentInfo {
        if (months !in listOf(1, 3, 12)) throw ApiError(HttpStatusCode.BadRequest, "Elige 1, 3 o 12 meses")
        if (accounts().isBlank()) throw ApiError(HttpStatusCode.BadRequest, "El pago por transferencia no está disponible")
        Suspension.checkCanPay(control, business)
        if (image.size < 1_000 || image.size > 8 * 1024 * 1024) throw ApiError(HttpStatusCode.BadRequest, "Sube la foto del comprobante (hasta 8 MB)")
        // Solo una foto (o PDF) de verdad: se mira el contenido (seguridad, fase 1).
        if (Archivos.kindOf(image.copyOf(16)) !in Archivos.IMAGES_AND_PDF) throw ApiError(HttpStatusCode.BadRequest, "Sube la foto del comprobante (hasta 8 MB)")
        val plan = change?.plan ?: control.subscription(business)?.planId.orEmpty()
        val amount = change?.toPay ?: amount(business, months)
        if (amount <= 0) throw ApiError(HttpStatusCode.BadRequest, "Tu plan no tiene precio: escríbenos")
        val name = "pago-" + Secure.token(12).filter { it.isLetterOrDigit() } + ".jpg"
        File(receipts, name).writeBytes(image)
        val id = control.addPayment(business, plan, months, amount, "transferencia", reference, name)
        if (change != null) s.planChanges.markPayment(id, change)
        val p = control.payment(id)!!
        notifyAdmin("Comprobante por revisar: ${p.businessName}", "${p.businessName} envió un comprobante de ${money(p.amount)} (${months(months)}" +
            (if (change != null) " · cambio a ${change.planName}" else "") + ").\nRevísalo en el panel → Cobros.")
        return p
    }

    fun receiptFile(id: Long): File? = control.paymentReceipt(id)?.let { File(receipts, File(it).name) }?.takeIf { it.exists() }

    /**
     * Aprueba un pago: extiende el plan y le manda el recibo al dueño. Si ya estaba resuelto, no hace nada.
     * El pago y el plan se cambian juntos (una transacción): un corte no deja el pago aprobado sin el plan extendido.
     * Un pago de práctica nunca extiende el plan.
     */
    @Synchronized
    fun approve(id: Long, note: String = ""): PaymentInfo {
        val p = control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        if (p.state != "pendiente" || p.method == "practica") return p
        // Un pago de cambio de plan: el plan nuevo empieza hoy (ver [PlanChanges.approvalOf]); si no, se suma al final de lo pagado.
        val change = s.planChanges.approvalOf(p)
        val before = if (change != null) s.entitlements(p.businessId).modules else emptyList()
        val until = change?.second ?: newUntil(p.businessId, p.months)
        if (!control.approvePayment(id, p.businessId, note, until, change?.first)) return control.payment(id)!!
        if (change != null) s.planChanges.afterChange(p.businessId, change.first, before, "pago ${p.id}")
        val done = control.payment(id)!!
        ownerEmail(p.businessId)?.let { to ->
            val planName = control.plan(p.plan)?.name ?: p.plan
            if (done.auto) return@let s.mail.send(to, "Vitrina POS · Recibo: plan $planName renovado", """
                |Cobramos ${money(p.amount)} a tu ${done.card.ifBlank { "tarjeta guardada" }}. Pagado hasta el ${dayMonth(until)}.
                |
                |Negocio: ${p.businessName}
                |Plan: $planName · ${months(p.months)} (renovación automática)
                |Monto: ${money(p.amount)} (ITBIS incluido)
                |Pagado hasta: ${date(until)}
                |Recibo n.º ${p.id}
                |
                |Puedes cambiar o quitar la tarjeta, o apagar la renovación, en Vitrina POS → Mi plan.
                |""".trimMargin())
            s.mail.send(to, "Vitrina POS · Recibo de pago", """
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

    /**
     * El panel aprueba un pago: un comprobante de transferencia, o un pago en línea que no terminó y que ya se vio cobrado
     * en el portal del banco (como con Azul, que no tiene consulta). La práctica nunca extiende el plan.
     */
    fun approveFromPanel(id: Long): PaymentInfo {
        val p = control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        if (p.method == "practica") throw ApiError(HttpStatusCode.Conflict, "Un pago de práctica no extiende el plan")
        if (p.state != "en_linea" && p.state != "cancelado") return approve(id)
        control.onlineApproved(p.id, p.card, p.reference)
        return approve(id, "Aprobado en el panel (revisado en el portal del banco)")
    }

    fun reject(id: Long, note: String): PaymentInfo {
        val p = control.payment(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        if (!control.resolvePayment(id, false, note, null)) return p
        ownerEmail(p.businessId)?.let { to ->
            s.mail.send(to, "Vitrina POS · No pudimos confirmar tu pago",
                "No pudimos confirmar el comprobante de ${money(p.amount)} de ${p.businessName}.\n${if (note.isNotBlank()) "Motivo: $note\n" else ""}Puedes enviar otro desde la app: Más → Mi plan → Pagar el plan.")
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
        return AdminBilling(paid, count, due, dueCount, grace, control.payments("pendiente"), control.payments(null, 30).filter { it.state != "pendiente" }, settings(),
            control.onlineRecent(now - 7 * 86_400_000L), runCatching { s.autoRenew.admin(now) }.onFailure { log.error("No se pudo leer las renovaciones", it) }.getOrNull(),
            runCatching { s.tasa.admin(now) }.onFailure { log.error("No se pudo leer la tasa del dólar", it) }.getOrNull())
    }

    /**
     * Avisos de vencimiento (cada día): 7, 3 y 1 día antes, y el día que vence (con los días de gracia).
     * Cada aviso se manda una sola vez por fecha de vencimiento, y se anota solo después de enviarlo bien.
     */
    fun sendReminders(now: Long = System.currentTimeMillis()): Int {
        if (!remindersOn()) return 0
        var sent = 0
        var failed = 0
        for (b in control.allBusinesses()) {
            if (b.suspended) continue
            val sub = control.subscription(b.id) ?: continue
            val until = maxOf(sub.paidUntil ?: 0, sub.trialUntil ?: 0).takeIf { it > 0 } ?: continue
            // Con la renovación automática encendida, avisan sus propios correos (3 días antes y, si falla, el del cobro).
            if (runCatching { s.autoRenew.covers(b.id, until, now) }.getOrDefault(false)) continue
            val left = Math.ceil((until - now) / 86_400_000.0).toInt()
            val step = listOf(7, 3, 1, 0).firstOrNull { left in (if (it == 0) -graceDays()..0 else (if (it == 1) 1..1 else if (it == 3) 2..3 else 4..7)) } ?: continue
            if (control.reminderSent(b.id, until, step)) continue
            val to = ownerEmail(b.id) ?: continue
            val trial = (sub.paidUntil ?: 0) < until
            val what = if (trial) "Tu prueba gratis de Vitrina POS" else "Tu plan de Vitrina POS"
            val subject = if (step == 0) "$what venció" else "$what vence en $left ${if (left == 1) "día" else "días"}"
            val body = if (step == 0)
                "$what de ${b.name} venció el ${date(until)}. Puedes seguir vendiendo ${graceDays()} días más; después solo podrás consultar.\nPaga desde la app: Más → Mi plan → Pagar el plan (${money(runCatching { amount(b.id, 1) }.getOrDefault(0))} al mes)."
            else "$what de ${b.name} vence el ${date(until)}.\nPaga desde la app para seguir sin cortes: Más → Mi plan → Pagar el plan (${money(runCatching { amount(b.id, 1) }.getOrDefault(0))} al mes)."
            // Se anota solo si salió: si el correo falló, se intenta otra vez en la revisión del día siguiente.
            if (s.mail.send(to, "Vitrina POS · $subject", body)) { if (control.markReminder(b.id, until, step)) sent++ }
            else failed++
        }
        if (sent > 0) log.info("Avisos de vencimiento enviados: {}", sent)
        if (failed > 0) log.warn("Avisos de vencimiento que no salieron (se intentan otra vez mañana): {}", failed)
        return sent
    }

    private fun ownerEmail(business: Long): String? = control.business(business)?.let { control.account(it.accountId)?.email }

    private fun notifyAdmin(subject: String, text: String) {
        val to = control.setting(Monitor.EMAIL_KEY)?.takeIf { it.isNotBlank() } ?: return
        s.mail.send(to, "Vitrina POS · $subject", text)
    }

    companion object {
        val MODULE_NAMES: Map<String, String> get() = Modules.labels
        val METHOD = mapOf("transferencia" to "Transferencia o depósito", "azul" to "Tarjeta (Azul)", "paypal" to "PayPal", "manual" to "Registrado en el panel",
            "tarjeta-azul" to "Tarjeta (Azul)", "tarjeta-cardnet" to "Tarjeta (CardNET)", "practica" to "Práctica (no se cobró)")
        /** Formas de pago en línea (el banco o PayPal confirman el cobro). */
        val ONLINE = setOf("tarjeta-azul", "tarjeta-cardnet", "paypal")
        fun money(c: Long) = "RD$ " + String.format(java.util.Locale.US, "%,.2f", c / 100.0)
        fun usdText(c: Long) = "US$ " + String.format(java.util.Locale.US, "%,.2f", c / 100.0)
        fun months(m: Int) = if (m == 12) "1 año" else if (m == 1) "1 mes" else "$m meses"
        /** "5 de enero" (sin el año, para los correos cortos). */
        fun dayMonth(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM", java.util.Locale.forLanguageTag("es-DO"))
            .format(Instant.ofEpochMilli(ms).atZone(Tenants.ZONE))
        fun date(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", java.util.Locale.forLanguageTag("es-DO"))
            .format(Instant.ofEpochMilli(ms).atZone(Tenants.ZONE))
    }
}
