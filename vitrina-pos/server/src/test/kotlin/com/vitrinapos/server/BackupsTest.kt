package com.vitrinapos.server

import com.vitrinapos.data.Op
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.toByteArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Copias de la 2.7a: sin duplicados, en caliente, cifradas, fuera del servidor, con rotación y restauración. */
class BackupsTest {
    /** Spaces simulado (S3 mínimo): guarda los archivos en memoria. */
    private class FakeS3 : AutoCloseable {
        val files = ConcurrentHashMap<String, ByteArray>()
        val port = ServerSocket(0).use { it.localPort }
        private val server = embeddedServer(Netty, port = port, host = "127.0.0.1") {
            routing {
                route("{...}") {
                    handle {
                        val path = call.request.path().removePrefix("/copias").removePrefix("/")
                        val q = call.request.queryParameters
                        when (call.request.httpMethod.value) {
                            "PUT" -> { files[java.net.URLDecoder.decode(path, "UTF-8")] = call.receiveChannel().toByteArray(); call.respond(HttpStatusCode.OK, "") }
                            "DELETE" -> { files.remove(java.net.URLDecoder.decode(path, "UTF-8")); call.respond(HttpStatusCode.NoContent, "") }
                            "GET", "HEAD" -> if (q["list-type"] == "2") {
                                val prefix = q["prefix"].orEmpty()
                                val items = files.filterKeys { it.startsWith(prefix) }.entries.joinToString("") { "<Contents><Key>${it.key}</Key><Size>${it.value.size}</Size></Contents>" }
                                call.respondText("<ListBucketResult><IsTruncated>false</IsTruncated>$items</ListBucketResult>", ContentType.Application.Xml)
                            } else {
                                val f = files[java.net.URLDecoder.decode(path, "UTF-8")]
                                if (f == null) call.respond(HttpStatusCode.NotFound, "") else call.respondBytes(f)
                            }
                            else -> call.respond(HttpStatusCode.MethodNotAllowed, "")
                        }
                    }
                }
            }
        }.start(wait = false)
        override fun close() { server.stop(100, 500) }
    }

    private val url = System.getenv("TEST_DATABASE_URL")

    @Test
    fun operacionRepetidaNoSeAplicaDosVeces() {
        val tenants = Tenants(Files.createTempDirectory("dup").toFile(), Secure.bytes(32))
        val repo = tenants.repo(1)
        val pool = Executors.newFixedThreadPool(8)
        val go = CountDownLatch(1)
        // Ocho envíos iguales al mismo tiempo (reintentos de un equipo con internet lento).
        val results = (1..8).map { pool.submit<String> { go.await(); repo.applyLocal(Op.SaveCategory(null, "Cables", 0xFF0E7C66), "María", "Caja 1", opId = "op-123").toString() } }
        go.countDown()
        val ids = results.map { it.get() }.toSet()
        pool.shutdown()
        assertEquals(1, ids.size, "todos reciben el mismo resultado")
        assertEquals(1, repo.db.categoryQueries.selectAll().executeAsList().count { it.name == "Cables" }, "se aplicó una sola vez")
        tenants.close()
    }

    @Test
    fun copiasFueraDelServidorYRestaurar() {
        val dataDir = Files.createTempDirectory("copias").toFile()
        val key = Secure.bytes(32)
        val tenants = Tenants(dataDir, Secure.bytes(32))
        tenants.onOpen = { _, _ -> }
        val repo = tenants.repo(7)
        repo.applyLocal(Op.SaveCategory(null, "Pantallas", 0xFF0E7C66), "María", "Caja 1")
        fun addDoc(encf: String) = synchronized(repo.writeLock) {
            repo.db.fiscalQueries.insertDoc(null, 32, encf, "ACCEPTED", "<ECF/>", "", "abc123", 1L, 100, "", "", "", "eq", "TEST", 1L, 1L)
        }
        addDoc("E320000000001")
        FakeS3().use { s3 ->
            val spaces = Spaces("llave", "secreto", "copias", "sfo3", "http://127.0.0.1:${s3.port}")
            val backups = Backups(dataDir, tenants, url ?: "jdbc:postgresql://127.0.0.1:1/x", key, spaces)
            assertTrue(backups.testCloud().contains("Spaces funciona"))
            val today = LocalDate.now(Tenants.ZONE)
            assertTrue(backups.runAll(listOf(7), today))
            val st = backups.state()
            val e = st.businesses["7"]!!
            assertTrue(e.ok && e.cloud && e.size > 0, "copia sana y fuera del servidor: $e")
            if (url != null) assertTrue(st.central!!.ok && st.central!!.cloud, "base central copiada: ${st.central}")
            // En Spaces va cifrada: no se lee el nombre de la categoría.
            val enc = s3.files["negocios/negocio-7/$today.db.gz.enc"]!!
            assertTrue(!String(enc, Charsets.ISO_8859_1).contains("Pantallas"))
            assertEquals(listOf(today.toString()), backups.list(7).cloud)

            // Después de la copia: se borra la categoría y se emite otro comprobante.
            val cat = repo.db.categoryQueries.selectAll().executeAsList().first { it.name == "Pantallas" }
            repo.applyLocal(Op.DeleteCategory(cat.id), "María", "Caja 1")
            addDoc("E320000000002")
            val epoch = repo.metaGet("epoch")

            // Se restaura desde Spaces (como si el servidor se hubiera perdido): vuelve la categoría y se conserva el comprobante posterior.
            File(dataDir, "respaldos/negocio-7/$today.db.gz").delete()
            val msg = backups.restore(7, today.toString(), fromCloud = true)
            assertTrue(msg.contains("1 comprobantes fiscales"), msg)
            val back = tenants.repo(7)
            assertTrue(back.db.categoryQueries.selectAll().executeAsList().any { it.name == "Pantallas" }, "volvió la categoría")
            assertTrue(back.db.fiscalQueries.docByEncf("E320000000002").executeAsOneOrNull() != null, "el e-CF posterior no se pierde")
            assertTrue(back.metaGet("epoch") != epoch, "los equipos vuelven a bajar todo")
            assertTrue(File(dataDir, "respaldos/negocio-7").listFiles()!!.any { it.name.startsWith("antes-de-restaurar-") }, "se guardó cómo estaba")
        }
        tenants.close()
    }

    /** La firma de los pedidos a Spaces es la de AWS Signature V4: se compara con el ejemplo oficial de AWS ("GET Bucket"). */
    @Test
    fun firmaComoLaDeAws() {
        val (signed, sig) = Spaces.signature(
            "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", "us-east-1", "20130524T000000Z", "GET", "/", "max-keys=2&prefix=J",
            "examplebucket.s3.amazonaws.com", "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        )
        assertEquals("host;x-amz-content-sha256;x-amz-date", signed)
        assertEquals("34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7", sig)
    }

    @Test
    fun cifradoYRotacion() {
        val tenants = Tenants(Files.createTempDirectory("cif").toFile(), Secure.bytes(32))
        val b = Backups(Files.createTempDirectory("cif2").toFile(), tenants, "jdbc:postgresql://127.0.0.1:1/x", Secure.bytes(32), null)
        val data = ByteArray(300_000) { (it % 251).toByte() }
        val out = ByteArrayOutputStream().also { b.encrypt(ByteArrayInputStream(data), it) }.toByteArray()
        val f = File.createTempFile("copia", ".enc").apply { writeBytes(out) }
        val plain = ByteArrayOutputStream().also { o -> f.inputStream().use { b.decrypt(f, it, o) } }.toByteArray()
        assertTrue(plain.contentEquals(data))
        // Si el archivo se daña o lo cambian, no se usa.
        out[out.size / 2] = (out[out.size / 2] + 1).toByte(); f.writeBytes(out)
        assertFailsWith<IllegalStateException> { f.inputStream().use { b.decrypt(f, it, ByteArrayOutputStream()) } }
        // 200 días de copias: quedan 7 diarias, más la última de 4 semanas y de 6 meses.
        val today = LocalDate.of(2026, 11, 29)
        val keep = Backups.keepDays((0L until 200L).map { today.minusDays(it) }, today)
        assertTrue((0L until 7L).all { today.minusDays(it) in keep })
        assertTrue(keep.size in 8..17, "quedan ${keep.size}")
        assertTrue(keep.any { it.monthValue == 6 }, "una de hace 5 meses")
        tenants.close()
    }
}
