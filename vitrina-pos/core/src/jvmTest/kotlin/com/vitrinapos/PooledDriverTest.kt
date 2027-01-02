package com.vitrinapos

import com.vitrinapos.data.PooledSqliteDriver
import com.vitrinapos.data.Repository
import com.vitrinapos.db.VitrinaDb
import java.nio.file.Files
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 2.7e: conexiones reutilizables. Igual de correcto que antes (transacciones, varios hilos) y mucho más rápido. */
class PooledDriverTest {
    private fun driver(): PooledSqliteDriver {
        val f = Files.createTempDirectory("pool").resolve("t.db").toFile()
        return PooledSqliteDriver.open("jdbc:sqlite:${f.path}", Properties().apply { put("journal_mode", "WAL"); put("busy_timeout", "8000") }, VitrinaDb.Schema)
    }

    @Test
    fun transaccionesYVariosHilos() {
        val d = driver()
        val db = VitrinaDb(d)
        // Lo que se deshace no queda.
        assertFailsWith<IllegalStateException> {
            db.transaction { db.categoryQueries.insert("Fallida", 0); error("falla") }
        }
        assertEquals(0, db.categoryQueries.selectAll().executeAsList().size)
        // 8 hilos escriben y leen a la vez: todo queda y no se abren conexiones sin control.
        val pool = Executors.newFixedThreadPool(8)
        val go = CountDownLatch(1)
        val jobs = (1..8).map { t ->
            pool.submit {
                go.await()
                repeat(50) { i ->
                    db.transaction { db.categoryQueries.insert("C$t-$i", 0); db.categoryQueries.selectAll().executeAsList() }
                    db.categoryQueries.selectAll().executeAsList()
                }
            }
        }
        go.countDown(); jobs.forEach { it.get() }; pool.shutdown()
        assertEquals(400, db.categoryQueries.selectAll().executeAsList().size)
        assertTrue(d.openConnections() <= 8, "conexiones abiertas: ${d.openConnections()}")
        // Una transacción dentro de otra usa la misma conexión y se confirma una sola vez.
        db.transaction { db.categoryQueries.insert("A", 0); db.transaction { db.categoryQueries.insert("B", 0) } }
        assertEquals(402, db.categoryQueries.selectAll().executeAsList().size)
        d.close()
        // Una consulta que llega después de cerrar no falla (una pantalla que todavía se dibuja) y no deja conexiones abiertas.
        assertEquals(402, db.categoryQueries.selectAll().executeAsList().size)
        assertEquals(0, d.openConnections())
    }

    @Test
    fun consultaRapida() {
        val repo = Repository(ServerLikePlatform(Files.createTempDirectory("rapida").toFile()))
        repeat(300) { repo.db.settingQueries.selectAll().executeAsList() }
        val t = System.nanoTime()
        repeat(2000) { repo.db.settingQueries.selectAll().executeAsList() }
        val us = (System.nanoTime() - t) / 2000 / 1000
        println("[carga] una consulta fuera de transacción: $us µs (antes ~800 µs)")
        assertTrue(us < 300, "una consulta tarda $us µs")
        repo.close()
    }
}
