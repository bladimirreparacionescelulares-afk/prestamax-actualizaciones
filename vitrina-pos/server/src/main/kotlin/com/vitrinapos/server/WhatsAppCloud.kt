package com.vitrinapos.server

import io.ktor.utils.io.jvm.javaio.toInputStream
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairMessages
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.Repository
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.data.WhatsAppAuto.Tpl
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoRowSync
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.net.WaAccountReq
import com.vitrinapos.net.WaRemindReply
import com.vitrinapos.net.WaRemindReq
import com.vitrinapos.net.WaRemindResult
import com.vitrinapos.net.WaStatus
import com.vitrinapos.net.WaTemplateInfo
import com.vitrinapos.net.WaTemplateReq
import com.vitrinapos.net.WaTestReq
import com.vitrinapos.net.Message
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.toByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * WhatsApp automático con el API de WhatsApp Cloud de Meta: cada negocio conecta SU número de WhatsApp Business (Phone number
 * ID, WhatsApp Business Account ID y una clave permanente de un usuario del sistema) y la nube manda sola los recordatorios de
 * las cuotas, los atrasos, los recibos y "equipo listo" del taller con plantillas de UTILIDAD aprobadas por Meta.
 *
 * - La clave de acceso y la clave secreta de la app se guardan cifradas con la llave maestra (como las de Azul, CardNET y
 *   PayPal) y nunca vuelven a ningún equipo: la pantalla solo sabe que están guardadas. Lo público (conectado, el número, las
 *   plantillas) va en la configuración del negocio ([WhatsAppAuto.SETTING]), que solo escribe la nube.
 * - Solo reciben mensajes los clientes que aceptaron ("Acepta recibir avisos por WhatsApp"). Si responden "BAJA", dejan de recibir.
 * - Cada envío queda en la base central (whatsapp_envio: la plantilla, quién, el fiado y cómo va; nunca el texto ni el teléfono
 *   completo) para "Este mes: N mensajes" y los avisos de Meta (entregado, leído, no llegó) por el webhook de cada negocio.
 * - Sin conectar no hace nada. Aquí no se puede probar contra Meta: las pruebas cambian [http].
 */
class WhatsAppCloud(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("whatsapp")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** La llamada a Meta: método, dirección, cuerpo (JSON o nada) y la clave. Devuelve código y cuerpo. Las pruebas la cambian. */
    var http: (method: String, url: String, body: String?, token: String) -> Pair<Int, String> = { method, url, body, token ->
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(15)).header("Accept", "application/json").header("Authorization", "Bearer $token")
        if (body != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body))
        else b.method(method, HttpRequest.BodyPublishers.noBody())
        val r = client.sendWithin(b.build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() to r.body()
    }
    private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build() }

    /**
     * Meta: como mucho 8 llamadas a la vez y, si deja de contestar (sin respuesta o 5xx), se corta un minuto (incidente del
     * 11/12). Cortado, cuenta como "Meta ocupado": el recibo y "Recordar" quedan en la fila y salen solos después.
     */
    private val guard get() = s.salidas.guard("whatsapp", "WhatsApp (Meta)", 8, Salidas.WHATSAPP_DOWN)

    /** Lo secreto de la conexión (cifrado en la base del negocio; nunca sale de la nube). */
    @Serializable
    data class Creds(val phoneNumberId: String, val wabaId: String, val token: String, val appSecret: String = "", val verifyToken: String)

    /** Cómo le fue a un envío. */
    enum class Result { SENT, NO_WHATSAPP, RETRY, AUTH, REJECTED }
    data class Sent(val result: Result, val wamid: String = "", val detail: String = "")

    /** Los avisos que llegan al webhook, cada minuto por negocio (Meta manda muchos juntos). */
    private val hookLimit = RateLimiter(600)

    // ---------- Claves ----------

    fun creds(repo: Repository): Creds? = runCatching {
        val raw = repo.metaGet(KEY)?.takeIf { it.isNotBlank() } ?: return null
        json.decodeFromString(Creds.serializer(), String(repo.platform.unprotect(Base64.getDecoder().decode(raw))))
    }.getOrNull()

    private fun saveCreds(repo: Repository, c: Creds?) =
        repo.metaPut(KEY, c?.let { Base64.getEncoder().encodeToString(repo.platform.protect(json.encodeToString(Creds.serializer(), it).toByteArray())) } ?: "")

    private fun savePub(repo: Repository, p: WhatsAppAuto.Public, who: String) =
        repo.applyLocal(Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(p))), who, "Nube")

    // ---------- Hablar con Meta ----------

    private data class MetaError(val code: Int?, val message: String)

    private fun metaError(text: String): MetaError = runCatching {
        val e = json.parseToJsonElement(text).jsonObject["error"]!!.jsonObject
        val details = e["error_data"]?.jsonObject?.get("details")?.jsonPrimitive?.contentOrNull
        MetaError(e["code"]?.jsonPrimitive?.intOrNull, (details ?: e["message"]?.jsonPrimitive?.contentOrNull).orEmpty().take(200))
    }.getOrDefault(MetaError(null, text.take(120)))

    /** Qué hacer con un error de Meta: la clave no sirve, probar más tarde, no tiene WhatsApp o no se pudo. */
    private fun classify(httpCode: Int, code: Int?): Result = when {
        httpCode == 401 || code in setOf(190, 102, 10, 200, 3) -> Result.AUTH
        httpCode == 429 || httpCode >= 500 || code in setOf(1, 2, 4, 80007, 130429, 131000, 131016, 131048, 131056, 133016) -> Result.RETRY
        code in setOf(131026, 131030, 131021) -> Result.NO_WHATSAPP
        else -> Result.REJECTED
    }

    private fun call(c: Creds, method: String, path: String, body: String?): Pair<Int, String> =
        runCatching { guard.call({ it.first >= 500 }) { http(method, WhatsAppAuto.GRAPH + path, body, c.token) } }
            .getOrElse { if (it is OutboundInTransaction) throw it; 599 to "" }

    /**
     * Manda una plantilla a [phone] (como lo escribió el negocio). Queda en whatsapp_envio. Con "la clave no sirve", el negocio
     * queda en "Revisar la conexión" (no se manda nada más hasta que la cambie). [payloads]: lo que lleva cada botón de respuesta
     * rápida (vuelve al webhook cuando el cliente lo toca; ver [CitasWhatsApp]).
     */
    fun sendTemplate(biz: Long, repo: Repository, name: String, lang: String, phone: String, params: List<String>, key: String, fiadoId: Long?, who: String,
                     payloads: List<String> = emptyList()): Sent {
        val c = creds(repo) ?: return Sent(Result.REJECTED, detail = "WhatsApp automático no está conectado")
        val to = whatsappNumber(phone, repo.currentSettings().whatsappCountry) ?: return Sent(Result.NO_WHATSAPP, detail = "No tiene teléfono")
        val body = buildJsonObject {
            put("messaging_product", "whatsapp"); put("recipient_type", "individual"); put("to", to); put("type", "template")
            putJsonObject("template") {
                put("name", name)
                putJsonObject("language") { put("code", lang) }
                if (params.isNotEmpty() || payloads.isNotEmpty()) putJsonArray("components") {
                    if (params.isNotEmpty()) addJsonObject {
                        put("type", "body")
                        putJsonArray("parameters") { params.forEach { p -> addJsonObject { put("type", "text"); put("text", WhatsAppAuto.param(p)) } } }
                    }
                    payloads.forEachIndexed { i, p ->
                        addJsonObject {
                            put("type", "button"); put("sub_type", "quick_reply"); put("index", i.toString())
                            putJsonArray("parameters") { addJsonObject { put("type", "payload"); put("payload", p.take(200)) } }
                        }
                    }
                }
            }
        }.toString()
        val (code, text) = call(c, "POST", "/${c.phoneNumberId}/messages", body)
        if (code in 200..299) {
            val wamid = runCatching { json.parseToJsonElement(text).jsonObject["messages"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content }.getOrNull()
            if (wamid != null) {
                s.control.waLog(biz, wamid, key, to, fiadoId, who, "sent")
                return Sent(Result.SENT, wamid)
            }
        }
        val e = if (code == 599) MetaError(null, "No se pudo hablar con Meta") else metaError(text)
        val r = if (code == 599) Result.RETRY else classify(code, e.code)
        runCatching { s.control.waLog(biz, null, key, to, fiadoId, who, "error", "${e.code ?: code}: ${e.message}") }
        if (r == Result.AUTH) markCheck(repo, WhatsAppAuto.CHECK_TOKEN)
        // La plantilla ya no existe, está pausada o la desactivaron: su estado cambia (y deja de usarse hasta que vuelva).
        Tpl.of(key)?.let { t ->
            val st = when (e.code) { 132001 -> WhatsAppAuto.NONE; 132015 -> WhatsAppAuto.PAUSED; 132016 -> WhatsAppAuto.REJECTED; else -> null }
            if (st != null) setTemplateStatus(repo, mapOf(t to st))
        }
        log.info("WhatsApp: no salió {} del negocio {} ({} {})", key, biz, code, e.code)
        return Sent(r, detail = e.message)
    }

    private fun markCheck(repo: Repository, text: String) {
        val p = repo.waConfNow()
        if (p.check != text) savePub(repo, p.copy(check = text), "WhatsApp automático")
    }

    private fun setTemplateStatus(repo: Repository, st: Map<Tpl, String>) {
        val p = repo.waConfNow()
        val next = p.copy(templates = p.templates + st.map { (t, v) -> t.key to p.tpl(t).copy(status = v) })
        if (next != p) savePub(repo, next, "WhatsApp automático")
    }

    // ---------- La pantalla: estado, conectar, probar y plantillas ----------

    fun webhookUrl(biz: Long) = s.fiados.publicUrl.trimEnd('/') + "/v1/whatsapp/webhook/$biz"

    /** Primer día del mes (hora de República Dominicana). */
    private fun monthStart(now: Long = System.currentTimeMillis()): java.sql.Timestamp =
        java.sql.Timestamp.from(java.time.Instant.ofEpochMilli(now).atZone(Tenants.ZONE).toLocalDate().withDayOfMonth(1).atStartOfDay(Tenants.ZONE).toInstant())

    /**
     * Lo que le aplica al negocio (la regla única de qué ve cada tipo, [com.vitrinapos.data.BusinessFeatures]): su configuración,
     * Fiados encendido, los módulos de su plan y sus extras, y de qué tiene datos. Un spa: solo las plantillas de citas.
     */
    fun featureCtx(biz: Long, repo: Repository): com.vitrinapos.data.FeatureCtx {
        val ent = runCatching { s.entitlements(biz) }.getOrNull()
        return com.vitrinapos.data.FeatureCtx(repo.currentSettings(), fiadosOn = repo.fiadoConfNow().on, extras = ent?.extras, plan = ent?.modules,
            used = com.vitrinapos.data.TypeFit.used(repo))
    }

    /** Las plantillas que le aplican al negocio (las demás ni se muestran, ni se crean en Meta, ni se encienden). */
    fun applying(biz: Long, repo: Repository): List<Tpl> = WhatsAppAuto.applying(featureCtx(biz, repo))

    fun status(biz: Long, repo: Repository): WaStatus {
        val p = repo.waConfNow()
        val c = creds(repo)
        val month = runCatching { s.control.waCount(biz, monthStart()) }.getOrDefault(0)
        val applying = applying(biz, repo)
        return WaStatus(
            p.on && c != null, p.number, p.name, p.check, c?.phoneNumberId.orEmpty(), c?.wabaId.orEmpty(), c?.token?.isNotBlank() == true,
            c?.appSecret?.isNotBlank() == true, webhookUrl(biz), c?.verifyToken.orEmpty(), month, WhatsAppAuto.cost(month, p.rate), p.rate,
            // Cada plantilla con su módulo: cuotas, recibo y resumen con Fiados; "Equipo listo" con el taller; las citas con masajes.
            applying.map { t -> WaTemplateInfo(t.key, t.title, t.preview, p.tpl(t).on, p.tpl(t).status, "") },
        )
    }

    /**
     * Conecta (o cambia) los datos de Meta. Se revisan con Meta antes de guardar (el número y su nombre); con una clave que
     * no sirve no se guarda nada. La clave vacía deja la que ya estaba.
     */
    fun save(biz: Long, repo: Repository, r: WaAccountReq, who: String): WaStatus {
        val old = creds(repo)
        val id = r.phoneNumberId.filter(Char::isDigit).take(30)
        val waba = r.wabaId.filter(Char::isDigit).take(30)
        if (id.length < 5) throw ApiError(HttpStatusCode.BadRequest, "Copia el identificador del número (Phone number ID) que te da Meta: son solo números")
        if (waba.length < 5) throw ApiError(HttpStatusCode.BadRequest, "Copia el identificador de la cuenta (WhatsApp Business Account ID): son solo números")
        val token = r.token.trim().ifBlank { old?.token.orEmpty() }
        if (token.length < 20 || token.any { it.isWhitespace() }) throw ApiError(HttpStatusCode.BadRequest, "Pega la clave de acceso (token) que te da Meta")
        val secret = r.appSecret.trim().ifBlank { old?.appSecret.orEmpty() }.take(100)
        val c = Creds(id, waba, token.take(600), secret, old?.verifyToken ?: newVerifyToken())
        val (code, text) = call(c, "GET", "/$id?fields=display_phone_number,verified_name", null)
        if (code !in 200..299) {
            val e = metaError(text)
            throw ApiError(HttpStatusCode.UnprocessableEntity, when {
                code == 599 -> "No se pudo hablar con Meta. Revisa el internet y vuelve a probar."
                classify(code, e.code) == Result.AUTH -> "Meta dice que la clave de acceso no sirve. Copia la clave permanente del usuario del sistema."
                else -> "Meta no reconoce ese número: revisa el identificador del número (Phone number ID)."
            })
        }
        val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val number = o?.get("display_phone_number")?.jsonPrimitive?.contentOrNull.orEmpty()
        val name = o?.get("verified_name")?.jsonPrimitive?.contentOrNull.orEmpty()
        saveCreds(repo, c)
        val p = repo.waConfNow()
        savePub(repo, p.copy(on = true, number = number, name = name, check = "", rate = r.rate?.takeIf { it in 0.0..1.0 } ?: p.rate), who)
        repo.applyLocal(Op.LogEvent("Conectó WhatsApp automático", number), who, "Nube")
        return status(biz, repo)
    }

    /** Cambia solo el precio por mensaje (sin tocar Meta). */
    fun setRate(biz: Long, repo: Repository, rate: Double, who: String): WaStatus {
        val p = repo.waConfNow()
        if (rate in 0.0..1.0 && rate != p.rate) savePub(repo, p.copy(rate = rate), who)
        return status(biz, repo)
    }

    fun remove(biz: Long, repo: Repository, who: String): WaStatus {
        saveCreds(repo, null)
        savePub(repo, repo.waConfNow().copy(on = false, number = "", name = "", check = ""), who)
        repo.applyLocal(Op.LogEvent("Desconectó WhatsApp automático", ""), who, "Nube")
        return status(biz, repo)
    }

    /** "Probar: mandarme un mensaje": la plantilla de muestra de Meta (hello_world) al número que se escriba. */
    fun test(biz: Long, repo: Repository, to: String, who: String): String {
        creds(repo) ?: throw ApiError(HttpStatusCode.Conflict, "Primero conecta tu número de WhatsApp Business")
        if (whatsappNumber(to, repo.currentSettings().whatsappCountry) == null) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu número de celular")
        val r = sendTemplate(biz, repo, "hello_world", "en_US", to, emptyList(), "prueba", null, who)
        return when (r.result) {
            Result.SENT -> { if (repo.waConfNow().check.isNotBlank()) savePub(repo, repo.waConfNow().copy(check = ""), who); "Listo: revisa tu WhatsApp (llega un \"Hello World\" de Meta)" }
            Result.AUTH -> throw ApiError(HttpStatusCode.UnprocessableEntity, "Meta dice que la clave de acceso no sirve. Cámbiala y vuelve a probar.")
            Result.NO_WHATSAPP -> throw ApiError(HttpStatusCode.UnprocessableEntity, "Ese número no recibe mensajes de esta cuenta. Si el número de WhatsApp es de prueba, agrega tu celular en Meta.")
            Result.RETRY -> throw ApiError(HttpStatusCode.ServiceUnavailable, "Meta no contestó a tiempo. Vuelve a probar en un rato.")
            Result.REJECTED -> throw ApiError(HttpStatusCode.UnprocessableEntity, "Meta no lo mandó: ${r.detail.ifBlank { "revisa los datos" }}")
        }
    }

    /**
     * "Crear las plantillas en Meta": cada plantilla (UTILIDAD, español) con su ejemplo. Las que ya existen se dejan. Después se
     * revisa cómo quedó cada una y quedan encendidas. Solo las que le aplican al negocio ([applying]): un spa no recibe en su
     * Meta las de cuotas, recibo, resumen ni "Equipo listo"; las de Masajes (93) van con sus botones de respuesta rápida.
     */
    fun createTemplates(biz: Long, repo: Repository, who: String): WaStatus {
        val c = creds(repo) ?: throw ApiError(HttpStatusCode.Conflict, "Primero conecta tu número de WhatsApp Business")
        val applying = applying(biz, repo).toSet()
        var p = repo.waConfNow()
        for (t in Tpl.entries) {
            if (p.tpl(t).status in setOf(WhatsAppAuto.APPROVED, WhatsAppAuto.PENDING)) continue
            if (t !in applying) continue
            val body = buildJsonObject {
                put("name", t.metaName); put("language", WhatsAppAuto.LANG); put("category", "UTILITY")
                putJsonArray("components") {
                    addJsonObject {
                        put("type", "BODY"); put("text", t.body)
                        putJsonObject("example") { put("body_text", JsonArray(listOf(JsonArray(t.example.map { kotlinx.serialization.json.JsonPrimitive(it) })))) }
                    }
                    if (t.buttons.isNotEmpty()) addJsonObject {
                        put("type", "BUTTONS")
                        putJsonArray("buttons") { t.buttons.forEach { b -> addJsonObject { put("type", "QUICK_REPLY"); put("text", b) } } }
                    }
                }
            }.toString()
            val (code, text) = call(c, "POST", "/${c.wabaId}/message_templates", body)
            val e = if (code in 200..299) null else metaError(text)
            if (code == 599) throw ApiError(HttpStatusCode.ServiceUnavailable, "No se pudo hablar con Meta. Vuelve a probar en un rato.")
            if (e != null && classify(code, e.code) == Result.AUTH) { markCheck(repo, WhatsAppAuto.CHECK_TOKEN); throw ApiError(HttpStatusCode.UnprocessableEntity, "Meta dice que la clave de acceso no sirve") }
            val st = if (e == null) WhatsAppAuto.metaStatus(runCatching { json.parseToJsonElement(text).jsonObject["status"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: "PENDING")
                else if (e.message.contains("already", true) || e.message.contains("existe", true)) WhatsAppAuto.PENDING else WhatsAppAuto.REJECTED
            p = p.copy(templates = p.templates + (t.key to p.tpl(t).copy(status = st, on = p.tpl(t).on || st != WhatsAppAuto.REJECTED)))
            if (e != null) log.info("WhatsApp: Meta no creó {} del negocio {}: {}", t.metaName, biz, e.message)
        }
        savePub(repo, p, who)
        return refreshTemplates(biz, repo, who)
    }

    /** Pregunta a Meta cómo está cada plantilla (aprobada, en revisión, rechazada, no creada). */
    fun refreshTemplates(biz: Long, repo: Repository, who: String): WaStatus {
        val c = creds(repo) ?: throw ApiError(HttpStatusCode.Conflict, "Primero conecta tu número de WhatsApp Business")
        val (code, text) = call(c, "GET", "/${c.wabaId}/message_templates?fields=name,status,language&limit=200", null)
        if (code !in 200..299) {
            if (code != 599 && classify(code, metaError(text).code) == Result.AUTH) markCheck(repo, WhatsAppAuto.CHECK_TOKEN)
            throw ApiError(HttpStatusCode.ServiceUnavailable, if (code == 599) "No se pudo hablar con Meta. Vuelve a probar en un rato." else "Meta no dejó ver las plantillas: ${metaError(text).message}")
        }
        val list = runCatching { json.parseToJsonElement(text).jsonObject["data"]!!.jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())
        val st = Tpl.entries.associateWith { t ->
            val mine = list.filter { it["name"]?.jsonPrimitive?.contentOrNull == t.metaName }
            val one = mine.firstOrNull { it["language"]?.jsonPrimitive?.contentOrNull == WhatsAppAuto.LANG } ?: mine.firstOrNull()
            one?.get("status")?.jsonPrimitive?.contentOrNull?.let(WhatsAppAuto::metaStatus) ?: WhatsAppAuto.NONE
        }
        setTemplateStatus(repo, st)
        return status(biz, repo)
    }

    fun toggle(biz: Long, repo: Repository, r: WaTemplateReq, who: String): WaStatus {
        val t = Tpl.of(r.key) ?: throw ApiError(HttpStatusCode.BadRequest, "Esa plantilla no existe")
        // Una que no le aplica al negocio no se enciende (apagarla sí se puede).
        if (r.on && t !in applying(biz, repo)) throw ApiError(HttpStatusCode.BadRequest, "Esa plantilla no es de tu tipo de negocio")
        val p = repo.waConfNow()
        savePub(repo, p.copy(templates = p.templates + (t.key to p.tpl(t).copy(on = r.on))), who)
        return status(biz, repo)
    }

    // ---------- Usarlo: fiados y taller ----------

    /** Por qué este fiado no recibe el recordatorio automático (null = sí lo recibe). */
    private fun whyNot(repo: Repository, t: Tpl, clientId: Long?, phone: String): String? {
        val p = repo.waConfNow()
        return when {
            !p.on -> "WhatsApp automático no está conectado"
            p.check.isNotBlank() -> p.check
            !p.tpl(t).on -> "\"${t.title}\" está apagado"
            p.tpl(t).status != WhatsAppAuto.APPROVED -> "Meta todavía no aprobó \"${t.title}\""
            !WhatsAppAuto.optedIn(clientId?.let { repo.db.clientQueries.selectById(it).executeAsOneOrNull() }) -> "No aceptó recibir avisos por WhatsApp"
            whatsappNumber(phone, repo.currentSettings().whatsappCountry) == null -> "No tiene teléfono"
            else -> null
        }
    }

    /**
     * El recordatorio de un fiado por WhatsApp automático (el que toca: atrasada o la próxima). Null si no le toca (no aceptó,
     * apagado, sin aprobar). [tag]: "antes", "dia" o "atraso" en los de cada día (para no repetirlos); sin él, "Recordar".
     */
    fun fiadoReminder(biz: Long, repo: Repository, r: Fiados.Row, link: String, who: String, tag: String? = null): Pair<Sent?, String?> {
        val st = repo.currentSettings()
        val (t, params) = WhatsAppAuto.reminder(r, st.currencySymbol, link)
        whyNot(repo, t, r.f.clientId, r.f.clientPhone)?.let { return null to it }
        val res = sendTemplate(biz, repo, t.metaName, WhatsAppAuto.LANG, r.f.clientPhone, params, t.key, r.f.id, who)
        if (res.result == Result.SENT)
            repo.applyLocal(Op.LogFiado(r.f.id, Fiados.EV_WHATSAPP, (tag?.let { "[$it] " } ?: "") + WhatsAppAuto.logText(t, "enviado")), who, "Nube", MAIN_BRANCH)
        return res to null
    }

    /**
     * El recibo de un cobro por WhatsApp automático (si el cliente aceptó y la plantilla está aprobada y encendida). Si Meta
     * está ocupado (90), queda en la fila y se vuelve a probar solo ([runRetries]).
     */
    fun fiadoReceipt(biz: Long, repo: Repository, r: Fiados.Row, amount: Long, left: Long, who: String): Sent? {
        if (whyNot(repo, Tpl.RECEIPT, r.f.clientId, r.f.clientPhone) != null) return null
        val params = WhatsAppAuto.receipt(r, amount, left, repo.currentSettings().currencySymbol)
        val res = sendTemplate(biz, repo, Tpl.RECEIPT.metaName, WhatsAppAuto.LANG, r.f.clientPhone, params, Tpl.RECEIPT.key, r.f.id, who)
        if (res.result == Result.SENT) repo.applyLocal(Op.LogFiado(r.f.id, Fiados.EV_WHATSAPP, WhatsAppAuto.logText(Tpl.RECEIPT, "enviado")), who, "Nube", MAIN_BRANCH)
        if (res.result == Result.RETRY) enqueue(biz, repo, Retry(Tpl.RECEIPT.key, r.f.id, params, who, next = clock() + BACKOFF_MIN[0] * 60_000L, first = clock()))
        return res
    }

    // ---------- La fila de reintentos (90): cuando Meta está ocupado ----------

    /** Un mensaje que no salió porque Meta estaba ocupado (429 o 5xx): se vuelve a probar con esperas cada vez más largas. */
    @Serializable
    data class Retry(val tpl: String, val fiadoId: Long, val params: List<String> = emptyList(), val who: String, val tries: Int = 0, val next: Long, val first: Long,
                     /** Masajes (93): el recordatorio de una cita (su id, el tipo y la fila apartada en la base central); 0 si es de un fiado. */
                     val citaId: Long = 0, val citaKind: String = "", val citaRow: Long = 0)

    /** La hora (las pruebas la cambian). */
    var clock: () -> Long = { System.currentTimeMillis() }
    private val retryLock = Any()

    private fun queue(repo: Repository): List<Retry> = runCatching {
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Retry.serializer()), repo.metaGet(RETRY_KEY).orEmpty().ifBlank { "[]" })
    }.getOrDefault(emptyList())

    private fun saveQueue(biz: Long, repo: Repository, list: List<Retry>) {
        repo.metaPut(RETRY_KEY, json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Retry.serializer()), list.takeLast(200)))
        // Los negocios con mensajes en la fila quedan anotados en la base central (para revisarlos aunque el servidor se reinicie).
        val ids = runCatching { s.control.setting(RETRY_BIZ) }.getOrNull().orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toMutableSet()
        if (list.isEmpty()) ids -= biz else ids += biz
        runCatching { s.control.setSetting(RETRY_BIZ, ids.joinToString(",")) }
    }

    fun enqueue(biz: Long, repo: Repository, r: Retry) = synchronized(retryLock) {
        val list = queue(repo)
        if (list.any { it.tpl == r.tpl && it.fiadoId == r.fiadoId && it.params == r.params && it.citaId == r.citaId && it.citaKind == r.citaKind }) return@synchronized
        saveQueue(biz, repo, list + r)
        log.info("WhatsApp: Meta ocupado, {} del fiado {} (cita {}) queda en la fila", r.tpl, r.fiadoId, r.citaId)
    }

    /** Lo que hay en la fila de un negocio (pantallas y pruebas). */
    fun pending(repo: Repository): List<Retry> = synchronized(retryLock) { queue(repo) }

    /**
     * Vuelve a probar los mensajes de la fila a los que ya les tocó (cada 15 minutos). Esperas: 5, 15, 30, 60 y 120 minutos
     * (unas 4 horas en total). Si al final sigue sin salir, queda anotado en el fiado para mandarlo a mano.
     */
    fun runRetries(now: Long = clock()): Int {
        val ids = runCatching { s.control.setting(RETRY_BIZ) }.getOrNull().orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
        var sent = 0
        for (biz in ids) runCatching {
            if (!s.tenants.exists(biz)) return@runCatching
            sent += retryOne(biz, s.tenants.repo(biz), now)
        }.onFailure { log.warn("WhatsApp: falló la fila del negocio {}", biz, it) }
        return sent
    }

    fun retryOne(biz: Long, repo: Repository, now: Long = clock()): Int = synchronized(retryLock) {
        val list = queue(repo)
        if (list.isEmpty()) { saveQueue(biz, repo, list); return@synchronized 0 }
        var sent = 0
        val keep = mutableListOf<Retry>()
        for (r in list) {
            if (r.next > now) { keep += r; continue }
            // Masajes (93): el recordatorio de una cita se arma de nuevo (si mientras tanto se canceló o pasó, ya no sale).
            if (r.citaId > 0) {
                when (s.citas.retry(biz, repo, r, now)) {
                    Result.SENT -> sent++
                    Result.RETRY -> {
                        val tries = r.tries + 1
                        if (tries < BACKOFF_MIN.size) keep += r.copy(tries = tries, next = now + BACKOFF_MIN[tries] * 60_000L)
                        else runCatching { s.control.waApptSet(r.citaRow, "error", detail = "Meta siguió ocupado") }
                    }
                    else -> {}
                }
                continue
            }
            val f = repo.db.fiadoQueries.byId(r.fiadoId).executeAsOneOrNull() ?: continue
            val t = Tpl.of(r.tpl) ?: continue
            val res: Sent? = if (t == Tpl.RECEIPT) {
                if (whyNot(repo, t, f.clientId, f.clientPhone) != null) null
                else sendTemplate(biz, repo, t.metaName, WhatsAppAuto.LANG, f.clientPhone, r.params, t.key, f.id, r.who).also {
                    if (it.result == Result.SENT) repo.applyLocal(Op.LogFiado(f.id, Fiados.EV_WHATSAPP, WhatsAppAuto.logText(t, "enviado")), r.who, "Nube", MAIN_BRANCH)
                }
            } else {
                // El recordatorio se arma de nuevo (si mientras tanto pagó, ya no sale).
                val row = repo.fiadoRowSync(f)
                if (!row.active || row.owed <= 0) null else fiadoReminder(biz, repo, row, s.fiados.link(biz, repo.currentSettings(), f.number), r.who).first
            }
            when (res?.result) {
                Result.SENT -> sent++
                Result.RETRY -> {
                    val tries = r.tries + 1
                    if (tries < BACKOFF_MIN.size) keep += r.copy(tries = tries, next = now + BACKOFF_MIN[tries] * 60_000L)
                    else repo.applyLocal(Op.LogFiado(f.id, Fiados.EV_WHATSAPP, "WhatsApp automático · no salió (Meta siguió ocupado) · ${t.title}: mándalo a mano"),
                        "WhatsApp automático", "Nube", MAIN_BRANCH)
                }
                else -> {}
            }
        }
        saveQueue(biz, repo, keep)
        sent
    }

    // ---------- Responder a un cliente (90) ----------

    /**
     * Texto libre a un cliente que acaba de escribir (dentro de las 24 horas de su mensaje no hace falta plantilla). Devuelve si
     * Meta lo aceptó. Masajes (93): la respuesta a los botones del recordatorio de la cita.
     */
    fun sendText(c: Creds, to: String, text: String): Boolean {
        val body = buildJsonObject {
            put("messaging_product", "whatsapp"); put("to", to.filter(Char::isDigit)); put("type", "text")
            putJsonObject("text") { put("body", text.take(1_000)) }
        }.toString()
        return call(c, "POST", "/${c.phoneNumberId}/messages", body).first in 200..299
    }

    /** Responde con texto libre a un mensaje de un cliente (Meta solo lo deja dentro de las 24 horas de su último mensaje). */
    fun reply(biz: Long, repo: Repository, msgId: Long, text: String, who: String): String {
        val c = creds(repo) ?: throw ApiError(HttpStatusCode.Conflict, "Primero conecta tu número de WhatsApp Business")
        val m = repo.db.fiadoQueries.msgById(msgId).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "Ese mensaje no existe")
        val body = text.trim().take(1_000).ifBlank { throw ApiError(HttpStatusCode.BadRequest, "Escribe la respuesta") }
        val last = repo.db.fiadoQueries.msgsAll().executeAsList().filter { it.phone == m.phone }.maxOfOrNull { it.createdAt } ?: m.createdAt
        if (clock() - last > 24 * 3_600_000L) throw ApiError(HttpStatusCode.Conflict, "Pasaron más de 24 horas de su último mensaje: respóndele desde tu WhatsApp")
        val req = buildJsonObject {
            put("messaging_product", "whatsapp"); put("to", m.phone.filter(Char::isDigit)); put("type", "text")
            putJsonObject("text") { put("body", body) }
        }.toString()
        val (code, resp) = call(c, "POST", "/${c.phoneNumberId}/messages", req)
        if (code !in 200..299) throw ApiError(HttpStatusCode.UnprocessableEntity, if (code == 599) "No se pudo hablar con Meta. Vuelve a probar." else "Meta no lo mandó: ${metaError(resp).message}")
        repo.applyLocal(Op.SetClientMsg(m.id, Fiados.MSG_ANSWERED, who), who, "Nube", MAIN_BRANCH)
        m.fiadoId?.let { repo.applyLocal(Op.LogFiado(it, Fiados.EV_WHATSAPP, "Le respondió: \"${body.take(80)}\" · $who"), who, "Nube", MAIN_BRANCH) }
        return "Respuesta enviada por WhatsApp"
    }

    /** "Recordar" desde la app: manda a los que puede y dice por qué no a los demás (esos se hacen a mano, como antes). */
    fun remind(biz: Long, repo: Repository, req: WaRemindReq, who: String): WaRemindReply {
        val st = repo.currentSettings()
        return WaRemindReply(req.ids.distinct().take(200).map { id ->
            val f = repo.db.fiadoQueries.byId(id).executeAsOneOrNull() ?: return@map WaRemindResult(id, false, "Ese fiado no existe")
            val r = repo.fiadoRowSync(f)
            if (!r.active || r.owed <= 0) return@map WaRemindResult(id, false, "No tiene cuotas pendientes")
            val (res, why) = fiadoReminder(biz, repo, r, s.fiados.link(biz, st, f.number), who)
            when (res?.result) {
                Result.SENT -> WaRemindResult(id, true)
                null -> WaRemindResult(id, false, why.orEmpty())
                Result.NO_WHATSAPP -> WaRemindResult(id, false, "No tiene WhatsApp en ese número")
                // Meta ocupado (90): queda en la fila y sale solo en unos minutos (no hay que mandarlo a mano).
                Result.RETRY -> {
                    enqueue(biz, repo, Retry(WhatsAppAuto.reminder(r, st.currencySymbol, "").first.key, id, emptyList(), who, next = clock() + BACKOFF_MIN[0] * 60_000L, first = clock()))
                    WaRemindResult(id, false, "Meta está ocupado: sale solo en unos minutos", queued = true)
                }
                Result.AUTH -> WaRemindResult(id, false, WhatsAppAuto.CHECK_TOKEN)
                Result.REJECTED -> WaRemindResult(id, false, res.detail.ifBlank { "Meta no lo mandó" })
            }
        })
    }

    /** ¿La orden pasó a "lista" (con los estados de este negocio, también los propios)? */
    fun becameReady(repo: Repository, before: String, after: String): Boolean {
        val defs = com.vitrinapos.data.RepairStatus.decode(repo.currentSettings().repairStatuses)
        fun ready(x: String) = (defs.firstOrNull { it.key == x }?.kind ?: if (x == com.vitrinapos.data.RepairStatus.READY) com.vitrinapos.data.StatusKind.READY else null) ==
            com.vitrinapos.data.StatusKind.READY
        return before != after && ready(after) && !ready(before)
    }

    /** Taller: al marcar la orden como lista, "Equipo listo" por WhatsApp automático (si el cliente aceptó). */
    fun repairReady(biz: Long, repo: Repository, repairId: Long, who: String): Sent? {
        val r = repo.db.repairQueries.selectById(repairId).executeAsOneOrNull() ?: return null
        val phone = r.clientPhone.ifBlank { r.clientId?.let { repo.db.clientQueries.selectById(it).executeAsOneOrNull()?.phone }.orEmpty() }
        if (whyNot(repo, Tpl.REPAIR_READY, r.clientId, phone) != null) return null
        val st = repo.currentSettings()
        val lines = repo.db.repairQueries.linesOf(r.id).executeAsList()
        val res = sendTemplate(biz, repo, Tpl.REPAIR_READY.metaName, WhatsAppAuto.LANG, phone, WhatsAppAuto.repairReady(st, r, RepairInfo.linesTotal(r, lines)),
            Tpl.REPAIR_READY.key, null, who)
        // Queda en el historial de la orden como el aviso a mano ("💬 Aviso por WhatsApp: Ya está listo"), por WhatsApp automático.
        if (res.result == Result.SENT) repo.applyLocal(Op.SetRepairStatus(r.id, r.status, RepairReturns.whatsAppNote(RepairMessages.READY_TITLE), "WhatsApp automático"),
            "WhatsApp automático", "Nube", MAIN_BRANCH)
        return res
    }

    // ---------- El webhook de Meta ----------

    /** Meta pregunta si el webhook es nuestro: contesta el "challenge" si la clave de verificación es la del negocio. */
    fun verify(biz: Long, mode: String?, token: String?, challenge: String?): String {
        if (!s.tenants.exists(biz)) throw ApiError(HttpStatusCode.NotFound, "No existe")
        val c = creds(s.tenants.repo(biz)) ?: throw ApiError(HttpStatusCode.Forbidden, "No conectado")
        if (mode != "subscribe" || token == null || !Secure.same(token, c.verifyToken) || challenge.isNullOrBlank()) throw ApiError(HttpStatusCode.Forbidden, "Clave de verificación incorrecta")
        return challenge.take(200)
    }

    /**
     * Lo que avisa Meta: cómo va cada mensaje (entregado, leído, no llegó), los clientes que responden "BAJA" y los cambios de
     * estado de las plantillas. Con la clave secreta de la app guardada, la firma X-Hub-Signature-256 tiene que cuadrar.
     */
    fun hook(biz: Long, body: ByteArray, signature: String?) {
        if (!s.tenants.exists(biz)) throw ApiError(HttpStatusCode.NotFound, "No existe")
        if (!hookLimit.allow("wa:$biz")) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados avisos")
        val repo = s.tenants.repo(biz)
        val c = creds(repo) ?: throw ApiError(HttpStatusCode.NotFound, "No conectado")
        if (c.appSecret.isNotBlank()) {
            val want = "sha256=" + hmac256(c.appSecret, body)
            if (signature == null || !Secure.same(signature.trim().lowercase(), want)) throw ApiError(HttpStatusCode.Unauthorized, "Firma incorrecta")
        }
        val root = runCatching { json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject }.getOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "No se pudo leer")
        val country = repo.currentSettings().whatsappCountry
        for (entry in root["entry"]?.jsonArray.orEmpty()) for (change in entry.jsonObject["changes"]?.jsonArray.orEmpty()) {
            val ch = change.jsonObject
            val value = ch["value"]?.jsonObject ?: continue
            when (ch["field"]?.jsonPrimitive?.contentOrNull) {
                "messages" -> {
                    value["statuses"]?.jsonArray.orEmpty().forEach { runCatching { status(biz, repo, it.jsonObject) }.onFailure { e -> log.warn("WhatsApp: aviso mal leído", e) } }
                    value["messages"]?.jsonArray.orEmpty().forEach { runCatching { inbound(biz, repo, c, it.jsonObject, country) }.onFailure { e -> log.warn("WhatsApp: mensaje mal leído", e) } }
                }
                "message_template_status_update" -> {
                    val t = Tpl.byMeta(value["message_template_name"]?.jsonPrimitive?.contentOrNull.orEmpty()) ?: continue
                    setTemplateStatus(repo, mapOf(t to WhatsAppAuto.metaStatus(value["event"]?.jsonPrimitive?.contentOrNull.orEmpty())))
                }
            }
        }
    }

    private val rank = mapOf("sent" to 1, "delivered" to 2, "read" to 3)

    /** Un aviso de cómo va un mensaje: se anota en el envío y, si es de un fiado, en sus mensajes (entregado, leído o no llegó). */
    private fun status(biz: Long, repo: Repository, st: JsonObject) {
        val wamid = st["id"]?.jsonPrimitive?.contentOrNull ?: return
        val new = st["status"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: return
        if (new !in setOf("sent", "delivered", "read", "failed")) return
        val old = s.control.waFind(biz, wamid) ?: return
        // Los avisos pueden llegar desordenados: "leído" no vuelve a "entregado".
        if (new != "failed" && (rank[new] ?: 0) <= (rank[old.status] ?: 0)) return
        val err = st["errors"]?.jsonArray?.firstOrNull()?.jsonObject
        val detail = err?.let { "${it["code"]?.jsonPrimitive?.contentOrNull.orEmpty()}: ${(it["error_data"]?.jsonObject?.get("details") ?: it["title"])?.jsonPrimitive?.contentOrNull.orEmpty()}" }.orEmpty()
        s.control.waSetStatus(old.id, new, detail)
        val t = Tpl.of(old.template) ?: return
        val fid = old.fiadoId ?: return
        // En los mensajes del fiado: la primera vez que llega (entregado o leído) y si no llegó.
        if (new == "failed" || old.status == "sent")
            repo.applyLocal(Op.LogFiado(fid, Fiados.EV_WHATSAPP, WhatsAppAuto.logText(t, WhatsAppAuto.stateText(new))), "WhatsApp automático", "Nube", MAIN_BRANCH)
    }

    /**
     * Un mensaje del cliente: si es "BAJA" (o "STOP"…), deja de recibir avisos y se le confirma. Cualquier otro (90) se guarda
     * en "Mensajes de clientes" (con su cliente y su fiado activo, si se sabe) para responderle.
     */
    private fun inbound(biz: Long, repo: Repository, c: Creds, m: JsonObject, country: String) {
        val from = m["from"]?.jsonPrimitive?.contentOrNull ?: return
        // Masajes (93): "Sí, confirmo" o "Necesito cambiarla" del recordatorio de una cita.
        if (m["type"]?.jsonPrimitive?.contentOrNull == "button" && s.citas.onButton(biz, repo, c, m, from, country)) return
        val text = when (m["type"]?.jsonPrimitive?.contentOrNull) {
            "text" -> m["text"]?.jsonObject?.get("body")?.jsonPrimitive?.contentOrNull
            "button" -> m["button"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            "image" -> "📷 (mandó una foto)"
            "audio" -> "🎤 (mandó una nota de voz)"
            "document" -> "📄 (mandó un documento)"
            "video" -> "🎬 (mandó un video)"
            "location" -> "📍 (mandó su ubicación)"
            else -> null
        } ?: return
        if (!WhatsAppAuto.isOptOut(text)) {
            val cl = repo.db.clientQueries.selectAll().executeAsList().firstOrNull { WhatsAppAuto.samePhone(it.phone, from, country) }
            val f = repo.db.fiadoQueries.active().executeAsList().lastOrNull { (cl != null && it.clientId == cl.id) || WhatsAppAuto.samePhone(it.clientPhone, from, country) }
            repo.applyLocal(Op.SaveClientMsg(cl?.id ?: f?.clientId, f?.id, from.filter(Char::isDigit), text.take(1_000)), "WhatsApp automático", "Nube", MAIN_BRANCH)
            return
        }
        val clients = repo.db.clientQueries.selectAll().executeAsList().filter { it.waOptIn == 1L && WhatsAppAuto.samePhone(it.phone, from, country) }
        for (cl in clients) {
            repo.applyLocal(Op.SaveClient(cl.id, cl.name, cl.phone, cl.email, cl.docId, cl.address, cl.notes, waOptIn = false), "WhatsApp automático", "Nube", MAIN_BRANCH)
            repo.db.fiadoQueries.active().executeAsList().filter { it.clientId == cl.id }.forEach { f ->
                repo.applyLocal(Op.LogFiado(f.id, Fiados.EV_WHATSAPP, "Pidió no recibir más avisos por WhatsApp (respondió \"${text.trim().take(20)}\")"), "WhatsApp automático", "Nube", MAIN_BRANCH)
            }
        }
        if (clients.isEmpty()) return
        // Respuesta dentro de la conversación que abrió el cliente (texto libre: no necesita plantilla).
        val body = buildJsonObject {
            put("messaging_product", "whatsapp"); put("to", from.filter(Char::isDigit)); put("type", "text")
            putJsonObject("text") { put("body", "Listo: no te mandaremos más avisos por WhatsApp. Si cambias de idea, avísale al negocio.") }
        }.toString()
        // De fondo: Meta espera la respuesta del webhook enseguida y no tiene que esperar a su propio envío.
        s.background.run("whatsapp-baja") { runCatching { call(c, "POST", "/${c.phoneNumberId}/messages", body) } }
    }

    companion object {
        /** Dónde se guarda lo secreto, cifrado, en la base del negocio (no se copia a los equipos). */
        const val KEY = "wa.cloud"

        /** La fila de reintentos de cada negocio (en su base) y la lista de negocios con algo en la fila (base central). */
        const val RETRY_KEY = "wa.retry"
        const val RETRY_BIZ = "whatsapp.reintentos"

        /** Las esperas entre intentos, en minutos (unas 4 horas en total). */
        val BACKOFF_MIN = listOf(5L, 15L, 30L, 60L, 120L)

        fun hmac256(secret: String, body: ByteArray): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(body).joinToString("") { "%02x".format(it) }
        }

        /** La clave de verificación del webhook de cada negocio (se muestra en la pantalla para pegarla en Meta). */
        fun newVerifyToken(): String = "vitrina-" + Secure.bytes(12).joinToString("") { "%02x".format(it) }
    }
}

/** Lo que hace quien maneja la configuración (la pantalla "WhatsApp automático") y el "Recordar" de los fiados. */
fun Route.whatsappApi(s: VitrinaServer, settingsManager: (ApplicationCall) -> Pair<Long, String>) {
    val wa = s.whatsapp
    get("/whatsapp") {
        val (biz, _) = settingsManager(call)
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(wa.status(biz, s.tenants.repo(biz)))
    }
    post("/whatsapp/cuenta") {
        val (biz, who) = settingsManager(call)
        val r = call.receive<WaAccountReq>()
        val repo = s.tenants.repo(biz)
        // Solo el precio por mensaje (sin claves nuevas y con la misma cuenta): no hace falta preguntarle a Meta.
        val c = wa.creds(repo)
        val rate = r.rate
        if (c != null && r.token.isBlank() && r.appSecret.isBlank() && r.phoneNumberId.filter(Char::isDigit) == c.phoneNumberId && r.wabaId.filter(Char::isDigit) == c.wabaId && rate != null)
            call.respond(wa.setRate(biz, repo, rate, who))
        else call.respond(wa.save(biz, repo, r, who))
    }
    post("/whatsapp/quitar") {
        val (biz, who) = settingsManager(call)
        call.respond(wa.remove(biz, s.tenants.repo(biz), who))
    }
    post("/whatsapp/probar") {
        val (biz, who) = settingsManager(call)
        call.respond(Message(message = wa.test(biz, s.tenants.repo(biz), call.receive<WaTestReq>().to, who)))
    }
    post("/whatsapp/plantillas/crear") {
        val (biz, who) = settingsManager(call)
        call.respond(wa.createTemplates(biz, s.tenants.repo(biz), who))
    }
    post("/whatsapp/plantillas/revisar") {
        val (biz, who) = settingsManager(call)
        call.respond(wa.refreshTemplates(biz, s.tenants.repo(biz), who))
    }
    post("/whatsapp/plantilla") {
        val (biz, who) = settingsManager(call)
        call.respond(wa.toggle(biz, s.tenants.repo(biz), call.receive<WaTemplateReq>(), who))
    }
    // Mejoras (90): responder a un cliente por WhatsApp automático (dentro de las 24 horas): quien cobra o maneja los fiados.
    post("/whatsapp/responder") {
        val ctx = s.device(call)
        val biz = ctx.claims.business
        val repo = s.tenants.repo(biz)
        val u = s.user(call, ctx, repo)
        val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
        if (users.isNotEmpty() && (u == null || !(Rules.can(u, Permission.COLLECT) || Rules.can(u, Permission.FIADOS))))
            throw ApiError(HttpStatusCode.Forbidden, "No tienes permiso para responder mensajes")
        val r = call.receive<com.vitrinapos.net.WaReplyReq>()
        call.respond(Message(message = wa.reply(biz, repo, r.msgId, r.text, u?.name ?: "Dueño")))
    }
    // "Recordar" de los fiados: quien cobra abonos o maneja los fiados.
    post("/whatsapp/recordar") {
        val ctx = s.device(call)
        val biz = ctx.claims.business
        val repo = s.tenants.repo(biz)
        val u = s.user(call, ctx, repo)
        val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
        if (users.isNotEmpty() && (u == null || !(Rules.can(u, Permission.COLLECT) || Rules.can(u, Permission.FIADOS))))
            throw ApiError(HttpStatusCode.Forbidden, "No tienes permiso para mandar recordatorios")
        call.respond(wa.remind(biz, repo, call.receive<WaRemindReq>(), u?.name ?: "Dueño"))
    }
    // El webhook de cada negocio (lo llama Meta: sin sesión). GET para verificar, POST con los avisos.
    get("/whatsapp/webhook/{biz}") {
        val biz = call.parameters["biz"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
        val p = call.request.queryParameters
        call.respondText(wa.verify(biz, p["hub.mode"], p["hub.verify_token"], p["hub.challenge"]), ContentType.Text.Plain)
    }
    post("/whatsapp/webhook/{biz}") {
        val biz = call.parameters["biz"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
        val len = call.request.header("Content-Length")?.toLongOrNull()
        if (len != null && len > 512 * 1024) throw ApiError(HttpStatusCode.PayloadTooLarge, "Demasiado grande")
        val body = call.receiveChannel().toInputStream().use { it.readLimited(512 * 1024 + 1) }
        if (body.size > 512 * 1024) throw ApiError(HttpStatusCode.PayloadTooLarge, "Demasiado grande")
        wa.hook(biz, body, call.request.header("X-Hub-Signature-256"))
        call.respondText("ok", ContentType.Text.Plain)
    }
}
