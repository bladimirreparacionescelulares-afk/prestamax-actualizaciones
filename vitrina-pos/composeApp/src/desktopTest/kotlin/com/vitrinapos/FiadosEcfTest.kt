package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.cancelFiado
import com.vitrinapos.data.collectFiado
import com.vitrinapos.data.createFiado
import com.vitrinapos.data.recoverFiado
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fiados con factura electrónica (90): anular quedándose una parte ya no falla con e-CF (antes la nota de crédito siempre
 * devolvía todo): la nota de crédito (E34) es por todo menos lo que se queda el negocio, y se devuelve lo pagado menos eso.
 * Recuperar el equipo y perdonar lo que falta también llevan su nota de crédito por ese monto.
 */
class FiadosEcfTest {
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

    private suspend fun graph(name: String): Pair<AppGraph, Long> {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        repo.saveSettings(repo.settings.value.copy(
            fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL", fiscalAddress = "Av. Principal #24",
            taxRate = 18.0, pricesIncludeTax = true, fiscalBlockSize = 20, currencySymbol = "RD$", requireCash = false, businessName = "Bladi Tech Celular",
        ))
        repo.fiscal.installCertificate(p12, pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        repo.saveFiscalRange(32, 1, 1000, exp)
        repo.saveFiscalRange(31, 1, 100, exp)
        repo.saveFiscalRange(34, 1, 100, null)
        repo.applyLocal(Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
        repo.saveUser(null, "Bladimir", "1357", Roles.ADMIN, true)
        repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
        repo.openCashSession(2_000_000)
        val pid = repo.saveProduct(ProductDraft(null, "Galaxy S21 FE", "S21", null, null, 1_200_000, 1_800_000, 0.0, 1.0, "und", true, true, null, "").copy(serialized = true))
        repo.addUnits(pid, listOf("357111220000031", "357111220000032", "357111220000033"))
        return g to pid
    }

    private fun op(pid: Long, serial: String, name: String) = Op.SaveFiado(Op.FiadoClient(null, name, "809-555-01${(10..99).random()}"), pid, serial, 1_800_000, 300_000,
        PaymentMethods.CASH, rate = 0.0, count = 4, freq = Fiados.WEEKLY, freqDay = 5, first = Fiados.firstDue(Time.local(Time.now()).date, Fiados.WEEKLY, 5).toString(),
        lateFee = 0, graceDays = 1)

    @Test
    fun anularQuedandoseUnaParteConFacturaElectronica(): Unit = runBlocking {
        val (g, pid) = graph("fiado-ecf")
        val repo = g.repo
        val id = repo.createFiado(op(pid, "357111220000031", "Luis Martínez"))
        repo.collectFiado(id, 960_000, 0, PaymentMethods.CASH)
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        val sale = repo.saleById(f.saleId!!)!!
        assertTrue(repo.ecfForSale(sale.id).any { it.type == 32L }, "la venta del fiado tiene su e-CF")
        // Pagó RD$12,600 (RD$3,000 de inicial + RD$9,600); se queda RD$3,000 por el uso: se le devuelven RD$9,600.
        val before = repo.expectedCash(repo.openCash.value!!)
        repo.cancelFiado(id, "Lo devolvió", refund = true, refundMethod = PaymentMethods.CASH, restock = true, keep = 300_000)
        assertEquals(before - 960_000, repo.expectedCash(repo.openCash.value!!))
        val nc = repo.ecfForSale(sale.id).single { it.type == 34L }
        assertEquals(sale.total - 300_000, nc.total, "la nota de crédito es por todo menos lo que se queda")
        assertEquals(0, repo.saleById(sale.id)!!.balance)
        assertEquals(Fiados.CANCELLED, repo.db.fiadoQueries.byId(id).executeAsOne().status)
        // Como antes, sin devolver nada (todo lo pagado se queda): ahora también con e-CF.
        val id2 = repo.createFiado(op(pid, "357111220000032", "Ana Gómez"))
        val sale2 = repo.saleById(repo.db.fiadoQueries.byId(id2).executeAsOne().saleId!!)!!
        repo.cancelFiado(id2, "No siguió", refund = false, refundMethod = PaymentMethods.CASH, restock = true)
        assertEquals(sale2.total - 300_000, repo.ecfForSale(sale2.id).single { it.type == 34L }.total)
        // Recuperar el equipo: la rebaja por el valor del equipo lleva su nota de crédito.
        val id3 = repo.createFiado(op(pid, "357111220000033", "José R."))
        val sale3 = repo.saleById(repo.db.fiadoQueries.byId(id3).executeAsOne().saleId!!)!!
        repo.recoverFiado(id3, Fiados.GOOD_COND, 500_000, forgive = true, reason = "", authorizedBy = "Bladimir")
        val notes = repo.ecfForSale(sale3.id).filter { it.type == 34L }
        assertEquals(2, notes.size)
        assertEquals(sale3.balance, notes.sumOf { it.total }, notes.map { it.total }.toString())
        assertEquals(0, repo.saleById(sale3.id)!!.balance)
        repo.close()
    }
}
