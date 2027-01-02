package com.vitrinapos.data

import com.vitrinapos.db.Quote

/**
 * Cotizaciones (maqueta aprobada maq-modulos): lo pendiente, lo vendido este mes, lo enviado y lo que vence esta semana;
 * los filtros por estado (en español) y la búsqueda.
 */
object QuoteBoard {
    private const val DAY = 86_400_000L

    /** "COT-0019" (igual que el PDF). */
    fun code(number: Long): String = "COT-" + number.toString().padStart(4, '0')

    /** Cuándo vence (null si no vence). */
    fun expiresAt(q: Quote): Long? = if (q.validDays > 0) q.createdAt + q.validDays * DAY else null

    /** Ya pasó su fecha y no se vendió. */
    fun expired(q: Quote, now: Long = Time.now()): Boolean = q.status != QuoteStatus.SOLD && (expiresAt(q)?.let { now > it } ?: false)

    /** Sigue abierta: no se vendió ni venció. */
    fun pending(q: Quote, now: Long = Time.now()): Boolean = q.status != QuoteStatus.SOLD && !expired(q, now)

    /** Días que le quedan (0 = vence hoy); null si no vence o ya venció. */
    fun daysLeft(q: Quote, now: Long = Time.now()): Int? {
        val e = expiresAt(q) ?: return null
        if (!pending(q, now)) return null
        return ((Time.startOfDay(e) - Time.startOfDay(now)) / DAY).toInt().coerceAtLeast(0)
    }

    enum class Filter(val label: String, val status: String?) {
        ALL("Todas", null), DRAFT("📝 Borrador", QuoteStatus.DRAFT), SENT("📨 Enviada", QuoteStatus.SENT), ACCEPTED("👍 Aceptada", QuoteStatus.ACCEPTED),
        SOLD("✅ Vendida", QuoteStatus.SOLD), EXPIRED("⌛ Vencida", null),
    }

    fun matches(q: Quote, f: Filter, now: Long = Time.now()): Boolean = when (f) {
        Filter.ALL -> true
        Filter.EXPIRED -> expired(q, now)
        else -> q.status == f.status
    }

    fun count(list: List<Quote>, f: Filter, now: Long = Time.now()): Int = list.count { matches(it, f, now) }

    fun shown(list: List<Quote>, f: Filter, query: String, now: Long = Time.now()): List<Quote> {
        val t = query.trim().lowercase()
        return list.filter { matches(it, f, now) }.filter { q ->
            t.isEmpty() || q.clientName.lowercase().contains(t) || code(q.number).lowercase().contains(t) || q.number.toString() == t
        }.sortedWith(compareByDescending<Quote> { it.createdAt }.thenByDescending { it.id })
    }

    data class Summary(
        val pendingCount: Int, val pendingTotal: Long, val soldMonth: Int, val soldMonthTotal: Long, val sentMonth: Int,
        /** Vendidas entre las que salieron este mes (en por ciento); null si no salió ninguna. */
        val soldPct: Int?, val dueWeek: Int,
    )

    fun summary(list: List<Quote>, monthStart: Long, now: Long = Time.now()): Summary {
        val pending = list.filter { pending(it, now) }
        val soldMonth = list.filter { it.status == QuoteStatus.SOLD && it.updatedAt >= monthStart }
        val sentMonth = list.filter { it.createdAt >= monthStart && it.status != QuoteStatus.DRAFT }
        val soldOfSent = sentMonth.count { it.status == QuoteStatus.SOLD }
        val due = pending.count { q -> daysLeft(q, now)?.let { it <= 7 } ?: false }
        return Summary(pending.size, pending.sumOf { it.total }, soldMonth.size, soldMonth.sumOf { it.total }, sentMonth.size,
            if (sentMonth.isEmpty()) null else kotlin.math.round(soldOfSent * 100.0 / sentMonth.size).toInt(), due)
    }

    /** El mensaje de WhatsApp para el cliente. */
    fun whatsappText(q: Quote, business: String, sym: String): String {
        val cod = code(q.number)
        val until = expiresAt(q)?.let { " Es válida hasta el ${Time.date(it)}." }.orEmpty()
        return "Hola ${q.clientName.substringBefore(' ')}, te escribimos de $business por la cotización $cod por ${Money.format(q.total, sym)}.$until ¿Te la preparamos?"
    }
}
