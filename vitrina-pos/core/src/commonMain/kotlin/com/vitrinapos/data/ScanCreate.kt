package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.net.HttpStatusException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException

// ================= Catálogo Vitrina (códigos de barras compartidos) =================

/**
 * Un producto del catálogo Vitrina: lo que se sabe de un código de barras. Nunca lleva precios, existencias ni de qué
 * negocio salió.
 */
@Serializable
data class CatalogItem(
    val code: String,
    val name: String,
    val brand: String = "",
    /** Presentación o tamaño ("5 lb", "32 oz"). */
    val size: String = "",
    val category: String = "",
    /** "und", "lb", "kg"… */
    val unit: String = "und",
    /** 18, 16 o 0 (exento); null = no se sabe. */
    val itbis: Double? = null,
    /** La foto en el catálogo ("" = sin foto): se baja con [CatalogApi.catalogPhoto]. */
    val photo: String = "",
    /** [VitrinaCatalog.VITRINA] (lo pusieron negocios de Vitrina) u [VitrinaCatalog.OFF] (Open Food Facts). */
    val source: String = VitrinaCatalog.VITRINA,
    /** Cuántos negocios distintos le pusieron ese mismo nombre. */
    val confirmed: Int = 0,
)

@Serializable data class CatalogLookupReq(val codes: List<String> = emptyList())
@Serializable data class CatalogItems(val items: List<CatalogItem> = emptyList())

/** Lo que pide el equipo al catálogo Vitrina (en la nube, con la sesión del equipo). Sin conexión, lanza IOException. */
interface CatalogApi {
    suspend fun catalogLookup(codes: List<String>): List<CatalogItem>
    suspend fun catalogSearch(text: String): List<CatalogItem>
    suspend fun catalogPhoto(name: String): ByteArray?
}

/** Reglas del catálogo Vitrina que usan la app y la nube. */
object VitrinaCatalog {
    const val VITRINA = "vitrina"
    const val OFF = "off"
    /** La atribución que pide Open Food Facts donde se muestran sus datos. */
    const val OFF_CREDIT = "Datos: Open Food Facts (ODbL)"
    /** Lo más que se espera al catálogo al escanear: después se sigue escribiendo a mano. */
    const val LOOKUP_MS = 2_000L
    const val MAX_CODES = 50
    /** Unidades que se aceptan del catálogo. */
    val units = listOf("und", "lb", "kg", "oz", "m", "caja", "par", "paquete")

    /**
     * Solo códigos de barras de fábrica (EAN-13, UPC-A, EAN-8 y GTIN-14) con su dígito verificador. Los códigos internos
     * de cada tienda (los que empiezan en 2, como los que inventa la app, los pesables y los UPC 2 y 4) no sirven a otros.
     */
    fun validCode(raw: String): Boolean {
        val c = raw.trim()
        if (c.length !in setOf(8, 12, 13, 14) || c.any { it !in '0'..'9' } || c.all { it == '0' }) return false
        if (!checksumOk(c)) return false
        return when (c.length) {
            8 -> c[0] != '0' && c[0] != '2'
            12 -> c[0] != '2' && c[0] != '4'
            13 -> c[0] != '2' && !c.startsWith("02") && !c.startsWith("04")
            else -> c[1] != '2'
        }
    }

    /** Dígito verificador GS1: de derecha a izquierda, pesos 3 y 1. */
    fun checksumOk(c: String): Boolean {
        if (c.length < 2 || c.any { it !in '0'..'9' }) return false
        var sum = 0
        for (i in 0 until c.length - 1) {
            val d = c[c.length - 2 - i] - '0'
            sum += if (i % 2 == 0) d * 3 else d
        }
        return (10 - sum % 10) % 10 == c.last() - '0'
    }

    private val small = setOf("de", "del", "la", "las", "el", "los", "y", "con", "sin", "en", "para", "a")
    private val unitWords = setOf("lb", "lbs", "oz", "kg", "g", "gr", "ml", "cc", "und", "l", "lt", "ltr", "mg")

    /** Texto limpio: sin caracteres raros, espacios de más ni comillas alrededor. */
    fun cleanText(s: String, max: Int = 80): String =
        s.filter { !it.isISOControl() }.replace(Regex("\\s+"), " ").trim().trim('"', '\'', '´', '`', ',', ';', '-', ' ').take(max).trim()

    /** Nombre del producto: limpio y, si vino todo en mayúsculas, en letra normal ("ARROZ SELECTO 5 LB" → "Arroz Selecto 5 lb"). */
    fun cleanName(s: String): String {
        var t = cleanText(s, 120)
        if (t.length > 3 && t.any { it.isLetter() } && t == t.uppercase()) {
            t = t.lowercase().split(' ').mapIndexed { i, w ->
                when {
                    w in unitWords -> if (w == "l") "L" else w
                    i > 0 && w in small -> w
                    else -> w.replaceFirstChar { it.uppercase() }
                }
            }.joinToString(" ")
        }
        return t
    }

    /** Para comparar nombres: minúsculas, sin acentos ni signos. "Arroz Selecto, 5 LB" = "arroz selecto 5 lb". */
    fun nameKey(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ").trim()

    fun cleanUnit(u: String): String = Scale.norm(u).let { n -> units.firstOrNull { it == n } } ?: when (u.trim().lowercase()) {
        "unidad", "unidades", "u", "un", "pza", "pieza" -> "und"; "metro", "metros" -> "m"; else -> "und"
    }

    fun cleanItbis(r: Double?): Double? = r?.takeIf { it == 0.0 || it == Itbis.REDUCED || it == Itbis.NORMAL }

    /** "Libra", "Unidad"… para "Se vende por". */
    fun unitLabel(u: String): String = when (u) {
        "und" -> "Unidad"; "lb" -> "Libra"; "kg" -> "Kilo"; "oz" -> "Onza"; "m" -> "Metro"; "caja" -> "Caja"; "par" -> "Par"; "paquete" -> "Paquete"
        else -> u
    }
}

// ================= Lector con otro idioma de teclado =================

/**
 * Un lector de códigos que escribe como teclado en inglés (EE. UU.), en una computadora con el teclado en español, pone
 * "'" donde el código tiene "-" (JACL-P210 sale JACL'P210): es la misma tecla en los dos teclados. Al buscar un código que
 * no aparece tal cual, se prueba también con ese cambio (y al revés, por si se guardó así). Lo que se guarda nunca se
 * cambia. Si dos productos solo se diferencian en eso, gana el que coincide tal cual.
 */
object ScanCodes {
    fun layoutVariants(code: String): List<String> = buildList {
        if ('\'' in code) add(code.replace('\'', '-'))
        if ('-' in code) add(code.replace('-', '\''))
    }.filter { it != code }.distinct()
}

// ================= Escanear y crear =================

/** Un código escaneado en la sesión: un producto que ya existe ([productId]) o uno que todavía no entra al catálogo. */
@Serializable
data class ScanEntry(
    val code: String,
    val productId: Long? = null,
    val name: String = "",
    val category: String = "",
    val unit: String = "und",
    /** 18, 16 o 0 (exento). */
    val itbis: Double = Itbis.NORMAL,
    val cost: Long? = null,
    val price: Long? = null,
    /** "Tengo": la existencia (de un producto, la de esta sucursal). */
    val stock: Double = 1.0,
    val origin: String = ScanCreate.NEW,
    /** Foto ya guardada en el equipo (nombre del archivo). */
    val photo: String? = null,
    val brand: String = "",
    val at: Long = 0,
    /** Un producto que ya tenías: cómo estaba antes de esta sesión (para dejarlo igual si se quita de la lista). */
    val before: ScanBefore? = null,
    /** Lo que esta sesión le sumó (o restó) a la existencia: es lo que se devuelve si se quita de la lista. */
    val added: Double = 0.0,
)

/** Un producto que ya tenías, como estaba al escanearlo por primera vez en la sesión. */
@Serializable
data class ScanBefore(
    val name: String,
    val categoryId: Long? = null,
    val unit: String = "und",
    val itbis: Double = Itbis.NORMAL,
    val cost: Long = 0,
    val price: Long = 0,
    val photo: String? = null,
)

/** Lo que pasó al quitar un código de la sesión, con lo necesario para deshacerlo. */
data class ScanRemoval(
    val entry: ScanEntry,
    /** Dónde estaba en la lista (al deshacer vuelve ahí). */
    val index: Int,
    val kind: Kind,
    val message: String,
    /** Lo que salió de la existencia al quitarlo (un producto que ya tenías): al deshacer vuelve a entrar. */
    val stockBack: Double = 0.0,
) {
    enum class Kind {
        /** Todavía no era producto (le faltaba el precio o el nombre): solo sale de la lista. */
        LIST,
        /** Se creó en esta sesión y no se usó: se borró del catálogo. */
        DELETED,
        /** Se creó en esta sesión, pero ya se vendió o se usó: sale de la lista y sigue en el catálogo. */
        KEPT,
        /** Ya lo tenías: volvió a como estaba (precio, costo… y la existencia, con un ajuste). */
        REVERTED,
    }
}

enum class ScanStatus(val label: String) { READY("Listo"), NEW("Nuevo"), NO_PRICE("Falta precio"), NO_NAME("Falta nombre") }

/** Por qué no se buscó en el catálogo Vitrina. */
enum class LookupGap { NONE, OFFLINE, NO_ACCOUNT }

/** Lo que pasó con un código escaneado. */
sealed interface ScanResult {
    val entry: ScanEntry
    /** Ya estaba en la sesión: se sumó 1 a "Tengo". */
    data class Again(override val entry: ScanEntry) : ScanResult
    /** Ya estaba en tu catálogo. */
    data class Mine(override val entry: ScanEntry) : ScanResult
    /** Salió del catálogo Vitrina (o de Open Food Facts). */
    data class FromCatalog(override val entry: ScanEntry, val item: CatalogItem) : ScanResult
    /** No está en ningún catálogo: se escribe el nombre. */
    data class NotFound(override val entry: ScanEntry, val gap: LookupGap) : ScanResult
}

data class ScanCounts(val scanned: Int, val catalog: Int, val fresh: Int, val noPrice: Int, val today: Int)

@Serializable private data class ScanSaved(val entries: List<ScanEntry> = emptyList(), val quick: Boolean = false)

/**
 * Escanear y crear: cada código se busca en tu catálogo, después en el catálogo Vitrina y si no, se escribe una vez.
 * Los productos se crean y cambian con las operaciones de siempre (SaveProduct, y la existencia con una entrada de
 * mercancía o un ajuste, para que el kardex cuadre). Un producto sin precio no entra al catálogo (se vendería en 0):
 * queda en la lista de la sesión como "Falta precio" (o "Falta nombre") hasta que se le ponga.
 *
 * La sesión (la lista) se guarda en este equipo: sobrevive si se cierra la app. No se sincroniza.
 */
class ScanCreate(private val repo: Repository, private val api: () -> CatalogApi?) {
    private val lock = Mutex()
    private val saved = load()
    private val _entries = MutableStateFlow(saved.entries)
    /** La sesión, el último escaneado primero. */
    val entries: StateFlow<List<ScanEntry>> = _entries
    private val _quick = MutableStateFlow(saved.quick)
    /** Modo rápido: solo se escanea; los precios se ponen después en la lista. */
    val quick: StateFlow<Boolean> = _quick

    fun setQuick(on: Boolean) { _quick.value = on; persist() }

    fun entry(code: String): ScanEntry? = _entries.value.firstOrNull { it.code == code.trim() }

    /** Como [entry]; si no está tal cual, con el cambio del idioma del teclado del lector ([ScanCodes]). */
    private fun entryLike(code: String): ScanEntry? = entry(code) ?: ScanCodes.layoutVariants(code.trim()).firstNotNullOfOrNull { entry(it) }

    /** Un código leído (cámara, lector o escrito). */
    suspend fun scan(raw: String): ScanResult = lock.withLock {
        val code = raw.trim()
        if (code.isEmpty()) throw RuleException("El código está vacío")
        entryLike(code)?.let { return@withLock ScanResult.Again(bumpLocked(it)) }
        // Una etiqueta de la báscula cambia con cada peso: no se guarda como código de un producto.
        if (Scale.looksLikeLabel(code)) {
            val owner = withContext(repo.io) { Scale.labelOwner(code, repo.db.productQueries.selectActive().executeAsList()) }
            if (owner != null) throw RuleException("Es una etiqueta de la báscula (${owner.name}): cambia con cada peso y no sirve como código. Ese producto se vende escaneando su etiqueta en Vender.")
        }
        val now = Time.now()
        val business = repo.currentSettings().taxRate
        val defaultItbis = if (business > 0) Itbis.NORMAL else 0.0
        findProduct(code)?.let { p ->
            val e = ScanEntry(code, p.id, p.name, categoryName(p.categoryId), p.unit, p.itbisRate(business), p.cost, p.price,
                withContext(repo.io) { repo.stockAt(p.id) }, MINE, p.imagePath, at = now,
                before = ScanBefore(p.name, p.categoryId, p.unit, p.itbisRate(business), p.cost, p.price, p.imagePath))
            put(e)
            return@withLock ScanResult.Mine(e)
        }
        val a = api()
        var gap = if (a == null) LookupGap.NO_ACCOUNT else LookupGap.NONE
        val item = if (a == null) null else try {
            // Nunca se hace esperar más de ~2 s: si tarda, se escribe a mano.
            val r = withTimeoutOrNull(VitrinaCatalog.LOOKUP_MS) { a.catalogLookup(listOf(code)) }
            if (r == null) gap = LookupGap.OFFLINE
            r?.firstOrNull { it.code == code && it.name.isNotBlank() }
        } catch (e: HttpStatusException) { null } catch (e: IOException) { gap = LookupGap.OFFLINE; null }
        if (item != null) {
            val e = ScanEntry(code, null, VitrinaCatalog.cleanName(item.name), item.category, VitrinaCatalog.cleanUnit(item.unit),
                VitrinaCatalog.cleanItbis(item.itbis)?.let { if (business > 0) it else 0.0 } ?: defaultItbis,
                origin = if (item.source == VitrinaCatalog.OFF) OFF else CATALOG, brand = item.brand, at = now)
            put(e)
            return@withLock ScanResult.FromCatalog(e, item)
        }
        val e = ScanEntry(code, itbis = defaultItbis, origin = NEW, at = now)
        put(e)
        ScanResult.NotFound(e, gap)
    }

    /** Suma 1 a "Tengo" (el mismo código otra vez). */
    suspend fun bump(code: String): ScanEntry = lock.withLock { bumpLocked(entry(code) ?: throw RuleException("Ese código no está en la sesión")) }

    private suspend fun bumpLocked(e: ScanEntry): ScanEntry {
        val id = e.productId
        val p = id?.let { repo.productById(it) }
        val updated = if (p != null) {
            val tracked = p.trackStock == 1L
            if (tracked) repo.registerEntry(listOf(EntryLine(p.id, 1.0, null)), null, NOTE)
            e.copy(stock = withContext(repo.io) { repo.stockAt(p.id) }, added = e.added + if (tracked) 1.0 else 0.0)
        } else e.copy(productId = null, stock = e.stock + 1)
        put(updated, top = false)
        return updated
    }

    /**
     * Guarda lo escrito de un código: si ya es producto, cambia lo que cambió (precio, costo, nombre…) y la existencia; si
     * no, lo crea en cuanto tenga nombre y precio. Sin precio (o sin nombre) queda en la sesión. Devuelve cómo quedó.
     */
    suspend fun save(desired: ScanEntry): ScanEntry = lock.withLock {
        val old = entry(desired.code) ?: desired
        val e = desired.copy(name = desired.name.replace(Regex("\\s+"), " ").trim(), category = desired.category.trim(),
            productId = old.productId, origin = old.origin, at = old.at.takeIf { it > 0 } ?: Time.now(), stock = desired.stock.coerceAtLeast(0.0),
            before = old.before, added = old.added)
        val p = e.productId?.let { repo.productById(it) }
        val updated = if (p != null) updateProduct(p, e) else if (e.name.isNotBlank() && (e.price ?: 0) > 0) createProduct(e) else e.copy(productId = null)
        put(updated, top = false)
        updated
    }

    private suspend fun updateProduct(p: Product, e: ScanEntry): ScanEntry {
        val business = repo.currentSettings().taxRate
        val price = e.price?.takeIf { it > 0 } ?: p.price
        val cost = e.cost ?: p.cost
        val name = e.name.ifBlank { p.name }
        val catId = if (e.category.isBlank()) p.categoryId else categoryFor(e.category)
        val rate = e.itbis
        val taxChanged = (rate > 0) != (p.taxable == 1L) || (rate > 0 && rate != p.itbisRate(business))
        val photo = e.photo ?: p.imagePath
        if (price != p.price || cost != p.cost || name != p.name || catId != p.categoryId || e.unit != p.unit || taxChanged || photo != p.imagePath) {
            repo.saveProduct(p.asDraft().copy(name = name, price = price, cost = cost, categoryId = catId, unit = e.unit.ifBlank { p.unit },
                imagePath = photo, taxable = if (taxChanged) rate > 0 else p.taxable == 1L, taxRate = if (taxChanged) rate.takeIf { it > 0 } else null))
        }
        var delta = 0.0
        if (p.trackStock == 1L && p.serialized != 1L) {
            val here = withContext(repo.io) { repo.stockAt(p.id) }
            delta = e.stock - here
            if (delta > 1e-9) repo.registerEntry(listOf(EntryLine(p.id, delta, null)), null, NOTE)
            else if (delta < -1e-9) repo.adjustStock(p.id, e.stock, NOTE, seen = here)
            else delta = 0.0
        }
        val now = repo.productById(p.id) ?: p
        return e.copy(name = now.name, price = now.price, cost = now.cost, photo = now.imagePath,
            stock = if (now.trackStock == 1L) withContext(repo.io) { repo.stockAt(p.id) } else e.stock, added = e.added + delta)
    }

    private suspend fun createProduct(e: ScanEntry): ScanEntry {
        val id = repo.saveProduct(ProductDraft(
            null, e.name, e.code, categoryFor(e.category), null, e.cost ?: 0, e.price!!, e.stock, 0.0, e.unit.ifBlank { "und" },
            e.itbis > 0, true, e.photo, "", taxRate = e.itbis.takeIf { it > 0 },
        ))
        return e.copy(productId = id, added = e.stock)
    }

    /**
     * Quitar de la lista (el zafacón): deshace lo que esta sesión hizo con ese código.
     *  - Todavía no era producto: solo sale de la lista.
     *  - Se creó en esta sesión y no se ha usado: se borra del catálogo (pide "Borrar registros") y lo que entró sale con un ajuste.
     *  - Se creó en esta sesión y ya se vendió (o está en una compra…): sale de la lista y sigue en el catálogo.
     *  - Ya lo tenías: vuelve a como estaba (lo que la sesión le cambió) y lo que le sumó a "Tengo" sale con un ajuste.
     * [can]: si quien usa la app tiene ese permiso. Sin permiso no cambia nada (lanza el motivo). Se deshace con [undo].
     */
    suspend fun removeEntry(code: String, can: (Permission) -> Boolean = { true }): ScanRemoval = lock.withLock {
        val e = entry(code) ?: throw RuleException("Ese código ya no está en la lista")
        val index = _entries.value.indexOfFirst { it.code == e.code }
        val label = e.name.ifBlank { e.code }
        val p = e.productId?.let { repo.productById(it) }?.takeIf { it.active == 1L }
        val r = when {
            p == null -> ScanRemoval(e, index, ScanRemoval.Kind.LIST, "Se quitó «$label»")
            e.origin != MINE -> deleteCreated(p, e, index, label, can)
            else -> revert(p, e, index, label, can)
        }
        _entries.value = _entries.value.filterNot { it.code == e.code }
        persist()
        r
    }

    /** Uno creado en esta sesión: se borra si no se ha usado; si ya se usó, sigue en el catálogo. */
    private suspend fun deleteCreated(p: Product, e: ScanEntry, index: Int, label: String, can: (Permission) -> Boolean): ScanRemoval {
        fun kept(why: String) = ScanRemoval(e, index, ScanRemoval.Kind.KEPT, "$why: se quitó de la lista pero sigue en el catálogo")
        withContext(repo.io) { repo.productUse(p.id) }?.let { return kept(it) }
        if (!can(Permission.DELETE_RECORDS)) throw RuleException(
            "No tienes permiso para borrar productos (${Permission.DELETE_RECORDS.title}): «$label» ya está en tu catálogo. Pídele al administrador que lo quite.")
        try {
            repo.deleteProduct(p.id, unusedOnly = true)
        } catch (x: Exception) {
            // En la nube (o en el principal) ya tenía ventas de otra caja que no habían llegado aquí: se queda en el catálogo.
            val why = x.message.orEmpty().trim()
            if (x is RuleException || x is HttpStatusException) if (why.endsWith(IN_USE)) return kept(why.removeSuffix(IN_USE))
            throw x
        }
        return ScanRemoval(e, index, ScanRemoval.Kind.DELETED, "Se quitó «$label»")
    }

    /** Uno que ya tenías: lo que la sesión le cambió vuelve a como estaba (si nadie lo cambió después) y la existencia, con un ajuste. */
    private suspend fun revert(p: Product, e: ScanEntry, index: Int, label: String, can: (Permission) -> Boolean): ScanRemoval {
        val business = repo.currentSettings().taxRate
        val b = e.before
        var draft: ProductDraft? = null
        var costBack = false
        if (b != null) {
            // Vuelve lo que sigue como lo dejó la sesión; lo que otro cambió después se respeta.
            fun <T> back(now: T, session: T?, was: T): T = if (session != null && now != was && now == session) was else now
            val name = back(p.name, e.name.ifBlank { null }, b.name)
            val price = back(p.price, e.price, b.price)
            val cost = back(p.cost, e.cost, b.cost)
            val unit = back(p.unit, e.unit, b.unit)
            val photo = back(p.imagePath, e.photo, b.photo)
            val catNow = categoryName(p.categoryId)
            val catId = if (p.categoryId != b.categoryId && catNow.equals(e.category.trim(), true)) b.categoryId else p.categoryId
            val rateNow = p.itbisRate(business)
            val rateBack = rateNow != b.itbis && rateNow == e.itbis
            if (name != p.name || price != p.price || cost != p.cost || unit != p.unit || photo != p.imagePath || catId != p.categoryId || rateBack) {
                costBack = cost != p.cost
                draft = p.asDraft().copy(name = name, price = price, cost = cost, unit = unit, imagePath = photo, categoryId = catId,
                    taxable = if (rateBack) b.itbis > 0 else p.taxable == 1L, taxRate = if (rateBack) b.itbis.takeIf { it > 0 } else null)
            }
        }
        val stock = p.trackStock == 1L && p.serialized != 1L && kotlin.math.abs(e.added) > 1e-9
        // Los permisos antes de cambiar nada: o vuelve todo, o nada.
        if (draft != null && !can(Permission.CATALOG_EDIT)) throw RuleException("No tienes permiso para cambiar productos (${Permission.CATALOG_EDIT.title})")
        if (costBack && !can(Permission.COST_EDIT)) throw RuleException("No tienes permiso para cambiar el costo (${Permission.COST_EDIT.title})")
        if (stock && !can(Permission.ADJUST_STOCK)) throw RuleException("No tienes permiso para ajustar existencias (${Permission.ADJUST_STOCK.title})")
        draft?.let { repo.saveProduct(it) }
        var stockBack = 0.0
        if (stock) {
            val here = withContext(repo.io) { repo.stockAt(p.id) }
            val target = (here - e.added).coerceAtLeast(0.0)
            if (kotlin.math.abs(target - here) > 1e-9) { repo.adjustStock(p.id, target, REMOVED, seen = here); stockBack = here - target }
        }
        val changed = draft != null || stockBack != 0.0
        return ScanRemoval(e, index, if (changed) ScanRemoval.Kind.REVERTED else ScanRemoval.Kind.LIST,
            if (changed) "Se quitó «$label» y quedó como estaba" else "Se quitó «$label»", stockBack)
    }

    /**
     * Deshacer "Quitar": vuelve a la lista donde estaba y se rehace lo que se deshizo (el producto borrado se crea otra vez;
     * al que ya tenías se le vuelven a poner los cambios y la existencia que se le quitó).
     */
    suspend fun undo(r: ScanRemoval): ScanEntry = lock.withLock {
        if (entry(r.entry.code) != null) throw RuleException("«${r.entry.name.ifBlank { r.entry.code }}» ya está en la lista")
        val e = r.entry
        val back = when (r.kind) {
            ScanRemoval.Kind.LIST, ScanRemoval.Kind.KEPT -> e
            ScanRemoval.Kind.DELETED -> createProduct(e.copy(productId = null))
            ScanRemoval.Kind.REVERTED -> {
                val p = e.productId?.let { repo.productById(it) }?.takeIf { it.active == 1L } ?: throw RuleException("Ese producto ya no existe")
                val here = if (p.trackStock == 1L) withContext(repo.io) { repo.stockAt(p.id) } else e.stock
                updateProduct(p, e.copy(stock = (here + r.stockBack).coerceAtLeast(0.0), added = e.added - r.stockBack))
            }
        }
        _entries.value = _entries.value.toMutableList().apply { add(r.index.coerceIn(0, size), back) }
        persist()
        back
    }

    /** Terminar: la sesión empieza de nuevo. */
    fun finish() { _entries.value = emptyList(); persist() }

    /** Nombres parecidos del catálogo Vitrina (para "Salami Indu…"). Sin internet, ninguno. */
    suspend fun suggestions(text: String): List<CatalogItem> {
        val t = text.trim()
        if (t.length < 3) return emptyList()
        val a = api() ?: return emptyList()
        return try { withTimeoutOrNull(1_500) { a.catalogSearch(t) }.orEmpty().filter { it.name.isNotBlank() }.take(4) } catch (e: IOException) { emptyList() }
    }

    /** Baja la foto del catálogo, la guarda como foto del producto y la pone en la sesión. */
    suspend fun fetchPhoto(code: String, photo: String): String? {
        if (photo.isBlank()) return null
        val a = api() ?: return null
        val bytes = try { withTimeoutOrNull(6_000) { a.catalogPhoto(photo) } } catch (e: IOException) { null } ?: return null
        val tmp = withContext(repo.io) { File.createTempFile("catalogo", ".jpg").apply { writeBytes(bytes) } }
        val name = try { repo.importImage(tmp) } finally { withContext(repo.io) { tmp.delete() } } ?: return null
        lock.withLock {
            val e = entry(code) ?: return@withLock
            if (e.photo == null) {
                val updated = e.copy(photo = name)
                // Ya es producto: la foto va también al producto.
                val p = e.productId?.let { repo.productById(it) }
                if (p != null && p.imagePath.isNullOrBlank()) repo.saveProduct(p.asDraft().copy(imagePath = name))
                put(updated, top = false)
            }
        }
        return name
    }

    // ---------- Lo que se ve ----------

    companion object {
        /** De dónde salió: ya lo tenías, del catálogo Vitrina, de Open Food Facts o escrito aquí. */
        const val MINE = "MINE"
        const val CATALOG = "CATALOG"
        const val OFF = "OFF"
        const val NEW = "NEW"
        const val NOTE = "Escanear y crear"
        /** La nota del ajuste al quitar un código de la lista (empieza con [NOTE]: no cuenta como uso del producto). */
        const val REMOVED = "$NOTE · se quitó de la lista"
        /** Cómo termina el motivo cuando la nube no deja borrar un producto que ya se usó (Repository.deleteUnusedLocal). */
        const val IN_USE = ": no se puede borrar"
        private const val KEY = "scan.session"

        fun status(e: ScanEntry): ScanStatus = when {
            e.productId != null -> if (e.origin == NEW) ScanStatus.NEW else ScanStatus.READY
            e.name.isBlank() -> ScanStatus.NO_NAME
            else -> ScanStatus.NO_PRICE
        }

        fun counts(list: List<ScanEntry>, startOfDay: Long = Time.startOfDay()): ScanCounts = ScanCounts(
            list.size, list.count { it.origin == CATALOG || it.origin == OFF }, list.count { it.origin == NEW },
            list.count { it.productId == null }, list.count { it.at >= startOfDay },
        )

        private val palette = listOf(0xFF2E7D32, 0xFF1565C0, 0xFFC2185B, 0xFFEF6C00, 0xFF6A1B9A, 0xFF00838F, 0xFF5D4037, 0xFF455A64)
    }

    // ---------- Por dentro ----------

    private fun put(e: ScanEntry, top: Boolean = true) {
        val rest = _entries.value.filterNot { it.code == e.code }
        val i = _entries.value.indexOfFirst { it.code == e.code }
        _entries.value = if (top || i < 0) listOf(e) + rest else rest.toMutableList().apply { add(i.coerceAtMost(size), e) }
        persist()
    }

    private fun load(): ScanSaved = repo.metaGet(KEY)?.takeIf { it.isNotBlank() }
        ?.let { runCatching { Op.json.decodeFromString(ScanSaved.serializer(), it) }.getOrNull() } ?: ScanSaved()

    private fun persist() = runCatching { repo.metaPut(KEY, Op.json.encodeToString(ScanSaved.serializer(), ScanSaved(_entries.value.take(2_000), _quick.value))) }

    private suspend fun findProduct(code: String): Product? = withContext(repo.io) {
        fun exact(c: String) = (repo.db.productQueries.selectByCode(c).executeAsList() + repo.db.productQueries.selectByAltCode(c).executeAsList()).firstOrNull { it.active == 1L }
        exact(code) ?: ScanCodes.layoutVariants(code).firstNotNullOfOrNull { exact(it) }
    }?.let { repo.productById(it.id) }

    private suspend fun categoryName(id: Long?): String = id?.let { c -> withContext(repo.io) { repo.db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == c }?.name } }.orEmpty()

    private suspend fun categoryFor(name: String): Long? {
        val n = name.trim().ifBlank { return null }
        withContext(repo.io) { repo.db.categoryQueries.selectAll().executeAsList() }.firstOrNull { it.name.trim().equals(n, true) }?.let { return it.id }
        return repo.saveCategory(null, n, palette[(n.lowercase().hashCode() and 0x7fffffff) % palette.size])
    }
}

/** El producto como borrador, sin tocar lo que no se cambia (presentaciones, báscula, farmacia y área quedan igual). */
fun Product.asDraft(): ProductDraft = ProductDraft(
    id, name, code, categoryId, supplierId, cost, price, 0.0, minStock, unit, taxable == 1L, trackStock == 1L, imagePath, description,
    isService = isService == 1L, serialized = serialized == 1L, variantGroup = variantGroup, variantName = variantName,
    sessions = sessions.toInt(), sessionDays = sessionDays.toInt(), membership = membership == 1L, rollover = rollover == 1L,
)
