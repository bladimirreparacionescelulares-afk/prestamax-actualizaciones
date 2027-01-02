package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.LineInput
import com.vitrinapos.data.Op
import com.vitrinapos.data.Packs
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairPublicOut
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.repairCode
import com.vitrinapos.data.photoList
import com.vitrinapos.data.StatusKind
import com.vitrinapos.data.parseRepairCode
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
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// ================= Pantalla para los clientes =================
// La TV abre dirección/tv, escribe el código de 4 dígitos que da la app y queda en /tv/ver#<negocio>.<clave>
// (la clave va después del #: el navegador no la manda en la dirección de la página). La página pide sus datos a
// /v1/tv/<negocio>/… con la clave, se actualiza sola y guarda los videos en su caché para no bajarlos cada vuelta.
// La farmacia usa sus tarjetas de siempre; los demás negocios que venden productos, las tarjetas de su tipo (cards).

@Serializable data class TvMediaOut(val url: String, val kind: String, val seconds: Int, val title: String)
/** Una fila de una tarjeta. [short]: el nombre corto (horario: "Lun – Sáb"). */
@Serializable data class TvRow(val label: String, val value: String, val strong: Boolean = false, val short: String = "")
/**
 * Un producto en oferta: [price] lo que cuesta ("RD$ 375" o "2 por RD$ 750") y [was] el precio normal tachado (vacío = no hay).
 * [emoji]: un dibujito por si no tiene foto. [cat]: su categoría (el color y el dibujito si no tiene foto) y [note] la línea de
 * abajo ("la unidad", "servicio").
 */
@Serializable data class TvOffer(val name: String, val price: String, val photo: String = "", val was: String = "", val emoji: String = "",
    val cat: String = "", val note: String = "")
/**
 * Una tarjeta de los negocios que no son farmacia. [type]: el tipo (CustomerTv.Card), [css]: su color fijo. Según el tipo
 * lleva filas (servicios, reparaciones), [lines] (recargas, o el texto debajo del QR), [chips] (formas de pago, marcas),
 * [text] y [note] (crédito, garantía), [head] y [qr] (delivery, cotiza, estado de la reparación) o [products].
 */
@Serializable data class TvCard(
    val type: String, val title: String, val css: String, val rows: List<TvRow> = emptyList(), val lines: List<String> = emptyList(),
    val chips: List<String> = emptyList(), val text: String = "", val note: String = "", val head: String = "", val qr: String = "",
    val products: List<TvOffer> = emptyList(),
)
/**
 * Un producto de "Precios a la vista": [price] en grande, [note] debajo ("la libra · 30 por 250") y [offer] = sale "OFERTA".
 * [cat]: su categoría (los productos se agrupan por categoría en columnas).
 */
@Serializable data class TvPrice(val name: String, val price: String, val note: String = "", val photo: String = "", val emoji: String = "", val offer: Boolean = false,
    val cat: String = "",
    /** Ofertas: el precio de antes (tachado) y el letrero "OFERTA −17 %". Vacíos = sin oferta de precio. */
    val was: String = "", val badge: String = "")
@Serializable data class TvData(
    val name: String, val initials: String, val logo: String, val address: String, val phone: String, val template: Int, val sound: Boolean,
    val media: List<TvMediaOut>, val hours: List<TvRow>, val open: Boolean? = null, val openText: String = "",
    val insurers: List<String>, val services: List<TvRow>, val pharmacist: String, val ticker: List<String>, val offers: List<TvOffer>,
    /** WhatsApp para pedir a domicilio: el número para mostrar y su QR (imagen). Vacíos = apagado. */
    val whatsapp: String, val qr: String, val cart: Boolean, val turns: Boolean, val currency: String = "RD$",
    val now: Long = 0, val version: String = "",
    /** El tipo de negocio para la TV (FARMACIA = las tarjetas de siempre) y, en los demás, sus tarjetas en orden. */
    val kind: String = CustomerTv.PHARMACY, val tagline: String = "", val cards: List<TvCard> = emptyList(),
    /** Si sale el peso de la báscula en "Su compra"; "Precios a la vista"; el producto estrella (grande en el video si no hay videos). */
    val weight: Boolean = true, val prices: List<TvPrice> = emptyList(), val star: TvCard? = null,
    /** Vender y cobrar en caja: la TV pide "vivo" para mostrar "Pase a caja" cuando la caja llama un pedido. */
    val calls: Boolean = false,
    /** Los días que no abre ("Domingo" → "Cerrado"), para el horario. */
    val hoursOff: List<TvRow> = emptyList(),
    /** Solo video (plantilla 4): el logo y la hora pequeños en la esquina. */
    val corner: Boolean = false,
    /** Cómo se ve la tarjeta del turno (CustomerTv.turnStyle): FARMACIA, SPA, CARWASH o vacío. */
    val turnStyle: String = "",
)
/**
 * "PASE A CAJA · P-0157 · Juan M. · Caja 1": el pedido que la caja acaba de llamar (sale unos segundos sobre los anuncios).
 * [name]: el nombre para llamarlo, abreviado por privacidad (la TV la ve todo el local): primer nombre e inicial del
 * apellido (Orders.tvName). Si dos se llaman igual, los distingue el número, que sale grande encima. Vacío si no tiene.
 */
@Serializable data class TvCall(val number: String, val station: String = "", val at: Long = 0, val name: String = "")
/** Lo que cambia a cada rato: la compra que se está cobrando y el turno ([turnAt]: cuándo se llamó, también si se repite el mismo). */
@Serializable data class TvLiveOut(val now: Long, val cart: CustomerTv.LiveCart? = null, val turn: Int = 0, val call: TvCall? = null, val turnAt: Long = 0)
@Serializable data class TvOpenReq(val code: String = "")
@Serializable data class TvOpenReply(val token: String)
@Serializable data class TvLinkReq(val renew: Boolean = false)
class PantallaTv(private val s: VitrinaServer) {
    /**
     * Lo que llega de la caja: vive en memoria (si el servidor se reinicia, la próxima compra lo repone). Con áreas del
     * negocio, cada área tiene su compra ([carts], 0 = sin área) y cada TV anota cuándo miró ([seen], 0 = todo el negocio).
     */
    private class Cart(val cart: CustomerTv.LiveCart, val at: Long, val seq: Long)
    private val cartSeq = java.util.concurrent.atomic.AtomicLong()
    private class Live(val carts: ConcurrentHashMap<Long, Cart> = ConcurrentHashMap(), @Volatile var turn: Int = 0, val seen: ConcurrentHashMap<Long, Long> = ConcurrentHashMap(),
        @Volatile var turnAt: Long = 0)
    private val live = ConcurrentHashMap<Long, Live>()

    /** El área que muestra una TV: la de la dirección (".a2") o la que se eligió en la app; null = todo el negocio. */
    private fun tvArea(call: ApplicationCall, st: AppSettings): Long? =
        (call.request.queryParameters["area"]?.toLongOrNull() ?: st.tvArea).takeIf { st.areasOn && it > 0 }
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

    /** Dirección donde se escribe el código: la misma del servidor (api.…/tv). El dominio sin "api." es otra página y ahí /tv no abre. */
    fun address(host: String) = host.lowercase().removePrefix("www.") + "/tv"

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
        val wrong = ApiError(HttpStatusCode.NotFound, "Ese código no es válido. Mira el código en el programa: Pantalla para clientes.")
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
        val kind = CustomerTv.kindOf(st)
        val pharmacy = kind == CustomerTv.PHARMACY
        val on = CustomerTv.cardsOn(st)
        val ex = CustomerTv.parseExtra(st.tvExtra)
        val template = st.tvTemplate.coerceIn(1, CustomerTv.PRICES)
        // Con la pantalla completa o los precios no sale la compra en vivo ni el turno: la TV no los pide.
        val liveOn = CustomerTv.showsLive(template)

        // Áreas del negocio: la TV de un área muestra solo los productos de esa área (la de la dirección, ".a2", o la que se
        // eligió en la app). Sin áreas, o con "Todo el negocio", todos.
        val areaId = tvArea(call, st)
        val areaList = if (areaId == null) emptyList() else b.repo.db.areaQueries.selectAll().executeAsList()
        val area = areaList.firstOrNull { it.id == areaId }
        val cats = b.repo.db.categoryQueries.selectAll().executeAsList()
        val catName = cats.associate { it.id to it.name.trim() }
        fun inArea(p: com.vitrinapos.db.Product) = area == null || com.vitrinapos.data.Areas.of(p, cats, st, areaList) == area.id
        fun product(pid: Long) = b.repo.db.productQueries.selectById(pid).executeAsOneOrNull()?.takeIf { it.active == 1L && inArea(it) }
        fun total(p: com.vitrinapos.db.Product, price: Long) = Totals.compute(listOf(LineInput(1.0, price, p.taxable == 1L, p.taxRate)), 0, st.taxRate, st.pricesIncludeTax).total
        fun photoOf(p: com.vitrinapos.db.Product) = p.imagePath?.let { b.repo.imageFile(it) }?.let { "$base/foto/${it.name}$q" }.orEmpty()
        fun offerOf(p: com.vitrinapos.db.Product): TvOffer {
            // Con precio de oferta o descuento: el rebajado y el normal tachado; si no, la oferta por cantidad que le convenga al cliente.
            val (price, was) = if (com.vitrinapos.data.Offers.active(p)) CustomerTv.priceText(total(p, com.vitrinapos.data.Offers.effectivePrice(p)), st.currencySymbol, freeWord = false) to
                CustomerTv.priceText(total(p, p.price), st.currencySymbol, freeWord = false)
            else CustomerTv.offerPrice(total(p, p.price), Packs.deals(p).map { it.qty to total(p, it.price) }, st.currencySymbol)
            return TvOffer(p.fullName.take(60), price, photoOf(p), was, if (pharmacy) "" else CustomerTv.emojiFor(p.fullName),
                p.categoryId?.let(catName::get).orEmpty().take(40), if (p.isService == 1L) "servicio" else CustomerTv.unitNote(p.unit, null))
        }
        fun qrOf(text: String) = "data:image/svg+xml;base64," + java.util.Base64.getEncoder().encodeToString(Reservas.qrSvg(text).toByteArray())

        val offerIds = st.tvOfferIds.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct().take(CustomerTv.MAX_OFFERS)
        val offersOn = if (pharmacy) st.tvOffers else CustomerTv.Card.OFFERS in on
        val offers = if (!offersOn) emptyList() else offerIds.mapNotNull { pid -> product(pid)?.let(::offerOf) }
        val insurers = if (pharmacy && st.tvInsurers) b.repo.db.insuranceQueries.insurers().executeAsList().filter { it.active == 1L }.map { it.name.trim() }.filter { it.isNotEmpty() }.take(12) else emptyList()
        val wa = if (pharmacy && st.tvWhatsapp) whatsappNumber(st.phone, st.whatsappCountry).orEmpty() else ""
        val qr = if (wa.isBlank()) "" else qrOf("https://wa.me/$wa")
        val name = st.businessName.ifBlank { s.control.business(b.id)?.name.orEmpty() }

        // ---- Las tarjetas de los negocios que no son farmacia ----
        val cards = if (pharmacy) emptyList() else on.mapNotNull { c -> card(c, b, st, ex, kind, offers, hours, liveOn, call, ::product, ::offerOf, ::qrOf) }
        val star = cards.firstOrNull { it.type == CustomerTv.Card.STAR.name }
        val prices = if (template != CustomerTv.PRICES) emptyList() else ex.prices.take(CustomerTv.MAX_PRICES).mapNotNull { pid ->
            val p = product(pid) ?: return@mapNotNull null
            // Ofertas: mientras vale, el precio de la oferta con el normal tachado.
            val onOffer = com.vitrinapos.data.Offers.active(p)
            val unit = total(p, com.vitrinapos.data.Offers.effectivePrice(p))
            val deal = Packs.deals(p).map { it.qty to total(p, it.price) }.filter { (dq, dp) -> dq >= 2 && dp > 0 && dp < (unit * dq).toLong() }.minByOrNull { it.first }
            val note = ex.priceNotes[pid.toString()]?.trim()?.takeIf { it.isNotEmpty() } ?: if (p.isService == 1L) "servicio" else CustomerTv.unitNote(p.unit, deal)
            TvPrice(p.fullName.take(40), CustomerTv.priceText(unit, st.currencySymbol, freeWord = false), note.take(40), photoOf(p), CustomerTv.emojiFor(p.fullName),
                (offersOn && pid in offerIds) || onOffer, p.categoryId?.let(catName::get).orEmpty().take(40),
                was = if (onOffer) CustomerTv.priceText(total(p, p.price), st.currencySymbol, freeWord = false) else "",
                badge = if (onOffer) com.vitrinapos.data.Offers.badge(p).uppercase() else "")
        }
        val cart = if (pharmacy) st.tvLiveCart && liveOn else liveOn && (CustomerTv.Card.LIVE in on || CustomerTv.Card.SCALE in on)
        val data = TvData(
            name, name.split(' ').filter { it.isNotBlank() && it.first().isLetterOrDigit() }.take(2).joinToString("") { it.first().uppercase() },
            st.logoPath?.let { b.repo.imageFile(it) }?.let { "$base/foto/${it.name}$q" }.orEmpty(),
            st.address.trim(), st.phone.trim(), template, st.tvSound, media,
            hours.map { TvRow(it.label, CustomerTv.rangeText(it), short = it.short) }, open?.first, open?.second.orEmpty(),
            insurers, if (pharmacy) CustomerTv.parseServices(st.tvServices).map { TvRow(it.name, CustomerTv.priceText(it.price, st.currencySymbol), it.price == 0L) } else emptyList(),
            if (pharmacy) st.tvPharmacist.trim() else "",
            if (pharmacy || CustomerTv.Card.TICKER in on || template == CustomerTv.PRICES) CustomerTv.tickerLines(st.tvTicker) else emptyList(),
            offers, if (wa.isBlank()) "" else st.phone.trim(), qr,
            // El turno sale en todas las plantillas, siempre en el mismo lugar (también con solo video y los precios).
            cart, CustomerTv.turnsOn(st),
            st.currencySymbol.trim().ifBlank { "RD$" },
            kind = kind, tagline = (area?.name ?: st.businessTagline.trim()).take(60), cards = cards,
            weight = pharmacy || CustomerTv.Card.SCALE in on, prices = prices, star = star,
            calls = st.ordersOn,
            hoursOff = CustomerTv.closedDays(hours).map { TvRow(it.label, "Cerrado", short = it.short) },
            corner = st.tvCorner,
            turnStyle = CustomerTv.turnStyle(st),
        )
        return data.copy(now = Time.now(), version = Secure.sha256(json.encodeToString(TvData.serializer(), data)).take(16))
    }

    /** Arma una tarjeta con lo que tiene; null si no hay nada que mostrar (así no sale vacía). */
    private fun card(
        c: CustomerTv.Card, b: Biz, st: AppSettings, ex: CustomerTv.Extra, kind: String, offers: List<TvOffer>, hours: List<CustomerTv.Hours>, liveOn: Boolean,
        call: ApplicationCall, product: (Long) -> com.vitrinapos.db.Product?, offerOf: (com.vitrinapos.db.Product) -> TvOffer, qrOf: (String) -> String,
    ): TvCard? {
        fun card(title: String = c.title) = TvCard(c.name, title, c.css)
        val phone = st.phone.trim()
        return when (c) {
            CustomerTv.Card.OFFERS -> if (offers.isEmpty()) null else card(CustomerTv.offersTitle(ex, kind))
            CustomerTv.Card.HIGHLIGHTS -> ex.highlights.take(CustomerTv.MAX_HIGHLIGHTS).mapNotNull { product(it)?.let(offerOf)?.copy(was = "") }
                .takeIf { it.isNotEmpty() }?.let { card().copy(products = it) }
            CustomerTv.Card.STAR -> product(ex.star)?.let(offerOf)?.let { card().copy(products = listOf(it), note = ex.starNote.trim()) }
            CustomerTv.Card.LIVE -> if (liveOn) card() else null
            CustomerTv.Card.SCALE, CustomerTv.Card.TICKER, CustomerTv.Card.TURNS -> null
            CustomerTv.Card.HOURS -> if (hours.isEmpty()) null else card()
            CustomerTv.Card.DELIVERY -> {
                val wa = whatsappNumber(st.phone, st.whatsappCountry) ?: return null
                val title = ex.deliveryTitle.trim()
                card().copy(head = title.ifBlank { "Pide por WhatsApp" }, qr = qrOf("https://wa.me/$wa"),
                    lines = listOfNotNull(ex.deliveryNote.trim().takeIf { it.isNotEmpty() }, if (title.isNotEmpty()) "Pide por WhatsApp" else "Escanea y pide", phone))
            }
            CustomerTv.Card.QUOTE -> {
                val shown = ex.quotePhone.trim().ifBlank { phone }
                val wa = whatsappNumber(shown, st.whatsappCountry) ?: return null
                card().copy(head = "Cotiza por WhatsApp", qr = qrOf("https://wa.me/$wa"),
                    lines = listOf(ex.quoteNote.trim().ifBlank { "Envía tu lista y te la tenemos lista" } + " · " + shown))
            }
            CustomerTv.Card.PAY -> {
                val methods = PaymentMethods.all.filter { ex.pay.isEmpty() || it in ex.pay }
                card().copy(chips = methods.map { (CustomerTv.payIcons[it]?.let { i -> "$i " } ?: "") + it }, note = ex.payNote.trim())
            }
            CustomerTv.Card.RECHARGE -> CustomerTv.lines(ex.recharges, 8).takeIf { it.isNotEmpty() }?.let { card().copy(lines = it) }
            CustomerTv.Card.SERVICES -> CustomerTv.parsePriced(st.tvServices).takeIf { it.isNotEmpty() }
                ?.let { l -> card("Servicios").copy(rows = l.map { TvRow(it.name, CustomerTv.pricedText(it, st.currencySymbol), it.price == 0L) }) }
            CustomerTv.Card.BRANDS -> {
                val written = CustomerTv.lines(ex.brands, 16)
                val brands = written.ifEmpty {
                    b.repo.db.productQueries.selectActive().executeAsList().map { it.lab.trim() }.filter { it.isNotEmpty() }
                        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(12)
                }
                if (brands.isEmpty()) null else card().copy(chips = brands)
            }
            CustomerTv.Card.CREDIT -> ex.credit.trim().takeIf { it.isNotEmpty() }?.let { card().copy(text = it, note = "Pregunta en caja") }
            CustomerTv.Card.REPAIRS -> CustomerTv.parsePriced(ex.repairs).takeIf { it.isNotEmpty() }
                ?.let { l -> card().copy(rows = l.map { TvRow(it.name, CustomerTv.pricedText(it, st.currencySymbol), it.price == 0L) }) }
            CustomerTv.Card.REPAIR_STATUS -> card().copy(head = "¿Cómo va tu equipo?", qr = qrOf(repairLink(call, b.id, st.tvKey)),
                lines = listOf("Escanea el código de tu ticket de reparación y mira su estado"))
            CustomerTv.Card.WARRANTY -> ex.warranty.trim().ifBlank {
                if (st.modTaller && st.repairWarrantyDays > 0) "${st.repairWarrantyDays} días de garantía en reparaciones" else ""
            }.takeIf { it.isNotEmpty() }?.let { card().copy(text = it) }
        }
    }

    fun liveOut(call: ApplicationCall, id: String, key: String): TvLiveOut {
        val b = biz(call, id, key)
        val l = live(b.id)
        val now = System.currentTimeMillis()
        // La TV de un área ve la compra de las cajas de su área (y la de las cajas sin área); la de todo el negocio, la última.
        val area = tvArea(call, b.st) ?: 0L
        l.seen[area] = now
        fun fresh(k: Cart) = (k.cart.state == CustomerTv.OPEN && now - k.at < 15 * 60_000L) || (k.cart.state == CustomerTv.PAID && now - k.at < PAID_MS)
        val c = l.carts.entries.filter { area == 0L || it.key == area || it.key == 0L }.map { it.value }.filter(::fresh).maxByOrNull { it.seq }?.cart
        val liveOn = CustomerTv.showsLive(b.st.tvTemplate)
        val pharmacy = CustomerTv.kindOf(b.st) == CustomerTv.PHARMACY
        val on = CustomerTv.cardsOn(b.st)
        val enabled = if (pharmacy) b.st.tvLiveCart else CustomerTv.Card.LIVE in on || CustomerTv.Card.SCALE in on
        val show = when {
            c == null || !enabled || !liveOn -> null
            else -> c
        }?.let { k ->
            if (pharmacy) return@let k
            // Sin "Su compra en vivo" solo sale el peso; sin "Peso de la báscula", no sale el peso.
            val lines = CustomerTv.Card.LIVE in on
            val weight = if (CustomerTv.Card.SCALE in on) k.weight else ""
            when {
                lines -> k.copy(weight = weight)
                weight.isNotEmpty() && k.state == CustomerTv.OPEN -> CustomerTv.LiveCart(CustomerTv.OPEN, weight = weight)
                else -> null
            }
        }
        val turns = CustomerTv.turnsOn(b.st)
        return TvLiveOut(Time.now(), show, if (turns) l.turn else 0, if (b.st.ordersOn) callOf(b.repo, now) else null, if (turns) l.turnAt else 0)
    }

    /** El pedido que la caja llamó hace menos de [CALL_MS] (o null). Es un dato liviano: una fila de la base. */
    fun callOf(repo: Repository, now: Long = System.currentTimeMillis()): TvCall? =
        repo.db.saleOrderQueries.lastCalled(now - CALL_MS).executeAsOneOrNull()
            ?.takeIf { it.status == com.vitrinapos.data.OrderStatus.OPEN }
            ?.let { TvCall(it.number, it.calledBy.ifBlank { "Caja" }, it.calledAt ?: 0, com.vitrinapos.data.Orders.tvName(com.vitrinapos.data.Orders.callName(it.callName, it.clientName))) }

    /** La caja manda la compra (o el turno). Contesta si hay una TV mirando. */
    fun liveIn(biz: Long, r: CustomerTv.LiveReq): CustomerTv.LiveReply {
        val l = live(biz)
        val now = System.currentTimeMillis()
        val area = r.area?.takeIf { it > 0 } ?: 0L
        r.cart?.let { l.carts[area] = Cart(CustomerTv.clean(it), now, cartSeq.incrementAndGet()) }
        r.turn?.let { l.turn = it.coerceIn(0, 9999); l.turnAt = now }
        // La mira la TV de su área o la de todo el negocio; la compra sin área, cualquier TV.
        val seen = l.seen.entries.filter { area == 0L || it.key == area || it.key == 0L }.maxOfOrNull { it.value } ?: 0L
        return CustomerTv.LiveReply(now - seen < ACTIVE_MS)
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
            val ex = CustomerTv.parseExtra(b.st.tvExtra)
            val ids = b.st.tvOfferIds.split(',').mapNotNull { it.trim().toLongOrNull() }.take(CustomerTv.MAX_OFFERS) +
                ex.prices.take(CustomerTv.MAX_PRICES) + ex.highlights.take(CustomerTv.MAX_HIGHLIGHTS) + listOf(ex.star)
            ids.distinct().forEach { pid ->
                b.repo.db.productQueries.selectById(pid).executeAsOneOrNull()?.imagePath?.let { add(File(it).name) }
            }
        }
        if (name !in allowed) throw ApiError(HttpStatusCode.NotFound, "No existe")
        return b.repo.imageFile(name) ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    // ---------- ¿Cómo va tu equipo? (página pública del estado de una reparación) ----------
    // El QR de la TV abre dirección/equipo/<negocio>.<firma>; el cliente escribe (o escanea) el código de su ticket
    // (REP-0001) y ve solo el estado, sus cambios y las fechas: nunca su nombre, su teléfono, el equipo ni lo que se le hizo.
    // La firma sale de la clave de la TV: al cambiar el código de la TV o apagarla, el enlace viejo deja de servir.

    /**
     * Pocos intentos por dirección: los códigos son seguidos y no se deben poder recorrer. Este sí queda estricto
     * (cada consulta cuenta, también las de refrescar): por eso esta página no se refresca sola con un reloj,
     * solo al volver a ella.
     */
    val repairLimit = RateLimiter(REPAIR_TRIES, 10 * 60_000L)

    private fun repairSig(tvKey: String) = Secure.sha256("equipo:$tvKey").take(16)

    fun repairPath(biz: Long, tvKey: String) = "/equipo/$biz.${repairSig(tvKey)}"
    fun repairLink(call: ApplicationCall, biz: Long, tvKey: String) = call.siteOrigin() + repairPath(biz, tvKey)

    fun repairStatus(call: ApplicationCall, id: String, code: String): CustomerTv.RepairOut {
        if (!repairLimit.allow("eq:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas consultas. Espera unos minutos y vuelve a probar.")
        val bad = ApiError(HttpStatusCode.NotFound, "Este enlace ya no sirve. Escanea otra vez el código de la TV del negocio.")
        val biz = id.substringBefore('.').toLongOrNull() ?: throw bad
        val sig = id.substringAfter('.', "")
        if (!s.tenants.exists(biz)) throw bad
        val repo = s.tenants.repo(biz)
        val st = repo.currentSettings()
        if (st.tvKey.isBlank() || sig.isBlank() || !Secure.same(repairSig(st.tvKey), sig)) throw bad
        if (!planOk(biz) || CustomerTv.Card.REPAIR_STATUS !in CustomerTv.cardsOn(st)) throw ApiError(HttpStatusCode.Gone, "Este negocio no tiene activa la consulta de reparaciones.")
        val name = st.businessName.ifBlank { s.control.business(biz)?.name.orEmpty() }
        val number = parseRepairCode(code) ?: (code.trim().takeIf { it.length in 1..8 && it.all(Char::isDigit) }?.toLongOrNull())
        val r = number?.let { repo.db.repairQueries.selectByNumber(it).executeAsList().firstOrNull() }
            ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese código. Revisa el ticket: empieza con REP, por ejemplo REP-0012.")
        val def = RepairStatus.decode(st.repairStatuses).firstOrNull { it.key == r.status }
        val kindOf = def?.kind ?: StatusKind.WORK
        val step = when (kindOf) { StatusKind.WORK, StatusKind.WAIT -> 1; StatusKind.READY, StatusKind.NOT_REPAIRED -> 2; StatusKind.DELIVERED -> 3 }
        val label = when (kindOf) {
            StatusKind.READY -> "¡Listo! Ya puedes pasar a buscarlo"
            StatusKind.NOT_REPAIRED -> "No se pudo reparar: pasa a buscarlo"
            StatusKind.DELIVERED -> "Entregado"
            else -> def?.label ?: "En proceso"
        }
        val d = Time.local(r.updatedAt)
        val when_ = "${d.dayOfMonth} de ${MONTHS[d.monthNumber - 1]}, ${Time.time(r.updatedAt)}"
        val defs = RepairStatus.decode(st.repairStatuses)
        val history = RepairLink.history(repo.db.repairQueries.eventsByRepair(r.id).executeAsList(), defs, r.status, r.updatedAt)
        return CustomerTv.RepairOut(name, com.vitrinapos.data.repairCode(r.number), label, step, kindOf.name, when_,
            RepairLink.stepLabel(step, def), history)
    }

    // ---------- El enlace de cada orden (WhatsApp y QR del recibo) ----------
    // dirección/equipo/<negocio>.<firma>/<REP-0003>.<firma de la orden> abre esa orden sin escribir nada. Las firmas
    // salen de la llave del taller (repairKey), no de la TV: sirve con la TV apagada o sin la pantalla en el plan.
    // Muestra el negocio, el equipo (marca y modelo), el código, el estado y las fechas; nunca el nombre del cliente,
    // su teléfono, los precios ni las notas.

    // Límites del enlace de la orden. La página se refresca sola cada 30 s mientras el cliente la tiene abierta (20
    // consultas cada 10 minutos por cliente), y en el local varios clientes comparten la IP del Wi-Fi: con el límite
    // de antes (30 cada 10 minutos por IP) un solo cliente con la página abierta lo agotaba. Aquí no hay nada que
    // recorrer: el enlace lleva dos firmas HMAC (40 + 48 bits) que no se adivinan probando. Por eso:
    //  - los enlaces que NO valen (firma mala, mal escritos) gastan el límite estricto de siempre, y al agotarse esa IP
    //    no puede consultar nada más por 10 minutos (ni enlaces buenos): probar firmas no sirve;
    //  - los enlaces que sí valen tienen un límite holgado por orden y por IP (pensado para refrescar, no para
    //    adivinar), que solo frena a quien pida sin parar y cuida la base de datos.
    // La consulta con el código escrito (repairLimit, arriba) no cambia: ahí sí se podrían recorrer los códigos.

    /** Enlaces que no valen, cada 10 minutos por dirección. */
    val orderBadLimit = RateLimiter(REPAIR_TRIES, 10 * 60_000L)
    /** Consultas de un mismo enlace bueno cada 10 minutos por dirección (refrescar cada 30 s son 20). */
    val orderLimit = RateLimiter(ORDER_VIEWS, 10 * 60_000L)
    /** Consultas de enlaces buenos cada 10 minutos por dirección (todos los clientes del Wi-Fi del local juntos). */
    val orderIpLimit = RateLimiter(ORDER_VIEWS_PER_IP, 10 * 60_000L)

    /** Crea la llave del taller la primera vez (solo aquí, en la nube: así todos los equipos firman con la misma). */
    fun ensureRepairKey(repo: Repository): String = synchronized(this) {
        repo.currentSettings().repairKey.takeIf { RepairLink.usable(it) }?.let { return it }
        val k = Secure.code(32).lowercase()
        repo.applyLocal(Op.SaveSettings(mapOf("repairKey" to k)), "Sistema", "Nube", com.vitrinapos.data.MAIN_BRANCH)
        k
    }

    /** Páginas de orden esperando un cambio ahora mismo (todas juntas): pasado el tope contestan al momento. */
    private val orderWaiters = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * La página de la orden manda la huella de lo que ya muestra ([RepairPublicOut.version]) con esperar=1: si nada
     * cambió, el servidor se queda esperando (suspendido, sin ocupar un hilo) hasta que llegue un cambio del negocio,
     * pasen 25 s o se apague el servidor. Así el cliente ve el nuevo estado en uno o dos segundos y la página pregunta
     * menos que antes (una vez cada 25 s cuando no pasa nada). Los cambios de otras cosas del negocio despiertan la
     * espera, pero solo se contesta si cambió lo que ve el cliente; esas vueltas no gastan el límite de consultas.
     */
    suspend fun repairOrderWait(call: ApplicationCall, id: String, order: String, seen: String, wait: Boolean): RepairPublicOut {
        var out = repairOrder(call, id, order)
        if (!wait || seen.isBlank() || out.version != seen || s.stopping.value) return out
        val biz = RepairLink.parse("equipo/$id/$order")?.biz ?: return out
        if (orderWaiters.incrementAndGet() > ORDER_WAITERS) { orderWaiters.decrementAndGet(); return out }
        try {
            val repo = s.tenants.repo(biz)
            val until = System.currentTimeMillis() + ORDER_WAIT_MS
            var seq = repo.changeSignal.value
            while (true) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) break
                val since = seq
                kotlinx.coroutines.withTimeoutOrNull(left) {
                    kotlinx.coroutines.flow.combine(repo.changeSignal, s.stopping) { q, stop -> q > since || stop }.first { it }
                } ?: break
                if (s.stopping.value) break
                seq = repo.changeSignal.value
                out = repairOrder(call, id, order, count = false)
                if (out.version != seen) break
            }
        } finally { orderWaiters.decrementAndGet() }
        return out
    }

    fun repairOrder(call: ApplicationCall, id: String, order: String, count: Boolean = true): RepairPublicOut {
        val ip = call.ip()
        val tooMany = ApiError(HttpStatusCode.TooManyRequests, "Demasiadas consultas. Espera unos minutos y vuelve a probar.")
        if (orderBadLimit.full("eqo:$ip")) throw tooMany
        val bad = ApiError(HttpStatusCode.NotFound, "Este enlace no es válido. Revisa que esté completo o escanea otra vez el QR de tu recibo.")
        fun bad(): Nothing { orderBadLimit.allow("eqo:$ip"); throw bad }
        val parsed = RepairLink.parse("equipo/$id/$order") ?: bad()
        if (!s.tenants.exists(parsed.biz)) bad()
        val repo = s.tenants.repo(parsed.biz)
        val st = repo.currentSettings()
        if (!RepairLink.valid(st.repairKey, parsed)) bad()
        if (count && (!orderLimit.allow("eqo:$ip:${parsed.biz}.${parsed.number}") || !orderIpLimit.allow("eqo:$ip"))) throw tooMany
        val ent = s.entitlements(parsed.biz)
        val state = PlanState.valueOf(ent.state)
        if (Modules.WORKSHOP !in ent.modules)
            throw ApiError(HttpStatusCode.Gone, "El plan de este negocio no incluye el taller, así que la consulta en línea no está disponible. Pregunta por tu equipo directamente en el negocio.")
        if (state == PlanState.SUSPENDED || s.control.business(parsed.biz)?.suspended == true || !st.modTaller || !st.repairOnline)
            throw ApiError(HttpStatusCode.Gone, "Este negocio apagó la consulta en línea. Pregunta por tu equipo directamente en el negocio.")
        val name = st.businessName.ifBlank { s.control.business(parsed.biz)?.name.orEmpty() }
        val r = repo.db.repairQueries.selectByNumber(parsed.number).executeAsList().firstOrNull()
            ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos esta orden. Pregunta en el negocio.")
        val defs = RepairStatus.decode(st.repairStatuses)
        val def = defs.firstOrNull { it.key == r.status }
        val kind = def?.kind ?: StatusKind.WORK
        val step = RepairLink.step(r.status, kind)
        val label = when (kind) {
            StatusKind.READY -> "¡Listo! Ya puedes pasar a buscarlo"
            StatusKind.NOT_REPAIRED -> "No se pudo reparar: pasa a buscarlo"
            StatusKind.DELIVERED -> "Entregado"
            else -> if (step == 0) "Recibido: pronto empezamos a revisarlo" else def?.label ?: "En proceso"
        }
        val device = listOf(r.brand, r.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { com.vitrinapos.data.DeviceTypes.label(r.deviceType) }
        val eta = r.estimatedAt?.takeIf { kind == StatusKind.WORK || kind == StatusKind.WAIT }?.let { dayText(it) }.orEmpty()
        // "Lo que ha pasado" con las novedades del taller (solo el texto y la hora) y la última en "Mensaje del taller"
        // (con el primer nombre de quien la mandó y su puesto): nunca la nota, el diagnóstico, teléfonos ni montos.
        val events = repo.db.repairQueries.eventsByRepair(r.id).executeAsList()
        val history = RepairLink.timeline(events, defs, r.status, r.updatedAt)
        val news = RepairLink.latestNews(events, { who ->
            val u = repo.db.appUserQueries.selectAll().executeAsList().firstOrNull { it.name.trim().equals(who.trim(), ignoreCase = true) }
            com.vitrinapos.data.RepairNews.senderRole(who, r.technician, u?.role, u?.jobTitle)
        })
        val type = com.vitrinapos.data.DeviceTypes.label(r.deviceType).takeIf { it != device }.orEmpty()
        val digits = st.phone.filter(Char::isDigit).takeIf { it.length >= 7 }.orEmpty()
        val wa = whatsappNumber(st.phone, st.whatsappCountry).orEmpty()
        val mapLink = com.vitrinapos.data.Shop.config(st).mapLink
        val map = if (mapLink.isBlank() && st.address.isBlank()) "" else com.vitrinapos.data.Delivery.mapUrl(st.address, "", mapLink)
        // El logo del negocio y la primera foto del equipo: se piden por la misma orden (/foto/…), nunca otra foto.
        // ?t= cambia si cambia el archivo (así se ve el logo nuevo sin esperar).
        val photoBase = "/v1/equipo-orden/$id/$order/foto/"
        fun url(f: File) = photoBase + f.name + "?t=" + f.lastModified()
        val logo = st.logoPath?.let { repo.imageFile(it) }?.let(::url).orEmpty()
        val photo = r.photoList.firstNotNullOfOrNull { repo.imageFile(it) }?.let(::url).orEmpty()
        val out = RepairPublicOut(name, device.take(60), repairCode(r.number), label, step, kind.name, eta, "${dayText(r.updatedAt)}, ${Time.time(r.updatedAt)}",
            RepairLink.stepLabel(step, def), history, type, digits, wa, map.take(500), logo, photo, r.deviceType, news)
        return out.copy(version = Secure.sha256(Json.encodeToString(RepairPublicOut.serializer(), out)).take(16))
    }

    /** El logo del negocio o la primera foto del equipo de esta orden (las que dice [repairOrder]); ninguna otra. */
    fun repairPhoto(call: ApplicationCall, id: String, order: String, name: String): File {
        val out = repairOrder(call, id, order, count = false)
        val allowed = listOf(out.logo, out.photo).filter { it.isNotBlank() }.map { it.substringAfterLast('/').substringBefore('?') }
        if (name !in allowed) throw ApiError(HttpStatusCode.NotFound, "No existe")
        val biz = RepairLink.parse("equipo/$id/$order")?.biz ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
        return s.tenants.repo(biz).imageFile(name) ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    private fun dayText(ms: Long): String {
        val d = Time.local(ms)
        return "${DAYS[d.dayOfWeek.ordinal]} ${d.dayOfMonth} de ${MONTHS[d.monthNumber - 1]}"
    }

    fun orderPage(): String = javaClass.getResource("/pantalla/orden.html")?.readText() ?: "<h1>¿Cómo va tu equipo?</h1>"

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
        "equipo.js" -> javaClass.getResource("/pantalla/equipo.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        "orden.js" -> javaClass.getResource("/pantalla/orden.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        else -> null
    }
    fun page(): String = javaClass.getResource("/pantalla/index.html")?.readText() ?: "<h1>Pantalla</h1>"
    fun repairPage(): String = javaClass.getResource("/pantalla/equipo.html")?.readText() ?: "<h1>¿Cómo va tu equipo?</h1>"

    companion object {
        val font: ByteArray? by lazy { PantallaTv::class.java.getResource("/pantalla/nunito-sans.woff2")?.readBytes() }
        /** Intentos con el código cada 10 minutos por dirección. */
        const val CODE_TRIES = 10
        /** Una TV que preguntó en este tiempo cuenta como encendida. */
        const val ACTIVE_MS = 90_000L
        /** Lo que se ve "¡Gracias por su compra!" al cobrar. */
        const val PAID_MS = 8_000L
        /** Lo que se ve "Pase a caja" en la TV después de que la caja llama el pedido. */
        const val CALL_MS = 20_000L
        /** Consultas del estado de una reparación cada 10 minutos por dirección. */
        const val REPAIR_TRIES = 30
        /** Consultas de un mismo enlace de orden (que sí vale) cada 10 minutos por dirección. */
        const val ORDER_VIEWS = 60
        /** Consultas de enlaces de orden (que sí valen) cada 10 minutos por dirección, todas juntas. */
        const val ORDER_VIEWS_PER_IP = 600
        /** Lo más que espera la página de una orden un cambio antes de contestar "sigue igual". */
        const val ORDER_WAIT_MS = 25_000L
        /** Páginas de orden esperando a la vez (en todo el servidor); las demás contestan al momento y vuelven a preguntar. */
        const val ORDER_WAITERS = 5_000
        private val DAYS = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
        private val MONTHS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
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
    // ¿Cómo va tu equipo? (el QR de la TV de las tiendas de celulares y talleres).
    get("/equipo/{id}") { call.tvPage(tv.repairPage(), ContentType.Text.Html) }
    // El enlace de una orden (WhatsApp y QR del recibo): abre esa orden directo.
    get("/equipo/{id}/{orden}") { call.tvPage(tv.orderPage(), ContentType.Text.Html) }
    get("/tv-app/{archivo}") {
        val name = call.parameters["archivo"].orEmpty()
        // La letra de la TV (Nunito Sans, licencia libre OFL): va con el programa, sin pedir nada afuera.
        if (name == "nunito-sans.woff2") {
            val bytes = PantallaTv.font ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
            call.response.headers.append("X-Content-Type-Options", "nosniff")
            call.response.headers.append("Cache-Control", "public, max-age=604800")
            return@get call.respondBytes(bytes, ContentType("font", "woff2"))
        }
        val (text, type) = tv.file(name) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.tvPage(text, type)
    }
}

/** Lo que piden la TV y la app (dentro de /v1). */
fun Route.pantallaApi(s: VitrinaServer, tv: PantallaTv) {
    /** Quien cambia la pantalla: el dueño con su correo o un usuario con permiso de Configuración. Negocio, nombre, equipo y sucursal. */
    suspend fun ApplicationCall.manager(): Triple<Long, String, Pair<String, Long>> {
        val c = bearer()?.let { Secure.verify(s.config.tokenSecret, it) } ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo")
        if (c.kind == "dueño") { if (!s.ownerValid(c)) throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo"); tv.requirePlan(c.business); return Triple(c.business, "Dueño", "Nube" to com.vitrinapos.data.MAIN_BRANCH) }
        val ctx = s.device(this)
        val repo = s.tenants.repo(ctx.claims.business)
        val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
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
    get("/equipo/{id}/{codigo}") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(tv.repairStatus(call, call.parameters["id"].orEmpty(), call.parameters["codigo"].orEmpty().take(20)))
    }
    get("/equipo-orden/{id}/{orden}") {
        call.response.headers.append("Cache-Control", "no-store")
        val q = call.request.queryParameters
        call.respond(tv.repairOrderWait(call, call.parameters["id"].orEmpty().take(40), call.parameters["orden"].orEmpty().take(40),
            q["v"].orEmpty().take(32), q["esperar"] == "1"))
    }
    get("/equipo-orden/{id}/{orden}/foto/{nombre}") {
        val f = tv.repairPhoto(call, call.parameters["id"].orEmpty().take(40), call.parameters["orden"].orEmpty().take(40), call.parameters["nombre"].orEmpty().take(120))
        call.response.headers.append("Cache-Control", "private, max-age=86400")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondStored(f)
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
        call.respondStored(f, Archivos.ANY)
    }
    get("/tv/{negocio}/foto/{nombre}") {
        val f = tv.photo(call, call.parameters["negocio"]!!, call.request.queryParameters["k"].orEmpty(), call.parameters["nombre"].orEmpty())
        call.response.headers.append("Cache-Control", "private, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondStored(f)
    }

    // ---------- La app ----------
    // La llave de los enlaces de las órdenes del taller: la pide cualquier equipo del negocio (la crea la nube una sola vez
    // y llega a todos los equipos con la configuración).
    post("/taller/enlace") {
        val ctx = s.device(call)
        val repo = s.tenants.repo(ctx.claims.business)
        tv.ensureRepairKey(repo)
        call.respond(Message(message = "Listo"))
    }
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
