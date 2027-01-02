package com.vitrinapos.server

import com.vitrinapos.data.SeasonInfo
import com.vitrinapos.data.Seasons
import com.vitrinapos.data.SeasonsResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.sql.Connection
import java.sql.ResultSet
import java.util.Base64

// ================= Temporadas =================
// El dueño de Vitrina POS programa en el panel un diseño para fechas especiales (Navidad, Semana Santa, Día de las
// Madres…): la plantilla, desde y hasta qué día, un mensaje corto y dónde se ve (la caja de Vitrina POS y Vitrina
// Pedidos). Se pone sola el día de inicio y se quita sola al terminar el día de fin (hora de RD), aunque se le olvide.
// La app y Vitrina Pedidos lo piden a GET /v1/temporadas (público, sin datos de nadie, se puede guardar 10 minutos).

/** Una temporada como la ve el panel. [state]: "ahora", "programada" o "terminada". */
@Serializable
data class SeasonAdmin(
    val id: Long, val template: String, val name: String, val icon: String,
    val color1: String = "", val color2: String = "", val emoji: String = "", val hasImage: Boolean = false, val customName: String = "",
    val message: String = "", val startsOn: String, val endsOn: String, val pos: Boolean, val pedidos: Boolean,
    val state: String, val daysLeft: Int = 0, val info: SeasonInfo,
)

/** Una fecha del calendario de RD que todavía no se programó. */
@Serializable
data class SeasonSuggestion(val template: String, val name: String, val icon: String, val startsOn: String, val endsOn: String, val message: String, val info: SeasonInfo)

/** Una plantilla con sus colores (el panel dibuja la vista previa con ellos). [suggested]: "1 dic → 6 ene". */
@Serializable
data class SeasonTemplateView(val key: String, val name: String, val icon: String, val suggested: String, val info: SeasonInfo)

@Serializable
data class SeasonsAdmin(
    val today: String, val now: Long, val active: SeasonAdmin? = null, val scheduled: List<SeasonAdmin> = emptyList(),
    val suggestions: List<SeasonSuggestion> = emptyList(), val templates: List<SeasonTemplateView> = emptyList(),
    /** Negocios activos (no suspendidos): donde se ve la temporada en la caja. */
    val businesses: Int = 0,
)

/**
 * Lo que manda el panel al guardar. [image]: la imagen PNG en base64 (o como "data:image/png;base64,…"); null = deja
 * la que tenía. [removeImage]: quita la que tenía.
 */
@Serializable
data class SeasonSave(
    val template: String = "", val startsOn: String = "", val endsOn: String = "", val message: String = "",
    val pos: Boolean = true, val pedidos: Boolean = true,
    val color1: String = "", val color2: String = "", val emoji: String = "", val name: String = "",
    val image: String? = null, val removeImage: Boolean = false,
)

/** Una fila de la tabla. */
data class SeasonRow(
    val id: Long, val template: String, val color1: String, val color2: String, val emoji: String, val hasImage: Boolean, val imageKey: String,
    val name: String, val message: String, val startsOn: LocalDate, val endsOn: LocalDate, val pos: Boolean, val pedidos: Boolean,
) {
    fun info(): SeasonInfo = Seasons.resolve(
        id, template, startsOn, endsOn, message, pos, pedidos, color1, color2, emoji,
        image = if (hasImage) "/v1/temporadas/$id/imagen?h=$imageKey" else "", imageKey = if (hasImage) imageKey else "", name = name,
    )
}

class Temporadas(private val s: VitrinaServer) {
    private val json = Json { encodeDefaults = true; explicitNulls = false }

    /** La respuesta pública, guardada un momento (la piden todos los equipos al abrir y cada pocas horas). */
    @Volatile private var publicCache: Triple<Long, String, String>? = null

    private val COLS = "id, plantilla, color1, color2, adorno, imagen IS NOT NULL, imagen_huella, nombre, mensaje, desde, hasta, en_pos, en_pedidos"

    private fun row(r: ResultSet) = SeasonRow(
        r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getBoolean(6), r.getString(7),
        r.getString(8), r.getString(9), LocalDate.parse(r.getDate(10).toLocalDate().toString()), LocalDate.parse(r.getDate(11).toLocalDate().toString()),
        r.getBoolean(12), r.getBoolean(13),
    )

    private fun <T> read(block: (Connection) -> T): T = s.control.txOwn(block)

    /** Las que no se quitaron y todavía no terminan (hoy en RD o después). */
    fun current(today: LocalDate = Seasons.today()): List<SeasonRow> = read { c ->
        c.q("SELECT $COLS FROM temporada WHERE NOT quitada AND hasta >= ? ORDER BY desde, id", java.sql.Date.valueOf(today.toString()), map = ::row)
    }

    private fun byId(c: Connection, id: Long): SeasonRow? = c.q("SELECT $COLS FROM temporada WHERE id = ? AND NOT quitada", id, map = ::row).firstOrNull()

    // ---------- Lo público (la app y Vitrina Pedidos) ----------

    /** Las puestas ahora y las que empiezan en los próximos [days] días. */
    fun publicList(now: Long = System.currentTimeMillis(), days: Int = 60): SeasonsResponse {
        val today = Seasons.today(now)
        val horizon = Seasons.startMillis(today) + days * 86_400_000L
        val list = current(today).map { it.info() }.filter { it.end > now && it.start <= horizon }
        return SeasonsResponse(now, list)
    }

    /** El JSON y su huella (ETag), guardados 30 segundos. */
    fun publicJson(now: Long = System.currentTimeMillis()): Pair<String, String> {
        publicCache?.let { (at, body, tag) -> if (now - at in 0 until 30_000) return body to tag }
        // La hora de la respuesta no entra en la huella: lo que cuenta son las temporadas.
        val r = publicList(now)
        val tag = "\"" + sha(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(SeasonInfo.serializer()), r.seasons)).take(20) + "\""
        val body = json.encodeToString(SeasonsResponse.serializer(), r)
        publicCache = Triple(now, body, tag)
        return body to tag
    }

    fun image(id: Long): ByteArray? = read { c ->
        c.q("SELECT imagen FROM temporada WHERE id = ? AND imagen IS NOT NULL", id) { it.getBytes(1) }.firstOrNull()
    }

    // ---------- El panel ----------

    fun admin(now: Long = System.currentTimeMillis()): SeasonsAdmin {
        val today = Seasons.today(now)
        val rows = current(today)
        fun view(r: SeasonRow): SeasonAdmin {
            val i = r.info()
            val state = if (Seasons.isActive(i, now)) "ahora" else if (i.start > now) "programada" else "terminada"
            return SeasonAdmin(
                r.id, r.template, i.name, i.icon, r.color1, r.color2, r.emoji, r.hasImage, r.name, r.message,
                r.startsOn.toString(), r.endsOn.toString(), r.pos, r.pedidos, state, Seasons.daysLeft(i, now), i,
            )
        }
        val views = rows.map(::view)
        val active = views.firstOrNull { it.state == "ahora" }
        val scheduled = views.filter { it.state == "programada" }
        // Sugerencias: las fechas de RD que vienen y que no chocan con lo programado (no se podrían guardar).
        val suggestions = Seasons.upcoming(today).filter { (_, range) -> rows.none { overlaps(it.startsOn, it.endsOn, range.first, range.second) } }
            .map { (t, range) ->
                SeasonSuggestion(t.key, t.name, t.icon, range.first.toString(), range.second.toString(), t.message, Seasons.resolve(0, t.key, range.first, range.second))
            }
        val templates = Seasons.TEMPLATES.map { t ->
            val r = Seasons.nextOccurrence(t.key, today)!!
            SeasonTemplateView(t.key, t.name, t.icon, shortRange(r.first, r.second, t.key == "santa"), Seasons.resolve(0, t.key, r.first, r.second))
        }
        val businesses = runCatching { s.control.allBusinesses().count { !it.suspended } }.getOrDefault(0)
        return SeasonsAdmin(today.toString(), now, active, scheduled, suggestions, templates, businesses)
    }

    /** Crea ([id] null) o cambia una temporada. Devuelve la fila guardada. */
    fun save(id: Long?, req: SeasonSave, today: LocalDate = Seasons.today()): SeasonRow {
        val key = req.template.trim()
        require(Seasons.validKey(key)) { "Elige una plantilla" }
        val from = runCatching { LocalDate.parse(req.startsOn.trim()) }.getOrNull() ?: throw IllegalArgumentException("Elige desde qué día")
        val to = runCatching { LocalDate.parse(req.endsOn.trim()) }.getOrNull() ?: throw IllegalArgumentException("Elige hasta qué día")
        require(to >= from) { "El día de fin tiene que ser el mismo día de inicio o después" }
        require(to >= today) { "Esas fechas ya pasaron: elige un día de fin de hoy en adelante" }
        require(to.toEpochDays() - from.toEpochDays() <= 120) { "Una temporada dura como mucho 4 meses: así no se queda puesta si se te olvida" }
        val message = req.message.trim()
        require(message.length <= Seasons.MESSAGE_MAX) { "El mensaje es muy largo: ${Seasons.MESSAGE_MAX} letras como mucho" }
        require(req.pos || req.pedidos) { "Elige dónde se ve: la caja de Vitrina POS, Vitrina Pedidos o las dos" }
        val custom = key == Seasons.CUSTOM
        val color1 = req.color1.trim().uppercase(); val color2 = req.color2.trim().uppercase()
        val emoji = req.emoji.trim(); val name = req.name.trim()
        val png = req.image?.takeIf { it.isNotBlank() }?.let(::decodePng)
        if (custom) {
            require(Seasons.validColor(color1)) { "Elige el color principal" }
            require(color2.isEmpty() || Seasons.validColor(color2)) { "El segundo color no es válido" }
            require(emoji.length <= 16) { "El adorno es muy largo: pon un solo emoji" }
            require(name.length <= 40) { "El nombre es muy largo: 40 letras como mucho" }
        }
        return s.control.tx { c ->
            // Una a la vez: dos personas guardando a la vez no pueden dejar dos temporadas en las mismas fechas.
            c.createStatement().use { it.execute("LOCK TABLE temporada IN SHARE ROW EXCLUSIVE MODE") }
            val old = id?.let { byId(c, it) ?: throw ApiError(HttpStatusCode.NotFound, "Esa temporada ya no existe") }
            if (old != null && old.endsOn < today) throw IllegalArgumentException("Esa temporada ya terminó")
            val keepImage = custom && !req.removeImage && png == null && old?.hasImage == true && old.template == Seasons.CUSTOM
            if (custom) require(emoji.isNotEmpty() || png != null || keepImage) { "Elige un adorno: un emoji o una imagen PNG" }
            val clash = c.q("SELECT $COLS FROM temporada WHERE NOT quitada AND id <> ? AND desde <= ? AND hasta >= ? ORDER BY desde LIMIT 1",
                id ?: -1L, java.sql.Date.valueOf(to.toString()), java.sql.Date.valueOf(from.toString()), map = ::row).firstOrNull()
            if (clash != null) throw ApiError(HttpStatusCode.Conflict,
                "Ya hay una temporada en esas fechas: ${clash.info().name} (${shortRange(clash.startsOn, clash.endsOn, true)}). Cambia las fechas o quita esa primero.")
            val imageBytes: ByteArray? = if (!custom) null else png ?: if (keepImage) c.q("SELECT imagen FROM temporada WHERE id = ?", id!!) { it.getBytes(1) }.firstOrNull() else null
            val imageKey = imageBytes?.let { sha(it).take(12) }.orEmpty()
            val args = arrayOf<Any?>(
                key, if (custom) color1 else "", if (custom) color2 else "", if (custom) emoji else "", imageBytes, imageKey,
                if (custom) name else "", message, java.sql.Date.valueOf(from.toString()), java.sql.Date.valueOf(to.toString()), req.pos, req.pedidos,
            )
            val newId = if (id == null) {
                c.q("INSERT INTO temporada (plantilla, color1, color2, adorno, imagen, imagen_huella, nombre, mensaje, desde, hasta, en_pos, en_pedidos) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                    *args) { it.getLong(1) }.first()
            } else {
                c.u("UPDATE temporada SET plantilla = ?, color1 = ?, color2 = ?, adorno = ?, imagen = ?, imagen_huella = ?, nombre = ?, mensaje = ?, desde = ?, hasta = ?, en_pos = ?, en_pedidos = ?, actualizado = now() WHERE id = ?",
                    *args, id)
                id
            }
            byId(c, newId)!!
        }.also { r ->
            publicCache = null
            s.control.adminLog(if (id == null) "Programó una temporada" else "Cambió una temporada",
                "${r.info().name} · ${shortRange(r.startsOn, r.endsOn, true)}" + where(r))
        }
    }

    /** "Quitar ya" (la puesta ahora) o borrar una programada: no sale más en ninguna parte. */
    fun remove(id: Long) {
        val r = read { c -> byId(c, id) } ?: throw ApiError(HttpStatusCode.NotFound, "Esa temporada ya no existe")
        s.control.tx { c -> c.u("UPDATE temporada SET quitada = TRUE, actualizado = now() WHERE id = ?", id) }
        publicCache = null
        s.control.adminLog("Quitó una temporada", "${r.info().name} · ${shortRange(r.startsOn, r.endsOn, true)}")
    }

    private fun where(r: SeasonRow) = when {
        r.pos && r.pedidos -> " · caja y Vitrina Pedidos"
        r.pos -> " · solo en la caja"
        else -> " · solo en Vitrina Pedidos"
    }

    companion object {
        private val MON = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic")

        fun overlaps(a1: LocalDate, a2: LocalDate, b1: LocalDate, b2: LocalDate) = a1 <= b2 && a2 >= b1

        /** "1 dic → 6 ene", "21 → 28 mar" (con el año si [year]). */
        fun shortRange(a: LocalDate, b: LocalDate, year: Boolean = false): String {
            val y = if (year) " ${b.year}" else ""
            return if (a.year == b.year && a.monthNumber == b.monthNumber) "${a.dayOfMonth} → ${b.dayOfMonth} ${MON[b.monthNumber - 1]}$y"
            else "${a.dayOfMonth} ${MON[a.monthNumber - 1]} → ${b.dayOfMonth} ${MON[b.monthNumber - 1]}$y"
        }

        fun sha(text: String): String = sha(text.toByteArray())
        fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        /** La imagen del adorno: base64 (con o sin "data:image/png;base64,"), PNG y de 300 KB como mucho. */
        fun decodePng(text: String): ByteArray {
            val raw = text.substringAfter("base64,", text).trim()
            val bytes = runCatching { Base64.getMimeDecoder().decode(raw) }.getOrNull() ?: throw IllegalArgumentException("No se pudo leer la imagen")
            require(bytes.size >= PNG.size && bytes.copyOfRange(0, PNG.size).contentEquals(PNG)) { "La imagen tiene que ser PNG" }
            require(bytes.size <= Seasons.IMAGE_MAX) { "La imagen pesa más de 300 KB: usa una más pequeña" }
            return bytes
        }
    }
}

// ---------- Rutas ----------

/** GET /v1/temporadas (público) y la imagen del adorno propio. */
fun Route.temporadasApi(s: VitrinaServer) {
    val t = s.temporadas
    get("/temporadas") {
        val (body, tag) = t.publicJson()
        call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=600")
        call.response.headers.append(HttpHeaders.ETag, tag)
        if (call.request.header(HttpHeaders.IfNoneMatch)?.split(',')?.any { it.trim() == tag } == true) return@get call.respond(HttpStatusCode.NotModified)
        call.respondBytes(body.toByteArray(), ContentType.Application.Json)
    }
    get("/temporadas/{id}/imagen") {
        val id = call.parameters["id"]!!.toLong()
        val bytes = t.image(id) ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
        call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=86400")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondBytes(bytes, ContentType.Image.PNG)
    }
}

/** Lo del panel (con la clave del panel: [auth]). */
fun Route.temporadasAdmin(s: VitrinaServer, auth: (ApplicationCall) -> Unit) {
    val t = s.temporadas
    get("/temporadas") { auth(call); call.respond(t.admin()) }
    post("/temporadas") { auth(call); t.save(null, call.receive()); call.respond(t.admin()) }
    post("/temporadas/{id}") { auth(call); t.save(call.parameters["id"]!!.toLong(), call.receive()); call.respond(t.admin()) }
    post("/temporadas/{id}/quitar") { auth(call); t.remove(call.parameters["id"]!!.toLong()); call.respond(t.admin()) }
}
