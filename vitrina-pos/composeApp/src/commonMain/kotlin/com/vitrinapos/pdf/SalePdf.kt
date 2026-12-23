package com.vitrinapos.pdf

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Time
import com.vitrinapos.db.Client
import com.vitrinapos.db.EcfDoc
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfIssued
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.print.Ticket
import java.io.File
import kotlin.math.roundToLong

/**
 * Factura de una venta en A4 (2.6), con el mismo diseño compacto de la cotización.
 * Si la venta tiene e-CF, lleva el tipo de comprobante, el e-NCF, los datos fiscales del emisor y el QR de la DGII.
 */
object SalePdf {
    fun fileName(sale: Sale, ecf: EcfDoc?) = if (ecf != null) "${ecf.encf}.pdf" else "Factura ${Ticket.saleCode(sale.number.coerceAtLeast(0))}.pdf"

    fun doc(
        s: AppSettings, sale: Sale, items: List<SaleItem>, client: Client?, ecf: EcfDoc?, pays: List<com.vitrinapos.db.SalePay> = emptyList(),
        units: Map<Long, String> = emptyMap(),
    ): DocPdf.Doc {
        val rows = items.map {
            val imei = it.serials.split(',').filter { sn -> sn.isNotBlank() }
            // Venta por peso: "1.250 lb" en la cantidad.
            val unit = it.productId?.let { id -> units[id] }?.takeIf { u -> com.vitrinapos.data.Scale.isWeight(u) && it.packQty == 1.0 }.orEmpty()
            // Ofertas y descuentos: el precio de antes al lado del nombre ("antes 200.00 · oferta" o "antes 500.00 · descuento 10 %").
            val offer = if (it.listPrice > it.price && it.price > 0) "  ·  antes ${Money.plain(it.listPrice)} · ${if (it.promo.isNotBlank()) it.promo.lowercase() else if (it.listPct in 1..100) "descuento ${it.listPct} %" else "oferta"}"
                // Venta al por mayor (85): "(mayor) · detalle 50.00".
                else if (it.wholesale > 0 && it.retailPrice > it.price) "  (mayor)  ·  detalle ${Money.plain(it.retailPrice)}" else ""
            // Servicios con precio y costo al vender: el detalle ("Samsung A15 · IMEI …4567").
            val detail = com.vitrinapos.data.SaleDetail.mask(it.detail).takeIf { d -> d.isNotBlank() }?.let { d -> "  ·  $d" } ?: ""
            DocPdf.Row(it.code, it.name + offer + detail + if (imei.isNotEmpty()) "  ·  IMEI ${imei.joinToString(", ")}" else "", it.qty, it.price,
                (it.qty * it.price).roundToLong(), exempt = it.taxable == 0L, rate = rateOf(s, it.taxable, it.taxRate), unit = unit)
        }
        val byRate = byRate(s, items.map { com.vitrinapos.data.LineInput(it.qty, it.price, it.taxable == 1L, it.taxRate) }, sale.discount, sale.taxIncluded == 1L)
        val exempt = rows.filter { it.exempt }.sumOf { it.amount }
        val number = if (sale.number < 0) "P${-sale.number}" else Ticket.saleCode(sale.number)
        val buyerName = ecf?.buyerName?.ifBlank { null } ?: client?.name ?: sale.clientName
        val buyerId = ecf?.buyerRnc?.ifBlank { null } ?: client?.docId?.ifBlank { null }
        val idLabel = { id: String -> if (TaxId.digits(id).length == 11) "Cédula" else "RNC" }
        val parts = pays.filter { it.amount > 0 }
        val payment = if (parts.size > 1) parts.joinToString("\n") { p ->
            "${p.method}: ${Money.plain(p.amount)}" + when (p.method) {
                PaymentMethods.CASH -> "  ·  recibido ${Money.plain(p.received.coerceAtLeast(p.amount))}  ·  vuelto ${Money.plain((p.received - p.amount).coerceAtLeast(0))}"
                PaymentMethods.TRANSFER -> if (p.ref.isNotBlank()) "  ·  ref. ${p.ref}" else ""
                PaymentMethods.CREDIT -> sale.dueAt?.let { "  ·  vence el ${Time.date(it)}" } ?: ""
                else -> ""
            }
        } else if (sale.paymentMethod == PaymentMethods.CASH)
            "Efectivo: recibido ${Money.plain(sale.received)}  ·  cambio ${Money.plain(sale.changeDue)}" else "Pagado con ${sale.paymentMethod.lowercase()}."
        val saved = items.sumOf { if (it.listPrice > it.price && it.price > 0) ((it.listPrice - it.price) * it.qty).roundToLong() else 0L }
        val extra = listOfNotNull(
            if (sale.creditPaid > 0 && sale.paymentMethod != PaymentMethods.SALDO) "Pagado con saldo a favor: ${Money.plain(sale.creditPaid)}" else null,
            items.sumOf { if (it.wholesale > 0 && it.retailPrice > it.price) ((it.retailPrice - it.price) * it.qty).roundToLong() else 0L }
                .takeIf { it > 0 }?.let { "Ahorró ${Money.plain(it)} por comprar al por mayor." },
            if (saved > 0) "Ahorraste ${Money.plain(saved)} con ${if (items.any { it.listPct > 0 && it.listPrice > it.price }) if (items.any { it.listPct == 0L && it.listPrice > it.price && it.price > 0 }) "las ofertas y descuentos" else "los descuentos" else "las ofertas"}." else null,
        ).joinToString("") { "\n" + it }
        val fiscal = ecf?.let { d ->
            val issued = EcfIssued(d.type.toInt(), d.encf, "", d.securityCode, d.signedAt, d.total, d.buyerRnc)
            DocPdf.Fiscal(
                qr = Ecf.qrUrl(DgiiEnv.of(d.env.ifBlank { s.fiscalEnv }), TaxId.digits(s.fiscalRnc), issued, d.signedAt),
                lines = listOfNotNull(
                    "Código de seguridad: ${d.securityCode}",
                    "Fecha de firma: ${Ecf.stamp(d.signedAt)}",
                    xmlValue(d.xml, "FechaVencimientoSecuencia")?.let { "Vence la secuencia: $it" },
                    d.refEncf.takeIf { it.isNotBlank() }?.let { "Modifica el comprobante $it" },
                    "Consulte este comprobante en la DGII con el código QR.",
                ),
                warning = if (d.env.isNotBlank() && d.env != "PROD") "Ambiente de ${DgiiEnv.of(d.env).title.lowercase()}: sin validez fiscal" else null,
            )
        }
        return DocPdf.Doc(
            title = ecf?.let { EcfType.of(it.type.toInt()).title.uppercase() } ?: "FACTURA",
            number = ecf?.let { "e-NCF ${it.encf}" } ?: "No. $number",
            shortTitle = ecf?.let { "e-NCF ${it.encf}" } ?: "Factura $number",
            partyLabel = "CLIENTE",
            partyName = buyerName.ifBlank { "Consumidor final" },
            partyLines = listOfNotNull(
                listOfNotNull(buyerId?.let { "${idLabel(it)} $it" }, client?.phone?.takeIf { it.isNotBlank() }).joinToString("  ·  ").takeIf { it.isNotBlank() },
                client?.address?.takeIf { it.isNotBlank() },
            ),
            meta = listOfNotNull(
                Triple("Fecha", Time.dateTime(sale.createdAt), false),
                Triple("Precio", "Venta por mayor", true).takeIf { sale.wholesale == 1L },
                Triple("Venta", number, true).takeIf { ecf != null },
                sale.userName.ifBlank { s.sellerName }.takeIf { it.isNotBlank() }?.let { Triple("Atendió", it, false) },
                Triple("Forma de pago", if (parts.size > 1) PaymentMethods.COMBINED else if (sale.paymentMethod == PaymentMethods.CASH) "Efectivo" else sale.paymentMethod, false),
            ),
            rows = rows,
            amounts = DocPdf.amounts(s, sale.gross, sale.discount, sale.tax, sale.total, exempt, byRate),
            total = Money.format(sale.total, s.currencySymbol),
            notesTitle = "Pago",
            notes = payment + extra + if (exempt > 0) "\n(E) Exento de ${s.taxName}." else "",
            fiscal = fiscal,
            thanks = s.ticketFooter.trim().lineSequence().firstOrNull()?.ifBlank { null } ?: "Gracias por su compra.",
            notice = if (sale.status != "OK") "VENTA ANULADA" else null,
        )
    }

    /** En el e-CF el encabezado lleva la razón social, el RNC y la dirección fiscales del emisor. */
    private fun issuer(s: AppSettings, ecf: EcfDoc?): AppSettings = if (ecf == null) s else s.copy(
        taxId = s.fiscalRnc.ifBlank { s.taxId },
        address = s.fiscalAddress.ifBlank { s.address },
        businessTagline = s.fiscalName.takeIf { it.isNotBlank() && it != s.businessName } ?: s.businessTagline,
    )

    fun draw(
        c: PdfCanvas, s: AppSettings, sale: Sale, items: List<SaleItem>, client: Client?, ecf: EcfDoc?, logo: File?, pays: List<com.vitrinapos.db.SalePay> = emptyList(),
        units: Map<Long, String> = emptyMap(),
    ) = DocPdf.draw(c, issuer(s, ecf), logo, doc(s, sale, items, client, ecf, pays, units))

    /** Tasa de una línea (null si es exenta). */
    internal fun rateOf(s: AppSettings, taxable: Long, rate: Double?): Double? =
        com.vitrinapos.data.Itbis.lineRate(taxable == 1L, rate, s.taxRate).takeIf { it > 0 }

    /** ITBIS de cada tasa de las líneas (para el desglose del final). */
    internal fun byRate(s: AppSettings, lines: List<com.vitrinapos.data.LineInput>, discount: Long, included: Boolean): Map<Double, Long> =
        com.vitrinapos.data.Totals.compute(lines, discount, s.taxRate, included).byRate

    private fun xmlValue(xml: String, tag: String): String? = Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)
}
