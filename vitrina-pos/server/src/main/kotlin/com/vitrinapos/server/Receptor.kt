package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.fiscal.Receptor
import com.vitrinapos.fiscal.SignerCheck
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.jvm.javaio.toInputStream
import org.slf4j.LoggerFactory
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Servicios que la DGII exige a cada emisor electrónico como receptor (2.4b), publicados por la nube para cada negocio:
 *   https://<servidor>/dgii/<RNC>/fe/autenticacion/api/semilla            (GET)
 *   https://<servidor>/dgii/<RNC>/fe/autenticacion/api/validacioncertificado (POST, xml)
 *   https://<servidor>/dgii/<RNC>/fe/recepcion/api/ecf                     (POST, xml) -> acuse de recibo firmado
 *   https://<servidor>/dgii/<RNC>/fe/aprobacioncomercial/api/ecf           (POST, xml) -> HTTP 200 / 400
 * Las rutas no distinguen mayúsculas de minúsculas, como pide la DGII.
 *
 * Una firma que cuadra no basta (cualquiera puede hacerse un certificado): el certificado tiene que estar vigente, no ser
 * auto-firmado y ser del RNC o la cédula del documento ([SignerCheck]). Si el servidor tiene la carpeta DGII_CA_DIR con las
 * entidades certificadoras autorizadas por la DGII (.pem, .crt, .cer o .der), además se valida la cadena contra ellas.
 * Las facturas recibidas quedan "por verificar" hasta que la DGII confirme que existen.
 */
class ReceptorService(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("receptor")
    private data class Grant(val rnc: String, val until: Long)
    private val seeds = ConcurrentHashMap<String, Grant>()
    private val tokens = ConcurrentHashMap<String, Grant>()
    private val limit = RateLimiter(120)
    private val noTrustWarned = AtomicBoolean(false)
    @Volatile private var trustCache: Pair<String, SignerCheck.Trust?>? = null

    /** Entidades certificadoras autorizadas (DGII_CA_DIR, o la propiedad vitrina.dgiiCaDir). Sin carpeta, no se valida la cadena. */
    private fun trust(): SignerCheck.Trust? {
        val dir = (System.getProperty("vitrina.dgiiCaDir") ?: System.getenv("DGII_CA_DIR"))?.trim()
        if (dir.isNullOrEmpty()) {
            if (noTrustWarned.compareAndSet(false, true)) log.warn("Sin DGII_CA_DIR: no se valida la cadena de los certificados que llegan al receptor (sí la vigencia, el RNC y que no sean auto-firmados)")
            return null
        }
        trustCache?.let { (d, t) -> if (d == dir) return t }
        val t = runCatching { SignerCheck.Trust.fromDir(File(dir)) }.getOrNull()
        if (t == null) log.error("DGII_CA_DIR={} no tiene certificados raíz que se puedan leer: no se valida la cadena", dir)
        else log.info("Receptor: {} entidades certificadoras autorizadas", t.anchors.size)
        trustCache = dir to t
        return t
    }

    /** Revisa quién firmó; si no se puede confiar, lo anota (sin el documento) y devuelve el motivo. */
    /**
     * [strict]: el certificado tiene que decir el RNC esperado. Para una aprobación comercial sí (si no se aplica, no se
     * pierde nada); para una factura recibida no (muchas se firman con el certificado de la persona, con su cédula, y
     * la factura igual se confirma con la DGII antes de pasar a cuentas por pagar).
     */
    private fun signer(xml: String, expected: String?, rnc: String, what: String, now: Long, strict: Boolean = false): SignerCheck.Result =
        SignerCheck.check(xml, expected, now, trust(), strictId = strict || System.getenv("RECEPTOR_RNC_ESTRICTO") == "1").also {
            if (!it.ok) log.warn("Receptor {}: {} no aceptada: {} (certificado de {})", rnc, what, it.problem?.text, it.ids.joinToString().ifBlank { "nadie" })
            else it.mismatch?.let { m -> log.info("Receptor {}: {} aceptada con aviso: {} (certificado de {})", rnc, what, m.text, it.ids.joinToString().ifBlank { "nadie" }) }
        }

    private fun purge(now: Long) {
        seeds.entries.removeIf { it.value.until < now }
        tokens.entries.removeIf { it.value.until < now }
    }

    /** El xml que manda el otro contribuyente: campo "xml" de un formulario multipart (o el cuerpo tal cual). */
    private suspend fun ApplicationCall.xmlBody(): String {
        val size = request.header("Content-Length")?.toLongOrNull()
        if (size != null && size > MAX_XML) throw ApiError(HttpStatusCode.PayloadTooLarge, "El archivo es demasiado grande")
        if (request.contentType().match(ContentType.MultiPart.FormData)) {
            var xml: String? = null
            receiveMultipart(formFieldLimit = MAX_XML).forEachPart { part ->
                if (xml == null) when (part) {
                    is PartData.FileItem -> xml = String(part.provider().toInputStream().use { it.readLimited(MAX_XML.toInt() + 1) }.also { if (it.size > MAX_XML) throw ApiError(HttpStatusCode.PayloadTooLarge, "El archivo es demasiado grande") }, Charsets.UTF_8)
                    is PartData.FormItem -> if (part.name.equals("xml", true)) xml = part.value
                    else -> {}
                }
                part.dispose()
            }
            return xml ?: throw ApiError(HttpStatusCode.BadRequest, "Falta el archivo xml")
        }
        val bytes = receiveChannel().toInputStream().use { it.readLimited(MAX_XML.toInt() + 1) }
        if (bytes.size > MAX_XML) throw ApiError(HttpStatusCode.PayloadTooLarge, "El archivo es demasiado grande")
        return String(bytes, Charsets.UTF_8)
    }

    private fun ApplicationCall.bearerToken() = request.header("Authorization")?.substringAfter(' ', "")?.trim()?.takeIf { it.isNotBlank() }

    private fun requireToken(call: ApplicationCall, rnc: String) {
        val t = call.bearerToken()
        val g = t?.let { tokens[it] }
        if (g == null || g.rnc != rnc || g.until < System.currentTimeMillis()) throw ApiError(HttpStatusCode.Unauthorized, "Token no válido o vencido")
    }

    suspend fun handle(call: ApplicationCall, rnc: String, path: String, post: Boolean) {
        val now = System.currentTimeMillis()
        purge(now)
        if (!limit.allow("rec:${call.request.header("X-Forwarded-For") ?: ""}:$rnc")) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas solicitudes")
        val businessId = s.control.receptorBusiness(rnc) ?: throw ApiError(HttpStatusCode.NotFound, "Receptor no encontrado")
        val repo = s.tenants.repo(businessId)
        when {
            !post && path == "fe/autenticacion/api/semilla" -> {
                val value = Secure.token(32)
                seeds[value] = Grant(rnc, now + 5 * 60_000L)
                call.respondText(Receptor.seed(value, now), ContentType.Application.Xml)
            }
            post && path == "fe/autenticacion/api/validacioncertificado" -> {
                val signed = call.xmlBody()
                val value = Receptor.seedValue(signed)
                val grant = value?.let { seeds.remove(it) }
                if (grant == null || grant.rnc != rnc || grant.until < now || !signer(signed, null, rnc, "semilla", now).ok)
                    throw ApiError(HttpStatusCode.Unauthorized, "La semilla firmada no es válida")
                val token = Secure.token(32)
                val until = now + TOKEN_TTL
                tokens[token] = Grant(rnc, until)
                val iso = { t: Long -> java.time.Instant.ofEpochMilli(t).toString().substringBefore('.').removeSuffix("Z") + "Z" }
                val accept = call.request.header("Accept").orEmpty().lowercase()
                if ("xml" in accept && "json" !in accept) call.respondText(
                    """<?xml version="1.0" encoding="utf-8"?><RespuestaAutenticacion><token>$token</token><expira>${iso(until)}</expira><expedido>${iso(now)}</expedido></RespuestaAutenticacion>""",
                    ContentType.Application.Xml,
                ) else call.respondText("""{"token":"$token","expira":"${iso(until)}","expedido":"${iso(now)}"}""", ContentType.Application.Json)
            }
            post && path == "fe/recepcion/api/ecf" -> {
                requireToken(call, rnc)
                val xml = call.xmlBody()
                val info = Receptor.readEcf(xml) ?: throw ApiError(HttpStatusCode.BadRequest, "El archivo no es un e-CF válido")
                val (estado, motivo) = when {
                    // La firma tiene que ser del emisor de la factura (su RNC o cédula en el certificado).
                    !signer(xml, info.issuerRnc, rnc, "e-CF ${info.encf}", now).ok -> Receptor.NOT_RECEIVED to Receptor.SIGNATURE_ERROR
                    info.buyerRnc != rnc -> Receptor.NOT_RECEIVED to Receptor.WRONG_BUYER
                    else -> repo.fiscal.storeReceived(info, xml, now)?.let { Receptor.RECEIVED to null } ?: (Receptor.NOT_RECEIVED to Receptor.DUPLICATE)
                }
                if (estado == Receptor.RECEIVED) {
                    runCatching { repo.applyLocal(Op.LogEvent("Recibió una factura electrónica", "${info.encf} de ${info.issuerName.ifBlank { info.issuerRnc }}"), "Nube", "Nube") }
                    log.info("Negocio {}: recibió {} de {}", businessId, info.encf, info.issuerRnc)
                    // Se confirma con la DGII en la próxima vuelta del envío.
                    s.fiscalPoke(businessId)
                }
                val ack = runCatching { repo.fiscal.sign(Receptor.arecf(info.issuerRnc, rnc, info.encf, estado, motivo, now)).xml }
                    .getOrElse { throw ApiError(HttpStatusCode.ServiceUnavailable, "El receptor no tiene su certificado digital disponible") }
                call.respondText(ack, ContentType.Application.Xml)
            }
            post && path == "fe/aprobacioncomercial/api/ecf" -> {
                requireToken(call, rnc)
                val xml = call.xmlBody()
                val a = Receptor.readApproval(xml) ?: throw ApiError(HttpStatusCode.BadRequest, "El archivo no es una aprobación comercial válida")
                // Solo el comprador de la factura puede aprobarla o rechazarla: el certificado tiene que ser de su RNC o cédula.
                val check = signer(xml, a.buyerRnc.ifBlank { "-" }, rnc, "aprobación comercial ${a.encf}", now, strict = true)
                if (!check.ok) throw ApiError(HttpStatusCode.BadRequest, "La firma de la aprobación comercial no es válida: ${check.problem?.text}")
                if (a.issuerRnc != rnc || !repo.fiscal.recordBuyerApproval(a, now)) throw ApiError(HttpStatusCode.BadRequest, "Factura no encontrada para esta aprobación comercial")
                runCatching {
                    repo.applyLocal(Op.LogEvent(if (a.approved) "Un cliente aprobó una factura" else "Un cliente rechazó una factura",
                        a.encf + (if (a.reason.isNotBlank()) " · ${a.reason}" else "")), "Nube", "Nube")
                }
                call.respondText("", status = HttpStatusCode.OK)
            }
            else -> throw ApiError(HttpStatusCode.NotFound, "Servicio no encontrado")
        }
    }

    companion object {
        const val MAX_XML = 2L * 1024 * 1024
        const val TOKEN_TTL = 60 * 60_000L
    }
}

/** Rutas públicas del receptor: /dgii/{rnc}/... (sin distinguir mayúsculas). */
fun Route.receptorRoutes(svc: ReceptorService) {
    route("/dgii/{rnc}/{ruta...}") {
        get { svc.handle(call, call.parameters["rnc"].orEmpty().filter(Char::isDigit), call.parameters.getAll("ruta").orEmpty().joinToString("/").lowercase(), post = false) }
        post { svc.handle(call, call.parameters["rnc"].orEmpty().filter(Char::isDigit), call.parameters.getAll("ruta").orEmpty().joinToString("/").lowercase(), post = true) }
    }
}
