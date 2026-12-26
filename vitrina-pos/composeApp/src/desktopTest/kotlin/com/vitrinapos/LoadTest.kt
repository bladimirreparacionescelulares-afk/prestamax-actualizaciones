package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pruebas de carga (2.7e · D1): un negocio enorme (50 mil productos, 100 mil ventas) y lo que tarda lo que usa el cajero.
 * Metas: cobrar en menos de 0,3 s y que una venta no vuelva a armar todo el catálogo en memoria.
 * Corre siempre con menos datos; con -Dcarga=grande usa los números completos e imprime los tiempos.
 */
class LoadTest {
    private val big = System.getProperty("carga") == "grande"
    private val nProducts = if (big) 50_000 else 8_000
    private val nSales = if (big) 100_000 else 10_000

    private fun log(s: String) = println("[carga] $s")

    @Test
    fun negocioGrande(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("carga").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val now = Time.now()
        val t0 = measureTimeMillis {
            repo.db.transaction {
                for (i in 1..nProducts) {
                    repo.db.productQueries.insert("Producto $i", "P$i", null, null, 5_000, 10_000L + (i % 50) * 100, 100.0, 1.0, "und", 1, 1, null, "", now, now)
                    repo.db.branchQueries.ensureRow("$i:1", i.toLong(), 1, 100.0)
                }
                for (s in 1..nSales) {
                    val at = now - (s % 365) * 86_400_000L
                    repo.db.saleQueries.insert(s.toLong(), null, "Consumidor final", 20_000, 0, 3_051, 20_000, 10_000, 1, PaymentMethods.CASH, 20_000, 0, null, at, repo.deviceId, null, "Caja")
                    val sid = repo.db.saleQueries.lastId().executeAsOne()
                    repo.db.saleQueries.insertItem(sid, (s % nProducts + 1).toLong(), "Producto", "P", 1.0, 10_000, 5_000, 1, "", 1.0, null)
                    repo.db.saleQueries.insertItem(sid, ((s * 7) % nProducts + 1).toLong(), "Producto", "P", 1.0, 10_000, 5_000, 1, "", 1.0, null)
                }
            }
        }
        log("datos: $nProducts productos y $nSales ventas en $t0 ms")
        repo.openCashSession(0)
        val p = repo.db.productQueries.selectById(123).executeAsOne()
        // Cobrar: el tiempo de guardar la venta.
        repeat(3) { repo.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 100_000, null) }
        val times = (1..20).map { measureTimeMillis { repo.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 100_000, null) } }.sorted()
        log("cobrar: mediana ${times[10]} ms, peor ${times.last()} ms")
        // Lista de productos en memoria: cuánto tarda en estar al día después de una venta.
        val loaded = measureTimeMillis { withTimeout(30_000) { repo.products.first { l -> l.size >= nProducts } } }
        log("catálogo completo en memoria: $loaded ms después de cobrar")
        val before = repo.products.value.first { it.id == 123L }.stock
        val reload = measureTimeMillis {
            repo.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 100_000, null)
            withTimeout(20_000) { repo.products.first { list -> list.firstOrNull { it.id == 123L }?.stock?.let { it < before } == true } }
        }
        log("catálogo al día tras una venta: $reload ms")
        val loads = repo.catalogFullLoads()
        repeat(10) { repo.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 100_000, null) }
        withTimeout(20_000) { repo.products.first { list -> list.first { it.id == 123L }.stock <= before - 11 } }
        assertTrue(repo.catalogFullLoads() == loads, "vender no vuelve a leer todo el catálogo")
        // Reportes del mes.
        val from = Time.startOfMonth()
        val rep = measureTimeMillis { repo.salesBetween(from, Long.MAX_VALUE); repo.topProducts(from, Long.MAX_VALUE, null) }
        log("reporte del mes (ventas + más vendidos): $rep ms")
        val hist = measureTimeMillis { repo.salesPage(0, 200); repo.salesSummary(0) }
        log("historial «Todo» (primeras 200 + totales): $hist ms")
        val recv = measureTimeMillis { repo.receivables() }
        log("cuentas por cobrar: $recv ms")
        val kardex = measureTimeMillis { repo.db.stockMoveQueries.selectByProduct(123).executeAsList() }
        log("kárdex de un producto: $kardex ms")
        val byNumber = measureTimeMillis { repeat(50) { repo.saleByNumber((it * 997 % nSales + 1).toLong()) } }
        log("buscar 50 ventas por número: $byNumber ms")
        assertTrue(times[10] < 300, "cobrar tarda ${times[10]} ms")
        assertTrue(byNumber < 500, "buscar por número tarda $byNumber ms")
        repo.close()
    }
}
