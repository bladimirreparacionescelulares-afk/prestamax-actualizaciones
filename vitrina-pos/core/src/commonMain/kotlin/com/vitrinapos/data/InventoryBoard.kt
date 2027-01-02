package com.vitrinapos.data

import com.vitrinapos.db.Category
import com.vitrinapos.db.Product

/**
 * Inventario (maqueta aprobada maq-modulos): cuánto vale lo que tienes a costo y a precio, la ganancia esperada, las
 * unidades; lo que hay que revisar (bajo mínimo, en negativo, no se mueven) y el valor por categoría.
 */
object InventoryBoard {
    data class Summary(val cost: Long, val price: Long, val units: Double, val products: Int) {
        val profit get() = price - cost
        /** La ganancia sobre el costo (en %), o null sin costo. */
        val pct: Int? get() = if (cost <= 0) null else kotlin.math.round(profit * 100.0 / cost).toInt()
    }

    /** Solo lo que se controla; lo negativo no suma (no se puede vender lo que no hay). */
    fun summary(tracked: List<Product>): Summary {
        val pos = tracked.filter { it.stock > 0 }
        return Summary(pos.sumOf { kotlin.math.round(it.stock * it.cost).toLong() }, pos.sumOf { kotlin.math.round(it.stock * it.price).toLong() },
            pos.sumOf { it.stock }, pos.size)
    }

    /** Bajo mínimo, igual que antes: lo que queda está en su mínimo o por debajo (sin contar lo negativo). */
    fun low(tracked: List<Product>) = tracked.filter { it.stock >= 0 && it.stock <= it.minStock }.sortedBy { it.stock }

    fun negative(tracked: List<Product>) = tracked.filter { it.stock < 0 }.sortedBy { it.stock }

    enum class Review(val label: String) { LOW("Bajo mínimo"), NEGATIVE("En negativo"), STALE("No se mueven") }

    /** El valor a costo por categoría, de la que más vale a la que menos (las chiquitas juntas en "Otras"). */
    fun byCategory(tracked: List<Product>, categories: List<Category>, max: Int = 6): List<Pair<String, Long>> {
        val names = categories.associate { it.id to it.name }
        val rows = tracked.filter { it.stock > 0 }.groupBy { it.categoryId?.let(names::get) ?: "Sin categoría" }
            .map { (k, v) -> k to v.sumOf { kotlin.math.round(it.stock * it.cost).toLong() } }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (rows.size <= max) return rows
        return rows.take(max - 1) + ("Otras" to rows.drop(max - 1).sumOf { it.second })
    }
}
