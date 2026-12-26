package com.vitrinapos.data

import com.vitrinapos.db.RepairEvent
import com.vitrinapos.db.RepairOrder
import kotlinx.serialization.Serializable

/**
 * Novedad al cliente (taller): cuando un equipo dura en diagnóstico o en reparación, el taller le manda un mensaje corto
 * ("Seguimos trabajando con tu equipo…") que el cliente ve en la página de su orden, para que sepa que se le da
 * seguimiento. Se guarda en el historial de la orden como un evento propio ([EVENT]): no es un cambio de estado, así que
 * no mueve "listo hace N días" ni el paso de la página. El texto es solo texto (nunca HTML) y es lo único que ve el
 * cliente, con el nombre de quien lo mandó y la hora.
 */
object RepairNews {
    /** El estado con que se anota en el historial ([RepairEvent.note] lleva el texto que ve el cliente). */
    const val EVENT = "NOVEDAD_TALLER"

    /** Lo más largo de un mensaje. */
    const val MAX_LEN = 300

    /** Cuántos mensajes ve el cliente en la página (los últimos). */
    const val PUBLIC_MAX = 20

    /** Horas que un mensaje sale con "Nuevo" en la página del cliente. */
    const val FRESH_HOURS = 24

    /** "Recordar enviar novedad después de" (días; 0 = Nunca). */
    const val DEFAULT_REMIND_DAYS = 2
    val remindOptions = listOf(0, 1, 2, 3, 5, 7)
    fun remindLabel(days: Int) = when (days) { 0 -> "Nunca"; 1 -> "1 día"; else -> "$days días" }

    /** Los mensajes rápidos de fábrica (se cambian en Configuración → Taller). */
    val defaults = listOf(
        "Seguimos trabajando con tu equipo. No te preocupes, te avisamos en cuanto esté listo.",
        "Estamos haciendo pruebas para encontrar la falla exacta.",
        "La falla es más compleja de lo normal; necesitamos un poco más de tiempo para repararla bien.",
        "Estamos esperando una pieza; en cuanto llegue seguimos.",
    )

    /** Cuántos mensajes rápidos se guardan. */
    const val QUICK_MAX = 12

    fun isNews(status: String) = status == EVENT

    /** El texto limpio: sin caracteres de control, los espacios y saltos de línea juntos en uno, y hasta [MAX_LEN]. */
    fun clean(text: String): String =
        text.replace(Regex("[\\p{Cntrl}\\u2028\\u2029]+"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_LEN).trim()

    /** Los mensajes rápidos guardados (uno por línea); vacío = los de fábrica. */
    fun quick(stored: String): List<String> {
        if (stored.isBlank()) return defaults
        return stored.lines().map { clean(it) }.filter { it.isNotEmpty() }.distinct().take(QUICK_MAX).ifEmpty { defaults }
    }

    /** Para guardar: uno por línea. Iguales a los de fábrica = vacío (así, si cambian los de fábrica, se ven los nuevos). */
    fun formatQuick(list: List<String>): String {
        val l = list.map { clean(it) }.filter { it.isNotEmpty() }.distinct().take(QUICK_MAX)
        return if (l.isEmpty() || l == defaults) "" else l.joinToString("\n")
    }

    /** Un principal de antes no conoce la novedad (la perdería). */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SendRepairNews

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para enviar novedades al cliente"

    /** Las novedades de la orden, de la más vieja a la más nueva. */
    fun of(events: List<RepairEvent>): List<RepairEvent> =
        events.filter { isNews(it.status) && it.note.isNotBlank() }.sortedWith(compareBy({ it.createdAt }, { it.id }))

    fun last(events: List<RepairEvent>): RepairEvent? = of(events).lastOrNull()

    /**
     * La última vez que el cliente vio algo nuevo en su página: el último cambio de estado o la última novedad (lo que
     * pasó después). Un abono, una foto, una nota o un aviso por WhatsApp no cuentan. Sin historial, la fecha de la orden.
     */
    fun lastActivity(r: RepairOrder, events: List<RepairEvent>): Long {
        var last = r.createdAt
        var prev: String? = null
        for (e in events.filter { it.repairId == r.id }.sortedWith(compareBy({ it.createdAt }, { it.id }))) {
            if (isNews(e.status)) { last = maxOf(last, e.createdAt); continue }
            if (RepairInfo.isSideEvent(e.status)) continue
            if (e.status != prev) last = maxOf(last, e.createdAt)
            prev = e.status
        }
        return last
    }

    /**
     * "⏳ 3 días sin novedad · Enviar": los días desde la última novedad o cambio de estado, si llegan a [remindDays] y la
     * orden sigue en el taller trabajándose o esperando (no lista, sin reparar ni entregada). Null = no se recuerda.
     */
    fun staleDays(r: RepairOrder, events: List<RepairEvent>, remindDays: Int, now: Long = Time.now()): Int? {
        if (remindDays <= 0 || !RepairStatus.isPending(r.status)) return null
        val days = ((Time.startOfDay(now) - Time.startOfDay(lastActivity(r, events))) / 86_400_000L).toInt()
        return days.takeIf { it >= remindDays }
    }

    fun staleText(days: Int) = "⏳ $days ${if (days == 1) "día" else "días"} sin novedad · Enviar"

    /** El subtítulo de la ventana: "LG V60 ThinQ · Bebelo · sigue En diagnóstico". */
    fun subtitle(r: RepairOrder): String =
        listOf(r.deviceName, r.clientName.trim()).filter { it.isNotBlank() }.joinToString(" · ") + " · sigue " + RepairStatus.label(r.status)

    /** El título del mensaje en "Avisar por WhatsApp" (y en el historial: "💬 Aviso por WhatsApp: Novedad"). */
    const val WHATSAPP_TITLE = "Novedad"

    /**
     * "Avisarle también por WhatsApp": el saludo con el equipo y la orden, el mismo texto que ve en la página y el enlace
     * de su consulta (si el negocio lo tiene).
     */
    fun whatsAppText(s: AppSettings, r: RepairOrder, text: String, link: String?): String {
        val name = r.clientName.trim().split(' ').first()
        val shop = s.businessName.ifBlank { "el taller" }
        return "Hola $name, te saluda $shop. Sobre tu ${r.deviceName} (orden ${r.code}): " + clean(text) + RepairMessages.linkLine(link)
    }

    // ---------- Lo que ve el cliente ----------

    /** El nombre que ve el cliente: solo el primer nombre de quien lo mandó ("Bladimir"). */
    fun senderName(userName: String): String = userName.trim().split(Regex("\\s+")).firstOrNull().orEmpty().take(30)

    /**
     * Lo que dice debajo del nombre: "técnico" si es el técnico de la orden; si no, su puesto o su rol en el negocio
     * ("técnico", "administrador"…). Vacío si no se sabe (el dueño sin usuario).
     */
    fun senderRole(userName: String, technician: String, role: String?, jobTitle: String?): String {
        if (userName.isNotBlank() && userName.trim().equals(technician.trim(), ignoreCase = true)) return "técnico"
        jobTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.lowercase().take(30) }
        return role?.let { Roles.short(it).lowercase() }.orEmpty()
    }
}

/** Una novedad para la página del cliente: el texto, cuándo y quién (solo su primer nombre y su puesto). */
@Serializable
data class RepairNewsOut(
    val text: String,
    val at: String,
    val by: String = "",
    val role: String = "",
    /** Mandado hace menos de 24 horas: sale con "Nuevo". */
    val fresh: Boolean = false,
)
