package com.vitrinapos.data

import kotlinx.coroutines.withContext

/**
 * Ventas (maqueta aprobada maq-modulos): los números de arriba del periodo (vendido, cuántas ventas, ticket promedio y lo
 * que quedó a crédito), la comparación con el periodo anterior y los filtros por forma de pago.
 */
object SalesBoard {
    /** Los periodos, en el orden en que se muestran. El número es el que ya usaba la pantalla (0 Hoy … 3 Todo). */
    enum class Range(val index: Int, val label: String) { TODAY(0, "Hoy"), WEEK(1, "7 días"), MONTH30(2, "30 días"), THIS_MONTH(4, "Este mes"), ALL(3, "Todo");
        companion object { fun of(i: Int) = entries.firstOrNull { it.index == i } ?: TODAY }
    }

    /** Desde y hasta del periodo, y el periodo anterior del mismo largo para comparar (null en "Todo"). */
    data class Span(val from: Long, val to: Long, val prevFrom: Long?, val prevTo: Long?)

    fun span(r: Range, now: Long = Time.now()): Span {
        val today = Time.startOfDay(now)
        val end = Long.MAX_VALUE
        return when (r) {
            // Hoy contra ayer hasta esta misma hora.
            Range.TODAY -> Span(today, end, Time.addDays(today, -1), Time.addDays(today, -1) + (now - today))
            Range.WEEK -> Time.addDays(today, -6).let { f -> Span(f, end, Time.addDays(f, -7), f) }
            Range.MONTH30 -> Time.addDays(today, -29).let { f -> Span(f, end, Time.addDays(f, -30), f) }
            Range.THIS_MONTH -> {
                val f = Time.startOfMonth(now)
                val prev = Time.startOfMonth(f - 1)
                // El mes pasado hasta el mismo día y hora.
                Span(f, end, prev, minOf(f, prev + (now - f)))
            }
            Range.ALL -> Span(0L, end, null, null)
        }
    }

    /** Las formas de pago de los filtros: la clave que entiende la base y su letrero. */
    enum class Method(val key: String, val label: String) {
        ALL("", "Todas"), CASH(PaymentMethods.CASH, "💵 Efectivo"), CARD(PaymentMethods.CARD, "💳 Tarjeta"), TRANSFER(PaymentMethods.TRANSFER, "🏦 Transferencia"),
        CREDIT(PaymentMethods.CREDIT, "📒 Crédito"), COMBINED(PaymentMethods.COMBINED, "🔀 Combinado"), VOID("VOID", "🚫 Anuladas"),
    }

    /** Una fila de la base: forma de pago, estado, cuántas, cuánto, lo que queda por cobrar y cuántas con cliente. */
    data class Part(val method: String, val status: String, val n: Int, val amount: Long, val owed: Long, val withClient: Int)

    data class Summary(
        val count: Int, val total: Long, val withClient: Int, val creditCount: Int, val creditTotal: Long, val creditOwed: Long,
        val counts: Map<Method, Int>,
    ) {
        val average: Long get() = if (count == 0) 0 else total / count
    }

    fun summary(parts: List<Part>): Summary {
        val ok = parts.filter { it.status == SaleStatus.OK }
        val credit = ok.filter { it.method == PaymentMethods.CREDIT || it.owed > 0 }
        val counts = Method.entries.associateWith { m ->
            when (m) {
                Method.ALL -> parts.sumOf { it.n }
                Method.VOID -> parts.filter { it.status == SaleStatus.VOID }.sumOf { it.n }
                Method.CASH -> ok.filter { it.method == PaymentMethods.CASH || it.method == PaymentMethods.IN_DRAWER }.sumOf { it.n }
                Method.CREDIT -> credit.sumOf { it.n }
                else -> ok.filter { it.method == m.key }.sumOf { it.n }
            }
        }
        return Summary(ok.sumOf { it.n }, ok.sumOf { it.amount }, ok.sumOf { it.withClient }, credit.sumOf { it.n }, credit.sumOf { it.amount }, credit.sumOf { it.owed }, counts)
    }

    /** Cuánto subió o bajó contra el periodo anterior, en por ciento entero (null si antes no se vendió nada). */
    fun pct(now: Long, before: Long): Int? = if (before <= 0) null else kotlin.math.round((now - before) * 100.0 / before).toInt()

    /** El texto de la comparación: "vs. ayer a esta hora", "vs. los 7 días anteriores"… */
    fun versus(r: Range): String = when (r) {
        Range.TODAY -> "vs. ayer a esta hora"; Range.WEEK -> "vs. los 7 días anteriores"; Range.MONTH30 -> "vs. los 30 días anteriores"
        Range.THIS_MONTH -> "vs. el mes pasado a la fecha"; Range.ALL -> ""
    }

    /** Lo que dice arriba del periodo: "Vendido hoy", "Vendido en 7 días"… */
    fun heroLabel(r: Range): String = when (r) {
        Range.TODAY -> "Vendido hoy"; Range.WEEK -> "Vendido en 7 días"; Range.MONTH30 -> "Vendido en 30 días"; Range.THIS_MONTH -> "Vendido este mes"; Range.ALL -> "Vendido en total"
    }

    /** El letrero de la forma de pago de una venta ("Crédito · debe RD$2,200", "Efectivo", "Anulada"). */
    fun payLabel(s: com.vitrinapos.db.Sale, sym: String): String = when {
        s.status == SaleStatus.VOID -> "Anulada"
        s.balance > 0 -> "Crédito · debe ${Money.whole(s.balance, sym)}"
        s.paymentMethod == PaymentMethods.IN_DRAWER -> PaymentMethods.CASH
        else -> s.paymentMethod
    }
}

/** Ventas: cuántas y cuánto por forma de pago entre dos fechas (lo suma la base). */
suspend fun Repository.salesBoardParts(from: Long, to: Long): List<SalesBoard.Part> = withContext(platform.io) {
    db.saleQueries.boardTotals(from, to).executeAsList().map { SalesBoard.Part(it.paymentMethod, it.status, it.n.toInt(), it.amount, it.owed, it.withClient?.toInt() ?: 0) }
}

/** Ventas: la página de la lista con el filtro de forma de pago y la búsqueda. */
suspend fun Repository.salesBoardPage(from: Long, to: Long, method: SalesBoard.Method, query: String, limit: Int): List<com.vitrinapos.db.Sale> = withContext(platform.io) {
    db.saleQueries.boardPage(from, to, method.key, query.trim(), limit.toLong()).executeAsList()
}
