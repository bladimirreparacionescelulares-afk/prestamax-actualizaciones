package com.vitrinapos.data

import com.vitrinapos.db.Category
import com.vitrinapos.db.Product

/**
 * Categorías sin repetir (1.90). Dos categorías que se escriben igual sin mirar mayúsculas, tildes ni espacios
 * ("Víveres", "viveres ") son la misma: crear una que ya existe usa la que hay, y en Vender solo salen las que tienen
 * productos.
 */
object Categories {
    /** El nombre para comparar: sin tildes, en minúsculas y con un solo espacio. */
    fun key(name: String): String = java.text.Normalizer.normalize(name.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    /** La categoría que ya se llama así (la más vieja si hay varias), sin contar [exceptId]. */
    fun findSame(categories: List<Category>, name: String, exceptId: Long? = null): Category? {
        val k = key(name).ifEmpty { return null }
        return categories.filter { it.id != exceptId && key(it.name) == k }.minByOrNull { it.id }
    }

    /** Cada nombre con su categoría (la más vieja si hay repetidas), para buscar por nombre. */
    fun byKey(categories: List<Category>): MutableMap<String, Category> =
        categories.sortedBy { it.id }.reversed().associateByTo(HashMap()) { key(it.name) }

    /** Las que tienen al menos un producto activo (los chips de Vender). */
    fun withProducts(categories: List<Category>, products: List<Product>): List<Category> {
        val used = products.asSequence().filter { it.active == 1L }.mapNotNull { it.categoryId }.toSet()
        return categories.filter { it.id in used }
    }

    /**
     * Las repetidas que se pueden quitar sin perder nada: mismo nombre que otra, sin productos activos y sin un área
     * distinta de la que queda. De cada nombre queda una: la que tiene productos (la de más), o la que tiene área, o la
     * más vieja. Nunca se quita la única de un nombre.
     */
    fun emptyDuplicates(categories: List<Category>, products: List<Product>): List<Long> {
        val count = HashMap<Long, Int>()
        products.forEach { p -> if (p.active == 1L) p.categoryId?.let { count[it] = (count[it] ?: 0) + 1 } }
        return categories.filter { key(it.name).isNotEmpty() }.groupBy { key(it.name) }.values.filter { it.size > 1 }.flatMap { same ->
            val keep = same.sortedWith(compareByDescending<Category> { count[it.id] ?: 0 }.thenByDescending { it.areaId != null }.thenBy { it.id }).first()
            same.filter { it.id != keep.id && (count[it.id] ?: 0) == 0 && (it.areaId == null || it.areaId == keep.areaId) }.map { it.id }
        }.sorted()
    }
}
