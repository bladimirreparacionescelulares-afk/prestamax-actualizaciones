package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CatalogStats
import com.vitrinapos.data.CatalogTop
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Money
import com.vitrinapos.data.Offers
import com.vitrinapos.data.OnlineCatalog
import com.vitrinapos.data.OnlineCatalogConfig
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Shop
import com.vitrinapos.data.Time
import com.vitrinapos.data.fullName
import com.vitrinapos.data.promoList
import com.vitrinapos.db.Product
import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.toByteArray
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// ================= Catálogo en línea: la página …/c/<enlace> con los productos del negocio =================
// Solo para ver (sin cuenta ni carrito): el cliente busca, mira la ficha y pregunta por WhatsApp. Usa el mismo enlace de
// Vitrina Pedidos y de las reservas (bookingSlug). Apagado, la página no existe (404). Nunca sale el costo, la existencia,
// el suplidor, el código de barras, las notas ni los productos escondidos o inactivos.

/** Una categoría con cuántos productos tiene y su dibujito ([ic]) para la fila de categorías de arriba. */
@Serializable data class PubCatCat(val id: Long, val name: String, val count: Int, val ic: String = "")
@Serializable data class PubCatOpt(val id: Long, val name: String, val price: Long, val old: Long, val photo: String, val out: Boolean)
@Serializable data class PubCatItem(
    val id: Long, val name: String, val price: Long, val old: Long, val photos: List<String>, val cat: Long?, val desc: String, val out: Boolean,
    /** La promoción del producto ("3x2", "Combo"…) cuando no es un precio rebajado. */
    val tag: String,
    /** Las variantes tienen precios distintos: "Desde …". */
    val from: Boolean = false,
    val opts: List<PubCatOpt> = emptyList(),
    /** La foto chica de la tarjeta (vacía = sin foto: sale [ic], el dibujito del producto o de su categoría). */
    val mini: String = "",
    val ic: String = "",
    /** "Nuevo": creado en los últimos 15 días. */
    val nw: Boolean = false,
    /** Hace cuántos días se creó (para "Lo más nuevo"; solo días, nada más). */
    val age: Int = 0,
)
/**
 * Un servicio (taller, salón, spa, lavadero): su precio, "Desde" el más bajo ([kind] = "desde") o "Consultar" ([kind] =
 * "consultar", sin precio). [sub] es la primera línea de su descripción.
 */
@Serializable data class PubCatSvc(
    val id: Long, val name: String, val sub: String, val desc: String, val price: Long, val kind: String, val ic: String, val cat: Long?,
    val photo: String = "", val mini: String = "",
)
@Serializable data class PubCatOffer(val small: String, val title: String, val tag: String, val photo: String, val emoji: String, val ids: List<Long>, val tone: Int)
@Serializable data class PubCatalog(
    val slug: String, val name: String, val initials: String, val logo: String, val tagline: String,
    /** El degradado de la cabecera (oscuro, medio, claro) y la foto de portada (vacía = el degradado). */
    val colors: List<String>, val cover: String,
    /** "Abierto ahora · hasta 7:00 p. m." (vacío = el negocio no puso horario: no sale). */
    val hours: String, val open: Boolean,
    val place: String,
    /** Vitrina Pedidos encendido y el botón "Pedir a domicilio" con su dirección. */
    val delivery: Boolean, val shopUrl: String,
    /** El número de WhatsApp (vacío = sin botón). */
    val whatsapp: String,
    val prices: Boolean, val currency: String, val taxNote: String,
    val offers: List<PubCatOffer>, val categories: List<PubCatCat>, val items: List<PubCatItem>,
    val services: List<PubCatSvc> = emptyList(),
)

class Catalogo(private val s: VitrinaServer) {
    val server: VitrinaServer get() = s
    class Biz(val id: Long, val name: String, val repo: Repository, val settings: AppSettings, val cfg: OnlineCatalogConfig)

    /** El negocio de ese enlace con el catálogo encendido (y el plan al día); si no, "no está disponible". */
    fun biz(slug: String): Biz {
        val clean = slug.trim().lowercase()
        val gone = ApiError(HttpStatusCode.NotFound, NOT_AVAILABLE)
        if (!SLUG.matches(clean)) throw gone
        val id = s.control.bookingBusiness(clean) ?: throw gone
        val b = s.control.business(id) ?: throw gone
        if (b.suspended || !s.tenants.exists(id)) throw gone
        val state = runCatching { PlanState.valueOf(s.entitlements(id).state) }.getOrNull() ?: throw gone
        if (state == PlanState.SUSPENDED || state == PlanState.READ_ONLY) throw gone
        val repo = s.tenants.repo(id)
        val st = repo.currentSettings()
        val cfg = OnlineCatalog.config(st)
        if (st.bookingSlug != clean || !cfg.on) throw gone
        return Biz(id, st.businessName.ifBlank { b.name }, repo, st, cfg)
    }

    // ---------- Los datos (se guardan un momento: un catálogo con miles de productos no se arma en cada visita) ----------

    private class Cached(val seq: Long, val at: Long, val data: PubCatalog, val photos: Set<String>)
    private val cache = ConcurrentHashMap<Long, Cached>()

    private suspend fun cached(b: Biz): Cached {
        val seq = b.repo.maxSeq()
        val now = System.currentTimeMillis()
        cache[b.id]?.takeIf { it.seq == seq && now - it.at < 60_000 }?.let { return it }
        return build(b).also { cache[b.id] = it }
    }

    suspend fun data(slug: String): PubCatalog {
        val b = biz(slug)
        val d = cached(b).data
        // El horario cambia con la hora: se calcula en cada visita.
        val (hours, open) = hours(b.settings)
        return d.copy(hours = hours, open = open)
    }

    private fun hours(st: AppSettings): Pair<String, Boolean> {
        if (st.shopConfig.isBlank()) return "" to false
        val c = Shop.config(st)
        if (c.hours.all { it.isBlank() }) return "" to false
        val now = Time.now()
        val open = Shop.openNow(c, now)
        val text = Shop.openText(c, now)
        return (if (open) "Abierto ahora · " + text.removePrefix("Abierto ") else text) to open
    }

    private suspend fun build(b: Biz): Cached {
        val st = b.settings
        val c = b.cfg
        val slug = st.bookingSlug
        val sym = st.currencySymbol
        val t = Time.now()
        val photos = HashSet<String>()
        fun photo(name: String?): String {
            val f = name?.let { b.repo.imageFile(it) }?.takeIf { it.isFile } ?: return ""
            photos += f.name
            return "/v1/c/$slug/foto/${f.name}"
        }
        fun mini(name: String?): String = photo(name).takeIf { it.isNotEmpty() }?.replace("/foto/", "/mini/").orEmpty()
        // Solo lo de este negocio, por sus categorías y como lo deja el dueño (categorías, áreas y productos escondidos).
        val cats = b.repo.db.categoryQueries.selectAll().executeAsList()
        val catAreas = cats.associate { it.id to it.areaId }
        val catNames = cats.associate { it.id to it.name }
        val active = b.repo.db.productQueries.selectActive().executeAsList()
        val list = active.filter { OnlineCatalog.shown(it, c, OnlineCatalog.areaOf(it, catAreas, st)) }.take(MAX_PRODUCTS)
        val shownIds = list.map { it.id }.toSet()

        // Las promociones que valen ahora (sin los cupones): la etiqueta de sus productos y las tarjetas de "Ofertas de la semana".
        val promos = b.repo.promoList().filter { it.kind != Promotions.COUPON && Promotions.activeNow(it, t) }
        fun promoIds(p: Promotions.Promo): List<Long> = (p.d.productIds + p.d.items.map { it.productId } +
            (if (p.kind == Promotions.CATEGORY || (p.kind == Promotions.HOURS && p.d.productIds.isEmpty()))
                list.filter { it.categoryId != null && it.categoryId == p.d.categoryId }.map { it.id } else emptyList())).filter { it in shownIds }.distinct()
        val tags = HashMap<Long, String>()
        promos.forEach { p ->
            val tag = when (p.kind) { Promotions.XY -> "${p.d.buy}x${p.d.pay}"; Promotions.SECOND -> "2da −${p.d.pct}%"; Promotions.COMBO -> "Combo"; else -> "−${p.d.pct}%" }
            promoIds(p).forEach { tags.putIfAbsent(it, tag) }
        }

        // Las variantes (talla, color…) van juntas en una tarjeta: se elige en la ficha.
        val groups = LinkedHashMap<String, MutableList<Product>>()
        list.forEach { p -> groups.getOrPut(if (p.variantGroup.isBlank()) "p${p.id}" else "g${p.variantGroup}") { ArrayList() } += p }
        val itemOf = HashMap<Long, Long>()
        fun opt(p: Product): PubCatOpt {
            val price = Offers.effectivePrice(p, t)
            return PubCatOpt(p.id, p.variantName.ifBlank { p.fullName }.take(40), if (c.prices) price else 0, if (c.prices && price < p.price) p.price else 0,
                photo(p.imagePath), OnlineCatalog.soldOut(p))
        }
        // "Nuevo": por grupo, el día que se creó el primero (otro color de un celular viejo no es un producto nuevo).
        val fresh = OnlineCatalog.newIds(groups.values.associate { g -> g.first().id to g.minOf { it.createdAt } }, t)
        val items = groups.values.map { g ->
            val first = g.first()
            val opts = g.map(::opt)
            g.forEach { itemOf[it.id] = first.id }
            val pick = opts.filter { !it.out }.minByOrNull { it.price } ?: opts.minBy { it.price }
            val photos = opts.map { it.photo }.filter { it.isNotEmpty() }.distinct().take(8)
            val name = (if (g.size > 1) first.name else first.fullName).take(80)
            PubCatItem(
                first.id, name, pick.price, pick.old, photos,
                first.categoryId, g.firstNotNullOfOrNull { it.description.trim().takeIf { d -> d.isNotEmpty() } }.orEmpty().take(MAX_DESC), opts.all { it.out },
                g.firstNotNullOfOrNull { tags[it.id] }.orEmpty(), c.prices && opts.map { it.price }.distinct().size > 1, if (g.size > 1) opts else emptyList(),
                mini = g.firstNotNullOfOrNull { p -> mini(p.imagePath).takeIf { it.isNotEmpty() } }.orEmpty(),
                ic = OnlineCatalog.icon(name, first.categoryId?.let { catNames[it] }), nw = first.id in fresh,
                age = ((t - g.minOf { it.createdAt }) / 86_400_000L).coerceIn(0, 100_000).toInt(),
            )
        // Primero lo rebajado, después lo que tiene foto (se ve mejor) y lo demás por nombre.
        }.sortedWith(compareBy<PubCatItem>({ if (it.old > 0 || it.tag.isNotEmpty()) 0 else 1 }, { if (it.photos.isEmpty()) 1 else 0 }, { if (it.out) 1 else 0 }, { OnlineCatalog.norm(it.name) }))
        // El dibujito de la categoría: el de su nombre ("Cargadores" → 🔌) y si no tiene, el que más se repite en sus productos.
        fun catIcon(id: Long, name: String): String = OnlineCatalog.icon(name).takeIf { it != "🛍️" }
            ?: items.filter { it.cat == id }.groupingBy { it.ic }.eachCount().maxByOrNull { it.value }?.key ?: "🛍️"
        val categories = items.mapNotNull { it.cat }.groupingBy { it }.eachCount().mapNotNull { (id, n) -> catNames[id]?.let { PubCatCat(id, it, n, catIcon(id, it)) } }
            .sortedBy { OnlineCatalog.norm(it.name) }

        // "Ofertas de la semana": las promociones primero y después los productos rebajados que más ahorran.
        val offers = ArrayList<PubCatOffer>()
        if (c.offers) {
            val byId = list.associateBy { it.id }
            fun firstPhoto(ids: List<Long>) = ids.firstNotNullOfOrNull { id -> byId[id]?.imagePath?.let(::mini)?.takeIf { it.isNotEmpty() } }.orEmpty()
            promos.forEach { p ->
                val ids = promoIds(p)
                if (ids.isEmpty()) return@forEach
                val name = Promotions.shortName(p.name)
                val small = until(Offers.day(p.d.endOn), t) ?: when (p.kind) { Promotions.COMBO -> "Combo"; Promotions.HOURS -> "Solo a ciertas horas"; else -> "Promoción" }
                val tag = when (p.kind) {
                    Promotions.COMBO -> if (c.prices) Money.whole(p.d.amount, sym) else "Combo"
                    Promotions.XY, Promotions.SECOND -> Promotions.label(p.d)
                    Promotions.HOURS -> "−${p.d.pct} %" + Promotions.hoursText(p.d.fromMin, p.d.toMin).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                    else -> "−${p.d.pct} %"
                }
                val title = name.ifBlank { Promotions.label(p.d) }
                offers += PubCatOffer(small, title.take(60), tag.take(40), firstPhoto(ids), CustomerTv.emojiFor(title).ifEmpty { Promotions.icon(p.kind, p.name) },
                    ids.map { itemOf[it] ?: it }.distinct(), offers.size % TONES)
            }
            // Un producto rebajado por tarjeta (las variantes juntas, con el nombre sin la variante).
            list.filter { Offers.offerActive(it, t) || Offers.discountActive(it, t) }
                .sortedByDescending { it.price - Offers.effectivePrice(it, t) }.distinctBy { itemOf[it.id] ?: it.id }.take(MAX_OFFERS).forEach { p ->
                    val price = Offers.effectivePrice(p, t)
                    val small = until(Offers.day(if (Offers.offerActive(p, t)) p.offerUntil else p.discountUntil), t) ?: "Oferta"
                    val grouped = p.variantGroup.isNotBlank() && list.count { it.variantGroup == p.variantGroup } > 1
                    val pname = if (grouped) p.name else p.fullName
                    val title = if (c.prices) "$pname a ${Money.whole(price, sym)}" else pname
                    val tag = if (c.prices) "Ahorras ${Money.whole(p.price - price, sym)}" else "En oferta"
                    offers += PubCatOffer(small, title.take(70), tag, mini(p.imagePath), CustomerTv.emojiFor(p.fullName).ifEmpty { "🏷️" }, listOf(itemOf[p.id] ?: p.id), offers.size % TONES)
                }
        }

        // Servicios: con su precio, "Desde" el más bajo o "Consultar" (sin precios en la página: todos "Consultar").
        val services = active.filter { OnlineCatalog.serviceShown(it, c, OnlineCatalog.areaOf(it, catAreas, st)) }.take(MAX_SERVICES).map { p ->
            val (kind, price) = OnlineCatalog.servicePrice(p)
            val desc = p.description.trim().take(MAX_DESC)
            val k = if (!c.prices) OnlineCatalog.SvcPrice.ASK else kind
            PubCatSvc(p.id, p.name.trim().take(80), desc.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(90), desc,
                if (k == OnlineCatalog.SvcPrice.ASK) 0 else price, when (k) { OnlineCatalog.SvcPrice.FROM -> "desde"; OnlineCatalog.SvcPrice.ASK -> "consultar"; else -> "" },
                OnlineCatalog.icon(p.name, p.categoryId?.let { catNames[it] }).let { if (it == "🛍️") "🔧" else it }, p.categoryId, photo(p.imagePath), mini(p.imagePath))
        }.sortedBy { OnlineCatalog.norm(it.name) }

        val sw = OnlineCatalog.swatch(c.color)
        val logo = photo(st.logoPath)
        val cover = photo(c.cover.takeIf { it.isNotBlank() })
        val shopBiz = runCatching { s.tienda.bizById(b.id) }.getOrNull()
        val delivery = c.delivery && shopBiz != null && s.tienda.taking(shopBiz)
        val shopCfg = Shop.config(st)
        val place = shopCfg.sector.trim().ifBlank { shortPlace(st.address) }
        val data = PubCatalog(
            slug, b.name, b.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }, logo, st.businessTagline.trim().take(90),
            listOf(sw.dark, sw.mid, sw.light), cover, "", false, place.take(30), delivery, if (delivery) Tienda.shopPath(slug) else "",
            if (c.whatsapp) OnlineCatalog.whatsapp(c, st).orEmpty() else "", c.prices, sym, OnlineCatalog.taxNote(st),
            offers.take(MAX_OFFERS), categories, items, services,
        )
        return Cached(b.repo.maxSeq(), System.currentTimeMillis(), data, photos)
    }

    /** Las fotos de los productos que se ven, el logo y la portada (ninguna otra). */
    suspend fun photo(slug: String, name: String): File = photoOf(biz(slug), name)

    private suspend fun photoOf(b: Biz, name: String): File {
        if (!PHOTO_FILE.matches(name) || name !in cached(b).photos) throw ApiError(HttpStatusCode.NotFound, "No existe")
        return b.repo.imageFile(name)?.takeIf { it.isFile } ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    // ---------- Fotos chicas (miniaturas) para las tarjetas y la lista ----------
    // Se hacen la primera vez que se piden y se guardan en disco junto a las fotos del negocio. Una foto muy grande (o en un
    // formato que no se puede leer, como WebP) se sirve tal cual. Se hace una sola a la vez por foto y pocas a la vez en total.

    private val miniLocks = ConcurrentHashMap<String, Any>()
    private val miniGate = java.util.concurrent.Semaphore(2)

    /** La foto chica (~480 px, JPEG) de una foto del catálogo; si no se puede hacer, la foto de siempre. */
    suspend fun mini(slug: String, name: String): File {
        val b = biz(slug)
        val src = photoOf(b, name)
        val dir = File(b.repo.imagesDir.parentFile, MINI_DIR)
        val out = File(dir, "$name.jpg")
        fun fresh() = out.isFile && out.length() > 0 && out.lastModified() >= src.lastModified()
        if (fresh()) return out
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val key = out.path
            val lock = miniLocks.computeIfAbsent(key) { Any() }
            try {
                synchronized(lock) {
                    if (fresh()) return@synchronized out
                    miniGate.acquire()
                    // Una foto dañada no rompe la página: se da la original.
                    try { if (runCatching { makeMini(src, out) }.getOrDefault(false)) out else src } finally { miniGate.release() }
                }
            } finally { miniLocks.remove(key, lock) }
        }
    }

    // ---------- "Cómo le va a tu catálogo": solo cuentas por día ----------

    private val lastPurge = java.util.concurrent.atomic.AtomicReference("")

    /**
     * Suma uno a lo de hoy del catálogo: "visita" (una por persona al día: lo cuenta su navegador), "whatsapp", "pedir" o
     * "vista" (la ficha de un producto o servicio que se ve en la página). No se guarda nada de la persona.
     */
    suspend fun hit(slug: String, kind: String, product: Long?) {
        val b = biz(slug)
        val col = when (kind) { "visita" -> "visitas"; "whatsapp" -> "whatsapp"; "pedir" -> "pedir"; "vista" -> "vistas"; else -> throw ApiError(HttpStatusCode.BadRequest, "No se entiende") }
        val d = cached(b).data
        val pid = if (col == "vistas") product?.takeIf { id -> d.items.any { it.id == id || it.opts.any { o -> o.id == id } } || d.services.any { it.id == id } }
            ?: throw ApiError(HttpStatusCode.BadRequest, "No existe") else null
        val today = Time.local(Time.now()).date
        s.control.catalogHit(b.id, java.sql.Date.valueOf(today.toString()), col, pid)
        // Una vez al día: se borra lo de hace más de 90 días.
        val key = today.toString()
        if (lastPurge.getAndSet(key) != key) runCatching {
            s.control.catalogPurge(java.sql.Date.valueOf(today.minus(KEEP_DAYS, kotlinx.datetime.DateTimeUnit.DAY).toString()))
        }
    }

    /** Lo de los últimos [days] días (hoy incluido) de un negocio, con los 3 productos más vistos. */
    fun stats(business: Long, days: Int = 7): CatalogStats {
        val today = Time.local(Time.now()).date
        val from = java.sql.Date.valueOf(today.minus(days - 1, kotlinx.datetime.DateTimeUnit.DAY).toString())
        val (sums, most) = s.control.catalogTotals(business, from, 10)
        val repo = s.tenants.repo(business)
        val cats = repo.db.categoryQueries.selectAll().executeAsList().associate { it.id to it.name }
        val top = most.mapNotNull { (id, n) ->
            val p = repo.db.productQueries.selectById(id).executeAsOneOrNull() ?: return@mapNotNull null
            val name = if (p.variantGroup.isNotBlank()) p.name else p.fullName
            CatalogTop(id, name.take(60), OnlineCatalog.icon(name, p.categoryId?.let { cats[it] }), n)
        }.take(3)
        return CatalogStats(days, sums[0], sums[1], sums[2], sums[3], top)
    }

    // ---------- La foto de portada vieja ----------

    /**
     * Después de guardar la configuración: si la portada cambió o se quitó, la vieja se borra del servidor (y su foto chica),
     * pero solo si nada más la usa (el logo, un producto u otro ajuste). Nunca detiene lo que se guardó.
     */
    fun coverChanged(biz: Long, repo: Repository, old: String) {
        if (old.isBlank() || !old.startsWith("portada_")) return
        runCatching {
            val st = repo.currentSettings()
            if (OnlineCatalog.config(st).cover == old) return
            if (st.toMap().values.any { it.contains(old) }) return
            if (repo.db.productQueries.selectActive().executeAsList().any { it.imagePath == old }) return
            repo.imageFile(old)?.delete()
            File(File(repo.imagesDir.parentFile, MINI_DIR), "$old.jpg").delete()
            cache.remove(biz)
        }.onFailure { log.warn("Catálogo en línea: no se borró la portada vieja {}", old, it) }
    }

    // ---------- La página ----------

    /** La página con su título, descripción e imagen para compartir (WhatsApp, Facebook); null = no está disponible. */
    suspend fun page(slug: String, origin: String): String? {
        val b = runCatching { biz(slug) }.getOrNull() ?: return null
        val st = b.settings
        val d = cached(b).data
        val image = d.cover.ifBlank { d.logo }
        val desc = st.businessTagline.trim().ifBlank { "Mira los productos de ${b.name} y pregúntanos por WhatsApp." }
        val tpl = res("index.html")?.let { String(it) } ?: return null
        return tpl.replace("{{TITLE}}", esc("${b.name} · Catálogo")).replace("{{DESC}}", esc(desc.take(160)))
            .replace("{{URL}}", esc("$origin/c/${st.bookingSlug}")).replace("{{COLOR}}", OnlineCatalog.swatch(b.cfg.color).mid)
            .replace("{{OG_IMAGE}}", if (image.isBlank()) "" else """<meta property="og:image" content="${esc(origin + image)}">""")
            .replace("{{VERSION}}", com.vitrinapos.AppInfo.VERSION)
    }

    /** "Este catálogo no está disponible" (cuando está apagado o el enlace no existe). */
    fun missingPage(): String = (res("no-disponible.html")?.let { String(it) } ?: "<h1>$NOT_AVAILABLE</h1>").replace("{{VERSION}}", com.vitrinapos.AppInfo.VERSION)

    fun file(name: String): Pair<ByteArray, ContentType>? = when (name) {
        "app.js" -> res(name)?.let { it to ContentType.Application.JavaScript }
        "app.css" -> res(name)?.let { it to ContentType.Text.CSS }
        // La letra Inter (licencia libre OFL), solo las letras de aquí: va con el programa, sin pedir nada afuera.
        "inter-400.woff2", "inter-600.woff2", "inter-700.woff2", "inter-800.woff2" -> res(name)?.let { it to ContentType("font", "woff2") }
        else -> null
    }

    private fun res(n: String) = javaClass.getResource("/catalogo/$n")?.readBytes()

    companion object {
        const val NOT_AVAILABLE = "Este catálogo no está disponible"
        const val MAX_PRODUCTS = 5000
        const val MAX_DESC = 600
        const val MAX_OFFERS = 8
        const val MAX_SERVICES = 300
        /** La foto chica: el lado más largo, la calidad del JPEG y las fotos que no se tocan (muy pesadas o enormes). */
        const val MINI_SIDE = 480
        const val MINI_DIR = "catalogo-mini"
        private const val MINI_MAX_BYTES = 15L * 1024 * 1024
        private const val MINI_MAX_PIXELS = 60_000_000L
        /** Las cuentas de "Cómo le va a tu catálogo" se guardan unos 90 días. */
        const val KEEP_DAYS = 90
        private val log = org.slf4j.LoggerFactory.getLogger(Catalogo::class.java)

        /**
         * Hace la foto chica de [src] en [out] (JPEG, el lado más largo de [MINI_SIDE]). false = mejor servir la de siempre: ya
         * es chica, pesa demasiado, es enorme o no se puede leer. Lee solo una parte de los puntos si es muy grande.
         */
        fun makeMini(src: File, out: File): Boolean {
            if (src.length() > MINI_MAX_BYTES) return false
            javax.imageio.ImageIO.setUseCache(false)
            val img = javax.imageio.ImageIO.createImageInputStream(src)?.use { iis ->
                val r = javax.imageio.ImageIO.getImageReaders(iis).asSequence().firstOrNull() ?: return false
                try {
                    r.setInput(iis, true, true)
                    val w = r.getWidth(0); val h = r.getHeight(0)
                    if (w <= 0 || h <= 0 || w.toLong() * h > MINI_MAX_PIXELS) return false
                    if (maxOf(w, h) <= MINI_SIDE && src.name.lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") }) return false
                    val param = r.defaultReadParam
                    val step = maxOf(1, maxOf(w, h) / (MINI_SIDE * 2))
                    if (step > 1) param.setSourceSubsampling(step, step, 0, 0)
                    r.read(0, param)
                } finally { r.dispose() }
            } ?: return false
            val scale = minOf(1.0, MINI_SIDE.toDouble() / maxOf(img.width, img.height))
            val tw = maxOf(1, Math.round(img.width * scale).toInt()); val th = maxOf(1, Math.round(img.height * scale).toInt())
            val small = java.awt.image.BufferedImage(tw, th, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g = small.createGraphics()
            try {
                g.color = java.awt.Color.WHITE
                g.fillRect(0, 0, tw, th)
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY)
                g.drawImage(img, 0, 0, tw, th, null)
            } finally { g.dispose() }
            out.parentFile.mkdirs()
            val tmp = File(out.parentFile, out.name + ".tmp")
            val writer = javax.imageio.ImageIO.getImageWritersByFormatName("jpeg").next()
            try {
                javax.imageio.ImageIO.createImageOutputStream(tmp).use { ios ->
                    writer.output = ios
                    val wp = writer.defaultWriteParam
                    wp.compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT
                    wp.compressionQuality = 0.82f
                    writer.write(null, javax.imageio.IIOImage(small, null, null), wp)
                }
            } finally { writer.dispose() }
            if (tmp.length() <= 0 || !tmp.renameTo(out)) { tmp.delete(); return false }
            return true
        }
        private const val TONES = 4
        private val SLUG = Regex("[a-z0-9-]{1,40}")
        private val PHOTO_FILE = Regex("[A-Za-z0-9_.-]{1,80}")
        private val dayNames = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

        /** "Solo hoy", "Hasta mañana", "Hasta el domingo" o "Hasta el 31 dic" (null = sin fecha o ya pasó). */
        fun until(day: kotlinx.datetime.LocalDate?, now: Long): String? {
            day ?: return null
            val today = Time.local(now).date
            val n = today.daysUntil(day)
            return when {
                n < 0 -> null
                n == 0 -> "Solo hoy"
                n == 1 -> "Hasta mañana"
                n < 7 -> "Hasta el ${dayNames[day.dayOfWeek.ordinal]}"
                else -> "Hasta el ${Offers.dayText(day, year = false)}"
            }
        }

        /** El sector o la ciudad de la dirección (lo último, si es corto): "Calle 5 #12, Los Mina" → "Los Mina". */
        fun shortPlace(address: String): String {
            val a = address.trim()
            if (a.isEmpty()) return ""
            if (a.length <= 24 && !a.any(Char::isDigit)) return a
            return a.split(',').map { it.trim() }.lastOrNull { it.isNotEmpty() && it.length <= 24 && !it.any(Char::isDigit) }.orEmpty()
        }

        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
    }
}

private suspend fun ApplicationCall.catalogPage(text: String, type: ContentType, status: HttpStatusCode = HttpStatusCode.OK) {
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "strict-origin-when-cross-origin")
    response.headers.append("Permissions-Policy", "geolocation=(), camera=(), microphone=()")
    response.headers.append("Cache-Control", if (type == ContentType.Text.Html) "no-cache" else "public, max-age=600")
    respondText(text, type, status)
}

/** La página del catálogo (en cualquier dominio, como /t/<enlace>) y sus archivos. */
fun Route.catalogoEnLineaRoutes(c: Catalogo) {
    val limit = RateLimiter(120)
    for (path in listOf("/c/{slug}", "/c/{slug}/")) get(path) {
        if (!limit.allow("catalogo:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
        val html = c.page(call.parameters["slug"].orEmpty(), call.siteOrigin())
        if (html == null) call.catalogPage(c.missingPage(), ContentType.Text.Html, HttpStatusCode.NotFound)
        else call.catalogPage(html, ContentType.Text.Html)
    }
    get("/catalogo-app/{archivo}") {
        val (bytes, type) = c.file(call.parameters["archivo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.response.headers.append("Cache-Control", if (type.contentType == "font") "public, max-age=604800" else "public, max-age=600")
        call.respondBytes(bytes, type)
    }
}

/** Lo que pide la página (dentro de /v1). */
fun Route.catalogoEnLineaApi(c: Catalogo) {
    val limit = RateLimiter(120)
    val photos = RateLimiter(900)
    val events = RateLimiter(60)
    get("/c/{slug}/datos") {
        if (!limit.allow("catalogo-datos:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
        call.response.headers.append("Cache-Control", "public, max-age=60")
        call.respond(c.data(call.parameters["slug"]!!))
    }
    get("/c/{slug}/mini/{nombre}") {
        if (!photos.allow("catalogo-foto:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
        val f = c.mini(call.parameters["slug"]!!, call.parameters["nombre"].orEmpty())
        call.response.headers.append("Cache-Control", "public, max-age=86400")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondStored(f)
    }
    // "Cómo le va a tu catálogo": la página avisa una visita, un toque a WhatsApp, "Pedir este" o una ficha abierta.
    // Pequeño (sendBeacon) y con límite por IP; no se guarda la IP ni nada de la persona.
    post("/c/{slug}/evento") {
        if (!events.allow("catalogo-evento:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
        val len = call.request.header(io.ktor.http.HttpHeaders.ContentLength)?.toLongOrNull()
        if (len == null || len > 256) throw ApiError(HttpStatusCode.PayloadTooLarge, "Pedido demasiado grande")
        val body = runCatching { String(call.receiveChannel().toByteArray().take(256).toByteArray()) }.getOrDefault("")
        val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject }.getOrNull()
            ?: throw ApiError(HttpStatusCode.BadRequest, "No se entiende")
        val kind = (o["k"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val pid = (o["p"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
        c.hit(call.parameters["slug"]!!, kind, pid)
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(HttpStatusCode.NoContent)
    }
    // Para la app: lo de los últimos 7 días (cualquier equipo del negocio).
    get("/catalogo/estadisticas") {
        val ctx = c.server.device(call)
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(c.stats(ctx.claims.business, (call.request.queryParameters["dias"]?.toIntOrNull() ?: 7).coerceIn(1, 90)))
    }
    get("/c/{slug}/foto/{nombre}") {
        if (!photos.allow("catalogo-foto:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
        val f = c.photo(call.parameters["slug"]!!, call.parameters["nombre"].orEmpty())
        call.response.headers.append("Cache-Control", "public, max-age=86400")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondStored(f)
    }
}
