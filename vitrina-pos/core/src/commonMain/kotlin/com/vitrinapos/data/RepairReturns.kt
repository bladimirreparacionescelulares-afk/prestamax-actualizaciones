package com.vitrinapos.data

import com.vitrinapos.db.RepairEvent
import com.vitrinapos.db.RepairOrder

/**
 * Reingresar un equipo del taller (70): el mismo equipo vuelve, por garantía (la misma falla, sin costo), para otro arreglo
 * (orden nueva con su precio, su recibo y su garantía) o solo para revisarlo. La orden nueva queda ligada a la de antes
 * ([RepairOrder.prevId]) y el historial del equipo junta todas sus órdenes: las ligadas y las del mismo IMEI o serie.
 */
object RepairReturns {
    const val WARRANTY = "WARRANTY"
    const val NEW = "NEW"
    const val CHECK = "CHECK"
    val all = listOf(WARRANTY, NEW, CHECK)

    /** Para el aviso de la recepción: "garantía", "otro arreglo" o "solo revisión". */
    fun label(kind: String): String = when (kind) { WARRANTY -> "garantía"; NEW -> "otro arreglo"; CHECK -> "solo revisión"; else -> "" }

    /** Para el título: "Garantía", "Otro arreglo" o "Solo revisión". */
    fun title(kind: String): String = label(kind).replaceFirstChar { it.uppercase() }

    /** El tipo que se guarda: uno de los tres, o vacío (llegó como un equipo nuevo). */
    fun clean(kind: String): String = kind.trim().uppercase().takeIf { it in all }.orEmpty()

    /** El IMEI o la serie para comparar: solo letras y números, sin mayúsculas. Null si es muy corto para fiarse (menos de 6). */
    fun serialKey(serial: String): String? = serial.filter { it.isLetterOrDigit() }.lowercase().takeIf { it.length >= 6 }

    /** La garantía de la orden sigue vigente. */
    fun warrantyActive(r: RepairOrder, now: Long = Time.now()): Boolean = r.warrantyUntil?.let { now <= it } ?: false

    private val newestFirst = compareByDescending<RepairOrder> { it.createdAt }.thenByDescending { it.number }

    /**
     * Todas las órdenes del mismo equipo, la más nueva primero: las unidas por reingresos (de una a la otra, en los dos
     * sentidos) y las que tienen el mismo IMEI o serie. Siempre incluye a [r].
     */
    fun deviceHistory(r: RepairOrder, all: List<RepairOrder>): List<RepairOrder> {
        val byId = all.associateBy { it.id }
        val children = all.filter { it.prevId != null }.groupBy { it.prevId }
        val bySerial = all.groupBy { serialKey(it.serial) }
        val seen = linkedMapOf(r.id to r)
        val queue = ArrayDeque(listOf(r))
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val next = buildList {
                cur.prevId?.let { byId[it] }?.let(::add)
                addAll(children[cur.id].orEmpty())
                serialKey(cur.serial)?.let { addAll(bySerial[it].orEmpty()) }
            }
            next.forEach { n -> if (seen.put(n.id, n) == null) queue.add(n) }
        }
        return seen.values.sortedWith(newestFirst)
    }

    /** Qué vez es esta orden del equipo en el taller (1 = la primera). */
    fun visitNumber(r: RepairOrder, all: List<RepairOrder>): Int {
        val h = deviceHistory(r, all)
        return h.size - h.indexOfFirst { it.id == r.id }
    }

    /** Las órdenes de antes con este IMEI o serie (la más nueva primero). Vacío si el número es muy corto. */
    fun sameSerial(serial: String, all: List<RepairOrder>, exceptId: Long? = null): List<RepairOrder> {
        val key = serialKey(serial) ?: return emptyList()
        return all.filter { it.id != exceptId && serialKey(it.serial) == key }.sortedWith(newestFirst)
    }

    /**
     * El borrador para reingresar [old]: el cliente, el equipo, el IMEI, el color y el código de desbloqueo copiados. Garantía:
     * sin costo y la falla empieza con "Garantía de REP-…: ". Otro arreglo o revisión: la falla vacía. [sameArrival]: llega
     * igual que la vez pasada (los daños, lo que funciona y los accesorios copiados).
     */
    fun prefill(old: RepairOrder, base: RepairDraft, kind: String, sameArrival: Boolean = true): RepairDraft {
        val k = clean(kind).ifEmpty { NEW }
        return base.copy(
            id = null, clientId = old.clientId, clientName = old.clientName, clientPhone = old.clientPhone, clientEmail = old.clientEmail,
            deviceType = old.deviceType, brand = old.brand, model = old.model, serial = old.serial, color = old.color,
            unlockType = old.unlockType, unlockCode = old.unlockCode,
            problem = if (k == WARRANTY) warrantyProblem(old) else "",
            conditionText = if (sameArrival) old.conditionText else "", accessories = if (sameArrival) old.accessories else "",
            photos = "", deposit = 0, notes = "",
            technician = old.technician,
            estimate = if (k == WARRANTY) 0 else base.estimate,
            diagnosisFee = if (k == WARRANTY) 0 else base.diagnosisFee,
            prevId = old.id, returnKind = k,
        )
    }

    /**
     * "Usar sus datos" al recibir un equipo cuyo IMEI ya vino: el cliente y el equipo de la última orden, ligada como otro
     * arreglo. Lo que ya se escribió de esta vez (la falla, cómo llega, el dinero) se queda.
     */
    fun useDataOf(old: RepairOrder, d: RepairDraft): RepairDraft = d.copy(
        clientId = old.clientId, clientName = old.clientName, clientPhone = old.clientPhone, clientEmail = old.clientEmail,
        deviceType = old.deviceType, brand = old.brand, model = old.model, serial = d.serial.ifBlank { old.serial }, color = old.color,
        unlockType = old.unlockType, unlockCode = old.unlockCode, prevId = old.id, returnKind = NEW,
    )

    fun warrantyProblem(old: RepairOrder) = "Garantía de ${old.code}: "

    /** Las reglas al guardar un reingreso: la garantía no cobra (presupuesto y diagnóstico en cero). */
    fun applyRules(d: RepairDraft): RepairDraft {
        val k = clean(d.returnKind)
        return if (k == WARRANTY) d.copy(returnKind = k, estimate = 0, diagnosisFee = 0) else d.copy(returnKind = k)
    }

    /** "Reingreso de REP-0003 · garantía" para el historial de la orden nueva. */
    fun eventText(prev: RepairOrder?, kind: String): String =
        listOfNotNull(prev?.let { "Reingreso de ${it.code}" } ?: "Reingreso", label(kind).ifBlank { null }).joinToString(" · ")

    /** Un principal de antes no guarda de qué orden volvió ni por qué (la orden quedaría suelta). */
    fun needsNewPrincipal(op: Op): Boolean =
        op is Op.SaveRepair && op.draft.id == null && (op.draft.prevId != null || op.draft.returnKind.isNotBlank())

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para reingresar equipos con su historial"

    // ---------- Avisos por WhatsApp en el historial de la orden ----------

    const val WHATSAPP_PREFIX = "Aviso por WhatsApp"

    /** La nota del aviso: "Aviso por WhatsApp: Listo para retirar". */
    fun whatsAppNote(title: String) = "$WHATSAPP_PREFIX: ${title.ifBlank { "mensaje" }}"

    /**
     * El aviso por WhatsApp se guarda con el mismo estado de la orden: en el historial no es otro "Entregado", es
     * "💬 Aviso por WhatsApp: <título>". Null si el evento no es un aviso.
     */
    fun whatsAppTitle(e: RepairEvent): String? = whatsAppTitle(e.note)

    fun whatsAppTitle(note: String): String? {
        val t = note.trim()
        if (!t.startsWith(WHATSAPP_PREFIX, ignoreCase = true)) return null
        return t.drop(WHATSAPP_PREFIX.length).trimStart(':', ' ').ifBlank { "mensaje" }
    }

    /** El renglón del historial: "💬 Aviso por WhatsApp: Gracias". */
    fun whatsAppLine(title: String) = "💬 $WHATSAPP_PREFIX: $title"
}
