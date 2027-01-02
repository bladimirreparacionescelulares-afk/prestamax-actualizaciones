package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Money
import com.vitrinapos.data.Offers
import com.vitrinapos.data.Op
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Scale
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.lines
import com.vitrinapos.data.promoList
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.data.shopProducts
import com.vitrinapos.data.shopPointsAvailable
import com.vitrinapos.data.shopQuote
import com.vitrinapos.data.Payments
import com.vitrinapos.data.toWeigh
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.uri
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.toByteArray
import kotlinx.serialization.Serializable
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// ================= Vitrina Pedidos, fase 1: la página de cada negocio (…/pedidos/t/<enlace>) =================
// El cliente ve el catálogo, arma su carrito (calculado aquí con las mismas reglas de la caja), pide sin cuenta y sigue su
// pedido en …/pedidos/t/<enlace>/p/<clave>. El enlace corto …/t/<enlace> (WhatsApp, los QR impresos) y los enlaces viejos
// del seguimiento y del pago llevan a la dirección nueva. El pedido entra como un pedido a domicilio (📱 Vitrina Pedidos) y llega a los equipos
// como cualquier otro cambio.

@Serializable data class PubShopZone(val name: String, val fee: Long, val eta: String)
@Serializable data class PubShopCat(val id: Long, val name: String)
@Serializable data class PubShopProduct(
    val id: Long, val name: String, val price: Long, val regular: Long, val badge: String, val photo: String, val cat: Long?, val unit: String,
    val weighed: Boolean, val max: Double, val offer: Boolean, val emoji: String,
)
@Serializable data class PubShopPromo(val icon: String, val text: String, val productIds: List<Long> = emptyList())
@Serializable data class PubShop(
    val slug: String, val name: String, val initials: String, val logo: String, val tagline: String, val address: String, val whatsapp: String,
    val open: Boolean, val openText: String, val hours: String, val eta: String, val busy: Boolean, val fee: Long, val minimum: Long, val freeFrom: Long,
    val methods: List<String>, val methodsText: String, val transferInfo: String, val zones: List<PubShopZone>, val categories: List<PubShopCat>,
    val products: List<PubShopProduct>, val promos: List<PubShopPromo>, val token: String, val currency: String, val taxIncluded: Boolean,
    /** Fase 2: "Pedir sin cuenta" (apagado: hay que entrar con la cuenta de Vitrina Pedidos). */
    val guest: Boolean = true,
    /** Fase 3: "Tarjeta ahora" (con el nombre de la pasarela), los puntos y el fiao de los clientes vinculados. */
    val cardNow: Boolean = false, val cardName: String = "", val pointsOn: Boolean = false, val creditOn: Boolean = false,
    val category: String = "", val sector: String = "",
    /** La oferta destacada del negocio (vacía = no hay): sale debajo de su tarjeta. */
    val featuredTitle: String = "", val featuredText: String = "",
)
@Serializable data class PubShopQuoteReq(val items: List<ShopItemReq>, val zone: String = "")
@Serializable data class PubShopLine(
    val id: Long, val name: String, val qty: Double, val unit: String, val weighed: Boolean, val price: Long, val regular: Long, val amount: Long,
    val saving: Long, val label: String,
    /** La nota del cliente para la tienda ("Picado en presas, sin pellejo"; vacía = sin nota). */
    val note: String = "",
)
@Serializable data class PubShopQuote(
    val lines: List<PubShopLine>, val products: Long, val savings: Long, val fee: Long, val freeShipping: Boolean, val taxAdded: Long, val total: Long,
    val approx: Boolean, val missing: List<String>, val shortOfMinimum: Long, val eta: String, val zone: String,
    /** Fase 3: "⭐ Ganarás N puntos" (si el negocio tiene puntos) y si se puede pagar con "Tarjeta ahora" (lo que se pesa, no). */
    val earn: Long = 0, val cardNow: Boolean = false, val cardNote: String = "",
)
@Serializable data class PubShopOrderReq(
    val items: List<ShopItemReq>, val zone: String = "", val name: String, val phone: String, val address: String, val reference: String = "",
    val lat: Double? = null, val lng: Double? = null, val pay: String = Shop.PAY_CASH, val changeFor: Long = 0, val ifMissing: String = Shop.SWAP,
    val note: String = "", val rnc: String = "", val rncName: String = "", val photo: String = "", val website: String = "", val token: String = "",
    /** Fase 3: "Usar mis puntos" (los que tiene disponibles, sin pasar el total). */
    val usePoints: Boolean = false,
)
/** La tarjeta de un negocio en Inicio de la app (favoritos y donde ha pedido). */
@Serializable data class PubShopCard(
    val slug: String, val name: String, val initials: String, val logo: String, val kind: String, val open: Boolean, val openText: String, val eta: String,
    val fee: Long, val minimum: Long, val taking: Boolean, val favorite: Boolean, val currency: String,
    /** La categoría del directorio (para el color y el dibujo de la tarjeta) y su oferta destacada. */
    val category: String = "", val featuredTitle: String = "", val featuredText: String = "",
)
@Serializable data class PubShopPlaced(val code: String, val number: Long, val path: String, val linked: Boolean = false, val pay: Boolean = false)
@Serializable data class PubShopPhoto(val name: String)
@Serializable data class PubShopStep(val title: String, val detail: String, val state: String)
@Serializable data class PubShopOrder(
    val code: String, val number: Long, val slug: String, val business: String, val whatsapp: String, val currency: String, val status: String,
    val emoji: String, val title: String, val subtitle: String, val firstName: String, val steps: List<PubShopStep>, val courier: String,
    val courierNote: String, val where: String, val lines: List<PubShopLine>, val fee: Long, val zone: String, val total: Long, val approx: Boolean,
    val totalLabel: String, val pay: String, val ifMissing: String, val reason: String, val done: Boolean,
    /** Fase 3: los puntos que usa (y lo que valen) y lo que queda por pagar al recibir. */
    val points: Long = 0, val pointsMoney: Long = 0, val due: Long = 0,
    /** Cuándo llega, en horas del reloj: "4:50 – 5:05 p. m." (vacío si todavía no se sabe o ya pasó), y la categoría del negocio. */
    val arrive: String = "", val category: String = "",
)

class Tienda(private val s: VitrinaServer) {
    /** Fase 2: las cuentas de los clientes (entrar, direcciones, favoritos, Mis pedidos). */
    val clientes = Clientes(s, this)
    /** Fase 3: el directorio de negocios y "Tarjeta ahora", los puntos y el fiao en la app. */
    val directorio = TiendaDirectorio(s, this)
    val pagos = TiendaPagos(s, this)
    /** "Avísame en este celular": los avisos push cuando el pedido cambia. */
    val avisos = AvisosPush(s, this)

    /** Pedidos nuevos: pocos por hora por dirección y por teléfono (una persona no hace diez). */
    private val placeLimit = RateLimiter(6, 3_600_000)
    private val phoneLimit = RateLimiter(4, 3_600_000)
    private val photoLimit = RateLimiter(10, 3_600_000)
    private val quoteLimit = RateLimiter(60)
    private val random = SecureRandom()

    class Biz(val id: Long, val name: String, val repo: Repository, val settings: AppSettings, val cfg: ShopConfig, val suspended: Boolean)

    /** Si el negocio recibe pedidos por la app ahora (encendido, con domicilio y el plan al día). */
    fun taking(b: Biz): Boolean {
        val state = PlanState.valueOf(s.entitlements(b.id).state)
        return !b.suspended && state != PlanState.SUSPENDED && state != PlanState.READ_ONLY && b.cfg.on && b.settings.modDelivery && b.settings.bookingSlug.isNotBlank()
    }

    /** Para el directorio: el negocio sigue recibiendo pedidos (plan al día y no suspendido), sin abrir su base. */
    fun takingQuick(id: Long): Boolean = runCatching {
        val state = PlanState.valueOf(s.entitlements(id).state)
        s.control.business(id)?.suspended != true && state != PlanState.SUSPENDED && state != PlanState.READ_ONLY
    }.getOrDefault(false)

    /** [taking] = para ver el catálogo y pedir; para seguir un pedido basta con el enlace. */
    fun biz(slug: String, taking: Boolean = true): Biz {
        val clean = slug.trim().lowercase()
        val id = s.control.bookingBusiness(clean) ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace no existe")
        val b = bizById(id) ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace no existe")
        if (b.settings.bookingSlug != clean) throw ApiError(HttpStatusCode.NotFound, "Este enlace no existe")
        if (taking && !taking(b)) throw ApiError(HttpStatusCode.Gone, "Este negocio no está recibiendo pedidos por la app ahora")
        return b
    }

    /** El negocio por su número (para Mis pedidos y los favoritos); null si ya no existe. */
    fun bizById(id: Long): Biz? {
        val b = s.control.business(id) ?: return null
        if (!s.tenants.exists(id)) return null
        val repo = s.tenants.repo(id)
        val st = repo.currentSettings()
        return Biz(id, st.businessName.ifBlank { b.name }, repo, st, Shop.config(st), b.suspended)
    }

    private fun limit(call: ApplicationCall, l: RateLimiter, key: String) {
        if (!l.allow("$key:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }

    // ---------- Ficha contra robots: se da con la página y se pide al pedir (ni muy rápido ni muy viejo) ----------

    private fun sign(text: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(s.config.tokenSecret, "HmacSHA256"))
        return mac.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }

    fun token(slug: String, now: Long = System.currentTimeMillis()) = "$now.${sign("tienda|$slug|$now")}"

    private fun checkToken(slug: String, token: String, now: Long = System.currentTimeMillis()) {
        val at = token.substringBefore('.').toLongOrNull()
        val ok = at != null && Secure.same(token.substringAfter('.'), sign("tienda|$slug|$at")) && now - at in 3_000..12 * 3_600_000L
        if (!ok) throw ApiError(HttpStatusCode.BadRequest, "La página se quedó abierta mucho tiempo. Recárgala e inténtalo otra vez.")
    }

    // ---------- El catálogo ----------

    /** El catálogo de cada negocio se guarda un momento (un súper con miles de productos no se lee en cada visita). */
    private class Cached(val seq: Long, val at: Long, val products: List<PubShopProduct>, val cats: List<PubShopCat>, val promos: List<PubShopPromo>, val photos: Set<String>)
    private val cache = ConcurrentHashMap<Long, Cached>()

    private suspend fun catalog(b: Biz): Cached {
        val seq = b.repo.maxSeq()
        val now = System.currentTimeMillis()
        cache[b.id]?.takeIf { it.seq == seq && now - it.at < 60_000 }?.let { return it }
        val t = Time.now()
        val sym = b.settings.currencySymbol
        val list = b.repo.shopProducts().take(MAX_PRODUCTS)
        val promos = b.repo.promoList().filter { it.kind != Promotions.COUPON && Promotions.activeNow(it, t) }
        val inPromo = HashMap<Long, String>()
        promos.forEach { p ->
            val tag = when (p.kind) {
                Promotions.XY -> "${p.d.buy}x${p.d.pay}"; Promotions.SECOND -> "2da −${p.d.pct}%"; Promotions.COMBO -> "Combo"; else -> "−${p.d.pct}%"
            }
            val ids = p.d.productIds + p.d.items.map { it.productId } + (if (p.kind == Promotions.CATEGORY || (p.kind == Promotions.HOURS && p.d.productIds.isEmpty()))
                list.filter { it.categoryId != null && it.categoryId == p.d.categoryId }.map { it.id } else emptyList())
            ids.forEach { inPromo.putIfAbsent(it, tag) }
        }
        val photos = HashSet<String>()
        val products = list.map { p ->
            val photo = p.imagePath?.let { b.repo.imageFile(it) }?.takeIf { it.isFile }?.name.orEmpty()
            if (photo.isNotEmpty()) photos += photo
            val price = Offers.effectivePrice(p, t)
            val badge = inPromo[p.id] ?: when {
                Offers.offerActive(p, t) -> "OFERTA"
                Offers.discountActive(p, t) -> "−${p.discountPct} %"
                else -> ""
            }
            PubShopProduct(p.id, p.fullName.take(70), price, p.price, badge.take(12), if (photo.isEmpty()) "" else "${photoPath(b)}/$photo", p.categoryId, p.unit,
                Shop.weighed(p), Shop.maxQty(p), price < p.price || p.id in inPromo, com.vitrinapos.data.CustomerTv.emojiFor(p.fullName).ifEmpty { "🛍️" })
        }
        val catNames = b.repo.db.categoryQueries.selectAll().executeAsList().associate { it.id to it.name }
        val cats = products.mapNotNull { it.cat }.distinct().mapNotNull { id -> catNames[id]?.let { PubShopCat(id, it) } }.sortedBy { it.name.lowercase() }
        val shownIds = products.map { it.id }.toSet()
        val banners = promos.map { p ->
            val text = when (p.kind) {
                Promotions.XY, Promotions.SECOND -> {
                    val names = p.d.productIds.mapNotNull { id -> list.firstOrNull { it.id == id }?.fullName }.take(2).joinToString(" y ")
                    (if (names.isNotBlank()) "$names: " else "") + Promotions.label(p.d).replaceFirstChar { it.lowercase() }
                }
                Promotions.COMBO -> "${Promotions.shortName(p.name)} ${Money.whole(p.d.amount, sym)}"
                else -> Promotions.shortName(p.name).ifBlank { "−${p.d.pct} %" } + (if (p.d.fromMin >= 0) " (${Promotions.hoursText(p.d.fromMin, p.d.toMin)})" else "")
            }
            PubShopPromo(Promotions.icon(p.kind, p.name), text.take(80), (p.d.productIds + p.d.items.map { it.productId }).filter { it in shownIds })
        }.take(6)
        b.settings.logoPath?.let { b.repo.imageFile(it) }?.takeIf { it.isFile }?.let { photos += it.name }
        return Cached(seq, now, products, cats, banners, photos).also { cache[b.id] = it }
    }

    private fun photoPath(b: Biz) = "/v1/tienda/${b.settings.bookingSlug}/foto"

    suspend fun info(slug: String): PubShop {
        val b = biz(slug)
        val st = b.settings
        val c = b.cfg
        val now = Time.now()
        val cat = catalog(b)
        val zones = Delivery.zones(st.deliveryZones).map { PubShopZone(it.name, it.fee, Shop.eta(c, it.name)) }
        val logo = st.logoPath?.let { b.repo.imageFile(it) }?.takeIf { it.isFile }?.let { "${photoPath(b)}/${it.name}" }.orEmpty()
        val card = com.vitrinapos.data.ShopPay.cardProvider(c, st)
        return PubShop(
            st.bookingSlug, b.name, b.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }, logo,
            st.businessTagline, st.address, whatsappNumber(st.phone, st.whatsappCountry) ?: "", Shop.openNow(c, now), Shop.openText(c, now),
            Shop.hoursSummary(c), Shop.eta(c, ""), c.busy, if (zones.isEmpty()) st.deliveryFee else zones.minOf { it.fee }, c.minimum, c.freeFrom,
            Shop.methods(c).filter { it != Shop.PAY_CARD_NOW || card != null }, Shop.methodsText(c), if (c.transfer) c.transferInfo else "", zones, cat.cats,
            cat.products, cat.promos, token(st.bookingSlug), st.currencySymbol, st.pricesIncludeTax, c.guest,
            card != null, card?.let { Payments.providerName(it) }.orEmpty(), com.vitrinapos.data.Loyalty.of(st).on && c.points, c.credit,
            com.vitrinapos.data.ShopPay.category(c, st.businessType).orEmpty(), c.sector, c.featuredTitle, c.featuredText,
        )
    }

    /** La tarjeta del negocio en Inicio (sin leer el catálogo): abierto o cerrado, tiempo, envío y mínimo. */
    fun card(b: Biz, favorite: Boolean): PubShopCard {
        val st = b.settings
        val c = b.cfg
        val now = Time.now()
        val zones = Delivery.zones(st.deliveryZones)
        val taking = taking(b)
        return PubShopCard(
            st.bookingSlug, b.name, initials(b.name), logoUrl(b), Clientes.kindLabel(st.businessType), taking && Shop.openNow(c, now),
            if (taking) Shop.openText(c, now) else "No recibe pedidos por la app ahora", Shop.eta(c, ""), if (zones.isEmpty()) st.deliveryFee else zones.minOf { it.fee },
            c.minimum, taking, favorite, st.currencySymbol, com.vitrinapos.data.ShopPay.category(c, st.businessType).orEmpty(),
            if (taking) c.featuredTitle else "", if (taking) c.featuredText else "",
        )
    }

    private fun initials(name: String) = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
    private fun logoUrl(b: Biz) = b.settings.logoPath?.let { b.repo.imageFile(it) }?.takeIf { it.isFile }?.let { "/v1/tienda/${b.settings.bookingSlug}/logo" }.orEmpty()

    /** El logo del negocio (para las tarjetas de Inicio). */
    fun logo(slug: String): File {
        val b = biz(slug, taking = false)
        return b.settings.logoPath?.let { b.repo.imageFile(it) }?.takeIf { it.isFile } ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    fun quoteOut(b: Biz, items: List<ShopItemReq>, zone: String): PubShopQuote {
        val zones = Delivery.zones(b.settings.deliveryZones)
        val z = zones.firstOrNull { it.name.equals(zone.trim(), true) }?.name ?: ""
        val q = b.repo.shopQuote(items.take(100), z)
        val lc = com.vitrinapos.data.Loyalty.of(b.settings)
        val earn = if (lc.on && b.cfg.points) com.vitrinapos.data.ShopPay.earnPreview(lc, q.total,
            q.lines.map { l -> l.amount to (lc.excluded.isNotEmpty() && b.repo.db.productQueries.selectById(l.productId).executeAsOneOrNull()?.categoryId in lc.excluded) } +
                (q.fee to false), 0, Time.now()) else 0
        val cardNote = com.vitrinapos.data.ShopPay.cardNowProblem(b.cfg, b.settings, q.approx)
        return PubShopQuote(
            q.lines.map { PubShopLine(it.productId, it.name, it.qty, it.unit, it.weighed, it.price, it.regular, it.amount, it.saving, it.label, it.note) },
            q.products, q.savings, q.fee, q.freeShipping, q.taxAdded, q.total, q.approx, q.missing, q.shortOfMinimum, Shop.eta(b.cfg, z), z,
            earn, cardNote == null, cardNote.orEmpty(),
        )
    }

    fun quote(call: ApplicationCall, slug: String, r: PubShopQuoteReq): PubShopQuote {
        val b = biz(slug)
        limit(call, quoteLimit, "cotizar:${b.id}")
        return quoteOut(b, r.items, r.zone)
    }

    // ---------- La foto del comprobante de la transferencia ----------

    suspend fun uploadPhoto(call: ApplicationCall, slug: String): PubShopPhoto {
        val b = biz(slug)
        if (!b.cfg.transfer) throw ApiError(HttpStatusCode.BadRequest, "Este negocio no recibe transferencias por la app")
        limit(call, photoLimit, "comprobante:${b.id}")
        val size = call.request.header("Content-Length")?.toLongOrNull() ?: throw ApiError(HttpStatusCode.LengthRequired, "Falta el tamaño de la foto")
        if (size > MAX_PHOTO) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 3 MB)")
        val bytes = call.receiveChannel().toByteArray()
        if (bytes.size > MAX_PHOTO || bytes.size < 100) throw ApiError(HttpStatusCode.BadRequest, "Esa foto no se pudo leer")
        val ext = when {
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
            String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WEBP" -> "webp"
            else -> throw ApiError(HttpStatusCode.UnsupportedMediaType, "Sube una foto (JPG, PNG o WebP) del comprobante")
        }
        val name = "tp_" + UUID.randomUUID().toString().replace("-", "").take(20) + "." + ext
        s.savePhoto(b.id, b.repo.imagesDir.apply { mkdirs() }, name, bytes)
        return PubShopPhoto(name)
    }

    // ---------- El pedido ----------

    fun place(call: ApplicationCall, slug: String, r: PubShopOrderReq): PubShopPlaced {
        val b = biz(slug)
        // Fase 2: con la sesión de su cuenta, el pedido queda en su cuenta (Mis pedidos) y la tienda lo ve verificado.
        val me = clientes.session(call)
        if (me == null && !b.cfg.guest) throw ApiError(HttpStatusCode.Unauthorized, Shop.ACCOUNT_NEEDED)
        if (me != null && !me.verified) throw ApiError(HttpStatusCode.Forbidden, "Confirma tu correo con el código que te mandamos para pedir con tu cuenta")
        // Campo escondido que solo llenan los robots.
        if (r.website.isNotBlank()) throw ApiError(HttpStatusCode.BadRequest, "No se pudo hacer el pedido")
        checkToken(b.settings.bookingSlug, r.token)
        limit(call, placeLimit, "pedido:${b.id}")
        val key = Shop.phoneKey(r.phone)
        if (key.length >= 7 && !phoneLimit.allow("tel:${b.id}:$key")) throw ApiError(HttpStatusCode.TooManyRequests, "Hiciste muchos pedidos seguidos con este número. Espera un rato o escríbele al negocio por WhatsApp.")
        val photo = r.photo.trim()
        if (photo.isNotEmpty() && (!PHOTO_NAME.matches(photo) || !File(b.repo.imagesDir, photo).isFile)) throw ApiError(HttpStatusCode.BadRequest, "Vuelve a subir la foto del comprobante")
        val map = if (r.lat != null && r.lng != null && r.lat in -90.0..90.0 && r.lng in -180.0..180.0) Delivery.whereUrl(r.lat, r.lng) else ""
        val code = Shop.newCode { random.nextInt(it) }
        // Fase 3: el cliente del negocio vinculado con su cuenta (puntos y fiao) y los puntos que usa.
        val client = me?.let { pagos.linkedClient(b, it) }
        val points = if (r.usePoints && client != null) {
            val lc = com.vitrinapos.data.Loyalty.of(b.settings)
            val total = quoteOut(b, r.items.take(80), r.zone).total
            com.vitrinapos.data.ShopPay.pointsToUse(lc, b.repo.shopPointsAvailable(client.id), total).takeIf { it > 0 }
                ?: throw ApiError(HttpStatusCode.UnprocessableEntity, "Todavía no tienes puntos suficientes para usar (desde ${com.vitrinapos.data.Loyalty.fmt(lc.minRedeem)})")
        } else 0L
        // La nota de cada producto llega limpia (sin saltos ni caracteres de control, hasta 120 letras).
        val items = r.items.take(80).map { if (it.note.isEmpty()) it else it.copy(note = Shop.cleanNote(it.note)) }
        val op = Op.PlaceShopOrder(code, items, r.name, r.phone, r.address, r.reference, map, r.zone, r.pay, r.changeFor, r.ifMissing, r.note,
            r.rnc, r.rncName, photo, customerId = me?.id, verified = me?.verified == true, clientId = client?.id, points = points)
        // "Tarjeta ahora": el pedido espera el pago (no llega al negocio hasta que el banco apruebe).
        if (r.pay == Shop.PAY_CARD_NOW) return pagos.start(b, op, me)
        val (result, _) = b.repo.applyLocalOnce(op, Shop.BY, Shop.BY, MAIN_BRANCH, opId = "tienda-$code")
        val id = result.toString().trim('"').toLong()
        val d = b.repo.db.deliveryQueries.byId(id).executeAsOne()
        if (me != null) runCatching { clientes.recordOrder(me.id, b.id, code, d.number, d.total, Clientes.articles(d.lines(), d.toWeigh().toSet())) }
            .onFailure { org.slf4j.LoggerFactory.getLogger("clientes").warn("No se anotó el pedido en la cuenta: {}", it.toString()) }
        return PubShopPlaced(code, d.number, shopPath(b.settings.bookingSlug) + "/p/$code", me != null)
    }

    /** El seguimiento del pedido: solo el primer nombre, nada más personal. */
    fun status(slug: String, code: String): PubShopOrder = statusOf(biz(slug, taking = false), code)

    fun statusOf(b: Biz, code: String): PubShopOrder {
        if (!Shop.validCode(code)) throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val o = b.repo.shopOrderByCode(code) ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val d = b.repo.db.deliveryQueries.byId(o.deliveryId).executeAsOneOrNull()?.takeIf { it.origin == DeliveryOrigin.APP }
            ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val st = b.settings
        val sym = st.currencySymbol
        val now = Time.now()
        val lines = d.lines()
        val pending = d.toWeigh().toSet()
        val products = lines.mapNotNull { it.productId }.distinct().mapNotNull { b.repo.db.productQueries.selectById(it).executeAsOneOrNull() }.associateBy { it.id }
        val weighedNames = lines.filterIndexed { i, l -> i !in pending && l.productId?.let { products[it] }?.let { Scale.isWeight(it.unit) } == true }
        val anyWeighed = lines.any { l -> l.productId?.let { products[it] }?.let { Scale.isWeight(it.unit) } == true }
        fun t(ms: Long?) = ms?.let { Time.time(it) }.orEmpty()
        val courier = d.courierName.trim().substringBefore(' ')
        // Si lo empezaron a preparar sin "Aceptar" (otro equipo), cuenta como aceptado.
        val accepted = o.acceptedAt ?: d.preparedAt.takeIf { d.status != DeliveryStatus.NEW }
        val prepDetail = listOfNotNull(t(d.preparedAt ?: accepted).ifBlank { null },
            weighedNames.take(2).joinToString(" · ") { l -> "${Shop.firstName(l.name).lowercase()} pesó ${l.qty.fmtQty()} ${products[l.productId]?.unit.orEmpty()}".trim() }.ifBlank { null })
            .joinToString(" · ")
        fun step(title: String, detail: String, state: String) = PubShopStep(title, detail, state)
        val (emoji, title, sub) = when (d.status) {
            DeliveryStatus.NEW -> Triple("⏳", "¡Recibimos tu pedido!", "Esperando que ${b.name} lo confirme")
            DeliveryStatus.PREP -> Triple("🧺", "Preparando tu pedido", "Llega en unos ${o.eta.ifBlank { Shop.eta(b.cfg, d.zone) }.replace("–", " a ")}")
            DeliveryStatus.OUT -> {
                val max = Shop.etaRange(o.eta)?.second ?: 60
                val left = (((accepted ?: d.createdAt) + max * 60_000L - now) / 60_000).toInt()
                Triple("🛵", "¡Va en camino!", if (left > 3) "Llega en unos $left minutos" else "Ya casi llega")
            }
            DeliveryStatus.DONE -> Triple("✅", "¡Entregado!", "Gracias por tu compra en ${b.name}")
            DeliveryStatus.BACK -> Triple("↩️", "No te pudimos entregar", "${d.returnReason.ifBlank { "No te encontramos" }}. Escríbele al negocio por WhatsApp.")
            else -> Triple("❌", if (o.rejectReason.isNotBlank()) "${b.name} no pudo tomar tu pedido" else "Pedido anulado", o.rejectReason.ifBlank { d.returnReason })
        }
        val k = when (d.status) { DeliveryStatus.NEW -> 0; DeliveryStatus.PREP -> 1; DeliveryStatus.OUT, DeliveryStatus.BACK -> 2; DeliveryStatus.DONE -> 4; else -> -1 }
        fun state(i: Int) = when { k < 0 -> "off"; i < k -> "ok"; i == k -> "now"; else -> "todo" }
        val steps = listOf(
            step("Recibido", if (accepted != null) "${t(accepted)} · el negocio lo aceptó" else "${t(d.createdAt)} · esperando que lo confirme", if (k == 0) "now" else state(0)),
            step("Preparando", if (k >= 1) prepDetail else "", state(1)),
            step("En camino", if (k >= 2) listOfNotNull(t(d.outAt).ifBlank { null }, courier.ifBlank { null }?.let { "con $it" }).joinToString(" · ") else "", state(2)),
            step("Entregado", if (k == 4) t(d.deliveredAt) else "", if (k == 4) "ok" else state(3)),
        )
        val where = if (d.status == DeliveryStatus.OUT) d.lat?.let { la -> d.lng?.let { lo -> Delivery.whereUrl(la, lo) } }.orEmpty() else ""
        val change = if (d.pay == com.vitrinapos.data.DeliveryPay.CASH) Delivery.changeToCarry(d.changeFor, d.total).takeIf { it > 0 }?.let { "Lleva tu cambio de ${Money.whole(d.changeFor, sym)}" } else null
        val outLines = lines.mapIndexed { i, l ->
            val amount = Math.round(l.qty * l.price)
            PubShopLine(l.productId ?: 0, l.name, l.qty, l.productId?.let { products[it]?.unit }.orEmpty(), i in pending, l.price, maxOf(l.listPrice, l.price), amount, l.offerSaving, "",
                Shop.cleanNote(l.note))
        }
        return PubShopOrder(
            o.code, d.number, st.bookingSlug, b.name, whatsappNumber(st.phone, st.whatsappCountry) ?: "", sym, d.status, emoji, title, sub, Shop.firstName(d.clientName),
            steps, if (d.status == DeliveryStatus.OUT || d.status == DeliveryStatus.DONE) courier else "", change ?: "", where, outLines, d.fee, d.zone, d.total,
            pending.isNotEmpty(), if (pending.isNotEmpty()) "Total aprox." else if (anyWeighed) "Total final (ya pesado)" else "Total", Shop.payLabel(o.payMethod),
            Shop.ifMissingLabel(o.ifMissing), o.rejectReason, d.status !in DeliveryStatus.open,
            o.points, o.pointsMoney, if (d.pay == com.vitrinapos.data.DeliveryPay.ONLINE) 0 else (d.total - o.pointsMoney).coerceAtLeast(0),
            arriveWindow(b, o, d, now)?.let { (a, z) -> windowText(a, z) }.orEmpty(), com.vitrinapos.data.ShopPay.category(b.cfg, st.businessType).orEmpty(),
        )
    }

    /**
     * La hora en que llega (desde, hasta), mientras se prepara o va en camino: la hora en que lo aceptaron (o en que lo empezaron
     * a preparar) más el tiempo de la zona ("40-60"). null si no lo han aceptado, ya llegó o ya pasó la hora (sale "Ya casi llega").
     */
    fun arriveWindow(b: Biz, o: com.vitrinapos.db.ShopOrder, d: com.vitrinapos.db.Delivery, now: Long = Time.now()): Pair<Long, Long>? {
        if (d.status != DeliveryStatus.PREP && d.status != DeliveryStatus.OUT) return null
        val accepted = o.acceptedAt ?: d.preparedAt ?: return null
        return arrival(accepted, o.eta.ifBlank { Shop.eta(b.cfg, d.zone) }, now)
    }

    /** Las fotos de los productos que se ven y el logo (ninguna otra). */
    suspend fun photo(slug: String, name: String): File {
        val b = biz(slug)
        if (!PHOTO_FILE.matches(name) || name !in catalog(b).photos) throw ApiError(HttpStatusCode.NotFound, "No existe")
        return b.repo.imageFile(name)?.takeIf { it.isFile } ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    // ---------- La página ----------

    /** La misma página para todo (/pedidos y /pedidos/t/…): app.js mira la dirección. La versión va en los enlaces (caché y service worker). */
    fun page(): String = (javaClass.getResource("/tienda/index.html")?.readText() ?: "<h1>Vitrina Pedidos</h1>").replace("{{VERSION}}", com.vitrinapos.AppInfo.VERSION)
    fun file(name: String): Pair<ByteArray, ContentType>? = when (name) {
        "app.js" -> res("app.js")?.let { it to ContentType.Application.JavaScript }
        "app.css" -> res("app.css")?.let { it to ContentType.Text.CSS }
        "icon-192.png", "icon-512.png", "icon-maskable-512.png" -> res(name)?.let { it to ContentType.Image.PNG }
        // La letra (Nunito Sans, licencia libre OFL): la misma de la TV y el panel, sin pedir nada afuera.
        "nunito-sans.woff2" -> javaClass.getResource("/pantalla/nunito-sans.woff2")?.readBytes()?.let { it to ContentType("font", "woff2") }
        else -> null
    }

    /** El service worker: guarda solo los archivos de la página (nunca los datos de /v1) para que abra rápido. */
    fun serviceWorker(): String = (res("sw.js")?.let { String(it) } ?: "").replace("{{VERSION}}", com.vitrinapos.AppInfo.VERSION)

    /** El manifiesto de la app "Vitrina Pedidos" (instalar desde el navegador): abre Inicio y cubre las páginas de los negocios
     *  (/pedidos/t/…). Su alcance es solo /pedidos ([APP_SCOPE]): con "/" la app instalada se quedaba con cualquier enlace del
     *  dominio (la guía que abre "Ayuda" en Vitrina POS, el sitio, el panel…) y mostraba Vitrina Pedidos en vez de la página. */
    fun appManifest(): String =
        """{"id":"/pedidos","name":"Vitrina Pedidos","short_name":"Pedidos","description":"Pide a tus negocios de confianza y recíbelo en tu casa",""" +
            """"start_url":"/pedidos","scope":"$APP_SCOPE","display":"standalone","orientation":"portrait","background_color":"#F5F6F3","theme_color":"#0E7C6B","lang":"es-DO",""" +
            """"icons":[{"src":"/tienda-app/icon-192.png","sizes":"192x192","type":"image/png"},{"src":"/tienda-app/icon-512.png","sizes":"512x512","type":"image/png"},""" +
            """{"src":"/tienda-app/icon-maskable-512.png","sizes":"512x512","type":"image/png","purpose":"maskable"}]}"""
    private fun res(n: String) = javaClass.getResource("/tienda/$n")?.readBytes()

    /** El manifiesto para "Agregar a la pantalla de inicio" (abre la página de ese negocio, dentro de /pedidos). */
    fun manifest(slug: String): String {
        val b = runCatching { biz(slug, taking = false) }.getOrNull()
        val name = (b?.name ?: "Vitrina Pedidos").replace("\"", "'").take(40)
        val clean = slug.lowercase().filter { it.isLetterOrDigit() || it == '-' }
        return """{"name":"$name","short_name":"${name.take(12)}","start_url":"${shopPath(clean)}","scope":"${shopPath(clean)}","display":"standalone","background_color":"#F5F6F3","theme_color":"#0E7C6B","lang":"es-DO",""" +
            """"icons":[{"src":"/tienda-app/icon-192.png","sizes":"192x192","type":"image/png"},{"src":"/tienda-app/icon-512.png","sizes":"512x512","type":"image/png"}]}"""
    }

    companion object {
        /** Todo lo de la app instalada vive aquí (Inicio, los negocios, el seguimiento, el pago): nunca "/". */
        const val APP_SCOPE = "/pedidos"
        /** La página de un negocio dentro de la app: /pedidos/t/<enlace> (el seguimiento y el pago van debajo). */
        fun shopPath(slug: String) = "$APP_SCOPE/t/$slug"

        /** [start] más el tiempo ("40-60"), redondeado a 5 minutos (hacia afuera); null si el tiempo no se entiende o ya pasó. */
        fun arrival(start: Long, eta: String, now: Long = Time.now()): Pair<Long, Long>? {
            val (a, b) = Shop.etaRange(eta) ?: return null
            val five = 5 * 60_000L
            val from = Math.floorDiv(start + a * 60_000L, five) * five
            val to = Math.floorDiv(start + b * 60_000L + five - 1, five) * five
            return if (to <= now) null else from to to
        }

        /** "4:50 – 5:05 p. m." (con a. m. y p. m. en los dos si cambia); [short]: "4:50–5:05". */
        fun windowText(from: Long, to: Long, short: Boolean = false): String {
            val a = Time.local(from); val z = Time.local(to)
            fun hm(h: Int, m: Int) = "${if (h % 12 == 0) 12 else h % 12}:${m.toString().padStart(2, '0')}"
            fun half(h: Int) = if (h < 12) "a. m." else "p. m."
            if (short) return "${hm(a.hour, a.minute)}–${hm(z.hour, z.minute)}"
            return if (half(a.hour) == half(z.hour)) "${hm(a.hour, a.minute)} – ${hm(z.hour, z.minute)} ${half(z.hour)}"
            else "${hm(a.hour, a.minute)} ${half(a.hour)} – ${hm(z.hour, z.minute)} ${half(z.hour)}"
        }

        const val MAX_PRODUCTS = 3000
        const val MAX_PHOTO = 3L * 1024 * 1024
        private val PHOTO_NAME = Regex("tp_[a-f0-9]{20}\\.(jpg|png|webp)")
        private val PHOTO_FILE = Regex("[A-Za-z0-9_.-]{1,80}")
    }
}

private suspend fun ApplicationCall.shopPage(text: String, type: ContentType) {
    // Geolocalización: solo la página (para "Usar mi ubicación"); blob: para ver la foto del comprobante antes de subirla.
    // worker-src: el service worker de la app instalada.
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'; manifest-src 'self'; worker-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("Permissions-Policy", "geolocation=(self), camera=(), microphone=()")
    response.headers.append("Cache-Control", if (type == ContentType.Text.Html) "no-store" else "public, max-age=600")
    respondText(text, type)
}

/** La página (en cualquier dominio: api.…/t/<enlace> y reservas.…/t/<enlace>). */
fun Route.tiendaRoutes(t: Tienda) {
    get("/tienda-app/{archivo}") {
        val (bytes, type) = t.file(call.parameters["archivo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.response.headers.append("Cache-Control", "public, max-age=600")
        call.respondBytes(bytes, type)
    }
    for (path in listOf("/t/{slug}/manifest.webmanifest", "/pedidos/t/{slug}/manifest.webmanifest")) get(path) {
        call.response.headers.append("Cache-Control", "public, max-age=600")
        call.respondText(t.manifest(call.parameters["slug"].orEmpty()), ContentType("application", "manifest+json"))
    }
    // Fase 2: la app Vitrina Pedidos (Inicio, Mis pedidos, Cuenta), instalable desde el navegador. Todo dentro de /pedidos.
    for (path in listOf("/pedidos", "/pedidos/")) get(path) { call.shopPage(t.page(), ContentType.Text.Html) }
    val shop = listOf("", "/", "/p/{code}", "/pago/{code}", "/privacidad", "/terminos", "/ayuda")
    for (sub in shop) get("${Tienda.APP_SCOPE}/t/{slug}$sub") { call.shopPage(t.page(), ContentType.Text.Html) }
    // El enlace corto …/t/<enlace> (WhatsApp, los QR impresos) y los enlaces viejos del seguimiento y del pago: a la misma
    // dirección dentro de /pedidos (con lo que traiga después del "?", como el resultado del banco).
    for (sub in shop) get("/t/{slug}$sub") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respondRedirect(Tienda.APP_SCOPE + call.request.uri, permanent = false)
    }
    get("/pedidos/manifest.webmanifest") {
        call.response.headers.append("Cache-Control", "public, max-age=600")
        call.respondText(t.appManifest(), ContentType("application", "manifest+json"))
    }
    get("/sw-pedidos.js") {
        call.response.headers.append("Cache-Control", "no-store")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondText(t.serviceWorker(), ContentType.Application.JavaScript)
    }
}

/** Lo que pide la página (dentro de /v1). */
fun Route.tiendaApi(t: Tienda) {
    val limit = RateLimiter(120)
    suspend fun ApplicationCall.guard() {
        if (!limit.allow("tienda:" + ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }
    get("/tienda/{slug}/datos") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(t.info(call.parameters["slug"]!!))
    }
    post("/tienda/{slug}/cotizar") { call.guard(); call.respond(t.quote(call, call.parameters["slug"]!!, call.receive<PubShopQuoteReq>())) }
    post("/tienda/{slug}/comprobante") { call.guard(); call.respond(t.uploadPhoto(call, call.parameters["slug"]!!)) }
    post("/tienda/{slug}/pedido") { call.guard(); call.respond(t.place(call, call.parameters["slug"]!!, call.receive<PubShopOrderReq>())) }
    get("/tienda/{slug}/p/{code}") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(t.status(call.parameters["slug"]!!, call.parameters["code"]!!))
    }
    // ---------- Fase 3: el directorio, la cuenta en el negocio y "Tarjeta ahora" ----------
    get("/tienda-directorio") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        val q = call.request.queryParameters
        call.respond(t.directorio.search(call, q["cat"].orEmpty(), q["q"].orEmpty().take(60), q["abierto"] == "1", q["sector"].orEmpty().take(60),
            q["lat"]?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }, q["lng"]?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }))
    }
    get("/tienda/{slug}/mi-cuenta") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(t.pagos.mine(t.biz(call.parameters["slug"]!!), t.clientes.session(call)))
    }
    get("/tienda/{slug}/pagar/{code}") {
        call.guard()
        val html = t.pagos.payPage(call, call.parameters["slug"]!!, call.parameters["code"]!!.uppercase())
        call.response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self' ${PayEngine.FORM_HOSTS}")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.response.headers.append("Referrer-Policy", "no-referrer")
        call.response.headers.append("Cache-Control", "no-store")
        call.respondText(html, ContentType.Text.Html)
    }
    get("/tienda/{slug}/pago/{code}") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(t.pagos.status(call.parameters["slug"]!!, call.parameters["code"]!!.uppercase()))
    }
    get("/tienda/{slug}/logo") {
        val f = t.logo(call.parameters["slug"]!!)
        call.response.headers.append("Cache-Control", "public, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondStored(f)
    }
    get("/tienda/{slug}/foto/{nombre}") {
        val f = t.photo(call.parameters["slug"]!!, call.parameters["nombre"].orEmpty())
        call.response.headers.append("Cache-Control", "public, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondStored(f)
    }
}
