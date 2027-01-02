package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.db.SpaNote
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Las opciones para tocar en la nota de la sesión (se cambian en Masajes → Terapeutas). */
data class SpaNoteOptions(val zones: List<String>, val oils: List<String>)

/**
 * Masajes (96): la nota de cada sesión. Al terminar la cita, quien la atendió toca las zonas, la presión y el aceite y escribe
 * "Cómo va / para la próxima" (se puede saltar). En la cita siguiente del mismo cliente sale "Última vez: …" y en su ficha, la
 * línea de tiempo de sus sesiones. Lo usan el equipo, el principal y la nube (la misma cuenta).
 */
object SpaNotes {
    /** Las listas de opciones, en la configuración (separadas por coma). Vacías = las de entrada. */
    const val ZONES_KEY = "spaNoteZones"
    const val OILS_KEY = "spaNoteOils"

    val DEFAULT_ZONES = listOf("Espalda", "Cuello", "Hombros", "Piernas", "Pies", "Cara")
    val DEFAULT_OILS = listOf("Almendras", "Lavanda", "Eucalipto", "Sin aceite")

    const val SOFT = "SUAVE"
    const val MEDIUM = "MEDIA"
    const val STRONG = "FUERTE"
    val PRESSURES = listOf(SOFT, MEDIUM, STRONG)

    fun pressureLabel(p: String) = when (p) { SOFT -> "Suave"; MEDIUM -> "Media"; STRONG -> "Fuerte"; else -> p }

    /** Una lista guardada ("Espalda, Cuello") como lista, sin repetidos ni vacíos. */
    fun split(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    /** Para guardar una lista: sin comas dentro de cada opción. */
    fun join(list: List<String>): String = list.map { it.replace(",", " ").replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.joinToString(",")

    fun options(rows: Map<String, String>) = SpaNoteOptions(
        rows[ZONES_KEY]?.let(::split)?.ifEmpty { null } ?: DEFAULT_ZONES,
        rows[OILS_KEY]?.let(::split)?.ifEmpty { null } ?: DEFAULT_OILS,
    )

    /** "espalda y cuello, presión media, lavanda" (lo de "Última vez"); "" si no se tocó nada. */
    fun summary(zones: List<String>, pressure: String, oil: String): String {
        val z = zones.map { it.lowercase() }
        val zoneText = when (z.size) { 0 -> null; 1 -> z[0]; else -> z.dropLast(1).joinToString(", ") + " y " + z.last() }
        return listOfNotNull(zoneText, pressure.takeIf { it.isNotBlank() }?.let { "presión ${pressureLabel(it).lowercase()}" }, oil.trim().lowercase().ifBlank { null })
            .joinToString(", ")
    }

    fun summary(n: SpaNote) = summary(split(n.zones), n.pressure, n.oil)

    /** "Espalda, cuello · Media · Lavanda" (la línea de la ficha del cliente). */
    fun detail(n: SpaNote): String {
        val z = split(n.zones)
        val zoneText = z.mapIndexed { i, s -> if (i == 0) s else s.lowercase() }.joinToString(", ").ifBlank { null }
        return listOfNotNull(zoneText, n.pressure.ifBlank { null }?.let(::pressureLabel), n.oil.ifBlank { null }).joinToString(" · ")
    }

    // ---------- La operación ----------

    fun save(r: Repository, op: Op.SaveSpaNote, now: Long): Long {
        val a = r.db.agendaQueries.byId(op.appointmentId).executeAsOneOrNull() ?: throw RuleException("Esa cita ya no existe")
        if (op.pressure.isNotBlank() && op.pressure !in PRESSURES) throw RuleException("Presión no válida")
        val zones = join(op.zones.map { it.take(30) }.take(20))
        val oil = op.oil.trim().take(40)
        val note = op.note.trim().take(500)
        if (zones.isEmpty() && op.pressure.isBlank() && oil.isEmpty() && note.isEmpty()) throw RuleException("Toca algo o escribe la nota (o toca Saltar)")
        val old = r.db.spaNoteQueries.byAppointment(a.id).executeAsOneOrNull()
        if (old != null) {
            r.db.spaNoteQueries.update(zones, op.pressure, oil, note, op.user, now, old.id)
            return old.id
        }
        r.db.spaNoteQueries.insert(a.id, a.clientId, a.clientName, a.therapist, a.service, a.startAt, zones, op.pressure, oil, note, op.user, now, now)
        return r.db.spaNoteQueries.lastId().executeAsOne().also { r.tagBranch("spaNote", it) }
    }

    /** Lo que queda en la actividad. */
    fun describe(r: Repository, op: Op.SaveSpaNote): Pair<String, String>? = r.db.agendaQueries.byId(op.appointmentId).executeAsOneOrNull()?.let {
        "Anotó la nota de la sesión" to listOf(it.clientName, it.service, Time.dateTime(it.startAt)).filter { s -> s.isNotBlank() }.joinToString(" · ")
    }

    /** Lo que un principal de antes ([com.vitrinapos.net.NET_LEVEL_SPA_NOTES]) no entiende: la nota de la sesión. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SaveSpaNote

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para guardar las notas de las sesiones"

    // ---------- Lo que se lee ----------

    /** La última nota del cliente de la cita [a] antes de ella (null = es la primera, o no tiene cliente). */
    fun lastBefore(r: Repository, a: com.vitrinapos.db.Appointment): SpaNote? =
        a.clientId?.let { r.db.spaNoteQueries.lastBefore(it, a.startAt, a.id).executeAsOneOrNull() }
}

/** Las opciones de la nota (zonas y aceites), leídas ahora de la base. */
fun Repository.spaNoteOptionsNow(): SpaNoteOptions =
    SpaNotes.options(db.settingQueries.selectAll().executeAsList().filter { it.key == SpaNotes.ZONES_KEY || it.key == SpaNotes.OILS_KEY }.associate { it.key to it.content })

/** Las opciones de la nota, al día cuando se cambian (también desde otro equipo). */
fun Repository.spaNoteOptionsFlow(): Flow<SpaNoteOptions> = db.settingQueries.selectAll().asFlow().mapToList(io)
    .map { rows -> SpaNotes.options(rows.filter { it.key == SpaNotes.ZONES_KEY || it.key == SpaNotes.OILS_KEY }.associate { it.key to it.content }) }
    .distinctUntilChanged()

/** Guarda las listas de zonas y aceites (vacías = las de entrada). */
suspend fun Repository.saveSpaNoteOptions(zones: List<String>, oils: List<String>) {
    runOp(Op.SaveSettings(mapOf(SpaNotes.ZONES_KEY to SpaNotes.join(zones), SpaNotes.OILS_KEY to SpaNotes.join(oils))))
}

/** Anota la nota de la sesión de la cita [appointmentId]. Devuelve su id. */
suspend fun Repository.saveSpaNote(appointmentId: Long, zones: List<String>, pressure: String, oil: String, note: String): Long =
    runOp(Op.SaveSpaNote(appointmentId, zones, pressure, oil, note, userName)).jsonPrimitive.long

/** Cambia cuando se anota una nota (las pantallas se ponen al día). */
fun Repository.spaNotesTick(): Flow<Long> = db.spaNoteQueries.all().asFlow().map { System.nanoTime() }

suspend fun Repository.spaNoteOf(appointmentId: Long): SpaNote? = withContext(io) { db.spaNoteQueries.byAppointment(appointmentId).executeAsOneOrNull() }

/** "Última vez" para la cita [a]: la nota anterior del mismo cliente. */
suspend fun Repository.lastSpaNote(a: com.vitrinapos.db.Appointment): SpaNote? = withContext(io) { SpaNotes.lastBefore(this@lastSpaNote, a) }

/** Las notas de las sesiones del cliente, la más reciente primero (su ficha). */
suspend fun Repository.spaNotesOfClient(clientId: Long, limit: Long = 30): List<SpaNote> = withContext(io) { db.spaNoteQueries.ofClient(clientId, limit).executeAsList() }
