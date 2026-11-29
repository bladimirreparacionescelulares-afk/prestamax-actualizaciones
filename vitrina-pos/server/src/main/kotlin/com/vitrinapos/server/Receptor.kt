package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.fiscal.Receptor
import com.vitrinapos.fiscal.XmlSigner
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
import io.ktor.utils.io.toByteArray
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Servicios que la DGII exige a cada emisor electrónico como receptor (2.4b), publicados por la nube para cada negocio:
 *   https://<servidor>/dgii/<RNC>/fe/autenticacion/api/semilla            (GET)
 *   https://<servidor>/dgii/<RNC>/fe/autenticacion/api/validacioncertificado (POST, xml)
 *   https://<servidor>/dgii/<RNC>/fe/recepcion/api/ecf                     (POST, xml) -> acuse de recibo firmado
 *   https://<servidor>/dgii/<RNC>/fe/aprobacioncomercial/api/ecf           (POST, xml) -> HTTP 200 / 400
 * Las rutas no distinguen mayúsculas de minúsculas, como pide la DGII.
 */
class ReceptorService(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("receptor")
    private data class Grant(val rnc: String, val until: Long)
    private val seeds = ConcurrentHashMap<String, Grant>()
    private val tokens = ConcurrentHashMap<String, Grant>()
    private val limit = RateLimiter(120)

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
                    is PartData.FileItem -> xml = String(part.provider().toByteArray(), Charsets.UTF_8)
                    is PartData.FormItem -> if (part.name.equals("xml", true)) xml = part.value
                    else -> {}
                }
                part.dispose()
            }
            return xml ?: throw ApiError(HttpStatusCode.BadRequest, "Falta el archivo xml")
        }
        val bytes = receiveChannel().toByteArray()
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
                if (grant == null || grant.rnc != rnc || grant.until < now || !XmlSigner.verify(signed))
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
                    !XmlSigner.verify(xml) -> Receptor.NOT_RECEIVED to Receptor.SIGNATURE_ERROR
                    info.buyerRnc != rnc -> Receptor.NOT_RECEIVED to Receptor.WRONG_BUYER
                    else -> repo.fiscal.storeReceived(info, xml, now)?.let { Receptor.RECEIVED to null } ?: (Receptor.NOT_RECEIVED to Receptor.DUPLICATE)
                }
                if (estado == Receptor.RECEIVED) {
                    runCatching { repo.applyLocal(Op.LogEvent("Recibió una factura electrónica", "${info.encf} de ${info.issuerName.ifBlank { info.issuerRnc }}"), "Nube", "Nube") }
                    log.info("Negocio {}: recibió {} de {}", businessId, info.encf, info.issuerRnc)
                }
                val ack = runCatching { repo.fiscal.sign(Receptor.arecf(info.issuerRnc, rnc, info.encf, estado, motivo, now)).xml }
                    .getOrElse { throw ApiError(HttpStatusCode.ServiceUnavailable, "El receptor no tiene su certificado digital disponible") }
                call.respondText(ack, ContentType.Application.Xml)
            }
            post && path == "fe/aprobacioncomercial/api/ecf" -> {
                requireToken(call, rnc)
                val xml = call.xmlBody()
                val a = Receptor.readApproval(xml) ?: throw ApiError(HttpStatusCode.BadRequest, "El archivo no es una aprobación comercial válida")
                if (!XmlSigner.verify(xml)) throw ApiError(HttpStatusCode.BadRequest, "La firma de la aprobación comercial no es válida")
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
