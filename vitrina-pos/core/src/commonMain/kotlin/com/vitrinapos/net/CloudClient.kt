package com.vitrinapos.net

import com.vitrinapos.AppInfo
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.Op
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

/** Una llamada en curso: permite cortarla desde afuera si la red se cae a mitad. */
class Watch {
    @Volatile var conn: HttpURLConnection? = null
    @Volatile var asked = false
    fun abort() { runCatching { conn?.disconnect() } }
}

/** Dirección del servidor de Vitrina POS en la nube. */
object Cloud {
    const val DEFAULT_URL = "https://api.facturaprord.online"
    /** La nube está publicada en api.facturaprord.online (2.0d). */
    const val ENABLED = true
}

/**
 * Equipo conectado a la nube. Igual que con el equipo principal de la red local: envía cada operación,
 * recibe los cambios, guarda una copia y vende sin conexión. Además maneja la sesión del equipo (1 hora,
 * se renueva sola con su llave) y la del usuario que entró con su PIN (8 horas).
 */
class CloudClient(
    private val repo: Repository,
    val baseUrl: String,
    val deviceId: String,
    private val deviceSecret: String,
) : RemoteGateway, com.vitrinapos.data.CatalogApi {
    private val scope = CoroutineScope(SupervisorJob() + repo.platform.io)
    private val pullLock = Mutex()
    private val flushLock = Mutex()
    private val tokenLock = Mutex()
    private var loop: Job? = null

    private val _status = MutableStateFlow(NetStatus(LinkState.CONNECTING))
    val status: StateFlow<NetStatus> = _status

    /**
     * Plan, módulos y estado del pago del negocio. Se pone al día con cada ficha, con los cambios de la nube (cada vez que
     * llegan, o enseguida si se aprueba un pago) y al abrir Pagar tu plan.
     */
    private val _plan = MutableStateFlow<Entitlements?>(repo.metaGet("cloud.plan")?.let { runCatching { json.decodeFromString(Entitlements.serializer(), it) }.getOrNull() })
    val plan: StateFlow<Entitlements?> = _plan

    /**
     * El plan acaba de quedar al día (se aprobó el pago con la app abierta): hasta cuándo quedó pagado. Inicio lo dice en
     * verde ("¡Pago recibido!") en vez del aviso rojo; se quita solo a los [PAID_NOTICE_MS] o al tocarlo. null = no hay aviso.
     */
    private val _paidNotice = MutableStateFlow<Long?>(null)
    val paidNotice: StateFlow<Long?> = _paidNotice
    private var paidNoticeJob: Job? = null

    fun dismissPaidNotice() { paidNoticeJob?.cancel(); _paidNotice.value = null }
    /** El último "¡Pago recibido!" reactivó el negocio (estaba suspendido por falta de pago). */
    @Volatile var paidReactivated = false
        private set

    /** El número del plan que dio la nube con los últimos cambios (null: un servidor de antes, que no lo manda). */
    @Volatile private var planRev: Long? = null

    private fun notePlan(resp: ApiResponse) {
        val e = resp.entitlements ?: return
        planRev = resp.planRev
        notePlan(e)
    }

    /** El plan que mandó la nube: si cambió, se guarda (también en el equipo, para abrir sin internet) y se avisa del pago. */
    fun notePlan(e: Entitlements?) {
        if (e == null) return
        val old = _plan.value
        if (e == old) return
        _plan.value = e
        repo.metaPut("cloud.plan", json.encodeToString(Entitlements.serializer(), e))
        if (old != null && paidJustNow(old, e, Time.now())) {
            paidNoticeJob?.cancel()
            paidReactivated = old.state == "SUSPENDED"
            _paidNotice.value = e.until ?: 0L
            paidNoticeJob = scope.launch { delay(PAID_NOTICE_MS); _paidNotice.value = null }
        }
    }

    /**
     * Versión mínima obligatoria que pide la nube (llega con los cambios). Se guarda en el equipo para seguir
     * sabiéndolo un rato sin internet.
     */
    private val _required = MutableStateFlow<MinVersionInfo?>(repo.metaGet("cloud.minVersion")?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(MinVersionInfo.serializer(), it) }.getOrNull() })
    val required: StateFlow<MinVersionInfo?> = _required

    /** La nube no dejó cobrar ni guardar porque esta versión es vieja (su mensaje); null mientras no pase. */
    private val _mustUpdate = MutableStateFlow<String?>(null)
    val mustUpdate: StateFlow<String?> = _mustUpdate

    private fun noteRequired(r: MinVersionInfo?) {
        if (r == _required.value) return
        _required.value = r
        repo.metaPut("cloud.minVersion", r?.let { json.encodeToString(MinVersionInfo.serializer(), it) }.orEmpty())
        // Quitaron el requisito (o ya no aplica a esta versión): se vuelve a trabajar normal.
        if (r == null || !com.vitrinapos.data.MinVersion.below(AppInfo.VERSION, r.minVersion)) _mustUpdate.value = null
    }

    /**
     * Envía la cola; si la nube responde que esta versión es vieja (426), la cola espera tal cual (no se deshace nada)
     * y se siguen bajando los cambios: se puede ver todo. Se envía sola al actualizar la app.
     */
    private suspend fun flushOrHold() {
        try { flushOutbox() } catch (e: HttpStatusException) {
            if (e.code != com.vitrinapos.data.MinVersion.CODE) throw e
            _mustUpdate.value = e.message ?: com.vitrinapos.data.MinVersion.blockedText()
        }
    }

    /** Avisa que hace falta volver a entrar con el PIN (la sesión del usuario venció en la nube). */
    private val _needPin = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val needPin: SharedFlow<String> = _needPin

    @Volatile private var deviceToken: String? = null
    @Volatile private var deviceTokenExp = 0L
    @Volatile private var userToken: Pair<Long, String>? = null
    private var userTokenExp = 0L

    private var lastSeq: Long
        get() = repo.metaGet("lastSeq")?.toLongOrNull() ?: 0
        set(v) = repo.metaPut("lastSeq", v.toString())

    fun start() {
        // Nómina y cédulas en un equipo compartido (HrSync): al cambiar quién está en el equipo, se esconde lo que ya no puede
        // ver (también al abrir la app sin nadie) o se pide lo que le falta.
        scope.launch {
            combine(repo.currentUser, repo.users) { u, all -> com.vitrinapos.data.HrPrivacy.level(u, all) }.distinctUntilChanged().collect {
                try { hideHr() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
                hrCatchUpLater()
            }
        }
        loop = scope.launch {
            var backoff = 1_000L
            while (isActive) {
                try {
                    ensureDeviceToken()
                    flushOrHold()
                    pull()
                    setOnline()
                    catchUpLater()
                    hrCatchUpLater()
                    flushPhotos()
                    sendCrashReports()
                    backoff = 1_000L
                    while (isActive) {
                        // Espera cambios de la nube (responde en cuanto hay algo nuevo, o a los 25 s).
                        val since = lastSeq
                        val rev = planRev?.let { "&plan=$it" }.orEmpty()
                        val resp = json.decodeFromString(ApiResponse.serializer(), send("GET", "/v1/cambios?desde=$since&esperar=1$rev", null, timeoutMs = 35_000, watch = false, holder = Watch().also { poll = it }))
                        noteRequired(resp.required)
                        notePlan(resp)
                        if (apply(resp, since) || resp.more) pull()
                        setOnline()
                        hrCatchUpLater()
                        if (repo.pendingSales.value > 0) flushOrHold()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpStatusException) {
                    if (e.code == 401 && deviceToken == null) {
                        _status.value = NetStatus(LinkState.REVOKED, "Este equipo ya no tiene acceso a la nube. Entra de nuevo con la cuenta del negocio.")
                        return@launch
                    }
                    _status.value = NetStatus(LinkState.OFFLINE, e.message ?: "Error de la nube", _status.value.lastSync)
                } catch (e: Exception) {
                    markOffline()
                }
                // Se espera un poco antes de volver a probar; si alguien hace algo y la red ya llega, se prueba enseguida.
                withTimeoutOrNull(backoff) { wake.receive() }
                backoff = (backoff * 2).coerceAtMost(8_000)
            }
        }
    }

    fun stop() {
        loop?.cancel()
        scope.cancel()
    }

    private fun setOnline() {
        netDown = false
        _status.value = NetStatus(LinkState.ONLINE, "", Time.now())
    }

    /** La red falló (no un error del servidor): mientras no se reconecte, cobrar guarda la venta aquí sin esperar. */
    @Volatile private var netDown = false
    override val knownOffline: Boolean get() = netDown

    /** Despierta la vuelta de fondo para que pruebe la conexión ya (sin esperar su pausa). */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** La espera de cambios en curso: si se sabe que se cayó la red, se corta para no quedarse esperando. */
    @Volatile private var poll: Watch? = null

    private fun markOffline() {
        netDown = true
        poll?.abort()
        if (_status.value.state != LinkState.REVOKED) _status.value = NetStatus(LinkState.OFFLINE, "Sin conexión con la nube", _status.value.lastSync)
    }

    /**
     * ¿Responde la nube? Una consulta mínima con espera corta (y la búsqueda del nombre acotada):
     * sin internet, o con un Wi-Fi que no da salida, contesta en pocos segundos en vez de quedarse esperando.
     */
    suspend fun reachable(timeoutMs: Int = PROBE_MS): Boolean = withContext(repo.platform.io) {
        try { http(baseUrl, "GET", "/salud", null, null, null, null, timeoutMs); true }
        catch (e: HttpStatusException) { true }
        catch (e: Exception) { false }
    }

    /**
     * Antes de algo que pide la nube: si ya se sabe que no hay red, se revisa rápido si volvió.
     * Si volvió, la vuelta de fondo se reconecta enseguida; si no, se avisa sin esperar.
     */
    private suspend fun checkLink() {
        if (!netDown) return
        if (!reachable()) throw IOException("Sin conexión con la nube")
        wake.trySend(Unit)
    }

    /**
     * Hace la llamada sin quedarse colgada: si tarda, se revisa aparte si la red todavía llega a la nube.
     * Si no llega (se cayó el internet a mitad), se corta la llamada y se avisa en pocos segundos.
     */
    private suspend fun exchange(method: String, path: String, body: ByteArray?, contentType: String?, token: String?, user: String?, timeoutMs: Int): ByteArray {
        val w = Watch()
        val call = scope.async { http(baseUrl, method, path, body, contentType, token, user, timeoutMs, w) }
        while (true) {
            withTimeoutOrNull(WATCH_MS) { call.join() }
            if (call.isCompleted) return call.await()
            if (!reachable()) {
                w.abort()
                call.cancel()
                markOffline()
                if (w.asked && method != "GET") throw MaybeDeliveredException("Se cortó la conexión con la nube")
                throw IOException("Sin conexión con la nube")
            }
        }
    }

    // ---------- Sesiones ----------

    /** Pide (o renueva) la ficha del equipo con su llave. */
    suspend fun ensureDeviceToken(): String {
        // La ficha vigente se usa sin esperar el candado (mientras otra vuelta pide una nueva).
        validToken()?.let { return it }
        return tokenLock.withLock { validToken() ?: newDeviceToken() }
    }

    private fun validToken(): String? = deviceToken?.takeIf { Time.now() < deviceTokenExp - 5 * 60_000 }

    private suspend fun newDeviceToken(): String {
        val r = try {
            send("POST", "/v1/sesion/ficha", json.encodeToString(TokenRequest.serializer(), TokenRequest(deviceId, deviceSecret)), auth = false, timeoutMs = 15_000)
                .let { json.decodeFromString(TokenResponse.serializer(), it) }
        } catch (e: HttpStatusException) {
            if (e.code == 401) { deviceToken = null; throw HttpStatusException(401, e.message ?: "Sin acceso") }
            throw e
        }
        deviceToken = r.token
        deviceTokenExp = r.expires
        notePlan(r.entitlements)
        repo.metaPut("cloud.deviceName", r.deviceName)
        // La sucursal de este equipo la decide el dueño en la nube.
        if (repo.metaGet("branchId") != r.branchId.toString()) repo.metaPut("branchId", r.branchId.toString())
        return r.token
    }

    /** El usuario entró con su PIN en este equipo: se pide su sesión en la nube (si hay conexión). */
    suspend fun loginUser(userId: Long, pin: String): Boolean = try {
        ensureDeviceToken()
        val r = json.decodeFromString(UserTokenResponse.serializer(),
            send("POST", "/v1/sesion/usuario", json.encodeToString(UserLoginRequest.serializer(), UserLoginRequest(userId, pin))))
        userToken = userId to r.token
        userTokenExp = r.expires
        true
    } catch (e: IOException) { false }

    fun logoutUser() { userToken = null; pinMemo = null }

    /** Revisa en la nube el PIN de otro usuario (un administrador que autoriza), sin cambiar quién está trabajando. */
    suspend fun checkPinOnline(userId: Long, pin: String): Boolean = try {
        ensureDeviceToken()
        send("POST", "/v1/sesion/usuario", json.encodeToString(UserLoginRequest.serializer(), UserLoginRequest(userId, pin)))
        true
    } catch (e: IOException) { false }

    /** PIN del usuario que entró (solo en memoria): con él se renueva su sesión en la nube cuando vence. */
    @Volatile private var pinMemo: Pair<Long, String>? = null

    /** Lo llama la app cuando alguien entra con su PIN en este equipo. */
    fun userEntered(userId: Long, pin: String) {
        pinMemo = userId to pin
        userToken = null
        scope.launch { if (runCatching { loginUser(userId, pin) }.getOrDefault(false)) hrCatchUpLater() }
    }

    /** Si la sesión del usuario actual venció, se renueva con el PIN recordado. */
    private suspend fun renewUser(): Boolean {
        val cur = repo.currentUser.value ?: return false
        val m = pinMemo?.takeIf { it.first == cur.id } ?: return false
        return runCatching { loginUser(m.first, m.second) }.getOrDefault(false)
    }

    private fun userHeader(): String? {
        val cur = repo.currentUser.value ?: return null
        val t = userToken?.takeIf { it.first == cur.id && Time.now() < userTokenExp } ?: return null
        return t.second
    }

    // ---------- HTTP ----------

    private suspend fun <T> get(path: String, s: KSerializer<T>, timeoutMs: Int = 15_000, watch: Boolean = true): T =
        json.decodeFromString(s, send("GET", path, null, timeoutMs = timeoutMs, watch = watch))

    private suspend fun send(method: String, path: String, body: String?, auth: Boolean = true, timeoutMs: Int = 15_000, retry: Boolean = true, watch: Boolean = true, holder: Watch? = null, asUser: String? = null): String {
        val token = if (auth) ensureDeviceToken() else null
        val user = if (auth) asUser ?: userHeader() else null
        return try {
            if (watch) exchange(method, path, body?.toByteArray(), "application/json", token, user, timeoutMs).let { String(it) }
            else withContext(repo.platform.io) { http(baseUrl, method, path, body?.toByteArray(), "application/json", token, user, timeoutMs, holder) }.let { String(it) }
        } catch (e: HttpStatusException) {
            // La ficha del equipo venció antes de tiempo (por ejemplo, el servidor se reinició con otra firma): se pide otra una vez.
            if (e.code == 401 && auth && retry && e.message?.contains("sesión del equipo") == true) {
                deviceToken = null
                return send(method, path, body, auth, timeoutMs, retry = false, watch = watch, holder = holder, asUser = asUser)
            }
            // La sesión del usuario venció (la nube pide el PIN): se renueva con el PIN recordado y se intenta una vez más.
            // Antes, ver los equipos o Mi plan decía "Solo el administrador maneja los equipos" aunque fuera el administrador.
            if (e.code == 401 && auth && retry && asUser == null && e.message?.contains("PIN") == true && renewUser())
                return send(method, path, body, auth, timeoutMs, retry = false, watch = watch, holder = holder)
            throw e
        }
    }

    // ---------- Cambios ----------

    suspend fun pull() {
        // Desde cero (equipo nuevo o datos reemplazados): sin el historial viejo; se pide al abrirlo (2.7f).
        var recent = lastSeq == 0L
        while (true) {
            val since = lastSeq
            if (since == 0L) recent = true
            val resp = get("/v1/cambios?desde=$since" + if (recent) "&reciente=1" else "", ApiResponse.serializer())
            noteRequired(resp.required)
            notePlan(resp)
            val again = apply(resp, since)
            if (!again && !resp.more) break
        }
        // Lo copió todo desde cero con esta versión: ya tiene todas sus tablas y columnas.
        if (recent) SchemaSync.done(repo)
    }

    /**
     * Ponerse al día al actualizar la app ([SchemaSync]): pide de nuevo, desde el inicio, solo las tablas que la versión
     * anterior no guardaba (o guardaba sin sus columnas nuevas). Sin el historial viejo, como la primera descarga.
     * Devuelve cuántas filas llegaron.
     */
    suspend fun catchUpSchema(): Int = SchemaSync.catchUp(repo, lastSeq, pullLock, { HrSync.incoming(repo, it) }) { tables, from ->
        get("/v1/cambios?desde=$from&reciente=1&tablas=" + enc(tables.joinToString(",")), ApiResponse.serializer(), timeoutMs = 30_000)
    }

    @Volatile private var hrJob: Job? = null

    /**
     * Entró alguien que ve más de Recursos Humanos de lo que tiene este equipo: se piden de nuevo esas tablas, aparte, con
     * su sesión en la nube (sin ella la nube las mandaría igual de escondidas). Si falla, se repite en la próxima vuelta.
     */
    private fun hrCatchUpLater() {
        if (!HrSync.needsCatchUp(repo) || hrJob?.isActive == true) return
        val noUsers = com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty()
        if (!noUsers && userHeader() == null) return
        hrJob = scope.launch {
            try { catchUpHr() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    /** Pide de nuevo, con la sesión de quien está, las tablas de Recursos Humanos que este equipo tiene escondidas. Devuelve cuántas filas llegaron. */
    suspend fun catchUpHr(): Int = HrSync.catchUp(repo, pullLock) { tables, from ->
        get("/v1/cambios?desde=$from&reciente=1&tablas=" + enc(tables.joinToString(",")), ApiResponse.serializer(), timeoutMs = 30_000)
    }

    override fun refreshHr() {
        scope.launch {
            if (userHeader() == null) renewUser()
            hrCatchUpLater()
        }
    }

    /** Esconde de este equipo lo de Recursos Humanos que quien está no puede ver. Devuelve cuántas filas cambió. */
    suspend fun hideHr(): Int = HrSync.wipe(repo, pullLock)

    @Volatile private var schemaJob: Job? = null
    @Volatile private var schemaDone = false

    /** Se pone al día aparte (no detiene los cambios en vivo); si falla, lo repite al volver a conectarse. */
    private fun catchUpLater() {
        if (schemaDone || schemaJob?.isActive == true) return
        schemaJob = scope.launch {
            try { catchUpSchema(); schemaDone = true } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    /** Aplica una respuesta de cambios pedida "desde" [since]. Devuelve true si hay que volver a pedir desde el inicio. */
    private suspend fun apply(resp: ApiResponse, since: Long): Boolean = pullLock.withLock {
        val epoch = repo.metaGet("epoch")
        if (resp.epoch.isNotBlank() && epoch != resp.epoch) {
            // Los datos de la nube son otros (se subieron datos o se restauró un respaldo): se copian desde cero.
            withContext(repo.platform.io) { repo.clearSharedData() }
            HrSync.reset(repo)
            repo.metaPut("epoch", resp.epoch)
            lastSeq = 0
            if (since > 0) return@withLock true
        }
        // En un equipo compartido, sin lo privado de Recursos Humanos si quien está no lo ve (HrSync).
        val changes = HrSync.incoming(repo, resp)
        if (changes.isEmpty()) {
            if (resp.last > lastSeq) lastSeq = resp.last
            return@withLock false
        }
        withContext(repo.platform.io) { repo.applyRemoteChanges(changes.map { Triple(it.t, it.k, it.row) }) }
        lastSeq = resp.last
        // Las fotos que faltan se bajan aparte: guardar o vender no espera por ellas.
        scope.launch { runCatching { fetchMissingImages(changes) } }
        false
    }

    private suspend fun fetchMissingImages(changes: List<Change>) {
        val names = changes.mapNotNull { c ->
            val row = c.row ?: return@mapNotNull null
            when (c.t) {
                "product", "quoteItem" -> row.str("imagePath")
                "repairOrder", "washTicket" -> row.str("photos")
                "appUser" -> row.str("photo")
                // Fiados de equipos (88): las fotos del cliente y el comprobante de transferencia que subió desde su página.
                "fiado" -> listOfNotNull(row.str("photoFront"), row.str("photoBack"), row.str("photoFace")).joinToString(",")
                "fiadoProof" -> row.str("photo")
                "setting" -> if (row.str("key") == "logoPath") row.str("content") else null
                else -> null
            }
        }.flatMap { it.split(',') }.filter { it.isNotBlank() && repo.imageFile(it) == null }.distinct()
        for (n in names) runCatching {
            val token = ensureDeviceToken()
            val bytes = withContext(repo.platform.io) { http(baseUrl, "GET", "/v1/fotos/" + enc(File(n).name), null, null, token, null, 30_000) }
            File(repo.imagesDir, File(n).name).writeBytes(bytes)
        }
        if (names.isNotEmpty()) repo.driver.notifyListeners("product", "setting", "repairOrder", "washTicket", "appUser", "fiado", "fiadoProof")
    }

    private fun JsonObject.str(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull

    /** Errores con los que se cerró la app en este equipo: van al panel de Vitrina POS (2.7g). */
    private suspend fun sendCrashReports() {
        val list = com.vitrinapos.data.CrashLog.pending()
        if (list.isEmpty()) return
        runCatching { send("POST", "/v1/errores", json.encodeToString(kotlinx.serialization.builtins.ListSerializer(AppErrorReport.serializer()), list)) }
            .onSuccess { com.vitrinapos.data.CrashLog.clear() }
    }

    // ---------- RemoteGateway ----------

    override suspend fun execute(op: Op, opId: String): JsonElement {
        val body = json.encodeToString(OpRequest.serializer(), OpRequest(opId, op))
        val resp = try {
            checkLink()
            try {
                json.decodeFromString(ApiResponse.serializer(), send("POST", "/v1/operaciones", body))
            } catch (e: HttpStatusException) {
                if (e.code == 401 && e.message?.contains("PIN") == true && renewUser())
                    json.decodeFromString(ApiResponse.serializer(), send("POST", "/v1/operaciones", body))
                else throw e
            }
        } catch (e: HttpStatusException) {
            when {
                e.code == 401 && e.message?.contains("PIN") == true -> { userToken = null; _needPin.tryEmit(e.message ?: "") }
                e.code == 401 -> _status.value = NetStatus(LinkState.REVOKED, e.message ?: "Este equipo ya no tiene acceso")
                // Versión vieja: no se cobró. La pantalla lo explica y ofrece actualizar (el carrito se queda).
                e.code == com.vitrinapos.data.MinVersion.CODE -> {
                    val msg = e.message ?: com.vitrinapos.data.MinVersion.blockedText()
                    _mustUpdate.value = msg
                    throw com.vitrinapos.data.MustUpdateException(msg)
                }
            }
            throw e
        } catch (e: IOException) {
            markOffline()
            val maybe = e is MaybeDeliveredException
            throw OfflineException(
                if (maybe) "Se cortó el internet mientras se guardaba. Si el cambio llegó a la nube, aparecerá cuando vuelva la conexión."
                else "Sin internet: esto necesita conexión con la nube. Ventas, clientes, productos y caja sí se guardan aquí y se envían solos; esto, cuando vuelva el internet.",
                maybeApplied = maybe,
            )
        }
        if (_mustUpdate.value != null) _mustUpdate.value = null
        runCatching { pull() }
        return resp.result
    }

    /** Una operación a nombre de otra persona que puso su PIN aquí (ponchar sin entrar a la app). */
    override suspend fun executeAs(userId: Long, pin: String, op: Op, opId: String): JsonElement {
        val body = json.encodeToString(OpRequest.serializer(), OpRequest(opId, op))
        val resp = try {
            checkLink()
            val t = json.decodeFromString(UserTokenResponse.serializer(),
                send("POST", "/v1/sesion/usuario", json.encodeToString(UserLoginRequest.serializer(), UserLoginRequest(userId, pin))))
            json.decodeFromString(ApiResponse.serializer(), send("POST", "/v1/operaciones", body, asUser = t.token))
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            markOffline()
            throw OfflineException("Sin internet: para ponchar desde aquí hace falta conexión con la nube. Inténtalo cuando vuelva el internet.",
                maybeApplied = e is MaybeDeliveredException)
        }
        runCatching { pull() }
        return resp.result
    }

    override suspend fun history(q: HistoryQuery): List<Change> {
        val params = listOfNotNull(q.before?.let { "antes=$it" }, "limite=${q.limit}", q.saleId?.let { "venta=$it" }, q.number?.let { "numero=$it" }, q.clientId?.let { "cliente=$it" })
        return try {
            checkLink()
            get("/v1/historial?" + params.joinToString("&"), ApiResponse.serializer(), timeoutMs = 30_000).changes
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            throw OfflineException("Sin conexión con la nube: las ventas anteriores se ven con internet.")
        }
    }

    override suspend fun uploadImage(name: String, file: File) {
        try {
            checkLink()
            val token = ensureDeviceToken()
            exchange("PUT", "/v1/fotos/" + enc(name), withContext(repo.platform.io) { file.readBytes() }, "image/jpeg", token, null, 60_000)
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            throw OfflineException("Sin conexión con la nube: no se pudo enviar la foto.")
        }
    }

    override suspend fun downloadImage(name: String): ByteArray? = try {
        checkLink()
        val token = ensureDeviceToken()
        withContext(repo.platform.io) { http(baseUrl, "GET", "/v1/fotos/" + enc(File(name).name), null, null, token, null, 30_000) }
    } catch (e: HttpStatusException) {
        if (e.code == 404) null else throw e
    } catch (e: IOException) {
        throw OfflineException("Sin internet: el documento se ve cuando vuelva la conexión.")
    }

    /** Fotos elegidas sin conexión: se suben al volver la red. */
    private suspend fun flushPhotos() {
        for (name in repo.pendingPhotos()) {
            val f = repo.imageFile(name)
            if (f == null) { repo.photoSent(name); continue }
            val token = ensureDeviceToken()
            try {
                exchange("PUT", "/v1/fotos/" + enc(name), withContext(repo.platform.io) { f.readBytes() }, "image/jpeg", token, null, 60_000)
            } catch (e: HttpStatusException) {
                // Un archivo que la nube no acepta (no es foto ni PDF, o pesa demasiado) no tranca las fotos que vienen detrás.
                if (e.code != 400 && e.code != 413 && e.code != 415) throw e
            }
            repo.photoSent(name)
        }
    }

    /** Envía las ventas hechas sin conexión, en orden. */
    suspend fun flushOutbox() = flushLock.withLock {
        repo.sendOutbox { opId, op ->
            val body = json.encodeToString(OpRequest.serializer(), OpRequest(opId, op))
            val resp = try {
                json.decodeFromString(ApiResponse.serializer(), send("POST", "/v1/operaciones", body))
            } catch (e: HttpStatusException) {
                // La sesión de la persona venció mientras no había internet: se renueva con su PIN y se envía igual.
                if (e.code == 401 && e.message?.contains("PIN") == true && renewUser())
                    json.decodeFromString(ApiResponse.serializer(), send("POST", "/v1/operaciones", body))
                else throw e
            }
            resp.result to resp.orphanEncf
        }
    }

    /** Cambios en la cola con la red funcionando: se envían ya (y se trae lo que la nube hizo con ellos). */
    override fun sendPending() {
        if (netDown) { wake.trySend(Unit); return }
        scope.launch { runCatching { flushOrHold(); pull() } }
    }

    // ---------- Equipos ----------

    suspend fun devices(): List<Device> = get("/v1/equipos", ListSerializer(Device.serializer()))

    /** Dirección pública de las reservas en línea (https://reservas.… o https://api…/reservas). */
    suspend fun bookingBase(): String = get("/v1/reservas-base", kotlinx.serialization.builtins.MapSerializer(String.serializer(), String.serializer()))["url"].orEmpty()
        .ifBlank { baseUrl.trimEnd('/') + "/reservas" }

    /** Catálogo en línea: "Cómo le va a tu catálogo" (visitas, toques a WhatsApp, los que fueron a pedir y lo más visto). */
    suspend fun catalogStats(): com.vitrinapos.data.CatalogStats =
        get("/v1/catalogo/estadisticas", com.vitrinapos.data.CatalogStats.serializer(), timeoutMs = 8_000, watch = false)

    /** Pide a la nube la llave de los enlaces del taller (la crea una sola vez; llega a los equipos con la configuración). */
    suspend fun ensureRepairKey() { send("POST", "/v1/taller/enlace", "{}", timeoutMs = 8_000, watch = false) }

    // ---------- Pantalla para clientes (todos los negocios que venden productos) ----------

    /** El código de la TV: [create] lo da si no hay (y [renew] lo cambia: el anterior deja de servir). */
    suspend fun tvLink(create: Boolean = false, renew: Boolean = false): com.vitrinapos.data.CustomerTv.Link =
        if (!create) get("/v1/tv/enlace", com.vitrinapos.data.CustomerTv.Link.serializer())
        else json.decodeFromString(com.vitrinapos.data.CustomerTv.Link.serializer(), send("POST", "/v1/tv/enlace", "{\"renew\":$renew}"))

    /** Apaga la pantalla: el código y el enlace dejan de servir. */
    suspend fun tvOff() { send("POST", "/v1/tv/enlace/apagar", "{}") }

    suspend fun tvRemove(file: String) { send("POST", "/v1/tv/medios/" + enc(file) + "/quitar", "{}") }

    /** La compra que se está cobrando (o el turno): corto y sin esperar mucho; si falla, no pasa nada. */
    suspend fun tvLive(r: com.vitrinapos.data.CustomerTv.LiveReq): com.vitrinapos.data.CustomerTv.LiveReply =
        json.decodeFromString(com.vitrinapos.data.CustomerTv.LiveReply.serializer(),
            send("POST", "/v1/tv/vivo", json.encodeToString(com.vitrinapos.data.CustomerTv.LiveReq.serializer(), r), timeoutMs = 5_000, watch = false))

    /** Sube un video o una foto de la pantalla por partes, diciendo cuánto va (0 a 1). */
    suspend fun tvUpload(file: File, progress: (Float) -> Unit): com.vitrinapos.data.CustomerTv.Uploaded {
        val token = ensureDeviceToken()
        val user = userHeader()
        return withContext(repo.platform.io) {
            val c = URL(baseUrl.trimEnd('/') + "/v1/tv/medios").also { requireSecure(it) }.openConnection() as HttpURLConnection
            try {
                val total = file.length()
                c.requestMethod = "PUT"
                c.connectTimeout = 10_000
                c.readTimeout = 120_000
                c.doOutput = true
                c.setFixedLengthStreamingMode(total)
                c.setRequestProperty("Content-Type", "application/octet-stream")
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("User-Agent", "VitrinaPOS/${AppInfo.VERSION}")
                c.setRequestProperty("Authorization", "Bearer $token")
                user?.let { c.setRequestProperty("X-Usuario", it) }
                c.outputStream.use { out ->
                    file.inputStream().use { inp ->
                        val buf = ByteArray(1 shl 16)
                        var sent = 0L
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sent += n
                            progress((sent.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    }
                }
                val code = c.responseCode
                if (code in 200..299) return@withContext json.decodeFromString(com.vitrinapos.data.CustomerTv.Uploaded.serializer(), c.inputStream.use { String(it.readBytes()) })
                val err = runCatching { c.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
                throw HttpStatusException(code, runCatching { json.decodeFromString(ErrorBody.serializer(), err).error }.getOrNull() ?: "La nube respondió $code")
            } finally { c.disconnect() }
        }
    }

    /** Plan, montos, formas de pago y pagos del negocio (2.8). */
    suspend fun billing(): BillingView = get("/v1/cobro", BillingView.serializer()).also { notePlan(it.entitlements) }

    /** Pago por transferencia con la foto del comprobante: queda en revisión. */
    /** Pagar el plan en línea (tarjeta o PayPal): devuelve la página que se abre en el navegador. */
    suspend fun payPlanOnline(months: Int, method: String): PlanPayStart =
        json.decodeFromString(PlanPayStart.serializer(), send("POST", "/v1/cobro/en-linea", json.encodeToString(PlanPayRequest.serializer(), PlanPayRequest(months, method)), timeoutMs = 30_000))

    /** Cambiar de plan: los planes de su tipo con la cotización de cada período y cómo puede pagar. */
    suspend fun planChanges(): PlanChangeView = get("/v1/cobro/planes", PlanChangeView.serializer())

    /** Lo que cuesta hoy cambiar a [plan] por [months] meses (se pide otra vez antes de pagar). */
    suspend fun quotePlan(plan: String, months: Int): PlanQuote =
        json.decodeFromString(PlanQuote.serializer(), send("POST", "/v1/cobro/cotizar", json.encodeToString(PlanChangeRequest.serializer(), PlanChangeRequest(plan, months)), timeoutMs = 30_000))

    /** Cambia de plan: ya (prueba o crédito que alcanza), programado (bajar) o empezando el pago (tarjeta, PayPal o transferencia). */
    suspend fun changePlan(r: PlanChangeRequest): PlanChangeResult =
        json.decodeFromString(PlanChangeResult.serializer(), send("POST", "/v1/cobro/cambiar", json.encodeToString(PlanChangeRequest.serializer(), r), timeoutMs = 60_000))
            .also { notePlan(it.entitlements) }

    /** Cancela la bajada de plan programada. */
    suspend fun cancelPlanChange(): Entitlements =
        json.decodeFromString(Entitlements.serializer(), send("POST", "/v1/cobro/cambio/cancelar", "{}", timeoutMs = 30_000)).also { notePlan(it) }

    /** Enciende o apaga la renovación automática con la tarjeta guardada (Cobros 2). */
    suspend fun setAutoRenew(on: Boolean): BillingView =
        json.decodeFromString(BillingView.serializer(), send("POST", "/v1/cobro/auto", json.encodeToString(AutoRenewSwitch.serializer(), AutoRenewSwitch(on)), timeoutMs = 30_000))

    /** Quita la tarjeta guardada (se borra la clave del banco). */
    suspend fun removeSavedCard(): BillingView = json.decodeFromString(BillingView.serializer(), send("POST", "/v1/cobro/tarjeta/quitar", "{}", timeoutMs = 30_000))

    /** Abre la página para guardar otra tarjeta (sin cobrar, si el banco lo permite). */
    suspend fun changeSavedCard(): PlanPayStart = json.decodeFromString(PlanPayStart.serializer(), send("POST", "/v1/cobro/tarjeta", "{}", timeoutMs = 30_000))

    /** La foto del comprobante de un pago por transferencia de este negocio. */
    suspend fun paymentReceipt(id: Long): ByteArray {
        val token = ensureDeviceToken()
        return withContext(repo.platform.io) { http(baseUrl, "GET", "/v1/cobro/$id/comprobante", null, null, token, userHeader(), 30_000) }
    }

    suspend fun payByTransfer(r: TransferRequest): PaymentInfo =
        json.decodeFromString(PaymentInfo.serializer(), send("POST", "/v1/cobro/transferencia", json.encodeToString(TransferRequest.serializer(), r), timeoutMs = 60_000))

    suspend fun revokeDevice(id: String) { send("POST", "/v1/equipos/${enc(id)}/quitar", "{}") }

    /** Cambia la sucursal de un equipo del negocio (el dueño o un administrador). */
    suspend fun setDeviceBranch(deviceId: String, branchId: Long) {
        send("POST", "/v1/equipos/${enc(deviceId)}/sucursal", json.encodeToString(DeviceBranchRequest.serializer(), DeviceBranchRequest(branchId)))
        // Si es este equipo, se toma la sucursal nueva de una vez.
        if (deviceId == this.deviceId) { tokenLock.withLock { deviceToken = null }; ensureDeviceToken() }
    }

    // ---------- Empleados con su propio correo ----------

    /** Accesos por correo de los usuarios del negocio. */
    suspend fun members(): List<MemberInfo> = get("/v1/miembros", ListSerializer(MemberInfo.serializer()))

    /** Invita a un usuario del negocio con su correo (le llega un código). */
    suspend fun inviteMember(userId: Long, email: String): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/miembros/invitar", json.encodeToString(InviteRequest.serializer(), InviteRequest(userId, email.trim()))))

    /** Quita el acceso por correo de un usuario (y de sus celulares). */
    suspend fun revokeMember(userId: Long) { send("POST", "/v1/miembros/$userId/quitar", "{}") }

    // ---------- Facturación electrónica en la nube (2.4) ----------

    /** Sube el certificado digital a la nube (solo quien maneja la facturación). Devuelve el aviso de la nube. */
    suspend fun uploadCertificate(p12: ByteArray, password: String): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/fiscal/certificado",
            json.encodeToString(CertUpload.serializer(), CertUpload(java.util.Base64.getEncoder().encodeToString(p12), password)), timeoutMs = 30_000))

    /** Quita el certificado de la nube (y, con él, las copias de los equipos). */
    suspend fun removeCertificate() { send("POST", "/v1/fiscal/certificado/quitar", "{}") }

    /** Copia del certificado para firmar sin internet (si el administrador lo permite). */
    suspend fun certificateCopy(): ByteArray =
        java.util.Base64.getDecoder().decode(get("/v1/fiscal/certificado/copia", CertCopyData.serializer()).data)

    // ---------- Cobros en línea ----------

    /** Conecta (o cambia las claves de) Azul o CardNET. */
    suspend fun savePayAccount(provider: String, env: String, fields: Map<String, String>): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/cobros/cuenta", json.encodeToString(PayAccountReq.serializer(), PayAccountReq(provider, env, fields)), timeoutMs = 30_000))

    suspend fun removePayAccount(provider: String): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/cobros/cuenta/quitar", json.encodeToString(PayProviderReq.serializer(), PayProviderReq(provider))))

    /** La nube crea un enlace de pago y devuelve su dirección. */
    suspend fun createPayLink(r: PayLinkReq): PayLinkMade =
        json.decodeFromString(PayLinkMade.serializer(), send("POST", "/v1/cobros/enlace", json.encodeToString(PayLinkReq.serializer(), r), timeoutMs = 30_000))

    /** Membresía que se cobra sola: la nube prepara el enlace para que el cliente guarde su tarjeta (vale 7 días). */
    suspend fun autoPayLink(kind: String, memberId: Long): AutoPayLinkMade =
        json.decodeFromString(AutoPayLinkMade.serializer(), send("POST", "/v1/cobros/membresia/enlace", json.encodeToString(AutoPayLinkReq.serializer(), AutoPayLinkReq(kind, memberId)), timeoutMs = 30_000))

    /** Quita la tarjeta guardada de una membresía: se borra en la nube y en el banco. */
    suspend fun autoPayRemove(id: Long): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/cobros/membresia/quitar", json.encodeToString(AutoPayIdReq.serializer(), AutoPayIdReq(id)), timeoutMs = 30_000))

    // ---------- WhatsApp automático ----------

    suspend fun waStatus(): WaStatus = get("/v1/whatsapp", WaStatus.serializer(), watch = false, timeoutMs = 30_000)

    suspend fun waSave(r: WaAccountReq): WaStatus =
        json.decodeFromString(WaStatus.serializer(), send("POST", "/v1/whatsapp/cuenta", json.encodeToString(WaAccountReq.serializer(), r), timeoutMs = 40_000))

    suspend fun waRemove(): WaStatus = json.decodeFromString(WaStatus.serializer(), send("POST", "/v1/whatsapp/quitar", "{}"))

    suspend fun waTest(to: String): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/whatsapp/probar", json.encodeToString(WaTestReq.serializer(), WaTestReq(to)), timeoutMs = 40_000))

    suspend fun waCreateTemplates(): WaStatus = json.decodeFromString(WaStatus.serializer(), send("POST", "/v1/whatsapp/plantillas/crear", "{}", timeoutMs = 60_000))

    suspend fun waRefreshTemplates(): WaStatus = json.decodeFromString(WaStatus.serializer(), send("POST", "/v1/whatsapp/plantillas/revisar", "{}", timeoutMs = 40_000))

    suspend fun waTemplate(key: String, on: Boolean): WaStatus =
        json.decodeFromString(WaStatus.serializer(), send("POST", "/v1/whatsapp/plantilla", json.encodeToString(WaTemplateReq.serializer(), WaTemplateReq(key, on))))

    /** "Recordar" (uno o "a los N"): la nube manda por WhatsApp automático a los que puede. */
    suspend fun waRemind(ids: List<Long>): WaRemindReply =
        json.decodeFromString(WaRemindReply.serializer(), send("POST", "/v1/whatsapp/recordar", json.encodeToString(WaRemindReq.serializer(), WaRemindReq(ids)), timeoutMs = 60_000))

    /** Masajes (93): cómo van los recordatorios por WhatsApp de las citas que empiezan entre [from] y [to] (enviado, leído…). */
    suspend fun waAppts(from: Long, to: Long): WaApptReply = get("/v1/whatsapp/citas?desde=$from&hasta=$to", WaApptReply.serializer(), watch = false, timeoutMs = 20_000)

    /** Mejoras de fiados (90): responder un mensaje de un cliente por WhatsApp automático (dentro de las 24 horas). */
    suspend fun waReply(msgId: Long, text: String): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/whatsapp/responder", json.encodeToString(WaReplyReq.serializer(), WaReplyReq(msgId, text)), timeoutMs = 40_000))

    /** Tasa del dólar: la lectura más nueva (para "Sola cada día" en PayPal Business). */
    suspend fun dollarRate(): DollarRateInfo = get("/v1/cobros/tasa", DollarRateInfo.serializer(), watch = false, timeoutMs = 15_000)

    /** La nube prueba las claves con el proveedor. */
    suspend fun testPayAccount(provider: String): Message =
        json.decodeFromString(Message.serializer(), send("POST", "/v1/cobros/cuenta/probar", json.encodeToString(PayProviderReq.serializer(), PayProviderReq(provider)), timeoutMs = 40_000))

    /** La nube pide un token a la DGII con el certificado. */
    suspend fun testDgii(): Message = json.decodeFromString(Message.serializer(), send("POST", "/v1/fiscal/probar", "{}", timeoutMs = 60_000))

    /** Revisión previa del asistente DGII, hecha en la nube con los esquemas oficiales. */
    suspend fun certReview(): List<com.vitrinapos.data.CertWizard.Check> =
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(com.vitrinapos.data.CertWizard.Check.serializer()),
            send("POST", "/v1/fiscal/revision", "{}", timeoutMs = 60_000))

    /** Sube el Excel del set de pruebas de la DGII; la nube revisa cada caso. */
    suspend fun certTestUpload(name: String, bytes: ByteArray): com.vitrinapos.data.CertTestSet? =
        json.decodeFromString(CertTestReply.serializer(), send("POST", "/v1/fiscal/pruebas/archivo",
            json.encodeToString(CertTestUpload.serializer(), CertTestUpload(name, java.util.Base64.getEncoder().encodeToString(bytes))), timeoutMs = 90_000)).set

    /** Cómo va el set de pruebas ("ecf" o "acecf"). */
    suspend fun certTestState(kind: String): com.vitrinapos.data.CertTestSet? = get("/v1/fiscal/pruebas/$kind", CertTestReply.serializer(), watch = false).set

    /** Envía el set ("pendientes", "todo" o "consultar"); la nube lo hace en segundo plano. */
    suspend fun certTestSend(kind: String, mode: String): com.vitrinapos.data.CertTestSet? =
        json.decodeFromString(CertTestReply.serializer(), send("POST", "/v1/fiscal/pruebas/$kind/enviar", json.encodeToString(CertTestSend.serializer(), CertTestSend(mode)))).set

    /** ZIP con los E32 menores de RD$250 mil firmados (para subirlos en el portal). */
    suspend fun certTestE32(): ByteArray = java.util.Base64.getDecoder().decode(get("/v1/fiscal/pruebas-e32", CertCopyData.serializer(), timeoutMs = 60_000).data)

    /** Vuelve a intentar la entrega de una e-CF al cliente. */
    suspend fun retryDelivery(id: Long) { send("POST", "/v1/fiscal/reentregar/$id", "{}") }

    /** Vuelve a enviar a la DGII un comprobante con error. */
    suspend fun retryEcf(id: Long) { send("POST", "/v1/fiscal/reintentar/$id", "{}") }

    /** "Cerrar sesión de la cuenta": este equipo se da de baja en la nube (deja de contar en el plan). */
    suspend fun leave() { send("POST", "/v1/sesion/salir", "{}") }

    // ---------- Catálogo Vitrina (Escanear y crear) ----------
    // Cortos y sin la revisión de la red (la pantalla nunca espera más de ~2 s): si no hay internet, se escribe a mano.

    override suspend fun catalogLookup(codes: List<String>): List<com.vitrinapos.data.CatalogItem> {
        if (netDown) throw IOException("Sin conexión con la nube")
        val body = json.encodeToString(com.vitrinapos.data.CatalogLookupReq.serializer(), com.vitrinapos.data.CatalogLookupReq(codes))
        return json.decodeFromString(com.vitrinapos.data.CatalogItems.serializer(), send("POST", "/v1/catalogo/codigos", body, timeoutMs = 2_500, watch = false)).items
    }

    override suspend fun catalogSearch(text: String): List<com.vitrinapos.data.CatalogItem> {
        if (netDown) throw IOException("Sin conexión con la nube")
        return json.decodeFromString(com.vitrinapos.data.CatalogItems.serializer(), send("GET", "/v1/catalogo/nombres?q=" + enc(text.take(60)), null, timeoutMs = 2_000, watch = false)).items
    }

    override suspend fun catalogPhoto(name: String): ByteArray? = try {
        val token = ensureDeviceToken()
        withContext(repo.platform.io) { http(baseUrl, "GET", "/v1/catalogo/fotos/" + enc(File(name).name), null, null, token, null, 6_000) }
    } catch (e: HttpStatusException) { if (e.code == 404) null else throw e }

    companion object {
        val json = Json(Op.json) { explicitNulls = false }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** Cada cuánto se revisa la red mientras una llamada tarda en responder. */
        const val WATCH_MS = 1_500L
        /** Espera máxima de la revisión rápida de la red. */
        const val PROBE_MS = 2_500
        /** Espera máxima para encontrar la dirección del servidor. */
        const val DNS_MS = 4_000L

        /** Cuánto se queda el aviso verde "¡Pago recibido!" en Inicio (también se quita al tocarlo). */
        const val PAID_NOTICE_MS = 10 * 60_000L

        /**
         * ¿Se acaba de pagar? El plan pasó a "al día" con una fecha pagada más tarde, y antes se veía un aviso: vencido, en
         * días de gracia, o la prueba o lo pagado a 7 días o menos de terminar, o suspendido por falta de pago (el pago lo
         * reactiva). Cambiar de plan, sumar módulos o que el panel lo reactive sin pago no cuenta.
         */
        fun paidJustNow(old: Entitlements, new: Entitlements, now: Long): Boolean {
            if (new.state != "ACTIVE" || (new.until ?: 0) <= (old.until ?: 0)) return false
            return when (old.state) {
                "GRACE", "READ_ONLY" -> true
                "SUSPENDED" -> old.suspendedReason == "pago"
                "TRIAL", "ACTIVE" -> (old.until ?: Long.MAX_VALUE) - now <= 7 * 86_400_000L
                else -> false
            }
        }

        private val dns = Executors.newCachedThreadPool { r -> Thread(r, "vitrina-dns").apply { isDaemon = true } }

        /** Busca la dirección de [host] sin esperar más de [timeoutMs] (sin internet, el sistema puede tardar medio minuto). */
        fun resolve(host: String, timeoutMs: Long): InetAddress {
            val f = dns.submit<InetAddress> { InetAddress.getByName(host) }
            return try {
                f.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                f.cancel(true)
                throw UnknownHostException("No se encontró la nube (sin internet)")
            } catch (e: ExecutionException) {
                throw (e.cause as? IOException) ?: IOException(e.cause)
            }
        }

        /**
         * Una llamada HTTP(S). Los errores del servidor llegan como [HttpStatusException] con su mensaje en español;
         * sin red, como IOException.
         */
        /**
         * Seguridad (fase 2): con la nube solo por https (lo que viaja va cifrado y se comprueba que es el servidor de verdad).
         * http solo con un servidor en este equipo o en la red del local (pruebas, servidor propio dentro del negocio).
         */
        fun requireSecure(url: URL) {
            if (url.protocol.equals("https", true)) return
            val h = url.host.lowercase()
            val local = h == "localhost" || h.endsWith(".local") || h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.") ||
                Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(h) || h == "::1" || h == "[::1]"
            if (!local) throw IOException("La dirección de la nube tiene que empezar con https://")
        }

        fun http(base: String, method: String, path: String, body: ByteArray?, contentType: String?, token: String?, user: String?, timeoutMs: Int, watch: Watch? = null): ByteArray {
            val url = URL(base.trimEnd('/') + path)
            requireSecure(url)
            // Sin internet, buscar el nombre del servidor puede tardar mucho más que la espera de conexión: se acota.
            resolve(url.host, minOf(DNS_MS, timeoutMs.toLong()))
            val c = url.openConnection() as HttpURLConnection
            watch?.conn = c
            // Desde que se pide la respuesta, la petición ya pudo llegar a la nube (2.7b).
            var asked = false
            try {
                c.requestMethod = method
                c.connectTimeout = minOf(5_000, timeoutMs)
                c.readTimeout = timeoutMs
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("User-Agent", "VitrinaPOS/${AppInfo.VERSION}")
                token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
                user?.let { c.setRequestProperty("X-Usuario", it) }
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", contentType ?: "application/json")
                    // En "streaming" Java pierde el mensaje de las respuestas 401: solo se usa para archivos grandes.
                    if (body.size > 4_000_000) c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                }
                asked = true
                watch?.asked = true
                val code = c.responseCode
                // El pase del segundo paso (si la nube lo manda, también junto a un error como el límite de equipos).
                c.getHeaderField(SecondStep.HEADER)?.takeIf { it.isNotBlank() }?.let { StepTickets.received.set(it) }
                if (code in 200..299) return c.inputStream.use { it.readBytes() }
                val err = runCatching { c.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
                val body = runCatching { json.decodeFromString(ErrorBody.serializer(), err) }.getOrNull()
                throw HttpStatusException(code, body?.error ?: "La nube respondió $code", body?.code, body?.method, body?.email)
            } catch (e: HttpStatusException) {
                throw e
            } catch (e: IOException) {
                if (asked && method != "GET") throw MaybeDeliveredException(if (e is SocketTimeoutException) "La nube no respondió a tiempo" else "Se cortó la conexión con la nube")
                throw if (e is SocketTimeoutException) IOException("La nube no responde") else e
            } finally {
                c.disconnect()
            }
        }

        private fun <T> post(base: String, path: String, body: String, s: KSerializer<T>, token: String? = null): T =
            json.decodeFromString(s, String(http(base, "POST", path, body.toByteArray(), "application/json", token, null, 30_000)))

        // ---------- Sin sesión (crear cuenta, entrar, contraseña) ----------

        /** Planes que se ofrecen al crear la cuenta (con los días de prueba). */
        fun plans(base: String): PublicPlans =
            json.decodeFromString(PublicPlans.serializer(), String(http(base, "GET", "/v1/planes", null, null, null, null, 15_000)))

        /** Versión mínima obligatoria (pedido público y liviano): la usan los equipos sin nube. */
        fun minVersion(base: String): MinVersionInfo =
            json.decodeFromString(MinVersionInfo.serializer(), String(http(base, "GET", "/v1/version-minima", null, null, null, null, 10_000)))

        /** Temporadas (diseños de fechas especiales): pedido público y liviano, lo piden todos los equipos con internet. */
        fun seasons(base: String): com.vitrinapos.data.SeasonsResponse =
            json.decodeFromString(com.vitrinapos.data.SeasonsResponse.serializer(), String(http(base, "GET", "/v1/temporadas", null, null, null, null, 10_000)))

        /** La imagen del adorno propio de una temporada (PNG pequeño). [path]: la que dice la temporada ("/v1/temporadas/3/imagen?h=…"). */
        fun seasonImage(base: String, path: String): ByteArray {
            require(path.startsWith("/v1/temporadas/")) { "Dirección no válida" }
            return http(base, "GET", path, null, null, null, null, 15_000)
        }

        fun signup(base: String, r: SignupRequest): DeviceCredentials =
            post(base, "/v1/cuentas", json.encodeToString(SignupRequest.serializer(), r), DeviceCredentials.serializer())

        fun login(base: String, r: LoginRequest): DeviceCredentials =
            StepTickets.with(r.email) { t -> post(base, "/v1/sesion/equipo", json.encodeToString(LoginRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), DeviceCredentials.serializer()) }

        fun ownerLogin(base: String, r: OwnerLoginRequest): OwnerTokenResponse =
            StepTickets.with(r.email) { t -> post(base, "/v1/sesion/dueno", json.encodeToString(OwnerLoginRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), OwnerTokenResponse.serializer()) }

        /**
         * Solo el segundo paso, sin hacer nada más (antes de "Cambiar de negocio", que primero cierra la sesión de este):
         * sin la verificación encendida contesta enseguida; con ella, pide el código como al entrar. Un servidor anterior no
         * lo tiene (404): no pide nada.
         */
        fun verifyOwner(base: String, r: AccountRequest) {
            try {
                StepTickets.with(r.email) { t -> post(base, "/v1/sesion/verificar", json.encodeToString(AccountRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), Message.serializer()) }
            } catch (e: HttpStatusException) { if (e.code != 404) throw e }
        }

        /** Los negocios de la cuenta (para elegir con cuál trabajar en este equipo). */
        fun businesses(base: String, email: String, password: String): List<BusinessChoice> =
            post(base, "/v1/sesion/negocios", json.encodeToString(AccountRequest.serializer(), AccountRequest(email.trim(), password)), ListSerializer(BusinessChoice.serializer()))

        /** Sucursales de un negocio (para elegir en cuál está este equipo antes de autorizarlo). */
        fun branches(base: String, email: String, password: String, businessId: Long): List<BranchInfo> =
            post(base, "/v1/sesion/sucursales", json.encodeToString(BranchesRequest.serializer(), BranchesRequest(email.trim(), password, businessId)), ListSerializer(BranchInfo.serializer()))

        /** "Quitar un equipo" al entrar: los equipos del negocio (solo si la cuenta es su dueña). */
        fun loginDevices(base: String, r: LoginDevicesRequest): List<LoginDevice> =
            StepTickets.with(r.email) { t -> post(base, "/v1/sesion/equipos", json.encodeToString(LoginDevicesRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), ListSerializer(LoginDevice.serializer())) }

        /** Quita un equipo del negocio para que este pueda entrar. */
        fun removeLoginDevice(base: String, r: RemoveLoginDeviceRequest): Message =
            StepTickets.with(r.email) { t -> post(base, "/v1/sesion/equipos/quitar", json.encodeToString(RemoveLoginDeviceRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), Message.serializer()) }

        /** El empleado activa su invitación; este equipo queda autorizado (solo para él). */
        fun acceptInvite(base: String, r: AcceptInviteRequest): DeviceCredentials =
            StepTickets.with(r.email) { t -> post(base, "/v1/invitaciones/aceptar", json.encodeToString(AcceptInviteRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), DeviceCredentials.serializer()) }

        /** Otro negocio con la misma cuenta; este equipo queda autorizado en él. */
        fun newBusiness(base: String, r: NewBusinessRequest): DeviceCredentials =
            StepTickets.with(r.email) { t -> post(base, "/v1/negocios", json.encodeToString(NewBusinessRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), DeviceCredentials.serializer()) }

        fun forgotPassword(base: String, email: String): Message =
            post(base, "/v1/contrasena/olvide", json.encodeToString(ForgotRequest.serializer(), ForgotRequest(email)), Message.serializer())

        fun resetPassword(base: String, r: ResetRequest): Message =
            post(base, "/v1/contrasena/restablecer", json.encodeToString(ResetRequest.serializer(), r), Message.serializer())

        fun changePassword(base: String, r: ChangePasswordRequest): Message =
            StepTickets.with(r.email) { t -> post(base, "/v1/contrasena/cambiar", json.encodeToString(ChangePasswordRequest.serializer(), r.copy(ticket = r.ticket.ifEmpty { t })), Message.serializer()) }

        /** Sube la base de un equipo a un negocio recién creado ("Pasar mis datos a la nube"). */
        fun uploadDatabase(base: String, ownerToken: String, file: File): Message =
            json.decodeFromString(Message.serializer(), String(http(base, "POST", "/v1/migrar", file.readBytes(), "application/octet-stream", ownerToken, null, 300_000)))

        /** Sube el certificado durante "Pasar mis datos a la nube" (con la sesión del dueño). */
        fun uploadCertificateAsOwner(base: String, ownerToken: String, p12: ByteArray, password: String): Message =
            post(base, "/v1/fiscal/certificado", json.encodeToString(CertUpload.serializer(), CertUpload(java.util.Base64.getEncoder().encodeToString(p12), password)),
                Message.serializer(), ownerToken)

        /** Sube una foto con la ficha de un equipo recién autorizado (durante "Pasar mis datos a la nube"). */
        fun uploadImageWith(base: String, deviceToken: String, file: File) {
            http(base, "PUT", "/v1/fotos/" + enc(file.name), file.readBytes(), "image/jpeg", deviceToken, null, 60_000)
        }

        fun deviceToken(base: String, creds: DeviceCredentials): TokenResponse =
            post(base, "/v1/sesion/ficha", json.encodeToString(TokenRequest.serializer(), TokenRequest(creds.deviceId, creds.deviceSecret)), TokenResponse.serializer())
    }
}

/**
 * El pase del segundo paso que mandó la nube después de un código bueno (vale 10 minutos y solo para esa cuenta: la nube
 * lo revisa). Se guarda solo en la memoria y por correo: al cerrar la app se olvida. Se manda en los pedidos que siguen
 * del mismo ingreso (elegir sucursal, quitar un equipo, entrar otra vez) para no volver a pedir el código.
 */
object StepTickets {
    private class Kept(val ticket: String, val until: Long)
    private val kept = java.util.concurrent.ConcurrentHashMap<String, Kept>()
    /** Lo que trajo la última respuesta en este hilo ([CloudClient.http] lo anota). */
    internal val received = ThreadLocal<String?>()

    private fun key(email: String) = email.trim().lowercase()

    fun ticketFor(email: String, now: Long = System.currentTimeMillis()): String = kept[key(email)]?.takeIf { now < it.until }?.ticket.orEmpty()

    fun keep(email: String, ticket: String, now: Long = System.currentTimeMillis()) { kept[key(email)] = Kept(ticket, now + 9 * 60_000L) }

    fun clear() = kept.clear()

    /** Hace el pedido de [email] con su pase (si hay) y guarda el que llegue en la respuesta, aunque sea un error. */
    internal fun <T> with(email: String, block: (String) -> T): T {
        received.remove()
        try { return block(ticketFor(email)) } finally { received.get()?.let { keep(email, it) }; received.remove() }
    }
}
