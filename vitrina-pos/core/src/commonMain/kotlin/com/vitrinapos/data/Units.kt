package com.vitrinapos.data

/**
 * "¿Cómo lo vendes?": las unidades del producto, agrupadas como se entienden en un colmado o una ferretería.
 * Se guarda el código corto (und, lb, funda, galón…); en pantalla sale el nombre (Unidad, Libra, Funda, Galón…).
 * Una unidad escrita a mano ("bulto") se guarda tal cual y se ve tal cual.
 */
object Units {
    data class Option(val code: String, val label: String)
    data class Group(val title: String, val options: List<Option>)

    val groups: List<Group> = listOf(
        Group("Por unidad", listOf(
            Option("und", "Unidad"), Option("funda", "Funda"), Option("paquete", "Paquete"), Option("caja", "Caja"),
            Option("docena", "Docena"), Option("sobre", "Sobre"), Option("cajetilla", "Cajetilla"), Option("botella", "Botella"),
            Option("lata", "Lata"), Option("rollo", "Rollo"), Option("saco", "Saco"), Option("par", "Par"),
        )),
        Group("Por peso (báscula)", listOf(Option("lb", "Libra"), Option("oz", "Onza"), Option("kg", "Kilo"))),
        Group("Por medida", listOf(Option("galón", "Galón"), Option("litro", "Litro"), Option("m", "Metro"), Option("pie", "Pie"), Option("yarda", "Yarda"))),
        Group("Otros", listOf(Option("servicio", "Servicio"))),
    )

    val all: List<Option> = groups.flatMap { it.options }

    /** Las que se cuentan enteras (no llevan decimales): las del grupo "Por unidad" y el servicio. */
    val countCodes: Set<String> = (groups[0].options + groups[3].options).map { it.code }.toSet()

    /** Otras formas de escribir la misma unidad (lo que llega de un Excel, de una plantilla o del catálogo). */
    private val aliases = mapOf(
        "unidad" to "und", "unidades" to "und", "u" to "und", "un" to "und", "und." to "und", "pza" to "und", "pieza" to "und",
        "unid" to "und", "unids" to "und", "unds" to "und", "uds" to "und", "ud" to "und", "unidad(es)" to "und", "c/u" to "und", "piezas" to "und",
        "paq" to "paquete", "pqt" to "paquete", "paqt" to "paquete", "doc" to "docena", "bot" to "botella",
        "fundas" to "funda", "paquetes" to "paquete", "pqte" to "paquete", "cajas" to "caja", "docenas" to "docena", "dz" to "docena",
        "sobres" to "sobre", "cajetillas" to "cajetilla", "botellas" to "botella", "latas" to "lata", "rollos" to "rollo", "sacos" to "saco",
        "pares" to "par", "galon" to "galón", "galones" to "galón", "gal" to "galón", "litros" to "litro", "lt" to "litro", "l" to "litro",
        "metro" to "m", "metros" to "m", "mt" to "m", "pies" to "pie", "yardas" to "yarda", "yd" to "yarda", "servicios" to "servicio",
    )

    /** El código que se guarda: "Libras" → lb, "galon" → galón, "Unidad" → und. Lo que no se conoce queda en minúsculas. */
    fun code(raw: String): String {
        val t = raw.trim().lowercase()
        if (t.isEmpty()) return "und"
        val w = Scale.norm(t)
        if (Scale.isWeight(w)) return w
        return aliases[t] ?: aliases[t.trimEnd('.')] ?: t
    }

    /** Lo que se ve: "Unidad", "Libra", "Funda"… Una unidad propia ("bulto") sale con su primera letra en mayúscula. */
    fun label(unit: String): String {
        val c = code(unit)
        return all.firstOrNull { it.code == c }?.label ?: unit.trim().replaceFirstChar { it.uppercase() }
    }

    /** Si está en la lista de "¿Cómo lo vendes?" (si no, es una unidad escrita a mano). */
    fun known(unit: String): Boolean = all.any { it.code == code(unit) }

    /** El grupo de la unidad ("Por peso (báscula)"…); null si es una unidad escrita a mano. */
    fun groupOf(unit: String): Group? = code(unit).let { c -> groups.firstOrNull { g -> g.options.any { it.code == c } } }

    /** Del grupo "Por medida": galón, litro, metro, pie o yarda. */
    fun isMeasure(unit: String): Boolean = code(unit).let { c -> groups[2].options.any { it.code == c } }

    /** Se cuenta entera: "und", funda, caja, docena… (los pesos y las medidas aceptan 1.5). */
    fun isCount(unit: String): Boolean = code(unit) in countCodes

    /** "20 unidades", "1 libra", "3 fundas", "2 galones": la cantidad con el nombre de la unidad. */
    fun count(n: Double, unit: String): String = "${n.fmtQty()} " + word(label(unit).lowercase(), n)

    /** El nombre en singular o plural ("funda" → "fundas", "galón" → "galones", "par" → "pares"). */
    fun word(w: String, n: Double): String {
        if (w.isBlank() || n == 1.0) return w
        val last = w.split(' ').last()
        val plural = when {
            last.endsWith("s") || last.endsWith("x") -> last
            last.endsWith("ón") -> last.dropLast(2) + "ones"
            last.last() in "aeiouáéíóú" -> last + "s"
            last.endsWith("z") -> last.dropLast(1) + "ces"
            else -> last + "es"
        }
        return w.dropLast(last.length) + plural
    }
}

/** Buscar en una lista corta (categorías) sin importar tildes ni mayúsculas, y saber si lo escrito ya existe. */
object PickSearch {
    fun fold(s: String): String = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    /** Las que tienen lo escrito: primero las que empiezan así, luego las que lo tienen en medio. Sin escribir, todas. */
    fun <T> filter(items: List<T>, query: String, name: (T) -> String): List<T> {
        val q = fold(query)
        if (q.isEmpty()) return items
        val hits = items.filter { fold(name(it)).contains(q) }
        return hits.filter { fold(name(it)).startsWith(q) } + hits.filterNot { fold(name(it)).startsWith(q) }
    }

    /** Lo escrito no es igual a ninguna (sin contar tildes, mayúsculas ni espacios de más): se ofrece crearla. */
    fun canCreate(names: List<String>, query: String): Boolean = fold(query).let { q -> q.isNotEmpty() && names.none { fold(it) == q } }
}

/**
 * "20*" en el buscador de Vender: el próximo producto que se escanee o se toque entra 20 veces.
 * Sirve "20*", "20 *", "20×" y "20x" (seguido de un espacio, del final o de un código de barras), antes del nombre o del código.
 */
object SellTimes {
    const val MAX = 9999

    /** [qty] = la cantidad (null si no vale; entonces [error] dice por qué); [rest] = lo que va después (el nombre o el código). */
    data class Parsed(val qty: Int?, val rest: String, val error: String?, val prefix: String)

    private val star = Regex("""^\s*(\d{1,6})\s*[*×]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    // Con la x hace falta un espacio, el final o un código (4 números o más): así "2x1" o "3x4" siguen siendo nombres.
    private val ex = Regex("""^\s*(\d{1,6})\s*[xX](?:\s+(.*)|(\d{4,}\S*)|\s*)$""", RegexOption.DOT_MATCHES_ALL)

    const val RANGE_ERROR = "La cantidad va de 1 a 9999"

    /** null = no empieza con una cantidad. */
    fun parse(text: String): Parsed? {
        val m = star.find(text)
        val (n, rest, end) = if (m != null) Triple(m.groupValues[1], m.groupValues[2], m.groups[2]?.range?.first ?: text.length)
        else ex.find(text)?.let { x ->
            val r = x.groupValues[2].ifEmpty { x.groupValues[3] }
            val at = x.groups[2]?.range?.first ?: x.groups[3]?.range?.first ?: text.length
            Triple(x.groupValues[1], r, at)
        } ?: return null
        val q = n.toIntOrNull()
        val prefix = text.substring(0, end.coerceIn(0, text.length))
        return if (q == null || q <= 0 || q > MAX) Parsed(null, rest.trim(), RANGE_ERROR, prefix) else Parsed(q, rest.trim(), null, prefix)
    }
}
