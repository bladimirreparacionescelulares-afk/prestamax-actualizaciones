package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Op
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopPay
import com.vitrinapos.data.Time
import com.vitrinapos.data.fullName
import com.vitrinapos.data.shopProducts
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import kotlinx.serialization.Serializable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

// ================= Vitrina Pedidos, fase 3: el directorio de negocios =================
// Inicio y Buscar de la app muestran los negocios que encendieron "Aparecer en el directorio": por categoría, abiertos ahora,
// los que le llevan al sector del cliente y la búsqueda por nombre del negocio, su sector o un producto. La nube guarda un
// índice (tienda_directorio) con lo que el negocio ya publica en su página; nunca nada de sus clientes.

@Serializable data class PubDirCard(
    val slug: String, val name: String, val initials: String, val logo: String, val kind: String, val emoji: String, val sector: String,
    val blurb: String, val open: Boolean, val openText: String, val eta: String, val fee: Long, val minimum: Long, val points: Boolean,
    val distance: String, val zone: String, val currency: String, val categories: List<String>,
    /** Su oferta destacada (vacía = no hay). */
    val featuredTitle: String = "", val featuredText: String = "",
)
/** Una oferta destacada para el cartel de Inicio: la de un negocio abierto de los que salen. */
@Serializable data class PubDirOffer(val slug: String, val business: String, val title: String, val text: String, val emoji: String, val category: String)
@Serializable data class PubDirProduct(val slug: String, val business: String, val id: Long, val name: String, val price: Long, val currency: String)
@Serializable data class PubDirCat(val id: String, val label: String, val emoji: String)
@Serializable data class PubDirectory(
    val sector: String, val title: String, val businesses: List<PubDirCard>, val products: List<PubDirProduct>, val categories: List<PubDirCat>,
    val offers: List<PubDirOffer> = emptyList(),
)

class TiendaDirectorio(private val s: VitrinaServer, private val t: Tienda) {
    /** Buscar en el directorio: 40 por minuto por dirección (la búsqueda de productos recorre muchos negocios). */
    private val searchLimit = RateLimiter(40)
    private val worker by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "directorio").apply { isDaemon = true } } }
    private val backfilled = AtomicBoolean(false)
    /** Los negocios del directorio y cuándo se leyeron sus productos (en memoria: no se consulta la base en cada operación). */
    private val listed = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    private fun <T> db(block: (java.sql.Connection) -> T): T = s.control.txOwn(block)

    // ---------- El índice ----------

    /**
     * Después de cada operación del negocio en la nube: al guardar "Vender en la app" (o los productos que salen) se pone al
     * día enseguida; con lo demás, los productos se vuelven a leer cada 15 minutos como mucho (en segundo plano).
     */
    fun touch(businessId: Long, repo: Repository, op: Op) {
        runCatching {
            when {
                op is Op.SaveSettings || op is Op.SetShopItems -> refresh(businessId, repo)
                productsStale(businessId) -> worker.execute { runCatching { refresh(businessId, s.tenants.repo(businessId)) } }
            }
        }.onFailure { org.slf4j.LoggerFactory.getLogger("directorio").warn("No se puso al día el directorio de {}: {}", businessId, it.toString()) }
    }

    private fun productsStale(id: Long): Boolean {
        val at = listed[id] ?: return false
        if (System.currentTimeMillis() - at < 15 * 60_000L) return false
        listed[id] = System.currentTimeMillis()
        return true
    }

    /** Pone al día lo del negocio en el directorio (o lo quita si ya no debe salir). */
    fun refresh(businessId: Long, repo: Repository) {
        val st = repo.currentSettings()
        val c = Shop.config(st)
        val b = t.bizById(businessId)
        if (b == null || !c.on || !c.directory || !st.modDelivery || st.bookingSlug.isBlank()) {
            db { cn -> cn.u("DELETE FROM tienda_directorio_producto WHERE negocio_id = ?", businessId); cn.u("DELETE FROM tienda_directorio WHERE negocio_id = ?", businessId) }
            listed.remove(businessId)
            return
        }
        val recipes = runCatching { repo.db.recipeQueries.recipeCount().executeAsOne() > 0 }.getOrDefault(false)
        val cats = ShopPay.categoriesOf(c, st.businessType, recipes)
        val kind = ShopPay.category(c, st.businessType)?.let { ShopPay.kindLabel(it) } ?: Clientes.kindLabel(st.businessType)
        val zones = Delivery.zones(st.deliveryZones)
        val coords = Delivery.coordsIn(c.mapLink)
        val logo = st.logoPath?.let { repo.imageFile(it) }?.isFile == true
        val points = Loyalty.of(st).on && c.points
        val products = runCatching { repo.shopProducts().take(Tienda.MAX_PRODUCTS) }.getOrDefault(emptyList())
        val fee = if (zones.isEmpty()) st.deliveryFee else zones.minOf { it.fee }
        db { cn ->
            cn.u("""INSERT INTO tienda_directorio(negocio_id, slug, nombre, nombre_norm, categorias, tipo, sector, descripcion, zonas, config, envio, moneda, puntos, logo, lat, lng, actualizado, productos_al)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                ON CONFLICT (negocio_id) DO UPDATE SET slug = EXCLUDED.slug, nombre = EXCLUDED.nombre, nombre_norm = EXCLUDED.nombre_norm, categorias = EXCLUDED.categorias,
                tipo = EXCLUDED.tipo, sector = EXCLUDED.sector, descripcion = EXCLUDED.descripcion, zonas = EXCLUDED.zonas, config = EXCLUDED.config, envio = EXCLUDED.envio,
                moneda = EXCLUDED.moneda, puntos = EXCLUDED.puntos, logo = EXCLUDED.logo, lat = EXCLUDED.lat, lng = EXCLUDED.lng, actualizado = now(), productos_al = now()""",
                businessId, st.bookingSlug, b.name, ShopPay.norm(b.name), cats.joinToString(","), kind, c.sector, c.blurb, st.deliveryZones, Shop.encode(c), fee,
                st.currencySymbol, points, logo, coords?.first, coords?.second)
            cn.u("DELETE FROM tienda_directorio_producto WHERE negocio_id = ?", businessId)
            if (products.isNotEmpty()) cn.prepareStatement("INSERT INTO tienda_directorio_producto(negocio_id, producto_id, nombre, nombre_norm, precio) VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING").use { ps ->
                val now = Time.now()
                products.forEach { p ->
                    ps.setLong(1, businessId); ps.setLong(2, p.id); ps.setString(3, p.fullName.take(70)); ps.setString(4, ShopPay.norm(p.fullName))
                    ps.setLong(5, com.vitrinapos.data.Offers.effectivePrice(p, now)); ps.addBatch()
                }
                ps.executeBatch()
            }
        }
        listed[businessId] = System.currentTimeMillis()
    }

    /** La primera vez (en cada arranque): los negocios que ya estaban en el directorio antes de que existiera el índice. */
    private fun backfill() {
        if (!backfilled.compareAndSet(false, true)) return
        worker.execute {
            runCatching {
                val ids = db { c -> c.q("SELECT negocio_id FROM reserva_enlace WHERE negocio_id NOT IN (SELECT negocio_id FROM tienda_directorio)") { it.getLong(1) } }
                ids.forEach { id ->
                    runCatching {
                        if (!s.tenants.exists(id)) return@runCatching
                        val repo = s.tenants.repo(id)
                        val c = Shop.config(repo.currentSettings())
                        if (c.on && c.directory) refresh(id, repo)
                    }
                }
            }
        }
    }

    /** "a 250 m" antes que "a 1.2 km" (sin distancia, al final). */
    private fun distanceOrder(text: String): Double {
        val n = Regex("[\\d.,]+").find(text)?.value?.replace(',', '.')?.toDoubleOrNull() ?: return Double.MAX_VALUE
        return if ("km" in text) n * 1000 else n
    }

    // ---------- Buscar ----------

    private class Row(
        val id: Long, val slug: String, val name: String, val cats: Set<String>, val kind: String, val sector: String, val blurb: String, val zones: String,
        val config: String, val fee: Long, val currency: String, val points: Boolean, val logo: Boolean, val lat: Double?, val lng: Double?,
    )

    /**
     * El directorio con los filtros: [category], [query] (nombre, sector o producto), [openNow] y el [sector] del cliente (solo
     * los que le llevan). Con [lat]/[lng] del cliente y del negocio sale la distancia.
     */
    fun search(call: ApplicationCall?, category: String, query: String, openNow: Boolean, sector: String, lat: Double?, lng: Double?): PubDirectory {
        call?.let { if (!searchLimit.allow("dir:" + it.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas búsquedas seguidas. Espera un momento.") }
        backfill()
        val q = ShopPay.norm(query).take(40)
        val cat = category.takeIf { it in ShopPay.categories }.orEmpty()
        val rows = db { c ->
            c.q("SELECT negocio_id, slug, nombre, categorias, tipo, sector, descripcion, zonas, config, envio, moneda, puntos, logo, lat, lng FROM tienda_directorio ORDER BY nombre_norm LIMIT 500") {
                Row(it.getLong(1), it.getString(2), it.getString(3), it.getString(4).split(',').filter { x -> x.isNotBlank() }.toSet(), it.getString(5), it.getString(6),
                    it.getString(7), it.getString(8), it.getString(9), it.getLong(10), it.getString(11), it.getBoolean(12), it.getBoolean(13),
                    it.getObject(14)?.let { _ -> it.getDouble(14) }, it.getObject(15)?.let { _ -> it.getDouble(15) })
            }
        }
        // Los productos que se llaman así (en los negocios del directorio), si se buscó algo de 2 letras o más.
        val productHits: List<PubDirProduct> = if (q.length >= 2) db { c ->
            c.q("""SELECT p.negocio_id, p.producto_id, p.nombre, p.precio FROM tienda_directorio_producto p WHERE p.nombre_norm LIKE ? ORDER BY length(p.nombre_norm), p.nombre_norm LIMIT 200""",
                "%" + q.replace("%", "").replace("_", "") + "%") { r -> Triple(r.getLong(1), r.getLong(2), r.getString(3) to r.getLong(4)) }
        }.mapNotNull { (bid, pid, np) -> rows.firstOrNull { it.id == bid }?.let { PubDirProduct(it.slug, it.name, pid, np.first, np.second, it.currency) } } else emptyList()
        rows.forEach { listed.putIfAbsent(it.id, 0L) }
        val withProducts = productHits.map { it.slug }.toSet()
        val now = Time.now()
        val cards = rows.mapNotNull { r ->
            val cfg = Shop.parse(r.config)
            val zoneList = Delivery.zones(r.zones)
            val open = Shop.openNow(cfg, now)
            val l = ShopPay.Listing(r.id, r.slug, r.name, r.cats, r.sector, zoneList.map { it.name }, r.lat, r.lng)
            if (!ShopPay.matches(l, cat, q, open, openNow, sector, r.slug in withProducts)) return@mapNotNull null
            // Que siga recibiendo pedidos (plan al día, no suspendido).
            if (!t.takingQuick(r.id)) return@mapNotNull null
            val zone = ShopPay.zoneFor(sector, zoneList.map { it.name })
            val zoneFee = zone?.let { z -> zoneList.firstOrNull { it.name == z }?.fee }
            val dist = if (lat != null && lng != null && r.lat != null && r.lng != null) ShopPay.distanceText(ShopPay.meters(lat, lng, r.lat, r.lng)) else ""
            PubDirCard(r.slug, r.name, r.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() },
                if (r.logo) "/v1/tienda/${r.slug}/logo" else "", r.kind, ShopPay.categoryEmoji(ShopPay.categories.firstOrNull { it in r.cats } ?: ""), r.sector, r.blurb,
                open, Shop.openText(cfg, now), Shop.eta(cfg, zone.orEmpty()), zoneFee ?: r.fee, cfg.minimum, r.points, dist, zone.orEmpty(), r.currency,
                ShopPay.categories.filter { it in r.cats }, cfg.featuredTitle, cfg.featuredText)
        }.sortedWith(compareByDescending<PubDirCard> { it.open }.thenBy { it.name.lowercase() }).take(60)
        val shown = cards.map { it.slug }.toSet()
        return PubDirectory(
            sector.trim(), if (sector.isNotBlank()) "Te llevan a ${sector.trim()}" else "Negocios en Vitrina Pedidos", cards,
            productHits.filter { it.slug in shown }.distinctBy { it.slug to it.name.lowercase() }.take(30),
            ShopPay.categories.map { PubDirCat(it, ShopPay.categoryLabel(it), ShopPay.categoryEmoji(it)) },
            // Las ofertas destacadas de los negocios abiertos que salen (los más cerca primero, si se sabe).
            cards.filter { it.open && it.featuredTitle.isNotBlank() }.sortedBy { distanceOrder(it.distance) }.take(5).map {
                PubDirOffer(it.slug, it.name, it.featuredTitle, it.featuredText, it.emoji, it.categories.firstOrNull().orEmpty())
            },
        )
    }
}
