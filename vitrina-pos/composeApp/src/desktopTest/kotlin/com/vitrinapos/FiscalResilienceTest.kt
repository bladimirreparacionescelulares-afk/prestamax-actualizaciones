package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.FiscalChoice
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.DgiiClient
import com.vitrinapos.fiscal.XmlSigner
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 2.7b: el envío a la DGII aguanta fallas, siguiendo los "Estándares de comportamiento esperado" de la DGII:
 * un solo envío a la vez, nunca reenviar tras un corte sin verificar, "ya existe" no deja el comprobante con error,
 * una respuesta rara no frena a los demás y las consultas de "En proceso" se espacian hasta pasar a "Por revisar".
 */
class FiscalResilienceTest {
    private val pw = "clave-de-prueba".toCharArray()
    private val p12: ByteArray by lazy {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        f.readBytes()
    }

    /**
     * DGII simulada con fallas a pedido. Guarda lo recibido por e-NCF (como la DGII real) y responde la consulta de TrackIds.
     */
    class FlakyDgii : DgiiClient.Http {
        /** e-NCF → veces que se recibió. */
        val received = ConcurrentHashMap<String, Int>()
        /** e-NCF que reciben bien pero se corta la respuesta (como un timeout). */
        val cutAfterReceive = ConcurrentHashMap.newKeySet<String>()
        /** La próxima respuesta del resumen de consumo es una página de mantenimiento (HTML con 200). */
        @Volatile var maintenancePage = false
        /** Consultas de estado: siempre "En proceso". */
        @Volatile var neverFinal = false
        val statusChecks = java.util.concurrent.atomic.AtomicInteger()
        /** Retraso en cada envío (para probar dos envíos a la vez). */
        @Volatile var slowMs = 0L

        private fun encfOf(fileName: String) = fileName.removeSuffix(".xml").takeLast(13)

        override fun get(url: String, headers: Map<String, String>): Pair<Int, String> = when {
            url.endsWith("/semilla") -> 200 to """<?xml version="1.0" encoding="utf-8"?><SemillaModel><valor>abc</valor><fecha>2026-11-26T10:00:00-04:00</fecha></SemillaModel>"""
            url.contains("consultatrackids") -> {
                val encf = Regex("encf=([A-Z0-9]+)").find(url)!!.groupValues[1]
                if (received.containsKey(encf)) 200 to """[{"trackId":"track-$encf","estado":"Aceptado","fechaRecepcion":"2026-11-29"}]""" else 200 to "[]"
            }
            url.contains("consultarfce") -> {
                val encf = Regex("ENCF=([A-Z0-9]+)").find(url)!!.groupValues[1]
                if (received.containsKey(encf)) 200 to """{"codigo":1,"estado":"Aceptado","secuenciaUtilizada":true,"mensajes":[]}"""
                else 200 to """{"codigo":0,"estado":"No encontrado","secuenciaUtilizada":false,"mensajes":[]}"""
            }
            url.contains("consultaresultado") -> {
                statusChecks.incrementAndGet()
                if (neverFinal) 200 to """{"codigo":3,"estado":"En proceso","mensajes":[]}"""
                else 200 to """{"codigo":1,"estado":"Aceptado","mensajes":[]}"""
            }
            else -> 404 to ""
        }

        override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> {
            if (url.endsWith("validarsemilla")) return 200 to """{"token":"tok","expira":"2099-01-01T00:00:00Z"}"""
            check(XmlSigner.verify(xml))
            if (slowMs > 0) Thread.sleep(slowMs)
            val encf = encfOf(fileName)
            if (url.contains("recepcionfc") && maintenancePage) { maintenancePage = false; return 200 to "<html><body>Servicio en mantenimiento</body></html>" }
            // Como la DGII real: el mismo e-NCF dos veces se rechaza.
            if (received.containsKey(encf)) { received.merge(encf, 1, Int::plus); return 400 to """{"mensaje":"El e-NCF $encf ya existe"}""" }
            received[encf] = 1
            if (encf in cutAfterReceive) { cutAfterReceive.remove(encf); throw IOException("Read timed out") }
            return if (url.contains("recepcionfc")) 200 to """{"codigo":1,"estado":"Aceptado","mensajes":[],"secuenciaUtilizada":true}"""
            else 200 to """{"trackId":"track-$encf","mensaje":""}"""
        }
    }

    private suspend fun graph(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        SampleData.load(g.repo)
        g.repo.saveSettings(g.repo.settings.value.copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        g.repo.fiscal.installCertificate(p12, pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        g.repo.saveFiscalRange(32, 1, 1000, exp)
        g.repo.saveFiscalRange(31, 1, 1000, exp)
        g.repo.openCashSession(0)
        return g
    }

    private suspend fun AppGraph.sell(rnc: String? = null): Long {
        val p = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }
        return repo.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 100000, null,
            rnc?.let { FiscalChoice(31, it, "CLIENTE SRL") })
    }

    private suspend fun AppGraph.doc(sale: Long) = repo.ecfForSale(sale).single()

    @Test
    fun unSoloEnvioALaVez(): Unit = runBlocking {
        val g = graph("uno")
        val sales = (1..5).map { g.sell("101010632") }
        val dgii = FlakyDgii().apply { slowMs = 40 }
        g.repo.fiscal.http = dgii
        // El envío automático y "Enviar ahora" al mismo tiempo.
        val pool = Executors.newFixedThreadPool(2)
        val go = CountDownLatch(1)
        val jobs = (1..2).map { pool.submit { go.await(); g.repo.fiscal.sendPending() } }
        go.countDown(); jobs.forEach { it.get() }; pool.shutdown()
        assertTrue(dgii.received.values.all { it == 1 }, "cada comprobante se mandó una sola vez: ${dgii.received}")
        assertEquals(5, dgii.received.size)
        sales.forEach { assertEquals(EcfStatus.SENT, g.doc(it).status) }
        g.repo.close()
    }

    @Test
    fun corteDespuesDeRecibirYYaExiste(): Unit = runBlocking {
        val g = graph("corte")
        val dgii = FlakyDgii()
        g.repo.fiscal.http = dgii
        // 1) La DGII lo recibe pero se corta la respuesta: no queda con error, y no se reenvía sin preguntar.
        val s1 = g.sell("101010632")
        val e1 = g.doc(s1).encf
        dgii.cutAfterReceive += e1
        g.repo.fiscal.sendPending()
        assertEquals(EcfStatus.SIGNED, g.doc(s1).status, "sigue por enviar")
        g.repo.fiscal.sendPending(Time.now() + 60_000)
        assertEquals(1, dgii.received[e1], "se verificó con la DGII en vez de reenviar")
        assertEquals("track-$e1", g.doc(s1).trackId)
        assertEquals(EcfStatus.ACCEPTED, g.doc(s1).status)

        // 2) La DGII ya lo tenía (por otro envío) y responde "ya existe": se toma su TrackId.
        val s2 = g.sell("101010632")
        val e2 = g.doc(s2).encf
        dgii.received[e2] = 1
        g.repo.fiscal.sendPending()
        assertTrue(g.doc(s2).status in setOf(EcfStatus.ACCEPTED, EcfStatus.SENT), "no queda con error: ${g.doc(s2).status} ${g.doc(s2).message}")
        assertEquals("track-$e2", g.doc(s2).trackId)

        // 3) Resumen de consumo con página de mantenimiento: no se da por rechazado; la próxima vez se pregunta y se manda.
        val s3 = g.sell()
        dgii.maintenancePage = true
        g.repo.fiscal.sendPending()
        assertEquals(EcfStatus.SIGNED, g.doc(s3).status)
        g.repo.fiscal.sendPending(Time.now() + 60_000)
        assertEquals(EcfStatus.ACCEPTED, g.doc(s3).status, g.doc(s3).message)
        assertEquals(1, dgii.received[g.doc(s3).encf])
        g.repo.close()
    }

    @Test
    fun consultasEspaciadasYPorRevisar(): Unit = runBlocking {
        val g = graph("espera")
        val dgii = FlakyDgii().apply { neverFinal = true }
        g.repo.fiscal.http = dgii
        val s = g.sell("101010632")
        val t0 = Time.now()
        g.repo.fiscal.sendPending(t0)
        // Muchas vueltas seguidas en el mismo minuto: no se consulta a ráfagas.
        repeat(20) { g.repo.fiscal.sendPending(t0 + 20_000) }
        assertTrue(dgii.statusChecks.get() <= 1, "consultó ${dgii.statusChecks.get()} veces en 20 s")
        // A las 72 h sin estado definitivo: "Por revisar" y se deja de consultar.
        g.repo.fiscal.sendPending(t0 + 73L * 3_600_000L)
        assertEquals(EcfStatus.REVIEW, g.doc(s).status)
        val checks = dgii.statusChecks.get()
        g.repo.fiscal.sendPending(t0 + 80L * 3_600_000L)
        assertEquals(checks, dgii.statusChecks.get(), "ya no se consulta")
        // "Reintentar": vuelve a consultarse.
        dgii.neverFinal = false
        g.repo.fiscal.retry(g.doc(s).id)
        g.repo.fiscal.sendPending()
        assertEquals(EcfStatus.ACCEPTED, g.doc(s).status)
        g.repo.close()
    }

    @Test
    fun ventaReenviadaConOtroComprobante(): Unit = runBlocking {
        val g = graph("huerfano")
        val repo = g.repo
        val p = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }
        val op = Op.RecordSale(listOf(CartLine.of(p)), null, "Consumidor final", 0, PaymentMethods.CASH, 100000, null, repo.deviceId, null, "", Time.now())
        // El principal la aplica (y firma su comprobante); la respuesta no llega al equipo.
        val (first, repeated1) = repo.applyLocalOnce(op, opId = "venta-1")
        assertTrue(!repeated1)
        // El equipo la guardó sin conexión con su propio e-NCF y la reenvía: ya estaba, y ese e-NCF quedó sin uso.
        val offline = op.copy(offline = true, ecf = com.vitrinapos.fiscal.EcfIssued(32, "E320000000999", "<ECF/>", "abc123", Time.now(), 100, ""))
        val (again, repeated2) = repo.applyLocalOnce(offline, opId = "venta-1")
        assertTrue(repeated2)
        assertEquals(first, again, "devuelve la venta que ya existía")
        assertEquals("E320000000999", repo.orphanEcf(offline))
        repo.outboxDone("venta-1", null, repo.orphanEcf(offline))
        kotlinx.coroutines.delay(300)
        assertEquals(listOf("E320000000999"), repo.unusedEcfs.map { it.first })
        // El siguiente número sale bien aunque haya muchos comprobantes (consulta por rango con índice).
        val s = g.sell()
        assertTrue(g.doc(s).encf.startsWith("E32"))
        g.repo.close()
    }
}
