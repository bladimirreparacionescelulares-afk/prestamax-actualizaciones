package com.vitrinapos

import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppUpdate
import com.vitrinapos.data.Updater
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdaterTest {
    private val releases = """
    [
      {"tag_name":"v4.11","draft":false,"prerelease":false,"body":"Prestamax","assets":[{"name":"prestamax.apk","browser_download_url":"https://x/p.apk","size":10}]},
      {"tag_name":"vitrina-v1.12.0","draft":true,"prerelease":false,"body":"","assets":[{"name":"VitrinaPOS-1.12.0.apk","browser_download_url":"https://x/b.apk","size":10}]},
      {"tag_name":"vitrina-v1.11.0","draft":false,"prerelease":false,"body":"[importante] Arreglo del cierre de caja",
       "assets":[
         {"name":"VitrinaPOS-1.11.0.apk","browser_download_url":"https://x/a.apk","size":5000,"digest":"sha256:ABCDEF"},
         {"name":"Vitrina POS-1.11.0.msi","browser_download_url":"https://x/a.msi","size":9000}
       ]},
      {"tag_name":"vitrina-v1.10.5","draft":false,"prerelease":false,"body":"Menor","assets":[{"name":"VitrinaPOS-1.10.5.apk","browser_download_url":"https://x/c.apk","size":10}]}
    ]
    """.trimIndent()

    @Test
    fun comparaVersiones() {
        assertTrue(Updater.isNewer("1.10.2", "1.9.9"))
        assertTrue(Updater.isNewer("2.0", "1.10.1"))
        assertFalse(Updater.isNewer("1.10.1", "1.10.1"))
        assertFalse(Updater.isNewer("1.9.0", "1.10.0"))
    }

    @Test
    fun eligeLaVersionCorrecta() {
        val apk = Updater.pick(releases, "apk", current = "1.10.1")!!
        assertEquals("1.11.0", apk.version)       // ni el borrador ni Prestamax
        assertTrue(apk.important)
        assertEquals("Arreglo del cierre de caja", apk.notes)
        assertEquals("abcdef", apk.sha256)
        assertEquals("https://x/a.msi", Updater.pick(releases, "msi", current = "1.10.1")!!.url)
        assertNull(Updater.pick(releases, "dmg", current = "1.10.1"))   // todavía sin versión para Mac
        // Cada Mac toma el instalador de su tipo (chip de Apple o Intel).
        val mac = """[{"tag_name":"vitrina-v1.41.0","draft":false,"prerelease":false,"body":"","assets":[
          {"name":"Vitrina.POS-1.41.0-Mac-Apple.dmg","browser_download_url":"https://x/apple.dmg","size":1},
          {"name":"Vitrina.POS-1.41.0-Mac-Intel.dmg","browser_download_url":"https://x/intel.dmg","size":1}]}]"""
        assertEquals("https://x/apple.dmg", Updater.pick(mac, com.vitrinapos.platform.MAC_APPLE, current = "1.40.2")!!.url)
        assertEquals("https://x/intel.dmg", Updater.pick(mac, com.vitrinapos.platform.MAC_INTEL, current = "1.40.2")!!.url)
        assertNull(Updater.pick(releases, "apk", current = "1.11.0"))   // ya está al día
        assertNull(Updater.pick("no es json", "apk"))
    }

    @Test
    fun descargaYComprueba() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/f") { ex -> ex.sendResponseHeaders(200, data.size.toLong()); ex.responseBody.use { it.write(data) } }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/f"
            val dir = Files.createTempDirectory("upd").toFile()
            var last = 0f
            val f = Updater.download(AppUpdate("9.0", "", false, "VitrinaPOS.apk", url, data.size.toLong(), sha), dir) { last = it }
            assertEquals(data.size.toLong(), f.length())
            assertEquals(1f, last)
            // Si el archivo no coincide con lo publicado, se borra y avisa.
            val bad = runCatching { Updater.download(AppUpdate("9.0", "", false, "VitrinaPOS.apk", url, data.size.toLong(), "00ff"), dir) {} }
            assertTrue(bad.exceptionOrNull()!!.message!!.contains("no coincide"))
            assertFalse(java.io.File(dir, "VitrinaPOS.apk").exists())
        } finally { server.stop(0) }
    }

    /**
     * Servidor de prueba que da el archivo entero o por partes (Range), y que puede cortar o fallar a propósito. Es un
     * servidor mínimo sobre un socket para poder cortar la conexión de verdad a mitad de la respuesta.
     */
    private class FileServer(val data: ByteArray, val ranges: Boolean = true) : AutoCloseable {
        /** El "Range" de cada pedido ("" si se pidió entero). */
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        /** Corta la conexión a mitad de cada respuesta. */
        @Volatile var cutHalf = false
        /** La primera vez que piden desde este byte responde 500. */
        @Volatile var failOnceFrom = -1L
        /** Si no es null, cada pedido por partes espera a que lleguen los demás (prueba que van a la vez). */
        @Volatile var together: java.util.concurrent.CountDownLatch? = null
        private val socket = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val url get() = "http://127.0.0.1:${socket.localPort}/f"

        init {
            Thread {
                while (!socket.isClosed) {
                    val s = runCatching { socket.accept() }.getOrNull() ?: break
                    Thread { runCatching { s.use { serve(it) } } }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
        }

        private fun serve(s: java.net.Socket) {
            val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            input.readLine() ?: return
            val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
            val range = headers.firstOrNull { it.startsWith("Range:", ignoreCase = true) }?.substringAfter(':')?.trim()
            requests.add(range.orEmpty())
            val out = s.getOutputStream()
            fun head(status: String, len: Long, extra: String = "") =
                out.write("HTTP/1.1 $status\r\nContent-Length: $len\r\n${extra}Connection: close\r\n\r\n".toByteArray())
            val m = range?.let { Regex("""bytes=(\d+)-(\d+)""").find(it) }
            if (!ranges || m == null) {
                head("200 OK", data.size.toLong()); out.write(data); out.flush(); return
            }
            val a = m.groupValues[1].toLong()
            val b = minOf(m.groupValues[2].toLong(), data.size - 1L)
            together?.let { it.countDown(); it.await(10, java.util.concurrent.TimeUnit.SECONDS) }
            if (a == failOnceFrom) { failOnceFrom = -1; head("500 Error", 0); out.flush(); return }
            val len = b - a + 1
            head("206 Partial Content", len, "Content-Range: bytes $a-$b/${data.size}\r\n")
            out.write(data, a.toInt(), (if (cutHalf) len / 2 else len).toInt())
            out.flush() // al salir se cierra el socket: si faltaban bytes, el que baja ve el corte
        }

        override fun close() { socket.close() }
    }

    private fun sample(size: Int) = ByteArray(size) { ((it * 31) % 253).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun upd(url: String, data: ByteArray, sha256: String = sha(data)) = AppUpdate("9.0", "", false, "Vitrina POS-9.0.msi", url, data.size.toLong(), sha256)

    @Test
    fun partesDelArchivo() {
        assertEquals(listOf(0L until 25L, 25L until 50L, 50L until 75L, 75L until 103L), Updater.splitRanges(103, 4))
        assertEquals(listOf(0L until 10L), Updater.splitRanges(10, 1))
        assertEquals(3, Updater.splitRanges(3, 4).size) // nunca partes vacías
    }

    @Test
    fun bajaEnCuatroPartesALaVez() {
        val data = sample(3_000_001)
        FileServer(data).use { srv ->
            srv.together = java.util.concurrent.CountDownLatch(4)
            val dir = Files.createTempDirectory("upd").toFile()
            val seen = java.util.Collections.synchronizedList(mutableListOf<Float>())
            val f = Updater.download(upd(srv.url, data), dir) { seen.add(it) }
            assertTrue(data.contentEquals(f.readBytes()))
            assertEquals(0, srv.together!!.count)               // las 4 conexiones estuvieron abiertas a la vez
            assertEquals(4, srv.requests.size)
            assertTrue(srv.requests.all { it.startsWith("bytes=") })
            assertEquals(1f, seen.last())                        // la barra llega al final…
            assertEquals(seen.sorted(), seen.toList())           // …sin echarse para atrás
            assertEquals(listOf(f.name), dir.list()!!.toList())  // no quedan pedazos
        }
    }

    @Test
    fun sinPartesBajaEnteroComoAntes() {
        val data = sample(2_500_000)
        FileServer(data, ranges = false).use { srv ->
            val dir = Files.createTempDirectory("upd").toFile()
            var last = 0f
            val f = Updater.download(upd(srv.url, data), dir) { last = it }
            assertTrue(data.contentEquals(f.readBytes()))
            assertEquals(1f, last)
            assertTrue("" in srv.requests)                       // terminó pidiéndolo entero
            assertEquals(listOf(f.name), dir.list()!!.toList())
        }
    }

    @Test
    fun siUnaParteFallaSigueConUnaConexion() {
        val data = sample(2_000_000)
        FileServer(data).use { srv ->
            srv.failOnceFrom = 2L * (data.size / 4)              // la tercera parte falla una vez
            val dir = Files.createTempDirectory("upd").toFile()
            val f = Updater.download(upd(srv.url, data), dir) {}
            assertTrue(data.contentEquals(f.readBytes()))
            assertEquals(5, srv.requests.size)                   // 4 a la vez + la que se repitió
            assertEquals(srv.requests[4], "bytes=${2L * (data.size / 4)}-${3L * (data.size / 4) - 1}")
        }
    }

    @Test
    fun siSeCortaSigueDondeSeQuedo() {
        val data = sample(4_000_000)
        val dir = Files.createTempDirectory("upd").toFile()
        FileServer(data).use { srv ->
            srv.cutHalf = true
            val r = runCatching { Updater.download(upd(srv.url, data), dir) {} }
            assertTrue(r.isFailure)
            assertFalse(java.io.File(dir, "Vitrina POS-9.0.msi").exists())  // nunca un instalador cortado
        }
        val kept = dir.listFiles()!!.filter { it.name.contains(".part") }.sumOf { it.length() }
        assertTrue(kept >= data.size / 2 - 64 * 1024, "se guardó lo bajado ($kept)")
        FileServer(data).use { srv ->
            var first = -1f
            val f = Updater.download(upd(srv.url, data), dir) { if (first < 0) first = it }
            assertTrue(data.contentEquals(f.readBytes()))
            assertTrue(first >= 0.4f, "la barra sigue desde lo ya bajado ($first)")
            // Solo se pidió lo que faltaba: cada parte desde donde se quedó.
            val asked = srv.requests.sumOf { h -> Regex("""bytes=(\d+)-(\d+)""").find(h)!!.groupValues.let { it[2].toLong() - it[1].toLong() + 1 } }
            assertEquals(data.size - kept, asked)
            assertEquals(listOf(f.name), dir.list()!!.toList())
        }
    }

    @Test
    fun otraVersionNoAprovechaLoBajado() {
        val data = sample(2_000_000)
        val dir = Files.createTempDirectory("upd").toFile()
        FileServer(data).use { srv ->
            srv.cutHalf = true
            runCatching { Updater.download(upd(srv.url, data), dir) {} }
        }
        val other = sample(2_000_000).also { it[0] = 99 }
        FileServer(other).use { srv ->
            val f = Updater.download(upd(srv.url, other).copy(version = "9.1", url = srv.url + "?v=9.1"), dir) {}
            assertTrue(other.contentEquals(f.readBytes()))
            assertTrue(srv.requests.all { it.startsWith("bytes=") && Regex("""bytes=(\d+)-""").find(it)!!.groupValues[1].toLong() % (other.size / 4) == 0L })
        }
    }

    @Test
    fun huellaMalaNoDejaNada() {
        val data = sample(2_000_000)
        FileServer(data).use { srv ->
            val dir = Files.createTempDirectory("upd").toFile()
            val bad = runCatching { Updater.download(upd(srv.url, data, sha256 = "00ff"), dir) {} }
            assertTrue(bad.exceptionOrNull()!!.message!!.contains("no coincide"))
            assertEquals(emptyList(), dir.list()!!.toList())     // ni instalador ni pedazos: el próximo intento empieza limpio
        }
    }

    @Test
    fun ponerElNombreFinalAunqueYaExista() {
        // En Windows un instalador viejo o trancado por el antivirus hacía fallar "renombrar" de un solo intento.
        val dir = Files.createTempDirectory("upd").toFile()
        val part = java.io.File(dir, "Vitrina.msi.part").apply { writeText("nuevo") }
        val dest = java.io.File(dir, "Vitrina.msi").apply { writeText("viejo") }
        assertTrue(Updater.moveIntoPlace(part, dest, tries = 2, waitMs = 1))
        assertEquals("nuevo", dest.readText())
        assertFalse(part.exists())
    }
}
