package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.LineInput
import com.vitrinapos.data.Op
import com.vitrinapos.data.Packs
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.data.Totals
import com.vitrinapos.data.fullName
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.Message
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.host
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// ================= Pantalla para los clientes (farmacia) =================
// La TV abre dirección/tv, escribe el código de 4 dígitos que da la app y queda en /tv/ver#<negocio>.<clave>
// (la clave va después del #: el navegador no la manda en la dirección de la página). La página pide sus datos a
// /v1/tv/<negocio>/… con la clave, se actualiza sola y guarda los videos en su caché para no bajarlos cada vuelta.

@Serializable data class TvMediaOut(val url: String, val kind: String, val seconds: Int, val title: String)
/** Una fila de una tarjeta. [short]: el nombre corto (horario: "Lun – Sáb"). */
@Serializable data class TvRow(val label: String, val value: String, val strong: Boolean = false, val short: String = "")
/** Un producto en oferta: [price] lo que cuesta ("RD$ 375" o "2 por RD$ 750") y [was] el precio normal tachado (vacío = no hay). */
@Serializable data class TvOffer(val name: String, val price: String, val photo: String = "", val was: String = "")
@Serializable data class TvData(
    val name: String, val initials: String, val logo: String, val address: String, val phone: String, val template: Int, val sound: Boolean,
    val media: List<TvMediaOut>, val hours: List<TvRow>, val open: Boolean? = null, val openText: String = "",
    val insurers: List<String>, val services: List<TvRow>, val pharmacist: String, val ticker: List<String>, val offers: List<TvOffer>,
    /** WhatsApp para pedir a domicilio: el número para mostrar y su QR (imagen). Vacíos = apagado. */
    val whatsapp: String, val qr: String, val cart: Boolean, val turns: Boolean, val currency: String = "RD$",
    val now: Long = 0, val version: String = "",
)
/** Lo que cambia a cada rato: la compra que se está cobrando y el turno. */
@Serializable data class TvLiveOut(val now: Long, val cart: CustomerTv.LiveCart? = null, val turn: Int = 0)
@Serializable data class TvOpenReq(val code: String = "")
@Serializable data class TvOpenReply(val token: String)
@Serializable data class TvLinkReq(val renew: Boolean = false)

class PantallaTv(private val s: VitrinaServer) {
    /** Lo que llega de la caja: vive en memoria (si el servidor se reinicia, la próxima compra lo repone). */
    private class Live(@Volatile var cart: CustomerTv.LiveCart? = null, @Volatile var cartAt: Long = 0, @Volatile var turn: Int = 0, @Volatile var seenAt: Long = 0)
    private val live = ConcurrentHashMap<Long, Live>()
    private fun live(biz: Long) = live.getOrPut(biz) { Live() }

    /** Intentos con el código de 4 dígitos: pocos por dirección (para que no se adivine probando). */
    val codeLimit = RateLimiter(CODE_TRIES, 10 * 60_000L)
    /** La TV pide sus datos cada pocos segundos. */
    private val pageLimit = RateLimiter(300)
    private val json = Json { encodeDefaults = true }

    fun dir(biz: Long) = s.tenants.dir(biz).resolve("pantalla").apply { mkdirs() }

    private fun planOk(biz: Long): Boolean {
        val ent = s.entitlements(biz)
        val st = PlanState.valueOf(ent.state)
        return Modules.TV in ent.modules && st != PlanState.SUSPENDED && st != PlanState.READ_ONLY && s.control.business(biz)?.suspended != true
    }

    /** Para la app: el plan tiene que traer la pantalla. */
    fun requirePlan(biz: Long) {
        if (Modules.TV !in s.entitlements(biz).modules)
            throw ApiError(HttpStatusCode.Forbidden, "Tu plan no incluye la pantalla para clientes. Puedes verla en Mi plan y activarla.")
    }

    // ---------- Código y enlace ----------

    private fun codeKey(code: String) = "tv-codigo:$code"

    /** Dirección corta donde se escribe el código (el dominio de la página, sin "api."). */
    fun address(host: String) = host.lowercase().removePrefix("api.").removePrefix("reservas.").removePrefix("www.") + "/tv"

    fun link(call: ApplicationCall, biz: Long, st: AppSettings): CustomerTv.Link {
        val code = st.tvCode.takeIf { it.isNotBlank() && s.control.setting(codeKey(it)) == biz.toString() && st.tvKey.isNotBlank() } ?: return CustomerTv.Link()
        return CustomerTv.Link(code, address(call.request.host()), call.siteOrigin() + "/tv/ver#$biz.${st.tvKey}")
    }

    /**
     * Da (o cambia) el código: el anterior y su enlace dejan de funcionar enseguida. Se guarda en la configuración del
     * negocio para que todos sus equipos lo vean.
     */
    fun newCode(repo: Repository, biz: Long, who: String, device: String, branch: Long): String = synchronized(this) {
        val old = repo.currentSettings().tvCode
        if (old.isNotBlank() && s.control.setting(codeKey(old)) == biz.toString()) s.control.setSetting(codeKey(old), "")
        var code: String
        var tries = 0
        do {
            code = (1000 + java.security.SecureRandom().nextInt(9000)).toString()
            tries++
        } while (!s.control.setting(codeKey(code)).isNullOrBlank() && tries < 200)
        if (tries >= 200) throw ApiError(HttpStatusCode.ServiceUnavailable, "No hay códigos libres ahora. Inténtalo en un rato.")
        s.control.setSetting(codeKey(code), biz.toString())
        repo.applyLocal(Op.SaveSettings(mapOf("tvCode" to code, "tvKey" to Secure.code(24).lowercase())), who, device, branch)
        code
    }

    /** Apaga la pantalla: el código y el enlace dejan de funcionar. */
    fun off(repo: Repository, biz: Long, who: String, device: String, branch: Long) = synchronized(this) {
        val old = repo.currentSettings().tvCode
        if (old.isNotBlank() && s.control.setting(codeKey(old)) == biz.toString()) s.control.setSetting(codeKey(old), "")
        repo.applyLocal(Op.SaveSettings(mapOf("tvCode" to "", "tvKey" to "")), who, device, branch)
    }

    /** La TV escribió el código: devuelve "<negocio>.<clave>" para abrir la página. */
    fun open(call: ApplicationCall, code: String): String {
        if (!codeLimit.allow("tv:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera unos minutos y vuelve a probar.")
        val clean = code.filter(Char::isDigit)
        val wrong = ApiError(HttpStatusCode.NotFound, "Ese código no es válido. Mira el código en el programa: Farmacia → Pantalla para clientes.")
        if (clean.length != 4) throw wrong
        val biz = s.control.setting(codeKey(clean))?.toLongOrNull() ?: throw wrong
        if (!s.tenants.exists(biz)) throw wrong
        val st = s.tenants.repo(biz).currentSettings()
        if (st.tvCode != clean || st.tvKey.isBlank()) throw wrong
        if (!planOk(biz)) throw ApiError(HttpStatusCode.Gone, "La pantalla para clientes no está incluida en el plan de este negocio.")
        return "$biz.${st.tvKey}"
    }

    // ---------- Lo que pide la TV ----------

    private class Biz(val id: Long, val repo: Repository, val st: AppSettings, val key: String)

    private fun biz(call: ApplicationCall, id: String, key: String): Biz {
        if (!pageLimit.allow("tvp:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados pedidos. Espera un momento.")
        val bad = ApiError(HttpStatusCode.NotFound, "Este enlace de la pantalla ya no sirve. Escribe el código nuevo que sale en el programa.")
        val biz = id.toLongOrNull() ?: throw bad
        if (!s.tenants.exists(biz)) throw bad
        val repo = s.tenants.repo(biz)
        val st = repo.currentSettings()
        if (st.tvKey.isBlank() || key.isBlank() || !Secure.same(st.tvKey, key)) throw bad
        if (!planOk(biz)) throw ApiError(HttpStatusCode.Gone, "La pantalla para clientes no está incluida en el plan de este negocio.")
        return Biz(biz, repo, st, key)
    }

    fun data(call: ApplicationCall, id: String, key: String): TvData {
        val b = biz(call, id, key)
        val st = b.st
        val base = "/v1/tv/${b.id}"
        val q = "?k=${b.key}"
        val media = CustomerTv.parseMedia(st.tvMedia).filter { File(dir(b.id), it.file).isFile }.map {
            TvMediaOut("$base/medio/${it.file}$q", it.kind, it.seconds.coerceIn(3, 120), it.title)
        }
        val hours = CustomerTv.parseHours(st.tvHours)
        val t = Time.local(Time.now())
        val open = CustomerTv.openNow(hours, Bookings.dayNumber(t.dayOfWeek), t.hour * 60 + t.minute)
        val insurers = if (st.tvInsurers) b.repo.db.insuranceQueries.insurers().executeAsList().filter { it.active == 1L }.map { it.name.trim() }.filter { it.isNotEmpty() }.take(12) else emptyList()
        val offers = if (!st.tvOffers) emptyList() else st.tvOfferIds.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct().take(CustomerTv.MAX_OFFERS).mapNotNull { pid ->
            val p = b.repo.db.productQueries.selectById(pid).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: return@mapNotNull null
            fun total(price: Long) = Totals.compute(listOf(LineInput(1.0, price, p.taxable == 1L, p.taxRate)), 0, st.taxRate, st.pricesIncludeTax).total
            val photo = p.imagePath?.let { b.repo.imageFile(it) }?.let { "$base/foto/${it.name}$q" }.orEmpty()
            val (price, was) = CustomerTv.offerPrice(total(p.price), Packs.deals(p).map { it.qty to total(it.price) }, st.currencySymbol)
            TvOffer(p.fullName.take(60), price, photo, was)
        }
        val wa = if (st.tvWhatsapp) whatsappNumber(st.phone, st.whatsappCountry).orEmpty() else ""
        val qr = if (wa.isBlank()) "" else "data:image/svg+xml;base64," + java.util.Base64.getEncoder().encodeToString(Reservas.qrSvg("https://wa.me/$wa").toByteArray())
        val name = st.businessName.ifBlank { s.control.business(b.id)?.name.orEmpty() }
        val template = st.tvTemplate.coerceIn(1, CustomerTv.FULL)
        // Con la pantalla completa no sale la compra en vivo ni el turno: la TV no los pide.
        val liveOn = CustomerTv.showsLive(template)
        val data = TvData(
            name, name.split(' ').filter { it.isNotBlank() && it.first().isLetterOrDigit() }.take(2).joinToString("") { it.first().uppercase() },
            st.logoPath?.let { b.repo.imageFile(it) }?.let { "$base/foto/${it.name}$q" }.orEmpty(),
            st.address.trim(), st.phone.trim(), template, st.tvSound, media,
            hours.map { TvRow(it.label, CustomerTv.rangeText(it), short = it.short) }, open?.first, open?.second.orEmpty(),
            insurers, CustomerTv.parseServices(st.tvServices).map { TvRow(it.name, CustomerTv.priceText(it.price, st.currencySymbol), it.price == 0L) },
            st.tvPharmacist.trim(), CustomerTv.tickerLines(st.tvTicker), offers, if (wa.isBlank()) "" else st.phone.trim(), qr,
            st.tvLiveCart && liveOn, st.tvTurns && liveOn,
            st.currencySymbol.trim().ifBlank { "RD$" },
        )
        return data.copy(now = Time.now(), version = Secure.sha256(json.encodeToString(TvData.serializer(), data)).take(16))
    }

    fun liveOut(call: ApplicationCall, id: String, key: String): TvLiveOut {
        val b = biz(call, id, key)
        val l = live(b.id)
        val now = System.currentTimeMillis()
        l.seenAt = now
        val c = l.cart
        val age = now - l.cartAt
        val liveOn = CustomerTv.showsLive(b.st.tvTemplate)
        val show = when {
            c == null || !b.st.tvLiveCart || !liveOn -> null
            c.state == CustomerTv.OPEN && age < 15 * 60_000L -> c
            c.state == CustomerTv.PAID && age < PAID_MS -> c
            else -> null
        }
        return TvLiveOut(Time.now(), show, if (b.st.tvTurns && liveOn) l.turn else 0)
    }

    /** La caja manda la compra (o el turno). Contesta si hay una TV mirando. */
    fun liveIn(biz: Long, r: CustomerTv.LiveReq): CustomerTv.LiveReply {
        val l = live(biz)
        r.cart?.let { l.cart = CustomerTv.clean(it); l.cartAt = System.currentTimeMillis() }
        r.turn?.let { l.turn = it.coerceIn(0, 9999) }
        return CustomerTv.LiveReply(System.currentTimeMillis() - l.seenAt < ACTIVE_MS)
    }

    /** Un video o una foto de la lista (solo los que están en la lista). */
    fun mediaFile(call: ApplicationCall, id: String, key: String, file: String): File {
        val b = biz(call, id, key)
        if (!CustomerTv.FILE.matches(file) || CustomerTv.parseMedia(b.st.tvMedia).none { it.file == file }) throw ApiError(HttpStatusCode.NotFound, "No existe")
        return File(dir(b.id), file).takeIf { it.isFile } ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    /** El logo y las fotos de los productos en oferta (ninguna otra). */
    fun photo(call: ApplicationCall, id: String, key: String, name: String): File {
        val b = biz(call, id, key)
        val allowed = buildSet {
            b.st.logoPath?.let { add(File(it).name) }
            if (b.st.tvOffers) b.st.tvOfferIds.split(',').mapNotNull { it.trim().toLongOrNull() }.take(CustomerTv.MAX_OFFERS).forEach { pid ->
                b.repo.db.productQueries.selectById(pid).executeAsOneOrNull()?.imagePath?.let { add(File(it).name) }
            }
        }
        if (name !in allowed) throw ApiError(HttpStatusCode.NotFound, "No existe")
        return b.repo.imageFile(name) ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    // ---------- Videos y fotos que sube la app ----------

    /** Guarda lo que se sube (por partes, sin cargarlo en memoria) si es un video MP4 o una foto JPG, PNG o WebP. */
    suspend fun upload(call: ApplicationCall, biz: Long): CustomerTv.Uploaded {
        val size = call.request.header("Content-Length")?.toLongOrNull() ?: throw ApiError(HttpStatusCode.LengthRequired, "Falta el tamaño del archivo")
        val maxVideo = CustomerTv.MAX_VIDEO_MB * 1_048_576L
        if (size <= 0) throw ApiError(HttpStatusCode.BadRequest, "El archivo está vacío")
        if (size > maxVideo) throw ApiError(HttpStatusCode.PayloadTooLarge, "El archivo pesa demasiado: el máximo es ${CustomerTv.MAX_VIDEO_MB} MB por video.")
        val d = dir(biz)
        cleanup(biz)
        val used = d.listFiles()?.filter { it.isFile && !it.name.endsWith(".subiendo") }?.sumOf { it.length() } ?: 0L
        if (used + size > CustomerTv.MAX_TOTAL_MB * 1_048_576L)
            throw ApiError(HttpStatusCode.PayloadTooLarge, "Ya se usaron ${used / 1_048_576} MB de ${CustomerTv.MAX_TOTAL_MB} MB para la pantalla. Quita algún video que ya no uses.")
        if ((CustomerTv.parseMedia(s.tenants.repo(biz).currentSettings().tvMedia).size) >= CustomerTv.MAX_ITEMS)
            throw ApiError(HttpStatusCode.Conflict, "La lista ya tiene ${CustomerTv.MAX_ITEMS} videos y fotos. Quita alguno para agregar otro.")
        val tmp = File(d, Secure.code(16).lowercase() + ".subiendo")
        try {
            var n = 0L
            val head = ByteArray(16)
            tmp.outputStream().use { out ->
                call.receiveChannel().toInputStream().use { inp ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val r = inp.read(buf)
                        if (r < 0) break
                        if (n < 16) System.arraycopy(buf, 0, head, n.toInt(), minOf(r.toLong(), 16 - n).toInt())
                        n += r
                        if (n > maxVideo) throw ApiError(HttpStatusCode.PayloadTooLarge, "El archivo pesa demasiado: el máximo es ${CustomerTv.MAX_VIDEO_MB} MB por video.")
                        out.write(buf, 0, r)
                    }
                }
            }
            if (n != size) throw ApiError(HttpStatusCode.BadRequest, "El archivo no llegó completo. Vuelve a intentarlo.")
            val ext = CustomerTv.sniff(head) ?: throw ApiError(HttpStatusCode.UnsupportedMediaType, "Ese archivo no es un video MP4 ni una foto JPG, PNG o WebP.")
            if (ext != "mp4" && n > CustomerTv.MAX_PHOTO_MB * 1_048_576L) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado: el máximo es ${CustomerTv.MAX_PHOTO_MB} MB.")
            val name = Secure.code(20).lowercase() + "." + ext
            if (!tmp.renameTo(File(d, name))) throw IllegalStateException("No se pudo guardar el archivo")
            return CustomerTv.Uploaded(name, n, CustomerTv.kindOf(ext))
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun remove(biz: Long, file: String) {
        if (!CustomerTv.FILE.matches(file)) throw ApiError(HttpStatusCode.BadRequest, "Nombre no válido")
        File(dir(biz), file).delete()
    }

    /** Lo subido que nunca se agregó a la lista (o se quitó) se borra después de un día. */
    fun cleanup(biz: Long, now: Long = System.currentTimeMillis()) {
        val inList = CustomerTv.parseMedia(s.tenants.repo(biz).currentSettings().tvMedia).map { it.file }.toSet()
        dir(biz).listFiles()?.filter { it.isFile && it.name !in inList && now - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
    }

    // ---------- Página ----------

    fun file(name: String): Pair<String, ContentType>? = when (name) {
        "tv.js" -> javaClass.getResource("/pantalla/tv.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        "tv.css" -> javaClass.getResource("/pantalla/tv.css")?.readText()?.let { it to ContentType.Text.CSS }
        else -> null
    }
    fun page(): String = javaClass.getResource("/pantalla/index.html")?.readText() ?: "<h1>Pantalla</h1>"

    companion object {
        /** Intentos con el código cada 10 minutos por dirección. */
        const val CODE_TRIES = 10
        /** Una TV que preguntó en este tiempo cuenta como encendida. */
        const val ACTIVE_MS = 90_000L
        /** Lo que se ve "¡Gracias por su compra!" al cobrar. */
        const val PAID_MS = 8_000L
    }
}

private suspend fun ApplicationCall.tvPage(text: String, type: ContentType) {
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("Cache-Control", if (type == ContentType.Text.Html) "no-store" else "public, max-age=600")
    respondText(text, type)
}

/** La página de la TV (en cualquier dominio del servidor: facturaprord.online/tv). */
fun Route.pantallaRoutes(tv: PantallaTv) {
    get("/tv") { call.tvPage(tv.page(), ContentType.Text.Html) }
    get("/tv/") { call.tvPage(tv.page(), ContentType.Text.Html) }
    get("/tv/ver") { call.tvPage(tv.page(), ContentType.Text.Html) }
    get("/tv-app/{archivo}") {
        val (text, type) = tv.file(call.parameters["archivo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.tvPage(text, type)
    }
}

/** Lo que piden la TV y la app (dentro de /v1). */
fun Route.pantallaApi(s: VitrinaServer, tv: PantallaTv) {
    /** Quien cambia la pantalla: el dueño con su correo o un usuario con permiso de Configuración. Negocio, nombre, equipo y sucursal. */
    suspend fun ApplicationCall.manager(): Triple<Long, String, Pair<String, Long>> {
        val c = bearer()?.let { Secure.verify(s.config.tokenSecret, it) } ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo")
        if (c.kind == "dueño") { tv.requirePlan(c.business); return Triple(c.business, "Dueño", "Nube" to com.vitrinapos.data.MAIN_BRANCH) }
        val ctx = s.device(this)
        val repo = s.tenants.repo(ctx.claims.business)
        val users = repo.db.appUserQueries.selectAll().executeAsList().filter { it.active == 1L }
        val u = s.user(this, ctx, repo)
        if (users.isNotEmpty() && (u == null || !Rules.can(u, Permission.SETTINGS)))
            throw ApiError(HttpStatusCode.Forbidden, "Solo el administrador cambia la pantalla para clientes")
        tv.requirePlan(ctx.claims.business)
        return Triple(ctx.claims.business, u?.name ?: "Dueño", ctx.device.name to ctx.device.branchId)
    }

    // ---------- La TV ----------
    post("/tv/abrir") {
        val r = runCatching { call.receive<TvOpenReq>() }.getOrNull() ?: TvOpenReq()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(TvOpenReply(tv.open(call, r.code)))
    }
    get("/tv/{negocio}/datos") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(tv.data(call, call.parameters["negocio"]!!, call.request.queryParameters["k"].orEmpty()))
    }
    get("/tv/{negocio}/vivo") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(tv.liveOut(call, call.parameters["negocio"]!!, call.request.queryParameters["k"].orEmpty()))
    }
    get("/tv/{negocio}/medio/{archivo}") {
        val f = tv.mediaFile(call, call.parameters["negocio"]!!, call.request.queryParameters["k"].orEmpty(), call.parameters["archivo"].orEmpty())
        // El nombre cambia si cambia el archivo: la TV lo guarda para siempre.
        call.response.headers.append("Cache-Control", "private, max-age=31536000, immutable")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondFile(f)
    }
    get("/tv/{negocio}/foto/{nombre}") {
        val f = tv.photo(call, call.parameters["negocio"]!!, call.request.queryParameters["k"].orEmpty(), call.parameters["nombre"].orEmpty())
        call.response.headers.append("Cache-Control", "private, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondFile(f)
    }

    // ---------- La app ----------
    get("/tv/enlace") {
        val (biz, _, _) = call.manager()
        call.respond(tv.link(call, biz, s.tenants.repo(biz).currentSettings()))
    }
    post("/tv/enlace") {
        // Da el código (o lo cambia si se pide): el anterior deja de funcionar.
        val (biz, who, dev) = call.manager()
        val r = runCatching { call.receive<TvLinkReq>() }.getOrNull() ?: TvLinkReq()
        val repo = s.tenants.repo(biz)
        val cur = tv.link(call, biz, repo.currentSettings())
        if (cur.code.isBlank() || r.renew) tv.newCode(repo, biz, who, dev.first, dev.second)
        call.respond(tv.link(call, biz, repo.currentSettings()))
    }
    post("/tv/enlace/apagar") {
        val (biz, who, dev) = call.manager()
        tv.off(s.tenants.repo(biz), biz, who, dev.first, dev.second)
        call.respond(CustomerTv.Link())
    }
    put("/tv/medios") {
        val (biz, _, _) = call.manager()
        call.respond(tv.upload(call, biz))
    }
    post("/tv/medios/{archivo}/quitar") {
        val (biz, _, _) = call.manager()
        tv.remove(biz, call.parameters["archivo"].orEmpty())
        call.respond(Message(message = "Quitado"))
    }
    post("/tv/vivo") {
        // La compra que se está cobrando: la manda cualquier caja del negocio (sin datos del cliente).
        val ctx = s.device(call)
        if (Modules.TV !in s.entitlements(ctx.claims.business).modules) return@post call.respond(CustomerTv.LiveReply(false))
        call.respond(tv.liveIn(ctx.claims.business, call.receive<CustomerTv.LiveReq>()))
    }
}
