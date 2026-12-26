package com.vitrinapos.data

import com.vitrinapos.db.RepairEvent
import com.vitrinapos.db.RepairLine
import com.vitrinapos.db.RepairOrder

/**
 * Taller (73): las fotos que se agregan en cualquier momento, el diagnóstico del técnico (solo lo ve el taller), el
 * presupuesto aprobado y cómo se leen del historial "listo hace N días" y "avisado por WhatsApp".
 *
 * Nada de esto mueve la fecha de la orden (updatedAt): agregar una foto no reinicia "listo hace 9 días".
 * En el historial cada cambio queda con un estado propio ([PHOTOS_ADDED]…), como la nota de la orden: no es un cambio de
 * estado, así que la página del cliente no lo muestra.
 */
object RepairInfo {
    /** Lo que se anota en el historial (el texto de [RepairEvent.note] dice lo que pasó). */
    const val PHOTOS_ADDED = "FOTOS_AGREGADAS"
    const val PHOTO_REMOVED = "FOTO_QUITADA"
    const val DIAGNOSIS = "DIAGNOSTICO_TALLER"
    const val APPROVED = "PRESUPUESTO_APROBADO"

    /** Lo más largo del diagnóstico del técnico. */
    const val DIAGNOSIS_MAX = 1000

    /** Fotos por orden. */
    const val MAX_PHOTOS = 20

    /** Días listo sin retirar para recordarle al cliente ("Sin retirar +7 días" y "Recordar"). */
    const val REMIND_DAYS = 7

    /** Por dónde aprobó el cliente el presupuesto. */
    const val WHATSAPP = "WhatsApp"
    const val IN_PERSON = "En persona"
    const val CALL = "Llamada"
    val channels = listOf(WHATSAPP, IN_PERSON, CALL)

    fun isInfoEvent(status: String) = status == PHOTOS_ADDED || status == PHOTO_REMOVED || status == DIAGNOSIS || status == APPROVED

    /** Un evento que no es un cambio de estado: la nota de la orden, lo de este archivo o una novedad al cliente ([RepairNews]). */
    fun isSideEvent(status: String) = isInfoEvent(status) || RepairDeposits.isNoteEvent(status) || RepairNews.isNews(status)

    /** "📷 1 foto agregada" / "📷 3 fotos agregadas". */
    fun photosAddedText(n: Int) = if (n == 1) "📷 1 foto agregada" else "📷 $n fotos agregadas"

    /** "📷 Foto quitada" / "📷 2 fotos quitadas". */
    fun photosRemovedText(n: Int) = if (n == 1) "📷 Foto quitada" else "📷 $n fotos quitadas"

    /** Cuántas fotos dice el evento ("📷 3 fotos agregadas" → 3). */
    fun photoCount(note: String): Int = Regex("""(\d+)\s+fotos?""").find(note)?.groupValues?.get(1)?.toIntOrNull() ?: 1

    /** "✓ Presupuesto aprobado · WhatsApp". */
    fun approvedText(via: String) = "✓ Presupuesto aprobado · $via"
    const val UNAPPROVED_TEXT = "Se quitó la aprobación del presupuesto"

    /** El canal guardado, limpio (null si no es uno de los de siempre). */
    fun channel(via: String): String? = channels.firstOrNull { it.equals(via.trim(), ignoreCase = true) }

    /** "por WhatsApp", "en persona" o "por llamada". */
    fun channelPhrase(via: String): String = when (channel(via)) {
        WHATSAPP -> "por WhatsApp"
        IN_PERSON -> "en persona"
        CALL -> "por llamada"
        else -> via.trim().lowercase()
    }

    /** Las fotos de la lista (sin vacías ni repetidas). */
    fun photos(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotBlank() }.distinct()

    /** Un principal de antes no conoce estas operaciones (las perdería). */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SetRepairPhotos || op is Op.SetRepairDiagnosis || op is Op.SetRepairApproval

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para agregar fotos, el diagnóstico del técnico y el presupuesto aprobado"

    // ---------- Lo que se lee del historial ----------

    /** Los eventos del más viejo al más nuevo. */
    private fun chrono(events: List<RepairEvent>) = events.sortedWith(compareBy({ it.createdAt }, { it.id }))

    /**
     * Desde cuándo está en su estado de ahora de tipo listo (o sin reparar): la hora del último cambio de estado que lo
     * puso ahí. Así un abono, una pieza o una foto no reinician "listo hace 9 días". Null si el historial no lo dice
     * (órdenes viejas): se usa la fecha de la orden.
     */
    fun readySince(events: List<RepairEvent>, status: String): Long? {
        if (!RepairStatus.isReady(status)) return null
        var prev: String? = null
        var since: Long? = null
        for (e in chrono(events)) {
            if (isSideEvent(e.status) || e.status == prev) continue
            since = if (RepairStatus.isReady(e.status)) e.createdAt else null
            prev = e.status
        }
        return since
    }

    /** La hora del último aviso por WhatsApp (null si nunca se avisó). [since]: solo los de después de esa hora. */
    fun lastWhatsApp(events: List<RepairEvent>, since: Long? = null): Long? =
        events.filter { !isSideEvent(it.status) && RepairReturns.whatsAppTitle(it) != null && (since == null || it.createdAt >= since) }.maxOfOrNull { it.createdAt }

    /**
     * Un abono anotado en el historial (con el mismo estado, después de recibir): "💵 Abono RD$2,000.00 · Efectivo".
     * Null si el evento no es un abono. El de la recepción ([first]) es "Recibido" con el abono al lado.
     */
    fun depositLine(e: RepairEvent, first: Boolean): String? {
        if (first || isSideEvent(e.status)) return null
        val n = e.note.trim()
        if (!n.startsWith("Abono ")) return null
        val inDrawer = Regex("""^Abono (.+?) \((ya estaba en la caja.*)\)$""").find(n)
        return when {
            inDrawer != null -> "💵 Abono ${inDrawer.groupValues[1]} · ${inDrawer.groupValues[2]}"
            " · " in n -> "💵 $n"
            else -> "💵 $n · ${PaymentMethods.CASH}"
        }
    }

    // ---------- Lo que debe y el mensaje de "ya está listo" ----------

    /** Lo que debe pagar al retirar, igual que en la ficha de la orden ("Debe pagar al retirar": piezas y mano de obra). */
    fun due(r: RepairOrder, lines: List<RepairLine>): RepairDue {
        val mine = lines.filter { it.repairId == r.id }
        val total = RepairCharge.of(r.estimate, r.labor, mine).dueTotal
        return r.due(total.takeIf { RepairStatus.kind(r.status) != StatusKind.NOT_REPAIRED })
    }

    /** El total de las piezas, servicios y mano de obra (null si la orden no tiene piezas ni servicios). */
    fun linesTotal(r: RepairOrder, lines: List<RepairLine>): Long? =
        RepairCharge.of(r.estimate, r.labor, lines.filter { it.repairId == r.id }).dueTotal
}

/** Días que lleva listo esperando que lo retiren, desde [readySince] (el cambio de estado) o, si no se sabe, la fecha de la orden. */
fun RepairOrder.daysReady(readySince: Long?, now: Long = Time.now()): Int =
    if (!RepairStatus.isReady(status)) 0 else ((Time.startOfDay(now) - Time.startOfDay(readySince ?: updatedAt)) / 86_400_000L).toInt().coerceAtLeast(0)
