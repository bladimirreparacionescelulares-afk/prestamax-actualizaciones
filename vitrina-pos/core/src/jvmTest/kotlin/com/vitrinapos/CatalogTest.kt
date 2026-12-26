package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.db.Product
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 2.7e: el catálogo en memoria se pone al día por partes y siempre queda igual que si se leyera todo. */
class CatalogTest {
    /** Lo que daría leer todo el catálogo ahora mismo (como antes de la 2.7e). */
    private fun expected(repo: Repository): List<Product> {
        val rows = repo.db.branchQueries.stockAll().executeAsList()
        val withRows = rows.mapTo(HashSet()) { it.productId }
        val here = rows.filter { it.branchId == repo.branchId }.associate { it.productId to it.qty }
        return repo.db.productQueries.selectActive().executeAsList().map { p ->
            val q = here[p.id] ?: if (repo.branchId == MAIN_BRANCH && p.id !in withRows) p.stock else 0.0
            if (q == p.stock) p else p.copy(stock = q)
        }
    }

    private suspend fun settled(repo: Repository, what: String) {
        val want = expected(repo)
        val got = withTimeoutOrNull(5_000) { repo.products.first { it == want } }
        assertEquals(want, got ?: repo.products.value, "catálogo distinto después de: $what")
    }

    private fun draft(name: String, price: Long = 10_000, stock: Double = 20.0) =
        ProductDraft(null, name, "", null, null, 5_000, price, stock, 1.0, "und", true, true, null, "")

    @Test
    fun igualQueLeerTodo(): Unit = runBlocking {
        val repo = Repository(ServerLikePlatform(Files.createTempDirectory("catalogo").toFile()))
        repo.openCashSession(0)
        val ids = (1..30).map { repo.saveProduct(draft("Producto %02d".format(it))) }
        settled(repo, "crear productos")
        val loadsBefore = repo.catalogFullLoads()

        // Ventas: solo cambia la existencia, sin volver a leer todo.
        repeat(5) { i -> repo.recordSale(listOf(CartLine.of(repo.productById(ids[i])!!, 2.0)), null, 0, PaymentMethods.CASH, 1_000_000, null) }
        settled(repo, "vender")
        // Cambiar el precio (mismo nombre).
        repo.saveProduct(draft("Producto 03", price = 12_345).copy(id = ids[2]))
        settled(repo, "cambiar precio")
        repo.adjustStock(ids[4], 7.0, "Conteo")
        settled(repo, "ajustar existencia")
        assertEquals(loadsBefore, repo.catalogFullLoads(), "ventas y precios se ponen al día sin leer todo")
        // Compactar el registro de cambios (2.7f) no confunde al catálogo: queda el último cambio de cada producto.
        assertTrue(repo.compactChangeLog() > 0)
        repo.recordSale(listOf(CartLine.of(repo.productById(ids[1])!!, 3.0)), null, 0, PaymentMethods.CASH, 1_000_000, null)
        settled(repo, "vender después de compactar")
        assertEquals(loadsBefore, repo.catalogFullLoads())

        // Renombrar, crear y borrar cambian el orden: se lee todo y queda bien.
        repo.saveProduct(draft("AAA primero").copy(id = ids[10]))
        settled(repo, "renombrar")
        repo.saveProduct(draft("Nuevo"))
        settled(repo, "crear")
        repo.deleteProduct(ids[20])
        settled(repo, "borrar")

        // Cambios que llegan del principal o la nube (se vacía el registro de cambios).
        val row = RowCodec.read(repo.driver, "product", ids[6].toString())!!
        repo.applyRemoteChanges(listOf(Triple("product", ids[6].toString(), JsonObject(row + ("stock" to JsonPrimitive(3.0)) + ("price" to JsonPrimitive(99_900))))))
        settled(repo, "cambio remoto de un producto")
        // Una venta local y enseguida un cambio remoto: ninguno se pierde.
        repo.recordSale(listOf(CartLine.of(repo.productById(ids[7])!!)), null, 0, PaymentMethods.CASH, 1_000_000, null)
        val row8 = RowCodec.read(repo.driver, "product", ids[8].toString())!!
        repo.applyRemoteChanges(listOf(Triple("product", ids[8].toString(), JsonObject(row8 + ("stock" to JsonPrimitive(1.0))))))
        settled(repo, "venta local y cambio remoto")
        // Existencia por sucursal que llega de la nube.
        repo.applyRemoteChanges(listOf(Triple("branchStock", "${ids[9]}:1", JsonObject(mapOf(
            "key" to JsonPrimitive("${ids[9]}:1"), "productId" to JsonPrimitive(ids[9]), "branchId" to JsonPrimitive(1), "qty" to JsonPrimitive(4.5))))))
        settled(repo, "existencia remota por sucursal")
        // Se borran los datos (conectarse a otro principal).
        repo.clearSharedData()
        settled(repo, "borrar los datos")
        assertTrue(repo.products.value.isEmpty())
        repo.close()
    }
}
