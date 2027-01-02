package com.vitrinapos.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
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

    /** Versión guardada en la base (PRAGMA user_version). */
    private fun userVersion(): Long =
        executeQuery(null, "PRAGMA user_version", { c -> QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L) }, 0).value

    /**
     * Hace [block] en una sola transacción (BEGIN IMMEDIATE … COMMIT) sobre una conexión fija: si algo falla o el
     * programa se cae a medias, no queda nada hecho. SQLite deshace también los CREATE y ALTER.
     */
    private fun <T> inTransaction(block: () -> T): T {
        val conn = getConnection() // queda prestada a este hilo hasta el final: todo va por la misma conexión
        try {
            conn.createStatement().use { it.execute("BEGIN IMMEDIATE") }
            try {
                val r = block()
                conn.createStatement().use { it.execute("COMMIT") }
                return r
            } catch (e: Throwable) {
                runCatching { conn.createStatement().use { it.execute("ROLLBACK") } }
                throw e
            }
        } finally {
            closeConnection(conn)
        }
    }

    /**
     * Pasa la base de [from] a [from] + 1 junto con su número de versión, todo o nada. Si otro programa ya la
     * actualizó mientras se esperaba el turno, no se repite.
     */
    private fun migrateStep(schema: SqlSchema<QueryResult.Value<Unit>>, from: Long) {
        fun step(driver: SqlDriver) = inTransaction {
            if (userVersion() == from) {
                schema.migrate(driver, from, from + 1).value
                execute(null, "PRAGMA user_version = ${from + 1}", 0)
            }
        }
        try {
            step(this)
        } catch (e: Throwable) {
            // Versiones anteriores no usaban transacción: si el programa se cerró a mitad de un paso, la columna o la
            // tabla ya existe pero el número de versión quedó viejo. Se completa lo que falta en vez de no abrir nunca más.
            if (!alreadyApplied(e)) throw e
            val skipped = ArrayList<String>()
            step(Tolerant(this, skipped))
            System.err.println("[base] el paso $from -> ${from + 1} ya estaba hecho en parte; se completó lo que faltaba. Ya existían: " +
                skipped.joinToString(" | ") { it.lineSequence().first().take(120) })
        }
    }

    /** Pasa por alto solo "esa columna/tabla/índice ya existe"; cualquier otro error sigue fallando. */
    private class Tolerant(private val d: SqlDriver, private val skipped: MutableList<String>) : SqlDriver by d {
        override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> =
            try {
                d.execute(identifier, sql, parameters, binders)
            } catch (e: Exception) {
                if (!alreadyApplied(e)) throw e
                skipped += sql.trim()
                QueryResult.Value(0L)
            }
    }

    companion object {
        /** El error dice que lo que se quería crear ya está (paso de actualización hecho a medias antes). */
        internal fun alreadyApplied(e: Throwable): Boolean =
            generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(8).any { t ->
                val m = t.message.orEmpty().lowercase()
                "duplicate column name" in m || "already exists" in m
            }

        /** Abre la base y la crea o la pone al día con [schema], cada paso en su propia transacción. */
        fun open(url: String, properties: Properties, schema: SqlSchema<QueryResult.Value<Unit>>): PooledSqliteDriver {
            val d = PooledSqliteDriver(url, properties)
            try {
                val version = d.userVersion()
                if (version == 0L) {
                    d.inTransaction {
                        if (d.userVersion() == 0L) {
                            schema.create(d).value
                            d.execute(null, "PRAGMA user_version = ${schema.version}", 0)
                        }
                    }
                } else if (version < schema.version) {
                    for (v in version until schema.version) d.migrateStep(schema, v)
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
