package com.vitrinapos.data

import com.vitrinapos.db.Product

/**
 * Importar productos, paso 3 "Revisar y corregir": lo que viene en el archivo se ve como una lista y se corrige ahí mismo
 * (nombre, categoría, costo, precio y "Tengo"), se quitan filas y se cambian varias a la vez. Nada se guarda hasta
 * "Terminar": entonces lo que quedó se importa con la misma operación de siempre (se puede deshacer por 24 horas).
 *
 * Lo corregido queda como texto en un mapa ([Cell] → texto), igual que en Editar en hoja. Aquí está todo lo que no es
 * pantalla: qué pasa con cada fila, qué se puede cambiar, "Cambiar varios" y lo que se manda a importar.
 */
object ImportReview {
    /** Lo que se corrige en la revisión. */
    enum class Field(val title: String) {
        NAME("Producto"), CATEGORY("Categoría"), COST("Costo"), PRICE("Precio"), STOCK("Tengo"),
        /** No son celdas: "Marcarlos por peso" pone la unidad y "Darles un código nuevo de Vitrina" el código. */
        UNIT("Unidad"), CODE("Código");

        companion object {
            /** Las que se ven y se escriben en la lista (en este orden). */
            val cells = listOf(NAME, CATEGORY, COST, PRICE, STOCK)
        }
    }

    /** Una celda: la fila del archivo y el campo. */
    data class Cell(val row: Int, val field: Field)

    /** Qué pasa con la fila al terminar. */
    enum class Kind { NEW, UPDATE, SAME, NO_PRICE, ERROR }

    /**
     * Una fila del archivo tal como se leyó. [error]: el problema que no se corrige aquí (número mal escrito, código
     * repetido…: se corrige en el archivo). Falta el precio y falta el nombre sí se corrigen aquí.
     */
    class Line(val row: Int, val cells: List<String>, val item: ImportItem?, val error: String?)

    /** Las filas de la revisión a partir de [ProductImport.preview]. */
    fun lines(view: List<ImportRowView>): List<Line> = view.map { v ->
        val fixable = v.item != null && (v.note == ProductImport.NO_PRICE || v.note == ProductImport.NO_NAME)
        Line(v.row, v.cells, v.item, if (v.status == ImportStatus.ERROR && !fixable) v.note else null)
    }

    /**
     * Lo que hace falta para saber qué pasa con cada fila: los productos que hay, qué hacer si ya existe ([policy]), las
     * categorías (para "nueva" y "cambia categoría") y lo que puede quien importa: [seeCost] ve el costo de lo que ya
     * existe y [costEdit] cambia el costo aquí.
     */
    class Ctx(
        val products: List<Product>, val policy: String, val business: Double = Itbis.NORMAL,
        val categoryNames: Map<Long, String> = emptyMap(), val areaOf: (Product) -> String = { "" },
        val seeCost: Boolean = true, val costEdit: Boolean = true, val sym: String = "",
    ) {
        private val idx = ProductImport.indexes(products)
        val byCode = idx.first
        val byName = idx.second
        private val catKeys = categoryNames.values.map(::norm).toSet()

        /** ¿La categoría no existe todavía? (se crea al terminar). */
        fun newCategory(name: String) = name.isNotBlank() && norm(name) !in catKeys
        fun categoryOf(p: Product): String = p.categoryId?.let { categoryNames[it] }.orEmpty()
    }

    /** Cómo queda cada fila después de corregir: qué pasa, el producto que ya existe y si el precio queda por debajo del costo. */
    class Eval(val line: Line, val kind: Kind, val note: String, val item: ImportItem?, val existing: Product?, val belowCost: Boolean) {
        /** Su número de báscula no se puede usar: "El número 4 ya es de Queso de freír · entra sin número" (no frena la fila). */
        var scaleNote: String? = null
    }

    private fun norm(s: String) = SheetEdit.norm(s)

    // ---------- Leer lo escrito ----------

    /** El problema de lo escrito en la celda (null = se entiende). Vacío es válido: el dinero y "Tengo" quedan sin valor. */
    fun check(field: Field, raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        return when (field) {
            Field.NAME, Field.CATEGORY, Field.UNIT, Field.CODE -> null
            Field.COST, Field.PRICE, Field.STOCK -> {
                val n = SheetEdit.number(t.removePrefix("+")) ?: return "No es un número"
                if (n < 0) "No puede ser negativo" else null
            }
        }
    }

    private fun money(raw: String): Long? = raw.trim().takeIf { it.isNotEmpty() }?.let { SheetEdit.number(it) }?.let { Math.round(it * 100) }
    private fun qty(raw: String): Double? = raw.trim().removePrefix("+").takeIf { it.isNotEmpty() }?.let { SheetEdit.number(it) }?.let { Scale.round3(it) }

    /** La fila con lo corregido puesto (null si no se pudo leer). */
    fun item(line: Line, edits: Map<Cell, String>): ImportItem? {
        var it = line.item ?: return null
        if (edits.isEmpty()) return it
        edits[Cell(line.row, Field.NAME)]?.let { v -> it = it.copy(name = v.trim().take(120)) }
        edits[Cell(line.row, Field.CATEGORY)]?.let { v -> it = it.copy(category = v.trim().take(60)) }
        edits[Cell(line.row, Field.COST)]?.let { v -> if (check(Field.COST, v) == null) it = it.copy(cost = money(v)) }
        edits[Cell(line.row, Field.PRICE)]?.let { v -> if (check(Field.PRICE, v) == null) it = it.copy(price = money(v)) }
        edits[Cell(line.row, Field.STOCK)]?.let { v -> if (check(Field.STOCK, v) == null) it = it.copy(stock = qty(v)) }
        edits[Cell(line.row, Field.UNIT)]?.let { v -> it = it.copy(unit = v.trim().take(12)) }
        edits[Cell(line.row, Field.CODE)]?.let { v -> it = it.copy(code = v.trim()) }
        return it
    }

    /** Pone lo escrito: si queda igual que en el archivo, se quita la corrección (deja de estar amarilla). Lo que no se entiende no entra. */
    fun put(edits: Map<Cell, String>, line: Line, field: Field, raw: String): Map<Cell, String> {
        val base = line.item ?: return edits
        val k = Cell(line.row, field)
        val t = raw.trim()
        if (check(field, t) != null) return edits
        val same = when (field) {
            Field.NAME -> t == base.name.trim()
            Field.CATEGORY -> t == base.category.trim()
            Field.COST -> money(t) == base.cost
            Field.PRICE -> money(t) == base.price
            Field.STOCK -> qty(t) == base.stock
            Field.UNIT -> t == base.unit.trim()
            Field.CODE -> t == base.code.trim()
        }
        return if (same) edits - k else edits + (k to t)
    }

    // ---------- Qué pasa con cada fila ----------

    /** Qué pasa con cada fila (null = se quitó de esta importación). En el mismo orden que [lines]. */
    fun evaluate(lines: List<Line>, edits: Map<Cell, String>, removed: Set<Int>, ctx: Ctx): List<Eval?> =
        scaleNotes(evaluateRows(lines, edits, removed, ctx), ctx)

    private fun evaluateRows(lines: List<Line>, edits: Map<Cell, String>, removed: Set<Int>, ctx: Ctx): List<Eval?> {
        val seen = HashMap<String, Int>()
        return lines.map { line ->
            if (line.row in removed) return@map null
            val it = item(line, edits)
            if (line.error != null || it == null) return@map Eval(line, Kind.ERROR, line.error ?: "No se pudo leer", it, null, false)
            fun bad(msg: String, p: Product? = null) = Eval(line, Kind.ERROR, msg, it, p, false)
            // Un nombre corregido puede repetir otro de la lista (sin código, el nombre es lo que lo reconoce).
            if (it.code.isNotBlank() || it.name.isNotBlank()) {
                val key = it.code.ifBlank { "#" + norm(it.name) }.lowercase()
                seen[key]?.let { first -> return@map bad(if (it.code.isNotBlank()) "Código repetido (fila $first)" else "Nombre repetido (fila $first)") }
                seen[key] = line.row
            }
            val p = ProductImport.match(it, ctx.products, ctx.byCode, ctx.byName)
            if (p == null) {
                if (it.name.isBlank()) return@map bad(ProductImport.NO_NAME)
                val price = it.price ?: 0
                if (price <= 0 && ctx.policy != ImportPolicy.TEMPLATE) return@map Eval(line, Kind.NO_PRICE, "Falta precio", it, null, false)
                val cost = it.cost ?: 0
                return@map Eval(line, Kind.NEW, "Nuevo", it, null, cost > 0 && price in 1 until cost)
            }
            if (ImportPolicy.keepsExisting(ctx.policy)) return@map Eval(line, Kind.SAME, "Ya existe: no se toca", it, p, false)
            if (p.serialized == 1L && it.stock != null && ctx.policy != ImportPolicy.PRICES) return@map bad("${p.fullName} se controla por IMEI: su existencia no se importa", p)
            val what = whatChanges(p, it, ctx)
            val price = it.price?.takeIf { v -> v > 0 } ?: p.price
            val cost = it.cost ?: (if (ctx.seeCost) p.cost else 0)
            Eval(line, if (what.isEmpty()) Kind.SAME else Kind.UPDATE, if (what.isEmpty()) "Ya existe · sin cambios" else "Ya existe · " + what.joinToString(", "),
                it, p, cost > 0 && price < cost)
        }
    }

    /**
     * Los números de báscula que no se pueden usar: el de otro producto ("El número 4 ya es de Queso de freír") o uno que
     * se repite en el archivo. La fila entra igual, sin número (después se le pone uno libre).
     */
    private fun scaleNotes(evals: List<Eval?>, ctx: Ctx): List<Eval?> {
        val byNumber = HashMap<Int, Product>()
        for (p in ctx.products) if (p.active == 1L) p.scaleCode.trim().toIntOrNull()?.takeIf { it > 0 }?.let { byNumber.putIfAbsent(it, p) }
        val inFile = HashMap<Int, Int>()
        for (e in evals) {
            if (e == null || e.kind == Kind.ERROR || !weighed(e)) continue
            if (e.existing != null && ImportPolicy.keepsExisting(ctx.policy)) continue
            val n = e.item?.scaleCode?.toIntOrNull() ?: continue
            val owner = byNumber[n]?.takeIf { it.id != e.existing?.id }
            e.scaleNote = when {
                owner != null -> "El número $n ya es de ${owner.name} · entra sin número"
                inFile[n] != null -> "El número $n se repite (fila ${inFile[n]}) · entra sin número"
                else -> null
            }
            if (owner == null) inFile.putIfAbsent(n, e.line.row)
        }
        return evals
    }

    // ---------- Por peso ----------

    /** La unidad con la que queda: la de la fila o, si no trae, la del producto que ya existe. */
    fun unitOf(e: Eval): String = e.item?.unit?.trim()?.ifEmpty { null } ?: e.existing?.unit.orEmpty()

    /** ¿Queda vendiéndose por peso (libra, kilo u onza)? */
    fun weighed(e: Eval): Boolean = e.item?.service != true && e.existing?.isService != 1L && Scale.isWeight(unitOf(e))

    /** ¿Entra con esta importación? (lo nuevo, lo que falta precio y lo que ya existe si se actualiza). */
    private fun goesIn(e: Eval, ctx: Ctx) = e.kind != Kind.ERROR && !(e.existing != null && ImportPolicy.keepsExisting(ctx.policy))

    /** "¿Por peso?": no se vende por peso, pero su nombre lo dice ("Jamón picado x lb", "Arroz granel"). */
    fun hinted(e: Eval, ctx: Ctx): Boolean = goesIn(e, ctx) && !weighed(e) && e.item?.service != true && ImportWeighed.nameHint(e.item?.name.orEmpty())

    /** El número de báscula que se ve en la columna "Báscula": el del archivo o el que ya tiene ("" = no tiene). */
    fun scaleNumberOf(e: Eval): String {
        val it = e.item ?: return ""
        val own = it.scaleCode.takeIf { e.scaleNote == null }.orEmpty()
        return own.ifBlank { e.existing?.scaleCode?.trim()?.trimStart('0').orEmpty() }
    }

    /** "Marcarlos por peso": la unidad ([unit], lb o kg) en esas filas (queda corregido, en amarillo). */
    fun markWeighed(edits: Map<Cell, String>, lines: Map<Int, Line>, rows: List<Eval>, unit: String): Map<Cell, String> {
        var out = edits
        val u = Scale.norm(unit).takeIf { Scale.isWeight(it) } ?: "lb"
        for (e in rows) { val l = lines[e.line.row] ?: continue; out = put(out, l, Field.UNIT, u) }
        return out
    }

    /**
     * Los productos nuevos (no por peso) con un código que se confunde con una etiqueta de la báscula: 13 números que
     * empiezan con uno de los prefijos configurados ([prefixes], 20 a 29).
     */
    fun scaleLikeCodes(evals: List<Eval?>, prefixes: List<String>): List<Eval> =
        evals.filterNotNull().filter { e -> e.kind == Kind.NEW && !weighed(e) && ImportWeighed.scaleLike(e.item?.code.orEmpty(), prefixes) }

    /** "Darles un código nuevo de Vitrina": un código interno nuevo para cada fila, que no tenga ningún producto ni otra fila. */
    fun newCodes(edits: Map<Cell, String>, lines: Map<Int, Line>, rows: List<Eval>, ctx: Ctx): Map<Cell, String> {
        val taken = HashSet<String>(ctx.byCode.keys)
        lines.values.forEach { l -> l.item?.code?.takeIf { it.isNotBlank() }?.let { taken += it.lowercase() } }
        var out = edits
        for (e in rows) {
            val l = lines[e.line.row] ?: continue
            val code = com.vitrinapos.labels.Codes.newInternalEan { it.lowercase() in taken }
            taken += code
            out = put(out, l, Field.CODE, code)
        }
        return out
    }

    /** "cambia precio", "suma 12"… (lo mismo que cambia al importar). */
    fun whatChanges(p: Product, it: ImportItem, ctx: Ctx): List<String> {
        val out = ProductImport.changes(p, it, ctx.policy, ctx.sym, ctx.business).map { c ->
            when {
                c == "Nombre" -> "cambia nombre"
                c.startsWith("Precio") -> "cambia precio"
                c.startsWith("Costo") -> "cambia costo"
                c.startsWith("Existencia +") -> "suma " + c.removePrefix("Existencia +")
                c.startsWith("Existencia") -> "existencia " + c.substringAfterLast("→ ")
                c == "Mínimo" -> "cambia mínimo"
                c.startsWith("Paquete") -> c.lowercase()
                c.startsWith("ITBIS") -> "cambia ITBIS"
                c.startsWith("Unidad") -> if (Scale.isWeight(c.substringAfterLast("→ "))) "por peso" else "cambia unidad"
                c.startsWith("Báscula") -> "número de báscula"
                else -> c.lowercase()
            }
        }.toMutableList()
        if (it.category.isNotBlank() && norm(it.category) != norm(ctx.categoryOf(p))) out += "cambia categoría"
        if (it.area.isNotBlank() && !it.area.trim().equals(ctx.areaOf(p), true)) out += "cambia área"
        return out
    }

    // ---------- Qué se puede cambiar y cómo se ve ----------

    /** ¿Se puede corregir esta celda? */
    fun editable(e: Eval?, field: Field, ctx: Ctx): Boolean {
        if (e == null || e.line.error != null || e.item == null) return false
        if (field == Field.UNIT || field == Field.CODE) return false
        val p = e.existing
        if (field == Field.COST && !ctx.costEdit) return false
        if (p == null) return !(field == Field.STOCK && e.item.service)
        if (ImportPolicy.keepsExisting(ctx.policy)) return false
        return when (field) {
            // Sin código en el archivo, lo que ya existe se reconoce por el nombre: no se cambia aquí.
            Field.NAME -> e.item.code.isNotBlank()
            Field.STOCK -> ctx.policy != ImportPolicy.PRICES && p.trackStock == 1L && p.serialized != 1L
            else -> true
        }
    }

    /** El texto de la celda. "Tengo" de lo que ya existe: "+12" al sumar la existencia (con reemplazar, el número). */
    fun text(e: Eval, field: Field, ctx: Ctx): String {
        val it = e.item ?: return ""
        return when (field) {
            Field.NAME -> it.name
            Field.CATEGORY -> it.category
            Field.COST -> it.cost?.let(::moneyText).orEmpty()
            Field.PRICE -> it.price?.takeIf { v -> v > 0 }?.let(::moneyText).orEmpty()
            Field.STOCK -> {
                val s = it.stock ?: return ""
                val p = e.existing
                if (p != null && ctx.policy == ImportPolicy.ADD_STOCK) "+" + s.fmtQty() else s.fmtQty()
            }
            Field.UNIT -> it.unit
            Field.CODE -> it.code
        }
    }

    /** "antes 300.00" debajo de lo que cambia en un producto que ya existe (null = no cambia). */
    fun before(e: Eval, field: Field, ctx: Ctx): String? {
        val p = e.existing ?: return null
        val it = e.item ?: return null
        if (e.kind == Kind.SAME || e.kind == Kind.ERROR) return null
        return when (field) {
            Field.PRICE -> it.price?.takeIf { v -> v > 0 && v != p.price }?.let { "antes " + Money.plain(p.price) }
            Field.COST -> if (!ctx.seeCost) null else it.cost?.takeIf { v -> v != p.cost }?.let { "antes " + Money.plain(p.cost) }
            Field.STOCK -> if (ctx.policy == ImportPolicy.SET_STOCK && p.trackStock == 1L && it.stock != null && it.stock != p.stock) "antes " + p.stock.fmtQty()
                else if (ctx.policy == ImportPolicy.ADD_STOCK && p.trackStock == 1L && (it.stock ?: 0.0) != 0.0) "tiene " + p.stock.fmtQty() else null
            Field.NAME -> if (it.code.isNotBlank() && it.name.isNotBlank() && it.name != p.name) "antes " + p.name else null
            Field.CATEGORY -> ctx.categoryOf(p).takeIf { c -> it.category.isNotBlank() && norm(it.category) != norm(c) }?.let { "antes " + it.ifBlank { "sin categoría" } }
            Field.UNIT, Field.CODE -> null
        }
    }

    /** ¿Esta celda la cambié en la revisión? */
    fun edited(edits: Map<Cell, String>, row: Int, field: Field) = edits.containsKey(Cell(row, field))

    fun moneyText(c: Long): String = Money.plain(c)

    // ---------- Cuentas ----------

    data class Counts(
        val rows: Int, val new: Int, val update: Int, val same: Int, val noPrice: Int, val error: Int, val below: Int, val removed: Int,
    )

    fun counts(evals: List<Eval?>): Counts {
        var n = 0; var u = 0; var s = 0; var np = 0; var er = 0; var b = 0; var r = 0
        for (e in evals) {
            if (e == null) { r++; continue }
            when (e.kind) { Kind.NEW -> n++; Kind.UPDATE -> u++; Kind.SAME -> s++; Kind.NO_PRICE -> np++; Kind.ERROR -> er++ }
            if (e.belowCost) b++
        }
        return Counts(evals.size, n, u, s, np, er, b, r)
    }

    /** Lo que se manda a importar al terminar: lo nuevo y lo que cambia (sin lo quitado, sin precio ni con error). */
    fun toImport(evals: List<Eval?>): List<ImportItem> = evals.mapNotNull { e -> e?.takeIf { it.kind == Kind.NEW || it.kind == Kind.UPDATE }?.item }

    // ---------- Cambiar varios ----------

    /** Lo que se cambia a la vez en la revisión (en este orden en la ventana). */
    val bulkFields = listOf(Field.PRICE, Field.COST, Field.STOCK)

    /**
     * "Cambiar varios" en las filas [shown] (las que se ven con el filtro): el texto nuevo de cada celda (las que no aplican
     * no salen). Con las mismas reglas de Editar en hoja ([SheetEdit.bulkMoney]): la ganancia es sobre el costo (sin el
     * ITBIS si los precios lo incluyen, [included]) y el dinero se redondea hacia arriba con [round].
     * El precio y el costo de lo que ya existe, si el archivo no los trae, son los que tiene.
     */
    fun bulk(shown: List<Eval>, field: Field, mode: SheetEdit.Mode, amount: Double, round: Boolean, ctx: Ctx, included: Boolean): Map<Cell, String> {
        val out = LinkedHashMap<Cell, String>()
        for (e in shown) {
            if (!editable(e, field, ctx)) continue
            val it = e.item ?: continue
            val p = e.existing
            val v: String? = when (field) {
                Field.PRICE, Field.COST -> {
                    val price = field == Field.PRICE
                    val cur = if (price) it.price?.takeIf { v -> v > 0 } ?: p?.price else it.cost ?: p?.cost
                    if (cur == null && mode != SheetEdit.Mode.SET && mode != SheetEdit.Mode.MARGIN) null
                    else {
                        val cost = it.cost ?: (if (ctx.seeCost) p?.cost else null) ?: 0L
                        val taxable = it.taxable ?: p?.let { x -> x.taxable == 1L } ?: true
                        val rate = Itbis.lineRate(taxable, it.taxRate ?: p?.taxRate, ctx.business.takeIf { b -> b > 0 } ?: 0.0)
                        SheetEdit.bulkMoney(cur ?: 0L, cost, price, mode, amount, round, rate, included)?.let { c -> Money.plain(c).replace(",", "") }
                    }
                }
                Field.STOCK -> {
                    val cur = it.stock ?: if (mode == SheetEdit.Mode.SET) 0.0 else null
                    cur?.let { q -> SheetEdit.bulkQty(q, mode, amount, SheetEdit.decimalUnit(it.unit.ifBlank { p?.unit ?: "und" })) }?.fmtQty()
                }
                else -> null
            }
            if (v != null) out[Cell(e.line.row, field)] = v
        }
        return out
    }

    /** Pone en [edits] lo que dio "Cambiar varios" (lo que queda igual que en el archivo deja de estar corregido). */
    fun apply(edits: Map<Cell, String>, lines: Map<Int, Line>, changes: Map<Cell, String>): Map<Cell, String> {
        var out = edits
        for ((k, v) in changes) { val l = lines[k.row] ?: continue; out = put(out, l, k.field, v) }
        return out
    }
}
