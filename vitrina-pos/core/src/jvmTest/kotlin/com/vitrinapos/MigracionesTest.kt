package com.vitrinapos

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import com.vitrinapos.data.PooledSqliteDriver
import com.vitrinapos.db.VitrinaDb
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Actualizar la base al abrir: cada paso es todo o nada, y un paso que quedó a medias (versiones viejas) no la deja sin abrir. */
class MigracionesTest {
    private val props = Properties().apply { put("journal_mode", "WAL"); put("busy_timeout", "8000") }
    private fun tempDb(): File = Files.createTempDirectory("migra").resolve("t.db").toFile()
    private fun url(f: File) = "jdbc:sqlite:${f.path}"

    private fun sql(f: File, vararg statements: String) =
        DriverManager.getConnection(url(f)).use { c -> c.createStatement().use { st -> statements.forEach { st.execute(it) } } }

    private fun version(f: File): Long =
        DriverManager.getConnection(url(f)).use { c -> c.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { it.next(); it.getLong(1) } } }

    private fun columns(f: File, table: String): Set<String> =
        DriverManager.getConnection(url(f)).use { c ->
            c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { r -> buildSet { while (r.next()) add(r.getString("name")) } } }
        }

    @Test
    fun pasoHechoAMediasConLaBaseReal() {
        val f = tempDb()
        PooledSqliteDriver.open(url(f), props, VitrinaDb.Schema).close()
        val last = 49L
        // Como si el programa se hubiera cerrado a mitad del paso 49 (ITBIS por producto): la columna del producto
        // ya está, las de las ventas y cotizaciones faltan y la versión es la vieja (los pasos siguientes ya estaban).
        sql(f, "ALTER TABLE saleItem DROP COLUMN taxRate", "ALTER TABLE quoteItem DROP COLUMN taxRate", "PRAGMA user_version = $last")
        assertEquals(last, version(f))
        assertFalse("taxRate" in columns(f, "saleItem"))

        // Antes fallaba con "duplicate column name: taxRate" en cada inicio; ahora abre y completa lo que faltaba.
        val d = PooledSqliteDriver.open(url(f), props, VitrinaDb.Schema)
        VitrinaDb(d).settingQueries.selectAll().executeAsList()
        d.close()
        assertEquals(VitrinaDb.Schema.version, version(f))
        assertTrue(columns(f, "product").contains("taxRate"))
        assertTrue(columns(f, "saleItem").contains("taxRate"))
        assertTrue(columns(f, "quoteItem").contains("taxRate"))
    }

    /** Esquema pequeño: 1 -> 2 agrega b; 2 -> 3 agrega c y, si [fallar], luego da un error. */
    private class Esquema(private val fallar: Boolean) : SqlSchema<QueryResult.Value<Unit>> {
        override val version = 3L
        override fun create(driver: SqlDriver): QueryResult.Value<Unit> {
            driver.execute(null, "CREATE TABLE t(a INTEGER, b INTEGER, c INTEGER)", 0)
            return QueryResult.Value(Unit)
        }
        override fun migrate(driver: SqlDriver, oldVersion: Long, newVersion: Long, vararg callbacks: AfterVersion): QueryResult.Value<Unit> {
            if (oldVersion <= 1 && newVersion > 1) driver.execute(null, "ALTER TABLE t ADD COLUMN b INTEGER", 0)
            if (oldVersion <= 2 && newVersion > 2) {
                driver.execute(null, "ALTER TABLE t ADD COLUMN c INTEGER", 0)
                if (fallar) driver.execute(null, "ESTO NO ES SQL", 0)
            }
            return QueryResult.Value(Unit)
        }
    }

    @Test
    fun cadaPasoEsTodoONada() {
        val f = tempDb()
        sql(f, "CREATE TABLE t(a INTEGER)", "PRAGMA user_version = 1")
        // El paso 2 -> 3 falla a la mitad: el paso 1 -> 2 queda guardado y del 2 -> 3 no queda nada.
        assertFailsWith<Exception> { PooledSqliteDriver.open(url(f), props, Esquema(fallar = true)) }
        assertEquals(2, version(f))
        assertEquals(setOf("a", "b"), columns(f, "t"))
        // Al arreglarlo (la versión siguiente de la app), abre sin problema.
        PooledSqliteDriver.open(url(f), props, Esquema(fallar = false)).close()
        assertEquals(3, version(f))
        assertEquals(setOf("a", "b", "c"), columns(f, "t"))
    }

    @Test
    fun otroErrorNoSeEsconde() {
        val f = tempDb()
        sql(f, "CREATE TABLE t(a INTEGER, b INTEGER, c INTEGER)", "PRAGMA user_version = 2")
        // "c" ya existe (se pasa por alto) pero el paso además falla por otra razón: eso no se esconde ni se da por hecho.
        val e = assertFailsWith<Exception> { PooledSqliteDriver.open(url(f), props, Esquema(fallar = true)) }
        assertFalse(e.message.orEmpty().contains("duplicate", ignoreCase = true), e.message)
        assertEquals(2, version(f))
    }

    @Test
    fun baseNuevaSeCreaEnUnaTransaccion() {
        val f = tempDb()
        PooledSqliteDriver.open(url(f), props, Esquema(fallar = false)).close()
        assertEquals(3, version(f))
        // Volver a abrir no intenta crearla otra vez.
        PooledSqliteDriver.open(url(f), props, Esquema(fallar = false)).close()
        assertEquals(setOf("a", "b", "c"), columns(f, "t"))
    }
}
