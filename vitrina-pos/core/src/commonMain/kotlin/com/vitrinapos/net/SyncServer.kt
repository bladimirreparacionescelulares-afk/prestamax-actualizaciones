package com.vitrinapos.net

import com.vitrinapos.data.HrPrivacy
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Device
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.Base64

/**
 * El equipo principal: guarda los datos y atiende a los demás equipos de la red.
 */
class SyncServer(
    private val repo: Repository, private val serverName: () -> String, private val platformName: String,
    /** El puerto de la red (otro solo en las pruebas: entonces no responde a la búsqueda de equipos). */
    private val port: Int = SYNC_PORT,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var http: MiniHttpServer? = null
    private var udp: DatagramSocket? = null
    @Volatile private var running = false

    /** Código de 6 números para unir equipos; cambia cada 10 minutos y después de cada uso. */
    private val _pairCode = MutableStateFlow(newCode())
    val pairCode: StateFlow<PairCode> = _pairCode

    data class PairCode(val code: String, val secret: String, val createdAt: Long) {
        /** Lo que lleva el QR: dirección y clave larga. */
        fun qrText(host: String) = "vitrina://$host:$SYNC_PORT?c=$code$secret"
    }

    private fun newCode() = PairCode(Crypto.randomDigits(6), Crypto.randomToken(10), Time.now())

    fun refreshCode() { _pairCode.value = newCode() }

    val epoch: String = repo.metaGet("epoch") ?: Crypto.randomToken(12).also { repo.metaPut("epoch", it) }

    private val keys = HashMap<String, ByteArray>()

    val devices: List<Device> get() = repo.db.syncQueries.deviceAll().executeAsList()

    fun revoke(id: String) {
        synchronized(repo.writeLock) { repo.db.syncQueries.deviceRevoke(id) }
        synchronized(keys) { keys.remove(id) }
        repo.metaPut(sessionKey(id), "")
    }

    fun forget(id: String) {
        synchronized(repo.writeLock) { repo.db.syncQueries.deviceDelete(id) }
        synchronized(keys) { keys.remove(id) }
        repo.metaPut(sessionKey(id), "")
    }

    fun start() {
        if (running) return
        running = true
        http = MiniHttpServer(port, ::handle).also { it.start() }
        if (port == SYNC_PORT) startDiscovery()
    }

    fun stop() {
        running = false
        http?.stop(); http = null
        runCatching { udp?.close() }; udp = null
    }

    private fun handle(path: String, headers: Map<String, String>, body: ByteArray, remote: String): Pair<Int, ByteArray> = when (path) {
        "/pair" -> pair(body)
        "/api" -> api(headers["x-device"] ?: "", body)
        "/hello" -> 200 to json.encodeToString(DiscoveryInfo.serializer(), info()).toByteArray()
        else -> 404 to ByteArray(0)
    }

    private fun info() = DiscoveryInfo(serverName(), SYNC_PORT, repo.deviceId, platformName, NET_LEVEL, com.vitrinapos.AppInfo.VERSION)

    // ---------- Emparejar ----------

    /** Intentos fallidos con el código de ahora y los de este minuto (seguridad, fase 2): el código no se puede adivinar probando. */
    private var pairFails = 0
    private val pairTries = ArrayDeque<Long>()

    private fun pair(body: ByteArray): Pair<Int, ByteArray> {
        val now0 = Time.now()
        synchronized(pairTries) {
            while (pairTries.isNotEmpty() && now0 - pairTries.first() > 60_000) pairTries.removeFirst()
            if (pairTries.size >= PAIR_TRIES_PER_MINUTE) return 429 to "Demasiados intentos. Espera un minuto.".toByteArray()
            pairTries.addLast(now0)
        }
        val code = _pairCode.value
        if (now0 - code.createdAt > 10 * 60_000) refreshCode()
        val current = _pairCode.value
        // El QR trae la clave larga; si se escribe a mano, solo el código de 6 números.
        val candidates = listOf(current.code + current.secret, current.code).map { Crypto.keyFromSecret(it) }
        for (key in candidates) {
            val plain = runCatching { Crypto.open(key, body) }.getOrNull() ?: continue
            val req = json.decodeFromString(PairRequest.serializer(), String(plain))
            // Un equipo al que se le quitó el acceso no vuelve a entrar con solo un código: primero se quita de la lista.
            if (repo.db.syncQueries.deviceGet(req.deviceId).executeAsOneOrNull()?.revoked == 1L)
                return 403 to "A este equipo se le quitó el acceso. En el equipo principal, quítalo de la lista para volver a unirlo.".toByteArray()
            val deviceKey = Crypto.randomBytes(32)
            val now = Time.now()
            synchronized(repo.writeLock) { repo.db.syncQueries.deviceAdd(req.deviceId, req.name.take(60), req.platform.take(20), Crypto.hex(deviceKey), now, now) }
            synchronized(keys) { keys[req.deviceId] = deviceKey }
            refreshCode()
            synchronized(pairTries) { pairFails = 0 }
            val resp = if (req.pub.isBlank()) PairResponse(Crypto.hex(deviceKey), repo.deviceId, serverName(), epoch)
            else {
                // Con intercambio de llaves: la llave del equipo no viaja protegida solo por el código.
                val mine = Crypto.ephemeralPair()
                val shared = Crypto.agreed(mine.private, req.pub, key)
                PairResponse("", repo.deviceId, serverName(), epoch, pub = Crypto.publicText(mine.public), boxed = Crypto.hex(Crypto.seal(shared, deviceKey)))
            }
            return 200 to Crypto.seal(key, json.encodeToString(PairResponse.serializer(), resp).toByteArray())
        }
        // Código equivocado: a los 5 fallos se cambia el código (el equipo nuevo usa el que muestra la pantalla).
        synchronized(pairTries) { if (++pairFails >= PAIR_FAILS_PER_CODE) { pairFails = 0; refreshCode() } }
        return 401 to "Código incorrecto o vencido".toByteArray()
    }

    private fun keyFor(deviceId: String): ByteArray? {
        synchronized(keys) { keys[deviceId]?.let { return it } }
        val d = repo.db.syncQueries.deviceGet(deviceId).executeAsOneOrNull() ?: return null
        if (d.revoked == 1L) return null
        return Crypto.unhex(d.keyHex).also { synchronized(keys) { keys[deviceId] = it } }
    }

    // ---------- Pedidos de los equipos ----------

    private fun api(deviceId: String, body: ByteArray): Pair<Int, ByteArray> {
        val key = keyFor(deviceId) ?: return 401 to "Este equipo no está autorizado".toByteArray()
        val req = runCatching { json.decodeFromString(ApiRequest.serializer(), String(Crypto.open(key, body))) }
            .getOrElse { return 401 to "No se pudo leer el pedido".toByteArray() }
        synchronized(repo.writeLock) { repo.db.syncQueries.deviceSeen(Time.now(), deviceId) }
        val resp = runCatching { answer(req, deviceId) }.getOrElse {
            ApiResponse(ok = false, error = it.message ?: "Error en el equipo principal",
                code = when (it) { is Denied -> 403; is com.vitrinapos.data.RuleException -> 422; else -> 500 })
        }.copy(level = NET_LEVEL, version = com.vitrinapos.AppInfo.VERSION) // En cada respuesta: así el equipo sabe qué entiende el principal.
        return 200 to Crypto.seal(key, json.encodeToString(ApiResponse.serializer(), resp).toByteArray())
    }

    private fun answer(req: ApiRequest, deviceId: String = ""): ApiResponse = when (req.type) {
        "ping" -> ApiResponse(epoch = epoch, last = repo.maxSeq())
        "changes" -> changes(req, deviceId, req.since, req.recent, req.tables.takeIf { it.isNotEmpty() })
        "history" -> ApiResponse(changes = repo.historyRows(req.history ?: com.vitrinapos.net.HistoryQuery()))
        "wait" -> {
            if (repo.maxSeq() <= req.since) {
                runBlocking { withTimeoutOrNull(25_000) { repo.changeSignal.first { it > req.since } } }
            }
            changes(req, deviceId, req.since)
        }
        "op" -> {
            val op = req.op ?: error("Operación vacía")
            val previous = if (req.opId.isNotBlank()) repo.appliedResult(req.opId) else null
            if (previous != null) {
                ApiResponse(result = Json.parseToJsonElement(previous), orphanEncf = repo.voidOrphan(op))
            } else {
                val device = repo.db.syncQueries.deviceGet(deviceId).executeAsOneOrNull()?.name ?: ""
                oldDeviceHr(op, req)
                val (checked, actor) = verified(op, req, deviceId)
                val (result, repeated) = repo.applyLocalOnce(checked, actor, device, opId = req.opId)
                ApiResponse(result = result, last = repo.maxSeq(), orphanEncf = if (repeated) repo.voidOrphan(checked) else "")
            }
        }
        "hrLogin" -> hrLogin(req, deviceId)
        "hrLogout" -> hrLogout(req, deviceId)
        "fiscalCert" -> {
            // Solo si el administrador permitió firmar en las cajas; viaja dentro del canal cifrado del equipo.
            val raw = repo.fiscal.certificateForDevices()
            when {
                !repo.settings.value.fiscalCertOnClients -> ApiResponse(ok = false, error = "El equipo principal no comparte el certificado con las cajas.")
                raw == null -> ApiResponse(ok = false, error = "El equipo principal no tiene certificado digital.")
                else -> ApiResponse(data = Base64.getEncoder().encodeToString(raw))
            }
        }
        "imgGet" -> {
            val f = repo.imageFile(req.name) ?: return ApiResponse(ok = false, error = "No existe la imagen")
            ApiResponse(data = Base64.getEncoder().encodeToString(f.readBytes()))
        }
        "imgPut" -> {
            val name = File(req.name).name
            require(name.matches(Regex("[A-Za-z0-9_.-]{1,80}"))) { "Nombre de imagen no válido" }
            File(repo.imagesDir, name).writeBytes(Base64.getDecoder().decode(req.data))
            ApiResponse()
        }
        else -> ApiResponse(ok = false, error = "Pedido desconocido: ${req.type}")
    }

    /** El usuario del equipo no puede hacer eso (como en la nube: 403; el equipo lo deshace y avisa). */
    private class Denied(message: String) : Exception(message)

    /**
     * Revisa una operación que llega de otro equipo de la red con las mismas reglas de permisos que la nube (OpRules).
     * En la red del local no hay sesión de usuario: el usuario que dice el equipo tiene que existir, estar activo y tener el
     * permiso; si viene con PIN (ponchar desde la pantalla de entrada), se revisa también el PIN. La operación queda a
     * nombre del usuario revisado. Devuelve la operación y quién la hizo (para la actividad).
     */
    internal fun verified(op: Op, req: ApiRequest, deviceId: String): Pair<Op, String> {
        // Modo ponchador: no hay nadie que haya entrado; vale solo desde un equipo encendido como ponchador (con su equipo).
        if (op is Op.KioskPunch) {
            if (!com.vitrinapos.data.Ponchador.isStation(repo.currentSettings(), deviceId)) throw Denied("Este equipo no está encendido como ponchador")
            return op.copy(device = deviceId) to (op.station.ifBlank { "Ponchador" })
        }
        val users = repo.db.appUserQueries.selectAll().executeAsList()
        // Negocio sin usuarios (con PIN): trabaja como el dueño, igual que en la nube.
        if (com.vitrinapos.data.Hr.loginUsers(users).isEmpty()) return op to req.user
        // Venta hecha sin conexión: es de quien la vendió (aunque ahora esté otra persona en el equipo), como en la nube.
        // Solo si esa persona entró con su PIN en este equipo hace poco (seguridad, fase 2): si no, como cualquier otra operación.
        val seller = (op as? Op.RecordSale)?.takeIf { it.offline && it.userId != null }
            ?.takeIf { com.vitrinapos.data.SellerCheck.trusted(repo, deviceId, it.userId!!) }
            ?.let { s -> users.firstOrNull { it.id == s.userId } }
        val user = seller ?: when {
            req.pin.isNotBlank() -> users.firstOrNull { it.id == req.userId }?.takeIf { it.usesApp == 1L && repo.checkPin(it, req.pin) } ?: throw Denied("PIN incorrecto")
            // Equipos nuevos mandan el número del usuario; los viejos, solo el nombre.
            req.userId != null -> users.firstOrNull { it.id == req.userId }
            req.user.isNotBlank() -> users.filter { it.name == req.user.trim() }.let { same -> same.firstOrNull { it.active == 1L } ?: same.firstOrNull() }
            else -> null
        }
        if (user == null) {
            // Sin usuario solo pasa lo que no pide permiso (anotar en la actividad, liberar sus números, ponchar a alguien activo).
            // Un equipo solo libera sus propios números.
            if (OpRules.permissionFor(op) == null && !OpRules.cloudOnly(op)) return (if (op is Op.ReleaseFiscalBlocks) op.copy(deviceId = deviceId) else op) to req.user
            throw Denied(if (req.user.isBlank()) "Entra con tu usuario en este equipo para continuar" else "El usuario ${req.user} no existe en el equipo principal")
        }
        OpRules.deny(op, user)?.let { throw Denied(it) }
        // Masajes (96): con "Solo mi agenda", solo sus citas.
        com.vitrinapos.data.SpaMine.denyOwn(repo, op, user)?.let { throw Denied(it) }
        // El ponchado conserva su hora (pudo hacerse sin conexión con el principal); lo demás queda a nombre del usuario revisado.
        val stamped = if (op is Op.ClockPunch) op else OpRules.stamp(op, user, deviceId)
        return stamped to user.name
    }

    private fun changes(req: ApiRequest, deviceId: String, since: Long, recent: Boolean = false, tables: List<String>? = null): ApiResponse {
        val limit = 400L
        // Primera descarga de un equipo: sin el historial viejo (2.7f). [tables]: un equipo que se actualizó pide de nuevo
        // solo las tablas que no conocía (todas sus filas de ahora, por páginas con su propio número).
        val page = repo.changesPage(since, limit, recent, tables)
        // Salarios, cédulas y la nómina solo si quien entró en el equipo puede verlos (como la nube). Sin sesión, vencida o
        // un equipo de antes: como quien no tiene el permiso.
        val privacy = privacyFor(req, deviceId)
        val f = HrPrivacy.filter(page.changes, privacy)
        return ApiResponse(epoch = epoch, last = page.last, more = page.more, changes = f.changes, privacy = privacy, redacted = f.altered)
    }

    // ---------- La sesión de quien entró en un equipo (nivel 44) ----------

    /**
     * Alguien entró con su PIN en un equipo conectado: se revisa el PIN con los datos del principal (con el mismo límite de
     * intentos fallidos que la pantalla de entrada) y se abre su sesión en ese equipo, que vence a las [SESSION_TTL]. Cada
     * equipo tiene una sola: la de quien entró después la reemplaza. Se guarda solo la huella de la sesión, nunca el PIN.
     */
    private fun hrLogin(req: ApiRequest, deviceId: String): ApiResponse {
        val u = req.userId?.let { repo.db.appUserQueries.selectById(it).executeAsOneOrNull() }?.takeIf { it.active == 1L }
            ?: throw Denied("Ese usuario no existe o está desactivado")
        if (u.usesApp == 0L) throw Denied("${u.name} no tiene entrada al programa")
        return when (val res = repo.pinAttempt(u, req.pin, true)) {
            is com.vitrinapos.data.Repository.PinResult.Ok -> {
                com.vitrinapos.data.SellerCheck.noteLogin(repo, deviceId, u.id)
                val token = Crypto.randomToken(32)
                val exp = Time.now() + SESSION_TTL
                repo.metaPut(sessionKey(deviceId), "${Crypto.sha256Hex(token)}:${u.id}:$exp")
                ApiResponse(result = buildJsonObject { put("token", token); put("expires", exp) })
            }
            is com.vitrinapos.data.Repository.PinResult.Wrong -> throw Denied("PIN incorrecto. Te quedan ${res.attemptsLeft} intentos.")
            is com.vitrinapos.data.Repository.PinResult.Locked -> throw Denied("Demasiados intentos con este usuario. Espera unos minutos.")
        }
    }

    /** Salió quien estaba en el equipo (o entró otro): se cierra su sesión, si todavía es la de ese equipo. */
    private fun hrLogout(req: ApiRequest, deviceId: String): ApiResponse {
        val held = repo.metaGet(sessionKey(deviceId))?.substringBefore(':')
        if (req.session.isNotBlank() && held == Crypto.sha256Hex(req.session)) repo.metaPut(sessionKey(deviceId), "")
        return ApiResponse()
    }

    /** Quién tiene abierta la sesión que manda el equipo (null: sin sesión, de otro equipo, vencida o el usuario ya no entra). */
    private fun sessionUser(req: ApiRequest, deviceId: String, users: List<AppUser>, now: Long): AppUser? {
        if (req.session.isBlank()) return null
        val parts = repo.metaGet(sessionKey(deviceId))?.split(':')?.takeIf { it.size == 3 } ?: return null
        if (parts[0] != Crypto.sha256Hex(req.session) || (parts[2].toLongOrNull() ?: 0) <= now) return null
        return users.firstOrNull { it.id == parts[1].toLongOrNull() && com.vitrinapos.data.Hr.canEnter(it) }
    }

    /** Lo que ve de Recursos Humanos el equipo que pide, según su sesión ([HrPrivacy.level], con los permisos de ahora). */
    private fun privacyFor(req: ApiRequest, deviceId: String): Int {
        val users = repo.db.appUserQueries.selectAll().executeAsList()
        return HrPrivacy.level(sessionUser(req, deviceId, users, Time.now()), users)
    }

    /**
     * Un equipo de antes del nivel 44 recibe lo privado escondido y no sabe esperar a que llegue: una ficha o una nómina
     * hecha allí borraría en el principal el salario, la cédula o la cuenta. Eso se hace desde el principal o un equipo al día.
     */
    private fun oldDeviceHr(op: Op, req: ApiRequest) {
        if (req.level >= NET_LEVEL_HR_LOCAL) return
        val need = HrPrivacy.needs(op) ?: return
        if (need > HrPrivacy.level(null, repo.db.appUserQueries.selectAll().executeAsList())) throw Denied(OLD_DEVICE_HR_TEXT)
    }

    // ---------- Para que los equipos encuentren al principal ----------

    private fun startDiscovery() {
        Thread({
            runCatching {
                val s = DatagramSocket(null as java.net.SocketAddress?)
                s.reuseAddress = true
                s.broadcast = true
                s.bind(InetSocketAddress(DISCOVERY_PORT))
                udp = s
                val buf = ByteArray(512)
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (e: Exception) { break }
                    if (String(p.data, 0, p.length) == DISCOVERY_ASK) {
                        val out = json.encodeToString(DiscoveryInfo.serializer(), info()).toByteArray()
                        runCatching { s.send(DatagramPacket(out, out.size, p.address, p.port)) }
                    }
                }
            }
        }, "vitrina-discovery").apply { isDaemon = true }.start()
    }

    companion object {
        const val DISCOVERY_ASK = "VITRINA-POS?"

        /** Fallos con un mismo código antes de cambiarlo, e intentos de emparejar por minuto (de toda la red). */
        const val PAIR_FAILS_PER_CODE = 5
        const val PAIR_TRIES_PER_MINUTE = 20

        /** La sesión de quien entró en un equipo vence sola a las 8 horas, como en la nube. */
        const val SESSION_TTL = 8 * 60 * 60_000L

        const val OLD_DEVICE_HR_TEXT = "Este equipo tiene una versión vieja de Vitrina POS y no tiene completos los datos de los empleados. " +
            "Actualízalo para cambiar fichas, salarios o la nómina (o hazlo desde el equipo principal)."

        /** Dónde guarda el principal la sesión de cada equipo: huella:usuario:vence. */
        private fun sessionKey(deviceId: String) = "hrSession.$deviceId"
    }
}
