package com.vitrinapos

import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppUpdate
import com.vitrinapos.data.Updater
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Firma propia de las actualizaciones (S6, fase 3 de seguridad): con la llave de Vitrina POS dentro de la app, un
 * instalador solo se instala si trae la firma buena de ese archivo y esa versión. Aunque alguien cambie el instalador
 * en GitHub (y su huella), sin la llave secreta no puede firmarlo.
 */
class FirmaActualizacionTest {
    private fun keyPair() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val mine = keyPair()
    private val pub = Base64.getEncoder().encodeToString(mine.public.encoded)
    private fun sign(key: PrivateKey, name: String, version: String, sha: String) =
        Signature.getInstance("SHA256withECDSA").run { initSign(key); update(Updater.signedText(name, version, sha).toByteArray()); sign() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun laFirmaEsDeEseArchivoYEsaVersion() {
        val s = "ab".repeat(32)
        val sig = sign(mine.private, "Vitrina.POS-2.0.0.msi", "2.0.0", s)
        assertTrue(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.0.0", s, sig, listOf(pub)))
        assertFalse(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.0.0", "cd".repeat(32), sig, listOf(pub)), "otro archivo")
        assertFalse(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.1.0", s, sig, listOf(pub)), "un instalador viejo no pasa por uno nuevo")
        assertFalse(Updater.signatureOk("Otro.msi", "2.0.0", s, sig, listOf(pub)))
        val other = Base64.getEncoder().encodeToString(keyPair().public.encoded)
        assertFalse(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.0.0", s, sig, listOf(other)), "firmado con otra llave")
        assertTrue(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.0.0", s, sig, listOf(other, pub)), "con varias llaves (cambio de llave) basta una")
        assertFalse(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.0.0", s, byteArrayOf(1, 2, 3), listOf(pub)), "basura")
        assertFalse(Updater.signatureOk("Vitrina.POS-2.0.0.msi", "2.0.0", s, sig, listOf("no-es-una-llave")))
    }

    @Test
    fun laEntregaTraeLaFirmaDeCadaInstalador() {
        val json = """[{"tag_name":"vitrina-v2.0.0","draft":false,"prerelease":false,"body":"","assets":[
          {"name":"Vitrina.POS-2.0.0.msi","browser_download_url":"https://x/a.msi","size":9},
          {"name":"Vitrina.POS-2.0.0.msi.firma","browser_download_url":"https://x/a.msi.firma","size":70},
          {"name":"VitrinaPOS-2.0.0.apk","browser_download_url":"https://x/a.apk","size":9}]}]"""
        assertEquals("https://x/a.msi.firma", Updater.pick(json, "msi", current = "1.0")!!.signatureUrl)
        assertEquals("", Updater.pick(json, "apk", current = "1.0")!!.signatureUrl, "sin firma publicada")
        assertEquals("https://x/a.msi", Updater.pick(json, "msi", current = "1.0")!!.url, "la firma no se toma por el instalador")
    }

    /** Un servidor de prueba con el instalador y su firma. */
    private fun <T> serving(files: Map<String, ByteArray>, block: (String) -> T): T {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = files[ex.requestURI.path.removePrefix("/")]
            if (body == null) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
            ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
        }
        server.start()
        try { return block("http://127.0.0.1:${server.address.port}") } finally { server.stop(0) }
    }

    private fun dir(): File = Files.createTempDirectory("firma").toFile()

    @Test
    fun conLlaveSoloSeInstalaLoFirmado() {
        val data = ByteArray(300_000) { (it % 241).toByte() }
        val name = "Vitrina.POS-2.0.0.msi"
        val good = sign(mine.private, name, "2.0.0", sha(data))
        val fake = sign(keyPair().private, name, "2.0.0", sha(data))
        serving(mapOf("a.msi" to data, "a.msi.firma" to good, "b.firma" to fake)) { base ->
            fun upd(sig: String) = AppUpdate("2.0.0", "", false, name, "$base/a.msi", data.size.toLong(), sha(data), sig)
            // Firma buena: se instala.
            val f = Updater.download(upd("$base/a.msi.firma"), dir(), keys = listOf(pub)) {}
            assertTrue(f.readBytes().contentEquals(data))
            // Sin firma, o firmada por otra llave: no queda instalador para abrir.
            val d1 = dir()
            assertEquals(Updater.UNSIGNED, assertFailsWith<IOException> { Updater.download(upd(""), d1, keys = listOf(pub)) {} }.message)
            assertFalse(File(d1, name).exists())
            val d2 = dir()
            assertEquals(Updater.BAD_SIGNATURE, assertFailsWith<IOException> { Updater.download(upd("$base/b.firma"), d2, keys = listOf(pub)) {} }.message)
            assertFalse(File(d2, name).exists())
            // Si no se puede bajar la firma, tampoco.
            assertFailsWith<IOException> { Updater.download(upd("$base/no-existe.firma"), dir(), keys = listOf(pub)) {} }
            // Sin llave en la app (como hasta ahora): solo la huella.
            assertTrue(Updater.download(upd(""), dir(), keys = emptyList()) {}.isFile)
        }
    }

    @Test
    fun cambiarElInstaladorYSuHuellaNoBasta() {
        val real = ByteArray(50_000) { 7 }
        val evil = ByteArray(50_000) { 9 }
        val name = "Vitrina.POS-2.0.0.msi"
        val sigOfReal = sign(mine.private, name, "2.0.0", sha(real))
        serving(mapOf("a.msi" to evil, "a.msi.firma" to sigOfReal)) { base ->
            // Quien cambió el archivo en GitHub también cambió la huella publicada: la huella cuadra, la firma no.
            val u = AppUpdate("2.0.0", "", false, name, "$base/a.msi", evil.size.toLong(), sha(evil), "$base/a.msi.firma")
            assertEquals(Updater.BAD_SIGNATURE, assertFailsWith<IOException> { Updater.download(u, dir(), keys = listOf(pub)) {} }.message)
        }
    }
}
