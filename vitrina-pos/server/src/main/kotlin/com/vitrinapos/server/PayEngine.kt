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
data class PayOutcome(
    val status: String, val authCode: String = "", val card: String = "", val ref: String = "", val message: String = "", val verified: Boolean = true,
    /** Tarjeta guardada en el banco (Azul DataVault) o en PayPal: su clave, marca y vencimiento (AAAAMM). Nunca el número. */
    val vault: VaultCard? = null,
)

/** La clave de una tarjeta (o cuenta de PayPal) guardada en la pasarela, para volver a cobrar sin que el cliente esté. */
data class VaultCard(val token: String, val brand: String, val last4: String, val expires: String)

class PayEngine(private val tenants: Tenants, private val salidas: Salidas = Salidas()) {
    private val json = Json { ignoreUnknownKeys = true }

    // ---------- Bancos: límite de llamadas a la vez y corte cuando no contestan (incidente del 11/12) ----------
    // Cada banco (y su ambiente de pruebas, aparte) tiene como mucho [BANK_MAX] llamadas a la vez y, si deja de contestar,
    // se corta un minuto ("El banco no está contestando ahora; intenta en un minuto"). Un "no" del banco o un error de las
    // claves de un negocio no cuenta como "no contesta": solo la falta de respuesta, el tiempo vencido y los 5xx.

    /** El corte y el límite de [provider] en ese ambiente. */
    fun guard(provider: String, real: Boolean): Guard {
        val name = Payments.providerName(provider)
        return salidas.guard(provider.lowercase() + if (real) "" else "-pruebas", name + if (real) "" else " (pruebas)", BANK_MAX, Salidas.BANK_DOWN)
    }

    /** Si [provider] está cortado, lanza [ServiceDown] sin llamarlo (antes de apartar un cobro automático). */
    fun ensureUp(provider: String, real: Boolean) {
        if (provider == Payments.AZUL || provider == Payments.CARDNET || provider == Payments.PAYPAL) guard(provider, real).ensureUp()
    }

    private fun cardnet(c: PayCreds, method: String, url: String, body: String?): Pair<Int, String> =
        guard(Payments.CARDNET, c.env == REAL).call({ it.first >= 500 }) { http(method, url, body) }

    private fun paypal(k: PaypalKeys, method: String, url: String, body: String?, headers: Map<String, String>): Pair<Int, String> =
        guard(Payments.PAYPAL, k.live).call({ it.first >= 500 }) { paypalHttp(method, url, body, headers) }

    private fun azul(k: AzulApiKeys, url: String, body: String, headers: Map<String, String>): Pair<Int, String> =
        guard(Payments.AZUL, k.real).call({ it.first >= 500 }) { azulHttp(k, url, body, headers) }

    /** Llamada HTTP a CardNET (se cambia en las pruebas). Devuelve código y cuerpo. */
    var http: (method: String, url: String, body: String?) -> Pair<Int, String> = { method, url, body ->
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(BANK_TIMEOUT_S)).header("Accept", "application/json")
        if (body != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body))
        else b.method(method, HttpRequest.BodyPublishers.noBody())
        val r = client.sendWithin(b.build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(BANK_CONNECT_S)).build() }

    companion object {
        const val TEST = "TEST"
        const val REAL = "REAL"

        /** Llamadas a la vez a un mismo banco: un banco lento no puede tomar los 96 hilos de los pedidos. */
        const val BANK_MAX = 8
        /** Conectar: 5 s. Respuesta: 25 s (con el cuerpo, 30 s en total: ver sendWithin). */
        const val BANK_CONNECT_S = 5L
        const val BANK_TIMEOUT_S = 25L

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

        /**
         * Campos del formulario de la Página de Pago de Azul, con su AuthHash (HMAC-SHA512 de los campos en orden + la clave).
         * [save] = pedirle a Azul que guarde la tarjeta en su bóveda (DataVault) y nos devuelva una clave para volver a cobrar.
         * Según la documentación de Azul (tabla "Parámetros de Entrada" de la Página de Pago, columna HASH), SaveToDataVault
         * NO entra en el AuthHash: el hash es el mismo con o sin guardar. (Confirmado en la documentación; falta probarlo con claves reales.)
         */
        fun azulForm(c: PayCreds, order: String, amount: Long, approved: String, declined: String, cancel: String, save: Boolean = false): LinkedHashMap<String, String> {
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
            if (save) f["SaveToDataVault"] = "1"
            return f
        }

        /**
         * Página de Azul solo para guardar la tarjeta, SIN cobrar nada ("Creación Token Datavault": TrxType CREATE en
         * …/PaymentPage/?Datavault=1). Sirve para "Cambiar tarjeta".
         * Confirmado en la documentación: la dirección, TrxType CREATE con DataVaultToken vacío y los campos de la respuesta.
         * POR PROBAR con claves reales: el orden del AuthHash. La documentación dice "igual que una venta normal" y marca con HASH
         * estos campos; se usan en el orden de su tabla (sin moneda, orden ni monto, que no van en este mensaje).
         */
        fun azulTokenForm(c: PayCreds, approved: String, declined: String, cancel: String): LinkedHashMap<String, String> {
            val f = linkedMapOf(
                "MerchantId" to c.fields["merchantId"].orEmpty(), "MerchantName" to c.fields["merchantName"].orEmpty().take(25),
                "MerchantType" to c.fields["merchantType"].orEmpty().ifBlank { "ECommerce" },
                "ApprovedUrl" to approved, "TrxType" to "CREATE", "DataVaultToken" to "", "DeclinedUrl" to declined, "CancelUrl" to cancel,
                "UseCustomField1" to "0", "CustomField1Label" to "", "CustomField1Value" to "",
                "UseCustomField2" to "0", "CustomField2Label" to "", "CustomField2Value" to "",
            )
            val text = f.values.joinToString("") + c.fields["authKey"].orEmpty()
            f["AuthHash"] = hmac512(c.fields["authKey"].orEmpty(), text.toByteArray(Charsets.UTF_8))
            f["SaveToDataVault"] = "1"
            f["ShowTransactionResult"] = "0"
            f["Locale"] = "ES"
            return f
        }

        /** Página de Azul para guardar la tarjeta sin cobrar (documentación: misma Página de Pago con ?Datavault=1). */
        fun azulTokenPage(env: String) = (if (env == REAL) "https://pagos.azul.com.do/PaymentPage/" else "https://pruebas.azul.com.do/PaymentPage/") + "?Datavault=1"

        /**
         * Revisa la respuesta de "guardar la tarjeta" de Azul. Según la documentación, su hash lleva IsoCode, ResponseMessage,
         * ErrorDescription, CardNumber, DataVaultToken, DataVaultExpiration, DataVaultBrand y la clave (en UTF-16LE, como la de la venta).
         */
        fun azulTokenCheck(c: PayCreds, p: Map<String, String>): PayOutcome {
            val key = c.fields["authKey"].orEmpty()
            val text = listOf("IsoCode", "ResponseMessage", "ErrorDescription", "CardNumber", "DataVaultToken", "DataVaultExpiration", "DataVaultBrand")
                .joinToString("") { p[it].orEmpty() } + key
            if (!Secure.same(hmac512(key, text.toByteArray(Charsets.UTF_16LE)), p["AuthHash"].orEmpty().lowercase()))
                return PayOutcome(Payments.DECLINED, message = "La respuesta del banco no tiene una firma válida", verified = false)
            if (p["IsoCode"] != "00" || p["DataVaultToken"].isNullOrBlank())
                return PayOutcome(Payments.DECLINED, message = declineText(p["IsoCode"].orEmpty(), p["ErrorDescription"].orEmpty().ifBlank { p["ResponseMessage"].orEmpty() }))
            return PayOutcome(Payments.APPROVED, card = maskCard(p["CardNumber"].orEmpty()), vault = azulVault(p))
        }

        /** La tarjeta que Azul guardó (si la guardó): clave, marca, últimos 4 y vencimiento AAAAMM. */
        fun azulVault(p: Map<String, String>): VaultCard? {
            val token = p["DataVaultToken"]?.trim().orEmpty()
            if (token.isBlank() || token.length > 100) return null
            val digits = p["CardNumber"].orEmpty().filter { it.isDigit() }
            return VaultCard(token, brandName(p["DataVaultBrand"].orEmpty(), p["CardNumber"].orEmpty()), digits.takeLast(4), yyyymm(p["DataVaultExpiration"].orEmpty()))
        }

        /** "VISA", "mc", "MASTERCARD" → "Visa", "Mastercard"… (si no viene, por el primer número de la tarjeta). */
        fun brandName(raw: String, number: String = ""): String = when {
            raw.contains("visa", true) -> "Visa"
            raw.contains("master", true) || raw.equals("mc", true) -> "Mastercard"
            raw.contains("amex", true) || raw.contains("american", true) -> "Amex"
            raw.contains("discover", true) -> "Discover"
            raw.contains("diners", true) -> "Diners"
            raw.isNotBlank() -> raw.trim().lowercase().replaceFirstChar { it.uppercase() }.take(20)
            else -> maskCard(number).substringBefore(" ••", "").ifBlank { "Tarjeta" }
        }

        /** El vencimiento de la tarjeta en AAAAMM. Azul lo manda como AAAAMM (y en una parte de su documentación dice MMAA). */
        fun yyyymm(v: String): String {
            val d = v.filter { it.isDigit() }
            return when (d.length) {
                6 -> if (d.startsWith("20")) d else ""
                4 -> if (d.take(2).toInt() in 1..12) "20" + d.drop(2) + d.take(2) else ""
                else -> ""
            }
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
            // La clave de la tarjeta guardada (DataVaultToken) viaja en la respuesta pero NO va en su firma (así lo dice Azul):
            // solo se toma de una respuesta firmada y aprobada de esta misma orden.
            return PayOutcome(
                if (ok) Payments.APPROVED else Payments.DECLINED, p["AuthorizationCode"].orEmpty(), maskCard(p["CardNumber"].orEmpty()),
                p["AzulOrderId"].orEmpty().ifBlank { p["RRN"].orEmpty() },
                if (ok) "" else declineText(p["IsoCode"].orEmpty(), p["ErrorDescription"].orEmpty().ifBlank { p["ResponseMessage"].orEmpty() }),
                vault = if (ok) azulVault(p) else null,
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
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(BANK_TIMEOUT_S))
        headers.forEach { (k, v) -> b.header(k, v) }
        b.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body) else HttpRequest.BodyPublishers.noBody())
        val r = client.sendWithin(b.build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private fun paypalBase(k: PaypalKeys) = if (k.live) "https://api-m.paypal.com" else "https://api-m.sandbox.paypal.com"

    private fun paypalToken(k: PaypalKeys): String {
        val basic = Base64.getEncoder().encodeToString("${k.clientId}:${k.secret}".toByteArray())
        val (code, text) = runCatching { paypal(k, "POST", paypalBase(k) + "/v1/oauth2/token", "grant_type=client_credentials",
            mapOf("Authorization" to "Basic $basic", "Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")) }
            .getOrElse { if (it is ServiceDown || it is OutboundInTransaction) throw it; throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con PayPal. Inténtalo otra vez.") }
        val t = runCatching { json.parseToJsonElement(text).jsonObject["access_token"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        if (code !in 200..299 || t.isNullOrBlank()) throw ApiError(HttpStatusCode.BadGateway, "PayPal no aceptó las claves")
        return t
    }

    fun usdValue(cents: Long) = String.format(java.util.Locale.US, "%d.%02d", cents / 100, cents % 100)

    /** Prueba las claves pidiendo un permiso a PayPal. */
    fun paypalTest(k: PaypalKeys) { paypalToken(k) }

    /** Crea el pedido y devuelve su número y la dirección para aprobarlo en PayPal. */
    fun paypalCreate(k: PaypalKeys, order: String, usd: Long, description: String, returnUrl: String, cancelUrl: String, brand: String = "Vitrina POS", vault: Boolean = false): Pair<String, String> {
        val body = buildJsonObject {
            put("intent", "CAPTURE")
            put("purchase_units", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("reference_id", order); put("custom_id", order); put("description", description.take(120))
                    put("amount", buildJsonObject { put("currency_code", "USD"); put("value", usdValue(usd)) })
                })
            })
            put("payment_source", buildJsonObject { put("paypal", buildJsonObject {
                put("experience_context", buildJsonObject {
                    put("brand_name", brand.take(120).ifBlank { "Vitrina POS" }); put("locale", "es-DO"); put("user_action", "PAY_NOW")
                    put("shipping_preference", "NO_SHIPPING"); put("return_url", returnUrl); put("cancel_url", cancelUrl)
                })
                // "Guardar al pagar" (vault with purchase, Orders v2): PayPal guarda la cuenta al cobrar y devuelve su vault id.
                if (vault) put("attributes", buildJsonObject { put("vault", buildJsonObject {
                    put("store_in_vault", "ON_SUCCESS"); put("usage_type", "MERCHANT"); put("usage_pattern", "SUBSCRIPTION_PREPAID")
                    put("customer_type", "CONSUMER"); put("permit_multiple_payment_tokens", false)
                }) })
            }) })
        }.toString()
        val (code, text) = runCatching { paypal(k, "POST", paypalBase(k) + "/v2/checkout/orders", body,
            mapOf("Authorization" to "Bearer ${paypalToken(k)}", "Content-Type" to "application/json", "PayPal-Request-Id" to order)) }
            .getOrElse { if (it is ApiError || it is OutboundInTransaction) throw it; throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con PayPal. Inténtalo otra vez.") }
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
        val (code, text) = runCatching { paypal(k, "POST", paypalBase(k) + "/v2/checkout/orders/$orderId/capture", "{}",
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
        val (code, text) = runCatching { paypal(k, "GET", paypalBase(k) + "/v2/checkout/orders/$orderId", null,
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
        // Cuenta guardada al pagar: payment_source.paypal.attributes.vault.id (con status VAULTED).
        val v = runCatching { j["payment_source"]!!.jsonObject["paypal"]!!.jsonObject["attributes"]!!.jsonObject["vault"]!!.jsonObject }.getOrNull()
        val vaultId = v?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { v["status"]?.jsonPrimitive?.contentOrNull.let { s -> s == null || s == "VAULTED" } }
        return PayOutcome(Payments.APPROVED, cap?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty().take(20), maskEmail(email) ?: "PayPal", orderId,
            vault = vaultId?.takeIf { it.isNotBlank() && it.length <= 255 }?.let { VaultCard(it, "PayPal", maskEmail(email).orEmpty(), "") })
    }

    /**
     * Cobra con la cuenta de PayPal guardada, sin que el cliente esté (pedido de un solo paso con payment_source.paypal.vault_id).
     * [requestId] va en PayPal-Request-Id: PayPal lo exige en estos pedidos y, si se repite (por ejemplo después de un corte),
     * devuelve el MISMO pedido en vez de cobrar otra vez (lo guarda 6 horas). Devuelve el resultado y el número del pedido;
     * null = no se supo (no respondió): se vuelve a preguntar con el mismo [requestId], nunca con uno nuevo.
     */
    fun paypalChargeVault(k: PaypalKeys, vaultId: String, requestId: String, usd: Long, description: String): Pair<PayOutcome, String>? {
        val body = buildJsonObject {
            put("intent", "CAPTURE")
            put("purchase_units", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("reference_id", requestId); put("custom_id", requestId); put("description", description.take(120))
                    put("amount", buildJsonObject { put("currency_code", "USD"); put("value", usdValue(usd)) })
                })
            })
            put("payment_source", buildJsonObject { put("paypal", buildJsonObject {
                put("vault_id", vaultId)
                put("stored_credential", buildJsonObject { put("payment_initiator", "MERCHANT"); put("usage", "SUBSEQUENT"); put("usage_pattern", "SUBSCRIPTION_PREPAID") })
            }) })
        }.toString()
        val (code, text) = runCatching { paypal(k, "POST", paypalBase(k) + "/v2/checkout/orders", body,
            mapOf("Authorization" to "Bearer ${paypalToken(k)}", "Content-Type" to "application/json", "PayPal-Request-Id" to requestId, "Prefer" to "return=representation")) }
            .getOrElse { return null }
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val id = j?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (code in 200..299 && j != null) {
            return when (j["status"]?.jsonPrimitive?.contentOrNull) {
                "COMPLETED" -> paypalOutcome(j, id, usd) to id
                null -> null
                else -> (paypalOrder(k, id, usd) ?: return null) to id
            }
        }
        // 4xx con detalle: PayPal no cobró (cuenta sin fondos, vault id que ya no existe…). 5xx o sin cuerpo: no se sabe.
        if (code in 400..499 && j != null) {
            val issue = runCatching { j["details"]!!.jsonArray[0].jsonObject["issue"]!!.jsonPrimitive.content }.getOrNull() ?: j["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (issue == "DUPLICATE_INVOICE_ID" || code == 409) return null
            return PayOutcome(Payments.DECLINED, message = paypalIssue(issue)) to id
        }
        return null
    }

    /** Un problema de PayPal en palabras del cliente. */
    private fun paypalIssue(issue: String): String = when (issue) {
        "INSTRUMENT_DECLINED", "TRANSACTION_REFUSED" -> "PayPal no aprobó el pago con esa cuenta"
        "PAYER_ACTION_REQUIRED" -> "PayPal pide que entres a tu cuenta para aprobar el pago"
        "INVALID_RESOURCE_ID", "RESOURCE_NOT_FOUND" -> "La cuenta de PayPal guardada ya no está disponible"
        else -> "PayPal no aprobó el pago" + if (issue.isNotBlank()) " ($issue)" else ""
    }

    /** Borra en PayPal la cuenta guardada (DELETE /v3/vault/payment-tokens/{id}). Si no se puede, no pasa nada: aquí ya se borró. */
    fun paypalDeleteVault(k: PaypalKeys, vaultId: String): Boolean = runCatching {
        paypal(k, "DELETE", paypalBase(k) + "/v3/vault/payment-tokens/" + java.net.URLEncoder.encode(vaultId, "UTF-8"), null,
            mapOf("Authorization" to "Bearer ${paypalToken(k)}", "Accept" to "application/json")).first in 200..299
    }.getOrDefault(false)

    // ---------- Azul Webservices (API JSON): cobrar con la tarjeta guardada, consultar y borrar la clave ----------
    // Confirmado en la documentación de Azul (dev.azul.com.do): direcciones, encabezados Auth1/Auth2, certificado de cliente
    // (autenticación mutua), venta con DataVaultToken sin número de tarjeta (TrxType "Sale"), VerifyPayment por CustomOrderId
    // (devuelve Found) y ProcessDatavault con TrxType "DELETE". POR PROBAR con claves reales: todo el camino de punta a punta.

    /** Claves del API de Azul (las da Azul al afiliarse al API, aparte de las de la Página de Pago). */
    /**
     * Claves del API de Azul. El certificado de cliente es un archivo (.p12) en [certPath] (el de Vitrina POS, que pone
     * vitrina-cobros) o viene en [certBytes] (el de cada negocio, guardado cifrado en su base junto con sus claves).
     */
    class AzulApiKeys(val store: String, val auth1: String, val auth2: String, val channel: String, val real: Boolean, val certPath: String, val certPass: String,
        val certBytes: ByteArray? = null)

    /** Llamada al API JSON de Azul (se cambia en las pruebas): dirección, cuerpo y encabezados; devuelve código y cuerpo. */
    var azulHttp: (AzulApiKeys, String, String, Map<String, String>) -> Pair<Int, String> = { keys, url, body, headers ->
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(BANK_TIMEOUT_S)).POST(HttpRequest.BodyPublishers.ofString(body))
        headers.forEach { (k, v) -> b.header(k, v) }
        val r = azulClient(keys).sendWithin(b.build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private val azulClients = ConcurrentHashMap<String, HttpClient>()
    /** Conexión con el certificado de cliente que entrega Azul (archivo .p12 con su contraseña). */
    private fun azulClient(k: AzulApiKeys): HttpClient = azulClients.getOrPut(k.certPath + "|" + k.certPass.hashCode() + "|" + (k.certBytes?.contentHashCode() ?: 0)) {
        val ks = java.security.KeyStore.getInstance("PKCS12")
        (k.certBytes?.inputStream() ?: java.io.FileInputStream(k.certPath)).use { ks.load(it, k.certPass.toCharArray()) }
        val kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, k.certPass.toCharArray()) }
        val ssl = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        HttpClient.newBuilder().sslContext(ssl).connectTimeout(Duration.ofSeconds(BANK_CONNECT_S)).build()
    }
    private fun azulApiUrl(k: AzulApiKeys, alt: Boolean = false) = when {
        !k.real -> "https://pruebas.azul.com.do/webservices/JSON/Default.aspx"
        alt -> "https://contpagos.azul.com.do/Webservices/JSON/default.aspx"
        else -> "https://pagos.azul.com.do/webservices/JSON/Default.aspx"
    }
    private fun azulPost(k: AzulApiKeys, method: String, body: String, alt: Boolean = false): Pair<Int, String> =
        azul(k, azulApiUrl(k, alt) + method, body, mapOf("Content-Type" to "application/json", "Auth1" to k.auth1, "Auth2" to k.auth2))

    /**
     * Venta con la tarjeta guardada (sin número de tarjeta). [order] va como OrderNumber y CustomOrderId (para consultarla después).
     * null = no se sabe si se cobró (no respondió, se cortó, o Azul dijo que ya la había recibido): se consulta con [azulVerify]
     * antes de cualquier otro intento.
     */
    fun azulSaleToken(k: AzulApiKeys, token: String, order: String, amount: Long): PayOutcome? {
        val body = buildJsonObject {
            put("Channel", k.channel); put("Store", k.store); put("CardNumber", ""); put("Expiration", ""); put("CVC", "")
            put("PosInputMode", "E-Commerce"); put("TrxType", "Sale"); put("Amount", amount.toString()); put("Itbis", "000")
            put("CurrencyPosCode", "$"); put("Payments", "1"); put("Plan", "0"); put("AcquirerRefData", "1")
            put("OrderNumber", order); put("CustomOrderId", order); put("DataVaultToken", token); put("SaveToDataVault", "0"); put("ForceNo3DS", "1")
        }.toString()
        // Sin respuesta, no se repite la venta (ni por el sitio alterno): podría haberse cobrado. Se consulta primero.
        val (code, text) = runCatching { azulPost(k, "", body) }.getOrElse { return null }
        if (code !in 200..299) return null
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        fun g(f: String) = j[f]?.jsonPrimitive?.contentOrNull.orEmpty()
        val rc = g("ResponseCode")
        val iso = g("IsoCode").ifBlank { g("ISOCode") }
        return when {
            rc.equals("ISO8583", true) && iso == "00" -> PayOutcome(Payments.APPROVED, g("AuthorizationCode"), maskCard(g("CardNumber")), g("AzulOrderId").ifBlank { g("RRN") })
            rc.equals("ISO8583", true) && iso.isNotBlank() -> PayOutcome(Payments.DECLINED, card = maskCard(g("CardNumber")), message = declineText(iso, g("ErrorDescription").ifBlank { g("ResponseMessage") }))
            // "Error" = Azul no procesó la venta. Menos estos: dicen que ya la había recibido, o que falló a la mitad. Se consulta.
            rc.equals("Error", true) && listOf("WRONG TRANSACTION STATE", "PROCESSING_ERROR").none { g("ErrorDescription").contains(it, true) } ->
                PayOutcome(Payments.DECLINED, message = "El banco no pudo procesar el cobro" + g("ErrorDescription").takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty())
            else -> null
        }
    }

    /**
     * Consulta una venta por su CustomOrderId (VerifyPayment), sin cobrar nada. APPROVED = se cobró ese monto; DECLINED = el banco la negó;
     * EXPIRED = Azul no la tiene (no se cobró). null = no se pudo saber. Si el sitio principal no responde, se pregunta al alterno.
     */
    fun azulVerify(k: AzulApiKeys, order: String, amount: Long): PayOutcome? {
        val body = buildJsonObject { put("Channel", k.channel); put("Store", k.store); put("CustomOrderId", order) }.toString()
        val (code, text) = runCatching { azulPost(k, "?VerifyPayment", body) }.getOrNull()
            ?: (if (k.real) runCatching { azulPost(k, "?VerifyPayment", body, alt = true) }.getOrNull() else null) ?: return null
        if (code !in 200..299) return null
        val j = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        fun g(f: String) = j[f]?.jsonPrimitive?.contentOrNull.orEmpty()
        val found = g("Found")
        if (found.equals("false", true)) return PayOutcome(Payments.EXPIRED, message = "El banco no tiene ese cobro")
        if (!found.equals("true", true)) return null
        val iso = g("IsoCode").ifBlank { g("ISOCode") }
        if (iso != "00") return PayOutcome(Payments.DECLINED, card = maskCard(g("CardNumber")), message = declineText(iso, g("ErrorDescription").ifBlank { g("ResponseMessage") }))
        if (g("Amount").trimStart('0').ifBlank { "0" } != amount.toString()) return PayOutcome(Payments.DECLINED, message = "El monto cobrado no corresponde", verified = false)
        return PayOutcome(Payments.APPROVED, g("AuthorizationCode"), maskCard(g("CardNumber")), g("AzulOrderId").ifBlank { g("RRN") })
    }

    /** Borra la tarjeta de la bóveda de Azul (ProcessDatavault, TrxType DELETE). Si no se puede, no pasa nada: aquí ya se borró. */
    fun azulDeleteToken(k: AzulApiKeys, token: String): Boolean = runCatching {
        val body = buildJsonObject { put("Channel", k.channel); put("Store", k.store); put("DataVaultToken", token); put("TrxType", "DELETE") }.toString()
        val (code, text) = azulPost(k, "?ProcessDatavault", body)
        code in 200..299 && json.parseToJsonElement(text).jsonObject.let { (it["IsoCode"] ?: it["ISOCode"])?.jsonPrimitive?.contentOrNull == "00" }
    }.getOrDefault(false)

    /** "ana.rosario@gmail.com" → "an••@gmail.com" (para reconocerlo sin mostrar la cuenta completa). */
    fun maskEmail(e: String?): String? = e?.takeIf { '@' in it }?.let { it.substringBefore('@').take(2) + "••@" + it.substringAfter('@') }

    /**
     * Claves del API de Azul de un negocio (Auth1, Auth2 y su certificado .p12 con la contraseña, guardados cifrados con las
     * demás claves). Sin ellas, Azul no puede cobrar con la tarjeta guardada: las membresías no se cobran solas con Azul.
     */
    fun azulApiKeysOf(repo: Repository): AzulApiKeys? {
        val c = creds(repo, Payments.AZUL) ?: return null
        val f = c.fields
        val cert = f["azulCert"]?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.isNotEmpty() } ?: return null
        if (f["auth1"].isNullOrBlank() || f["auth2"].isNullOrBlank() || f["merchantId"].isNullOrBlank()) return null
        return AzulApiKeys(f["merchantId"]!!, f["auth1"]!!, f["auth2"]!!, f["azulChannel"].orEmpty().ifBlank { "EC" }, c.env == REAL, "", f["azulCertPass"].orEmpty(), cert)
    }

    /** ¿El certificado del API de Azul abre con su contraseña? (se revisa al guardarlo, para no descubrirlo el día del cobro). */
    private fun certOpens(bytes: ByteArray, pass: String): Boolean = runCatching {
        java.security.KeyStore.getInstance("PKCS12").load(bytes.inputStream(), pass.toCharArray()); true
    }.getOrDefault(false)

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
        // Azul: además, opcional, su API para cobrar con la tarjeta guardada (Auth1, Auth2 y el certificado .p12 en base64 con su contraseña).
        val clean = fields.filterKeys { it in need || it in setOf("merchantType", "acquiringCode", "auth1", "auth2", "azulCertPass") }
            .mapValues { it.value.trim().take(200) }.filterValues { it.isNotEmpty() } +
            (fields["azulCert"]?.trim()?.takeIf { provider == Payments.AZUL && it.isNotEmpty() }?.let { cert ->
                if (cert.length > 90_000) throw ApiError(HttpStatusCode.BadRequest, "El certificado de Azul pesa demasiado")
                val bytes = runCatching { Base64.getDecoder().decode(cert) }.getOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "El certificado de Azul no es válido")
                if (!certOpens(bytes, fields["azulCertPass"].orEmpty())) throw ApiError(HttpStatusCode.BadRequest, "El certificado de Azul no abre con esa contraseña")
                mapOf("azulCert" to cert)
            } ?: emptyMap())
        val missing = need.filter { clean[it].isNullOrBlank() }
        // Al cambiar solo el ambiente se pueden dejar las claves que ya estaban.
        val old = creds(repo, provider)
        val merged = if (missing.isNotEmpty() && old != null) old.fields + clean else clean
        if (need.any { merged[it].isNullOrBlank() }) throw ApiError(HttpStatusCode.BadRequest, "Faltan datos: ${need.filter { merged[it].isNullOrBlank() }.joinToString(", ")}")
        if (provider == Payments.AZUL && merged["merchantId"].orEmpty().any { !it.isDigit() }) throw ApiError(HttpStatusCode.BadRequest, "El número de comercio de Azul lleva solo números")
        val c = PayCreds(provider, env, merged)
        repo.metaPut(key(provider), Base64.getEncoder().encodeToString(repo.platform.protect(json.encodeToString(PayCreds.serializer(), c).toByteArray())))
        val id = when (provider) { Payments.AZUL -> merged["merchantId"]; Payments.PAYPAL -> merged["clientId"]; else -> merged["merchantNumber"] }.orEmpty()
        val accounts = Payments.parseAccounts(repo.currentSettings().payAccounts).filter { it.provider != provider } +
            Payments.Account(provider, env, id.takeLast(4), vault = provider == Payments.AZUL && azulApiKeysOf(repo) != null)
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
            else -> "Claves de Azul guardadas (${if (c.env == REAL) "ambiente real" else "ambiente de pruebas"}). Haz una reserva de prueba para ver la página de pago." +
                (if (azulApiKeysOf(repo) != null) " El API de Azul está puesto: las membresías se pueden cobrar solas." else "")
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
    fun sweep(repo: Repository, now: Long = System.currentTimeMillis(), askBank: Boolean = true): Boolean {
        var before = now - Payments.HOLD_MINUTES * 60_000
        var unasked = false
        for (p in repo.db.paymentQueries.stale(before).executeAsList()) {
            if (p.provider != Payments.CARDNET && p.provider != Payments.PAYPAL) continue
            val o = if (askBank) checked(repo, p, now) else known(p, now).also { if (it == null) unasked = true }
            if (o?.status == Payments.APPROVED) { record(repo, p, o); repo.metaPut("paysk.${p.id}", "") }
            else if (o == null && p.createdAt > now - (Payments.HOLD_MINUTES + 60) * 60_000) before = minOf(before, p.createdAt)
        }
        if (repo.db.paymentQueries.stale(before).executeAsList().isNotEmpty())
            repo.applyLocal(Op.ExpirePayments(before), "Nube", "Nube", MAIN_BRANCH)
        // Sin preguntar (una página): los que faltan los pregunta la revisión de fondo dentro de 2 minutos.
        if (unasked) tenants.idOf(repo)?.let { pending += it; sweeper }
        return repo.db.paymentQueries.stale(now + 1).executeAsList().isNotEmpty()
    }

    /**
     * Lo mismo, desde una página (reservas, enlaces de pago): nunca espera al banco dentro del pedido. Usa la última
     * respuesta que se tiene del banco; lo que no se sabe todavía queda apartado y lo pregunta la revisión de fondo
     * (cada 2 minutos, en su propio hilo).
     */
    fun sweepLocal(repo: Repository, now: Long = System.currentTimeMillis()): Boolean = sweep(repo, now, askBank = false)

    /** Última consulta al banco de cada cobro (orden → hora y respuesta): las páginas llaman [sweep] seguido y no hay que preguntar cada vez. */
    private val lastCheck = ConcurrentHashMap<String, Pair<Long, PayOutcome?>>()
    private fun checked(repo: Repository, p: Payment, now: Long): PayOutcome? {
        lastCheck[p.orderNumber]?.let { (at, o) -> if (now - at in 0 until 2 * 60_000) return o }
        if (lastCheck.size > 5_000) lastCheck.clear()
        return gatewayStatus(repo, p).also { lastCheck[p.orderNumber] = now to it }
    }

    /** Lo último que dijo el banco de un cobro (sin preguntar), si es de hace menos de 5 minutos. */
    private fun known(p: Payment, now: Long): PayOutcome? = lastCheck[p.orderNumber]?.let { (at, o) -> if (now - at in 0 until 5 * 60_000) o else null }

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
        // Renovación de una membresía pagada en línea: se registra la venta (y se guarda la tarjeta si el cliente lo pidió).
        if (o.status == Payments.APPROVED && p.autoPayId != null) runCatching { onRenewalPaid(repo, p, o) }
        // Fiados (90): la cuota, el recargo o "pagar todo" pagado en línea manda su recibo (correo y WhatsApp), como en la tienda.
        if (o.status == Payments.APPROVED && p.linkId != null) runCatching { onFiadoPaid(repo, p) }
    }

    /** Lo pone el servidor: qué hacer cuando se paga en línea el enlace de un fiado (el recibo). */
    var onFiadoPaid: (Repository, Payment) -> Unit = { _, _ -> }

    /** Lo pone el servidor: qué hacer cuando se aprueba la renovación de una membresía (Cobros 2 · Parte B). */
    var onRenewalPaid: (Repository, Payment, PayOutcome) -> Unit = { _, _, _ -> }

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
        val (code, text) = runCatching { cardnet(c, "POST", cardnetBase(c.env) + "/sessions", body) }
            .getOrElse { if (it is ServiceDown || it is OutboundInTransaction) throw it; throw ApiError(HttpStatusCode.BadGateway, "No se pudo hablar con CardNET. Inténtalo otra vez.") }
        val j = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull()
        val session = j?.get("SESSION")?.jsonPrimitive?.contentOrNull
        val sk = j?.get("session-key")?.jsonPrimitive?.contentOrNull
        if (code !in 200..299 || session.isNullOrBlank() || sk.isNullOrBlank())
            throw ApiError(HttpStatusCode.BadGateway, "CardNET no aceptó el pedido (${code}). Revisa las claves en Configuración → Cobros en línea.")
        return session to sk
    }

    /** Pregunta a CardNET cómo terminó la sesión (la vuelta del navegador no trae firma: esto es lo único que vale). */
    fun cardnetResult(c: PayCreds, session: String, sk: String): PayOutcome? {
        val (code, text) = runCatching { cardnet(c, "GET", cardnetBase(c.env) + "/sessions/" + session + "?sk=" + sk, null) }.getOrNull() ?: return null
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
