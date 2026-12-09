package com.vitrinapos.data

import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.net.Change
import com.vitrinapos.net.HistoryQuery
import com.vitrinapos.net.RowCodec
import app.cash.sqldelight.db.SqlDriver
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Historial reciente en los equipos (2.7f · B3).
 *
 * Los equipos conectados (a la nube o a un principal) guardan los últimos [DAYS] días de ventas, kárdex, actividad y
 * devoluciones; lo anterior se queda en la nube y se trae al abrirlo. Las ventas a crédito con saldo pendiente se
 * guardan siempre (son las cuentas por cobrar). El principal y la nube guardan todo.
 *
 * - [skip]: en la primera descarga de un equipo nuevo, el historial viejo no viaja. Después viajan todos los cambios,
 *   así una venta vieja que el equipo tenga nunca se queda desactualizada.
 * - [prune]: cada día, el equipo borra de su copia lo que pasó de los [DAYS] días.
 */
object History {
    const val DAYS = 90
    fun cutoff(now: Long = Time.now()) = now - DAYS * 86_400_000L

    /** e-CF que ya no cambian (la DGII los aceptó): se pueden dejar en la nube. */
    private val FINAL_ECF = setOf(EcfStatus.ACCEPTED, EcfStatus.CONDITIONAL)

    /** Decide, para la primera descarga, qué filas del historial viejo no se envían. Guarda lo ya consultado. */
    class Filter(private val db: VitrinaDb, private val cutoff: Long = cutoff()) {
        private val oldSale = HashMap<Long, Boolean>()
        private val oldReturn = HashMap<Long, Boolean>()

        private fun isOldSale(id: Long) = oldSale.getOrPut(id) {
            db.saleQueries.selectById(id).executeAsOneOrNull()?.let { it.createdAt < cutoff && it.balance == 0L && it.id > 0 } ?: false
        }

        private fun isOldReturn(id: Long) = oldReturn.getOrPut(id) {
            db.inventoryQueries.returnById(id).executeAsOneOrNull()?.let { it.createdAt < cutoff } ?: false
        }

        fun skip(table: String, row: JsonObject?): Boolean {
            if (row == null) return false
            fun l(k: String) = row[k]?.jsonPrimitive?.longOrNull
            fun s(k: String) = row[k]?.jsonPrimitive?.content
            val old = (l("createdAt") ?: Long.MAX_VALUE) < cutoff
            return when (table) {
                "sale" -> old && (l("balance") ?: 0L) == 0L
                "saleItem", "salePay" -> l("saleId")?.let(::isOldSale) == true
                "ecfDoc" -> l("saleId")?.let(::isOldSale) == true && s("status") in FINAL_ECF
                "stockMove", "auditLog", "saleReturn" -> old
                "saleReturnItem" -> l("returnId")?.let(::isOldReturn) == true
                else -> false
            }
        }
    }

    /**
     * Borra del equipo el historial que pasó de los [DAYS] días (nunca lo pendiente: ventas sin enviar, saldos por cobrar,
     * e-CF sin respuesta). Devuelve cuántas ventas quitó.
     */
    fun prune(driver: SqlDriver, cutoff: Long = cutoff()): Long {
        val finals = FINAL_ECF.joinToString(",") { "'$it'" }
        val oldSales = "SELECT id FROM sale WHERE createdAt < $cutoff AND balance = 0 AND id > 0"
        // Primero los e-CF ya aceptados de esas ventas; una venta que todavía tenga un e-CF sin respuesta se queda.
        driver.execute(null, "DELETE FROM ecfDoc WHERE saleId IN ($oldSales) AND status IN ($finals)", 0)
        val deletable = "$oldSales AND id NOT IN (SELECT saleId FROM ecfDoc WHERE saleId IS NOT NULL)"
        val sales = driver.executeQuery(null, "SELECT COUNT(*) FROM ($deletable)",
            { c -> app.cash.sqldelight.db.QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L) }, 0).value
        listOf(
            "DELETE FROM saleItem WHERE saleId IN ($deletable)",
            "DELETE FROM salePay WHERE saleId IN ($deletable)",
            "DELETE FROM sale WHERE id IN ($deletable)",
            "DELETE FROM saleReturnItem WHERE returnId IN (SELECT id FROM saleReturn WHERE createdAt < $cutoff AND id > 0)",
            "DELETE FROM saleReturn WHERE createdAt < $cutoff AND id > 0",
            "DELETE FROM stockMove WHERE createdAt < $cutoff AND id > 0",
            "DELETE FROM auditLog WHERE createdAt < $cutoff",
        ).forEach { driver.execute(null, it, 0) }
        return sales
    }

    /** Lo que la nube (o el principal) devuelve cuando un equipo pide ventas viejas: cada venta con lo suyo. */
    fun rows(db: VitrinaDb, driver: SqlDriver, q: HistoryQuery): List<Change> {
        val limit = q.limit.coerceIn(1, 500).toLong()
        val sales = when {
            q.saleId != null -> listOfNotNull(db.saleQueries.selectById(q.saleId).executeAsOneOrNull())
            q.number != null -> listOfNotNull(db.saleQueries.selectByNumber(q.number).executeAsOneOrNull())
            q.clientId != null -> db.saleQueries.olderOfClient(q.clientId, q.before ?: Long.MAX_VALUE, limit).executeAsList()
            else -> db.saleQueries.olderThan(q.before ?: Long.MAX_VALUE, limit).executeAsList()
        }
        val out = ArrayList<Change>()
        fun add(table: String, key: Any) { RowCodec.read(driver, table, key.toString())?.let { out += Change(table, key.toString(), it) } }
        for (s in sales) {
            add("sale", s.id)
            db.saleQueries.itemsBySale(s.id).executeAsList().forEach { add("saleItem", it.id) }
            db.bankQueries.paysBySale(s.id).executeAsList().forEach { add("salePay", it.id) }
            db.fiscalQueries.docBySale(s.id).executeAsList().forEach { add("ecfDoc", it.id) }
            db.inventoryQueries.returnsBySale(s.id).executeAsList().forEach { add("saleReturn", it.id) }
            db.inventoryQueries.returnItemsBySale(s.id).executeAsList().forEach { add("saleReturnItem", it.id) }
        }
        return out
    }
}
