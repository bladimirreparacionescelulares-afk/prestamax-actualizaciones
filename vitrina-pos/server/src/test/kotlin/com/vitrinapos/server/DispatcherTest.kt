package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.FiscalChoice
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 2.7d: el envío a la DGII es un servicio del servidor. Un negocio con comprobantes por enviar se atiende aunque su base
 * se haya cerrado (más negocios abiertos que el máximo), una base en uso no se cierra, y abrir negocios a la vez no se traba.
 */
class DispatcherTest {
    private val pw = "clave-de-prueba"
    private val p12: ByteArray by lazy {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", pw, "-keypass", pw).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        f.readBytes()
    }

    /** Pone la facturación electrónica en el negocio y le hace una venta con comprobante (queda "por enviar"). */
    private fun fiscalSale(repo: Repository) = runBlocking {
        repo.saveSettings(repo.settings.value.copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        repo.fiscal.installCertificate(p12, pw.toCharArray())
        repo.saveFiscalRange(32, 1, 100, System.currentTimeMillis() + 300L * 86_400_000L)
        repo.openCashSession(0)
        val pid = repo.saveProduct(ProductDraft(null, "Funda", "F-1", null, null, 10000, 30000, 50.0, 1.0, "und", true, true, null, ""))
        repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!)), null, 0, PaymentMethods.CASH, 100000, null, FiscalChoice(32))
    }

    @Test
    fun envioAunqueLaBaseSeCierre() {
        val dgii = CloudEndToEndTest.FakeDgii()
        val tenants = Tenants(Files.createTempDirectory("dgii").toFile(), Secure.bytes(32), maxOpen = 2)
        tenants.onOpen = { _, r -> r.fiscal.http = dgii }
        val dispatcher = FiscalDispatcher(tenants, { true })
        // El negocio 1 vende con comprobante y queda anotado.
        fiscalSale(tenants.repo(1))
        tenants.markFiscal(1)
        // Se abren otros dos: la base del negocio 1 se cierra (máximo 2 abiertas).
        tenants.repo(2); tenants.repo(3)
        assertEquals(2, tenants.openCount())
        assertEquals(listOf(1L), tenants.fiscalMarked())
        // El despachador lo atiende igual: abre su base y envía.
        dispatcher.process(1)
        assertEquals(1, dgii.received.size, "se envió a la DGII")
        // En la próxima vuelta se consulta el estado: aceptado, y ya no queda nada pendiente.
        dispatcher.process(1, System.currentTimeMillis() + 60_000)
        val doc = tenants.repo(1).db.fiscalQueries.recentDocs(5).executeAsList().single()
        assertEquals(EcfStatus.ACCEPTED, doc.status)
        assertTrue(tenants.fiscalMarked().isEmpty(), "sin trabajo, se quita la marca")
        // Un negocio sin facturación electrónica en su plan: se quita la marca sin enviar.
        tenants.markFiscal(2)
        FiscalDispatcher(tenants, { it != 2L }).process(2)
        assertTrue(tenants.fiscalMarked().isEmpty())
        dispatcher.close(); tenants.close()
    }

    @Test
    fun baseEnUsoNoSeCierraYAbrirNoSeTraba() {
        val tenants = Tenants(Files.createTempDirectory("uso").toFile(), Secure.bytes(32), maxOpen = 2)
        val first = tenants.repo(1)
        tenants.use(1) {
            // Mientras se usa el negocio 1, se abren otros: el 1 no se cierra.
            tenants.repo(2); tenants.repo(3); tenants.repo(4)
            assertTrue(tenants.repo(1) === first, "la base en uso sigue abierta")
            it.db.productQueries.selectActive().executeAsList()
        }
        // Al terminar, vuelve al máximo.
        assertEquals(2, tenants.openCount())
        tenants.close()
        // Abrir muchos negocios a la vez (con espacio para todos): todos abren y cada uno una sola vez.
        val many = Tenants(Files.createTempDirectory("muchos").toFile(), Secure.bytes(32), maxOpen = 50)
        val pool = Executors.newFixedThreadPool(8)
        val go = CountDownLatch(1)
        val jobs = (10L..25L).flatMap { id -> List(2) { pool.submit<Repository> { go.await(); many.repo(id) } } }
        go.countDown()
        val repos = jobs.map { it.get() }
        pool.shutdown()
        assertEquals(16, repos.toSet().size, "cada negocio se abrió una sola vez")
        many.close()
    }

    /** Toda migración de la base de control tiene que estar en la lista (si no, nunca se aplica). */
    @Test
    fun migracionesRegistradas() {
        val dir = File("src/main/resources/db")
        val files = dir.listFiles()!!.map { it.name }.filter { it.endsWith(".sql") }.sorted()
        assertEquals(files, ControlStore.MIGRATIONS.map { it.second }.sorted(), "faltan migraciones en ControlStore.MIGRATIONS")
    }
}
