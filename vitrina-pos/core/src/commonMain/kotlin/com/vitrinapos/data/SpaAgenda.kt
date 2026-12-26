package com.vitrinapos.data

import com.vitrinapos.db.Appointment
import kotlinx.datetime.LocalDate

/**
 * Un rato en que un terapeuta no está para citas: unas horas bloqueadas en la agenda ([blockId]) o un permiso aprobado en
 * Recursos Humanos ([leaveKind]: VACACIONES, LICENCIA o PERSONAL). De Recursos Humanos solo se copia el tipo y las fechas
 * (la nota no); el tipo solo se muestra a quien puede ver Recursos Humanos ([SpaAgenda.text]).
 */
data class SpaOff(
    val therapist: String, val startAt: Long, val endAt: Long,
    val blockId: Long? = null, val reason: String = "",
    val leaveKind: String? = null,
) {
    val isLeave get() = leaveKind != null
}

/**
 * Lo que la agenda pone en cada cita: si el paquete es regalo, si el cliente tiene notas de salud y la vez que no vino (2.ª, 3.ª…).
 * [noShows]: "Faltó N veces" (94) en las citas cuyo cliente llegó al número de la regla de Reservas en línea (ver [SpaNoShows]).
 */
data class AgendaInfo(val giftPackages: Set<Long> = emptySet(), val healthClients: Set<Long> = emptySet(), val noShowNth: Map<Long, Int> = emptyMap(),
    val noShows: Map<Long, Int> = emptyMap())

/**
 * La hora para la próxima cita ese [day]: [exact] = a la misma hora, con la misma terapeuta y cabina; si no se podía, la
 * primera hora libre de ese día con esa terapeuta y [why] dice por qué. [startAt] null = ese día no hay hora ([why]).
 */
data class NextSlot(val day: Long, val startAt: Long?, val therapist: String, val room: String, val exact: Boolean, val why: String = "")

/** Citas repetidas: las que se agendaron y las que no cupieron (el día y por qué). */
data class RepeatResult(val created: List<Long>, val failed: List<Pair<Long, String>>)

/**
 * Masajes (92): horas bloqueadas, vacaciones y permisos en la agenda, la próxima cita y las citas repetidas. Lo usan la
 * agenda, Nueva cita, las reglas de la cita y la página de reservas (en el equipo, el principal y la nube: la misma cuenta).
 */
object SpaAgenda {
    private const val MIN = 60_000L

    /** Como mucho, cuánto se bloquea de una vez (para vacaciones largas está Recursos Humanos). */
    const val MAX_BLOCK_DAYS = 31

    /** Los ratos sin citas que se cruzan con [from, to): horas bloqueadas y permisos aprobados de los terapeutas con su ficha. */
    fun offBetween(r: Repository, from: Long, to: Long, therapists: List<Therapist> = Therapists.parse(r.currentSettings().spaTherapists)): List<SpaOff> {
        val blocks = r.db.spaBlockQueries.between(to, from).executeAsList().map { SpaOff(it.therapist, it.startAt, it.endAt, blockId = it.id, reason = it.reason) }
        val linked = therapists.filter { it.userId != null }.associateBy { it.userId!! }
        if (linked.isEmpty() || to <= from) return blocks
        val first = Time.local(from).date.toString()
        val last = Time.local(to - 1).date.toString()
        val leaves = r.db.payrollQueries.leaves().executeAsList()
            .filter { it.status == Hr.APPROVED && it.toDay >= first && it.fromDay <= last }
            .mapNotNull { l ->
                val t = linked[l.userId] ?: return@mapNotNull null
                val a = runCatching { LocalDate.parse(l.fromDay) }.getOrNull() ?: return@mapNotNull null
                val b = runCatching { LocalDate.parse(l.toDay) }.getOrNull() ?: return@mapNotNull null
                SpaOff(t.name, Time.startOfDay(a), Time.addDays(Time.startOfDay(b), 1), leaveKind = l.kind)
            }
        return blocks + leaves
    }

    /** ¿[therapist] tiene algo que le impida una cita en [startAt, endAt)? */
    fun offFor(r: Repository, therapist: String, startAt: Long, endAt: Long, therapists: List<Therapist> = Therapists.parse(r.currentSettings().spaTherapists)): SpaOff? =
        offBetween(r, startAt, endAt, therapists).firstOrNull { it.therapist == therapist.trim() }

    /** ¿Ocupa el día entero? (vacaciones, o un bloqueo de "Todo el día"). */
    fun allDay(o: SpaOff) = o.isLeave || (o.startAt == Time.startOfDay(o.startAt) && o.endAt >= Time.addDays(Time.startOfDay(o.startAt), 1))

    /** "vacaciones", "licencia" o "permiso". */
    fun leaveWord(kind: String) = when (kind) { Hr.SICK -> "licencia"; Hr.PERSONAL -> "permiso"; else -> "vacaciones" }

    /** "hasta hoy", "hasta mañana" o "hasta el lun 14 dic" (el último día que no está). */
    fun until(o: SpaOff, now: Long = Time.now()): String {
        val last = Time.startOfDay(o.endAt - 1)
        val today = Time.startOfDay(now)
        return when (last) {
            today -> "hasta hoy"
            Time.addDays(today, 1) -> "hasta mañana"
            else -> "hasta el ${Time.weekday(last)} ${Time.shortDate(last)}"
        }
    }

    /** "de 2:00 p. m. a 4:00 p. m." o "todo el día". */
    fun hours(o: SpaOff) = if (allDay(o)) "todo el día" else "de ${Time.time(o.startAt)} a ${Time.time(o.endAt)}"

    /**
     * Lo que se dice en la agenda y en Nueva cita. Un permiso dice su tipo ("Rosa está de vacaciones hasta el lun 14 dic") solo
     * con [showKind] (quien puede ver Recursos Humanos, [HrPrivacy.STAFF] o más); si no, "Rosa no está disponible hasta…".
     */
    fun text(o: SpaOff, showKind: Boolean, now: Long = Time.now()): String = when {
        o.leaveKind != null && showKind -> "${o.therapist} está de ${leaveWord(o.leaveKind)} ${until(o, now)}"
        o.leaveKind != null -> "${o.therapist} no está disponible ${until(o, now)}"
        else -> "${o.therapist} tiene bloqueado ${hours(o)}" + if (o.reason.isNotBlank()) " (${o.reason})" else ""
    }

    /** Lo corto de un terapeuta en Nueva cita: "🌴 vacaciones", "🚫 no disponible" o "bloqueado 2:00 p. m.–4:00 p. m.". */
    fun short(o: SpaOff, showKind: Boolean): String = when {
        o.leaveKind != null && showKind -> "🌴 ${leaveWord(o.leaveKind)}"
        o.leaveKind != null -> "🚫 no disponible"
        allDay(o) -> "bloqueado todo el día"
        else -> "bloqueado ${Time.time(o.startAt)}–${Time.time(o.endAt)}"
    }

    /** Lo que dicen las reglas de la cita (en la nube o el principal no se sabe quién mira: sin el tipo de permiso). */
    fun ruleText(o: SpaOff): String = if (o.isLeave) "${o.therapist} no está disponible ${until(o)} (Recursos Humanos)" else text(o, false)

    // ---------- Horas bloqueadas (operaciones) ----------

    fun saveBlock(r: Repository, op: Op.SaveSpaBlock, now: Long): Long {
        val who = op.therapist.trim()
        if (who.isEmpty()) throw RuleException("Elige el terapeuta")
        if (op.endAt <= op.startAt) throw RuleException("La hora de \"Hasta\" va después de la de \"Desde\"")
        if (op.endAt - op.startAt > MAX_BLOCK_DAYS * 86_400_000L) throw RuleException("Se bloquea hasta un mes de una vez")
        r.db.spaBlockQueries.insert(who, op.startAt, op.endAt, op.reason.trim().take(80), op.user, now, now)
        return r.db.spaBlockQueries.lastId().executeAsOne().also { r.tagBranch("spaBlock", it) }
    }

    fun removeBlock(r: Repository, op: Op.RemoveSpaBlock, now: Long) {
        val b = r.db.spaBlockQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Esas horas ya no están bloqueadas")
        // Otro equipo ya lo quitó: no pasa nada.
        if (b.voided == 0L) r.db.spaBlockQueries.void(now, b.id)
    }

    /** Lo que un principal de antes ([com.vitrinapos.net.NET_LEVEL_SPA_AGENDA]) no entiende: bloquear y quitar horas. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SaveSpaBlock || op is Op.RemoveSpaBlock

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para bloquear horas en la agenda"

    // ---------- Lo que la agenda pone en cada cita ----------

    /** Paquetes regalados, clientes con notas de salud y la vez que no vino de cada cita "No vino" de [list]. */
    fun info(r: Repository, list: List<Appointment>): AgendaInfo {
        val gifts = list.mapNotNull { it.packageId }.distinct().filter { id ->
            r.db.spaQueries.packageById(id).executeAsOneOrNull()?.giftFrom?.isNotBlank() == true
        }.toSet()
        val health = list.mapNotNull { it.clientId }.distinct().filter { id ->
            r.db.clientQueries.selectById(id).executeAsOneOrNull()?.healthNotes?.isNotBlank() == true
        }.toSet()
        val wanted = list.filter { it.status == AppointmentStatus.NO_SHOW && it.clientId != null }
        val nth = if (wanted.isEmpty()) emptyMap() else {
            val all = r.db.spaBlockQueries.noShows().executeAsList().groupBy { it.clientId }
            wanted.associate { a -> a.id to (all[a.clientId].orEmpty().count { it.startAt < a.startAt || (it.startAt == a.startAt && it.id <= a.id) }) }
        }
        return AgendaInfo(gifts, health, nth, SpaNoShows.agendaCounts(r, list))
    }

    // ---------- La próxima cita y las repetidas ----------

    /**
     * La cita de [minutes] a la misma hora que [timeOf], ese [day], con [therapist] y [room]: si se puede, esa; si no y con
     * [fallback], la primera hora libre de ese día con esa terapeuta (en esa cabina u otra libre). Nunca una hora que ya pasó.
     */
    fun nextSlot(r: Repository, timeOf: Long, minutes: Int, therapist: String, room: String, day: Long, fallback: Boolean, now: Long = Time.now()): NextSlot {
        val t = Time.local(timeOf)
        val start = day + (t.hour * 60L + t.minute) * MIN
        val first = if (start <= now) "Esa hora ya pasó" else r.spaSlotProblem(start, minutes, therapist, room)
        if (first == null) return NextSlot(day, start, therapist, room, exact = true)
        if (!fallback) return NextSlot(day, null, therapist, room, exact = false, why = first)
        val s = r.currentSettings()
        val open = Clock.parse(s.spaOpen) ?: (8 * 60)
        val close = Clock.parse(s.spaClose) ?: (20 * 60)
        val rooms = s.spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val tryRooms = if (room.isBlank()) listOf("") else listOf(room) + rooms.filter { it != room }
        var m = open
        while (m + minutes <= close) {
            val at = day + m * MIN
            if (at > now) for (rm in tryRooms) {
                if (r.spaSlotProblem(at, minutes, therapist, rm) == null)
                    return NextSlot(day, at, therapist, rm, exact = false, why = "a las ${Time.time(start)} ${r.spaBusyWord(start, minutes, therapist, room) ?: "no se puede"}")
            }
            m += 15
        }
        return NextSlot(day, null, therapist, room, exact = false, why = if (therapist.isNotBlank()) "$therapist no tiene hora libre ese día" else "No hay hora libre ese día")
    }
}
