package com.vitrinapos.data

import com.vitrinapos.db.Product

/**
 * Importar productos que se venden por peso (de otro programa o de un Excel): la columna "Pesable" (S/N), el número de
 * báscula (PLU / tecla), las unidades como las guarda Vitrina ("LIBRA" → lb), los nombres que parecen por peso
 * ("Jamón picado x lb"), los códigos que parecen etiquetas de la báscula y los números libres para los que no traen.
 */
object ImportWeighed {
    /** El número de báscula va de 1 a 9999 (el PLU y la tecla de la báscula). */
    const val MIN_NUMBER = 1
    const val MAX_NUMBER = 9999

    private fun fold(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    private val yes = setOf("s", "si", "y", "yes", "x", "1", "true", "verdadero", "pesable", "p", "por peso", "peso", "pesado", "granel", "a granel", "✓", "✔")
    private val no = setOf("n", "no", "0", "false", "falso", "no pesable", "-")

    /** La columna "Se vende por peso": S/N, Sí/No, X, 1/0, true/false, "PESABLE" (o la unidad: "LB"). null = vacía o no se entiende. */
    fun parseYes(raw: String): Boolean? {
        val t = fold(raw).trimEnd('.')
        if (t.isEmpty()) return null
        if (t in yes || Scale.isWeight(t)) return true
        if (t in no) return false
        return null
    }

    /** "4", "0004", "4.0" (Excel) → 4. Lo que no es un número de 1 a 9999 no cuenta (vacío, 0, letras, un código de barras). */
    fun scaleNumber(raw: String): Int? {
        val t = raw.trim()
        val m = Regex("^(\\d{1,9})(?:[.,]0+)?$").find(t) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it in MIN_NUMBER..MAX_NUMBER }
    }

    /**
     * La unidad como la guarda Vitrina: "LIBRA", "Lbs", "lb." → lb; "KILOS" → kg; "Onza(s)" → oz; "UND", "UNIDAD" → und;
     * "FUNDA", "CAJA" → funda, caja. Vacía queda vacía (no cambia lo que había). Marcado por peso ([weighed]) sin unidad de
     * peso: la de la columna "pesable" si es una ("LB") o la elegida ([weightUnit]).
     */
    fun unitFor(rawUnit: String, weighed: Boolean?, weighedCell: String, weightUnit: String): String {
        val u = rawUnit.trim().let { if (it.isEmpty()) "" else Units.code(it) }
        if (Scale.isWeight(u)) return Scale.norm(u)
        if (weighed == true) return if (Scale.isWeight(weighedCell)) Scale.norm(weighedCell) else Scale.norm(weightUnit).takeIf { Scale.isWeight(it) } ?: "lb"
        return u
    }

    private val unitWord = Regex("\\b(lbs?|libras?|kgs?|kilos?|kilogramos?|oz|onzas?)\\b")
    private val qtyBefore = Regex("\\d+(?:[.,/]\\d+)?\\s*$")
    private val granel = Regex("\\bgranel\\b")

    /**
     * ¿El nombre dice que se vende por peso? "Queso (libra)", "Jamón picado x lb", "Salami lb", "Ajo por libra", "Arroz
     * granel", "Pollo (kg)", "Carne por kilo". No: "Azúcar 2 lb" o "Café 1 lb" (es el tamaño del paquete), "Libro",
     * "Albóndiga", "Kilómetro". Sin mayúsculas ni tildes.
     */
    fun nameHint(name: String): Boolean {
        val n = fold(name)
        if (n.isEmpty()) return false
        if (granel.containsMatchIn(n)) return true
        return unitWord.findAll(n).any { m -> !qtyBefore.containsMatchIn(n.substring(0, m.range.first)) }
    }

    /** ¿Este código se confunde con una etiqueta de la báscula? 13 números que empiezan con uno de los prefijos de la báscula (20 a 29). */
    fun scaleLike(code: String, prefixes: List<String>): Boolean {
        val c = code.trim()
        return c.length == 13 && c.all(Char::isDigit) && c.take(2) in prefixes
    }

    /**
     * Números libres para los [targets] que no tienen: los siguientes que no usa ningún producto de [all] (aunque esté
     * borrado), en orden por categoría y nombre (siempre igual). Devuelve id → número con los ceros del largo de la
     * etiqueta ([len], 4 a 6).
     */
    fun assignNumbers(targets: List<Product>, all: List<Product>, len: Int, category: (Product) -> String = { "" }): Map<Long, String> {
        val used = all.mapNotNull { it.scaleCode.trim().toIntOrNull()?.takeIf { n -> n > 0 } }.toMutableSet()
        val out = LinkedHashMap<Long, String>()
        var n = MIN_NUMBER
        for (p in targets.filter { it.scaleCode.isBlank() }.distinctBy { it.id }.sortedWith(compareBy<Product>({ fold(category(it)) }, { fold(it.name) }, { it.id }))) {
            while (n in used) n++
            if (n > MAX_NUMBER) break
            used += n
            out[p.id] = n.toString().padStart(len.coerceIn(4, 6), '0')
        }
        return out
    }

    /** "5, 6, 7…" o "5, 6 y 7": los números como se dicen (sin los ceros de adelante). */
    fun numbersText(codes: Collection<String>, max: Int = 3): String {
        val l = codes.map { it.trimStart('0').ifEmpty { "0" } }
        return when {
            l.isEmpty() -> ""
            l.size > max -> l.take(max).joinToString(", ") + "…"
            l.size == 1 -> l[0]
            else -> l.dropLast(1).joinToString(", ") + " y " + l.last()
        }
    }
}
