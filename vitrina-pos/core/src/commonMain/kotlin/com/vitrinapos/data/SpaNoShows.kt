package com.vitrinapos.data

import com.vitrinapos.db.Appointment
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus

/** Las faltas de un cliente que cuentan (de la más vieja a la más nueva) y cuántas citas tuvo en ese tiempo. */
data class NoShowRecord(val misses: List<Appointment>, val total: Int) {
    val count get() = misses.size
}

/**
 * Masajes (94): clientes que faltan. Se cuentan las citas "No vino" de cada cliente en los últimos [MONTHS] meses, menos las
 * perdonadas (tabla noShowPardon). La regla se elige en Masajes → Reservas en línea ([BookingConf.noShowOn],
 * [BookingConf.noShowMin], [BookingConf.noShowDo]) y viene apagada: nada cambia hasta encenderla.
 *
 * En la página de reservas no hay ficha: el cliente se reconoce por el teléfono ([phoneKey], los 10 últimos dígitos). Una
 * cita cuenta para un cliente si es de su ficha o si su teléfono (el de la cita o el de la ficha de la cita) es el mismo.
 * La regla la aplica quien recibe la reserva (la nube) al crearla: el cliente nunca ve la palabra "faltas", solo el depósito
 * o el aviso de que llame o escriba.
 */
object SpaNoShows {
    /** Pedirle depósito siempre (el de la página de masajes, aunque la página no lo pida). */
    const val DEPOSIT = "DEPOSIT"
    /** No dejarlo reservar en línea (que llame o escriba por WhatsApp). */
    const val BLOCK = "BLOCK"
    /** Solo avisar en la agenda y en Nueva cita. */
    const val WARN = "WARN"
    val actions = setOf(DEPOSIT, BLOCK, WARN)

    /** Lo que guarda la página de masajes (un equipo de antes no lo conoce: ver [Bookings.keepNewFields]). */
    val CONF_KEYS = listOf("noShowOn", "noShowMin", "noShowDo")

    /** Las faltas de hace más de estos meses no cuentan. */
    const val MONTHS = 6

    /** Lo que dice la página cuando no lo deja reservar (también si no se puede cobrar el depósito en línea). */
    const val BLOCK_TITLE = "Esta hora no se puede reservar en línea"
    const val BLOCK_TEXT = "Esta hora no se puede reservar en línea. Escríbenos por WhatsApp o llámanos y te buscamos un espacio."

    fun since(now: Long): Long = Time.startOfDay(Time.local(now).date.minus(MONTHS, DateTimeUnit.MONTH))

    /** El teléfono para reconocer al cliente: los 10 últimos dígitos ("" si tiene menos de 7). */
    fun phoneKey(phone: String): String = phone.filter(Char::isDigit).takeLast(10).takeIf { it.length >= 7 } ?: ""

    /** La regla de la página de masajes, si está encendida (null = apagada). */
    fun rule(s: AppSettings): BookingConf? = Bookings.conf(s, BookingKind.SPA).takeIf { it.noShowOn && s.modSpa }

    /** "Faltó 2 veces". */
    fun label(n: Int) = "Faltó $n ${if (n == 1) "vez" else "veces"}"

    /** "Faltó 2 de 9 citas". */
    fun ofText(n: Int, total: Int) = "Faltó $n de $total ${if (total == 1) "cita" else "citas"}"

    /** "2 faltas". */
    fun times(n: Int) = "$n ${if (n == 1) "falta" else "faltas"}"

    /** Lo que se elige en "Qué pasa en la página de reservas". */
    fun actionTitle(a: String) = when (a) { BLOCK -> "No dejarlo reservar en línea"; WARN -> "Solo avisarme"; else -> "Pedirle depósito siempre" }

    // ---------- Quién es quién ----------

    /** A quién se le cuentan las faltas: su ficha (si tiene) y su teléfono. */
    private class Who(val clientId: Long?, val key: String)

    /** Los teléfonos de las fichas, leídos una vez. */
    private class Phones(private val r: Repository) {
        private val cache = HashMap<Long, String>()
        fun of(id: Long): String = cache.getOrPut(id) { phoneKey(r.db.clientQueries.selectById(id).executeAsOneOrNull()?.phone.orEmpty()) }
    }

    private fun match(a: Appointment, who: Who, phones: Phones): Boolean =
        (who.clientId != null && a.clientId == who.clientId) ||
            (who.key.isNotEmpty() && (phoneKey(a.phone) == who.key || a.clientId?.let { phones.of(it) } == who.key))

    private fun who(clientId: Long?, phone: String, phones: Phones) =
        Who(clientId, phoneKey(phone).ifEmpty { clientId?.let { phones.of(it) }.orEmpty() })

    // ---------- Contar ----------

    /** Las faltas que cuentan y cuántas citas tuvo (sin las canceladas) en los últimos [MONTHS] meses. */
    fun record(r: Repository, clientId: Long?, phone: String, now: Long = Time.now()): NoShowRecord {
        val phones = Phones(r)
        val w = who(clientId, phone, phones)
        if (w.clientId == null && w.key.isEmpty()) return NoShowRecord(emptyList(), 0)
        val from = since(now)
        val misses = r.db.noShowQueries.misses(from, now).executeAsList().filter { match(it, w, phones) }
        val total = r.db.agendaQueries.between(from, now + 1).executeAsList()
            .count { it.status != AppointmentStatus.CANCELLED && match(it, w, phones) }
        return NoShowRecord(misses, total.coerceAtLeast(misses.size))
    }

    fun count(r: Repository, clientId: Long?, phone: String, now: Long = Time.now()): Int = record(r, clientId, phone, now).count

    /**
     * "Faltó N veces" en la agenda: las citas de [list] (por venir o en curso) cuyo cliente llegó al número de la regla.
     * Con la regla apagada, nada.
     */
    fun agendaCounts(r: Repository, list: List<Appointment>, now: Long = Time.now()): Map<Long, Int> {
        val rule = rule(r.currentSettings()) ?: return emptyMap()
        val live = list.filter { it.status !in setOf(AppointmentStatus.NO_SHOW, AppointmentStatus.CANCELLED, AppointmentStatus.DONE) }
        if (live.isEmpty()) return emptyMap()
        val misses = r.db.noShowQueries.misses(since(now), now).executeAsList()
        if (misses.size < rule.noShowMin) return emptyMap()
        val phones = Phones(r)
        return live.mapNotNull { a ->
            val w = who(a.clientId, a.phone, phones)
            val n = misses.count { match(it, w, phones) }
            if (n >= rule.noShowMin) a.id to n else null
        }.toMap()
    }

    /** Lo que se dice en Nueva cita: cuántas veces faltó, si llegó al número de la regla encendida (null = nada). */
    fun warning(r: Repository, clientId: Long?, phone: String, now: Long = Time.now()): Int? {
        val rule = rule(r.currentSettings()) ?: return null
        return count(r, clientId, phone, now).takeIf { it >= rule.noShowMin }
    }

    // ---------- La página de reservas ----------

    /** Qué hacer con una reserva de la página de [kind] hecha con ese teléfono ([DEPOSIT], [BLOCK], [WARN] o null = nada). */
    fun webAction(r: Repository, kind: String, phone: String, now: Long = Time.now()): String? {
        if (kind != BookingKind.SPA) return null
        val rule = rule(r.currentSettings()) ?: return null
        if (phoneKey(phone).isEmpty()) return null
        return rule.noShowDo.takeIf { count(r, null, phone, now) >= rule.noShowMin }
    }

    /**
     * La regla al crear una reserva desde la página: si no lo deja reservar (o hay que pedirle depósito y no se puede cobrar en
     * línea), no se reserva. Devuelve true si hay que pedirle el depósito aunque la página no lo pida.
     */
    fun webRule(r: Repository, kind: String, phone: String, withDeposit: Boolean, now: Long = Time.now()): Boolean = when (webAction(r, kind, phone, now)) {
        BLOCK -> throw RuleException(BLOCK_TEXT)
        DEPOSIT -> if (withDeposit) true else throw RuleException(BLOCK_TEXT)
        else -> false
    }

    // ---------- Perdonar (operación) ----------

    fun forgive(r: Repository, op: Op.ForgiveNoShows, now: Long) {
        val ids = op.ids.distinct()
        if (ids.isEmpty()) throw RuleException("No hay faltas para perdonar")
        if (ids.size > 500) throw RuleException("Son demasiadas faltas de una vez")
        for (id in ids) {
            val a = r.db.agendaQueries.byId(id).executeAsOneOrNull() ?: continue
            // Ya no dice "No vino" u otro equipo ya la perdonó: no pasa nada.
            if (a.status != AppointmentStatus.NO_SHOW || r.db.noShowQueries.pardoned(id).executeAsOne() > 0) continue
            r.db.noShowQueries.insert(id, op.user.trim().take(60), now, now)
            r.tagBranch("noShowPardon", r.db.noShowQueries.lastId().executeAsOne())
        }
    }

    /** La actividad: "Perdonó las faltas · Carmen Díaz · 2 faltas". */
    fun describe(r: Repository, op: Op.ForgiveNoShows): Pair<String, String> {
        val name = op.clientId?.let { r.db.clientQueries.selectById(it).executeAsOneOrNull()?.name }
            ?: op.ids.firstNotNullOfOrNull { r.db.agendaQueries.byId(it).executeAsOneOrNull()?.clientName }.orEmpty()
        return "Perdonó las faltas" to listOf(name, times(op.ids.distinct().size)).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** Lo que un principal de antes ([com.vitrinapos.net.NET_LEVEL_SPA_NOSHOW]) no entiende: perdonar las faltas. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.ForgiveNoShows

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para perdonar las faltas de los clientes"
}

// ---------- Para las pantallas ----------

/** Las faltas de un cliente (su ficha y su teléfono) que cuentan ahora. */
suspend fun Repository.noShowsOf(clientId: Long?, phone: String): NoShowRecord = withContext(io) { SpaNoShows.record(this@noShowsOf, clientId, phone) }

/** "Faltó N veces" en Nueva cita (null = la regla está apagada o no llega al número). */
suspend fun Repository.noShowWarning(clientId: Long?, phone: String): Int? = withContext(io) { SpaNoShows.warning(this@noShowWarning, clientId, phone) }

/** Perdona esas faltas del cliente (ya no cuentan para la regla). */
suspend fun Repository.forgiveNoShows(clientId: Long?, ids: List<Long>) { runOp(Op.ForgiveNoShows(clientId, ids, userName)) }
