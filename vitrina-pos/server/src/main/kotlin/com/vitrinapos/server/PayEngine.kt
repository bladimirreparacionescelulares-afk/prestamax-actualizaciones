package com.vitrinapos.server

import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Repository
import com.vitrinapos.db.Payment
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.jsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// ================= Motor de cobros en línea =================
// Cada negocio cobra en SU cuenta de Azul o CardNET. La tarjeta se escribe en la página del banco (nunca pasa por aquí):
// la nube arma el pedido, manda al cliente al banco y, al volver, revisa la respuesta (firma de Azul o consulta a CardNET)
// antes de anotar el pago. "Práctica" simula todo sin cobrar, para probar antes de tener cuenta.

/** Claves de un proveedor, guardadas cifradas en la nube del negocio (nunca vuelven a la app). */
@Serializable data class PayCreds(val provider: String, val env: String, val fields: Map<String, String>)

/**
 * Lo que el banco dijo de un cobro. [verified] = false cuando la respuesta no se pudo comprobar (firma mala, otro pedido):
 * no se anota, para que nadie pueda dar por rechazado un cobro ajeno. PENDING = el banco dice que todavía no se completó.
 */
data class PayOutcome(val status: String, val authCode: String = "", val card: String = "", val ref: String = "", val message: String = "", val verified: Boolean = true)

class PayEngine(private val tenants: Tenants) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Llamada HTTP a CardNET (se cambia en las pruebas). Devuelve código y cuerpo. */
    var http: (method: String, url: String, body: String?) -> Pair<Int, String> = { method, url, body ->
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(30)).header("Accept", "application/json")
        if (body != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body))
        else b.method(method, HttpRequest.BodyPublishers.noBody())
        val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build() }

    companion object {
        const val TEST = "TEST"
        const val REAL = "REAL"

        /** Lo que hay que escribir de cada proveedor (lo da el banco al afiliarse). */
        val required = mapOf(
            Payments.AZUL to listOf("merchantId", "merchantName", "authKey"),
            Payments.CARDNET to listOf("merchantNumber", "merchantTerminal", "merchantType", "merchantName"),
            Payments.PAYPAL to listOf("clientId", "secret"),
        )

        fun azulPage(env: String) = if (env == REAL) "https://pagos.azul.com.do/PaymentPage/Default.aspx" else "https://pruebas.azul.com.do/PaymentPage/Default.aspx"
        fun cardnetBase(env: String) = if (env == REAL) "https://ecommerce.cardnet.com.do" else "https://labservicios.cardnet.com.do"
        /** Hosts a los que la página de pago puede mandar el formulario. */
        const val FORM_HOSTS = "https://pagos.azul.com.do https://pruebas.azul.com.do https://ecommerce.cardnet.com.do https://labservicios.cardnet.com.do https://www.paypal.com https://www.sandbox.paypal.com"

        fun hmac512(key: String, data: ByteArray): String {
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA512"))
            return mac.doFinal(data).joinToString("") { "%02x".format(it) }
        }

        /** Campos del formulario de la Página de Pago de Azul, con su AuthHash (HMAC-SHA512 de los campos en orden + la clave). */
        fun azulForm(c: PayCreds, order: String, amount: Long, approved: String, declined: String, cancel: String): LinkedHashMap<String, String> {
            val f = linkedMapOf(
                "MerchantId" to c.fields["merchantId"].orEmpty(), "MerchantName" to c.fields["merchantName"].orEmpty().take(25),
                "MerchantType" to c.fields["merchantType"].orEmpty().ifBlank { "ECommerce" }, "CurrencyCode" to "$",
                "OrderNumber" to order, "Amount" to amount.toString(), "ITBIS" to "000",
                "ApprovedUrl" to approved, "DeclinedUrl" to declined, "CancelUrl" to cancel,
                "UseCustomField1" to "0", "CustomField1Label" to "", "CustomField1Value" to "",
                "UseCustomField2" to "0", "CustomField2Label" to "", "CustomField2Value" to "",
            )
            val text = f.values.joinToString("") + c.fields["authKey"].orEmpty()
            f["AuthHash"] = hmac512(c.fields["authKey"].orEmpty(), text.toByteArray(Charsets.UTF_8))
            f["ShowTransactionResult"] = "0"
            f["Locale"] = "ES"
            return f
        }

        /** Revisa la respuesta de Azul: su firma (en UTF-16LE), el número de orden y el monto. */
        fun azulCheck(c: PayCreds, p: Map<String, String>, order: String, amount: Long): PayOutcome {
            val key = c.fields["authKey"].orEmpty()
            val text = listOf("OrderNumber", "Amount", "AuthorizationCode", "DateTime", "ResponseCode", "IsoCode", "ResponseMessage", "ErrorDescription", "RRN")
                .joinToString("") { p[it].orEmpty() } + key
            val good = Secure.same(hmac512(key, text.toByteArray(Charsets.UTF_16LE)), p["AuthHash"].orEmpty().lowercase())
            if (!good) return PayOutcome(Payments.DECLINED, message = "La respuesta del banco no tiene una firma válida", verified = false)
            if (p["OrderNumber"] != order || p["Amount"]?.trimStart('0')?.ifBlank { "0" } != amount.toString())
                return PayOutcome(Payments.DECLINED, message = "La respuesta del banco no corresponde a este cobro", verified = false)
            val ok = p["ResponseCode"].equals("ISO8583", true) && p["IsoCode"] == "00"
            return PayOutcome(
                if (ok) Payments.APPROVED else Payments.DECLINED, p["AuthorizationCode"].orEmpty(), maskCard(p["CardNumber"].orEmpty()),
                p["AzulOrderId"].orEmpty().ifBlank { p["RRN"].orEmpty() },
                if (ok) "" else declineText(p["IsoCode"].orEmpty(), p["ErrorDescription"].orEmpty().ifBlank { p["ResponseMessage"].orEmpty() }),
            )
        }

        /** "411111******1111" → "••1111" (con la marca si se sabe). */
        fun maskCard(n: String): String {
            val d = n.filter { it.isDigit() }
            if (d.length < 4) return ""
            val brand = when { n.startsWith("4") -> "Visa "; n.startsWith("5") || n.startsWith("2") -> "Mastercard "; n.startsWith("3") -> "Amex "; else -> "" }
            return brand + "••" + d.takeLast(4)
        }

        /** Motivo de un rechazo en palabras del cliente. */
        fun declineText(code: String, raw: String): String = when (code) {
            "51" -> "Fondos insuficientes"
            "05", "57", "62" -> "El banco no autorizó la tarjeta"
            "54" -> "La tarjeta está vencida"
            "14" -> "El número de la tarjeta no es válido"
            "41", "43" -> "La tarjeta está bloqueada"
            "91", "96" -> "El banco no respondió. Inténtalo otra vez"
            else -> raw.take(80).ifBlank { "El banco no aprobó el pago" }
        }

        /** Nombre del comercio como lo pide CardNET: 40 letras en mayúscula (nombre 22 + ciudad 13 + provincia 3 + país 2). */
        fun cardnetName(name: String): String {
            val clean = name.uppercase().replace(Regex("[^A-Z0-9 ]"), "")
            return clean.take(22).padEnd(22) + "SANTO DOMINGO".padEnd(13) + "DN ".take(3) + "DO"
        }
    }


    // ---------- PayPal (Orders v2): pedido en dólares → el cliente lo aprueba en PayPal → se cobra al volver ----------

    data class PaypalKeys(val clientId: String, val secret: String, val live: Boolean)

    /** Llamada a PayPal (se cambia en las pruebas): método, dirección, cuerpo y encabezados; devuelve código y cuerpo. */
    var paypalHttp: (String, String, String?, Map<String, String>) -> Pair<Int, String> = { method, url, body, headers ->
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(30))
        headers.forEach { (k, v) -> b.header(k, v) }
        b.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body) else HttpRequest.BodyPublishers.noBody())
        val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private fun paypalBase(k: PaypalKeys) = if (k.live) "https://api-m.paypal.com" else "https://api-m.sandbox.paypal.com"

    private fun paypalToken(k: PaypalKeys): String {
        val basic = Base64.getEncoder().encodeToString("${k.clientId}:${k.secret}".toByteArray())
        val (code, text) = runCatching { paypalHttp("POST", paypalBase(k) + "/v1/oauth2/token", "grant_type=client_credentials",
            mapOf("Authorization" to "Basic $basic", "Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")) }
            .getOrElse { throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con PayPal. Inténtalo otra vez.") }
        val t = runCatching { json.parseToJsonElement(text).jsonObject["access_token"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        if (code !in 200..299 || t.isNullOrBlank()) throw ApiError(HttpStatusCode.BadGateway, "PayPal no aceptó las claves")
        return t
    }

    fun usdValue(cents: Long) = String.format(java.util.Locale.US, "%d.%02d", cents / 100, cents % 100)

    /** Prueba las claves pidiendo un permiso a PayPal. */
    fun paypalTest(k: PaypalKeys) { paypalToken(k) }

    /** Crea el pedido y devuelve su número y la dirección para aprobarlo en PayPal. */
    fun paypalCreate(k: PaypalKeys, order: String, usd: Long, description: String, returnUrl: String, cancelUrl: String, brand: String = "Vitrina POS"): Pair<String, String> {
        val body = buildJsonObject {
            put("intent", "CAPTURE")
            put("purchase_units", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("reference_id", order); put("custom_id", order); put("description", description.take(120))
                    put("amount", buildJsonObject { put("currency_code", "USD"); put("value", usdValue(usd)) })
                })
            })
            put("payment_source", buildJsonObject { put("paypal", buildJsonObject { put("experience_context", buildJsonObject {
                put("brand_name", brand.take(120).ifBlank { "Vitrina POS" }); put("locale", "es-DO"); put("user_action", "PAY_NOW")
                put("shipping_preference", "NO_SHIPPING"); put("return_url", returnUrl); put("cancel_url", cancelUrl)
            }) }) })
        }.toString()
        val (code, text) = runCatching { paypalHttp("POST", paypalBase(k) + "/v2/checkout/orders", body,
            mapOf("Authorization" to "Bearer ${paypalToken(k)}", "Content-Type" to "application/json", "PayPal-Request-Id" to order)) }
            .getOrElse { if (it is ApiError) throw it; throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con PayPal. Inténtalo otra vez.") }
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val id = j?.get("id")?.jsonPrimitive?.contentOrNull
        val link = j?.get("links")?.jsonArray?.map { it.jsonObject }?.firstOrNull { it["rel"]?.jsonPrimitive?.contentOrNull in setOf("payer-action", "approve") }
            ?.get("href")?.jsonPrimitive?.contentOrNull
        if (code !in 200..299 || id.isNullOrBlank() || link.isNullOrBlank()) throw ApiError(HttpStatusCode.BadGateway, "PayPal no aceptó el pedido ($code)")
        return id to link
    }

    /**
     * Cobra el pedido aprobado; solo vale si quedó COMPLETED por el monto exacto en dólares.
     * Si PayPal no responde (o responde con error), se le pregunta cómo quedó el pedido: pudo haberse cobrado igual.
     * null = no se pudo saber (el pago queda abierto y la revisión de fondo lo vuelve a consultar).
     */
    fun paypalCapture(k: PaypalKeys, orderId: String, usd: Long): PayOutcome? {
        val (code, text) = runCatching { paypalHttp("POST", paypalBase(k) + "/v2/checkout/orders/$orderId/capture", "{}",
            mapOf("Authorization" to "Bearer ${paypalToken(k)}", "Content-Type" to "application/json", "PayPal-Request-Id" to "cap-$orderId")) }
            .getOrElse { return paypalOrder(k, orderId, usd) }
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (j == null || code !in 200..299) return paypalOrder(k, orderId, usd)?.let { if (it.status == Payments.PENDING) PayOutcome(Payments.DECLINED, message = "PayPal no completó el pago") else it }
        return paypalOutcome(j, orderId, usd)
    }

    /**
     * Consulta un pedido de PayPal sin cobrarlo: APPROVED si ya se cobró por el monto exacto, DECLINED si se anuló,
     * PENDING si el cliente no lo terminó, EXPIRED si PayPal ya no lo tiene; null si no se pudo saber.
     */
    fun paypalOrder(k: PaypalKeys, orderId: String, usd: Long): PayOutcome? {
        val (code, text) = runCatching { paypalHttp("GET", paypalBase(k) + "/v2/checkout/orders/$orderId", null,
            mapOf("Authorization" to "Bearer ${paypalToken(k)}", "Accept" to "application/json")) }.getOrNull() ?: return null
        if (code == 404) return PayOutcome(Payments.EXPIRED, message = "PayPal ya no tiene ese pedido")
        if (code !in 200..299) return null
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        return when (j["status"]?.jsonPrimitive?.contentOrNull) {
            "COMPLETED" -> paypalOutcome(j, orderId, usd)
            "VOIDED" -> PayOutcome(Payments.DECLINED, message = "PayPal anuló el pedido")
            null -> null
            else -> PayOutcome(Payments.PENDING, message = "El pago no se completó en PayPal")
        }
    }

    /** Lee un pedido de PayPal (respuesta del cobro o de la consulta): vale si quedó COMPLETED por el monto exacto en dólares. */
    private fun paypalOutcome(j: JsonObject, orderId: String, usd: Long): PayOutcome {
        val cap = runCatching { j["purchase_units"]!!.jsonArray[0].jsonObject["payments"]!!.jsonObject["captures"]!!.jsonArray[0].jsonObject }.getOrNull()
        val ok = j["status"]?.jsonPrimitive?.contentOrNull == "COMPLETED" && cap?.get("status")?.jsonPrimitive?.contentOrNull == "COMPLETED"
        val value = cap?.get("amount")?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
        val cur = cap?.get("amount")?.jsonObject?.get("currency_code")?.jsonPrimitive?.contentOrNull
        if (!ok) return PayOutcome(Payments.DECLINED, message = "PayPal no completó el pago")
        if (value != usdValue(usd) || cur != "USD") return PayOutcome(Payments.DECLINED, message = "El monto cobrado por PayPal no corresponde")
        val email = runCatching { j["payment_source"]!!.jsonObject["paypal"]!!.jsonObject["email_address"]!!.jsonPrimitive.content }.getOrNull()
        return PayOutcome(Payments.APPROVED, cap?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty().take(20), maskEmail(email) ?: "PayPal", orderId)
    }

    /** "ana.rosario@gmail.com" → "an••@gmail.com" (para reconocerlo sin mostrar la cuenta completa). */
    private fun maskEmail(e: String?): String? = e?.takeIf { '@' in it }?.let { it.substringBefore('@').take(2) + "••@" + it.substringAfter('@') }

    /** Claves de PayPal de un negocio (guardadas cifradas en su nube). */
    fun paypalKeysOf(repo: Repository): PaypalKeys? = creds(repo, Payments.PAYPAL)?.let { c ->
        PaypalKeys(c.fields["clientId"].orEmpty(), c.fields["secret"].orEmpty(), c.env == REAL).takeIf { it.clientId.isNotBlank() && it.secret.isNotBlank() }
    }

    // ---------- Claves ----------

    private fun key(provider: String) = "pay.$provider"

    fun creds(repo: Repository, provider: String): PayCreds? = runCatching {
        val raw = repo.metaGet(key(provider)) ?: return null
        json.decodeFromString(PayCreds.serializer(), String(repo.platform.unprotect(Base64.getDecoder().decode(raw))))
    }.getOrNull()

    /** Guarda las claves (cifradas) y anota en la configuración que el proveedor está conectado (sin las claves). */
    fun save(repo: Repository, provider: String, env: String, fields: Map<String, String>, who: String) {
        val need = required[provider] ?: throw ApiError(HttpStatusCode.BadRequest, "Proveedor no válido")
        if (env !in setOf(TEST, REAL)) throw ApiError(HttpStatusCode.BadRequest, "Ambiente no válido")
        val clean = fields.filterKeys { it in need || it in setOf("merchantType", "acquiringCode", "auth1", "auth2") }
            .mapValues { it.value.trim().take(200) }.filterValues { it.isNotEmpty() }
        val missing = need.filter { clean[it].isNullOrBlank() }
        // Al cambiar solo el ambiente se pueden dejar las claves que ya estaban.
        val old = creds(repo, provider)
        val merged = if (missing.isNotEmpty() && old != null) old.fields + clean else clean
        if (need.any { merged[it].isNullOrBlank() }) throw ApiError(HttpStatusCode.BadRequest, "Faltan datos: ${need.filter { merged[it].isNullOrBlank() }.joinToString(", ")}")
        if (provider == Payments.AZUL && merged["merchantId"].orEmpty().any { !it.isDigit() }) throw ApiError(HttpStatusCode.BadRequest, "El número de comercio de Azul lleva solo números")
        val c = PayCreds(provider, env, merged)
        repo.metaPut(key(provider), Base64.getEncoder().encodeToString(repo.platform.protect(json.encodeToString(PayCreds.serializer(), c).toByteArray())))
        val id = when (provider) { Payments.AZUL -> merged["merchantId"]; Payments.PAYPAL -> merged["clientId"]; else -> merged["merchantNumber"] }.orEmpty()
        val accounts = Payments.parseAccounts(repo.currentSettings().payAccounts).filter { it.provider != provider } + Payments.Account(provider, env, id.takeLast(4))
        repo.applyLocal(Op.SaveSettings(mapOf("payAccounts" to Payments.formatAccounts(accounts))), who, "Nube")
    }

    fun remove(repo: Repository, provider: String, who: String) {
        repo.metaPut(key(provider), "")
        val s = repo.currentSettings()
        val accounts = Payments.parseAccounts(s.payAccounts).filter { it.provider != provider }
        val values = mutableMapOf("payAccounts" to Payments.formatAccounts(accounts))
        // Si los depósitos se cobraban con ese proveedor, se apagan (la página deja de pedir depósito al instante).
        if (s.payDepositProvider == provider) values["payDeposit"] = "false"
        if (provider == Payments.PAYPAL) { values["payDepositPaypal"] = "false"; values["payLinkPaypal"] = "false" }
        repo.applyLocal(Op.SaveSettings(values), who, "Nube")
    }

    /** Prueba las claves: CardNET abre una sesión de prueba; de Azul se revisa el formato (su página no tiene consulta sin certificado). */
    fun test(repo: Repository, provider: String): String {
        val c = creds(repo, provider) ?: throw ApiError(HttpStatusCode.BadRequest, "${Payments.providerName(provider)} no está conectado")
        return when (provider) {
            Payments.PAYPAL -> {
                paypalTest(paypalKeysOf(repo)!!)
                "PayPal respondió bien: las claves funcionan (${if (c.env == REAL) "cuenta real" else "sandbox de pruebas"})."
            }
            Payments.CARDNET -> {
                cardnetSession(c, "PRUEBA" + Secure.digits(4), 100, "https://localhost/ok", "https://localhost/no")
                "CardNET respondió bien: las claves funcionan (${if (c.env == REAL) "ambiente real" else "ambiente de pruebas"})."
            }
            else -> "Claves de Azul guardadas (${if (c.env == REAL) "ambiente real" else "ambiente de pruebas"}). Haz una reserva de prueba para ver la página de pago."
        }
    }

    // ---------- Cobro ----------

    /** Número de orden: único, corto (Azul acepta hasta 15). */
    /** Número de orden único (13 letras y números: Azul acepta hasta 15). Dos cobros del mismo segundo no pueden repetirlo. */
    fun newOrder(): String = "V" + (System.currentTimeMillis() / 1000).toString(36).uppercase() + Secure.code(6)

    private val pending = ConcurrentHashMap.newKeySet<Long>()
    private val sweeper by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "cobros").apply { isDaemon = true } }.also { ex ->
            ex.scheduleWithFixedDelay({ pending.toList().forEach { id -> runCatching { if (!sweep(tenants.repo(id))) pending.remove(id) } } }, 2, 2, TimeUnit.MINUTES)
        }
    }

    /** Empieza un cobro (queda pendiente). */
    fun start(businessId: Long, repo: Repository, op: Op.StartPayment): Long {
        val id = repo.applyLocal(op, "Página de reservas", "Página de reservas", MAIN_BRANCH, UUID.randomUUID().toString()).toString().trim('"').toLong()
        pending += businessId
        sweeper
        return id
    }

    /**
     * Cierra los cobros que nadie terminó. Devuelve si quedan pendientes.
     * Antes de darlos por vencidos se le pregunta al banco (CardNET o PayPal): si el cliente pagó y cerró la página, el pago se anota.
     * Si el banco no responde, se espera hasta una hora más antes de soltar la hora (Azul no tiene consulta: una aprobación
     * firmada que llegue tarde igual se anota).
     */
    fun sweep(repo: Repository, now: Long = System.currentTimeMillis()): Boolean {
        var before = now - Payments.HOLD_MINUTES * 60_000
        for (p in repo.db.paymentQueries.stale(before).executeAsList()) {
            if (p.provider != Payments.CARDNET && p.provider != Payments.PAYPAL) continue
            val o = checked(repo, p, now)
            if (o?.status == Payments.APPROVED) { record(repo, p, o); repo.metaPut("paysk.${p.id}", "") }
            else if (o == null && p.createdAt > now - (Payments.HOLD_MINUTES + 60) * 60_000) before = minOf(before, p.createdAt)
        }
        if (repo.db.paymentQueries.stale(before).executeAsList().isNotEmpty())
            repo.applyLocal(Op.ExpirePayments(before), "Nube", "Nube", MAIN_BRANCH)
        return repo.db.paymentQueries.stale(now + 1).executeAsList().isNotEmpty()
    }

    /** Última consulta al banco de cada cobro (orden → hora y respuesta): las páginas llaman [sweep] seguido y no hay que preguntar cada vez. */
    private val lastCheck = ConcurrentHashMap<String, Pair<Long, PayOutcome?>>()
    private fun checked(repo: Repository, p: Payment, now: Long): PayOutcome? {
        lastCheck[p.orderNumber]?.let { (at, o) -> if (now - at in 0 until 2 * 60_000) return o }
        if (lastCheck.size > 5_000) lastCheck.clear()
        return gatewayStatus(repo, p).also { lastCheck[p.orderNumber] = now to it }
    }

    /**
     * Pregunta al banco cómo terminó un cobro de un negocio (sin cobrar nada). Solo CardNET y PayPal tienen consulta.
     * null = no se pudo saber (o el proveedor no tiene consulta).
     */
    fun gatewayStatus(repo: Repository, p: Payment): PayOutcome? = runCatching {
        val saved = repo.metaGet("paysk.${p.id}").orEmpty()
        when (p.provider) {
            Payments.CARDNET -> {
                val c = creds(repo, Payments.CARDNET) ?: return null
                val (session, sk) = saved.split('|').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
                if (session.isBlank()) PayOutcome(Payments.EXPIRED, message = "No llegó a la página del banco") else cardnetResult(c, session, sk)
            }
            Payments.PAYPAL -> {
                val k = paypalKeysOf(repo) ?: return null
                if (saved.isBlank()) PayOutcome(Payments.EXPIRED, message = "No llegó a PayPal") else paypalOrder(k, saved, p.usd)
            }
            else -> null
        }
    }.getOrNull()

    fun record(repo: Repository, p: Payment, o: PayOutcome) {
        repo.applyLocal(Op.SetPaymentResult(p.id, o.status, o.authCode, o.card, o.message, o.ref), "Nube", "Nube", MAIN_BRANCH)
    }

    // ---------- CardNET (sesión → su página → consulta del resultado) ----------

    fun cardnetSession(c: PayCreds, order: String, amount: Long, returnUrl: String, cancelUrl: String, ip: String = ""): Pair<String, String> {
        val body = buildJsonObject {
            put("TransactionType", "0200"); put("CurrencyCode", "214")
            put("AcquiringInstitutionCode", c.fields["acquiringCode"].orEmpty().ifBlank { "349" })
            put("MerchantType", c.fields["merchantType"].orEmpty()); put("MerchantNumber", c.fields["merchantNumber"].orEmpty())
            put("MerchantTerminal", c.fields["merchantTerminal"].orEmpty())
            put("MerchantName", cardnetName(c.fields["merchantName"].orEmpty()))
            put("ReturnUrl", returnUrl); put("CancelUrl", cancelUrl); put("PageLanguaje", "ESP")
            put("OrdenId", order); put("TransactionId", Secure.digits(6))
            put("Amount", amount.toString()); put("Tax", "0"); put("Ipclient", ip.take(15))
        }.toString()
        val (code, text) = runCatching { http("POST", cardnetBase(c.env) + "/sessions", body) }
            .getOrElse { throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con CardNET. Inténtalo otra vez.") }
        val j = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull()
        val session = j?.get("SESSION")?.jsonPrimitive?.contentOrNull
        val sk = j?.get("session-key")?.jsonPrimitive?.contentOrNull
        if (code !in 200..299 || session.isNullOrBlank() || sk.isNullOrBlank())
            throw ApiError(HttpStatusCode.BadGateway, "CardNET no aceptó el pedido (${code}). Revisa las claves en Configuración → Cobros en línea.")
        return session to sk
    }

    /** Pregunta a CardNET cómo terminó la sesión (la vuelta del navegador no trae firma: esto es lo único que vale). */
    fun cardnetResult(c: PayCreds, session: String, sk: String): PayOutcome? {
        val (code, text) = runCatching { http("GET", cardnetBase(c.env) + "/sessions/" + session + "?sk=" + sk, null) }.getOrNull() ?: return null
        if (code == 404) return PayOutcome(Payments.EXPIRED, message = "La sesión del banco venció")
        if (code !in 200..299) return null
        val j = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return null
        fun g(k: String) = j[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        val rc = g("ResponseCode")
        if (rc.isBlank()) return null
        return if (rc == "00") PayOutcome(Payments.APPROVED, g("AuthorizationCode"), maskCard(g("CreditCardNumber")), g("RetrievalReferenceNumber"))
        else PayOutcome(Payments.DECLINED, card = maskCard(g("CreditCardNumber")), message = declineText(rc, g("ResponseMessage")))
    }
}
