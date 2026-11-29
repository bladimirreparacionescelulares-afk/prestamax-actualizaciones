package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.db.VitrinaDb

/**
 * Catálogo en memoria (productos activos con la existencia de la sucursal del equipo) que se pone al día por partes (2.7e).
 *
 * Antes, cada venta volvía a leer todos los productos: con 50 mil eran 0,25 s de trabajo por venta. Ahora se leen solo los
 * que cambiaron, según el registro de cambios (changeLog) desde la última vez y las claves que se anotan antes de vaciarlo
 * ([keysToClear]). Si algo no se puede explicar (producto nuevo, borrado o renombrado, muchos cambios, otra sucursal), se
 * vuelve a leer todo, como antes: el resultado siempre es el mismo que una lectura completa.
 */
internal class Catalog(private val db: VitrinaDb) {
    private var list: List<Product> = emptyList()
    private val index = HashMap<Long, Int>()
    /** Producto tal cual está en la base (en stock, el total del negocio). */
    private val raw = HashMap<Long, Product>()
    /** Existencia por producto y sucursal (solo los que tienen filas de sucursal). */
    private val rows = HashMap<Long, HashMap<Long, Double>>()
    private var branch = -1L
    private var cursor = 0L
    private val cleared = LinkedHashSet<Pair<String, String>>()
    private var needFull = true

    /** Cuántas veces se leyó todo el catálogo (para las pruebas). */
    @Volatile var fullLoads = 0
        private set

    /**
     * Antes de vaciar el registro de cambios (dentro de la misma transacción): las claves de productos y existencias que
     * hay en él. null = demasiadas (se leerá todo). Se entregan con [cleared] cuando la transacción ya se confirmó.
     */
    @Synchronized fun keysToClear(): List<Pair<String, String>>? {
        val keys = db.syncQueries.catalogChanges(cursor, LIMIT + 1).executeAsList()
        return if (keys.size > LIMIT) null else keys.map { it.tbl to it.rowKey }
    }

    @Synchronized fun cleared(keys: List<Pair<String, String>>?) { if (keys == null) needFull = true else cleared += keys }

    /** Se borraron los datos (otro principal, restaurar): la próxima vez se lee todo. */
    @Synchronized fun invalidate() { needFull = true }

    @Synchronized fun refresh(branchId: Long): List<Product> {
        if (needFull || branchId != branch) return full(branchId)
        return db.transactionWithResult {
            val max = db.syncQueries.maxSeq().executeAsOne()
            val changes = (if (max > cursor) db.syncQueries.catalogChanges(cursor, LIMIT + 1).executeAsList().map { it.tbl to it.rowKey } else emptyList()) + cleared
            if (changes.size > LIMIT) return@transactionWithResult full(branchId)
            val touched = HashSet<Long>()
            for ((tbl, key) in changes) {
                if (tbl == "product") {
                    val id = key.toLongOrNull() ?: return@transactionWithResult full(branchId)
                    val p = db.productQueries.selectById(id).executeAsOneOrNull()
                    val old = raw[id]
                    // Nuevo, borrado, desactivado o renombrado: cambia el orden de la lista → se lee todo.
                    if (p == null || p.active != 1L || old == null || old.name != p.name) return@transactionWithResult full(branchId)
                    raw[id] = p; touched += id
                } else {
                    val pid = key.substringBefore(':').toLongOrNull() ?: return@transactionWithResult full(branchId)
                    val b = key.substringAfter(':').toLongOrNull() ?: return@transactionWithResult full(branchId)
                    val r = db.branchQueries.stockByKey(key).executeAsOneOrNull()
                    if (r == null) rows[pid]?.remove(b)?.also { if (rows[pid]!!.isEmpty()) rows.remove(pid) }
                    else rows.getOrPut(pid) { HashMap() }[b] = r.qty
                    // Existencia de un producto que no está en la lista (inactivo): no cambia nada visible.
                    if (pid in index) touched += pid
                }
            }
            cursor = maxOf(cursor, max)
            cleared.clear()
            if (touched.isEmpty()) return@transactionWithResult list
            val next = list.toMutableList()
            for (id in touched) { val i = index[id] ?: continue; next[i] = atBranch(raw.getValue(id)) }
            list = next
            list
        }
    }

    private fun full(branchId: Long): List<Product> = db.transactionWithResult {
        fullLoads++
        cursor = db.syncQueries.maxSeq().executeAsOne()
        val ps = db.productQueries.selectActive().executeAsList()
        raw.clear(); rows.clear(); index.clear(); cleared.clear()
        for (r in db.branchQueries.stockAll().executeAsList()) rows.getOrPut(r.productId) { HashMap() }[r.branchId] = r.qty
        branch = branchId
        list = ps.mapIndexed { i, p -> raw[p.id] = p; index[p.id] = i; atBranch(p) }
        needFull = false
        list
    }

    /** La existencia de la sucursal (sin filas de sucursal, todo es de la Principal). */
    private fun atBranch(p: Product): Product {
        val r = rows[p.id]
        val q = r?.get(branch) ?: if (r == null && branch == MAIN_BRANCH) p.stock else 0.0
        return if (q == p.stock) p else p.copy(stock = q)
    }

    private companion object { const val LIMIT = 2_000L }
}
