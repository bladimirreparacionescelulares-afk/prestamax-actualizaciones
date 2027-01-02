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
    /**
     * Manda los productos. [mode]: actualizar solo estos o reemplazar todo ([ScaleMode]). [hotkeys]: con
     * [ScaleMode.UPDATE], los números que Vitrina cree que deben tener su tecla (lo anotado; por la red solo se usa si la
     * báscula no deja leer sus teclas). [progress] dice cuántos van de cuántos.
     */
    suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode = ScaleMode.REPLACE, hotkeys: List<ScaleItem>? = null,
                     progress: (Int, Int) -> Unit = { _, _ -> }): ScaleOutput
}

/**
 * Cómo se mandan los productos a la báscula (las dos maneras de MKPLU):
 * - [UPDATE] = "Actualizar plu": cambia o agrega los que se mandan; lo demás de la báscula se queda igual.
 * - [REPLACE] = "Descargar PLU": la báscula queda solo con lo que se manda (lo demás se borra).
 */
enum class ScaleMode { UPDATE, REPLACE }

/** Lo que queda después de enviar: un archivo para guardar o compartir, o productos que ya llegaron a la báscula. */
sealed class ScaleOutput {
    class FileToOpen(val name: String, val mime: String, val bytes: ByteArray, val count: Int) : ScaleOutput()
    /**
     * Llegaron a la báscula. [failed]: se volvió a leer la báscula y estos no quedaron (o su tecla no llama a su código).
     * [unverified]: no se pudo leer la báscula para comprobarlo.
     */
    data class Sent(val count: Int, val failed: List<ScaleItem> = emptyList(), val unverified: Boolean = false,
                    /** Al devolver una copia: los productos quedaron, pero las teclas leídas no son las de la copia. */
                    val keysFailed: Boolean = false) : ScaleOutput()
}

/** El archivo .txp para MKPLU (el único camino probado con la báscula). */
object MkpluFile : ScaleLink {
    override val title = "Archivo para MKPLU"
    override suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode, hotkeys: List<ScaleItem>?, progress: (Int, Int) -> Unit): ScaleOutput =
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
    /** Lo que cabe del nombre en la etiqueta, si no se ajustó otra cosa en este equipo ([nameMax]). */
    const val NAME_MAX = 24
    /** El campo del nombre en la báscula: 36 letras (más no cabe aunque la etiqueta lo imprimiera). */
    const val NAME_FIELD = 36
    /** Lo menos que se deja escoger en "Letras del nombre en la etiqueta". */
    const val NAME_MIN = 8

    /**
     * Las letras del nombre que caben en la etiqueta: lo ajusta el dueño en este equipo ("Letras del nombre en la
     * etiqueta", después de imprimir una etiqueta de prueba). Lo que se manda a la báscula se corta aquí ([cleanName]).
     */
    @Volatile
    var nameMax: Int = NAME_MAX
        set(v) { field = v.coerceIn(NAME_MIN, NAME_FIELD) }

    /** Cuántas letras tiene el nombre ([letters], ya limpio), cuántas caben ([max]) y cómo sale en la etiqueta ([shown]). */
    data class NameFit(val letters: Int, val max: Int, val shown: String) {
        val fits: Boolean get() = letters <= max
    }

    /** El nombre frente a lo que cabe en la etiqueta: "18 de 24 letras" o, si no cabe, cómo sale cortado. */
    fun nameFit(name: String, max: Int = nameMax): NameFit {
        val m = max.coerceIn(NAME_MIN, NAME_FIELD)
        return NameFit(cleanName(name, NAME_FIELD * 4).length, m, cleanName(name, m))
    }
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
     * El nombre para la etiqueta: sin tabuladores ni saltos de línea, sin espacios de más y de [max] letras como mucho
     * ([nameMax]: lo que cabe en la etiqueta; cortado en un espacio si se puede). Los acentos se quedan; lo que no existe
     * en windows-1252 se cambia por su letra sin adorno o por "?".
     */
    fun cleanName(name: String, max: Int = nameMax): String {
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
        if (plain.length <= max) return plain
        val cut = plain.take(max + 1)
        val space = cut.lastIndexOf(' ')
        return (if (space >= max / 2) cut.take(space) else plain.take(max)).trimEnd(' ', ',', '.', '-', '·', '/')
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
        /** El nombre no cabe en la etiqueta ([Txp.nameMax]): sale cortado ("Nombre largo"). */
        val longName: Boolean get() = weighed && !Txp.nameFit(product.fullName).fits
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
        "kg" -> (p.sellPrice / 2.2046226218).roundToLong()
        "oz" -> p.sellPrice * 16
        else -> p.sellPrice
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

    /** Todo lo que se pesa y se puede enviar (lo que va en "Reemplazar todo" y en el archivo para MKPLU). */
    fun defaultPicked(rows: List<Row>): Set<Long> = rows.filter { it.problem == null }.map { it.product.id }.toSet()

    /**
     * Lo que se marca solo para "Actualizar en la báscula": los que se pueden enviar y cambiaron desde el último envío
     * (Nuevo, Precio cambió o Cambió). Los "Igual" ya están así en la báscula.
     */
    fun changedPicked(rows: List<Row>): Set<Long> = rows.filter { it.problem == null && it.status != Status.SAME }.map { it.product.id }.toSet()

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
     * Todos los que se pesan y se pueden enviar, con número para los que no tienen: lo que manda "Reemplazar todo en la
     * báscula" (la deja igual a Vitrina).
     */
    fun allItems(products: List<Product>, len: Int): List<Pair<Row, ScaleItem>> {
        val rows = rows(products, emptyMap())
        val picked = defaultPicked(rows)
        return items(rows, picked, assignCodes(rows, picked, products, len))
    }

    /**
     * Solo ese producto (con número si no tenía), o vacío si no se puede enviar: lo que manda "Enviar ahora" al guardar
     * un producto por peso, con [ScaleMode.UPDATE] (no borra nada de la báscula).
     */
    fun oneItem(products: List<Product>, productId: Long, len: Int): List<Pair<Row, ScaleItem>> = itemsFor(products, setOf(productId), len)

    /** Solo esos productos (con número si no tenían), los que se pueden enviar: lo que se manda sin abrir la pantalla. */
    fun itemsFor(products: List<Product>, ids: Set<Long>, len: Int): List<Pair<Row, ScaleItem>> {
        val rows = rows(products, emptyMap()).filter { it.product.id in ids }
        val picked = defaultPicked(rows)
        return items(rows, picked, assignCodes(rows, picked, products, len))
    }

    /**
     * Lo marcado de la lista: lo que se marca solo ([base]: todo lo que se puede enviar, o con la IP solo lo que cambió)
     * con la marca cambiada en los que la persona tocó ([toggled]).
     */
    fun picked(rows: List<Row>, toggled: Set<Long>, base: Set<Long> = defaultPicked(rows)): Set<Long> =
        ((base - toggled) + (toggled - base)).intersect(defaultPicked(rows))

    /**
     * Solo para cuando la báscula no deja leer sus teclas ni su tabla (por la red, lo normal es leerlas de la báscula: ver
     * [RongtaNet.send]); lo anotado puede estar viejo. "Actualizar plu" de MKPLU no manda teclas, y la tecla de un producto es su
     * número; así, un producto que la báscula todavía no tiene quedaría sin tecla. Por eso, si va por lo menos un número
     * que Vitrina no ha mandado nunca ([sent], lo anotado en "Último envío", en todos los equipos), también van las teclas:
     * las de todo lo que Vitrina sabe que tiene la báscula más las de los que se mandan ahora. La báscula recibe las 3
     * páginas de teclas completas, así que se mandan todas las que ya tiene para no dejarlas vacías (y por la red, antes se
     * leen sus teclas y se cambian solo estas). Null: todos ya estaban en la báscula y las teclas no se tocan.
     */
    fun hotkeysFor(items: List<Pair<Row, ScaleItem>>, sent: Collection<ScaleSent>): List<ScaleItem>? {
        val onScale = sent.mapNotNull { it.code.trim().toIntOrNull() }.toSet()
        if (items.all { it.second.code in onScale }) return null
        val ids = items.map { it.first.product.id }.toSet()
        val keep = sent.filter { it.productId !in ids }.mapNotNull { it.code.trim().toIntOrNull()?.takeIf { n -> n in 1..Txp.MAX_CODE } }
        return (keep + items.map { it.second.code }).distinct().sorted().map { ScaleItem(it, "", 0, 0) }
    }

    /** Los que se pueden enviar y no están marcados: con "Descargar PLU" (el archivo sin IP) se borran de la báscula. */
    fun unpicked(rows: List<Row>, picked: Set<Long>): List<Row> = rows.filter { it.problem == null && it.product.id !in picked }

    /**
     * Sin IP, antes de preparar el archivo con algunos desmarcados: "Vas a enviar 14 de 18. Los 4 que no están marcados
     * se borrarán de la báscula: …" (con "Descargar PLU" en MKPLU). Null si van todos.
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

    /**
     * Antes de "Reemplazar todo en la báscula": qué se manda y qué se borra. Lo que se borra que Vitrina conoce son los
     * anotados como enviados ([sent]) que ya no van (se desactivaron, ya no se pesan o no tienen precio); además se borra
     * todo lo que la báscula tenga y Vitrina no.
     */
    fun replaceWarning(rows: List<Row>, sent: Collection<ScaleSent>): String {
        val ids = defaultPicked(rows)
        val total = ids.size
        val gone = sent.filter { it.productId !in ids }.sortedBy { it.code.toIntOrNull() ?: Int.MAX_VALUE }.map { it.name }
        val head = "Se ${if (total == 1) "envía el producto" else "envían los $total productos"} por peso de Vitrina y se borra de la báscula todo lo demás."
        return when {
            gone.isEmpty() -> head
            gone.size == 1 -> "$head Se borrará de la báscula: ${gone[0]}."
            else -> "$head Se borrarán de la báscula: ${namesText(gone, 5)}."
        }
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
        return when {
            !scaleChanged(before, after) -> AfterSave.NONE
            hasIp(s) -> AfterSave.ASK
            s.scaleOn -> AfterSave.REMIND
            else -> AfterSave.NONE
        }
    }

    /**
     * Al guardar: [after] se pesa y le cambió algo de lo que imprime la báscula (nombre, precio, días o número), o es nuevo
     * para ella ([before] = como estaba; null si es nuevo).
     */
    fun scaleChanged(before: Product?, after: Product): Boolean {
        if (after.active != 1L || after.isService == 1L || !Scale.isWeight(after.unit)) return false
        return before == null || !Scale.isWeight(before.unit) || before.isService == 1L || scaleName(before) != scaleName(after) ||
            lbPrice(before) != lbPrice(after) || before.shelfDays != after.shelfDays ||
            before.scaleCode.trim().toIntOrNull() != after.scaleCode.trim().toIntOrNull() || before.scaleCode.isBlank() != after.scaleCode.isBlank()
    }

    /** "Editar en hoja": de los que se guardaron, los que se pesan y les cambió lo que imprime la báscula (por número). */
    fun changedForScale(before: Map<Long, Product>, after: List<Product>): List<Long> =
        after.filter { p -> before[p.id]?.let { scaleChanged(it, p) } == true }
            .sortedWith(compareBy<Product>({ it.scaleCode.toIntOrNull() ?: Int.MAX_VALUE }, { it.name.lowercase() })).map { it.id }

    /**
     * En Vender, una etiqueta de la báscula salió con un precio viejo (se cobra el de Vitrina igual):
     * - el producto está "Precio cambió": la báscula tiene anotado ([sent]) otro precio por libra que el de Vitrina (sirve
     *   para las etiquetas que traen el peso y para las que traen el precio);
     * - o la etiqueta trae el precio total ([Scale.Read.Ok.fromPrice]) y ese total no sale con el precio de Vitrina: la
     *   báscula pesa de 0.01 lb (o 0.005) en 0.01 lb, así que el total es un número de esos pasos por el precio por libra,
     *   con un centavo de redondeo (o medio peso, si el total viene en pesos redondos).
     * Si la etiqueta solo trae el peso, queda lo primero.
     */
    fun staleLabel(r: Scale.Read.Ok, sent: ScaleSent?): Boolean {
        val lb = lbPrice(r.product)
        if (sent != null && sent.price != lb) return true
        if (!r.fromPrice || lb <= 0) return false
        return !totalFits(r.amount, lb)
    }

    /**
     * El total de una etiqueta (centavos) sale con [lbPrice] (centavos por libra) pesando en pasos de 0.005 lb: se busca
     * el paso más cercano y se deja un centavo de redondeo (medio peso si el total viene en pesos redondos).
     */
    fun totalFits(total: Long, lbPrice: Long): Boolean {
        if (lbPrice <= 0 || total <= 0) return true
        val step = lbPrice * 0.005
        val n = kotlin.math.round(total / step)
        val slack = if (total % 100 == 0L) 50.0 else 1.0
        return kotlin.math.abs(total - n * step) <= slack + 1e-6
    }

    /**
     * "Devolver la báscula a como estaba": lo que se anota como enviado = lo que queda en la báscula ([rows], leídos de la
     * copia) de los productos de Vitrina con ese número. Los productos de Vitrina no cambian; los que no están en la copia
     * se quitan de lo anotado (como "Reemplazar todo").
     */
    fun restoredSent(rows: List<Txp.Row>, products: List<Product>): List<ScaleSentItem> {
        val byCode = products.filter { it.active == 1L && it.isService == 0L }
            .mapNotNull { p -> p.scaleCode.trim().toIntOrNull()?.takeIf { it in 1..Txp.MAX_CODE }?.let { it to p } }.toMap()
        return rows.distinctBy { it.code }.mapNotNull { r ->
            val p = byCode[r.code] ?: return@mapNotNull null
            ScaleSentItem(p.id, p.scaleCode.trim(), r.name, r.price, r.shelfDays)
        }
    }

    /**
     * Manda [items] a la báscula por [link] y anota lo enviado ("Último envío"). Lo usan la pantalla ("Actualizar en la
     * báscula" y "Reemplazar todo en la báscula") y "Enviar ahora" al guardar un producto. Con [ScaleMode.UPDATE] van las
     * teclas solo si hace falta ([hotkeysFor]); con [ScaleMode.REPLACE] lo anotado de los que no fueron se quita (ya no
     * están en la báscula).
     */
    suspend fun sendAndMark(repo: Repository, link: ScaleLink, items: List<Pair<Row, ScaleItem>>, prefix: String, mode: ScaleMode,
                            progress: (Int, Int) -> Unit = { _, _ -> }): ScaleOutput {
        require(items.isNotEmpty()) { "No hay productos por peso para enviar" }
        val hotkeys = if (mode == ScaleMode.UPDATE) hotkeysFor(items, repo.db.scaleSentQueries.all().executeAsList()) else null
        val out = link.send(items.map { it.second }, prefix, mode, hotkeys, progress)
        // Se anota solo lo que la báscula guardó (lo que no, sigue saliendo para enviar).
        val failed = (out as? ScaleOutput.Sent)?.failed.orEmpty().map { it.code }.toSet()
        val ok = items.filter { it.second.code !in failed }
        if (ok.isNotEmpty()) repo.markScaleSent(sentItems(ok), replace = mode == ScaleMode.REPLACE)
        return out
    }

    /** Cómo terminó un envío por la red: bien, enviado sin poder comprobar, o la báscula no guardó algo. */
    enum class Tone { OK, WARN, FAIL }

    data class SendNote(val tone: Tone, val text: String)

    /**
     * Lo que se le dice a la persona después de enviar ([single]: "Enviar ahora", un solo producto). Solo dice "Listo"
     * cuando se volvió a leer la báscula y todo quedó.
     */
    fun sentNote(out: ScaleOutput, mode: ScaleMode, single: Boolean = false): SendNote {
        val sent = out as? ScaleOutput.Sent ?: return SendNote(Tone.OK, "Listo")
        if (sent.failed.isNotEmpty()) {
            val names = namesText(sent.failed.map { "${it.name} (${it.code})" }, 3)
            val others = sent.count - sent.failed.size
            return SendNote(Tone.FAIL, "La báscula no guardó: $names." +
                (if (others > 0) " ${if (others == 1) "El otro sí quedó" else "Los otros $others sí quedaron"}." else "") +
                if (mode == ScaleMode.UPDATE) " Usa \"Reemplazar todo en la báscula\"." else " Prueba otra vez o usa el archivo para MKPLU.")
        }
        if (sent.keysFailed) return SendNote(Tone.WARN, "Los productos quedaron, pero las teclas no quedaron igual que en la copia. Revisa las teclas en la báscula.")
        if (sent.unverified) return SendNote(Tone.WARN, "Se envió, pero no se pudo comprobar: la báscula no dejó leer lo que tiene. Revisa en la báscula" +
            if (mode == ScaleMode.UPDATE) "; si algo no quedó, usa \"Reemplazar todo en la báscula\"." else " que todo esté bien.")
        return SendNote(Tone.OK, when {
            mode == ScaleMode.REPLACE -> "Listo: la báscula quedó igual a Vitrina"
            single -> "Listo: ya está en la báscula. Lo demás se quedó igual"
            else -> "Listo: la báscula ya tiene los cambios. Lo demás se quedó igual"
        })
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
                          val nameDiff: Boolean = false, val priceDiff: Boolean = false, val daysDiff: Boolean = false, val noStock: Boolean = false,
                          /** Nuevo, pero en Vitrina hay uno con el mismo nombre y otro número: "¿Es el mismo producto?". */
                          val twin: Product? = null,
                          /** Se unió con [product] ("Sí, unir"): el producto de Vitrina toma el número de la báscula. */
                          val joined: Boolean = false) {
        /** Hay algo distinto que se puede tomar de la báscula ("Usar lo de la báscula"). */
        val differs: Boolean get() = product != null && (nameDiff || priceDiff || daysDiff)
    }

    /** El nombre de la báscula y el de Vitrina son el mismo (sin fijarse en mayúsculas ni en lo que no cabe en la etiqueta). */
    fun sameName(p: Product, scaleName: String): Boolean = scaleName.isBlank() || scaleName(p).equals(scaleName, ignoreCase = true)

    /** El nombre para comparar: sin mayúsculas, sin acentos y sin espacios de más ("Queso de Freír" = "queso de freir"). */
    fun nameKey(name: String): String = java.text.Normalizer.normalize(Txp.cleanName(name).lowercase(), java.text.Normalizer.Form.NFD)
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.replace(Regex(" +"), " ").trim()

    /**
     * [join]: número de la báscula → producto de Vitrina, los que la persona unió ("Sí, unir"); ese producto se compara como
     * si tuviera ese número. A un nuevo cuyo nombre ya tiene otro producto de Vitrina con otro número (o sin número) se le
     * pone [ImportLine.twin], para preguntar si es el mismo en vez de crear otro igual.
     */
    fun importPlan(rows: List<Txp.Row>, products: List<Product>, join: Map<Int, Long> = emptyMap()): List<ImportLine> {
        val active = products.filter { it.active == 1L && it.isService == 0L }
        val byCode = active.mapNotNull { p -> p.scaleCode.toIntOrNull()?.takeIf { it > 0 }?.let { it to p } }.toMap()
        val list = rows.distinctBy { it.code }
        val codes = list.map { it.code }.toSet()
        // Los de Vitrina que ya van con un producto de la báscula (por su número o unidos): no se ofrecen para unir.
        val busy = (list.mapNotNull { byCode[it.code]?.id } + join.filterKeys { it in codes }.values).toSet()
        return list.map { r ->
            val joinedTo = if (byCode[r.code] == null) join[r.code]?.let { id -> active.firstOrNull { it.id == id } } else null
            val p = byCode[r.code] ?: joinedTo ?: run {
                val key = nameKey(r.name)
                val twin = active.firstOrNull { it.id !in busy && key.isNotBlank() && nameKey(it.fullName) == key && it.scaleCode.toIntOrNull() != r.code }
                return@map ImportLine(r, null, ImportKind.NEW, twin = twin)
            }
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
            ImportLine(r, p, kind, name, price, days, noStock = p.trackStock == 1L && p.stock <= 1e-9 && Scale.isWeight(p.unit), joined = joinedTo != null)
        }
    }

    /** Los nuevos con la pregunta "¿Es el mismo producto?" que todavía no se contestó ([answered]: números ya contestados). */
    fun unanswered(plan: List<ImportLine>, answered: Set<Int>): List<ImportLine> = plan.filter { it.twin != null && it.row.code !in answered }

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
            noStock = sellNoStock && l.noStock, setCode = l.joined,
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

    fun needsNewPrincipal(op: Op) = op is Op.MarkScaleSent || op is Op.ImportScaleItems || op is Op.SetScaleCodes ||
        (op is Op.ImportProducts && op.items.any { it.scaleCode.isNotBlank() })

    /**
     * Lo que tiene que entender el principal: enviar desde el nivel 7; traer desde el 8 (cambia nombres y días y crea los
     * productos sin contar existencia: uno viejo los crearía "Agotado").
     */
    fun levelFor(op: Op): Int = when (op) {
        is Op.ImportScaleItems -> if (op.items.any { it.setCode }) com.vitrinapos.net.NET_LEVEL_SCALE_JOIN else com.vitrinapos.net.NET_LEVEL_SCALE_IMPORT
        is Op.MarkScaleSent -> com.vitrinapos.net.NET_LEVEL_SCALE_SEND
        // Importar con números de báscula y "Ponerles número": uno viejo no los conoce (los importaría sin número).
        is Op.SetScaleCodes, is Op.ImportProducts -> com.vitrinapos.net.NET_LEVEL_SCALE_CODES
        else -> 0
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para enviar productos a la báscula y ponerles número"
}

/** "Ponerles número": el número de báscula para un producto por peso. */
@Serializable
data class ScaleCodeItem(val productId: Long, val code: String)

/** Lo que se mandó a la báscula de un producto: su número, nombre, precio por libra y días que dura. */
@Serializable
data class ScaleSentItem(val productId: Long, val code: String, val name: String, val price: Long, val shelfDays: Int)

/**
 * Un producto traído de la báscula. [productId]: el de Vitrina con el mismo número (null = se crea, sin contar existencia).
 * [setPrice], [setName], [setDays]: se toma eso de la báscula. [noStock]: el de Vitrina deja de contar existencia (no tenía).
 * [setCode]: se unió ("¿Es el mismo producto?" → "Sí, unir"): el de Vitrina toma el número de la báscula.
 */
@Serializable
data class ScaleImportItem(
    val code: String, val name: String, val price: Long, val shelfDays: Int, val productId: Long? = null, val setPrice: Boolean = false,
    val setName: Boolean = false, val setDays: Boolean = false, val noStock: Boolean = false, val setCode: Boolean = false,
)
