package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.TimeClock
import com.vitrinapos.net.Crypto
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Modo ponchador (60): una tableta en la pared (o un celular o la computadora con su cámara) donde los empleados marcan la
 * entrada y la salida sin entrar al programa, con su PIN de ponchar (4 números, distinto del de entrar y que sirve también
 * a quien no usa el programa) o con su carnet con QR. La entrada o la salida se decide sola por su última marca.
 *
 * Contra el "ponchar por otro": con "Foto obligatoria al ponchar" (encendida de entrada) cada marca lleva una foto de la
 * cámara de adelante; sin cámara no se anota, salvo que un administrador lo permita con su PIN (queda anotado quién).
 * Las fotos se guardan pequeñas (unos 320 px) con las fotos del negocio, como los documentos de los empleados: solo las
 * ve quien tiene el permiso de Recursos Humanos y nunca llegan al celular personal de otro empleado. Se borran solas a
 * los [PHOTO_DAYS] días ([purgePhotos]: en la nube cada noche, y en el equipo principal o el que trabaja solo al abrir).
 *
 * Las marcas son las mismas del ponchado de siempre (tabla timeClock): la asistencia, las horas extras y la nómina siguen
 * igual. "Anular esta marca" ([Op.VoidPunch]) la quita de las horas y de la nómina, con su motivo, y se puede deshacer.
 */
object Ponchador {
    const val PIN = "PIN"
    const val QR = "QR"
    /** Sin foto, con permiso de un administrador (solo con PIN). */
    const val ADMIN = "ADMIN"

    /** Si marcó hace menos de esto, se le pregunta antes de marcar otra vez. */
    const val RECENT_MS = 5 * 60_000L
    /** PIN equivocados seguidos antes de la pausa, y cuánto dura la pausa. */
    const val MAX_TRIES = 5
    const val PAUSE_MS = 60_000L
    /**
     * En el teclado del ponchador también sirve el PIN de entrar de un administrador o de Recursos Humanos (para salir o
     * ponchar): ese tiene de 4 a 8 números. Con 4 números que no son de nadie se espera esto por si sigue escribiendo.
     */
    const val MAX_ADMIN_PIN = 8
    const val PIN_IDLE_MS = 2_500L
    /** La pantalla del resultado vuelve sola a esperar después de esto. */
    const val RETURN_MS = 4_000L
    /** Las fotos de las marcas se borran solas después de estos días. */
    const val PHOTO_DAYS = 90
    const val PHOTO_PREFIX = "pc"
    /** Permiso de un administrador para ponchar sin foto (cámara dañada): dura esto. */
    const val ALLOW_NO_PHOTO_MS = 60 * 60_000L

    /** Lo que queda en la actividad cuando un administrador cierra Vitrina (Alt+F4, la ✕) con el ponchador abierto. */
    const val CLOSED_ACTION = "Cerró el ponchador"

    /**
     * Si cerrar la ventana (Alt+F4, la ✕) pide el PIN de un administrador: con el ponchador a la vista y "Pedir el PIN para
     * cerrar" encendido. Apagar la computadora o cerrar la sesión de Windows no pasa por aquí: eso la cierra siempre.
     */
    fun closeNeedsPin(kioskShowing: Boolean, s: AppSettings): Boolean = kioskShowing && s.kioskClosePin
    /**
     * Vueltas de la huella del PIN de ponchar. Es la misma huella con sal del PIN de entrar ("p2$vueltas$sal$huella"), con
     * menos vueltas: el ponchador busca de quién es el PIN entre todos los empleados y no puede tardar segundos.
     */
    const val PIN_ITERATIONS = 20_000
    private const val QR_HEAD = "VPC1"
    private const val DAY = 86_400_000L

    // ================= Ponchadores (equipos) =================

    fun stations(json: String): Map<String, String> =
        runCatching { (Json.parseToJsonElement(json) as JsonObject).mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() } }.getOrDefault(emptyMap())

    fun stationsJson(map: Map<String, String>): String = JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()

    fun isStation(s: AppSettings, deviceId: String) = deviceId.isNotBlank() && deviceId in stations(s.ponchadores)

    fun stationName(s: AppSettings, deviceId: String): String? = stations(s.ponchadores)[deviceId]

    // ================= PIN de ponchar =================

    fun validPin(pin: String) = pin.length == 4 && pin.all { it in '0'..'9' }

    fun hashPin(pin: String): String = Crypto.pinHash(pin, PIN_ITERATIONS)

    /** El empleado activo de ese PIN de ponchar (null si no es de nadie). */
    fun findByPin(users: List<AppUser>, pin: String): AppUser? =
        if (!validPin(pin)) null else users.firstOrNull { it.active == 1L && it.punchPin.isNotBlank() && Crypto.verifyPin(it.punchPin, pin) }

    /** Ese PIN ya lo tiene otro empleado (activo o no: al volver a activarlo no se repetiría). */
    fun pinTaken(users: List<AppUser>, pin: String, except: Long?): Boolean =
        users.any { it.id != except && it.punchPin.isNotBlank() && Crypto.verifyPin(it.punchPin, pin) }

    /** Un PIN que no tiene nadie (para "Que lo invente el programa"). */
    fun freePin(users: List<AppUser>, except: Long?): String {
        repeat(40) {
            val p = Crypto.randomDigits(4)
            if (p.toSet().size > 1 && p !in setOf("1234", "4321", "0123") && !pinTaken(users, p, except)) return p
        }
        return Crypto.randomDigits(4)
    }

    // ================= Carnet con QR =================

    /** Lo que lleva el QR del carnet: "VPC1.<empleado>.<versión>.<firma>". Con un carnet nuevo sube la versión. */
    fun qrToken(key: String, userId: Long, version: Long): String = "$QR_HEAD.$userId.$version.${sign(key, userId, version)}"

    private fun sign(key: String, userId: Long, version: Long) = Crypto.hmacHex(key, "carnet:$userId:$version").take(20)

    data class Carnet(val userId: Long, val version: Long, val sig: String)

    fun parseQr(text: String): Carnet? {
        val p = text.trim().split('.')
        if (p.size != 4 || p[0] != QR_HEAD) return null
        return Carnet(p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null, p[3])
    }

    fun looksLikeCarnet(text: String) = text.trim().startsWith("$QR_HEAD.")

    /** El empleado del carnet si la firma es buena y es su carnet de ahora (uno viejo, reimpreso, ya no sirve). */
    fun checkQr(key: String, text: String, users: List<AppUser>): AppUser? {
        if (key.isBlank()) return null
        val c = parseQr(text) ?: return null
        if (!java.security.MessageDigest.isEqual(c.sig.toByteArray(), sign(key, c.userId, c.version).toByteArray())) return null
        return users.firstOrNull { it.id == c.userId && it.active == 1L && it.carnetVersion > 0 && it.carnetVersion == c.version }
    }

    // ================= Qué se marca =================

    /** Entrada (IN, o BACK si había salido a almorzar desde el programa) o salida (OUT), por su última marca. */
    fun nextKind(last: TimeClock?, now: Long): String {
        val k = Attendance.nextKinds(last, now)
        return when {
            Attendance.IN in k -> Attendance.IN
            Attendance.BACK in k -> Attendance.BACK
            else -> Attendance.OUT
        }
    }

    fun isEntry(kind: String) = kind == Attendance.IN || kind == Attendance.BACK

    /** Marcó hace menos de 5 minutos: la hora de esa marca (para preguntarle antes); null si no. */
    fun recentAt(last: TimeClock?, now: Long): Long? = last?.takeIf { now - it.at in 0 until RECENT_MS }?.at

    /** "hace un momento", "hace 1 minuto", "hace 3 minutos". */
    fun agoText(at: Long, now: Long): String {
        val m = ((now - at) / 60_000).toInt()
        return when { m <= 0 -> "hace un momento"; m == 1 -> "hace 1 minuto"; else -> "hace $m minutos" }
    }

    fun firstName(name: String) = name.trim().substringBefore(' ').ifBlank { name.trim() }

    /** Lo que dice la pantalla cuando ya marcó hace poco. */
    data class Recent(val title: String, val line: String, val button: String)

    fun recent(u: AppUser, last: TimeClock, now: Long): Recent {
        val what = if (isEntry(last.kind)) "la entrada" else "la salida"
        val next = nextKind(last, now)
        return Recent("${firstName(u.name)}, ya marcaste $what", "${agoText(last.at, now)} (${Time.time(last.at)})", if (isEntry(next)) "Marcar entrada" else "Marcar salida")
    }

    // ================= El resultado =================

    /** "8 h 36 min", "45 min", "8 h". */
    fun hoursText(min: Int): String = when {
        min < 60 -> "$min min"
        min % 60 == 0 -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60} min"
    }

    /** Minutos tarde de esa entrada según su horario (0 = a tiempo, o no le toca horario hoy). */
    fun lateMin(s: WorkSchedule, at: Long): Int {
        if (!s.isSet || s.start == null || !s.works(Time.local(at).date)) return 0
        val late = Attendance.minuteOf(at) - s.start
        return if (late > s.grace) late else 0
    }

    fun greeting(at: Long) = when (Time.local(at).hour) { in 5..11 -> "Buenos días"; in 12..18 -> "Buenas tardes"; else -> "Buenas noches" }

    /**
     * Lo que dice la pantalla verde (entrada) o azul (salida). [before]: sus marcas del día antes de esta (para saber si
     * es su primera entrada y cuánto trabajó hoy).
     */
    data class Result(
        val entry: Boolean, val kind: String, val at: Long, val title: String, val line: String, val badge: String, val ok: Boolean,
        val late: Int = 0, val worked: Int = 0, val extra: Int = 0,
    )

    fun result(u: AppUser, kind: String, at: Long, before: List<TimeClock>, now: Long = at): Result {
        val s = WorkSchedule.parse(u.schedule)
        val name = firstName(u.name)
        val todays = before.filter { it.voided == 0L }
        if (isEntry(kind)) {
            val first = kind == Attendance.IN && todays.none { it.kind == Attendance.IN && it.day == Attendance.dayOf(at) }
            val late = if (first) lateMin(s, at) else 0
            return Result(
                true, kind, at, "¡${greeting(at)}, $name!",
                (if (kind == Attendance.BACK) "De vuelta" else "Entrada") + " · ${Time.time(at)}",
                if (late > 0) "${hoursText(late)} tarde" else "✓ A tiempo", late == 0, late = late,
            )
        }
        val day = Attendance.dayOf(todays.lastOrNull { isEntry(it.kind) }?.at ?: at)
        val fake = TimeClock(-1, u.id, u.name, kind, at, day, "", "", "", 0, at, "", "", "", "", "", "", null)
        val d = LocalDate.parse(day)
        val days = Attendance.days(todays + fake, s, d, d, maxOf(now, at))
        val worked = days.sumOf { it.worked }
        val extra = days.sumOf { it.extra }
        val tomorrow = Time.local(at).date.plus(DatePeriod(days = 1))
        val bye = if (!s.isSet || s.works(tomorrow)) "¡Hasta mañana, $name!" else "¡Buen descanso, $name!"
        return Result(false, kind, at, bye, "Salida · ${Time.time(at)}",
            "Hoy: ${hoursText(worked)}" + if (extra > 0) " · ${hoursText(extra)} extra" else "", true, worked = worked, extra = extra)
    }

    // ================= Pausa tras 5 PIN equivocados =================

    /**
     * Cuenta los PIN (o carnets) equivocados del ponchador: al quinto seguido se pausa [PAUSE_MS]. Se guarda en el equipo
     * ([get]/[put], "intentos:hasta") para que cerrar la app no la quite.
     */
    class Lockout(private val get: () -> String?, private val put: (String) -> Unit) {
        private fun read(): Pair<Int, Long> = get()?.split(':')?.let { (it.getOrNull(0)?.toIntOrNull() ?: 0) to (it.getOrNull(1)?.toLongOrNull() ?: 0L) } ?: (0 to 0L)

        /** Hasta cuándo está en pausa (0 = no lo está). */
        fun pausedUntil(now: Long): Long = read().second.takeIf { it > now } ?: 0L

        /** Un intento malo. Devuelve hasta cuándo queda en pausa (0 = todavía no) y cuántos intentos le quedan. */
        fun fail(now: Long): Pair<Long, Int> {
            val (n0, until) = read()
            // Después de una pausa se empieza de nuevo.
            val n = (if (until in 1..now) 0 else n0) + 1
            return if (n >= MAX_TRIES) { put("0:${now + PAUSE_MS}"); (now + PAUSE_MS) to 0 } else { put("$n:0"); 0L to (MAX_TRIES - n) }
        }

        fun ok() = put("0:0")
    }

    // ================= Lo que se aplica (en este equipo, el principal o la nube) =================

    private fun Repository.who(by: String) = by.ifBlank { userName }
    private fun Repository.user(id: Long): AppUser = db.appUserQueries.selectById(id).executeAsOneOrNull() ?: throw RuleException("Ese empleado no existe")
    private val PHOTO_NAME = Regex("${PHOTO_PREFIX}_[A-Za-z0-9_.-]{1,70}")

    /** Anota la marca del ponchador. Devuelve su número. */
    fun punchLocal(r: Repository, op: Op.KioskPunch, now: Long): Long = with(r) {
        val s = currentSettings()
        if (!isStation(s, op.device)) throw RuleException("Este equipo no está encendido como ponchador: enciéndelo en Configuración → Ponchador")
        val u = user(op.userId)
        if (u.active == 0L) throw RuleException("${u.name} está inactivo")
        when (op.method) {
            PIN -> if (!s.punchPinOn) throw RuleException("En este negocio no se poncha con PIN")
            QR -> {
                if (!s.punchQrOn) throw RuleException("En este negocio no se poncha con carnet")
                checkQr(s.punchKey, op.qr, listOf(u)) ?: throw RuleException("Ese carnet ya no sirve: pide uno nuevo en Recursos Humanos")
            }
            ADMIN -> {
                // Quien lo permitió tiene que ser alguien que maneja Recursos Humanos (o un administrador).
                val ok = db.appUserQueries.selectAll().executeAsList().any { it.name == op.allowedBy && Hr.canEnter(it) && canAuthorize(it) }
                if (!ok) throw RuleException("Solo un administrador o Recursos Humanos puede permitir ponchar sin foto")
            }
            else -> throw RuleException("No se sabe cómo ponchó")
        }
        if (op.photo.isNotBlank() && !PHOTO_NAME.matches(op.photo)) throw RuleException("La foto no es válida")
        if (s.punchPhoto && op.photo.isBlank() && op.method != ADMIN) throw RuleException("La foto es obligatoria al ponchar: avisa al encargado")
        if (op.at > now + 10 * 60_000L) throw RuleException("La hora del ponchador está adelantada: revísala para poder ponchar")
        val last = db.timeClockQueries.lastOf(u.id).executeAsOneOrNull()
        if (last != null && last.kind == op.kind && op.at - last.at in 0..60_000L) throw RuleException("Ya ponchaste hace un momento")
        if (last != null && op.at < last.at) throw RuleException("La hora del ponchador está atrasada: revísala para poder ponchar")
        if (op.kind !in Attendance.nextKinds(last, op.at)) throw RuleException(
            if (isEntry(op.kind)) "${u.name} ya está trabajando" else "${u.name} no ha ponchado la entrada",
        )
        val day = if (op.kind != Attendance.IN && last != null) last.day else Attendance.dayOf(op.at)
        db.timeClockQueries.insertKiosk(u.id, u.name, op.kind, op.at, day, op.device.take(60), now, op.photo, op.station.trim().take(40),
            op.method, if (op.method == ADMIN) op.allowedBy.take(60) else "")
        lastRowId()
    }

    /** Puede abrir o cerrar el ponchador y permitir ponchar sin foto: un administrador o quien maneja Recursos Humanos. */
    fun canAuthorize(u: AppUser) = u.role == Roles.ADMIN || OpRules.can(u, Permission.HR_STAFF) || OpRules.can(u, Permission.USERS)

    fun apply(r: Repository, op: Op.HrOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SetPunchPin -> {
                val u = user(op.userId)
                if (op.pin.isEmpty()) {
                    db.appUserQueries.setPunchPin("", u.id)
                    HrBook.event(r, u.id, Hr.EV_CHANGE, "Quitó el PIN de ponchar", "", 0, now, op.by)
                    return@with JsonNull
                }
                if (!validPin(op.pin)) throw RuleException("El PIN de ponchar lleva 4 números")
                if (pinTaken(db.appUserQueries.selectAll().executeAsList(), op.pin, u.id)) throw RuleException("Ese PIN no se puede usar: elige otro")
                db.appUserQueries.setPunchPin(hashPin(op.pin), u.id)
                HrBook.event(r, u.id, Hr.EV_CHANGE, if (u.punchPin.isBlank()) "Le pusieron su PIN de ponchar" else "Cambió el PIN de ponchar", "", 0, now, op.by)
                JsonNull
            }
            is Op.PrintCarnet -> {
                val u = user(op.userId)
                val key = ensureKey(r)
                val v = u.carnetVersion + 1
                db.appUserQueries.setCarnetVersion(v, u.id)
                HrBook.event(r, u.id, Hr.EV_CHANGE, if (v == 1L) "Se le imprimió su carnet" else "Carnet nuevo (el anterior ya no sirve)", "", 0, now, op.by)
                JsonPrimitive(qrToken(key, u.id, v))
            }
            is Op.VoidPunch -> {
                val t = db.timeClockQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Esa marca ya no existe")
                if (HrBook.payrollCovers(r, t.userId, t.day)) throw RuleException("La nómina de ese día ya se pagó: esa marca ya no se puede cambiar")
                val what = "${if (isEntry(t.kind)) "entrada" else "salida"} de las ${Time.time(t.at)} (${Time.date(t.at)})"
                if (!op.undo) {
                    if (t.voided == 1L) throw RuleException("Esa marca ya está anulada")
                    val reason = op.reason.trim()
                    if (reason.length < 3) throw RuleException("Escribe por qué se anula esta marca")
                    db.timeClockQueries.voidOne(reason.take(160), who(op.by), now, t.id)
                    HrBook.event(r, t.userId, Hr.EV_CHANGE, "Anularon una marca: $what", reason.take(160), 0, now, op.by, t.day)
                } else {
                    if (t.voided == 0L) throw RuleException("Esa marca ya cuenta")
                    if (t.voidReason.isBlank()) throw RuleException("Esa marca la cambió una corrección de la asistencia: corrígela en la asistencia")
                    db.timeClockQueries.unvoidOne(who(op.by), now, t.id)
                    HrBook.event(r, t.userId, Hr.EV_CHANGE, "Volvió a contar una marca: $what", "", 0, now, op.by, t.day)
                }
                JsonNull
            }
            is Op.SetPonchador -> {
                if (op.deviceId.isBlank()) throw RuleException("No se sabe qué equipo es")
                val s = currentSettings()
                val pinOn = op.pinOn ?: s.punchPinOn
                val qrOn = op.qrOn ?: s.punchQrOn
                if (op.on && !pinOn && !qrOn) throw RuleException("Elige cómo ponchan: con el PIN, con el carnet o con los dos")
                val map = stations(s.ponchadores).toMutableMap()
                if (op.on) map[op.deviceId] = op.name.trim().replace(Regex("\\s+"), " ").take(40).ifBlank { "Ponchador" } else map.remove(op.deviceId)
                db.settingQueries.upsert("ponchadores", stationsJson(map))
                op.pinOn?.let { db.settingQueries.upsert("punchPinOn", it.toString()) }
                op.qrOn?.let { db.settingQueries.upsert("punchQrOn", it.toString()) }
                op.photo?.let { db.settingQueries.upsert("punchPhoto", it.toString()) }
                if (qrOn) ensureKey(r)
                JsonNull
            }
            else -> throw RuleException("Operación desconocida")
        }
    }

    /** La llave de los carnets (se crea la primera vez, en quien aplica la operación). */
    private fun ensureKey(r: Repository): String {
        r.currentSettings().punchKey.takeIf { it.length >= 24 }?.let { return it }
        val k = Crypto.randomToken(40)
        r.db.settingQueries.upsert("punchKey", k)
        return k
    }

    fun describe(r: Repository, op: Op): Pair<String, String>? = with(r) {
        fun name(id: Long) = db.appUserQueries.selectById(id).executeAsOneOrNull()?.name ?: "#$id"
        when (op) {
            is Op.KioskPunch -> (if (op.method == ADMIN) "Ponchó sin foto (lo permitió ${op.allowedBy})" else "Ponchó en el ponchador") + ": " +
                (if (isEntry(op.kind)) "entrada" else "salida") to listOf(name(op.userId), op.station).filter { it.isNotBlank() }.joinToString(" · ")
            is Op.SetPunchPin -> (if (op.pin.isEmpty()) "Quitó el PIN de ponchar" else "Cambió el PIN de ponchar") to name(op.userId)
            is Op.PrintCarnet -> "Imprimió un carnet de ponchar" to name(op.userId)
            is Op.VoidPunch -> db.timeClockQueries.byId(op.id).executeAsOneOrNull()?.let { t ->
                (if (op.undo) "Volvió a contar una marca" else "Anuló una marca") to "${t.userName} · ${if (isEntry(t.kind)) "entrada" else "salida"} ${Time.dateTime(t.at)}" +
                    if (!op.undo && op.reason.isNotBlank()) " · ${op.reason.trim().take(80)}" else ""
            }
            is Op.SetPonchador -> (if (op.on) "Encendió un ponchador" else "Apagó un ponchador") to op.name.trim()
            else -> null
        }
    }

    fun permissionFor(op: Op.HrOp): List<Permission> = listOf(Permission.HR_STAFF, Permission.USERS)

    /** Lo nuevo del ponchador: un equipo principal de antes no lo entiende. */
    fun needsNewPrincipal(op: Op) = op is Op.KioskPunch || op is Op.SetPunchPin || op is Op.PrintCarnet || op is Op.VoidPunch || op is Op.SetPonchador

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar el ponchador"

    // ================= Fotos =================

    /** Nombre del archivo de una foto nueva ("pc_<hora>_<número>.jpg"). */
    fun photoName(now: Long = Time.now()) = "${PHOTO_PREFIX}_${now}_${(1000..9999).random()}.jpg"

    fun isPhoto(name: String) = name.startsWith("${PHOTO_PREFIX}_")

    /**
     * Borra las fotos de las marcas de más de [PHOTO_DAYS] días. Quien guarda los datos (la nube, el equipo principal o el
     * que trabaja solo) las quita también de la marca; los demás equipos solo borran las copias que tengan. Devuelve cuántas
     * marcas perdieron su foto.
     */
    fun purgePhotos(r: Repository, now: Long = Time.now()): Int {
        val cut = now - PHOTO_DAYS * DAY
        var n = 0
        if (r.remote == null) {
            val old = r.db.timeClockQueries.oldPhotos(cut).executeAsList()
            synchronized(r.writeLock) {
                r.db.transaction { old.forEach { r.db.timeClockQueries.clearPhoto(it.id) } }
            }
            old.forEach { java.io.File(r.imagesDir, java.io.File(it.photo).name).delete() }
            n = old.size
        }
        // Las copias sueltas (la hora va en el nombre).
        r.imagesDir.listFiles { f -> isPhoto(f.name) }?.forEach { f ->
            val ms = f.name.split('_').getOrNull(1)?.toLongOrNull()
            if (ms != null && ms < cut) f.delete()
        }
        return n
    }
}

// ================= Lo que usan las pantallas =================

/** Las marcas de un rango para "Revisar fotos" (también las anuladas desde ahí). */
fun Repository.reviewPunchesFlow(from: Long, to: Long) = db.timeClockQueries.reviewBetween(from, to).asFlow().mapToList(io)

/** Guarda la foto de la marca (ya pequeña, en JPEG) y la sube como las demás fotos; sin conexión se sube al volver. */
suspend fun Repository.savePunchPhoto(jpeg: ByteArray): String {
    val name = Ponchador.photoName()
    val f = java.io.File(imagesDir, name)
    withContext(io) { f.writeBytes(jpeg) }
    val r = remote
    if (r != null && r.knownOffline) queuePhoto(name)
    else try { r?.uploadImage(name, f) } catch (e: java.io.IOException) { if (e is com.vitrinapos.net.HttpStatusException) throw e; queuePhoto(name) }
    return name
}

/** Anota la marca del ponchador (sin internet, queda aquí y se envía con su foto al volver). */
suspend fun Repository.kioskPunch(op: Op.KioskPunch): Long =
    (runOp(op.copy(device = deviceId)) as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L

/** PIN de ponchar nuevo (vacío = quitarlo). */
suspend fun Repository.setPunchPin(userId: Long, pin: String) { runOp(Op.SetPunchPin(userId, pin, userName), listOf("punchPin", userId, pin)) }

/** Carnet nuevo: devuelve lo que lleva su QR (el carnet anterior deja de servir). */
suspend fun Repository.printCarnet(userId: Long): String = (runOp(Op.PrintCarnet(userId, userName)) as JsonPrimitive).content

suspend fun Repository.voidPunch(id: Long, reason: String) { runOp(Op.VoidPunch(id, reason, false, userName)) }
suspend fun Repository.undoVoidPunch(id: Long) { runOp(Op.VoidPunch(id, "", true, userName)) }

/** La pausa del ponchador tras 5 PIN (o carnets) equivocados, guardada en este equipo. */
fun Repository.kioskLockout() = Ponchador.Lockout({ metaGet("kiosk.fail") }, { metaPut("kiosk.fail", it) })

/** La pausa del PIN del administrador en el ponchador (para salir o permitir ponchar sin foto). */
fun Repository.kioskAdminLockout() = Ponchador.Lockout({ metaGet("kiosk.adminFail") }, { metaPut("kiosk.adminFail", it) })

/** Quienes pueden encender, apagar y salir del ponchador: los que entran con PIN y son administradores o de Recursos Humanos. */
fun Repository.kioskAuthorizers(): List<AppUser> = db.appUserQueries.selectAll().executeAsList().filter { Hr.canEnter(it) && it.pinHash.isNotBlank() && Ponchador.canAuthorize(it) }

/** El administrador (o de Recursos Humanos) de ese PIN, o null. */
fun Repository.kioskAuthorizer(pin: String): AppUser? = kioskAuthorizers().firstOrNull { checkPin(it, pin) }

/**
 * Anota en la actividad que [by] cerró Vitrina con el ponchador abierto ([Ponchador.CLOSED_ACTION]: quién, qué ponchador
 * y la hora). A su nombre con su [pin] (la nube lo revisa); sin internet queda en la cola y se envía al volver. Nunca
 * tarda más de unos segundos: la app se cierra igual.
 */
suspend fun Repository.logKioskClose(by: AppUser, pin: String) {
    val station = Ponchador.stationName(currentSettings(), deviceId) ?: "Ponchador"
    val op = Op.LogEvent(Ponchador.CLOSED_ACTION, "${by.name} · $station")
    // Sin nube ni equipo principal (trabaja solo): se anota aquí, a su nombre (en el ponchador no hay nadie adentro).
    if (remote == null) { runCatching { withContext(io) { applyLocal(op, by.name) } }; return }
    val sent = runCatching { kotlinx.coroutines.withTimeout(6_000) { runOpAs(op, by.id, pin) } }
    if (sent.isFailure && sent.exceptionOrNull() !is kotlinx.coroutines.TimeoutCancellationException) logEvent(op.action, op.detail)
}

/**
 * Enciende o apaga este equipo como ponchador (con su nombre y cómo se poncha), a nombre de [by] con su [pin]
 * (la nube o el principal lo revisan).
 */
suspend fun Repository.setPonchador(on: Boolean, name: String, pinOn: Boolean, qrOn: Boolean, photo: Boolean, by: AppUser, pin: String) {
    runOpAs(Op.SetPonchador(deviceId, name, on, pinOn, qrOn, photo, by.name), by.id, pin)
}
