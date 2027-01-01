package com.vitrinapos.server

import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.CatalogItems
import com.vitrinapos.data.CatalogLookupReq
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.Repository
import com.vitrinapos.data.VitrinaCatalog
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Lo que trae una fuente de afuera para un código. */
data class ExternalProduct(val name: String, val brand: String = "", val size: String = "", val category: String = "", val imageUrl: String = "")

/** Otra fuente de productos (Open Food Facts). En las pruebas se cambia por una de mentira: nunca se sale a internet. */
interface ExternalCatalog {
    /** El producto, o null si la fuente no lo tiene. Lanza IOException si no se pudo preguntar (eso no se guarda). */
    fun product(code: String, timeoutMs: Long): ExternalProduct?
    /** La foto (o null). */
    fun image(url: String, timeoutMs: Long): ByteArray?
}

/**
 * Open Food Facts (datos abiertos, licencia ODbL): se le pregunta solo el código, con un nombre de programa genérico y sin
 * nada del negocio. Sus categorías (en inglés) se pasan a las de un colmado.
 */
class OpenFoodFacts : ExternalCatalog {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(1_200)).proxy(ProxySelector.getDefault())
        .followRedirects(HttpClient.Redirect.NORMAL).build()

    override fun product(code: String, timeoutMs: Long): ExternalProduct? {
        val req = HttpRequest.newBuilder(URI("https://world.openfoodfacts.org/api/v2/product/$code.json?fields=$FIELDS"))
            .timeout(Duration.ofMillis(timeoutMs)).header("User-Agent", USER_AGENT).header("Accept", "application/json").GET().build()
        val r = try { http.sendWithin(req, HttpResponse.BodyHandlers.ofString(), extraMs = 500) } catch (e: InterruptedException) { throw IOException(e) }
        if (r.statusCode() == 404) return null
        if (r.statusCode() != 200) throw IOException("Open Food Facts respondió ${r.statusCode()}")
        return parse(r.body())
    }

    override fun image(url: String, timeoutMs: Long): ByteArray? {
        if (!safeImageUrl(url)) return null
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMillis(timeoutMs)).header("User-Agent", USER_AGENT).GET().build()
        val r = try { http.sendWithin(req, HttpResponse.BodyHandlers.ofByteArray(), extraMs = 1_000) } catch (e: InterruptedException) { throw IOException(e) }
        return r.body().takeIf { r.statusCode() == 200 && it.size in 1..MAX_PHOTO }
    }

    companion object {
        const val USER_AGENT = "VitrinaPOS/1.0"
        const val FIELDS = "product_name,product_name_es,brands,quantity,categories,image_front_small_url"
        private val json = Json { ignoreUnknownKeys = true }

        /** Solo fotos de Open Food Facts por https (nunca otra dirección que venga en la respuesta). */
        fun safeImageUrl(url: String): Boolean = runCatching {
            val u = URI(url)
            u.scheme == "https" && (u.host == "openfoodfacts.org" || u.host.endsWith(".openfoodfacts.org"))
        }.getOrDefault(false)

        /** La respuesta de la API v2 → el producto en español sencillo (null si no lo tiene o no trae nombre). */
        fun parse(body: String): ExternalProduct? {
            val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            if (o["status"]?.jsonPrimitive?.intOrNull != 1) return null
            val p = o["product"] as? JsonObject ?: return null
            fun f(k: String) = p[k]?.jsonPrimitive?.contentOrNull?.let { VitrinaCatalog.cleanText(it, 120) }.orEmpty()
            val base = f("product_name_es").ifBlank { f("product_name") }
            if (base.isBlank()) return null
            val brand = f("brands").split(',').firstOrNull()?.trim().orEmpty().take(40)
            val size = f("quantity").take(30)
            val key = VitrinaCatalog.nameKey(base)
            var name = base
            if (brand.isNotBlank() && !key.contains(VitrinaCatalog.nameKey(brand))) name += " $brand"
            if (size.isNotBlank() && !key.contains(VitrinaCatalog.nameKey(size))) name += " $size"
            return ExternalProduct(VitrinaCatalog.cleanName(name), brand, size, category(f("categories")), f("image_front_small_url"))
        }

        /** Las categorías de Open Food Facts → las de un colmado (o vacío si no se parece a ninguna). El orden importa. */
        fun category(cats: String): String {
            val c = cats.lowercase()
            return RULES.firstOrNull { (_, words) -> words.any { c.contains(it) } }?.first.orEmpty()
        }

        private val RULES = listOf(
            "Cervezas y licores" to listOf("beer", "alcoholic", "wine", "rum", "spirit", "liqueur", "cerveza", "ron", "vino", "licor"),
            "Bebidas" to listOf("beverage", "drink", "soda", "juice", "water", "bebida", "jugo", "refresco"),
            "Lácteos" to listOf("dairies", "dairy", "milk", "cheese", "yogurt", "butter", "lácteo", "leche", "queso"),
            "Embutidos" to listOf("sausage", "salami", "ham", "cured meat", "embutido"),
            "Café" to listOf("coffee", "café"),
            "Galletas y dulces" to listOf("biscuit", "cookie", "candy", "candies", "chocolate", "confection", "snack", "galleta", "dulce"),
            "Aceites" to listOf("vegetable oil", "olive oil", "cooking oil", "oils", "aceite"),
            "Víveres" to listOf("cereal", "rice", "pasta", "bean", "legume", "flour", "sugar", "salt", "sauce", "condiment", "canned", "spice",
                "arroz", "habichuela", "harina", "azúcar", "salsa", "enlatado"),
            "Limpieza" to listOf("cleaning", "detergent", "dishwashing", "limpieza", "detergente"),
            "Cuidado personal" to listOf("cosmetic", "hygiene", "shampoo", "soap", "toothpaste", "deodorant", "jabón", "champú"),
            "Bebés" to listOf("baby", "infant", "bebé"),
            "Mascotas" to listOf("pet food", "dog food", "cat food", "mascota"),
        )
        const val MAX_PHOTO = 2 * 1024 * 1024
    }
}

/**
 * Catálogo Vitrina en la nube: código de barras → nombre, categoría, unidad, ITBIS y foto. Lo alimentan los negocios al
 * crear productos nuevos con código (si tienen encendido "Compartir mis productos nuevos…") y, para lo que todavía no
 * tiene, Open Food Facts (guardado un tiempo, lo que sí y lo que no). Nunca guarda ni devuelve precios ni existencias, y a
 * nadie le dice qué negocio puso qué.
 */
class CatalogoVitrina(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("catalogo")
    /** La otra fuente (null = ninguna). Las pruebas ponen una de mentira. */
    @Volatile var external: ExternalCatalog? = OpenFoodFacts()
    /** Lo más que se le da a la otra fuente en una búsqueda (el equipo espera ~2 s en total). */
    @Volatile var externalBudgetMs = 1_400L

    val dir: File get() = File(s.config.dataDir, "catalogo-vitrina").apply { mkdirs() }

    val lookupLimit = RateLimiter(120)
    val searchLimit = RateLimiter(90)
    val photoLimit = RateLimiter(240)
    /** Aportes por negocio y hora (crear 600 productos a mano en una hora ya es mucho). */
    val contributeLimit = RateLimiter(600, 3_600_000L)

    /** Fotos de Open Food Facts que se están bajando (la foto se pide un instante después de la búsqueda). */
    private val pending = ConcurrentHashMap<String, CompletableFuture<Boolean>>()
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "catalogo-fotos").apply { isDaemon = true } }

    // ---------- Buscar ----------

    /** Los códigos que se conocen (del catálogo Vitrina, o de Open Food Facts). Los que no, no salen. */
    fun lookup(codes: List<String>): List<CatalogItem> {
        val started = System.currentTimeMillis()
        val clean = codes.map { it.trim() }.filter { VitrinaCatalog.validCode(it) }.distinct().take(VitrinaCatalog.MAX_CODES)
        if (clean.isEmpty()) return emptyList()
        val known = s.control.tx { c ->
            c.q("SELECT codigo, nombre, categoria, unidad, itbis, foto, confirmado FROM catalogo_producto WHERE visible AND codigo = ANY(?)", clean.toTypedArray()) { it.vitrina() }
        }.associateBy { it.code }
        val missing = clean.filter { it !in known }
        val cached = if (missing.isEmpty()) emptyMap() else s.control.tx { c ->
            c.q("SELECT codigo, encontrado, nombre, marca, presentacion, categoria, foto FROM catalogo_externo WHERE vence > now() AND codigo = ANY(?)", missing.toTypedArray()) { rs ->
                rs.getString(1) to (if (rs.getBoolean(2)) CatalogItem(rs.getString(1), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), photo = rs.getString(7), source = VitrinaCatalog.OFF) else null)
            }
        }.toMap()
        val asked = HashMap<String, CatalogItem?>()
        val ext = external
        if (ext != null) for (code in missing.filter { it !in cached }.take(3)) {
            val left = externalBudgetMs - (System.currentTimeMillis() - started)
            if (left < 300) break
            asked[code] = fetchExternal(ext, code, left)
        }
        return clean.mapNotNull { known[it] ?: cached[it] ?: asked[it] }
    }

    private fun ResultSet.vitrina() = CatalogItem(
        getString(1), getString(2), category = getString(3), unit = getString(4), itbis = getBigDecimal(5)?.toDouble(),
        photo = getString(6), source = VitrinaCatalog.VITRINA, confirmed = getInt(7),
    )

    /** Pregunta a la otra fuente y guarda la respuesta (encontrado: 30 días; no encontrado: 3 días). Un error no se guarda. */
    private fun fetchExternal(ext: ExternalCatalog, code: String, timeoutMs: Long): CatalogItem? {
        val p = try { ext.product(code, timeoutMs) } catch (e: Exception) { log.info("Open Food Facts no respondió para {}: {}", code, e.message); return null }
        val photo = if (p != null && p.imageUrl.isNotBlank()) "off_${code}_${Secure.digits(6)}.jpg" else ""
        s.control.tx { c ->
            c.u("""INSERT INTO catalogo_externo(codigo, fuente, encontrado, nombre, busqueda, marca, presentacion, categoria, foto, vence, actualizado)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                   ON CONFLICT (codigo) DO UPDATE SET encontrado = excluded.encontrado, nombre = excluded.nombre, busqueda = excluded.busqueda,
                     marca = excluded.marca, presentacion = excluded.presentacion, categoria = excluded.categoria, foto = excluded.foto,
                     vence = excluded.vence, actualizado = now()""",
                code, VitrinaCatalog.OFF, p != null, p?.name.orEmpty(), VitrinaCatalog.nameKey(p?.name.orEmpty()), p?.brand.orEmpty(), p?.size.orEmpty(),
                p?.category.orEmpty(), photo, Timestamp(System.currentTimeMillis() + if (p != null) FOUND_MS else NOT_FOUND_MS))
        }
        if (p == null) return null
        // La foto se baja aparte (la respuesta no la espera); si se pide antes de que llegue, se espera un poco.
        if (photo.isNotBlank()) pending[photo] = CompletableFuture.supplyAsync({
            val bytes = runCatching { ext.image(p.imageUrl, 4_000) }.getOrNull()
            if (bytes != null) File(dir, photo).writeBytes(bytes)
            else runCatching { s.control.tx { c -> c.u("UPDATE catalogo_externo SET foto = '' WHERE codigo = ? AND foto = ?", code, photo) } }
            bytes != null
        }, pool).whenComplete { _, _ -> pending.remove(photo) }
        return CatalogItem(code, p.name, p.brand, p.size, p.category, photo = photo, source = VitrinaCatalog.OFF)
    }

    /** Nombres parecidos (para las sugerencias al escribir). Cada palabra tiene que estar. */
    fun search(text: String): List<CatalogItem> {
        val words = VitrinaCatalog.nameKey(text).split(' ').filter { it.length >= 2 }.take(4)
        if (words.isEmpty()) return emptyList()
        val where = words.joinToString(" AND ") { "busqueda LIKE ?" }
        val args = words.map { "%$it%" }.toTypedArray()
        return s.control.tx { c ->
            val mine = c.q("SELECT codigo, nombre, categoria, unidad, itbis, foto, confirmado FROM catalogo_producto WHERE visible AND $where ORDER BY confirmado DESC, nombre LIMIT 8", *args) { it.vitrina() }
            val off = if (mine.size >= 8) emptyList() else c.q("SELECT codigo, nombre, marca, presentacion, categoria, foto FROM catalogo_externo WHERE encontrado AND vence > now() AND $where ORDER BY nombre LIMIT ${8 - mine.size}", *args) { rs ->
                CatalogItem(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), photo = rs.getString(6), source = VitrinaCatalog.OFF)
            }
            (mine + off.filter { o -> mine.none { it.code == o.code } }).distinctBy { VitrinaCatalog.nameKey(it.name) }
        }
    }

    /** El archivo de una foto del catálogo (si todavía se está bajando, espera un poco). */
    fun photo(name: String): File? {
        if (!PHOTO_NAME.matches(name)) return null
        pending[name]?.let { runCatching { it.get(4, TimeUnit.SECONDS) } }
        return File(dir, name).takeIf { it.isFile }
    }

    // ---------- Aportes ----------

    /** Un negocio creó un producto nuevo (en la nube): si comparte, su código, nombre, categoría, unidad, ITBIS y foto. */
    fun fromNewProduct(biz: Long, repo: Repository, productId: Long) {
        val st = repo.currentSettings()
        if (!st.shareCatalog) return
        val p = repo.db.productQueries.selectById(productId).executeAsOneOrNull() ?: return
        if (p.isService == 1L || !VitrinaCatalog.validCode(p.code)) return
        val cat = p.categoryId?.let { c -> repo.db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == c }?.name }.orEmpty()
        val itbis = when {
            p.taxable == 0L -> 0.0
            st.taxRate <= 0 -> null
            else -> Itbis.lineRate(true, p.taxRate, st.taxRate)
        }
        contribute(biz, p.code, p.name, cat, p.unit, itbis, repo.imageFile(p.imagePath))
    }

    /** Anota lo que puso un negocio y vuelve a decidir qué se muestra de ese código. false si no se aceptó. */
    fun contribute(biz: Long, code: String, name: String, category: String, unit: String, itbis: Double?, photo: File?): Boolean {
        val c = code.trim()
        if (!VitrinaCatalog.validCode(c)) return false
        val n = VitrinaCatalog.cleanName(name)
        val key = VitrinaCatalog.nameKey(n)
        if (n.length < 3 || key.length < 3 || key.all { it.isDigit() || it == ' ' }) return false
        if (!contributeLimit.allow("b$biz")) return false
        val pic = photo?.takeIf { it.isFile && it.length() in 1..OpenFoodFacts.MAX_PHOTO.toLong() }?.let { f ->
            "v_${c}_${Secure.digits(8)}.jpg".also { f.copyTo(File(dir, it), overwrite = true) }
        }.orEmpty()
        var old = ""
        s.control.tx { cn ->
            old = cn.q("SELECT foto FROM catalogo_aporte WHERE codigo = ? AND negocio_id = ?", c, biz) { it.getString(1) }.firstOrNull().orEmpty()
            cn.u("""INSERT INTO catalogo_aporte(codigo, negocio_id, nombre, clave, categoria, unidad, itbis, foto) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (codigo, negocio_id) DO UPDATE SET nombre = excluded.nombre, clave = excluded.clave, categoria = excluded.categoria,
                      unidad = excluded.unidad, itbis = excluded.itbis,
                      foto = CASE WHEN excluded.foto <> '' THEN excluded.foto ELSE catalogo_aporte.foto END, actualizado = now()""",
                c, biz, n, key, VitrinaCatalog.cleanText(category, 40), VitrinaCatalog.cleanUnit(unit), VitrinaCatalog.cleanItbis(itbis)?.toBigDecimal(), pic)
            recompute(cn, c)
        }
        // La foto de antes de ese negocio ya no se usa.
        if (pic.isNotBlank() && old.isNotBlank() && old != pic) File(dir, old).delete()
        return true
    }

    private class Aporte(val name: String, val key: String, val category: String, val unit: String, val itbis: Double?, val photo: String)

    /**
     * Lo que se muestra de un código: el nombre que más negocios pusieron (si empatan, el primero). Se muestra con 2 o más
     * negocios de acuerdo, o con uno solo si nadie le puso otro nombre.
     */
    private fun recompute(c: Connection, code: String) {
        val rows = c.q("SELECT nombre, clave, categoria, unidad, itbis, foto FROM catalogo_aporte WHERE codigo = ? ORDER BY creado, negocio_id", code) {
            Aporte(it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getBigDecimal(5)?.toDouble(), it.getString(6))
        }
        if (rows.isEmpty()) { c.u("DELETE FROM catalogo_producto WHERE codigo = ?", code); return }
        val groups = rows.groupBy { it.key }
        val best = groups.values.sortedWith(compareByDescending<List<Aporte>> { it.size }.thenBy { rows.indexOf(it.first()) }).first()
        val visible = best.size >= 2 || groups.size == 1
        fun <T> common(pick: (Aporte) -> T?): T? = (best.mapNotNull(pick).takeIf { it.isNotEmpty() } ?: rows.mapNotNull(pick))
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val name = best.groupingBy { it.name }.eachCount().maxByOrNull { it.value }!!.key
        val photo = best.lastOrNull { it.photo.isNotBlank() }?.photo ?: rows.lastOrNull { it.photo.isNotBlank() }?.photo.orEmpty()
        c.u("""INSERT INTO catalogo_producto(codigo, nombre, busqueda, categoria, unidad, itbis, foto, confirmado, negocios, visible, actualizado)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
               ON CONFLICT (codigo) DO UPDATE SET nombre = excluded.nombre, busqueda = excluded.busqueda, categoria = excluded.categoria,
                 unidad = excluded.unidad, itbis = excluded.itbis, foto = excluded.foto, confirmado = excluded.confirmado,
                 negocios = excluded.negocios, visible = excluded.visible, actualizado = now()""",
            code, name, VitrinaCatalog.nameKey(name), common { it.category.ifBlank { null } }.orEmpty(), common { it.unit.ifBlank { null } } ?: "und",
            common { it.itbis }?.toBigDecimal(), photo, best.size, rows.size, visible)
    }

    companion object {
        const val FOUND_MS = 30L * 24 * 3_600_000
        const val NOT_FOUND_MS = 3L * 24 * 3_600_000
        val PHOTO_NAME = Regex("(v|off)_[0-9]{8,14}_[0-9]{6,8}\\.jpg")
    }
}

/** Lo que piden los equipos (con su sesión): buscar códigos, buscar nombres y bajar fotos. */
fun Route.catalogoApi(s: VitrinaServer) {
    // 1.87: buscar en el catálogo Vitrina es parte de "Escanear y crear" (módulo escanear).
    fun planHasScan(business: Long) {
        if (Modules.SCAN !in s.entitlements(business).modules) throw ApiError(HttpStatusCode.Forbidden, "Tu plan no incluye el módulo de ${Modules.labels[Modules.SCAN]}")
    }
    post("/catalogo/codigos") {
        val ctx = s.device(call)
        planHasScan(ctx.claims.business)
        if (!s.catalog.lookupLimit.allow(ctx.device.id)) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas búsquedas: espera un momento")
        val r = call.receive<CatalogLookupReq>()
        if (r.codes.size > VitrinaCatalog.MAX_CODES) throw ApiError(HttpStatusCode.BadRequest, "Máximo ${VitrinaCatalog.MAX_CODES} códigos a la vez")
        call.respond(CatalogItems(withContext(Dispatchers.IO) { s.catalog.lookup(r.codes) }))
    }
    get("/catalogo/nombres") {
        val ctx = s.device(call)
        planHasScan(ctx.claims.business)
        if (!s.catalog.searchLimit.allow(ctx.device.id)) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas búsquedas: espera un momento")
        val q = call.request.queryParameters["q"].orEmpty().take(60)
        call.respond(CatalogItems(withContext(Dispatchers.IO) { s.catalog.search(q) }))
    }
    get("/catalogo/fotos/{nombre}") {
        val ctx = s.device(call)
        if (!s.catalog.photoLimit.allow(ctx.device.id)) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas fotos: espera un momento")
        val f = withContext(Dispatchers.IO) { s.catalog.photo(call.parameters["nombre"].orEmpty()) } ?: throw ApiError(HttpStatusCode.NotFound, "No existe la foto")
        call.respondStored(f)
    }
}
