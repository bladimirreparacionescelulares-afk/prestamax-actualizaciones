package com.vitrinapos.fiscal

import org.w3c.dom.Document
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * El negocio como receptor electrónico (2.4b), según "Descripción Técnica Emisores Electrónicos" de la DGII:
 * leer las e-CF que envían los suplidores, armar el acuse de recibo (ARECF) y la aprobación comercial (ACECF),
 * y leer las aprobaciones que mandan los clientes.
 */
object Receptor {
    private val ZONE: ZoneId = ZoneId.of("America/Santo_Domingo")
    private val DATE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")

    /** Estado del acuse de recibo. */
    const val RECEIVED = 0
    const val NOT_RECEIVED = 1

    /** Motivo de "no recibido" (Formato Acuse de Recibo v1.0). */
    const val SPEC_ERROR = 1
    const val SIGNATURE_ERROR = 2
    const val DUPLICATE = 3
    const val WRONG_BUYER = 4

    data class Line(val name: String, val qty: String, val amount: Long)

    /** Lo que se lee de una e-CF recibida. */
    data class Received(
        val type: Int, val encf: String, val issuerRnc: String, val issuerName: String, val buyerRnc: String,
        val issuedOn: String, val subtotal: Long, val tax: Long, val total: Long, val totalText: String, val lines: List<Line>,
    )

    /** Lo que se lee de una aprobación comercial que envía un cliente. */
    data class Approval(val issuerRnc: String, val encf: String, val buyerRnc: String, val approved: Boolean, val reason: String)

    private fun Document.text(tag: String): String? =
        getElementsByTagName(tag).item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun cents(s: String?): Long = s?.let { runCatching { BigDecimal(it).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong() }.getOrNull() } ?: 0L

    /** Lee una e-CF. Devuelve null si no es una e-CF con los datos mínimos (error de especificación). */
    fun readEcf(xml: String): Received? = runCatching {
        val doc = XmlSigner.parse(xml)
        if (doc.documentElement.localName != "ECF" && doc.documentElement.tagName != "ECF") return null
        val encf = doc.text("eNCF") ?: return null
        val issuer = doc.text("RNCEmisor") ?: return null
        val total = doc.text("MontoTotal") ?: return null
        if (!encf.matches(Regex("E\\d{12}")) || !issuer.matches(Regex("\\d{9}|\\d{11}"))) return null
        val items = doc.getElementsByTagName("Item")
        val lines = (0 until items.length).mapNotNull { i ->
            val e = items.item(i) as? org.w3c.dom.Element ?: return@mapNotNull null
            fun t(tag: String) = e.getElementsByTagName(tag).item(0)?.textContent?.trim()
            Line(t("NombreItem") ?: return@mapNotNull null, t("CantidadItem") ?: "1", cents(t("MontoItem")))
        }
        val tax = cents(doc.text("TotalITBIS"))
        val totalCents = cents(total)
        Received(
            type = doc.text("TipoeCF")?.toIntOrNull() ?: encf.substring(1, 3).toInt(),
            encf = encf, issuerRnc = issuer, issuerName = doc.text("RazonSocialEmisor").orEmpty(),
            buyerRnc = doc.text("RNCComprador").orEmpty(), issuedOn = doc.text("FechaEmision").orEmpty(),
            subtotal = totalCents - tax, tax = tax, total = totalCents, totalText = total, lines = lines,
        )
    }.getOrNull()

    /** Lee una aprobación comercial (ACECF). Devuelve null si no tiene la estructura. */
    fun readApproval(xml: String): Approval? = runCatching {
        val doc = XmlSigner.parse(xml)
        if (doc.documentElement.tagName != "ACECF") return null
        val estado = doc.text("Estado")?.toIntOrNull()
        if (estado != 1 && estado != 2) return null
        Approval(
            issuerRnc = doc.text("RNCEmisor") ?: return null, encf = doc.text("eNCF") ?: return null,
            buyerRnc = doc.text("RNCComprador").orEmpty(), approved = estado == 1, reason = doc.text("DetalleMotivoRechazo").orEmpty(),
        )
    }.getOrNull()

    fun now(at: Long): String = DATE_TIME.format(Instant.ofEpochMilli(at).atZone(ZONE))

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    /** Acuse de recibo sin firmar (se firma con el certificado del negocio). */
    fun arecf(issuerRnc: String, buyerRnc: String, encf: String, estado: Int, motivo: Int?, at: Long): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?><ARECF xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema">""")
        append("<DetalleAcusedeRecibo><Version>1.0</Version>")
        append("<RNCEmisor>").append(esc(issuerRnc)).append("</RNCEmisor>")
        append("<RNCComprador>").append(esc(buyerRnc)).append("</RNCComprador>")
        append("<eNCF>").append(esc(encf)).append("</eNCF>")
        append("<Estado>").append(estado).append("</Estado>")
        if (estado == NOT_RECEIVED && motivo != null) append("<CodigoMotivoNoRecibido>").append(motivo).append("</CodigoMotivoNoRecibido>")
        append("<FechaHoraAcuseRecibo>").append(now(at)).append("</FechaHoraAcuseRecibo>")
        append("</DetalleAcusedeRecibo></ARECF>")
    }

    /** Aprobación (o rechazo) comercial sin firmar, de una e-CF recibida. */
    fun acecf(issuerRnc: String, encf: String, issuedOn: String, totalText: String, buyerRnc: String, approve: Boolean, reason: String, at: Long): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?><ACECF xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema">""")
        append("<DetalleAprobacionComercial><Version>1.0</Version>")
        append("<RNCEmisor>").append(esc(issuerRnc)).append("</RNCEmisor>")
        append("<eNCF>").append(esc(encf)).append("</eNCF>")
        append("<FechaEmision>").append(esc(issuedOn)).append("</FechaEmision>")
        append("<MontoTotal>").append(esc(totalText)).append("</MontoTotal>")
        append("<RNCComprador>").append(esc(buyerRnc)).append("</RNCComprador>")
        append("<Estado>").append(if (approve) 1 else 2).append("</Estado>")
        if (!approve) append("<DetalleMotivoRechazo>").append(esc(reason.trim().take(250).ifBlank { "Rechazada" })).append("</DetalleMotivoRechazo>")
        append("<FechaHoraAprobacionComercial>").append(now(at)).append("</FechaHoraAprobacionComercial>")
        append("</DetalleAprobacionComercial></ACECF>")
    }

    /** Semilla para la autenticación (la firma quien quiere enviar). */
    fun seed(value: String, at: Long): String =
        """<?xml version="1.0" encoding="utf-8"?><SemillaModel xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema">""" +
            "<valor>${esc(value)}</valor><fecha>${java.time.OffsetDateTime.ofInstant(Instant.ofEpochMilli(at), ZONE)}</fecha></SemillaModel>"

    /** Valor de una semilla firmada. */
    fun seedValue(signedXml: String): String? = runCatching { XmlSigner.parse(signedXml).text("valor") }.getOrNull()

    /** Lo que responde el receptor del cliente: estado (0 recibido / 1 no recibido) y motivo. Null si no es un acuse. */
    fun readAck(xml: String): Pair<Int, Int?>? = runCatching {
        val doc = XmlSigner.parse(xml)
        if (doc.documentElement.tagName != "ARECF") return null
        val estado = doc.text("Estado")?.toIntOrNull() ?: return null
        estado to doc.text("CodigoMotivoNoRecibido")?.toIntOrNull()
    }.getOrNull()

    fun reasonText(motivo: Int?) = when (motivo) {
        SPEC_ERROR -> "error de especificación"; SIGNATURE_ERROR -> "error de firma digital"; DUPLICATE -> "envío duplicado"
        WRONG_BUYER -> "el RNC del comprador no le corresponde"; else -> "sin motivo"
    }

    /** Tipos de e-CF que se entregan al receptor electrónico del cliente (los que llevan RNC del comprador). */
    val DELIVERABLE = setOf(31, 33, 34, 44, 45)

    /** Nombre del archivo: RNC del comprador + e-NCF (estándar de la DGII para ACECF y ARECF). */
    fun fileName(buyerRnc: String, encf: String) = "$buyerRnc$encf.xml"
}
