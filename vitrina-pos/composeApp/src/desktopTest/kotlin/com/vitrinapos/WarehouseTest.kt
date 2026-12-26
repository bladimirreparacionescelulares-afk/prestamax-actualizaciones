package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Time
import com.vitrinapos.data.TransferLine
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Almacenes: guardan pero no venden; las compras entran al almacén elegido y se mueve mercancía al momento. */
class WarehouseTest {
    @Test
    fun almacenComprasYTraslados(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-almacen").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        repo.saveSettings(repo.settings.value.copy(businessName = "Celulares RD"))
        repo.openCashSession(0)
        val depot = repo.saveBranch(null, "Depósito trasero", "", "", true, warehouse = true)
        withTimeout(5_000) { repo.branches.first { l -> l.any { it.id == depot && it.warehouse == 1L } } }
        // La Principal no puede ser almacén.
        assertFailsWith<IllegalStateException> { repo.saveBranch(1, "Tienda", "", "", true, warehouse = true) }
        val pid = repo.saveProduct(ProductDraft(null, "Cargador 20W", "CRG-20", null, null, 40_000, 95_000, 3.0, 10.0, "und", true, true, null, ""))
        // La compra entra al depósito.
        repo.savePurchase(null, "Distribuidora Caribe", "", "", Time.startOfDay(), listOf(PurchaseLine(pid, 48.0, 40_000)), 0, "Contado", "", branchId = depot)
        val s1 = repo.stockByPlace()[pid]!!
        assertEquals(3.0, s1[1L]); assertEquals(48.0, s1[depot])
        // Pasar 7 a la tienda: al momento, en el kárdex de los dos.
        repo.moveStock(depot, 1, listOf(TransferLine(pid, 7.0)), "Para el mostrador")
        val s2 = repo.stockByPlace()[pid]!!
        assertEquals(10.0, s2[1L]); assertEquals(41.0, s2[depot])
        assertFailsWith<IllegalStateException> { repo.moveStock(depot, 1, listOf(TransferLine(pid, 100.0))) }
        assertFailsWith<IllegalStateException> { repo.moveStock(depot, depot, listOf(TransferLine(pid, 1.0))) }
        // La tienda vende; un equipo puesto en el almacén, no.
        repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!)), null, 0, PaymentMethods.CASH, 95_000, null)
        repo.setThisDeviceBranch(depot)
        assertFailsWith<IllegalStateException> { repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!)), null, 0, PaymentMethods.CASH, 95_000, null) }
        repo.close()
    }
}
