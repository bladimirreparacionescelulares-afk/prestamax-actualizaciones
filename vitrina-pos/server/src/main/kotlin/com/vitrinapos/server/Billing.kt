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
)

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
    private fun cardReady() = flag("cobro.tarjeta", true) && cardProvider().let { if (it == Payments.PRACTICE) practiceOn() else platformCreds(it) != null }
    private fun paypalReady() = flag("cobro.paypal", true) && rate() > 0 && (paypalOn() || practiceOn())

    fun settings() = BillingSettings(accounts(), graceDays(), remindersOn(), azulOn(), paypalOn(), cardnetOn(),
        flag("cobro.tarjeta", true), cardProvider(), flag("cobro.paypal", true), rate(), practiceOn())
    fun saveSettings(r: BillingSettings) {
        control.setSetting("cobro.cuentas", r.accounts.trim().take(1000))
        control.setSetting("cobro.gracia", r.graceDays.coerceIn(0, 60).toString())
        control.setSetting("cobro.avisos", if (r.reminders) "1" else "0")
        control.setSetting("cobro.tarjeta", if (r.card) "1" else "0")
        control.setSetting("cobro.tarjetaProv", r.cardProvider.takeIf { it in Payments.providers } ?: Payments.AZUL)
        control.setSetting("cobro.paypal", if (r.paypalOn) "1" else "0")
        control.setSetting("cobro.tasa", r.rate.coerceIn(0, 100_000_00).toString())
        control.setSetting("cobro.practica", if (r.practice) "1" else "0")
    }

    /** Lo que cuesta en dólares (centavos) con la tasa del panel. */
    fun usd(amount: Long): Long = rate().let { r -> if (r <= 0) 0 else Math.round(amount * 100.0 / r) }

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
            PayOption(m, a, newUntil(business, m), saving = ((monthly + extras.sumOf { it.second }) * m - a).coerceAtLeast(0), usd = usd(a))
        }
        return BillingView(plan?.id.orEmpty(), plan?.name.orEmpty(), e.state, e.until, monthly + extras.sumOf { it.second }, monthly,
            extras.map { (m, p) -> (MODULE_NAMES[m] ?: m) to p }, options, methods(), accounts(), graceDays(), control.paymentsOf(business),
            if (paypalReady()) rate() else 0, Payments.providerName(cardProvider()))
    }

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

    /** El dueño toca "Pagar": se crea el pago y se devuelve la página que lo lleva al banco o a PayPal. */
    fun startOnline(business: Long, months: Int, method: String, origin: String): PlanPayStart {
        if (months !in listOf(1, 3, 12)) throw ApiError(HttpStatusCode.BadRequest, "Elige 1, 3 o 12 meses")
        if (method !in methods() || method == "transferencia") throw ApiError(HttpStatusCode.BadRequest, "Esa forma de pago no está disponible ahora")
        val amount = amount(business, months)
        if (amount <= 0) throw ApiError(HttpStatusCode.BadRequest, "Tu plan no tiene precio: escríbenos")
        val plan = control.subscription(business)?.planId.orEmpty()
        val how = when {
            method == "paypal" -> if (paypalOn()) "paypal" else "practica"
            cardProvider() == Payments.PRACTICE -> "practica"
            else -> "tarjeta-" + cardProvider().lowercase()
        }
        val id = control.addOnlinePayment(business, plan, months, amount, how, s.pay.newOrder(), if (method == "paypal") usd(amount) else 0)
        return PlanPayStart("$origin/v1/pago-plan/${token(id)}", id)
    }

    /** Resultado de abrir la página de pago: HTML o una dirección a la que ir (PayPal). */
    class Page(val html: String? = null, val redirect: String? = null)

    fun page(tok: String, origin: String, ip: String): Page {
        val p = paymentOf(tok)
        if (p.state != "en_linea") return Page(resultPage(p))
        val back = "$origin/v1/pago-plan/$tok"
        val who = control.business(p.businessId)?.name.orEmpty()
        val concept = "Plan ${control.plan(p.plan)?.name ?: p.plan} · ${months(p.months)}"
        return when (p.method) {
            "practica" -> Page(PayHtml.practiceFor("Vitrina POS", "$concept · $who", if (p.usd > 0) usdText(p.usd) + " (" + money(p.amount) + ")" else money(p.amount), "$back/practica"))
            "tarjeta-azul" -> {
                val c = platformCreds(Payments.AZUL) ?: throw ApiError(HttpStatusCode.Gone, "El pago con tarjeta no está disponible ahora")
                Page(PayHtml.redirect("Azul", PayEngine.azulPage(c.env), PayEngine.azulForm(c, p.order, p.amount, "$back/aprobado", "$back/rechazado", "$back/cancelado")))
            }
            "tarjeta-cardnet" -> {
                val c = platformCreds(Payments.CARDNET) ?: throw ApiError(HttpStatusCode.Gone, "El pago con tarjeta no está disponible ahora")
                val (session, sk) = s.pay.cardnetSession(c, p.order, p.amount, "$back/vuelta", "$back/cancelado", ip)
                control.setPaymentSession(p.id, "$session|$sk")
                Page(PayHtml.redirect("CardNET", PayEngine.cardnetBase(c.env) + "/authorize", linkedMapOf("SESSION" to session)))
            }
            "paypal" -> {
                val (orderId, approve) = paypalCreate(p.order, p.usd, "$concept · $who", "$back/vuelta", "$back/cancelado")
                control.setPaymentSession(p.id, orderId)
                Page(redirect = approve)
            }
            else -> Page(resultPage(p))
        }
    }

    /** El cliente vuelve del banco o de PayPal: se revisa la respuesta y, si pagó, el plan se extiende al momento. */
    fun back(tok: String, res: String, params: Map<String, String>): String {
        val p = paymentOf(tok)
        if (p.state != "en_linea") return resultPage(p)
        val o: PayOutcome? = when {
            res == "cancelado" -> PayOutcome(Payments.DECLINED, message = "Cancelaste el pago")
            p.method == "practica" -> if (!practiceOn()) PayOutcome(Payments.DECLINED, message = "La práctica está apagada")
                else if (params["r"] == "ok") PayOutcome(Payments.APPROVED, "PR" + Secure.digits(4), if (p.usd > 0) "PayPal (práctica)" else "Visa ••1111", "PRACTICA")
                else PayOutcome(Payments.DECLINED, message = "Fondos insuficientes (práctica)")
            p.method == "tarjeta-azul" -> platformCreds(Payments.AZUL)?.let { PayEngine.azulCheck(it, params, p.order, p.amount) }
            p.method == "tarjeta-cardnet" -> platformCreds(Payments.CARDNET)?.let { c ->
                val (session, sk) = control.paymentSession(p.id).split('|').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
                if (session.isBlank()) null else s.pay.cardnetResult(c, session, sk)
            }
            p.method == "paypal" -> {
                val orderId = control.paymentSession(p.id)
                if (orderId.isBlank() || params["token"]?.let { it != orderId } == true) PayOutcome(Payments.DECLINED, message = "La respuesta de PayPal no corresponde a este pago")
                else paypalCapture(orderId, p.usd)
            }
            else -> null
        }
        if (o == null) return PayHtml.result(false, "No pudimos confirmar el pago", "Si te cobraron, escríbenos con la hora del pago y lo revisamos.")
        if (o.status == Payments.APPROVED) {
            if (control.onlineApproved(p.id, o.card, o.ref.ifBlank { o.authCode })) approve(p.id, "Pagado en línea" + (if (o.authCode.isNotBlank()) " · autorización ${o.authCode}" else ""))
        } else control.onlineFailed(p.id, o.message)
        return resultPage(control.payment(p.id)!!)
    }

    private fun resultPage(p: PaymentInfo): String = when (p.state) {
        "aprobado" -> PayHtml.result(true, "¡Pago recibido!", "Tu plan quedó pagado hasta el ${p.until?.let { date(it) }.orEmpty()}. " +
            "Te llegó el recibo por correo. Ya puedes cerrar esta página y volver a Vitrina POS.")
        "en_linea" -> PayHtml.result(false, "Este pago no terminó", "Vuelve a Vitrina POS y toca Pagar otra vez.")
        else -> PayHtml.result(false, "Tu pago no pasó", (p.note.ifBlank { "El banco no aprobó el pago" }) + ". Vuelve a Vitrina POS e inténtalo otra vez o con otra forma de pago.")
    }

    // ---------- PayPal (Orders v2): se crea el pedido en dólares, el cliente lo aprueba en PayPal y aquí se cobra ----------

    /** Llamada a PayPal (se cambia en las pruebas): método, dirección, cuerpo y encabezados; devuelve código y cuerpo. */
    var paypalHttp: (String, String, String?, Map<String, String>) -> Pair<Int, String> = { method, url, body, headers ->
        val b = java.net.http.HttpRequest.newBuilder(java.net.URI(url)).timeout(java.time.Duration.ofSeconds(30))
        headers.forEach { (k, v) -> b.header(k, v) }
        b.method(method, if (body != null) java.net.http.HttpRequest.BodyPublishers.ofString(body) else java.net.http.HttpRequest.BodyPublishers.noBody())
        val r = java.net.http.HttpClient.newHttpClient().send(b.build(), java.net.http.HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private fun paypalBase() = if (paypalLive()) "https://api-m.paypal.com" else "https://api-m.sandbox.paypal.com"

    private fun paypalToken(): String {
        val (id, secret) = paypalCreds() ?: throw ApiError(HttpStatusCode.Gone, "PayPal no está disponible ahora")
        val basic = java.util.Base64.getEncoder().encodeToString("$id:$secret".toByteArray())
        val (code, text) = runCatching { paypalHttp("POST", paypalBase() + "/v1/oauth2/token", "grant_type=client_credentials",
            mapOf("Authorization" to "Basic $basic", "Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")) }
            .getOrElse { throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con PayPal. Inténtalo otra vez.") }
        val t = runCatching { json.parseToJsonElement(text).jsonObject["access_token"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        if (code !in 200..299 || t.isNullOrBlank()) throw ApiError(HttpStatusCode.BadGateway, "PayPal no aceptó las claves (revisa vitrina-cobros paypal)")
        return t
    }

    private fun usdValue(cents: Long) = String.format(java.util.Locale.US, "%d.%02d", cents / 100, cents % 100)

    /** Crea el pedido y devuelve su número y la dirección para aprobarlo en PayPal. */
    fun paypalCreate(order: String, usd: Long, description: String, returnUrl: String, cancelUrl: String): Pair<String, String> {
        val body = """{"intent":"CAPTURE","purchase_units":[{"reference_id":"$order","custom_id":"$order","description":${kotlinx.serialization.json.JsonPrimitive(description.take(120))},
            |"amount":{"currency_code":"USD","value":"${usdValue(usd)}"}}],"payment_source":{"paypal":{"experience_context":{"brand_name":"Vitrina POS","locale":"es-DO",
            |"user_action":"PAY_NOW","shipping_preference":"NO_SHIPPING","return_url":"$returnUrl","cancel_url":"$cancelUrl"}}}}""".trimMargin().replace("\n", "")
        val (code, text) = runCatching { paypalHttp("POST", paypalBase() + "/v2/checkout/orders", body,
            mapOf("Authorization" to "Bearer ${paypalToken()}", "Content-Type" to "application/json", "PayPal-Request-Id" to order)) }
            .getOrElse { if (it is ApiError) throw it; throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con PayPal. Inténtalo otra vez.") }
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val id = j?.get("id")?.jsonPrimitive?.contentOrNull
        val link = j?.get("links")?.jsonArray?.map { it.jsonObject }?.firstOrNull { it["rel"]?.jsonPrimitive?.contentOrNull in setOf("payer-action", "approve") }
            ?.get("href")?.jsonPrimitive?.contentOrNull
        if (code !in 200..299 || id.isNullOrBlank() || link.isNullOrBlank()) throw ApiError(HttpStatusCode.BadGateway, "PayPal no aceptó el pedido ($code)")
        return id to link
    }

    /** Cobra el pedido aprobado; solo vale si quedó COMPLETED por el monto exacto en dólares. */
    fun paypalCapture(orderId: String, usd: Long): PayOutcome {
        val (code, text) = runCatching { paypalHttp("POST", paypalBase() + "/v2/checkout/orders/$orderId/capture", "{}",
            mapOf("Authorization" to "Bearer ${paypalToken()}", "Content-Type" to "application/json", "PayPal-Request-Id" to "cap-$orderId")) }
            .getOrElse { return PayOutcome(Payments.DECLINED, message = "No se pudo confirmar con PayPal") }
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return PayOutcome(Payments.DECLINED, message = "PayPal no respondió bien ($code)")
        val cap = runCatching { j["purchase_units"]!!.jsonArray[0].jsonObject["payments"]!!.jsonObject["captures"]!!.jsonArray[0].jsonObject }.getOrNull()
        val ok = code in 200..299 && j["status"]?.jsonPrimitive?.contentOrNull == "COMPLETED" && cap?.get("status")?.jsonPrimitive?.contentOrNull == "COMPLETED"
        val value = cap?.get("amount")?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
        val cur = cap?.get("amount")?.jsonObject?.get("currency_code")?.jsonPrimitive?.contentOrNull
        if (!ok) return PayOutcome(Payments.DECLINED, message = "PayPal no completó el pago")
        if (value != usdValue(usd) || cur != "USD") return PayOutcome(Payments.DECLINED, message = "El monto cobrado por PayPal no corresponde")
        return PayOutcome(Payments.APPROVED, cap?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty().take(20), "PayPal", orderId)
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
        val METHOD = mapOf("transferencia" to "Transferencia o depósito", "azul" to "Tarjeta (Azul)", "paypal" to "PayPal", "manual" to "Registrado en el panel",
            "tarjeta-azul" to "Tarjeta (Azul)", "tarjeta-cardnet" to "Tarjeta (CardNET)", "practica" to "Práctica (no se cobró)")
        fun money(c: Long) = "RD$ " + String.format(java.util.Locale.US, "%,.2f", c / 100.0)
        fun usdText(c: Long) = "US$ " + String.format(java.util.Locale.US, "%,.2f", c / 100.0)
        fun months(m: Int) = if (m == 12) "1 año" else if (m == 1) "1 mes" else "$m meses"
        fun date(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", java.util.Locale.forLanguageTag("es-DO"))
            .format(Instant.ofEpochMilli(ms).atZone(Tenants.ZONE))
    }
}
