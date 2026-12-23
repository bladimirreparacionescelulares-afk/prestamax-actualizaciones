package com.vitrinapos.pdf

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.db.Client
import com.vitrinapos.db.Quote
import com.vitrinapos.db.QuoteItem
import com.vitrinapos.platform.PdfCanvas
import java.io.File
import kotlin.math.roundToLong

/** Cotización en A4 con el diseño compacto (2.6). Mismo diseño en Android, Windows y Mac. */
object QuotePdf {
    fun quoteCode(number: Long) = "COT-" + number.toString().padStart(4, '0')

    fun doc(s: AppSettings, quote: Quote, items: List<QuoteItem>, client: Client?): DocPdf.Doc {
        // Venta al por mayor (86): "(mayor) · detalle 50.00" en las líneas que bajaron.
        val rows = items.map { DocPdf.Row(it.code, it.name + if (it.wholesale > 0 && it.retailPrice > it.price) "  (mayor)  ·  detalle ${Money.plain(it.retailPrice)}" else "",
            it.qty, it.price, (it.qty * it.price).roundToLong(), exempt = it.taxable == 0L, rate = SalePdf.rateOf(s, it.taxable, it.taxRate)) }
        val saved = items.sumOf { if (it.wholesale > 0 && it.retailPrice > it.price) ((it.retailPrice - it.price) * it.qty).roundToLong() else 0L }
        val byRate = SalePdf.byRate(s, items.map { com.vitrinapos.data.LineInput(it.qty, it.price, it.taxable == 1L, it.taxRate) }, quote.discount, quote.taxIncluded == 1L)
        val exempt = rows.filter { it.exempt }.sumOf { it.amount }
        val validUntil = quote.createdAt + quote.validDays * 86_400_000L
        val terms = quote.notes.ifBlank { s.quoteTerms }.trim()
        val notes = listOfNotNull(
            "Precios en ${s.currencySymbol.trim()}, ${if (quote.taxIncluded == 1L) "con ${s.taxName} incluido" else "más ${s.taxName}"}.".takeIf { quote.tax > 0 },
            terms.takeIf { it.isNotBlank() },
            "(E) Exento de ${s.taxName}.".takeIf { exempt > 0 },
            "Ahorra ${Money.plain(saved)} por comprar al por mayor.".takeIf { saved > 0 },
        ).joinToString("\n")
        return DocPdf.Doc(
            title = if (quote.wholesale == 1L) "COTIZACIÓN POR MAYOR" else "COTIZACIÓN",
            number = "No. ${quoteCode(quote.number)}",
            shortTitle = (if (quote.wholesale == 1L) "Cotización por mayor " else "Cotización ") + quoteCode(quote.number),
            partyLabel = "PREPARADA PARA",
            partyName = quote.clientName.ifBlank { "Cliente" },
            partyLines = listOfNotNull(
                listOfNotNull(client?.docId?.takeIf { it.isNotBlank() }?.let { "RNC/Céd. $it" }, client?.phone?.takeIf { it.isNotBlank() }).joinToString("  ·  ").takeIf { it.isNotBlank() },
                client?.address?.takeIf { it.isNotBlank() },
            ),
            meta = listOfNotNull(
                Triple("Fecha", Time.date(quote.createdAt), false),
                Triple("Válida hasta", "${Time.date(validUntil)} (${quote.validDays} días)", true),
                quote.userName.ifBlank { s.sellerName }.takeIf { it.isNotBlank() }?.let { Triple("Atendió", it, false) },
            ),
            rows = rows,
            amounts = DocPdf.amounts(s, quote.gross, quote.discount, quote.tax, quote.total, exempt, byRate),
            total = Money.format(quote.total, s.currencySymbol),
            notesTitle = if (notes.isNotBlank()) "Condiciones" else "",
            notes = notes,
            thanks = "Gracias por su preferencia.  ·  Documento generado con Vitrina POS.",
        )
    }

    fun draw(c: PdfCanvas, s: AppSettings, quote: Quote, items: List<QuoteItem>, client: Client?, logo: File?) =
        DocPdf.draw(c, s, logo, doc(s, quote, items, client))
}
