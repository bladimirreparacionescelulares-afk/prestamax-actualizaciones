package com.vitrinapos.net

import com.vitrinapos.data.KeepInQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.Orders
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Base64

enum class LinkState { CONNECTING, ONLINE, OFFLINE, REVOKED }

data class NetStatus(val state: LinkState, val message: String = "", val lastSync: Long = 0)

/** Equipo conectado a un principal: recibe sus datos y le envía los cambios. */
class SyncClient(
    private val repo: Repository,
    val host: String,
    val port: Int,
    private val key: ByteArray,
) : RemoteGateway {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + repo.platform.io)
    private val pullLock = Mutex()
    private val flushLock = Mutex()
    private var loop: Job? = null

    private val _status = MutableStateFlow(NetStatus(LinkState.CONNECTING))
    val status: StateFlow<NetStatus> = _status

    private var lastSeq: Long
        get() = repo.metaGet("lastSeq")?.toLongOrNull() ?: 0
        set(v) = repo.metaPut("lastSeq", v.toString())

    // ---------- La versión del principal ----------

    /** Lo que entiende el principal ([NET_LEVEL]), según su última respuesta (null = todavía no se sabe). */
    @Volatile private var principalLevel: Int? = repo.metaGet("principal.level")?.toIntOrNull()

    /** El nombre del principal (el que dio al unir este equipo). */
    private val principalName: String get() = repo.metaGet("serverName")?.takeIf { it.isNotBlank() } ?: host

    init { principalLevel?.let { showLevel(it) } }

    /** Cada respuesta dice qué entiende el principal: uno de antes no lo dice (0) y no entiende los pedidos. */
    private fun noteLevel(level: Int) {
        if (principalLevel != level) {
            principalLevel = level
            repo.metaPut("principal.level", level.toString())
        }
        showLevel(level)
    }

    private fun showLevel(level: Int) {
        val old = if (level < NET_LEVEL_ORDERS) principalName else null
        if (repo.oldPrincipal.value != old) repo.oldPrincipal.value = old
    }

    /**
     * El principal contestó que no pudo leer la operación (así responde uno de antes a un pedido, porque no lo conoce).
     * Si contesta al saludo, el acceso está bien: es que tiene una versión vieja.
     */
    /** Lo que entiende el principal ahora (lo pregunta); si no contesta, lo último que se supo. */
    private suspend fun principalLevelNow(): Int = runCatching { call(ApiRequest("ping")) }.getOrNull()?.level ?: principalLevel ?: NET_LEVEL

    private suspend fun principalIsOld(): Boolean {
        val hello = runCatching { call(ApiRequest("ping")) }.getOrNull() ?: return false
        return hello.level < NET_LEVEL_ORDERS
    }

    fun start() {
        // Nómina y cédulas en un equipo compartido (HrSync, nivel 44): al cambiar quién está en el equipo, se esconde lo que
        // ya no puede ver (también al abrir la app sin nadie) o se pide lo que le falta; y se cierra la sesión de quien salió.
        scope.launch {
            combine(repo.currentUser, repo.users) { u, all -> com.vitrinapos.data.HrPrivacy.level(u, all) }.distinctUntilChanged().collect {
                try { hideHr() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
                hrCatchUpLater()
            }
        }
        scope.launch { repo.currentUser.collect { u -> closeSession(keep = u?.id) } }
        loop = scope.launch {
            var backoff = 1_000L
            while (isActive) {
                try {
                    flushOutbox()
                    pull()
                    setOnline()
                    catchUpLater()
                    hrCatchUpLater()
                    flushPhotos()
                    backoff = 1_000L
                    // Espera cambios del principal (responde en cuanto hay algo nuevo, o a los 25 s).
                    while (isActive) {
                        val resp = call(ApiRequest("wait", since = lastSeq), timeoutMs = 35_000)
                        apply(resp)
                        setOnline()
                        hrCatchUpLater()
                        if (repo.pendingSales.value > 0) flushOutbox()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpStatusException) {
                    if (e.code == 401) {
                        _status.value = NetStatus(LinkState.REVOKED, "El equipo principal quitó el acceso a este equipo")
                        return@launch
                    }
                    _status.value = NetStatus(LinkState.OFFLINE, e.message ?: "Error del principal", _status.value.lastSync)
                } catch (e: Exception) {
                    _status.value = NetStatus(LinkState.OFFLINE, "Sin conexión con el equipo principal", _status.value.lastSync)
                    netDown = true
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(15_000)
            }
        }
    }

    fun stop() {
        loop?.cancel()
        scope.cancel()
        repo.oldPrincipal.value = null
    }

    private fun setOnline() {
        netDown = false
        _status.value = NetStatus(LinkState.ONLINE, "", Time.now())
    }

    /** La red falló (no un error del servidor): mientras no se reconecte, cobrar guarda la venta aquí sin esperar. */
    @Volatile private var netDown = false
    override val knownOffline: Boolean get() = netDown

    /** Envía una solicitud cifrada al principal. */
    private suspend fun call(req: ApiRequest, timeoutMs: Int = 15_000): ApiResponse = withContext(repo.platform.io) {
        // Cada pedido dice lo que entiende este equipo y lleva la sesión de quien está (el principal filtra con ella).
        val sent = req.copy(level = NET_LEVEL, session = req.session.ifBlank { sessionToken() })
        val body = Crypto.seal(key, json.encodeToString(ApiRequest.serializer(), sent).toByteArray())
        val raw = try {
            MiniHttpClient.post(host, port, "/api", body, mapOf("X-Device" to repo.deviceId), timeoutMs)
        } catch (e: SocketTimeoutException) {
            throw IOException("El equipo principal no responde")
        }
        val resp = json.decodeFromString(ApiResponse.serializer(), String(Crypto.open(key, raw)))
        noteLevel(resp.level)
        if (!resp.ok) throw HttpStatusException(resp.code.takeIf { it > 0 } ?: 500, resp.error)
        resp
    }

    /** Trae todos los cambios pendientes. */
    suspend fun pull() {
        // Desde cero: sin el historial viejo; se pide al abrirlo (2.7f).
        var recent = lastSeq == 0L
        while (true) {
            if (lastSeq == 0L) recent = true
            val resp = call(ApiRequest("changes", since = lastSeq, recent = recent))
            apply(resp)
            if (!resp.more) break
        }
        // Lo copió todo desde cero con esta versión: ya tiene todas sus tablas y columnas.
        if (recent) SchemaSync.done(repo)
    }

    /**
     * Ponerse al día al actualizar la app ([SchemaSync]): pide de nuevo al principal, desde el inicio, solo las tablas que
     * la versión anterior no guardaba (o guardaba sin sus columnas nuevas). Un principal anterior al nivel
     * [NET_LEVEL_RESYNC] no sabe dar tablas sueltas y manda todo desde el inicio (sin el historial viejo): pesa más, pero
     * queda igual de bien. Devuelve cuántas filas llegaron.
     */
    suspend fun catchUpSchema(): Int = SchemaSync.catchUp(repo, lastSeq, pullLock, { HrSync.incoming(repo, it) }) { tables, from ->
        call(ApiRequest("changes", since = from, recent = true, tables = tables), timeoutMs = 30_000)
    }

    @Volatile private var schemaJob: Job? = null
    @Volatile private var schemaDone = false

    /** Se pone al día aparte (no detiene los cambios en vivo); si falla, lo repite al volver a conectarse. */
    private fun catchUpLater() {
        if (schemaDone || schemaJob?.isActive == true) return
        schemaJob = scope.launch {
            try { catchUpSchema(); schemaDone = true } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    private suspend fun apply(resp: ApiResponse) = pullLock.withLock {
        val epoch = repo.metaGet("epoch")
        if (resp.epoch.isNotBlank() && epoch != resp.epoch) {
            // El principal es otro o restauró un respaldo: se copian sus datos desde cero.
            withContext(repo.platform.io) { repo.clearSharedData() }
            HrSync.reset(repo)
            repo.metaPut("epoch", resp.epoch)
            lastSeq = 0
            if (resp.last > 0 || resp.changes.isNotEmpty()) {
                // Lo recibido corresponde al punto anterior; se vuelve a pedir todo.
                return@withLock
            }
        }
        // En un equipo compartido, sin lo privado de Recursos Humanos si quien está no lo ve (HrSync; un principal de antes lo manda todo).
        val changes = HrSync.incoming(repo, resp)
        if (changes.isEmpty()) {
            if (resp.last > lastSeq) lastSeq = resp.last
            return@withLock
        }
        withContext(repo.platform.io) {
            repo.applyRemoteChanges(changes.map { Triple(it.t, it.k, it.row) })
        }
        lastSeq = resp.last
        fetchMissingImages(changes)
    }

    // ---------- Lo privado de Recursos Humanos (nivel 44) ----------

    /** La sesión que abrió en el principal quien entró con su PIN en este equipo. Solo en memoria: el PIN no se guarda. */
    private data class HrSession(val userId: Long, val token: String, val expires: Long)

    @Volatile private var hrSession: HrSession? = null

    /** Entrar y salir van en orden (así el principal se queda con la sesión de quien entró último). */
    private val sessionLock = Mutex()

    /** La sesión de quien está ahora en el equipo, mientras no venza ("" si no tiene). */
    private fun sessionToken(): String {
        val s = hrSession ?: return ""
        return if (s.userId == repo.currentUser.value?.id && Time.now() < s.expires) s.token else ""
    }

    /** Lo llama la app cuando alguien entra con su PIN en este equipo: abre su sesión en el principal. */
    fun userEntered(userId: Long, pin: String) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { if (loginUser(userId, pin)) hrCatchUpLater() }
    }

    /**
     * Abre en el principal la sesión de [userId] (que ya está en el equipo) con el PIN que acaba de escribir: el PIN va
     * solo esta vez, cifrado como todo lo que viaja por la red del local, y el principal lo revisa con sus datos. Con un
     * principal de antes del nivel 44, o sin conexión, no se abre (lo privado sigue escondido). Devuelve si se abrió.
     */
    suspend fun loginUser(userId: Long, pin: String): Boolean = sessionLock.withLock {
        // La sesión de antes se reemplaza (el principal guarda una sola por equipo).
        hrSession = null
        if ((principalLevel ?: NET_LEVEL) < NET_LEVEL_HR_LOCAL) return@withLock false
        val resp = try { call(ApiRequest("hrLogin", userId = userId, pin = pin)) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@withLock false }
        val o = resp.result as? JsonObject ?: return@withLock false
        val s = HrSession(userId, o.str("token") ?: return@withLock false, o["expires"]?.jsonPrimitive?.longOrNull ?: return@withLock false)
        // Mientras se abría, salió o entró otra persona: se cierra enseguida.
        if (repo.currentUser.value?.id != userId) { runCatching { call(ApiRequest("hrLogout", session = s.token)) }; return@withLock false }
        hrSession = s
        true
    }

    /** Cierra en el principal la sesión abierta en este equipo (salió quien estaba o entró otro). [keep]: la deja si es de ese usuario. */
    suspend fun closeSession(keep: Long? = null): Unit = sessionLock.withLock {
        val s = hrSession ?: return@withLock
        if (keep != null && s.userId == keep) return@withLock
        hrSession = null
        runCatching { call(ApiRequest("hrLogout", session = s.token)) }
    }

    /** "Cambiar de usuario": se cierra su sesión en el principal. */
    fun logoutUser() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { closeSession() }
    }

    @Volatile private var hrJob: Job? = null

    /**
     * Entró alguien que ve más de Recursos Humanos de lo que tiene este equipo: se piden de nuevo esas tablas, aparte, con
     * su sesión en el principal (sin ella las mandaría igual de escondidas). Si falla, se repite en la próxima vuelta.
     */
    private fun hrCatchUpLater() {
        if (!HrSync.needsCatchUp(repo) || hrJob?.isActive == true) return
        val noUsers = com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty()
        if (!noUsers && sessionToken().isEmpty()) return
        hrJob = scope.launch {
            try { catchUpHr() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    /** Pide de nuevo al principal, con la sesión de quien está, las tablas de Recursos Humanos que este equipo tiene escondidas. Devuelve cuántas filas llegaron. */
    suspend fun catchUpHr(): Int = HrSync.catchUp(repo, pullLock) { tables, from ->
        call(ApiRequest("changes", since = from, recent = true, tables = tables), timeoutMs = 30_000)
    }

    /** Sin la sesión (venció a las 8 horas) no se puede pedir: hace falta volver a entrar con el PIN. */
    override fun refreshHr() { hrCatchUpLater() }

    /** Esconde de este equipo lo de Recursos Humanos que quien está no puede ver. Devuelve cuántas filas cambió. */
    suspend fun hideHr(): Int = HrSync.wipe(repo, pullLock)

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
        for (n in names) {
            runCatching {
                val resp = call(ApiRequest("imgGet", name = n), timeoutMs = 30_000)
                if (resp.data.isNotBlank()) File(repo.imagesDir, File(n).name).writeBytes(Base64.getDecoder().decode(resp.data))
            }
        }
        if (names.isNotEmpty()) repo.driver.notifyListeners("product", "setting", "repairOrder", "washTicket", "appUser", "fiado", "fiadoProof")
    }

    private fun JsonObject.str(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull

    /** Trae el certificado del principal (si lo comparte) y lo guarda cifrado en esta caja. */
    suspend fun fetchFiscalCertificate() {
        val resp = try {
            call(ApiRequest("fiscalCert"))
        } catch (e: HttpStatusException) {
            throw IOException(e.message)
        }
        repo.fiscal.installShared(Base64.getDecoder().decode(resp.data))
    }

    // ---------- RemoteGateway ----------

    /** Un principal de antes de las áreas no entiende sus operaciones (crear un área, asignar equipos…). */
    /** A un principal que no sabe juntar lo que cambiaron dos equipos no se le manda lo que se veía (guarda todo, como antes). */
    private fun forPrincipal(op: Op): Op = if ((principalLevel ?: NET_LEVEL) < NET_LEVEL_FIELD_MERGE) com.vitrinapos.data.EditMerge.withoutWas(op) else op

    private fun areasTooOld(op: Op) = com.vitrinapos.data.Areas.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_AREAS

    override suspend fun execute(op: Op, opId: String): JsonElement {
        if (areasTooOld(op)) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Areas.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Hr.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_HR) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Hr.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Ponchador.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_PONCHADOR) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Ponchador.oldPrincipalText(principalName))
        if (com.vitrinapos.data.EcfEntry.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_ECF_GOODS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.EcfEntry.oldPrincipalText(principalName))
        if (com.vitrinapos.data.ScaleSend.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < com.vitrinapos.data.ScaleSend.levelFor(op)) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ScaleSend.oldPrincipalText(principalName))
        if (com.vitrinapos.data.SupplierOrders.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_PURCHASE_ORDERS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SupplierOrders.oldPrincipalText(principalName))
        if (com.vitrinapos.data.ClientCredits.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CREDIT) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ClientCredits.oldPrincipalText(principalName))
        if (com.vitrinapos.data.RepairLines.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_WORKSHOP) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairLines.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Butcher.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_MEAT) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Butcher.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Bajas.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_BAJAS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Bajas.oldPrincipalText(principalName))
        if (com.vitrinapos.data.YearEnd.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_YEAR_END) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.YearEnd.oldPrincipalText(principalName))
        if (com.vitrinapos.data.RepairDeposits.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIR_NOTE) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairDeposits.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Debts.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DEBTS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Debts.oldPrincipalText(principalName))
        if (com.vitrinapos.data.RepairReturns.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIR_RETURN) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairReturns.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Offers.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DISCOUNT) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Offers.oldPrincipalText(principalName))
        if (com.vitrinapos.data.CashCounts.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CASH_COUNT) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.CashCounts.oldPrincipalText(principalName))
        if (com.vitrinapos.data.RepairInfo.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIR_INFO) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairInfo.oldPrincipalText(principalName))
        if (com.vitrinapos.data.RepairNews.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIR_NEWS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairNews.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Delivery.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DELIVERY) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Delivery.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Delivery.needsNotesPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_LINE_NOTES) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Delivery.oldNotesPrincipalText(principalName))
        if (com.vitrinapos.data.Bookings.needsSplitPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_BOOKING_SPLIT) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Bookings.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Shop.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SHOP) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Shop.needsCustomersPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CUSTOMERS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Shop.needsShopPayPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SHOP_PAY) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
        if (com.vitrinapos.data.ChangeVouchers.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CHANGE_VOUCHER) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ChangeVouchers.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Wholesale.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_WHOLESALE) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Wholesale.oldPrincipalText(principalName))
        if (com.vitrinapos.data.StaffCards.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_STAFF_CARD) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.StaffCards.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Fiados.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DEVICE_CREDIT) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Fiados.oldPrincipalText(principalName))
        if (com.vitrinapos.data.SpaAgenda.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_AGENDA) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SpaAgenda.oldPrincipalText(principalName))
        if (com.vitrinapos.data.SpaNotes.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_NOTES) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SpaNotes.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Envases.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_ENVASES) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Envases.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Recipes.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_RECIPES) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Recipes.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Loyalty.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_LOYALTY) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Loyalty.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Receiving.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_RECEIVING) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Receiving.oldPrincipalText(principalName))
        if (com.vitrinapos.data.Promotions.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_PROMOS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Promotions.oldPrincipalText(principalName))
        if (com.vitrinapos.data.SuperReports.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_NO_REORDER) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SuperReports.oldPrincipalText(principalName))
        if (com.vitrinapos.data.RepairsTogether.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIRS_TOGETHER) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairsTogether.oldPrincipalText(principalName))
        if (com.vitrinapos.data.ApptReminders.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_WA) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ApptReminders.oldPrincipalText(principalName))
        if (com.vitrinapos.data.SpaNoShows.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_NOSHOW) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SpaNoShows.oldPrincipalText(principalName))
        if (com.vitrinapos.data.SpaExtras.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_EXTRAS) throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SpaExtras.oldPrincipalText(principalName))
        val resp = try {
            call(ApiRequest("op", opId = opId, op = forPrincipal(op), user = repo.currentUser.value?.name ?: "", userId = repo.currentUser.value?.id))
        } catch (e: HttpStatusException) {
            // Un principal con una versión vieja no conoce los pedidos: no es que quitó el acceso. El pedido queda aquí (cola).
            if (e.code == 401 && Orders.needsNewPrincipal(op) && principalIsOld())
                throw com.vitrinapos.data.OfflineException(Orders.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Areas.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_AREAS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Areas.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Ponchador.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_PONCHADOR)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Ponchador.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.EcfEntry.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_ECF_GOODS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.EcfEntry.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.ScaleSend.needsNewPrincipal(op) && principalLevelNow() < com.vitrinapos.data.ScaleSend.levelFor(op))
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ScaleSend.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.SupplierOrders.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_PURCHASE_ORDERS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SupplierOrders.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.ClientCredits.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_CREDIT)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ClientCredits.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.RepairLines.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_WORKSHOP)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairLines.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Butcher.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_MEAT)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Butcher.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Bajas.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_BAJAS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Bajas.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.YearEnd.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_YEAR_END)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.YearEnd.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.RepairDeposits.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_REPAIR_NOTE)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairDeposits.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Debts.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_DEBTS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Debts.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.RepairReturns.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_REPAIR_RETURN)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairReturns.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Offers.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_DISCOUNT)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Offers.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.CashCounts.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_CASH_COUNT)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.CashCounts.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.RepairInfo.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_REPAIR_INFO)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairInfo.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.RepairNews.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_REPAIR_NEWS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairNews.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Delivery.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_DELIVERY)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Delivery.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Shop.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_SHOP)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Shop.needsCustomersPrincipal(op) && principalLevelNow() < NET_LEVEL_CUSTOMERS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Shop.needsShopPayPrincipal(op) && principalLevelNow() < NET_LEVEL_SHOP_PAY)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.ChangeVouchers.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_CHANGE_VOUCHER)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.ChangeVouchers.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Wholesale.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_WHOLESALE)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Wholesale.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.StaffCards.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_STAFF_CARD)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.StaffCards.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Fiados.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_DEVICE_CREDIT)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Fiados.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Envases.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_ENVASES)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Envases.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Recipes.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_RECIPES)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Recipes.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Loyalty.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_LOYALTY)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Loyalty.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Receiving.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_RECEIVING)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Receiving.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Promotions.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_PROMOS)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Promotions.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.SuperReports.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_NO_REORDER)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.SuperReports.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.RepairsTogether.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_REPAIRS_TOGETHER)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.RepairsTogether.oldPrincipalText(principalName))
            if (e.code == 401 && com.vitrinapos.data.Hr.needsNewPrincipal(op) && principalLevelNow() < NET_LEVEL_HR)
                throw com.vitrinapos.data.RuleException(com.vitrinapos.data.Hr.oldPrincipalText(principalName))
            if (e.code == 401) {
                _status.value = NetStatus(LinkState.REVOKED, "El equipo principal quitó el acceso a este equipo")
                throw com.vitrinapos.data.OfflineException("Este equipo ya no tiene acceso al equipo principal. Pide que lo vuelvan a unir.", revoked = true)
            }
            throw e
        } catch (e: IOException) {
            _status.value = NetStatus(LinkState.OFFLINE, "Sin conexión con el equipo principal", _status.value.lastSync)
            netDown = true
            // Si el principal ya recibió el cambio y solo tardó en contestar, el reintento va con el mismo identificador (no se hace dos veces).
            throw com.vitrinapos.data.OfflineException("Sin conexión con el equipo principal. Revisa el Wi-Fi e intenta de nuevo.", maybeApplied = e is java.net.SocketTimeoutException)
        }
        // Trae enseguida el resultado para que la pantalla lo muestre.
        runCatching { pull() }
        return resp.result
    }

    /** Ponchar desde la pantalla de entrada: va con el PIN de esa persona (el principal lo revisa). */
    override suspend fun executeAs(userId: Long, pin: String, op: Op, opId: String): JsonElement {
        val user = repo.db.appUserQueries.selectById(userId).executeAsOneOrNull()
        val resp = try {
            call(ApiRequest("op", opId = opId, op = op, user = user?.name ?: "", userId = userId, pin = pin))
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            _status.value = NetStatus(LinkState.OFFLINE, "Sin conexión con el equipo principal", _status.value.lastSync)
            netDown = true
            throw com.vitrinapos.data.OfflineException("Sin conexión con el equipo principal. Revisa el Wi-Fi e intenta de nuevo.", maybeApplied = e is java.net.SocketTimeoutException)
        }
        runCatching { pull() }
        return resp.result
    }

    override suspend fun history(q: HistoryQuery): List<Change> = try {
        call(ApiRequest("history", history = q), timeoutMs = 30_000).changes
    } catch (e: HttpStatusException) {
        throw e
    } catch (e: IOException) {
        throw com.vitrinapos.data.OfflineException("Sin conexión con el equipo principal: las ventas anteriores se ven conectado.")
    }

    override suspend fun uploadImage(name: String, file: File) {
        try {
            call(ApiRequest("imgPut", name = name, data = Base64.getEncoder().encodeToString(file.readBytes())), timeoutMs = 30_000)
        } catch (e: HttpStatusException) {
            throw e
        } catch (e: IOException) {
            throw com.vitrinapos.data.OfflineException("Sin conexión con el equipo principal: no se pudo enviar la foto.")
        }
    }

    override suspend fun downloadImage(name: String): ByteArray? = try {
        val resp = call(ApiRequest("imgGet", name = File(name).name), timeoutMs = 30_000)
        if (resp.ok && resp.data.isNotBlank()) Base64.getDecoder().decode(resp.data) else null
    } catch (e: IOException) {
        throw com.vitrinapos.data.OfflineException("Sin conexión con el equipo principal: el documento se ve conectado.")
    }

    /** Fotos elegidas sin conexión: se envían al volver la red. */
    private suspend fun flushPhotos() {
        for (name in repo.pendingPhotos()) {
            val f = repo.imageFile(name)
            if (f == null) { repo.photoSent(name); continue }
            call(ApiRequest("imgPut", name = name, data = Base64.getEncoder().encodeToString(withContext(repo.platform.io) { f.readBytes() })), timeoutMs = 30_000)
            repo.photoSent(name)
        }
    }

    /** Envía las ventas hechas sin conexión, en orden. */
    suspend fun flushOutbox() = flushLock.withLock {
        repo.sendOutbox { opId, op ->
            // Un pedido no va a un principal con una versión vieja: espera en la cola (lo demás sigue) hasta que lo actualicen.
            if (Orders.needsNewPrincipal(op) && repo.oldPrincipal.value != null) throw KeepInQueue(Orders.oldPrincipalText(principalName))
            if (areasTooOld(op)) throw KeepInQueue(com.vitrinapos.data.Areas.oldPrincipalText(principalName))
            // Un despiece hecho sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.Butcher.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_MEAT) throw KeepInQueue(com.vitrinapos.data.Butcher.oldPrincipalText(principalName))
            // Archivar un cliente sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.Bajas.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_BAJAS) throw KeepInQueue(com.vitrinapos.data.Bajas.oldPrincipalText(principalName))
            // Lo del cierre del año hecho sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.YearEnd.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_YEAR_END) throw KeepInQueue(com.vitrinapos.data.YearEnd.oldPrincipalText(principalName))
            // Un descuento puesto sin conexión espera a que actualicen el principal (uno viejo lo borraría).
            if (com.vitrinapos.data.Offers.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DISCOUNT) throw KeepInQueue(com.vitrinapos.data.Offers.oldPrincipalText(principalName))
            // Un conteo de prueba anotado sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.CashCounts.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CASH_COUNT) throw KeepInQueue(com.vitrinapos.data.CashCounts.oldPrincipalText(principalName))
            // Fotos, diagnóstico o presupuesto aprobado sin conexión esperan a que actualicen el principal (uno viejo no los entiende).
            if (com.vitrinapos.data.RepairInfo.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIR_INFO) throw KeepInQueue(com.vitrinapos.data.RepairInfo.oldPrincipalText(principalName))
            // Una novedad al cliente sin conexión espera a que actualicen el principal (uno viejo no la entiende).
            if (com.vitrinapos.data.RepairNews.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_REPAIR_NEWS) throw KeepInQueue(com.vitrinapos.data.RepairNews.oldPrincipalText(principalName))
            // Lo de los pedidos a domicilio sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.Delivery.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DELIVERY) throw KeepInQueue(com.vitrinapos.data.Delivery.oldPrincipalText(principalName))
            // Las notas de los productos y la factura con RNC de los pedidos esperan a que actualicen el principal (uno viejo las perdería).
            if (com.vitrinapos.data.Delivery.needsNotesPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_LINE_NOTES) throw KeepInQueue(com.vitrinapos.data.Delivery.oldNotesPrincipalText(principalName))
            // Las páginas de reservas de cada módulo y "Se reserva en Masajes" esperan a que actualicen el principal (uno viejo los perdería).
            if (com.vitrinapos.data.Bookings.needsSplitPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_BOOKING_SPLIT) throw KeepInQueue(com.vitrinapos.data.Bookings.oldPrincipalText(principalName))
            // Lo de Vitrina Pedidos sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.Shop.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SHOP) throw KeepInQueue(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
            if (com.vitrinapos.data.Shop.needsCustomersPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CUSTOMERS) throw KeepInQueue(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
            if (com.vitrinapos.data.Shop.needsShopPayPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SHOP_PAY) throw KeepInQueue(com.vitrinapos.data.Shop.oldPrincipalText(principalName))
            if (com.vitrinapos.data.ChangeVouchers.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CHANGE_VOUCHER) throw KeepInQueue(com.vitrinapos.data.ChangeVouchers.oldPrincipalText(principalName))
            // Lo de la venta al por mayor hecho sin conexión espera a que actualicen el principal (uno viejo lo perdería).
            if (com.vitrinapos.data.Wholesale.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_WHOLESALE) throw KeepInQueue(com.vitrinapos.data.Wholesale.oldPrincipalText(principalName))
            // Las autorizaciones anotadas sin conexión esperan a que actualicen el principal (uno viejo no tiene dónde guardarlas).
            if (com.vitrinapos.data.StaffCards.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_STAFF_CARD) throw KeepInQueue(com.vitrinapos.data.StaffCards.oldPrincipalText(principalName))
            if (com.vitrinapos.data.Fiados.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_DEVICE_CREDIT) throw KeepInQueue(com.vitrinapos.data.Fiados.oldPrincipalText(principalName))
            // Una venta con envases o algo de los envases sin conexión espera a que actualicen el principal (uno viejo perdería los depósitos).
            if (com.vitrinapos.data.Envases.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_ENVASES) throw KeepInQueue(com.vitrinapos.data.Envases.oldPrincipalText(principalName))
            // Recetas y producción sin conexión esperan a que actualicen el principal (uno viejo no tiene dónde guardarlas).
            if (com.vitrinapos.data.Recipes.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_RECIPES) throw KeepInQueue(com.vitrinapos.data.Recipes.oldPrincipalText(principalName))
            // Un ajuste de puntos hecho sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.Loyalty.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_LOYALTY) throw KeepInQueue(com.vitrinapos.data.Loyalty.oldPrincipalText(principalName))
            // Lo recibido con el escáner sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.Receiving.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_RECEIVING) throw KeepInQueue(com.vitrinapos.data.Receiving.oldPrincipalText(principalName))
            // Una promoción creada sin conexión espera a que actualicen el principal (uno viejo no la entiende).
            if (com.vitrinapos.data.Promotions.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_PROMOS) throw KeepInQueue(com.vitrinapos.data.Promotions.oldPrincipalText(principalName))
            // "No volver a pedir" sin conexión espera a que actualicen el principal (uno viejo perdería la marca).
            if (com.vitrinapos.data.SuperReports.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_NO_REORDER) throw KeepInQueue(com.vitrinapos.data.SuperReports.oldPrincipalText(principalName))
            // Lo cobrado sin internet con saldo a favor o puntos, la entrega del taller y el recargo de un fiado esperan a que
            // actualicen el principal (uno viejo rechazaría el saldo que ya no hay o firmaría otro e-CF).
            if (com.vitrinapos.data.OfflineQueue.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_OFFLINE_MORE) throw KeepInQueue(com.vitrinapos.data.OfflineQueue.oldPrincipalText(principalName))
            // El cambio que se dejó como saldo a favor sin internet espera a que actualicen el principal (uno viejo rechazaría la venta).
            if (com.vitrinapos.data.OfflineQueue.needsChangePrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_CHANGE_OFFLINE) throw KeepInQueue(com.vitrinapos.data.OfflineQueue.oldChangePrincipalText(principalName))
            // Quitar el aviso de "quiere cambiarla" (recordatorio por WhatsApp) espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.ApptReminders.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_WA) throw KeepInQueue(com.vitrinapos.data.ApptReminders.oldPrincipalText(principalName))
            // Las horas bloqueadas sin conexión esperan a que actualicen el principal (uno viejo no las entiende).
            if (com.vitrinapos.data.SpaAgenda.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_AGENDA) throw KeepInQueue(com.vitrinapos.data.SpaAgenda.oldPrincipalText(principalName))
            // Perdonar las faltas sin conexión espera a que actualicen el principal (uno viejo no lo entiende).
            if (com.vitrinapos.data.SpaNoShows.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_NOSHOW) throw KeepInQueue(com.vitrinapos.data.SpaNoShows.oldPrincipalText(principalName))
            // Los extras de los servicios y las citas con extras esperan a que actualicen el principal (uno viejo los perdería).
            if (com.vitrinapos.data.SpaExtras.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_EXTRAS) throw KeepInQueue(com.vitrinapos.data.SpaExtras.oldPrincipalText(principalName))
            // Las notas de las sesiones sin conexión esperan a que actualicen el principal (uno viejo no las entiende).
            if (com.vitrinapos.data.SpaNotes.needsNewPrincipal(op) && (principalLevel ?: NET_LEVEL) < NET_LEVEL_SPA_NOTES) throw KeepInQueue(com.vitrinapos.data.SpaNotes.oldPrincipalText(principalName))
            val resp = try {
                call(ApiRequest("op", opId = opId, op = forPrincipal(op), user = repo.currentUser.value?.name ?: "", userId = repo.currentUser.value?.id))
            } catch (e: HttpStatusException) {
                if (e.code == 401 && Orders.needsNewPrincipal(op) && principalIsOld()) throw KeepInQueue(Orders.oldPrincipalText(principalName))
                throw e
            }
            resp.result to resp.orphanEncf
        }
    }

    /** Cambios en la cola con la red funcionando: se envían ya. */
    override fun sendPending() {
        if (netDown) return
        scope.launch { runCatching { flushOutbox(); pull() } }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Une este equipo a un principal. [secret] es el código de 6 números, o el código + clave del QR. */
        fun pair(host: String, port: Int, secret: String, req: PairRequest): PairResponse {
            val key = Crypto.keyFromSecret(secret)
            val mine = Crypto.ephemeralPair()
            val body = Crypto.seal(key, json.encodeToString(PairRequest.serializer(), req.copy(pub = Crypto.publicText(mine.public))).toByteArray())
            val raw = try {
                MiniHttpClient.post(host, port, "/pair", body, timeoutMs = 10_000)
            } catch (e: HttpStatusException) {
                throw IOException(when (e.code) {
                    401 -> "El código no es correcto o ya venció. Revisa el código que muestra el equipo principal."
                    429 -> "Demasiados intentos con códigos equivocados. Espera un minuto y usa el código nuevo que muestra el equipo principal."
                    else -> e.message
                })
            } catch (e: IOException) {
                throw IOException("No se pudo conectar con $host. Revisa que los dos equipos estén en la misma red y que la app esté abierta en el principal.")
            }
            val resp = json.decodeFromString(PairResponse.serializer(), String(Crypto.open(key, raw)))
            // Un principal al día manda la llave del equipo cifrada con la llave común; uno de antes, dentro de la respuesta.
            if (resp.pub.isBlank()) return resp
            val deviceKey = Crypto.open(Crypto.agreed(mine.private, resp.pub, key), Crypto.unhex(resp.boxed))
            return resp.copy(keyHex = Crypto.hex(deviceKey), pub = "", boxed = "")
        }

        /** Busca equipos principales en la red local (responde cada principal con su nombre). */
        fun discover(timeoutMs: Int = 1500): List<FoundServer> {
            val found = LinkedHashMap<String, FoundServer>()
            runCatching {
                DatagramSocket().use { s ->
                    s.broadcast = true
                    s.soTimeout = timeoutMs
                    val ask = SyncServer.DISCOVERY_ASK.toByteArray()
                    val targets = (listOf("255.255.255.255") + NetInfo.localAddresses().map { it.substringBeforeLast('.') + ".255" }).distinct()
                    targets.forEach { t -> runCatching { s.send(DatagramPacket(ask, ask.size, InetAddress.getByName(t), DISCOVERY_PORT)) } }
                    val buf = ByteArray(1024)
                    val end = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < end) {
                        val p = DatagramPacket(buf, buf.size)
                        try { s.receive(p) } catch (e: SocketTimeoutException) { break }
                        runCatching {
                            val info = json.decodeFromString(DiscoveryInfo.serializer(), String(p.data, 0, p.length))
                            val host = p.address.hostAddress ?: return@runCatching
                            found[info.serverId] = FoundServer(host, info)
                        }
                    }
                }
            }
            return found.values.toList()
        }

        /** Lee el texto de un QR de emparejamiento: vitrina://host:puerto?c=codigo. */
        fun parseQr(text: String): Triple<String, Int, String>? {
            val m = Regex("""vitrina://([^:/?]+):(\d+)\?c=([A-Za-z0-9]+)""").find(text.trim()) ?: return null
            return Triple(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3])
        }
    }
}
