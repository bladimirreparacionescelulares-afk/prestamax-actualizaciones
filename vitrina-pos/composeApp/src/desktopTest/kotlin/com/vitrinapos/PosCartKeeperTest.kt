package com.vitrinapos

import androidx.compose.runtime.snapshots.Snapshot
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ControlledRx
import com.vitrinapos.data.SaleInsurance
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** El carrito guardado en el equipo (por si Android cierra la app a mitad de una venta). */
class PosCartKeeperTest {
    private val line = CartLine(1, "Cargador", "CRG-1", 2.0, 50000, 30000, true, null, true, serials = listOf("A1"))

    @Test
    fun seGuardaYSeLeeIgual() {
        val c = SavedCart(
            userId = 7, savedAt = Time.now(), lines = listOf(line), clientId = 3, discount = 1500, quoteId = 9,
            insurance = SaleInsurance(1, "ARS Uno", "123", "AUT-1", 20000, rx = true),
            rx = ControlledRx("Ana", "001", "Dr. Pérez", "EX-1", "R-5"),
        )
        assertEquals(c, CartKeeper.decode(CartKeeper.encode(c)))
        assertEquals(null, CartKeeper.decode(""))
        assertEquals(null, CartKeeper.decode("{dañado"))
    }

    @Test
    fun soloSeRecuperaSiEsReciente() {
        val now = Time.now()
        assertTrue(CartKeeper.fresh(SavedCart(savedAt = now - 3_600_000L, lines = listOf(line)), now))
        assertFalse(CartKeeper.fresh(SavedCart(savedAt = now - 13 * 3_600_000L, lines = listOf(line)), now))
        assertFalse(CartKeeper.fresh(SavedCart(savedAt = now, lines = emptyList()), now))
        assertFalse(CartKeeper.fresh(null, now))
    }

    @Test
    fun seGuardaAlCambiarYSeBorraAlVaciar(): Unit = runBlocking {
        val dir = Files.createTempDirectory("vitrina-carrito").toFile()
        System.setProperty("vitrina.dataDir", dir.path)
        val graph = AppGraph(DesktopPlatform())
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            SampleData.load(graph.repo)
            val app = AppState(graph, scope)
            scope.launch { CartKeeper.keep(app) }
            val p = graph.repo.db.productQueries.selectActive().executeAsList().first()
            app.addToCart(p)
            app.cartDiscount = 500
            val saved = waitFor { CartKeeper.decode(graph.repo.metaGet(CartKeeper.KEY)) }
            assertEquals(listOf(p.id), saved.lines.map { it.productId })
            assertEquals(500L, saved.discount)
            app.clearCart()
            waitFor { graph.repo.metaGet(CartKeeper.KEY)?.takeIf { it.isEmpty() } }
        } finally {
            scope.cancel()
            graph.repo.close()
            dir.deleteRecursively()
        }
    }

    /** Fuera de una pantalla, los cambios del carrito se avisan a mano (la interfaz lo hace en cada cuadro). */
    private suspend fun <T> waitFor(read: () -> T?): T {
        repeat(100) {
            Snapshot.sendApplyNotifications()
            read()?.let { return it }
            delay(50)
        }
        return assertNotNull(read(), "No se guardó a tiempo")
    }
}
