package com.vitrinapos.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.jdbc.ConnectionManager.Transaction
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

/**
 * SQLite para computadora y servidor con conexiones reutilizables (2.7e).
 *
 * El controlador de SQLDelight abre una conexión nueva para cada consulta hecha fuera de una transacción y la cierra al
 * terminar: casi 1 ms por consulta (más en Windows), y cada pantalla que se actualiza hace varias. Aquí las conexiones se
 * prestan y se devuelven a un grupo pequeño. Cada hilo usa una sola conexión mientras dura su consulta o su transacción,
 * igual que antes, así que el comportamiento (transacciones, espera por bloqueo, WAL) no cambia.
 */
class PooledSqliteDriver(private val url: String, private val properties: Properties = Properties(), private val maxIdle: Int = 4) : JdbcDriver() {
    private class Held(val conn: Connection, var depth: Int)

    private val held = ThreadLocal<Held?>()
    private val transactions = ThreadLocal<Transaction?>()
    private val idle = ArrayDeque<Connection>()
    private val all = HashSet<Connection>()
    private val listeners = LinkedHashMap<String, MutableSet<Query.Listener>>()
    @Volatile private var closed = false

    /**
     * Después de cerrar, una consulta que llegue tarde (una pantalla que todavía se dibuja, un aviso de cambios) no falla:
     * usa una conexión de un solo uso que se cierra al devolverla, como hacía el controlador de SQLDelight.
     */
    private fun borrow(): Connection = synchronized(idle) {
        idle.removeLastOrNull() ?: DriverManager.getConnection(url, properties).also { all += it }
    }

    private fun giveBack(c: Connection) = synchronized(idle) {
        if (closed || idle.size >= maxIdle || runCatching { !c.autoCommit }.getOrDefault(true)) { all -= c; runCatching { c.close() } }
        else idle.addLast(c)
    }

    private fun release() {
        val h = held.get() ?: return
        h.depth--
        if (h.depth <= 0 && transactions.get() == null) { held.remove(); giveBack(h.conn) }
    }

    override fun getConnection(): Connection {
        held.get()?.let { it.depth++; return it.conn }
        return borrow().also { held.set(Held(it, 1)) }
    }

    override fun closeConnection(connection: Connection) = release()

    override var transaction: Transaction?
        get() = transactions.get()
        set(value) {
            val wasIn = transactions.get() != null
            transactions.set(value)
            // Terminó la transacción de afuera: su conexión vuelve al grupo (newTransaction la pidió con getConnection).
            if (wasIn && value == null) release()
        }

    override fun Connection.beginTransaction() = prepareStatement("BEGIN TRANSACTION").use { it.execute(); Unit }
    override fun Connection.endTransaction() = prepareStatement("END TRANSACTION").use { it.execute(); Unit }
    override fun Connection.rollbackTransaction() = prepareStatement("ROLLBACK TRANSACTION").use { it.execute(); Unit }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        synchronized(listeners) { queryKeys.forEach { listeners.getOrPut(it) { LinkedHashSet() }.add(listener) } }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        synchronized(listeners) { queryKeys.forEach { listeners[it]?.remove(listener) } }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        val list = LinkedHashSet<Query.Listener>()
        synchronized(listeners) { queryKeys.forEach { k -> listeners[k]?.let { list.addAll(it) } } }
        list.forEach { it.queryResultsChanged() }
    }

    /** Cierra las conexiones libres; las que están en uso en otro hilo se cierran cuando terminen (no se corta una consulta a medias). */
    override fun close() {
        synchronized(idle) {
            closed = true
            idle.forEach { all -= it; runCatching { it.close() } }
            idle.clear()
        }
        // Si este mismo hilo tenía una conexión prestada, se cierra ya.
        held.get()?.let { h -> held.remove(); synchronized(idle) { all -= h.conn }; runCatching { h.conn.close() } }
    }

    /** Conexiones abiertas (para las pruebas). */
    fun openConnections(): Int = synchronized(idle) { all.size }

    companion object {
        /** Abre la base y la crea o la pone al día con [schema] (igual que el controlador de SQLDelight). */
        fun open(url: String, properties: Properties, schema: SqlSchema<QueryResult.Value<Unit>>): PooledSqliteDriver {
            val d = PooledSqliteDriver(url, properties)
            try {
                val version = d.executeQuery(null, "PRAGMA user_version", { c -> QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L) }, 0).value
                if (version == 0L) {
                    schema.create(d).value
                    d.execute(null, "PRAGMA user_version = ${schema.version}", 0)
                } else if (version < schema.version) {
                    schema.migrate(d, version, schema.version).value
                    d.execute(null, "PRAGMA user_version = ${schema.version}", 0)
                }
            } catch (e: Throwable) {
                d.close(); throw e
            }
            return d
        }
    }
}

/** Abre un SQLite de computadora/servidor con conexiones reutilizables. */
fun pooledSqlite(url: String, properties: Properties, schema: SqlSchema<QueryResult.Value<Unit>>): SqlDriver = PooledSqliteDriver.open(url, properties, schema)
