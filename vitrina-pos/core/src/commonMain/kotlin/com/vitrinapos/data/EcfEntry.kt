package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.fiscal.Receptor
import kotlinx.serialization.Serializable
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Un producto que se crea al entrar la mercancía (con lo que dice la factura y lo que el dueño cambió). */
@Serializable
data class EcfNewProduct(
    val name: String, val code: String = "", val categoryId: Long? = null, val unit: String = "und",
    val taxable: Boolean = true, val rate: Double? = null, val price: Long,
)

/**
 * Una línea de la factura al entrar la mercancía (61). Entra [productId] (o [newProduct], que se crea aquí): [units]
 * unidades (la cantidad de la factura por lo que trae cada empaque, [packQty]) a [unitCost] cada una, sin ITBIS.
 * [price]: el precio de venta nuevo (null = se queda como está). [remember]: Vitrina recuerda que el artículo [itemKey]
 * de este suplidor es este producto y cuántas unidades trae. [skip]: no entra al inventario (un flete, algo de uso del negocio).
 */
@Serializable
data class EcfGoodsLine(
    val line: Int,
    val productId: Long? = null,
    val newProduct: EcfNewProduct? = null,
    val packQty: Double = 1.0,
    val packName: String = "",
    val units: Double = 0.0,
    val unitCost: Long = 0,
    val price: Long? = null,
    val remember: Boolean = false,
    val itemKey: String = "",
    val label: String = "",
    val skip: Boolean = false,
)

/**
 * Entrar mercancía desde la factura del suplidor (61): leer las líneas de la e-CF recibida, reconocer cada artículo en el
 * catálogo (mismo código, lo que se recordó la otra vez o un nombre parecido que el dueño confirma), cuántas unidades trae
 * cada empaque, el costo por unidad y el precio que se sugiere. Lo que se aplica está en el Repository (applyEcfGoods…).
 */
object EcfEntry {
    const val PURCHASE = "PURCHASE"
    const val EXPENSE = "EXPENSE"

    /** Tipos de e-CF que pueden traer mercancía (las notas de crédito y débito no). */
    val GOODS_TYPES = setOf(31L, 32L, 44L, 45L)

    /** Cómo se reconoció el artículo. */
    enum class Kind { SAME, REMEMBERED, SIMILAR, NEW, SKIP }

    // ================= Normalizar y comparar nombres =================

    private val STOP = setOf("de", "del", "la", "el", "los", "las", "con", "y", "en", "para", "a", "al", "por", "sin")
    private val SAME_WORD = mapOf(
        "lbs" to "lb", "libra" to "lb", "libras" to "lb", "lib" to "lb",
        "onz" to "oz", "onza" to "oz", "onzas" to "oz",
        "gr" to "g", "grs" to "g", "gramo" to "g", "gramos" to "g", "grm" to "g",
        "kilo" to "kg", "kilos" to "kg", "kgs" to "kg",
        "lt" to "l", "lts" to "l", "litro" to "l", "litros" to "l", "ltr" to "l",
        "mililitros" to "ml", "cc" to "ml",
        "und" to "u", "un" to "u", "unid" to "u", "unidad" to "u", "unidades" to "u", "uds" to "u", "unds" to "u",
        "paq" to "paquete", "pqt" to "paquete", "pq" to "paquete", "paquetes" to "paquete",
        "cj" to "caja", "cja" to "caja", "cajas" to "caja",
        "gl" to "gal", "galon" to "gal", "galones" to "gal",
        "spaghetti" to "espagueti", "espaguetis" to "espagueti", "spagueti" to "espagueti", "espaguettis" to "espagueti",
        "refresco" to "refresco", "rfsco" to "refresco",
    )

    private fun stripAccents(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Palabras de un nombre, sin acentos ni mayúsculas, con "5LB" separado en "5 lb" y las abreviaturas comunes iguales. */
    fun tokens(text: String): List<String> {
        val t = stripAccents(text.lowercase())
            .replace(Regex("(\\d)([a-z])"), "$1 $2").replace(Regex("([a-z])(\\d)"), "$1 $2")
            .replace(Regex("(\\d),(\\d)"), "$1.$2")
            .replace(Regex("[^a-z0-9.]+"), " ")
        return t.split(' ').map { it.trim('.') }.filter { it.isNotEmpty() && it !in STOP }.map { w ->
            SAME_WORD[w] ?: if (w.length > 4 && w.endsWith("s") && !w.endsWith("ss") && w.none(Char::isDigit)) w.dropLast(1) else w
        }
    }

    /** Descripción normalizada (para recordar un artículo sin código). */
    fun normalized(text: String): String = tokens(text).joinToString(" ")

    private fun isNum(w: String) = w.first().isDigit()

    private val UNIT_WORDS = setOf("lb", "oz", "g", "kg", "l", "ml", "u", "gal", "paquete", "caja")

    /** Los números y las unidades pesan menos: "8 oz" solo no hace parecidos dos productos. */
    private fun weight(w: String) = if (isNum(w) || w in UNIT_WORDS) 0.4 else 1.0

    /**
     * Qué tanto se parece lo que dice la factura a un producto: de 0 a 1. Las abreviaturas cuentan ("tom" = "tomate",
     * "vict" = "victorina") y los números tienen que ser los mismos (8 oz no es 16 oz). Sin ninguna palabra en común, 0.
     */
    fun similarity(invoice: String, product: String): Double {
        val a = tokens(invoice); val b = tokens(product)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var hit = 0.0
        var words = 0
        val used = BooleanArray(b.size)
        for (w in a) {
            var best = 0.0; var bi = -1
            b.forEachIndexed { i, c ->
                if (used[i]) return@forEachIndexed
                val s = when {
                    w == c -> 1.0
                    isNum(w) || isNum(c) -> 0.0
                    w.length >= 3 && c.startsWith(w) -> 0.85
                    c.length >= 3 && w.startsWith(c) -> 0.85
                    w.length >= 5 && c.length >= 5 && w.take(5) == c.take(5) -> 0.7
                    else -> 0.0
                }
                if (s > best) { best = s; bi = i }
            }
            if (bi >= 0) { used[bi] = true; hit += best * weight(w); if (weight(w) == 1.0) words++ }
        }
        if (words == 0) return 0.0
        var score = 2 * hit / (a.sumOf { weight(it) } + b.sumOf { weight(it) })
        val na = a.filter(::isNum).toSet(); val nb = b.filter(::isNum).toSet()
        if (na.isNotEmpty() && nb.isNotEmpty() && na != nb) score *= 0.55
        return score
    }

    const val SIMILAR_MIN = 0.55

    // ================= Códigos y lo que se recuerda =================

    /** Un código de barras (EAN/UPC): 8, 12, 13 o 14 números. */
    fun looksLikeBarcode(code: String) = code.length in setOf(8, 12, 13, 14) && code.all(Char::isDigit)

    /** Los códigos del artículo que pueden ser de barras (los "internos" del suplidor solo si parecen un código de barras). */
    fun barcodes(item: Receptor.Item): List<String> =
        item.codes.filter { (type, code) -> !type.equals("Interna", true) || looksLikeBarcode(code) }.map { it.second.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Cómo se recuerda el artículo: por su código del suplidor ("c:…") o, si no trae, por la descripción normalizada ("d:…"). */
    fun itemKey(item: Receptor.Item): String =
        item.codes.firstOrNull { it.second.isNotBlank() }?.let { "c:" + it.second.trim().uppercase() } ?: ("d:" + normalized(item.name)).take(160)

    fun mapKey(rnc: String, itemKey: String) = "${com.vitrinapos.fiscal.TaxId.digits(rnc)}|$itemKey"

    // ================= Cuántas unidades trae =================

    private val PACK_UNITS = setOf(1, 2, 3, 4, 6, 7, 10, 11, 13, 14, 20, 25, 31, 32, 36, 45, 46, 48)

    /** El empaque según la unidad de medida de la factura: "Caja", "Fardo"… (null = se vende como viene: unidad, libra…). */
    fun packOf(unitCode: Int?): String? = if (unitCode in PACK_UNITS) Receptor.unitName(unitCode) else null

    /** Unidades que dice la descripción: "C/12", "X24", "24X", "12/1", "DOC". Null si no dice. */
    fun packFromName(name: String): Double? {
        val t = stripAccents(name.uppercase())
        Regex("\\bC\\s*/\\s*(\\d{1,4})\\b").find(t)?.let { return it.groupValues[1].toDouble() }
        Regex("\\b(\\d{1,4})\\s*/\\s*1\\b").find(t)?.let { return it.groupValues[1].toDouble() }
        Regex("(?:^|\\s)X\\s*(\\d{1,4})\\b").find(t)?.let { return it.groupValues[1].toDouble() }
        Regex("\\b(\\d{1,4})\\s*X(?:\\s|$)").find(t)?.let { return it.groupValues[1].toDouble() }
        if (Regex("\\bDOC(ENA)?\\b").containsMatchIn(t)) return 12.0
        return null
    }

    // ================= Precios =================

    /** Precio sin el ITBIS (si los precios del negocio lo incluyen). */
    fun net(price: Long, rate: Double, included: Boolean): Double = if (included && rate > 0) price / (1 + rate / 100.0) else price.toDouble()

    /** Precio con el ITBIS (si los precios del negocio lo incluyen). */
    fun gross(net: Double, rate: Double, included: Boolean): Double = if (included && rate > 0) net * (1 + rate / 100.0) else net

    /** Cuánto se gana (en % sobre el costo) con ese precio. Null si no hay costo. */
    fun gainPct(price: Long, cost: Long, rate: Double, included: Boolean): Double? =
        if (cost <= 0 || price <= 0) null else (net(price, rate, included) - cost) * 100.0 / cost

    /** Redondea hacia arriba a pesos enteros (de 5 en 5 desde RD$100): 284.10 → 285; 41.20 → 42. */
    fun roundPrice(cents: Double): Long {
        if (cents <= 0) return 0
        val pesos = ceil(cents / 100.0 - 1e-6)
        val r = if (pesos >= 100) ceil(pesos / 5.0 - 1e-9) * 5 else pesos
        return (r * 100).roundToLong()
    }

    /** Precio para ganar [marginPct] % sobre el costo [cost]. */
    fun priceForMargin(cost: Long, marginPct: Double, rate: Double, included: Boolean): Long =
        roundPrice(gross(cost * (1 + marginPct / 100.0), rate, included))

    /**
     * Precio que gana lo mismo que antes con el costo nuevo: si el costo subió de [oldCost] a [newCost], el precio sube en la
     * misma proporción (nunca baja). Si no subió (o no se sabe lo que ganaba), se queda [oldPrice].
     */
    fun keepMargin(oldPrice: Long, oldCost: Long, newCost: Long, rate: Double, included: Boolean): Long {
        if (oldPrice <= 0 || oldCost <= 0 || newCost <= oldCost) return oldPrice
        val wanted = roundPrice(gross(net(oldPrice, rate, included) * newCost / oldCost, rate, included))
        return maxOf(wanted, oldPrice)
    }

    /** -1 bajó, 0 igual (o no se sabe), 1 subió: el costo de la factura contra el costo que tenía el producto. */
    fun costTrend(newCost: Long, oldCost: Long): Int = when {
        oldCost <= 0 || abs(newCost - oldCost) < 1 -> 0
        newCost > oldCost -> 1
        else -> -1
    }

    // ================= El plan de cada línea =================

    /** Lo que se recuerda de un suplidor: clave del artículo a (producto, unidades por empaque, nombre del empaque). */
    data class Memory(val productId: Long, val packQty: Double, val packName: String)

    /**
     * Una línea como se ve en pantalla. [baseCost]: lo que vale la línea sin ITBIS (con su parte de los descuentos o
     * recargos de toda la factura). [packQty] null = no se sabe cuántas trae (hay que escribirlo). [confirmed]: un parecido
     * que el dueño ya confirmó (sin eso no se entra). [newProduct]: lo que se crea si es nuevo.
     */
    data class Line(
        val item: Receptor.Item,
        val kind: Kind,
        val product: Product?,
        val candidates: List<Product>,
        val confirmed: Boolean,
        val packQty: Double?,
        val packName: String,
        val baseCost: Long,
        val rate: Double,
        val newProduct: EcfNewProduct?,
        val price: Long?,
        val priceTouched: Boolean,
        val remember: Boolean,
        val key: String,
        val via: String,
    ) {
        val units: Double get() = item.qty * (packQty ?: 0.0)
        val unitCost: Long get() = if (units > 0) Math.round(baseCost / units) else 0L
        /** Le falta algo para poder entrar: confirmar el parecido o decir cuántas trae. */
        val pending: Boolean get() = kind != Kind.SKIP && ((kind == Kind.SIMILAR && !confirmed) || packQty == null || packQty <= 0)
        val ready: Boolean get() = !pending && (kind == Kind.SKIP || product != null || newProduct != null)
        /** El costo que tenía el producto (para ▲/▼). */
        val oldCost: Long get() = product?.cost ?: 0L
        val trend: Int get() = if (kind == Kind.SIMILAR && !confirmed) 0 else costTrend(unitCost, oldCost)
    }

    /** Las líneas sin ITBIS, con los descuentos o recargos de toda la factura repartidos en proporción. */
    fun bases(detail: Receptor.Detail, docBase: Long): List<Long> {
        val raw = detail.items.map { detail.baseOf(it) }
        val sum = raw.sum()
        if (sum <= 0 || docBase <= 0 || abs(docBase - sum) <= raw.size) return raw
        val out = raw.map { Math.round(it.toDouble() * docBase / sum) }.toMutableList()
        // Lo que sobra de redondear va a la línea más grande: así suman exacto.
        val diff = docBase - out.sum()
        if (diff != 0L && out.isNotEmpty()) { val i = out.indices.maxBy { out[it] }; out[i] += diff }
        return out
    }

    /** Lo que se sabe del producto por la factura: el nombre bonito, el ITBIS y la unidad. */
    fun newProductFor(item: Receptor.Item, detail: Receptor.Detail, settings: AppSettings, categoryId: Long?, price: Long): EcfNewProduct {
        val rate = detail.rateOf(item)
        val name = prettyName(item.name)
        val code = barcodes(item).firstOrNull { looksLikeBarcode(it) }.orEmpty()
        val unit = when (item.unitCode) { 23 -> "lb"; 21 -> "kg"; 24 -> "lt"; 15 -> "gal"; 26 -> "m"; else -> "und" }
        val taxable = !item.exempt && rate > 0
        return EcfNewProduct(name, code, categoryId, unit, taxable, Itbis.stored(rate.takeIf { taxable }, settings.taxRate), price)
    }

    /** "ARROZ SELECTO 5LB" → "Arroz Selecto 5 lb" (para un producto nuevo; el dueño lo puede cambiar). */
    fun prettyName(text: String): String {
        val units = setOf("lb", "oz", "kg", "g", "gr", "ml", "l", "lt", "u", "und", "gal")
        val clean = text.trim().replace(Regex("(?i)\\bC\\s*/\\s*\\d{1,4}\\b|(?i)(?:^|\\s)X\\s*\\d{1,4}\\b|(?i)\\b\\d{1,4}\\s*X(?=\\s|$)"), " ")
        return clean.trim().replace(Regex("\\s+"), " ").replace(Regex("(\\d)([A-Za-z])"), "$1 $2").split(' ').filter { it.isNotBlank() }.joinToString(" ") { w ->
            val low = w.lowercase()
            when {
                low == "u" || low == "und" -> "und"
                low in units -> low
                w.any(Char::isDigit) -> w
                low in STOP -> low
                w.length <= 2 && w.uppercase() == w -> w
                else -> low.replaceFirstChar { it.titlecase() }
            }
        }.take(80)
    }

    /**
     * Arma el plan de cada línea. Primero el mismo código (del producto o de una de sus presentaciones), después lo que se
     * recordó de este suplidor, después un nombre parecido (que el dueño tiene que confirmar: nunca se asigna solo). Lo
     * demás es nuevo. Los precios: si el costo subió y [keepMargin], el que gana lo mismo; los nuevos, con [marginPct].
     */
    fun plan(
        detail: Receptor.Detail, docBase: Long, supplierRnc: String, products: List<Product>, memory: Map<String, Memory>,
        settings: AppSettings, keepMargin: Boolean, marginPct: Int, categoryFor: (Receptor.Item) -> Long? = { null },
    ): List<Line> {
        val active = products.filter { it.active == 1L && it.isService == 0L && it.serialized == 0L }
        val byId = active.associateBy { it.id }
        val bases = bases(detail, docBase)
        val included = settings.pricesIncludeTax
        return detail.items.mapIndexed { i, item ->
            val base = bases[i]
            val rate = detail.rateOf(item)
            val key = itemKey(item)
            val unitPack = packOf(item.unitCode)
            fun suggestedPrice(p: Product?, pack: Double?, n: EcfNewProduct?): Long? {
                val units = item.qty * (pack ?: 0.0)
                if (units <= 0) return p?.price
                val cost = Math.round(base / units)
                return if (p != null) {
                    val r = Itbis.lineRate(p.taxable == 1L, p.taxRate, settings.taxRate)
                    if (keepMargin) keepMargin(p.price, p.cost, cost, r, included) else p.price
                } else if (n != null) priceForMargin(cost, marginPct.toDouble(), Itbis.lineRate(n.taxable, n.rate, settings.taxRate), included) else null
            }
            if (item.service) {
                return@mapIndexed Line(item, Kind.SKIP, null, emptyList(), false, 1.0, "", base, rate, null, null, false, false, key, "es un servicio: no entra al inventario")
            }
            // 1) El mismo código: del producto, uno de sus otros códigos o una de sus presentaciones (la caja con su código).
            for (code in barcodes(item)) {
                active.firstOrNull { it.code.equals(code, true) || it.altCodes.split(',').any { a -> a.trim().equals(code, true) } }?.let { p ->
                    val pack = unitPack?.let { u -> Packs.presentations(p).firstOrNull { it.name.equals(u, true) } }
                    val q = pack?.qty ?: if (unitPack == null) 1.0 else memory[key]?.packQty ?: packFromName(item.name)
                    return@mapIndexed Line(item, Kind.SAME, p, emptyList(), true, q, pack?.name ?: unitPack ?: "Unidad", base, rate, null,
                        suggestedPrice(p, q, null), false, false, key, "mismo código")
                }
                for (p in active) Packs.presentations(p).firstOrNull { it.code.equals(code, true) }?.let { pk ->
                    return@mapIndexed Line(item, Kind.SAME, p, emptyList(), true, pk.qty, pk.name, base, rate, null,
                        suggestedPrice(p, pk.qty, null), false, false, key, "mismo código")
                }
            }
            // 2) Lo que se recordó la otra vez (por el código del suplidor o la descripción).
            val mem = memory[key] ?: memory["d:" + normalized(item.name)]
            mem?.let { m -> byId[m.productId] }?.let { p ->
                val q = mem.packQty.takeIf { it > 0 }
                return@mapIndexed Line(item, Kind.REMEMBERED, p, emptyList(), true, q, mem.packName.ifBlank { unitPack ?: "Unidad" }, base, rate, null,
                    suggestedPrice(p, q, null), false, true, key, "lo usaste la otra vez")
            }
            // 3) Un nombre parecido: se muestra, el dueño confirma.
            val text = item.name + if (item.description.isNotBlank()) " " + item.description else ""
            val similar = active.map { it to similarity(text, it.fullName) }.filter { it.second >= SIMILAR_MIN }.sortedByDescending { it.second }.take(5).map { it.first }
            val guessPack = if (unitPack == null) 1.0 else packFromName(item.name)
            if (similar.isNotEmpty()) {
                val p = similar.first()
                val q = unitPack?.let { u -> Packs.presentations(p).firstOrNull { it.name.equals(u, true) }?.qty } ?: guessPack
                return@mapIndexed Line(item, Kind.SIMILAR, p, similar, false, q, unitPack ?: "Unidad", base, rate, null,
                    suggestedPrice(p, q, null), false, true, key, "parecido")
            }
            // 4) Nuevo: se crea con lo que dice la factura.
            val draft = newProductFor(item, detail, settings, categoryFor(item), 0)
            val price = suggestedPrice(null, guessPack, draft) ?: 0
            Line(item, Kind.NEW, null, emptyList(), true, guessPack, unitPack ?: "Unidad", base, rate, draft.copy(price = price), price, false, true, key, "nuevo")
        }
    }

    /** Vuelve a calcular el precio sugerido de las líneas que el dueño no tocó (cambió el interruptor o el margen). */
    fun reprice(lines: List<Line>, settings: AppSettings, keepMargin: Boolean, marginPct: Int): List<Line> = lines.map { l -> repriceLine(l, settings, keepMargin, marginPct) }

    fun repriceLine(l: Line, settings: AppSettings, keepMargin: Boolean, marginPct: Int, force: Boolean = false): Line {
        if ((l.priceTouched && !force) || l.kind == Kind.SKIP) return l
        val included = settings.pricesIncludeTax
        val cost = l.unitCost
        val p = l.product
        val n = l.newProduct
        val price = when {
            n != null && p == null -> if (cost > 0) priceForMargin(cost, marginPct.toDouble(), Itbis.lineRate(n.taxable, n.rate, settings.taxRate), included) else n.price
            p != null -> if (keepMargin && cost > 0) keepMargin(p.price, p.cost, cost, Itbis.lineRate(p.taxable == 1L, p.taxRate, settings.taxRate), included) else p.price
            else -> l.price
        }
        return l.copy(price = price, newProduct = n?.copy(price = price ?: n.price))
    }

    /** Lo que se manda a guardar. Null si falta algo (un parecido sin confirmar o un empaque sin unidades). */
    fun toLines(lines: List<Line>): List<EcfGoodsLine>? {
        if (lines.any { it.pending }) return null
        return lines.map { l ->
            if (l.kind == Kind.SKIP) EcfGoodsLine(l.item.line, label = l.item.name, skip = true)
            else EcfGoodsLine(
                line = l.item.line, productId = l.product?.id, newProduct = if (l.product == null) l.newProduct else null,
                packQty = l.packQty ?: 1.0, packName = l.packName, units = l.units, unitCost = l.unitCost,
                price = l.price?.takeIf { l.product != null && it != l.product.price && it > 0 },
                remember = l.remember && l.kind != Kind.SAME, itemKey = l.key, label = l.item.name,
            )
        }
    }

    /** ¿Crea productos o cambia precios? (pide además el permiso de editar productos). */
    fun touchesCatalog(op: Op.EnterEcfGoods) = op.lines.any { !it.skip && (it.newProduct != null || it.price != null) }

    /** La fecha de la factura ("dd-MM-yyyy") al mediodía; null si no se entiende. */
    fun issuedAt(issuedOn: String): Long? = Payables.parseEcfDate(issuedOn)?.let { it - 86_399_000L + 12 * 3_600_000L }

    /** Red del local: un principal de una versión anterior no entiende estas operaciones. */
    fun needsNewPrincipal(op: Op) = op is Op.EnterEcfGoods || op is Op.UndoEcfGoods || op is Op.MarkEcfExpense

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para entrar mercancía desde la factura"

    /** El texto del empaque: "Caja de 12", "Fardo de 5", "Unidad". */
    fun packText(name: String, qty: Double?): String = when {
        qty == null || qty <= 0 -> "${name.ifBlank { "Empaque" }} de ?"
        qty == 1.0 && (name.isBlank() || name.equals("Unidad", true)) -> "Unidad"
        qty == 1.0 -> name
        else -> "${name.ifBlank { "Empaque" }} de ${qty.fmtQty()}"
    }
}
