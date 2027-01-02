package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.UiTap
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tocar varias veces el mismo botón (doble clic, equipo o internet lentos) no repite lo que hace. */
class DoubleTapTest {
    @Test
    fun tocarVariasVecesNoDuplica(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("doble").toString())
        val repo = AppGraph(DesktopPlatform()).repo
        repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
        repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
        repo.openCashSession(0)

        // Cinco toques a la vez (equipo lento): un solo producto, un solo usuario, una sola venta.
        val draft = ProductDraft(null, "Menta", "", null, null, 300, 500, 50.0, 1.0, "und", true, true, null, "")
        val jobs = (1..5).map { launch(Dispatchers.Default + UiTap()) { repo.saveProduct(draft) } }
        delay(800); jobs.forEach { it.cancel() }
        assertEquals(1, repo.db.productQueries.selectActive().executeAsList().count { it.name == "Menta" }, "un solo producto")
        // El toque repetido justo después (la pantalla todavía no se cerró) tampoco hace nada.
        val late = runCatching { withContext(UiTap()) { repo.saveProduct(draft) } }.exceptionOrNull()
        assertTrue(late is com.vitrinapos.data.RepeatedTap, "$late")
        assertEquals(1, repo.db.productQueries.selectActive().executeAsList().count { it.name == "Menta" })

        val users = (1..5).map { launch(Dispatchers.Default + UiTap()) { repo.saveUser(null, "Luis", "1357", Roles.SELLER, true) } }
        delay(1_500); users.forEach { it.cancel() }
        assertEquals(1, repo.db.appUserQueries.selectAll().executeAsList().count { it.name == "Luis" }, "un solo usuario")

        val menta = repo.db.productQueries.selectActive().executeAsList().first { it.name == "Menta" }
        val sales = (1..4).map { launch(Dispatchers.Default + UiTap()) { repo.recordSale(listOf(CartLine.of(menta, 2.0)), null, 0, PaymentMethods.CASH, 1000, null) } }
        delay(1_500); sales.forEach { it.cancel() }
        assertEquals(1, repo.db.saleQueries.selectRecent(50).executeAsList().size, "una sola venta")


        // Lo que la app hace por sí sola (sin toque) no se toca: dos veces lo mismo, dos veces se hace.
        // (Con clientes: desde la 1.90 una categoría con el mismo nombre ya no se repite nunca, ver ModulosYCategoriasTest.)
        fun clients(name: String) = repo.db.clientQueries.selectAll().executeAsList().count { it.name == name }
        repo.saveClient(null, "Pedro Díaz", "", "", "", "", ""); repo.saveClient(null, "Pedro Díaz", "", "", "", "", "")
        assertEquals(2, clients("Pedro Díaz"))
        // Pasado el instante, el mismo toque otra vez sí se hace (es otra acción de la persona).
        delay(com.vitrinapos.data.REPEAT_MS + 200)
        withContext(UiTap()) { repo.saveClient(null, "Marta Gómez", "", "", "", "", "") }
        withContext(UiTap()) { runCatching { repo.saveClient(null, "Marta Gómez", "", "", "", "", "") } }
        delay(com.vitrinapos.data.REPEAT_MS + 200)
        withContext(UiTap()) { repo.saveClient(null, "Marta Gómez", "", "", "", "", "") }
        assertEquals(2, clients("Marta Gómez"))
        // Y la categoría: dos veces "Dulces" deja una sola.
        assertEquals(repo.saveCategory(null, "Dulces", 0L), repo.saveCategory(null, "Dulces", 0L))
        assertEquals(1, repo.db.categoryQueries.selectAll().executeAsList().count { it.name == "Dulces" })

        // Dos usuarios con el mismo nombre no se permiten (se confundirían al entrar).
        val same = runCatching { repo.saveUser(null, "luis", "8642", Roles.SELLER, true) }.exceptionOrNull()
        assertTrue(same?.message?.contains("Ya hay un usuario llamado Luis") == true, "$same")

        // Si la primera vez falla, se puede volver a intentar enseguida.
        val bad = runCatching { withContext(UiTap()) { repo.saveProduct(draft.copy(name = "Chicle", price = 0)) } }.exceptionOrNull()
        assertTrue(bad != null)
        val again = runCatching { withContext(UiTap()) { repo.saveProduct(draft.copy(name = "Chicle", price = 0)) } }.exceptionOrNull()
        assertTrue(again != null && again !is kotlinx.coroutines.CancellationException, "el reintento se ejecuta y vuelve a avisar")
    }
}
