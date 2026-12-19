package com.vitrinapos.fiscal

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime

/** Estados que devuelve la DGII. */
enum class DgiiStatus(val code: Int, val label: String) {
    NOT_FOUND(0, "No encontrado"), ACCEPTED(1, "Aceptado"), REJECTED(2, "Rechazado"),
    IN_PROCESS(3, "En proceso"), CONDITIONAL(4, "Aceptado condicional");

    companion object {
        fun of(code: Int?, text: String?): DgiiStatus = entries.firstOrNull { it.code == code }
            ?: text?.let { t -> entries.firstOrNull { t.contains(it.label, ignoreCase = true) } }
            ?: IN_PROCESS
    }
}

data class DgiiResult(val status: DgiiStatus, val trackId: String = "", val message: String = "", val sequenceUsed: Boolean = true)

/**
 * Falla al hablar con la DGII. [retry]: se puede volver a intentar más tarde.
 * [auth]: la DGII no aceptó el certificado (al pedir la sesión). Es un problema del negocio, no de un comprobante:
 * ningún comprobante pasa a "Con error" por esto.
 */
class DgiiException(message: String, val http: Int = 0, val retry: Boolean = true, val auth: Boolean = false) : IOException(message)

/**
 * Servicios web de la DGII (Descripción Técnica Servicios DGII):
 * autenticación con semilla firmada, recepción de e-CF, recepción de resumen de consumo (RFCE),
 * consulta de resultado por TrackId y anulación de rangos.
 */
class DgiiClient(
    private val env: DgiiEnv,
    private val signer: (String) -> String,
    private val http: Http = Http.Default,
) {
    /** Transporte HTTP (reemplazable en las pruebas). */
    interface Http {
        fun get(url: String, headers: Map<String, String>): Pair<Int, String>
        fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String>

        object Default : Http {
            override fun get(url: String, headers: Map<String, String>): Pair<Int, String> {
                val c = open(url, headers)
                c.requestMethod = "GET"
                return read(c)
            }

            override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> {
                val c = open(url, headers)
                val boundary = "----VitrinaPOS" + System.nanoTime()
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                val body = ("--$boundary\r\nContent-Disposition: form-data; name=\"xml\"; filename=\"$fileName\"\r\nContent-Type: text/xml\r\n\r\n").toByteArray() +
                    xml.toByteArray(Charsets.UTF_8) + "\r\n--$boundary--\r\n".toByteArray()
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
                return read(c)
            }

            private fun open(url: String, headers: Map<String, String>) = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 45_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "VitrinaPOS")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }

            private fun read(c: HttpURLConnection): Pair<Int, String> = try {
                val code = c.responseCode
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                code to text
            } finally { c.disconnect() }
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private var token: String? = null
    private var tokenUntil: Long = 0

    private val ecfBase get() = "https://ecf.dgii.gov.do/${env.path}"
    private val fcBase get() = "https://fc.dgii.gov.do/${env.path}"

    /** Token de sesión: se pide una semilla, se firma con el certificado y se cambia por el token. */
    @Synchronized
    fun token(now: Long = System.currentTimeMillis()): String {
        token?.let { if (now < tokenUntil - 60_000) return it }
        token = null
        val (c1, seed) = call { http.get("$ecfBase/autenticacion/api/autenticacion/semilla", emptyMap()) }
        if (c1 != 200 || !seed.contains("SemillaModel")) throw DgiiException("La DGII no entregó la semilla (HTTP $c1)", c1)
        val signed = signer(seed)
        val (c2, body) = call { http.postXml("$ecfBase/autenticacion/api/autenticacion/validarsemilla", "semilla.xml", signed, emptyMap()) }
        // 4xx: la DGII no aceptó la firma de la semilla (certificado vencido, revocado o no registrado). Se reintenta más tarde.
        if (c2 != 200) throw DgiiException(dgiiMessage(body).ifBlank { "La DGII no aceptó la autenticación (HTTP $c2)" }, c2, retry = true, auth = c2 in 400..499)
        val o = parseObject(body) ?: throw DgiiException("Respuesta de autenticación que no se pudo leer (HTTP $c2)", c2)
        val t = o.str("token") ?: throw DgiiException("Respuesta de autenticación sin token")
        token = t
        tokenUntil = o.str("expira")?.let { runCatching { OffsetDateTime.parse(it.trim()).toInstant().toEpochMilli() }.getOrNull() } ?: (now + 50 * 60_000)
        return t
    }

    fun clearToken() { token = null }

    /** Ya hay una sesión con la DGII (la DGII aceptó el certificado). */
    val hasToken: Boolean get() = token != null

    /** Envía un e-CF completo. Devuelve el TrackId para consultar el resultado. */
    fun sendEcf(fileName: String, signedXml: String): DgiiResult {
        val (code, body) = authed { postXml("$ecfBase/recepcion/api/facturaselectronicas", fileName, signedXml, it) }
        if (code !in 200..299) throw DgiiException(dgiiMessage(body).ifBlank { "La DGII rechazó el envío (HTTP $code)" }, code, retry = code >= 500 || code == 429)
        // Si la DGII respondió bien pero no se entiende la respuesta, puede que sí lo haya recibido: se verifica después.
        val o = parseObject(body) ?: throw DgiiException("Respuesta de la DGII que no se pudo leer (HTTP $code)", code, retry = true)
        val track = o.str("trackId") ?: throw DgiiException(o.str("mensaje") ?: o.str("error") ?: "Respuesta sin TrackId", code, retry = false)
        return DgiiResult(DgiiStatus.IN_PROCESS, track, o.str("mensaje") ?: "")
    }

    /** Envía el resumen de una factura de consumo menor de RD$250,000. La respuesta trae el estado al momento. */
    fun sendRfce(fileName: String, signedXml: String): DgiiResult {
        val (code, body) = authed { postXml("$fcBase/recepcionfc/api/recepcion/ecf", fileName, signedXml, it) }
        if (code >= 500 || code == 401 || code == 429) throw DgiiException("La DGII no pudo recibir el resumen (HTTP $code)", code)
        // Una respuesta que no se entiende (página de mantenimiento, por ejemplo) no se da por rechazo: se verifica después.
        val o = parseObject(body) ?: throw DgiiException(body.take(200).ifBlank { "Respuesta vacía (HTTP $code)" }, code, retry = true)
        val status = DgiiStatus.of(o["codigo"]?.let { (it as? JsonPrimitive)?.intOrNull }, o.str("estado"))
        val used = o.str("secuenciaUtilizada")?.toBooleanStrictOrNull() ?: true
        return DgiiResult(status, "", messages(o), used)
    }

    /** Resultado de un e-CF enviado. */
    fun status(trackId: String): DgiiResult {
        val (code, body) = authed { get("$ecfBase/consultaresultado/api/consultas/estado?trackid=$trackId", it) }
        if (code !in 200..299) throw DgiiException("No se pudo consultar el estado (HTTP $code)", code)
        val o = parseObject(body) ?: throw DgiiException("Respuesta de la DGII que no se pudo leer al consultar el estado", code)
        val status = DgiiStatus.of(o["codigo"]?.let { (it as? JsonPrimitive)?.intOrNull }, o.str("estado"))
        return DgiiResult(status, trackId, messages(o))
    }

    /**
     * TrackIds que la DGII tiene de un e-NCF (Consulta de TrackIds). La DGII pide usarla antes de reenviar tras un corte:
     * nunca se reenvía sin verificar. Lista vacía = la DGII no lo tiene.
     */
    fun trackIds(rnc: String, encf: String): List<DgiiResult> {
        val (code, body) = authed { get("$ecfBase/consultatrackids/api/trackids/consulta?rncemisor=$rnc&encf=$encf", it) }
        if (code == 404) return emptyList()
        if (code !in 200..299) throw DgiiException("No se pudo consultar el e-NCF $encf (HTTP $code)", code)
        val el = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: throw DgiiException("Respuesta de la DGII que no se pudo leer al consultar el e-NCF", code)
        val list = (el as? JsonArray)?.toList() ?: listOf(el)
        return list.mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val t = o.str("trackId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DgiiResult(DgiiStatus.of(null, o.str("estado")), t, o.str("estado").orEmpty())
        }.filter { it.status != DgiiStatus.NOT_FOUND }
    }

    /** Estado de un resumen de consumo (RFCE) ya enviado (ConsultaRFCE). NOT_FOUND = la DGII no lo tiene. */
    fun rfceStatus(rnc: String, encf: String, securityCode: String): DgiiResult {
        val q = "RNC_Emisor=$rnc&ENCF=$encf&Cod_Seguridad_eCF=" + java.net.URLEncoder.encode(securityCode, "UTF-8")
        val (code, body) = authed { get("$fcBase/consultarfce/api/Consultas/Consulta?$q", it) }
        if (code == 404) return DgiiResult(DgiiStatus.NOT_FOUND)
        if (code !in 200..299) throw DgiiException("No se pudo consultar el resumen $encf (HTTP $code)", code)
        val o = parseObject(body) ?: throw DgiiException("Respuesta de la DGII que no se pudo leer al consultar el resumen", code)
        val status = DgiiStatus.of(o["codigo"]?.let { (it as? JsonPrimitive)?.intOrNull ?: (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }, o.str("estado"))
        return DgiiResult(status, "", messages(o), o.str("secuenciaUtilizada")?.toBooleanStrictOrNull() ?: true)
    }

    /** Estado de una e-CF según la DGII (Consulta Estado e-CF) y el monto total que tiene registrado. */
    data class EcfState(val status: DgiiStatus, val total: String?, val message: String)

    /**
     * Consulta Estado e-CF: si la DGII tiene una e-CF (de cualquier emisor) y en qué estado está. Se usa para confirmar
     * las facturas que llegan al receptor antes de creerles. Una respuesta que no se entiende es un error (se reintenta),
     * nunca un "no existe".
     */
    fun ecfState(issuerRnc: String, encf: String, buyerRnc: String, securityCode: String): EcfState {
        val enc = { v: String -> java.net.URLEncoder.encode(v, "UTF-8") }
        val q = "rncemisor=${enc(issuerRnc)}&ncfelectronico=${enc(encf)}&rnccomprador=${enc(buyerRnc)}&codigoseguridad=${enc(securityCode)}"
        val (code, body) = authed { get("$ecfBase/consultaestado/api/consultas/estado?$q", it) }
        if (code !in 200..299) throw DgiiException("No se pudo consultar la e-CF $encf (HTTP $code)", code)
        val o = parseObject(body) ?: throw DgiiException("Respuesta de la DGII que no se pudo leer al consultar la e-CF $encf", code)
        val c = o.keys.firstOrNull { it.equals("codigo", true) }?.let { o[it] as? JsonPrimitive }
        val status = DgiiStatus.of(c?.intOrNull ?: c?.contentOrNull?.toIntOrNull(), o.str("estado"))
        return EcfState(status, o.str("montoTotal"), messages(o).ifBlank { o.str("estado").orEmpty() })
    }

    private fun parseObject(body: String): JsonObject? = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    /** Anula números que no se usaron. */
    fun voidRanges(fileName: String, signedXml: String): DgiiResult {
        val (code, body) = authed { postXml("$ecfBase/anulacionrangos/api/operaciones/anularrango", fileName, signedXml, it) }
        if (code !in 200..299) throw DgiiException(dgiiMessage(body).ifBlank { "La DGII no aceptó la anulación (HTTP $code)" }, code, retry = code >= 500 || code == 429)
        // Respuesta que no se puede leer (página de mantenimiento): no se sabe si se anuló; se vuelve a intentar (2.7c).
        val o = parseObject(body) ?: throw DgiiException("Respuesta de la DGII que no se pudo leer al anular números", code, retry = true)
        val msg = (listOfNotNull(o.str("nombre")) + messages(o).split(" · ")).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        val low = msg.lowercase()
        // "Las secuencias que está intentando anular han sido utilizadas" / "No fue posible anular…": no se anuló nada.
        if (("utilizadas" in low && "excepci" !in low) || "no fue posible" in low || "no es v" in low || "no está delegado" in low)
            throw DgiiException(msg.ifBlank { "La DGII no aceptó la anulación" }, code, retry = false)
        return DgiiResult(DgiiStatus.ACCEPTED, "", msg.ifBlank { "Anulados" })
    }

    // ---------------- Receptor electrónico (2.4b) ----------------

    /** Copia a la DGII de una aprobación o rechazo comercial (ACECF) firmado. */
    fun sendApproval(fileName: String, signedXml: String): DgiiResult {
        val (code, body) = authed { postXml("$ecfBase/aprobacioncomercial/api/aprobacioncomercial", fileName, signedXml, it) }
        if (code !in 200..299) throw DgiiException(dgiiMessage(body).ifBlank { "La DGII no recibió la aprobación comercial (HTTP $code)" }, code, retry = code >= 500 || code == 429)
        return DgiiResult(DgiiStatus.ACCEPTED, "", dgiiMessage(body))
    }

    /** Direcciones de los servicios de otro contribuyente electrónico, según el directorio de la DGII. */
    data class Directory(val reception: String, val approval: String, val auth: String)

    fun directory(rnc: String): Directory? {
        val (code, body) = authed { get("$ecfBase/consultadirectorio/api/consultas/obtenerdirectorioporrnc?RNC=$rnc", it) }
        if (code == 404 || body.isBlank()) return null
        if (code !in 200..299) throw DgiiException("No se pudo consultar el directorio de la DGII (HTTP $code)", code)
        val el = json.parseToJsonElement(body)
        val o = (if (el is JsonArray) el.firstOrNull() else el) as? JsonObject ?: return null
        return Directory(o.str("urlRecepcion").orEmpty(), o.str("urlAceptacion").orEmpty(), o.str("urlOpcional").orEmpty())
    }

    /**
     * Entrega una aprobación comercial al emisor de la factura, en su servicio publicado
     * ("/fe/aprobacioncomercial/api/ecf"). Si publica autenticación, primero se pide su semilla y se firma.
     */
    /**
     * Entrega una e-CF al receptor electrónico del cliente ("/fe/recepcion/api/ecf"). Devuelve su acuse de recibo (ARECF).
     */
    fun deliverEcf(dir: Directory, fileName: String, signedXml: String): String {
        val base = dir.reception.trimEnd('/').ifBlank { throw DgiiException("El cliente no tiene publicado su servicio de recepción", retry = false) }
        val (code, body) = call { http.postXml("$base/fe/recepcion/api/ecf", fileName, signedXml, receptorHeaders(dir)) }
        if (code !in 200..299) throw DgiiException(dgiiMessage(body).ifBlank { "El servicio del cliente no recibió la factura (HTTP $code)" }, code, retry = code >= 500 || code == 401 || code == 429)
        return body
    }

    private fun receptorHeaders(dir: Directory): Map<String, String> =
        dir.auth.trimEnd('/').takeIf { it.isNotBlank() }?.let { auth -> mapOf("Authorization" to "Bearer ${receptorToken(auth)}") } ?: emptyMap()

    fun deliverApproval(dir: Directory, fileName: String, signedXml: String) {
        val base = dir.approval.trimEnd('/').ifBlank { throw DgiiException("El emisor no tiene publicado su servicio de aprobación comercial", retry = false) }
        val headers = receptorHeaders(dir)
        val (code, body) = call { http.postXml("$base/fe/aprobacioncomercial/api/ecf", fileName, signedXml, headers) }
        if (code !in 200..299) throw DgiiException(dgiiMessage(body).ifBlank { "El emisor no recibió la aprobación comercial (HTTP $code)" }, code, retry = code >= 500)
    }

    /** Token del servicio de autenticación de otro contribuyente (mismo estándar que la DGII). */
    private fun receptorToken(base: String): String {
        val (c1, seed) = call { http.get("$base/fe/autenticacion/api/semilla", emptyMap()) }
        if (c1 != 200 || !seed.contains("SemillaModel", ignoreCase = true)) throw DgiiException("El emisor no entregó la semilla (HTTP $c1)", c1)
        val (c2, body) = call { http.postXml("$base/fe/autenticacion/api/validacioncertificado", "semilla.xml", signer(seed), emptyMap()) }
        if (c2 !in 200..299) throw DgiiException("El emisor no aceptó la autenticación (HTTP $c2)", c2)
        val token = runCatching { (json.parseToJsonElement(body) as JsonObject).str("token") }.getOrNull()
            ?: Regex("<token>([^<]+)</token>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)
        return token ?: throw DgiiException("El emisor no entregó el token", retry = false)
    }

    private fun authed(block: Http.(Map<String, String>) -> Pair<Int, String>): Pair<Int, String> {
        var r = call { http.block(mapOf("Authorization" to "Bearer ${token()}")) }
        if (r.first == 401) {
            clearToken()
            r = call { http.block(mapOf("Authorization" to "Bearer ${token()}")) }
            // Con una sesión recién dada, la DGII sigue sin aceptar: es el certificado, no el comprobante.
            if (r.first == 401) { clearToken(); throw DgiiException("La DGII no aceptó la sesión (HTTP 401)", 401, retry = true, auth = true) }
        }
        return r
    }

    private inline fun call(block: () -> Pair<Int, String>): Pair<Int, String> = try {
        block()
    } catch (e: DgiiException) {
        throw e
    } catch (e: Exception) {
        throw DgiiException("Sin conexión con la DGII: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun messages(o: JsonObject): String = when (val m = o["mensajes"]) {
        is JsonArray -> m.mapNotNull { (it as? JsonObject)?.let { x -> listOfNotNull(x.str("codigo"), x.str("valor")).joinToString(": ") } ?: (it as? JsonPrimitive)?.contentOrNull }.joinToString(" · ")
        else -> o.str("mensaje") ?: ""
    }

    private fun dgiiMessage(body: String): String {
        val t = body.trim()
        if (t.startsWith("\"")) return t.trim('"')
        return runCatching { (json.parseToJsonElement(t) as JsonObject).let { it.str("mensaje") ?: it.str("error") ?: it.str("title") ?: messages(it) } }.getOrNull() ?: t.take(200)
    }

    private fun JsonObject.str(k: String): String? {
        val key = keys.firstOrNull { it.equals(k, ignoreCase = true) } ?: return null
        return (this[key] as? JsonPrimitive)?.contentOrNull
    }

}
