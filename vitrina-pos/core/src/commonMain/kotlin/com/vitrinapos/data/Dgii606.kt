package com.vitrinapos.data

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Formato de envío de datos 606 (compras de bienes y servicios) de la DGII, como lo escribe su herramienta oficial:
 * campos separados por "|", fechas AAAAMMDD, montos con punto decimal y sin separador de miles, CRLF y sin salto al final.
 */
object Dgii606 {
    /** Tipos de bienes y servicios comprados. */
    val TYPES = listOf(
        "01" to "Gastos de personal", "02" to "Trabajos, suministros y servicios", "03" to "Arrendamientos", "04" to "Gastos de activos fijos",
        "05" to "Gastos de representación", "06" to "Otras deducciones admitidas", "07" to "Gastos financieros", "08" to "Gastos extraordinarios",
        "09" to "Compras y gastos del costo de venta", "10" to "Adquisiciones de activos", "11" to "Gastos de seguros",
    )
    fun typeName(code: String) = TYPES.firstOrNull { it.first == code }?.second ?: ""

    const val PURCHASE = "Compra"
    const val RECEIVED = "e-CF recibido"
    const val E41 = "E41"
    const val E43 = "E43"
    const val PAYABLE = "Gasto fijo"

    /** Una línea del 606. Montos en centavos, sin ITBIS. */
    data class Row(
        val key: String, val source: String, val date: Long, val name: String, val rnc: String, val ncf: String, val ncfModified: String = "",
        val services: Long, val goods: Long, val itbis: Long, val itbisRet: Long = 0, val isrRet: Long = 0, val isrType: String = "",
        val payDate: Long? = null, val payForm: String = "", val type: String = "", val itbisUnknown: Boolean = false,
    ) {
        val total get() = services + goods
        /** Lo que falta para poder enviarlo. */
        val problem: String? get() = when {
            type.isBlank() -> "Elige el tipo de gasto"
            rnc.length != 9 && rnc.length != 11 -> "Falta el RNC o la cédula del suplidor"
            itbisUnknown -> "Escribe el ITBIS (o 0 si no tiene)"
            else -> null
        }
    }

    /** Lo que el negocio eligió: "s:<rnc>" tipo por suplidor, "k:<línea>" tipo de una línea, "i:<línea>" ITBIS escrito. */
    private val json = Json { ignoreUnknownKeys = true }
    private val mapSer = MapSerializer(String.serializer(), String.serializer())
    fun parsePrefs(s: String): Map<String, String> = runCatching { json.decodeFromString(mapSer, s) }.getOrDefault(emptyMap())
    fun encodePrefs(m: Map<String, String>): String = json.encodeToString(mapSer, m)

    fun period(year: Int, month: Int) = "%04d%02d".format(year, month)
    fun fileName(rnc: String, period: String) = "DGII_F_606_${rnc}_$period.TXT"

    /** Forma de pago del 606 a partir de la de Vitrina. */
    fun payForm(method: String): String = when (method) {
        PaymentMethods.CASH -> "01"; PaymentMethods.TRANSFER -> "02"; PaymentMethods.CARD -> "03"; PaymentMethods.CREDIT -> "04"
        "" -> "04"; else -> "07"
    }

    /** Forma de pago del 606 a partir de las del e-CF (1 efectivo, 2 cheque/transferencia, 3 tarjeta, 4 crédito, 5 bonos, 6 permuta, 7 nota de crédito, 8 otras). */
    fun payFormFromEcf(forms: List<Int>): String = when {
        forms.isEmpty() -> "04"
        forms.distinct().size > 1 -> "07"
        else -> when (forms.first()) { 1 -> "01"; 2 -> "02"; 3 -> "03"; 4 -> "04"; 6 -> "05"; 7 -> "06"; else -> "07" }
    }

    private fun money(c: Long) = java.math.BigDecimal(c).movePointLeft(2).setScale(2).toPlainString()
    private fun opt(c: Long) = if (c == 0L) "" else money(c)
    private fun day(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd").format(java.time.Instant.ofEpochMilli(ms).atZone(com.vitrinapos.fiscal.Ecf.zone))

    /** El archivo TXT del 606. */
    fun txt(rnc: String, period: String, rows: List<Row>): String {
        val lines = ArrayList<String>()
        lines += "606|$rnc|$period|${rows.size}"
        rows.forEach { r ->
            lines += listOf(
                r.rnc, if (r.rnc.length == 11) "2" else "1", r.type, r.ncf, r.ncfModified, day(r.date), r.payDate?.let { day(it) } ?: "",
                opt(r.services), opt(r.goods), money(r.total), money(r.itbis), opt(r.itbisRet), "", "", "", "",
                if (r.isrRet > 0) r.isrType.ifBlank { "02" } else "", opt(r.isrRet), "", "", "", "", r.payForm,
            ).joinToString("|")
        }
        return lines.joinToString("\r\n")
    }
}

/** Resumen del mes para el IT-1 y el IR-17 (montos de ayuda). */
data class DgiiMonth(
    val rows: List<Dgii606.Row>,
    val salesItbis: Long,
    val salesNonEcf: Int,
) {
    val purchasesItbis get() = rows.sumOf { it.itbis }
    val itbisRetained get() = rows.sumOf { it.itbisRet }
    val isrRetained get() = rows.sumOf { it.isrRet }
    val itbisToPay get() = salesItbis - purchasesItbis + itbisRetained
    val pending get() = rows.count { it.problem != null }
}
