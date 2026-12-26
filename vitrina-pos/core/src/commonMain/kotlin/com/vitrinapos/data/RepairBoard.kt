package com.vitrinapos.data

import com.vitrinapos.db.RepairEvent
import com.vitrinapos.db.RepairLine
import com.vitrinapos.db.RepairOrder

/**
 * El tablero del taller (la pantalla Taller): los números de arriba, los filtros por estado y las columnas del tablero.
 * Sale de los estados que tenga el negocio ([RepairStatus.defs]): si los renombró o creó otros, los filtros los siguen.
 */
object RepairBoard {
    /** Un filtro de arriba: "En el taller", uno por estado de trabajo o espera, "Listos", "Entregados" y "⚠ Atrasados". */
    data class Chip(val id: String, val label: String, val statuses: Set<String> = emptySet())

    const val OPEN = "open"
    const val CHECK = "check"
    const val READY = "ready"
    const val DELIVERED = "delivered"
    const val LATE = "late"

    /** Entregados: los de los últimos 60 días (con "Ver más", 60 más cada vez). */
    const val DELIVERED_DAYS = 60

    /** Los estados "por revisar": Recibido y, si existe, En diagnóstico (un solo filtro y una columna del tablero). */
    fun checkKeys(defs: List<StatusDef> = RepairStatus.defs): Set<String> =
        setOf(RepairStatus.RECEIVED) + defs.filter { it.key == RepairStatus.DIAGNOSIS && (it.kind == StatusKind.WORK || it.kind == StatusKind.WAIT) }.map { it.key }

    private val friendly = mapOf(
        RepairStatus.RECEIVED to "Recibido", RepairStatus.DIAGNOSIS to "Diagnóstico", RepairStatus.APPROVAL to "Por aprobar",
        RepairStatus.PARTS to "Esperando pieza", RepairStatus.REPAIRING to "En reparación",
    )

    /** El nombre corto del filtro: el de siempre si el negocio no lo renombró; si no, el nombre que le puso. */
    fun chipName(d: StatusDef): String {
        val default = RepairStatus.defaults.firstOrNull { it.key == d.key }
        return if (default != null && default.label == d.label) friendly[d.key] ?: d.label else d.label
    }

    fun chips(defs: List<StatusDef> = RepairStatus.defs): List<Chip> {
        val check = checkKeys(defs)
        val checkDef = defs.firstOrNull { it.key == RepairStatus.DIAGNOSIS && it.key in check } ?: defs.first { it.key == RepairStatus.RECEIVED }
        val open = defs.filter { (it.kind == StatusKind.WORK || it.kind == StatusKind.WAIT) && it.key !in check }
        return listOf(Chip(OPEN, "En el taller"), Chip(CHECK, chipName(checkDef), check)) +
            open.map { Chip("st:" + it.key, chipName(it), setOf(it.key)) } +
            listOf(Chip(READY, "Listos"), Chip(DELIVERED, "Entregados"), Chip(LATE, "⚠ Atrasados"))
    }

    fun inShop(r: RepairOrder) = !RepairStatus.isClosed(r.status)
    fun isLate(r: RepairOrder, now: Long = Time.now()) = r.daysLate(now) > 0

    fun matches(c: Chip, r: RepairOrder, now: Long = Time.now()): Boolean = when (c.id) {
        OPEN -> inShop(r)
        READY -> RepairStatus.isReady(r.status)
        DELIVERED -> RepairStatus.isClosed(r.status)
        LATE -> isLate(r, now)
        else -> r.status in c.statuses
    }

    // ---------- El tablero (computadora) ----------

    enum class Column(val title: String, val icon: String) {
        CHECK("Diagnóstico", "🔍"), WORK("En proceso", "🛠"), READY("Listos", "✅"), DELIVERED("Entregados hoy", "📦")
    }

    fun column(r: RepairOrder, defs: List<StatusDef> = RepairStatus.defs, now: Long = Time.now()): Column? = when {
        RepairStatus.isClosed(r.status) -> if ((r.deliveredAt ?: 0) >= Time.startOfDay(now)) Column.DELIVERED else null
        RepairStatus.isReady(r.status) -> Column.READY
        r.status in checkKeys(defs) -> Column.CHECK
        else -> Column.WORK
    }

    /**
     * El estado al soltar una tarjeta en otra columna: el primero de esa columna en la lista del negocio. Null en
     * "Entregados hoy": entregar se hace con "Entregar y cobrar" (se abre esa pantalla).
     */
    fun targetStatus(c: Column, defs: List<StatusDef> = RepairStatus.defs): String? = when (c) {
        Column.CHECK -> if (defs.any { it.key == RepairStatus.DIAGNOSIS && it.key in checkKeys(defs) }) RepairStatus.DIAGNOSIS else RepairStatus.RECEIVED
        Column.WORK -> {
            val check = checkKeys(defs)
            defs.firstOrNull { it.kind == StatusKind.WORK && it.key !in check }?.key ?: defs.firstOrNull { it.kind == StatusKind.WAIT && it.key !in check }?.key
        }
        Column.READY -> RepairStatus.READY
        Column.DELIVERED -> null
    }

    // ---------- Los números de arriba ----------

    data class Kpis(
        val inShop: Int,
        val inDiagnosis: Int,
        val ready: Int,
        val readyDue: Long,
        val waitingPart: Int,
        val notPicked: Int,
        /** El que más lleva sin retirar: el cliente y los días. */
        val notPickedFirst: Pair<String, Int>?,
        val collectedMonth: Long,
        val deliveredMonth: Int,
    )

    fun kpis(repairs: List<RepairOrder>, lines: List<RepairLine>, readySince: Map<Long, Long?>, now: Long = Time.now()): Kpis {
        val open = repairs.filter { inShop(it) }
        val ready = open.filter { RepairStatus.isReady(it.status) }
        val byOrder = lines.groupBy { it.repairId }
        val notPicked = ready.map { it to it.daysReady(readySince[it.id], now) }.filter { it.second >= RepairInfo.REMIND_DAYS }.sortedByDescending { it.second }
        val month = Time.startOfMonth(now)
        val delivered = repairs.filter { RepairStatus.isClosed(it.status) && (it.deliveredAt ?: 0) >= month }
        return Kpis(
            inShop = open.size,
            inDiagnosis = open.count { it.status == RepairStatus.DIAGNOSIS },
            ready = ready.size,
            readyDue = ready.sumOf { r -> RepairInfo.due(r, byOrder[r.id].orEmpty()).let { if (it.kind == RepairDue.Kind.OWES || it.kind == RepairDue.Kind.NOT_REPAIRED) it.amount else 0L } },
            waitingPart = open.count { RepairMessages.isPartsWait(it.status) },
            notPicked = notPicked.size,
            notPickedFirst = notPicked.firstOrNull()?.let { (r, d) -> r.clientName.trim() to d },
            collectedMonth = delivered.sumOf { it.total },
            deliveredMonth = delivered.size,
        )
    }

    /** Desde cuándo está lista cada orden que sigue en el taller (del historial; null = no se sabe). */
    fun readySince(repairs: List<RepairOrder>, events: List<RepairEvent>): Map<Long, Long?> {
        val byOrder = events.groupBy { it.repairId }
        return repairs.filter { RepairStatus.isReady(it.status) }.associate { it.id to RepairInfo.readySince(byOrder[it.id].orEmpty(), it.status) }
    }

    // ---------- Cada fila ----------

    /** "hoy 4:10 p. m.", "ayer" o "17/12". */
    fun whenShort(ms: Long, now: Long = Time.now()): String {
        val today = Time.startOfDay(now)
        val d = Time.local(ms)
        return when {
            ms >= today && ms < Time.addDays(today, 1) -> "hoy ${Time.time(ms)}"
            ms >= Time.addDays(today, -1) && ms < today -> "ayer"
            else -> "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}"
        }
    }

    /** "hoy 6:00 p. m.", "mañana" o "lun 21/12" (la hora solo si se puso). */
    private fun etaText(ms: Long, now: Long): String {
        val today = Time.startOfDay(now)
        val d = Time.local(ms)
        val hasTime = d.hour != 0 || d.minute != 0
        val day = when {
            ms >= today && ms < Time.addDays(today, 1) -> "hoy"
            ms >= Time.addDays(today, 1) && ms < Time.addDays(today, 2) -> "mañana"
            else -> "${Time.weekday(ms)} ${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}"
        }
        return if (hasTime) "$day ${Time.time(ms)}" else day
    }

    /** La línea del tiempo de una fila y si va en rojo (atrasado). */
    data class When(val text: String, val late: Boolean = false)

    fun whenLine(r: RepairOrder, readySince: Long?, notifiedAt: Long?, now: Long = Time.now()): When = when {
        RepairStatus.isClosed(r.status) -> When("entregado " + whenShort(r.deliveredAt ?: r.updatedAt, now))
        RepairStatus.isReady(r.status) -> if (notifiedAt != null) When("avisado " + whenShort(notifiedAt, now)) else When(whenShort(readySince ?: r.updatedAt, now))
        r.estimatedAt != null && r.daysLate(now) > 0 -> r.daysLate(now).let { When("atrasado $it ${if (it == 1) "día" else "días"}", true) }
        r.estimatedAt != null -> When("entrega " + etaText(r.estimatedAt!!, now))
        else -> When("recibido " + whenShort(r.createdAt, now))
    }

    /** Busca por el código, el cliente, el teléfono (solo los números), el IMEI, la marca, el modelo o la falla. */
    fun search(r: RepairOrder, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val digits = Phones.digits(q).takeIf { q.none(Char::isLetter) }.orEmpty()
        return listOf(r.code, r.clientName, r.clientPhone, r.serial, r.brand, r.model, r.problem).any { it.contains(q, true) } ||
            (digits.length >= 3 && Phones.digits(r.clientPhone).contains(digits))
    }

    /** Técnico: null = todos, "" = sin asignar, o su nombre. */
    fun byTech(r: RepairOrder, tech: String?): Boolean = tech == null || r.technician.trim().equals(tech, ignoreCase = true)
}
