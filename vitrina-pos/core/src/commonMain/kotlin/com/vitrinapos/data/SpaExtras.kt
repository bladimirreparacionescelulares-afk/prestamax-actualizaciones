package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.db.Appointment
import com.vitrinapos.db.Product
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.random.Random

/**
 * Un extra de los servicios de masajes: "Piedras calientes", +RD$400, sin tiempo extra ([minutes] = 0) o "15 minutos más",
 * +RD$600, +15 min. Está en los servicios [services] (un extra se puede poner en varios a la vez).
 */
@Serializable
data class SpaExtra(val id: Long, val name: String, val price: Long, val minutes: Int = 0, val services: List<Long> = emptyList())

/** Un extra dentro de una cita o reserva, con el precio y los minutos que tenía ese día (si después cambia, la cita no). */
@Serializable
data class ApptExtra(val id: Long, val name: String, val price: Long, val minutes: Int = 0)

/**
 * Masajes: extras dentro de la cita (maqueta aprobada, 95). Cada servicio puede tener extras: suman precio y, si llevan tiempo,
 * alargan la cita. Se eligen en Nueva cita y en la página de reservas; la cita dura lo que da con los extras (choques, almuerzo,
 * horas bloqueadas y cabinas usan esa duración). Al cobrar, cada extra sale como su propia línea de la venta (con el ITBIS del
 * servicio) y la comisión de la terapeuta los incluye. Con paquete, la sesión cubre el servicio y los extras se cobran.
 *
 * La lista de extras va en la configuración del negocio (clave [SETTING]) y se cambia con [Op.SaveSpaExtra]; los de cada cita
 * van en su columna extras. Lo usan el equipo, el principal y la nube (la misma cuenta).
 */
object SpaExtras {
    /** La clave en la configuración del negocio con la lista de extras. */
    const val SETTING = "spaExtras"

    /** Como mucho, cuántos minutos puede alargar un extra la cita. */
    const val MAX_MINUTES = 240

    /** Como mucho, cuántos extras lleva una cita. */
    const val MAX_PER_APPT = 10

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listOfExtras = ListSerializer(SpaExtra.serializer())
    private val listOfAppt = ListSerializer(ApptExtra.serializer())

    fun parse(text: String?): List<SpaExtra> =
        if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(listOfExtras, text) }.getOrDefault(emptyList())

    fun encode(list: List<SpaExtra>): String = json.encodeToString(listOfExtras, list)

    /** Los extras que tiene el negocio. */
    fun all(r: Repository): List<SpaExtra> = parse(r.db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == SETTING }?.content)

    /** Los extras del negocio, al día (para las pantallas). */
    fun flow(r: Repository): Flow<List<SpaExtra>> = r.db.settingQueries.selectAll().asFlow().mapToList(r.io)
        .map { rows -> parse(rows.firstOrNull { it.key == SETTING }?.content) }.distinctUntilChanged()

    /** Los extras de un servicio (en el orden en que se crearon). */
    fun forService(list: List<SpaExtra>, productId: Long?): List<SpaExtra> = if (productId == null) emptyList() else list.filter { productId in it.services }

    /** Número para un extra nuevo: lo pone el equipo (así dos equipos sin internet no chocan) y cabe en la página web. */
    fun newId(now: Long = Time.now()): Long = now * 100 + Random.nextInt(100)

    // ---------- Los extras de una cita ----------

    fun decodeAppt(text: String?): List<ApptExtra> =
        if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(listOfAppt, text) }.getOrDefault(emptyList())

    fun encodeAppt(list: List<ApptExtra>): String = if (list.isEmpty()) "" else json.encodeToString(listOfAppt, list)

    fun of(a: Appointment): List<ApptExtra> = decodeAppt(a.extras)

    fun snapshot(e: SpaExtra) = ApptExtra(e.id, e.name, e.price, e.minutes)

    fun price(list: List<ApptExtra>): Long = list.sumOf { it.price }
    fun price(a: Appointment): Long = price(of(a))
    fun minutes(list: List<ApptExtra>): Int = list.sumOf { it.minutes }
    fun minutes(a: Appointment): Int = minutes(of(a))

    /**
     * Lo marcado en Nueva cita ([picked], en el orden de [defs]): los que ya tenía la cita ([had]) se quedan con su precio de
     * ese día; los nuevos, con el de ahora.
     */
    fun pick(defs: List<SpaExtra>, had: List<ApptExtra>, picked: Collection<Long>): List<ApptExtra> {
        val order = defs.map { it.id } + had.map { it.id }
        return picked.distinct().sortedBy { id -> order.indexOf(id).let { if (it < 0) Int.MAX_VALUE else it } }
            .mapNotNull { id -> had.firstOrNull { it.id == id } ?: defs.firstOrNull { it.id == id }?.let(::snapshot) }
    }

    /** "15 minutos más", "20 min": un extra que es solo tiempo (en la agenda se dice con los minutos). */
    private fun justTime(name: String) = Regex("^\\d{1,3}\\s*(min|mins|minutos?)\\.?(\\s+m[aá]s)?$", RegexOption.IGNORE_CASE).matches(name.trim())

    /** Lo que dice la cita en la agenda: "+ Piedras calientes, 15 min más" (vacío sin extras). */
    fun agendaText(list: List<ApptExtra>): String {
        if (list.isEmpty()) return ""
        val names = list.filterNot { justTime(it.name) && it.minutes > 0 }.map { it.name }
        val more = minutes(list).takeIf { it > 0 }?.let { "$it min más" }
        return "+ " + (names + listOfNotNull(more)).joinToString(", ")
    }

    fun agendaText(a: Appointment): String = agendaText(of(a))

    /** Lo de un extra en la ficha del servicio: "+RD$400 · sin tiempo extra" o "+RD$600 · +15 min". */
    fun detail(e: SpaExtra, sym: String): String = "+${Money.whole(e.price, sym)} · " + if (e.minutes > 0) "+${e.minutes} min" else "sin tiempo extra"

    /** Lo de un extra en Nueva cita: "+RD$400" o "+RD$600 · 15 min". */
    fun pickText(price: Long, minutes: Int, sym: String): String = "+${Money.whole(price, sym)}" + if (minutes > 0) " · $minutes min" else ""

    // ---------- Cobrar la cita ----------

    /**
     * Las líneas para cobrar la cita en Vender: el servicio (si no va con paquete: la sesión del paquete lo cubre) y cada extra
     * como su propia línea, con el ITBIS del servicio. [product]: el servicio de la cita (null si ya no existe).
     */
    fun cartLines(a: Appointment, product: Product?): List<CartLine> {
        val base = if (a.packageId == null && product != null) listOf(CartLine.of(product)) else emptyList()
        val taxable = product?.taxable?.let { it == 1L } ?: true
        return base + of(a).map { e ->
            CartLine(null, e.name, "", 1.0, e.price, 0, taxable, null, false, service = true, taxRate = product?.taxRate)
        }
    }

    // ---------- Reservas en línea ----------

    /**
     * Los extras que pidió el cliente en la página (o el mostrador) para el masaje de [items] (el servicio va primero). Solo los
     * de ese servicio, con el precio de ahora; uno que ya no existe no deja reservar (que vuelva a elegir).
     */
    fun forBooking(r: Repository, kind: String, items: List<WashItem>, ids: List<Long>): List<ApptExtra> {
        if (ids.isEmpty()) return emptyList()
        if (kind != BookingKind.SPA) throw RuleException("Esta reserva no lleva extras")
        val defs = forService(all(r), items.firstOrNull()?.productId)
        return ids.distinct().take(MAX_PER_APPT).map { id ->
            defs.firstOrNull { it.id == id }?.let(::snapshot) ?: throw RuleException("Uno de los extras ya no se puede agregar: vuelve a elegirlos")
        }
    }

    /** El extra como un renglón de la reserva (sale en su detalle, suma al total y a los minutos). */
    fun item(e: ApptExtra) = WashItem(null, e.name, e.price, e.minutes)

    /** Los minutos de más que dan los extras [ids] del servicio [productId] (para buscar las horas libres). */
    fun minutesFor(r: Repository, productId: Long?, ids: List<Long>): Int =
        if (ids.isEmpty()) 0 else forService(all(r), productId).filter { it.id in ids }.sumOf { it.minutes }

    // ---------- Operaciones ----------

    /** Guarda (o quita) un extra de los servicios. Devuelve su id. */
    fun save(r: Repository, op: Op.SaveSpaExtra): Long {
        val list = all(r).toMutableList()
        val i = list.indexOfFirst { it.id == op.id }
        if (op.remove) {
            // Otro equipo ya lo quitó: no pasa nada.
            if (i >= 0) { list.removeAt(i); r.db.settingQueries.upsert(SETTING, encode(list)) }
            return op.id
        }
        if (op.id <= 0) throw RuleException("Extra no válido")
        val name = op.name.trim().take(60)
        if (name.isEmpty()) throw RuleException("Escribe el nombre del extra")
        if (op.price < 0) throw RuleException("El precio no puede ser negativo")
        if (op.minutes !in 0..MAX_MINUTES) throw RuleException("Los minutos extra van de 0 a $MAX_MINUTES")
        val services = op.services.distinct().filter { r.db.productQueries.selectById(it).executeAsOneOrNull() != null }
        if (services.isEmpty()) throw RuleException("Elige al menos un servicio para el extra")
        if (list.any { it.id != op.id && it.name.equals(name, ignoreCase = true) && it.services.any { s -> s in services } })
            throw RuleException("Ya hay un extra que se llama $name en ese servicio")
        val e = SpaExtra(op.id, name, op.price, op.minutes, services)
        if (i >= 0) list[i] = e else list += e
        r.db.settingQueries.upsert(SETTING, encode(list))
        return op.id
    }

    /**
     * Después de guardar la cita [id] (dentro de la transacción): sus extras. Sin lista (un equipo de antes, que no los conoce),
     * la cita se queda con los que tenía.
     */
    fun afterSave(r: Repository, op: Op.SaveAppointment, id: Long, now: Long) {
        val list = op.extras ?: return
        val clean = list.distinctBy { it.id }.take(MAX_PER_APPT).map {
            it.copy(name = it.name.trim().take(60), price = it.price.coerceAtLeast(0), minutes = it.minutes.coerceIn(0, MAX_MINUTES))
        }.filter { it.name.isNotEmpty() }
        if (op.minutes < minutes(clean) + 5) throw RuleException("La duración no alcanza para los extras")
        r.db.spaExtraQueries.setApptExtras(encodeAppt(clean), now, id)
    }

    /** Lo que un principal de antes ([com.vitrinapos.net.NET_LEVEL_SPA_EXTRAS]) perdería: los extras y las citas con extras. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SaveSpaExtra ||
        (op is Op.SaveAppointment && !op.extras.isNullOrEmpty()) ||
        (op is Op.CreateBooking && op.extras.isNotEmpty())

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para guardar los extras de los masajes"
}

/** Guarda (o quita, con [remove]) un extra de los servicios de masajes. Devuelve su id. */
suspend fun Repository.saveSpaExtra(e: SpaExtra, remove: Boolean = false): Long =
    runOp(Op.SaveSpaExtra(e.id, e.name, e.price, e.minutes, e.services, remove, userName)).jsonPrimitive.long

/** Los extras de los servicios de masajes, al día. */
fun Repository.spaExtrasFlow(): Flow<List<SpaExtra>> = SpaExtras.flow(this)
