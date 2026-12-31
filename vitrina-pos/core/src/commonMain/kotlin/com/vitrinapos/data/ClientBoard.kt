package com.vitrinapos.data

import com.vitrinapos.db.Client
import kotlinx.datetime.LocalDate

/**
 * La pantalla Clientes: cada cliente con sus compras, lo que debe y su estado; el resumen de arriba (cuántos, cuánto te
 * deben, cuántos compraron este mes y el mejor cliente), los filtros y el orden.
 */
object ClientBoard {
    /** Desde cuántas compras un cliente es "Frecuente". */
    const val FREQUENT = 3

    data class Totals(val buys: Int, val amount: Long, val lastAt: Long?)

    /** Lo que un cliente le debe al negocio: el total, si algo está vencido y lo que más pesa (para su recuadro). */
    data class Owe(
        val amount: Long, val late: Boolean, val label: String,
        /** Fiado de equipo (para el abono). */
        val fiadoId: Long? = null,
        /** Lo que suman sus ventas a crédito (para el abono). */
        val salesBalance: Long = 0,
        /** Una deuda sin venta (para el abono). */
        val debt: Debts.Row? = null,
    )

    data class Row(val c: Client, val buys: Int, val total: Long, val lastAt: Long?, val owe: Owe?, val credit: Long) {
        val owed get() = owe?.amount ?: 0L
        val frequent get() = buys >= FREQUENT
        val none get() = buys == 0
        val average get() = if (buys == 0) 0L else total / buys
    }

    enum class Filter { ALL, OWE, FREQUENT, NONE, BIRTHDAY }

    enum class Sort(val label: String) { MOST("Más compras"), RECENT("Última compra"), NAME("Nombre"), OWED("Más deuda") }

    data class Summary(val count: Int, val newThisMonth: Int, val owed: Long, val owing: Int, val late: Int, val boughtThisMonth: Int, val best: Row?)

    fun rows(clients: List<Client>, totals: Map<Long, Totals>, owe: Map<Long, Owe>, credits: Map<Long, Long>): List<Row> = clients.map { c ->
        val t = totals[c.id]
        Row(c, t?.buys ?: 0, t?.amount ?: 0, t?.lastAt, owe[c.id]?.takeIf { it.amount > 0 }, credits[c.id] ?: 0)
    }

    fun summary(rows: List<Row>, monthStart: Long): Summary = Summary(
        count = rows.size,
        newThisMonth = rows.count { it.c.createdAt >= monthStart },
        owed = rows.sumOf { it.owed },
        owing = rows.count { it.owed > 0 },
        late = rows.count { it.owe?.late == true },
        boughtThisMonth = rows.count { (it.lastAt ?: 0) >= monthStart },
        best = rows.filter { it.total > 0 }.maxByOrNull { it.total },
    )

    /** El mes del cumpleaños ("12-04" → 12). */
    private fun birthMonth(c: Client): Int? = c.birthday.substringBefore('-').toIntOrNull()?.takeIf { it in 1..12 }

    fun hasBirthdays(rows: List<Row>) = rows.any { birthMonth(it.c) != null }

    fun count(rows: List<Row>, f: Filter, today: LocalDate): Int = rows.count { matches(it, f, today) }

    private fun matches(r: Row, f: Filter, today: LocalDate) = when (f) {
        Filter.ALL -> true
        Filter.OWE -> r.owed > 0
        Filter.FREQUENT -> r.frequent
        Filter.NONE -> r.none
        Filter.BIRTHDAY -> birthMonth(r.c) == today.monthNumber
    }

    fun shown(rows: List<Row>, f: Filter, query: String, sort: Sort, today: LocalDate): List<Row> {
        val q = PickSearch.fold(query)
        val digits = query.filter { it.isDigit() }
        val list = rows.filter { r ->
            matches(r, f, today) && (q.isEmpty() || PickSearch.fold(r.c.name).contains(q) || PickSearch.fold(r.c.email).contains(q) ||
                (digits.length >= 3 && (r.c.phone.filter { it.isDigit() }.contains(digits) || r.c.docId.filter { it.isDigit() }.contains(digits))))
        }
        val byName = compareBy<Row> { PickSearch.fold(it.c.name) }
        return when (sort) {
            Sort.MOST -> list.sortedWith(compareByDescending<Row> { it.total }.thenByDescending { it.buys }.then(byName))
            Sort.RECENT -> list.sortedWith(compareByDescending<Row> { it.lastAt ?: 0 }.then(byName))
            Sort.NAME -> list.sortedWith(byName)
            Sort.OWED -> list.sortedWith(compareByDescending<Row> { it.owed }.thenByDescending { it.total }.then(byName))
        }
    }

    /** "AN" de "Andrés Núñez", "P" de "Piedra". */
    fun initials(name: String): String {
        val w = name.trim().split(' ').filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        return when { w.isEmpty() -> "?"; w.size == 1 -> w[0].take(1).uppercase(); else -> (w[0].take(1) + w[1].take(1)).uppercase() }
    }
}
