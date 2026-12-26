package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.db.AppUser
import com.vitrinapos.net.Crypto
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Lo que un encargado autoriza cuando el cajero no tiene el permiso (cada lugar que hoy pide "el PIN del encargado"). [perm]
 * es el permiso que debe tener quien autoriza (null = un administrador, como el PIN de siempre). [pinByDefault]: de entrada
 * pide carnet y PIN (las acciones con dinero).
 */
enum class AuthAction(val title: String, val perm: Permission?, val pinByDefault: Boolean) {
    VOID_SALE("Anular una venta", null, true),
    RETURN("Devolver dinero", null, true),
    CASH_DIFF("Cerrar la caja con diferencia", null, true),
    PRICE("Cambiar el precio al vender", null, false),
    BELOW_COST("Vender por debajo del costo", null, false),
    DISCOUNT("Dar descuento", null, false),
    STOCK_LOSS("Registrar una merma grande", null, false),
    WHOLESALE("Vender al por mayor", Permission.WHOLESALE, false),
    /** Fiados de equipos (90): fiar a un cliente marcado "No fiar" o fuera de la regla de su tipo de equipo. */
    FIADO_RULES("Fiar fuera de las reglas", null, false),
    /** Fiados de equipos (90): perdonar lo que queda al recuperar un equipo. */
    FIADO_FORGIVE("Perdonar lo que falta de un fiado", null, false);

    companion object {
        fun of(key: String): AuthAction? = entries.firstOrNull { it.name == key }
    }
}

/**
 * Carnet de permisos (87): el encargado autoriza pasando su carnet por el lector de códigos (o por la cámara del celular), o
 * mostrando "Mi carnet" en su celular, en vez de escribir el PIN (el PIN sigue sirviendo igual). Solo sirve dentro de la
 * ventana que pide permiso: nunca entra al programa ni se escribe en el buscador.
 *
 * El carnet no lleva PIN ni clave. Lleva solo números (24, para que lo lea cualquier lector, también los que solo leen
 * códigos de barras): "81", los 4 números del negocio, el empleado (6), el número de su carnet (3) y una firma (9) hecha con
 * la llave del negocio ([AppSettings.staffCardKey], que se sincroniza con los equipos del negocio, no se muestra y no llega
 * al celular personal de un empleado). Imprimir otro o "Anular (se perdió)" sube el número: el viejo deja de servir en todos
 * los equipos. Mi carnet empieza con "82" y en vez de la firma lleva un código que cambia cada 30 segundos (hecho con la
 * semilla del empleado, [AppUser.staffCardSeed]); se acepta 30 s antes o después (por si la hora del celular no es exacta) y
 * el mismo código no sirve dos veces en el mismo equipo. Todo se revisa en el equipo: funciona sin internet.
 *
 * Un carnet da solo los permisos que tiene su dueño ahora: desactivado, sin "Puede autorizar con carnet" o sin ese permiso,
 * el carnet ya no sirve. Las acciones delicadas ([pinActions]) piden además el PIN del dueño del carnet.
 */
object StaffCards {
    const val PIN = "PIN"
    const val CARD = "CARNET"
    const val PHONE = "MI_CARNET"

    /** Cada cuánto cambia el código de Mi carnet. */
    const val STEP_MS = 30_000L
    /** Cuántos números lleva el carnet (y Mi carnet). */
    const val LENGTH = 24
    /** El empleado va en 6 números. */
    const val MAX_USER = 999_999L
    private const val CARD_HEAD = "81"
    private const val PHONE_HEAD = "82"

    // ---------------- Quién autoriza y qué ----------------

    /** "Puede autorizar con carnet": lo que trae su rol (el administrador sí) o lo que le pusieron en su ficha. */
    fun allowed(u: AppUser): Boolean = Hr.canEnter(u) && when (u.staffCard) {
        1L -> true
        2L -> false
        else -> u.role == Roles.ADMIN
    }

    /** Si [u] tiene ahora lo que pide [action] (un administrador, o el permiso). */
    fun canGrant(u: AppUser, action: AuthAction): Boolean = Hr.canEnter(u) && (action.perm?.let { OpRules.can(u, it) } ?: (u.role == Roles.ADMIN))

    /** Las acciones que piden carnet y PIN (vacío = las de siempre; "-" = ninguna). */
    fun pinActions(s: AppSettings): Set<AuthAction> = when (val v = s.staffCardPinActions.trim()) {
        "" -> AuthAction.entries.filter { it.pinByDefault }.toSet()
        "-" -> emptySet()
        else -> v.split(',').mapNotNull { AuthAction.of(it.trim()) }.toSet()
    }

    fun pinActionsValue(set: Collection<AuthAction>): String = if (set.isEmpty()) "-" else AuthAction.entries.filter { it in set }.joinToString(",") { it.name }

    fun needsPin(s: AppSettings, action: AuthAction) = action in pinActions(s)

    /** Este equipo puede revisar carnets (tiene la llave o, al menos, los números del negocio para Mi carnet). */
    fun canCheckHere(s: AppSettings) = s.staffCardOn && s.staffCardTag.length == 4

    /** Los que tienen carnet activo (para "Carnets activos"): pueden autorizar y tienen uno impreso. */
    fun active(users: List<AppUser>) = users.filter { allowed(it) && it.staffCardPrintedAt > 0 }

    /** Los que pueden autorizar con carnet (para "Imprimir todos"). */
    fun holders(users: List<AppUser>) = users.filter { allowed(it) }

    // ---------------- Lo que lleva el carnet ----------------

    private fun pad(v: Long, n: Int) = v.toString().padStart(n, '0').takeLast(n)

    /** Los primeros 8 bytes de la firma como 9 números. */
    private fun nine(hex: String): String = pad(hex.take(15).toLong(16) % 1_000_000_000L, 9)

    private fun cardSig(key: String, tag: String, userId: Long, no: Long) = nine(Crypto.hmacHex(key, "carnet-permisos:$tag:$userId:${no % 1000}"))

    /** Lo que lleva el carnet impreso (QR y código de barras). */
    fun cardToken(key: String, tag: String, userId: Long, no: Long): String {
        require(userId in 1..MAX_USER) { "Empleado fuera de rango" }
        return CARD_HEAD + pad(tag.toLongOrNull() ?: 0, 4) + pad(userId, 6) + pad(no % 1000, 3) + cardSig(key, tag, userId, no)
    }

    fun step(now: Long) = Math.floorDiv(now, STEP_MS)

    /** Cuántos segundos le quedan al código de Mi carnet. */
    fun secondsLeft(now: Long) = ((STEP_MS - Math.floorMod(now, STEP_MS)) + 999) / 1000

    private fun phoneCode(seed: String, userId: Long, no: Long, step: Long) = nine(Crypto.hmacHex(seed, "mi-carnet:$userId:${no % 1000}:$step"))

    /** Lo que muestra Mi carnet ahora (cambia cada 30 segundos). */
    fun phoneToken(seed: String, tag: String, userId: Long, no: Long, now: Long): String =
        PHONE_HEAD + pad(tag.toLongOrNull() ?: 0, 4) + pad(userId, 6) + pad(no % 1000, 3) + phoneCode(seed, userId, no, step(now))

    /** 24 números que empiezan con 81 o 82: un carnet (lo demás que pase el lector no es de aquí). */
    fun looksLike(text: String): Boolean {
        val t = text.trim()
        return t.length == LENGTH && t.all { it in '0'..'9' } && (t.startsWith(CARD_HEAD) || t.startsWith(PHONE_HEAD))
    }

    data class Read(val phone: Boolean, val tag: String, val userId: Long, val no: Long, val code: String)

    fun parse(text: String): Read? {
        val t = text.trim()
        if (!looksLike(t)) return null
        return Read(t.startsWith(PHONE_HEAD), t.substring(2, 6), t.substring(6, 12).toLong(), t.substring(12, 15).toLong(), t.substring(15))
    }

    // ---------------- Revisar un carnet ----------------

    sealed interface Check {
        /** El carnet sirve: lo autorizó [user] ([method] = [CARD] o [PHONE]) con su carnet número [cardNo]. */
        data class Ok(val user: AppUser, val method: String, val cardNo: Long) : Check
        /** No sirve, con el porqué. [suspicious]: firma o código equivocados (cuenta para la pausa por intentos). */
        data class Bad(val message: String, val suspicious: Boolean = false) : Check
    }

    /** Los códigos de Mi carnet que ya se usaron en este equipo (no sirven dos veces). */
    class UsedCodes {
        private val seen = HashMap<String, Long>()
        @Synchronized fun used(code: String, now: Long): Boolean { seen.entries.removeAll { it.value < now }; return code in seen }
        @Synchronized fun mark(code: String, until: Long) { seen[code] = until }
        @Synchronized fun clear() = seen.clear()
    }

    /** Los de este equipo. */
    val usedHere = UsedCodes()

    private fun first(u: AppUser) = Ponchador.firstName(u.name)

    /**
     * Revisa lo que pasó el lector (o la cámara) para autorizar [action]. No anota nada: si sirve, la ventana pide el PIN
     * (si hace falta) y anota la autorización.
     */
    fun check(text: String, s: AppSettings, users: List<AppUser>, action: AuthAction, now: Long, used: UsedCodes = usedHere): Check {
        if (!s.staffCardOn) return Check.Bad("Los carnets están apagados en Configuración: escribe el PIN")
        val r = parse(text) ?: return Check.Bad("Eso no es un carnet de permisos")
        if (s.staffCardTag.length != 4) return Check.Bad("Este equipo todavía no tiene los carnets: escribe el PIN")
        if (r.tag != s.staffCardTag) return Check.Bad("Este carnet es de otro negocio")
        val u = users.firstOrNull { it.id == r.userId } ?: return Check.Bad("Este carnet no es de nadie de este negocio", suspicious = true)
        val method: String
        if (!r.phone) {
            if (s.staffCardKey.isBlank()) return Check.Bad("Este equipo no puede revisar carnets impresos: usa Mi carnet o el PIN")
            if (!java.security.MessageDigest.isEqual(r.code.toByteArray(), cardSig(s.staffCardKey, r.tag, u.id, r.no).toByteArray()))
                return Check.Bad("Este carnet no sirve: imprime uno nuevo en la ficha de ${first(u)}", suspicious = true)
            if (u.staffCardPrintedAt <= 0 || r.no != u.staffCardNo % 1000) return Check.Bad("Este carnet de ${first(u)} fue anulado: usa el nuevo o el PIN")
            method = CARD
        } else {
            if (u.staffCardSeed.isBlank()) return Check.Bad("Mi carnet de ${first(u)} todavía no llega a este equipo: escribe el PIN")
            if (r.no != u.staffCardNo % 1000) return Check.Bad("Ese Mi carnet es viejo: que ${first(u)} lo abra otra vez")
            val st = step(now)
            val hit = (-1L..1L).firstOrNull { d -> java.security.MessageDigest.isEqual(r.code.toByteArray(), phoneCode(u.staffCardSeed, u.id, r.no, st + d).toByteArray()) }
                ?: return Check.Bad("Ese código venció: que ${first(u)} muestre Mi carnet otra vez", suspicious = true)
            if (used.used("${u.id}:${r.code}", now)) return Check.Bad("Ese código ya se usó: espera que cambie (30 segundos)")
            method = PHONE
            if (canGrant(u, action) && allowed(u)) used.mark("${u.id}:${r.code}", (st + hit + 2) * STEP_MS)
        }
        if (!Hr.canEnter(u)) return Check.Bad("Ese carnet es de un usuario desactivado")
        if (!allowed(u)) return Check.Bad("${first(u)} ya no puede autorizar con carnet")
        if (!canGrant(u, action)) return Check.Bad("${first(u)} no tiene el permiso para esto (${action.perm?.title ?: "lo autoriza un administrador"})")
        return Check.Ok(u, method, u.staffCardNo)
    }

    // ---------------- Textos ----------------

    fun methodLabel(method: String) = when (method) { CARD -> "Carnet"; PHONE -> "Mi carnet"; else -> "PIN" }

    /** "Carnet #3 · activo", "Carnet #3 · anulado" o "Sin carnet impreso". */
    fun title(u: AppUser): String = when {
        u.staffCardPrintedAt > 0 -> "Carnet #${u.staffCardNo} · activo"
        u.staffCardNo > 0 -> "Carnet #${u.staffCardNo} · anulado"
        else -> "Sin carnet impreso"
    }

    /** "Impreso el 23 dic 2026 · usado hoy 3:15 p. m." (o lo que falta). */
    fun detail(u: AppUser, lastUse: Long?, now: Long): String {
        val printed = if (u.staffCardPrintedAt > 0) "Impreso el ${dayText(u.staffCardPrintedAt)}" else if (u.staffCardNo > 0) "Se anuló; imprime uno nuevo" else "Toca \"Imprimir carnet\" para hacerle uno"
        val used = lastUse?.let { at ->
            val days = (Time.startOfDay(now) - Time.startOfDay(at)) / 86_400_000L
            "usado " + when (days) { 0L -> "hoy ${Time.time(at)}"; 1L -> "ayer ${Time.time(at)}"; else -> "el ${dayText(at)}" }
        }
        return listOfNotNull(printed, used).joinToString(" · ")
    }

    private val months = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    /** "23 dic 2026". */
    fun dayText(at: Long): String = Time.local(at).date.let { "${it.dayOfMonth} ${months[it.monthNumber - 1]} ${it.year}" }

    // ---------------- Operaciones ----------------

    fun permissionFor(op: Op.StaffCardOp): List<Permission>? = when (op) {
        is Op.SetStaffCards, is Op.RotateStaffCardKey -> listOf(Permission.SETTINGS)
        is Op.SetStaffCard, is Op.NewStaffCards, is Op.VoidStaffCard -> listOf(Permission.USERS)
        // Mi carnet: cada quien el suyo (ver deny); anotar una autorización, cualquiera que haya entrado.
        is Op.EnsureStaffCardSeed, is Op.LogAuthorization -> null
    }

    fun deny(op: Op.StaffCardOp, user: AppUser, can: (Permission) -> Boolean): String? = when {
        op is Op.EnsureStaffCardSeed && op.userId != user.id && !can(Permission.USERS) -> "Cada quien abre su propio Mi carnet"
        else -> null
    }

    fun stamp(op: Op.StaffCardOp, name: String, deviceId: String): Op = when (op) {
        is Op.SetStaffCards -> op.copy(by = name)
        is Op.SetStaffCard -> op.copy(by = name)
        is Op.NewStaffCards -> op.copy(by = name)
        is Op.VoidStaffCard -> op.copy(by = name)
        is Op.EnsureStaffCardSeed -> op.copy(by = name)
        is Op.RotateStaffCardKey -> op.copy(by = name)
        // Quien pidió permiso es quien entró en ese equipo (no lo que diga el equipo).
        is Op.LogAuthorization -> op.copy(cashier = name, deviceId = deviceId)
    }

    /** Lo que un equipo principal de la red del local con una versión de antes no entiende. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.StaffCardOp

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para usar los carnets de permisos"

    /** La llave y los números del negocio (se crean la primera vez, en quien aplica la operación). */
    private fun ensureKey(r: Repository): Pair<String, String> {
        val s = r.currentSettings()
        val tag = s.staffCardTag.takeIf { it.length == 4 && it.all(Char::isDigit) } ?: Crypto.randomDigits(4).also { r.db.settingQueries.upsert("staffCardTag", it) }
        val key = s.staffCardKey.takeIf { it.length >= 24 } ?: Crypto.randomToken(40).also { r.db.settingQueries.upsert("staffCardKey", it) }
        return key to tag
    }

    private fun newSeed() = Crypto.hex(Crypto.randomBytes(20))

    private fun user(r: Repository, id: Long): AppUser = r.db.appUserQueries.selectById(id).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")

    internal fun apply(r: Repository, op: Op.StaffCardOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SetStaffCards -> {
                val keys = op.pinActions.mapNotNull { AuthAction.of(it) }
                db.settingQueries.upsert("staffCardOn", op.on.toString())
                db.settingQueries.upsert("staffCardPinActions", pinActionsValue(keys))
                if (op.on) ensureKey(r)
                JsonNull
            }
            is Op.SetStaffCard -> {
                if (op.allow !in 0..2) throw RuleException("Opción desconocida")
                db.appUserQueries.setStaffCard(op.allow.toLong(), user(r, op.userId).id)
                JsonNull
            }
            is Op.NewStaffCards -> {
                if (op.userIds.isEmpty()) throw RuleException("Elige a quién imprimirle el carnet")
                val (key, tag) = ensureKey(r)
                val out = LinkedHashMap<String, JsonElement>()
                op.userIds.distinct().forEach { id ->
                    val u = user(r, id)
                    if (!Hr.canEnter(u)) throw RuleException("${u.name} está desactivado o no entra al programa")
                    if (!allowed(u)) throw RuleException("${u.name} no puede autorizar con carnet: enciende \"Puede autorizar con carnet\" en su ficha")
                    if (u.id > MAX_USER) throw RuleException("No se pudo hacer el carnet de ${u.name}")
                    val no = u.staffCardNo + 1
                    db.appUserQueries.setStaffCardNo(no, now, newSeed(), u.id)
                    out[u.id.toString()] = JsonPrimitive(cardToken(key, tag, u.id, no))
                }
                JsonObject(out)
            }
            is Op.VoidStaffCard -> {
                val u = user(r, op.userId)
                db.appUserQueries.setStaffCardNo(u.staffCardNo + 1, 0, newSeed(), u.id)
                JsonNull
            }
            is Op.EnsureStaffCardSeed -> {
                val u = user(r, op.userId)
                ensureKey(r)
                if (u.staffCardSeed.isBlank()) db.appUserQueries.setStaffCardSeed(newSeed(), u.id)
                JsonNull
            }
            is Op.RotateStaffCardKey -> {
                db.settingQueries.upsert("staffCardKey", Crypto.randomToken(40))
                if (currentSettings().staffCardTag.length != 4) db.settingQueries.upsert("staffCardTag", Crypto.randomDigits(4))
                db.appUserQueries.clearStaffCardsPrinted()
                JsonNull
            }
            is Op.LogAuthorization -> {
                if (op.uid.isNotBlank()) db.authLogQueries.byUid(op.uid).executeAsOneOrNull()?.let { return JsonPrimitive(it.id) }
                if (AuthAction.of(op.action) == null) throw RuleException("Acción desconocida")
                if (op.method !in setOf(PIN, CARD, PHONE)) throw RuleException("Forma de autorizar desconocida")
                db.authLogQueries.insert(op.uid.take(64), op.action, op.detail.trim().take(200), op.cashier.trim().take(80), op.byId, op.byName.trim().take(80), op.method,
                    if (op.withPin) 1 else 0, op.cardNo, op.deviceId.take(80), deviceTime(op.at.takeIf { it > 0 }, now))
                JsonPrimitive(db.authLogQueries.lastId().executeAsOne())
            }
        }
    }

    internal fun describe(r: Repository, op: Op.StaffCardOp): Pair<String, String>? = with(r) {
        fun name(id: Long) = db.appUserQueries.selectById(id).executeAsOneOrNull()?.name.orEmpty()
        when (op) {
            is Op.SetStaffCards -> (if (op.on) "Encendió los carnets de permisos" else "Apagó los carnets de permisos") to
                ("Piden carnet y PIN: " + op.pinActions.mapNotNull { AuthAction.of(it)?.title?.lowercase() }.ifEmpty { listOf("ninguna") }.joinToString(", "))
            is Op.SetStaffCard -> "Cambió quién autoriza con carnet" to "${name(op.userId)}: " + when (op.allow) { 1 -> "sí"; 2 -> "no"; else -> "lo de su rol" }
            is Op.NewStaffCards -> "Imprimió carnets de permisos" to op.userIds.map(::name).joinToString(", ")
            is Op.VoidStaffCard -> "Anuló un carnet de permisos" to name(op.userId)
            is Op.EnsureStaffCardSeed -> null
            is Op.RotateStaffCardKey -> "Cambió la llave de los carnets" to "Los carnets impresos dejaron de servir"
            is Op.LogAuthorization -> "Autorizó: ${AuthAction.of(op.action)?.title ?: op.action}" to
                listOf(op.detail, op.byName + " · " + methodLabel(op.method) + (if (op.withPin) " + PIN" else ""), op.cashier.takeIf { it.isNotBlank() }?.let { "pidió $it" })
                    .filter { !it.isNullOrBlank() }.joinToString(" · ")
        }
    }
}

// ================= Lo que usan las pantallas =================

suspend fun Repository.setStaffCards(on: Boolean, pinActions: Collection<AuthAction>) {
    runOp(Op.SetStaffCards(on, AuthAction.entries.filter { it in pinActions }.map { it.name }, userName))
}

/** "Puede autorizar con carnet": 0 = lo de su rol, 1 = sí, 2 = no. */
suspend fun Repository.setStaffCard(userId: Long, allow: Int) { runOp(Op.SetStaffCard(userId, allow, userName)) }

/** Carnets nuevos (el de antes de cada uno deja de servir): id → lo que lleva el carnet. */
suspend fun Repository.newStaffCards(userIds: List<Long>): Map<Long, String> =
    (runOp(Op.NewStaffCards(userIds, userName)) as JsonObject).entries.associate { (k, v) -> k.toLong() to (v as JsonPrimitive).content }

suspend fun Repository.voidStaffCard(userId: Long) { runOp(Op.VoidStaffCard(userId, userName)) }

suspend fun Repository.ensureStaffCardSeed(userId: Long) { runOp(Op.EnsureStaffCardSeed(userId, userName)) }

suspend fun Repository.rotateStaffCardKey() { runOp(Op.RotateStaffCardKey(userName)) }

/** Anota una autorización (sin internet queda en la cola). */
suspend fun Repository.logAuthorization(action: AuthAction, detail: String, by: AppUser?, byName: String, method: String, withPin: Boolean = false, cardNo: Long = 0) {
    runOp(Op.LogAuthorization(java.util.UUID.randomUUID().toString(), action.name, detail, userName, by?.id, by?.name ?: byName, method, withPin, cardNo, deviceId, Time.now()))
}

fun Repository.authLogs(from: Long, to: Long): List<com.vitrinapos.db.AuthLog> = db.authLogQueries.between(from, to).executeAsList()

fun Repository.authLogsFlow(from: Long, to: Long) = db.authLogQueries.between(from, to).asFlow().mapToList(io)

/** La última vez que usó su carnet o Mi carnet. */
fun Repository.lastCardUse(userId: Long): Long? = db.authLogQueries.lastCardUse(userId).executeAsOneOrNull()

/**
 * Revisa el carnet que pasó el lector o la cámara (con la pausa de los PIN: 5 carnets que no sirven seguidos y se espera).
 */
fun Repository.checkStaffCard(text: String, action: AuthAction, now: Long = Time.now()): StaffCards.Check {
    pinLockedUntil("carnet").takeIf { it > 0 }?.let { return StaffCards.Check.Bad("Demasiados intentos. Espera unos minutos.") }
    // Los usuarios de ahora mismo (un permiso que se acaba de quitar ya cuenta).
    val r = StaffCards.check(text, currentSettings(), db.appUserQueries.selectAll().executeAsList(), action, now)
    if (r is StaffCards.Check.Bad && r.suspicious && registerPinFailure("carnet") is Repository.PinResult.Locked)
        return StaffCards.Check.Bad("Demasiados intentos. Espera unos minutos.")
    if (r is StaffCards.Check.Ok) metaPut("pin.fail.carnet", "0:0")
    return r
}
