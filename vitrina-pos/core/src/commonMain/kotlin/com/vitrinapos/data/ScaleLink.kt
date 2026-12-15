package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.db.ScaleSent
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

// ================= Enviar productos a la báscula de etiquetas =================
//
// La báscula Merkato MK-LPS1 (la misma Rongta RLS1000) se carga con su programa MKPLU: Vitrina prepara el archivo .txp
// (ARCHIVO → ABRIR en MKPLU y "Descargar PLU"). La etiqueta sale así: 22 00001 00079 7 = prefijo 22, producto 00001,
// 0.79 lb y el dígito de control. "Traer de la báscula" lee el mismo archivo guardado desde MKPLU.

/**
 * Lo que se le manda a la báscula de cada producto. [price]: centavos por libra. [lf]: el "código LF" de la báscula; en
 * Vitrina es el mismo número de báscula (así nunca se contradicen).
 */
data class ScaleItem(val code: Int, val name: String, val price: Long, val shelfDays: Int, val lf: Int = code)

/**
 * Cómo llegan los productos a la báscula: directo por la red ([RongtaNet], con la IP de la báscula) o con un archivo que
 * se abre en MKPLU ([MkpluFile], el camino de respaldo). La pantalla es la misma.
 */
interface ScaleLink {
    /** Nombre corto para la pantalla ("Archivo para MKPLU"). */
    val title: String
    /** Manda los productos; [progress] dice cuántos van de cuántos. */
    suspend fun send(items: List<ScaleItem>, prefix: String, progress: (Int, Int) -> Unit = { _, _ -> }): ScaleOutput
}

/** Lo que queda después de enviar: un archivo para guardar o compartir, o productos que ya llegaron a la báscula. */
sealed class ScaleOutput {
    class FileToOpen(val name: String, val mime: String, val bytes: ByteArray, val count: Int) : ScaleOutput()
    data class Sent(val count: Int) : ScaleOutput()
}

/** El archivo .txp para MKPLU (el único camino probado con la báscula). */
object MkpluFile : ScaleLink {
    override val title = "Archivo para MKPLU"
    override suspend fun send(items: List<ScaleItem>, prefix: String, progress: (Int, Int) -> Unit): ScaleOutput =
        ScaleOutput.FileToOpen(Txp.FILE_NAME, Txp.MIME, Txp.write(items, prefix), items.size)
}

/**
 * El archivo de productos (PLU) de MKPLU: texto separado por tabuladores, una línea por producto con 58 campos, fin de
 * línea CRLF y letras en windows-1252 (los acentos salen bien en la etiqueta: "Jamón").
 */
object Txp {
    const val FILE_NAME = "vitrina-bascula.txp"
    const val MIME = "application/octet-stream"
    const val FIELDS = 58
    /** Lo que cabe del nombre en la etiqueta. */
    const val NAME_MAX = 24
    /** El código de "libra" en la báscula (el único probado). */
    const val UNIT_LB = "6"
    /** El número más alto que cabe en los 5 números del código de la etiqueta. */
    const val MAX_CODE = 99999

    /**
     * Una línea real de la báscula (la primera del archivo de fábrica): se copia y se cambian solo los campos de abajo, para
     * que todo lo demás quede como la báscula lo espera.
     */
    const val TEMPLATE = "1\tChinese cabbage\t1\t1\t20\t90\t6\t22\t0.000\t15\t0\t0.000\t0\t0\t0\t0\tD0\t0\t0\t\t\t0\t0\t0.0\t0.00\t0\t\t0.0000\t0" +
        "\t\t\t\t\t\t\t\t\t\t0\t0\t0\t0\t0\t0\t0\t0.00\t0\t0.000\t0.000\t90\t\t0\t0.00\t0\t0\t0\t0.000\t0"

    // Campos (contando desde 1).
    const val F_PLU = 1
    const val F_NAME = 2
    const val F_LF = 3
    /** El código que sale en el código de barras de la etiqueta (5 números). */
    const val F_CODE = 4
    const val F_BARCODE = 5
    /** Precio por libra en centavos (25000 = 250.00). */
    const val F_PRICE = 6
    const val F_UNIT = 7
    /** Departamento = los 2 primeros números de la etiqueta (22). */
    const val F_DEPT = 8
    /** Días para la fecha de vencimiento (empaque + días). */
    const val F_DAYS = 10
    const val F_FORMAT = 17
    /** El precio otra vez. */
    const val F_PRICE2 = 50

    private val template: List<String> = TEMPLATE.split('\t')

    /** Una línea del archivo (sin el fin de línea). El número del producto va igual en los campos 1, 3 y 4. */
    fun line(item: ScaleItem, prefix: String): String {
        val f = template.toMutableList()
        fun set(n: Int, v: String) { f[n - 1] = v }
        val code = item.code.toString()
        set(F_PLU, code)
        set(F_NAME, cleanName(item.name))
        set(F_LF, item.lf.toString())
        set(F_CODE, code)
        set(F_PRICE, item.price.coerceAtLeast(0).toString())
        set(F_UNIT, UNIT_LB)
        if (prefix.length == 2 && prefix.all(Char::isDigit)) set(F_DEPT, prefix)
        set(F_DAYS, item.shelfDays.coerceIn(0, 999).toString())
        set(F_PRICE2, item.price.coerceAtLeast(0).toString())
        return f.joinToString("\t")
    }

    /** El archivo completo: cada línea con CRLF (también la última, como los de la báscula), en windows-1252. */
    fun write(items: List<ScaleItem>, prefix: String): ByteArray =
        Cp1252.encode(items.joinToString("") { line(it, prefix) + "\r\n" })

    /** Una línea leída del archivo de la báscula. [price]: centavos por libra. */
    data class Row(val plu: Int, val code: Int, val name: String, val price: Long, val shelfDays: Int, val unit: String, val dept: String)

    /** Lo leído: las líneas buenas y cuántas no se entendieron. */
    data class Parsed(val rows: List<Row>, val bad: Int)

    /** Lee un archivo .txp (el que se guarda desde MKPLU). Las líneas que no se entienden se cuentan y se saltan. */
    fun parse(bytes: ByteArray): Parsed {
        val text = Cp1252.decode(bytes).removePrefix("﻿")
        var bad = 0
        val rows = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }.mapNotNull { l ->
            val f = l.split('\t')
            fun at(n: Int) = f.getOrNull(n - 1)?.trim().orEmpty()
            val code = at(F_CODE).toIntOrNull()?.takeIf { it > 0 } ?: at(F_PLU).toIntOrNull()?.takeIf { it > 0 }
            if (f.size < F_DAYS || code == null) { bad++; return@mapNotNull null }
            val price = at(F_PRICE).let { p -> p.toLongOrNull() ?: p.toDoubleOrNull()?.let { (it * 100).roundToLong() } } ?: 0L
            Row(at(F_PLU).toIntOrNull() ?: code, code, cleanName(at(F_NAME)), price.coerceAtLeast(0), at(F_DAYS).toIntOrNull()?.coerceIn(0, 999) ?: 0, at(F_UNIT), at(F_DEPT))
        }
        return Parsed(rows, bad)
    }

    /**
     * El nombre para la etiqueta: sin tabuladores ni saltos de línea, sin espacios de más y de [NAME_MAX] letras como mucho
     * (cortado en un espacio si se puede). Los acentos se quedan; lo que no existe en windows-1252 se cambia por su letra
     * sin adorno o por "?".
     */
    fun cleanName(name: String): String {
        val plain = buildString {
            // Por letra completa (un emoji son dos "char" y va como un solo "?").
            name.codePoints().forEach { cp ->
                val ch = String(Character.toChars(cp))
                val c = ch[0]
                when {
                    ch.length == 1 && (c.isWhitespace() || c.isISOControl()) -> append(' ')
                    ch.length == 1 && Cp1252.fits(c) -> append(c)
                    else -> {
                        val base = java.text.Normalizer.normalize(ch, java.text.Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                        append(if (base.isNotEmpty() && base.all(Cp1252::fits)) base else "?")
                    }
                }
            }
        }.replace(Regex(" +"), " ").trim()
        if (plain.length <= NAME_MAX) return plain
        val cut = plain.take(NAME_MAX + 1)
        val space = cut.lastIndexOf(' ')
        return (if (space >= NAME_MAX / 2) cut.take(space) else plain.take(NAME_MAX)).trimEnd(' ', ',', '.', '-', '·', '/')
    }
}

/** windows-1252 a mano (igual en la computadora y en el celular): la parte de 0x80 a 0x9F es la que cambia. */
object Cp1252 {
    private val high = charArrayOf(
        '€', '�', '‚', 'ƒ', '„', '…', '†', '‡', 'ˆ', '‰', 'Š', '‹', 'Œ', '�', 'Ž', '�',
        '�', '‘', '’', '“', '”', '•', '–', '—', '˜', '™', 'š', '›', 'œ', '�', 'ž', 'Ÿ',
    )
    private val reverse: Map<Char, Int> = high.withIndex().filter { it.value != '�' }.associate { it.value to 0x80 + it.index }

    fun fits(c: Char): Boolean = c.code < 0x80 || c.code in 0xA0..0xFF || c in reverse

    fun encode(s: String): ByteArray = ByteArray(s.length) { i ->
        val c = s[i]
        when {
            c.code < 0x80 || c.code in 0xA0..0xFF -> c.code.toByte()
            else -> (reverse[c] ?: '?'.code).toByte()
        }
    }

    fun decode(b: ByteArray): String = buildString(b.size) {
        for (x in b) {
            val v = x.toInt() and 0xFF
            append(if (v in 0x80..0x9F) high[v - 0x80] else v.toChar())
        }
    }
}

/** Lo que va en "Enviar productos a la báscula": qué cambió desde el último envío y qué se manda. */
object ScaleSend {
    enum class Status(val label: String) { PRICE("Precio cambió"), NEW("Nuevo"), OTHER("Cambió"), SAME("Igual") }

    /**
     * Una fila de la lista. [weighed]: se vende por peso (los que no, salen sin poder marcarse). [code]: su número de
     * báscula (vacío si todavía no tiene: se le pone uno al preparar). [price]: por libra, como lo cobra la báscula.
     */
    data class Row(val product: Product, val weighed: Boolean, val code: String, val name: String, val price: Long, val sent: ScaleSent?, val status: Status) {
        val codeNumber: Int? get() = code.toIntOrNull()?.takeIf { it in 1..Txp.MAX_CODE }
        val oldPrice: Long? get() = sent?.price?.takeIf { status == Status.PRICE }
        /** Por qué no se puede enviar (null si se puede). */
        val problem: String? get() = when {
            !weighed -> "no se pesa en la báscula"
            price <= 0 -> "sin precio"
            code.isNotBlank() && codeNumber == null -> "el número ${code} no cabe en la etiqueta"
            else -> null
        }
    }

    /** Los 2 primeros números de la etiqueta: el primero de "Empieza con" (22 si no hay ninguno). */
    fun prefix(s: AppSettings): String = Scale.prefixes(s).firstOrNull() ?: "22"

    /** El precio por libra (la báscula pesa en libras): los productos por kilo u onza se pasan a libra. */
    fun lbPrice(p: Product): Long = when (Scale.norm(p.unit)) {
        "kg" -> (p.price / 2.2046226218).roundToLong()
        "oz" -> p.price * 16
        else -> p.price
    }

    /** Al revés: el precio por libra de la báscula en la unidad del producto. */
    fun fromLb(price: Long, unit: String): Long = when (Scale.norm(unit)) {
        "kg" -> (price * 2.2046226218).roundToLong()
        "oz" -> (price / 16.0).roundToLong()
        else -> price
    }

    fun scaleName(p: Product): String = Txp.cleanName(p.fullName)

    fun status(p: Product, sent: ScaleSent?): Status {
        if (sent == null) return Status.NEW
        if (sent.price != lbPrice(p)) return Status.PRICE
        val sameCode = sent.code.toIntOrNull() == p.scaleCode.toIntOrNull() && p.scaleCode.isNotBlank()
        if (!sameCode || sent.name != scaleName(p) || sent.shelfDays != p.shelfDays) return Status.OTHER
        return Status.SAME
    }

    /** Los productos de la lista: los que se venden por peso y los que tienen número de báscula. Por número; los sin número al final. */
    fun rows(products: List<Product>, sent: Map<Long, ScaleSent>): List<Row> = products
        .filter { it.active == 1L && (Scale.isWeight(it.unit) || it.scaleCode.isNotBlank()) && it.isService == 0L }
        .map { p ->
            val weighed = Scale.isWeight(p.unit)
            Row(p, weighed, p.scaleCode.trim(), scaleName(p), lbPrice(p), sent[p.id], status(p, sent[p.id]))
        }
        .sortedWith(compareBy<Row>({ it.code.toIntOrNull() ?: Int.MAX_VALUE }, { it.name.lowercase() }))

    /** Lo que se marca solo: todo lo que se pesa y se puede enviar. */
    fun defaultPicked(rows: List<Row>): Set<Long> = rows.filter { it.problem == null }.map { it.product.id }.toSet()

    /**
     * Números para los marcados que no tienen: los siguientes libres (con los ceros del largo de la etiqueta), sin chocar
     * con ningún producto. Devuelve id → número.
     */
    fun assignCodes(rows: List<Row>, picked: Set<Long>, all: List<Product>, len: Int): Map<Long, String> {
        val used = all.filter { it.active == 1L }.mapNotNull { it.scaleCode.toIntOrNull() }.toMutableSet()
        val out = LinkedHashMap<Long, String>()
        for (r in rows) {
            if (r.product.id !in picked || r.code.isNotBlank() || !r.weighed) continue
            var n = 1
            while (n in used) n++
            used += n
            out[r.product.id] = n.toString().padStart(len.coerceIn(4, 6), '0')
        }
        return out
    }

    /** Lo que se manda: las filas marcadas que se pueden enviar, con su número (el que tenían o el que se les puso). */
    fun items(rows: List<Row>, picked: Set<Long>, codes: Map<Long, String>): List<Pair<Row, ScaleItem>> = rows.mapNotNull { r ->
        if (r.product.id !in picked) return@mapNotNull null
        val withCode = codes[r.product.id]?.let { r.copy(code = it) } ?: r
        if (withCode.problem != null) return@mapNotNull null
        val n = withCode.codeNumber ?: return@mapNotNull null
        withCode to ScaleItem(n, r.name, r.price, r.product.shelfDays.toInt())
    }

    /** Lo que se anota como enviado (va en la operación). */
    fun sentItems(items: List<Pair<Row, ScaleItem>>): List<ScaleSentItem> =
        items.map { (r, i) -> ScaleSentItem(r.product.id, r.code, i.name, i.price, i.shelfDays) }

    /**
     * Todo lo que la pantalla manda con todo marcado (los que se pesan y se pueden enviar), con número para los que no
     * tienen. Es lo que manda "Enviar ahora" al guardar un producto: un envío reemplaza todo lo de la báscula.
     */
    fun allItems(products: List<Product>, len: Int): List<Pair<Row, ScaleItem>> {
        val rows = rows(products, emptyMap())
        val picked = defaultPicked(rows)
        return items(rows, picked, assignCodes(rows, picked, products, len))
    }

    /** Lo marcado de la lista: todos los que se pueden enviar menos los que se desmarcaron ([off]). */
    fun picked(rows: List<Row>, off: Set<Long>): Set<Long> = defaultPicked(rows) - off

    /** Los que se pueden enviar y no están marcados: como un envío reemplaza todo, se borran de la báscula. */
    fun unpicked(rows: List<Row>, picked: Set<Long>): List<Row> = rows.filter { it.problem == null && it.product.id !in picked }

    /**
     * Antes de enviar con algunos desmarcados: "Vas a enviar 14 de 18. Los 4 que no están marcados se borrarán de la
     * báscula: …". Null si van todos.
     */
    fun dropWarning(rows: List<Row>, picked: Set<Long>): String? {
        val off = unpicked(rows, picked)
        if (off.isEmpty()) return null
        val total = rows.count { it.problem == null }
        val names = namesText(off.map { it.name }, 5)
        return "Vas a enviar ${total - off.size} de $total. " +
            (if (off.size == 1) "El que no está marcado se borrará de la báscula: $names."
            else "Los ${off.size} que no están marcados se borrarán de la báscula: $names.")
    }

    /** La tecla directa de la báscula: la del mismo número ("tecla 4"); un número mayor que 255 no lleva tecla. */
    fun hotkeyText(code: Int?): String? = code?.let { if (it in 1..Rongta.HOTKEY_SLOTS) "tecla $it" else "sin tecla" }

    /** Qué hacer al guardar un producto por peso: nada, preguntar "¿Enviarlo a la báscula ahora?" o recordarlo. */
    enum class AfterSave { NONE, ASK, REMIND }

    /**
     * Al guardar un producto: si es por peso y es nuevo para la báscula o le cambió lo que ella imprime (nombre, precio,
     * días o número), con la IP de la báscula se pregunta si enviarlo ahora; sin IP, pero con las etiquetas encendidas,
     * se recuerda enviarlo. [before]: como estaba antes de guardar (null si es nuevo).
     */
    fun afterSave(before: Product?, after: Product, s: AppSettings): AfterSave {
        if (after.active != 1L || after.isService == 1L || !Scale.isWeight(after.unit)) return AfterSave.NONE
        val changed = before == null || !Scale.isWeight(before.unit) || before.isService == 1L || scaleName(before) != scaleName(after) ||
            lbPrice(before) != lbPrice(after) || before.shelfDays != after.shelfDays ||
            before.scaleCode.trim().toIntOrNull() != after.scaleCode.trim().toIntOrNull() || before.scaleCode.isBlank() != after.scaleCode.isBlank()
        return when {
            !changed -> AfterSave.NONE
            hasIp(s) -> AfterSave.ASK
            s.scaleOn -> AfterSave.REMIND
            else -> AfterSave.NONE
        }
    }

    /**
     * Manda [items] a la báscula por [link] y anota lo enviado ("Último envío"). Devuelve cuántos. Lo usan la pantalla
     * ("Enviar a la báscula") y "Enviar ahora" al guardar un producto.
     */
    suspend fun sendAndMark(repo: Repository, link: ScaleLink, items: List<Pair<Row, ScaleItem>>, prefix: String,
                            progress: (Int, Int) -> Unit = { _, _ -> }): ScaleOutput {
        require(items.isNotEmpty()) { "No hay productos por peso para enviar" }
        val out = link.send(items.map { it.second }, prefix, progress)
        repo.markScaleSent(sentItems(items))
        return out
    }

    /** Productos por peso cuyo precio cambió desde el último envío (los que la báscula todavía imprime con el precio viejo). */
    fun priceChanged(products: List<Product>, sent: Map<Long, ScaleSent>): List<Product> =
        products.filter { p -> p.active == 1L && Scale.isWeight(p.unit) && sent[p.id]?.let { it.price != lbPrice(p) } == true }
            .sortedWith(compareBy<Product>({ it.scaleCode.toIntOrNull() ?: Int.MAX_VALUE }, { it.name.lowercase() }))

    /** "Queso de freir, Jamón picado y 2 más". */
    fun namesText(names: List<String>, show: Int = 2): String = when {
        names.isEmpty() -> ""
        names.size == 1 -> names[0]
        names.size <= show + 1 -> names.dropLast(1).joinToString(", ") + " y " + names.last()
        else -> names.take(show).joinToString(", ") + " y ${names.size - show} más"
    }

    /** El departamento de fábrica de la báscula: sus etiquetas empiezan con 22. */
    const val FACTORY_PREFIX = "22"

    /** La caja lee bien las etiquetas de esta báscula: empiezan con 22, código de 5 números y peso en libras con 2 decimales. */
    fun readsLabels(s: AppSettings): Boolean =
        s.scaleOn && s.scaleCodeLen == 5 && s.scaleMode == Scale.WEIGHT && Scale.norm(s.scaleUnit) == "lb" && s.scaleDecimals == 2 &&
            FACTORY_PREFIX in Scale.prefixes(s)

    /**
     * Los ajustes de etiquetas para esta báscula (22 00001 00127 5: 1.27 lb). Si la caja nunca leyó etiquetas, el 22 va
     * primero (es lo que se le manda a la báscula como departamento); si ya leía otras, se le agrega el 22 al final.
     */
    fun labelSettings(s: AppSettings): AppSettings {
        val old = Scale.prefixes(s)
        val prefixes = if (!s.scaleOn) (listOf(FACTORY_PREFIX) + old) else (old + FACTORY_PREFIX)
        return s.copy(scaleOn = true, scaleCodeLen = 5, scaleMode = Scale.WEIGHT, scaleUnit = "lb", scaleDecimals = 2, scalePrefixes = prefixes.distinct().joinToString(","))
    }

    /**
     * Ajustar la caja sola después de hablar con la báscula (probar, enviar o traer): solo si es seguro, es decir, si la
     * caja nunca leyó etiquetas o lo que no cuadra sigue como vino (nadie lo escogió a mano). Devuelve los ajustes nuevos, o
     * null si ya lee bien o si alguien escogió otros valores (entonces solo se muestra el aviso para ajustar).
     */
    fun autoLabels(s: AppSettings): AppSettings? {
        if (readsLabels(s)) return null
        if (!s.scaleOn) return labelSettings(s)
        val d = AppSettings()
        val untouched = (s.scaleCodeLen == 5 || s.scaleCodeLen == d.scaleCodeLen) && (s.scaleMode == Scale.WEIGHT || s.scaleMode == d.scaleMode) &&
            (Scale.norm(s.scaleUnit) == "lb" || s.scaleUnit == d.scaleUnit) && (s.scaleDecimals == 2 || s.scaleDecimals == d.scaleDecimals)
        return if (untouched) labelSettings(s) else null
    }

    /** Lo que no cuadra para leer las etiquetas de esta báscula ("el peso con 3 decimales"), para el aviso. */
    fun labelsMismatch(s: AppSettings): List<String> = buildList {
        if (!s.scaleOn) { add("la caja no lee etiquetas"); return@buildList }
        if (FACTORY_PREFIX !in Scale.prefixes(s)) add("no lee las que empiezan con $FACTORY_PREFIX")
        if (s.scaleCodeLen != 5) add("el código es de ${s.scaleCodeLen} números (son 5)")
        if (s.scaleMode != Scale.WEIGHT) add("lee el precio (la etiqueta trae el peso)")
        if (Scale.norm(s.scaleUnit) != "lb") add("pesa en ${s.scaleUnit} (son libras)")
        if (s.scaleDecimals != 2) add("el peso con ${s.scaleDecimals} decimales (son 2)")
    }

    // ---------- Traer de la báscula ----------

    /** Cómo está cada producto del archivo frente a Vitrina. */
    enum class ImportKind(val label: String) {
        NEW("Nuevo"), NAME("Nombre distinto"), PRICE("Precio distinto"), BOTH("Nombre y precio distintos"), DAYS("Días distintos"), SAME("Igual"),
    }

    /**
     * Un producto del archivo de la báscula y el de Vitrina con el mismo número (o null: se crea). [nameDiff], [priceDiff] y
     * [daysDiff]: lo que no es igual. [noStock]: el de Vitrina cuenta existencia y no tiene (en Vender sale "Agotado").
     */
    data class ImportLine(val row: Txp.Row, val product: Product?, val kind: ImportKind,
                          val nameDiff: Boolean = false, val priceDiff: Boolean = false, val daysDiff: Boolean = false, val noStock: Boolean = false) {
        /** Hay algo distinto que se puede tomar de la báscula ("Usar lo de la báscula"). */
        val differs: Boolean get() = product != null && (nameDiff || priceDiff || daysDiff)
    }

    /** El nombre de la báscula y el de Vitrina son el mismo (sin fijarse en mayúsculas ni en lo que no cabe en la etiqueta). */
    fun sameName(p: Product, scaleName: String): Boolean = scaleName.isBlank() || scaleName(p).equals(scaleName, ignoreCase = true)

    fun importPlan(rows: List<Txp.Row>, products: List<Product>): List<ImportLine> {
        val byCode = products.filter { it.active == 1L }.mapNotNull { p -> p.scaleCode.toIntOrNull()?.takeIf { it > 0 }?.let { it to p } }.toMap()
        return rows.distinctBy { it.code }.map { r ->
            val p = byCode[r.code] ?: return@map ImportLine(r, null, ImportKind.NEW)
            val name = !sameName(p, r.name)
            val price = r.price > 0 && lbPrice(p) != r.price
            val days = r.shelfDays.toLong() != p.shelfDays
            val kind = when {
                name && price -> ImportKind.BOTH
                name -> ImportKind.NAME
                price -> ImportKind.PRICE
                days -> ImportKind.DAYS
                else -> ImportKind.SAME
            }
            ImportLine(r, p, kind, name, price, days, noStock = p.trackStock == 1L && p.stock <= 1e-9 && Scale.isWeight(p.unit))
        }
    }

    /** Lo que dice el encabezado: "3 en la báscula · 0 nuevos · 1 con nombre distinto · 1 con precio distinto · 1 igual". */
    fun importSummary(plan: List<ImportLine>): String {
        val news = plan.count { it.kind == ImportKind.NEW && it.row.price > 0 }
        val names = plan.count { it.nameDiff }
        val prices = plan.count { it.priceDiff }
        val days = plan.count { it.kind == ImportKind.DAYS }
        val same = plan.count { it.kind == ImportKind.SAME }
        return listOfNotNull(
            "${plan.size} en la báscula",
            "$news ${if (news == 1) "nuevo" else "nuevos"}",
            names.takeIf { it > 0 }?.let { "$it con nombre distinto" },
            prices.takeIf { it > 0 }?.let { "$it con precio distinto" },
            days.takeIf { it > 0 }?.let { "$it con otros días" },
            "$same ${if (same == 1) "igual" else "iguales"}",
        ).joinToString(" · ")
    }

    /**
     * Lo que va en la operación. [useScale]: los números de báscula en los que se toma lo de la báscula (nombre, precio y
     * días que no cuadran). [sellNoStock]: los de Vitrina que no tienen existencia se venden sin contarla (como los nuevos).
     */
    fun importItems(plan: List<ImportLine>, useScale: Set<Int>, len: Int, sellNoStock: Boolean = true): List<ScaleImportItem> = plan.mapNotNull { l ->
        if (l.product == null && l.row.price <= 0) return@mapNotNull null
        val use = l.differs && l.row.code in useScale
        ScaleImportItem(
            code = l.row.code.toString().padStart(len.coerceIn(4, 6), '0'), name = l.row.name, price = l.row.price, shelfDays = l.row.shelfDays,
            productId = l.product?.id, setPrice = use && l.priceDiff, setName = use && l.nameDiff, setDays = use && l.daysDiff,
            noStock = sellNoStock && l.noStock,
        )
    }

    /** Lo que se marca solo: tomar lo de la báscula en todos los que tienen algo distinto (la persona escogió traer de ella). */
    fun defaultUseScale(plan: List<ImportLine>): Set<Int> = plan.filter { it.differs }.map { it.row.code }.toSet()

    /** "Listo: 1 producto actualizado, 0 nuevos". */
    fun importDoneText(r: ImportResult): String {
        val parts = mutableListOf<String>()
        if (r.updated > 0 || r.created == 0) parts += "${r.updated} ${if (r.updated == 1) "producto actualizado" else "productos actualizados"}"
        parts += "${r.created} ${if (r.created == 1) "nuevo" else "nuevos"}"
        if (r.unblocked > 0) parts += "${r.unblocked} ya se ${if (r.unblocked == 1) "puede" else "pueden"} vender sin existencia"
        return "Listo: " + parts.joinToString(", ")
    }

    /** Lo que hizo "Traer de la báscula": creados, actualizados (nombre, precio o días) y los que ya se venden sin existencia. */
    data class ImportResult(val created: Int, val updated: Int, val prices: Int = 0, val names: Int = 0, val unblocked: Int = 0)

    /** Lo que no cuadra en la IP de la báscula (null si está bien o vacía: sin IP se usa el archivo). */
    fun ipProblem(ip: String): String? {
        val t = ip.trim()
        if (t.isEmpty()) return null
        val parts = t.split('.')
        val ok = parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() in 0..255 }
        return if (ok) null else "Escribe la IP con 4 números separados por puntos, como 192.168.1.150"
    }

    /** La báscula tiene IP: se manda directo por la red. */
    fun hasIp(s: AppSettings) = s.scaleIp.isNotBlank() && ipProblem(s.scaleIp) == null

    fun needsNewPrincipal(op: Op) = op is Op.MarkScaleSent || op is Op.ImportScaleItems

    /**
     * Lo que tiene que entender el principal: enviar desde el nivel 7; traer desde el 8 (cambia nombres y días y crea los
     * productos sin contar existencia: uno viejo los crearía "Agotado").
     */
    fun levelFor(op: Op): Int = when (op) {
        is Op.ImportScaleItems -> com.vitrinapos.net.NET_LEVEL_SCALE_IMPORT
        is Op.MarkScaleSent -> com.vitrinapos.net.NET_LEVEL_SCALE_SEND
        else -> 0
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para enviar productos a la báscula"
}

/** Lo que se mandó a la báscula de un producto: su número, nombre, precio por libra y días que dura. */
@Serializable
data class ScaleSentItem(val productId: Long, val code: String, val name: String, val price: Long, val shelfDays: Int)

/**
 * Un producto traído de la báscula. [productId]: el de Vitrina con el mismo número (null = se crea, sin contar existencia).
 * [setPrice], [setName], [setDays]: se toma eso de la báscula. [noStock]: el de Vitrina deja de contar existencia (no tenía).
 */
@Serializable
data class ScaleImportItem(
    val code: String, val name: String, val price: Long, val shelfDays: Int, val productId: Long? = null, val setPrice: Boolean = false,
    val setName: Boolean = false, val setDays: Boolean = false, val noStock: Boolean = false,
)
