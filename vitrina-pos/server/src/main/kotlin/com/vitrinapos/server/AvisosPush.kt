package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Shop
import com.vitrinapos.data.lines
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.net.ErrorBody
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

// ================= Vitrina Pedidos: "Avísame en este celular" (Web Push) =================
// El cliente enciende el interruptor en el seguimiento de su pedido (o en Cuenta): el navegador le pide permiso, se suscribe
// al servicio de avisos de su celular con la llave pública VAPID de este servidor y nos da la dirección de ese servicio y dos
// llaves públicas. Cuando el pedido cambia (lo aceptan, sale, llega, se anula o falta algo), la nube arma el aviso, lo cifra
// para ese celular y lo manda en un hilo aparte (nunca dentro del pedido del equipo: incidente del 11/12). Llega aunque la
// app esté cerrada; al tocarlo abre el seguimiento del pedido.

@Serializable data class PushKey(val key: String)
@Serializable data class PushSubReq(val endpoint: String, val p256dh: String = "", val auth: String = "", val slug: String = "", val code: String = "")
@Serializable data class PushState(val on: Boolean, val message: String, val account: Boolean = false)

class AvisosPush(private val s: VitrinaServer, private val t: Tienda) {
    private val log = LoggerFactory.getLogger("avisos")

    /** Suscribirse o quitarse: pocas veces por minuto por dirección. */
    private val subLimit = RateLimiter(20)

    // ---------- Las llaves VAPID ----------

    /** Las llaves del servidor: la pública se da a la página; la privada se guarda cifrada con MASTER_KEY y nunca sale de aquí. */
    class Vapid(val publicRaw: ByteArray, val privateKey: ECPrivateKey) {
        val publicB64: String = WebPush.b64url(publicRaw)
    }

    /** Se crean una sola vez (la primera vez que hacen falta) y se guardan en la tabla ajuste: "pública.privada cifrada". */
    val vapid: Vapid by lazy { loadOrCreate() }

    private fun read(): String? = s.control.txOwn { c -> c.q("SELECT valor FROM ajuste WHERE clave = ?", KEY) { it.getString(1) }.firstOrNull() }

    private fun loadOrCreate(): Vapid {
        read()?.let { return open(it) }
        val kp = WebPush.newKeyPair()
        val pub = WebPush.b64url(WebPush.rawPublic(kp.public as ECPublicKey))
        val sealed = Base64.getEncoder().encodeToString(ServerPlatform.seal(s.config.masterKey, WebPush.rawPrivate(kp.private as ECPrivateKey)))
        // Si otro servidor las creó a la vez, se quedan las suyas (ON CONFLICT DO NOTHING) y se leen otra vez.
        s.control.txOwn { c -> c.u("INSERT INTO ajuste(clave, valor) VALUES (?, ?) ON CONFLICT (clave) DO NOTHING", KEY, "$pub.$sealed") }
        log.info("Avisos push: se crearon las llaves del servidor")
        return open(read()!!)
    }

    private fun open(v: String): Vapid {
        val pub = WebPush.unb64(v.substringBefore('.'))
        val priv = ServerPlatform.open(s.config.masterKey, Base64.getDecoder().decode(v.substringAfter('.')))
        return Vapid(pub, WebPush.privateKey(priv))
    }

    // ---------- Suscribirse y quitarse ----------

    private fun limit(call: ApplicationCall) {
        if (!subLimit.allow("avisos:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }

    /** El pedido del seguimiento (la clave es la prueba de que es suyo); null si no se mandó ninguno. */
    private fun order(r: PushSubReq): Pair<Long, String>? {
        if (r.slug.isBlank() && r.code.isBlank()) return null
        val code = r.code.trim().uppercase()
        val nf = ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        if (!Shop.validCode(code)) throw nf
        val b = runCatching { t.biz(r.slug, taking = false) }.getOrElse { throw nf }
        val o = b.repo.shopOrderByCode(code) ?: throw nf
        b.repo.db.deliveryQueries.byId(o.deliveryId).executeAsOneOrNull()?.takeIf { it.origin == DeliveryOrigin.APP } ?: throw nf
        return b.id to code
    }

    /** La sesión de la cuenta en este celular (su número en cliente_sesion), para que salir de la cuenta borre los avisos. */
    private fun sessionId(call: ApplicationCall, customer: Long): Long? {
        val token = call.bearer() ?: return null
        return s.control.txOwn { c -> c.q("SELECT id FROM cliente_sesion WHERE ficha_hash = ? AND cliente_id = ?", Secure.sha256(token), customer) { it.getLong(1) }.firstOrNull() }
    }

    fun subscribe(call: ApplicationCall, r: PushSubReq): PushState {
        limit(call)
        val endpoint = r.endpoint.trim()
        if (!WebPush.allowedEndpoint(endpoint)) throw ApiError(HttpStatusCode.BadRequest, "Este navegador no puede recibir avisos de Vitrina Pedidos")
        val p256dh = runCatching { WebPush.unb64(r.p256dh) }.getOrNull()?.takeIf { WebPush.validPublic(it) }
        val auth = runCatching { WebPush.unb64(r.auth) }.getOrNull()?.takeIf { it.size == 16 }
        if (p256dh == null || auth == null) throw ApiError(HttpStatusCode.BadRequest, "No se pudieron encender los avisos en este celular")
        val ord = order(r)
        val me = t.clientes.session(call)
        if (ord == null && me == null) throw ApiError(HttpStatusCode.Unauthorized, "Entra a tu cuenta de Vitrina Pedidos")
        val ses = me?.let { sessionId(call, it.id) }
        val device = Clientes.deviceName(call.request.header("User-Agent").orEmpty()).take(40)
        val k1 = WebPush.b64url(p256dh); val k2 = WebPush.b64url(auth)
        s.control.txOwn { c ->
            if (ord != null) c.u("INSERT INTO push_suscripcion(endpoint, p256dh, auth, negocio_id, codigo, equipo) VALUES (?, ?, ?, ?, ?, ?) " +
                "ON CONFLICT (endpoint, negocio_id, codigo) WHERE codigo IS NOT NULL DO UPDATE SET p256dh = EXCLUDED.p256dh, auth = EXCLUDED.auth, fallos = 0", endpoint, k1, k2, ord.first, ord.second, device)
            if (me != null && ses != null) c.u("INSERT INTO push_suscripcion(endpoint, p256dh, auth, cliente_id, sesion_id, equipo) VALUES (?, ?, ?, ?, ?, ?) " +
                "ON CONFLICT (endpoint, cliente_id) WHERE cliente_id IS NOT NULL DO UPDATE SET p256dh = EXCLUDED.p256dh, auth = EXCLUDED.auth, sesion_id = EXCLUDED.sesion_id, fallos = 0",
                endpoint, k1, k2, me.id, ses, device)
            // Como mucho 20 pedidos por celular (los más nuevos); las llaves nuevas valen para todas sus filas.
            c.u("DELETE FROM push_suscripcion WHERE endpoint = ? AND codigo IS NOT NULL AND id NOT IN (SELECT id FROM push_suscripcion WHERE endpoint = ? AND codigo IS NOT NULL ORDER BY id DESC LIMIT 20)", endpoint, endpoint)
            c.u("UPDATE push_suscripcion SET p256dh = ?, auth = ? WHERE endpoint = ?", k1, k2, endpoint)
        }
        cleanSometimes()
        return PushState(true, "Listo: te avisamos en este celular", account = me != null && ses != null)
    }

    fun unsubscribe(call: ApplicationCall, r: PushSubReq): PushState {
        limit(call)
        val endpoint = r.endpoint.trim()
        if (endpoint.isEmpty() || endpoint.length > 1_000) throw ApiError(HttpStatusCode.BadRequest, "Falta el celular")
        val ord = runCatching { order(r) }.getOrNull()
        val me = t.clientes.session(call)
        if (ord == null && me == null) throw ApiError(HttpStatusCode.Unauthorized, "Entra a tu cuenta de Vitrina Pedidos")
        s.control.txOwn { c ->
            if (ord != null) c.u("DELETE FROM push_suscripcion WHERE endpoint = ? AND negocio_id = ? AND codigo = ?", endpoint, ord.first, ord.second)
            if (me != null) c.u("DELETE FROM push_suscripcion WHERE endpoint = ? AND cliente_id = ?", endpoint, me.id)
        }
        return PushState(false, "Listo: ya no te avisamos en este celular")
    }

    // ---------- Cuando el pedido cambia ----------

    /** Cómo estaba un pedido de la app antes de la operación. */
    class Snap(val status: String, val lines: List<CartLine>)

    /** Los pedidos a domicilio que toca la operación (solo los que cambian lo que ve el cliente). */
    private fun ids(op: Op): List<Long> = when (op) {
        is Op.AcceptShopOrder -> listOf(op.deliveryId)
        is Op.RejectShopOrder -> listOf(op.deliveryId)
        is Op.MoveDelivery -> listOf(op.id)
        is Op.ChargeDelivery -> listOf(op.id)
        is Op.ReturnDelivery -> listOf(op.id)
        is Op.SaveDelivery -> listOfNotNull(op.id)
        else -> emptyList()
    }

    /** Antes de aplicar una operación de un equipo: cómo están sus pedidos de la app (null si no toca ninguno). Nunca lanza. */
    fun before(repo: Repository, op: Op): Map<Long, Snap>? = runCatching {
        val list = ids(op)
        if (list.isEmpty()) return null
        list.mapNotNull { id -> repo.db.deliveryQueries.byId(id).executeAsOneOrNull()?.takeIf { it.origin == DeliveryOrigin.APP }?.let { id to Snap(it.status, it.lines()) } }
            .toMap().takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** Después: si el cliente tiene que saberlo, se arma el aviso y se pone en la cola (se manda en otro hilo). Nunca lanza. */
    fun after(biz: Long, repo: Repository, before: Map<Long, Snap>?) {
        if (before == null) return
        for ((id, old) in before) runCatching {
            val d = repo.db.deliveryQueries.byId(id).executeAsOneOrNull() ?: return@runCatching
            val o = repo.shopOrderOf(id) ?: return@runCatching
            val b = t.bizById(biz) ?: return@runCatching
            val window = t.arriveWindow(b, o, d)?.let { (a, z) -> Tienda.windowText(a, z, short = true).replace("–", " y ") }
            val n = notice(b.name, d.number, old.status, d.status, window, o.rejectReason, d.returnReason, old.lines, d.lines(), b.settings.currencySymbol) ?: return@runCatching
            enqueue(Job(biz, b.settings.bookingSlug, o.code, o.customerId, n))
        }.onFailure { log.warn("Avisos push: no se armó el aviso del pedido {}", id, it) }
    }

    /** Un aviso: el texto, si es del estado (el nuevo reemplaza al de antes) o de algo que faltó (se queda aparte), y si el pedido terminó. */
    class Notice(val title: String, val body: String, val kind: String, val final: Boolean = false)

    class Job(val biz: Long, val slug: String, val code: String, val customer: Long?, val notice: Notice)

    // ---------- La cola y el envío ----------

    /** El envío al servicio de avisos: dirección, cabeceras y cuerpo; devuelve el código HTTP. Las pruebas lo cambian. */
    var http: (url: String, headers: Map<String, String>, body: ByteArray) -> Int = { url, headers, body ->
        val b = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(15)).POST(HttpRequest.BodyPublishers.ofByteArray(body))
        headers.forEach { (k, v) -> b.header(k, v) }
        client.send(b.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
    }
    private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build() }

    /** Dos hilos y una cola de 2,000: si se llena (el servicio de avisos no contesta), lo nuevo se descarta (es un aviso, no un dato). */
    private val pool = ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, LinkedBlockingQueue(2_000)) { r -> Thread(r, "avisos-push").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true); rejectedExecutionHandler = ThreadPoolExecutor.DiscardPolicy() }

    fun enqueue(job: Job) {
        runCatching { pool.execute { runCatching { deliver(job) }.onFailure { log.warn("Avisos push: no salió el aviso del pedido {}", job.code, it) } } }
    }

    /** La fila de los avisos (para Vigilancia). */
    fun info(): QueueInfo = QueueInfo("avisos", "Avisos al celular de Vitrina Pedidos", pool.queue.size + pool.activeCount)

    /** Para las pruebas: espera a que la cola se vacíe. */
    fun drain(timeoutMs: Long = 10_000) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end && (pool.queue.isNotEmpty() || pool.activeCount > 0)) Thread.sleep(20)
    }

    private class Sub(val endpoint: String, val p256dh: String, val auth: String)

    private fun deliver(job: Job) {
        val subs = s.control.txOwn { c ->
            c.q("SELECT DISTINCT ON (endpoint) endpoint, p256dh, auth FROM push_suscripcion WHERE (negocio_id = ? AND codigo = ?) OR (cliente_id IS NOT NULL AND cliente_id = ?) ORDER BY endpoint, id DESC",
                job.biz, job.code, job.customer ?: -1L) { Sub(it.getString(1), it.getString(2), it.getString(3)) }
        }
        if (subs.isNotEmpty()) {
            val payload = buildJsonObject {
                put("title", job.notice.title); put("body", job.notice.body)
                put("tag", "pedido-${job.code}" + if (job.notice.kind == FALTA) "-falta" else "")
                put("url", Tienda.shopPath(job.slug) + "/p/${job.code}")
                put("icon", "/tienda-app/icon-192.png")
            }.toString().toByteArray()
            for (sub in subs) send(sub, payload, (if (job.notice.kind == FALTA) "f" else "p") + job.code)
        }
        // El pedido terminó: ya no hay más avisos de él (los de la cuenta siguen para los próximos pedidos).
        if (job.notice.final) s.control.txOwn { c -> c.u("DELETE FROM push_suscripcion WHERE negocio_id = ? AND codigo = ?", job.biz, job.code) }
    }

    private val jwts = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun jwt(aud: String): String {
        val now = System.currentTimeMillis() / 1000
        jwts[aud]?.takeIf { it.first - now > 3_600 }?.let { return it.second }
        val exp = now + 12 * 3_600
        return WebPush.vapidJwt(aud, s.fiados.publicUrl.trimEnd('/').ifBlank { "https://vitrina" }, exp, vapid.privateKey).also { jwts[aud] = exp to it }
    }

    private fun send(sub: Sub, payload: ByteArray, topic: String) {
        if (!WebPush.allowedEndpoint(sub.endpoint)) { gone(sub.endpoint); return }
        val host = runCatching { URI(sub.endpoint).host }.getOrDefault("?")
        val code = runCatching {
            val body = WebPush.encrypt(payload, WebPush.unb64(sub.p256dh), WebPush.unb64(sub.auth))
            http(sub.endpoint, mapOf(
                "Authorization" to "vapid t=${jwt(WebPush.audience(sub.endpoint))}, k=${vapid.publicB64}",
                "Content-Encoding" to "aes128gcm", "Content-Type" to "application/octet-stream",
                "TTL" to TTL.toString(), "Urgency" to "high", "Topic" to topic.take(32),
            ), body)
        }.getOrElse { log.warn("Avisos push: {} no contestó ({})", host, it.javaClass.simpleName); -1 }
        when (code) {
            in 200..299 -> s.control.txOwn { c -> c.u("UPDATE push_suscripcion SET ultimo_ok = now(), fallos = 0 WHERE endpoint = ?", sub.endpoint) }
            404, 410 -> gone(sub.endpoint)
            else -> {
                if (code > 0) log.warn("Avisos push: {} contestó {}", host, code)
                s.control.txOwn { c ->
                    c.u("UPDATE push_suscripcion SET fallos = fallos + 1 WHERE endpoint = ?", sub.endpoint)
                    c.u("DELETE FROM push_suscripcion WHERE endpoint = ? AND fallos >= ?", sub.endpoint, MAX_FAILS)
                }
            }
        }
    }

    /** El celular ya no está suscrito (desinstaló, quitó el permiso…): se borra. */
    private fun gone(endpoint: String) = s.control.txOwn { c -> c.u("DELETE FROM push_suscripcion WHERE endpoint = ?", endpoint) }

    @Volatile private var lastClean = 0L
    /** Una vez por hora: los de pedidos de hace más de 3 días (el pedido ya terminó). */
    private fun cleanSometimes() {
        val now = System.currentTimeMillis()
        if (now - lastClean < 3_600_000) return
        lastClean = now
        runCatching { s.control.txOwn { c -> c.u("DELETE FROM push_suscripcion WHERE codigo IS NOT NULL AND creado < now() - interval '3 days'") } }
    }

    companion object {
        const val KEY = "push.vapid"
        const val ESTADO = "estado"
        const val FALTA = "falta"
        const val MAX_FAILS = 5
        /** El servicio guarda el aviso hasta 12 horas si el celular está apagado. */
        const val TTL = 43_200

        private fun names(list: List<String>): String = when (list.size) {
            0 -> ""; 1 -> list[0]; else -> list.dropLast(1).joinToString(", ") + " y " + list.last()
        }

        /**
         * El aviso que toca (o null): el pedido cambió de estado (lo aceptaron, salió, llegó, no lo recibió o se anuló) o, al
         * cambiar los productos mientras se prepara, algo no había (y qué le pusieron en su lugar). Textos como la maqueta.
         */
        fun notice(business: String, number: Long, oldStatus: String, newStatus: String, window: String?, rejectReason: String, returnReason: String,
                   oldLines: List<CartLine>, newLines: List<CartLine>, sym: String): Notice? {
            val title = "Vitrina Pedidos · $business"
            val n = "#$number"
            if (oldStatus != newStatus) return when (newStatus) {
                DeliveryStatus.PREP -> Notice(title, "✅ $business aceptó tu pedido $n y ya lo están preparando." + (window?.let { " Llega entre $it." } ?: ""), ESTADO)
                DeliveryStatus.OUT -> Notice(title, "🛵 Tu pedido $n va en camino." + (window?.let { " Llega entre $it." } ?: ""), ESTADO)
                DeliveryStatus.DONE -> Notice(title, "✅ Tu pedido $n se entregó. ¡Gracias por tu compra!", ESTADO, final = true)
                DeliveryStatus.BACK -> Notice(title, "↩️ No te pudimos entregar el pedido $n" + (returnReason.trim().takeIf { it.isNotEmpty() }?.let { ": $it" } ?: "") +
                    ". Escríbele a $business por WhatsApp.", ESTADO)
                DeliveryStatus.VOID -> Notice(title, if (rejectReason.isNotBlank()) "❌ $business no pudo tomar tu pedido $n: ${rejectReason.trim()}."
                    else "❌ Tu pedido $n se anuló" + (returnReason.trim().takeIf { it.isNotEmpty() && it != "Anulado" }?.let { ": $it" } ?: "") + ".", ESTADO, final = true)
                else -> null
            }
            if (newStatus !in DeliveryStatus.open) return null
            // Lo que ya no está (por producto) y lo que es nuevo: "No había X: te pusimos Y (mismo precio)."
            fun key(l: CartLine) = l.productId?.toString() ?: "n:" + l.name.trim().lowercase()
            val newKeys = newLines.map(::key).toSet(); val oldKeys = oldLines.map(::key).toSet()
            val gone = oldLines.filter { key(it) !in newKeys }.distinctBy(::key)
            val added = newLines.filter { key(it) !in oldKeys }.distinctBy(::key)
            if (gone.isEmpty()) return null
            val missing = names(gone.map { it.name.trim() })
            val body = if (added.isEmpty()) "⚠️ No había $missing: lo quitamos de tu pedido $n."
            else {
                val same = gone.size == 1 && added.size == 1 && gone[0].price == added[0].price
                val price = if (same) "mismo precio" else if (added.size == 1) Money.whole(added[0].price, sym) else "revisa el total"
                "⚠️ No había $missing: te pusimos ${names(added.map { it.name.trim() })} ($price)."
            }
            return Notice(title, body, FALTA)
        }
    }
}

/** Lo que pide la página para los avisos (dentro de /v1). */
fun Route.avisosApi(a: AvisosPush) {
    get("/avisos/llave") {
        call.response.headers.append("Cache-Control", "no-store")
        val key = runCatching { a.vapid.publicB64 }.getOrNull() ?: return@get call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody(error = "Los avisos no están listos. Inténtalo más tarde."))
        call.respond(PushKey(key))
    }
    post("/avisos/suscribir") { call.respond(a.subscribe(call, call.receive<PushSubReq>())) }
    post("/avisos/quitar") { call.respond(a.unsubscribe(call, call.receive<PushSubReq>())) }
}
