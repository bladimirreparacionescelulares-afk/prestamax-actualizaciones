package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.EditMerge
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * La ficha del producto y la del cliente abiertas mientras otro equipo cambia el mismo registro: al guardar solo va lo
 * que se cambió aquí; lo que puso el otro equipo se queda.
 */
@OptIn(ExperimentalTestApi::class)
class DosEquiposFichaUiTest {
    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.waitFor(what: String, why: () -> String = { "" }, cond: () -> Boolean) {
        repeat(200) { if (runCatching(cond).getOrDefault(false)) return; Thread.sleep(20); mainClock.advanceTimeBy(50) }
        assertTrue(cond(), what + " " + why())
    }

    private fun ComposeUiTest.start(g: AppGraph, setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                setup(a); app = a
            }
        }
        settle()
        return app!!
    }

    @Test
    fun laFichaDelProductoNoPisaLoDelOtroEquipo() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val g = FundasUiTest.sample("ficha-dos-equipos")
        val leche = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Leche Rica 1 L" }.id
        val app = start(g) { it.open(Screen.ProductForm(leche)) }
        waitFor("se abre la ficha") { onAllNodesWithText("Nombre del producto *").fetchSemanticsNodes().isNotEmpty() }
        settle()
        // Mientras tanto, en otro equipo cambian el precio y el mínimo (un equipo de antes: manda todo el producto).
        runBlocking {
            val p = g.repo.productById(leche)!!
            g.repo.saveProduct(EditMerge.productNow(p, 18.0).copy(price = 8_000, minStock = 9.0))
        }
        // Aquí solo se cambia el nombre.
        onNodeWithText("Nombre del producto *").performTextReplacement("Leche Rica 1 L entera")
        settle()
        onAllNodesWithText("Guardar")[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("se guarda el nombre", { g.repo.db.productQueries.selectById(leche).executeAsOne().name + " · " + app.current }) { g.repo.db.productQueries.selectById(leche).executeAsOne().name == "Leche Rica 1 L entera" }
        val p = g.repo.db.productQueries.selectById(leche).executeAsOne()
        assertEquals(8_000, p.price, "el precio del otro equipo se queda")
        assertEquals(9.0, p.minStock, "el mínimo del otro equipo se queda")
        assertEquals(50.0, p.stock)
        g.repo.close()
    }

    @Test
    fun laFichaDelClienteNoPisaLoDelOtroEquipo() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val g = FundasUiTest.sample("cliente-dos-equipos")
        val maria = runBlocking { g.repo.saveClient(null, "María Pérez", "8095550101", "", "", "Calle 1", "") }
        val app = start(g) { it.open(Screen.ClientForm(maria)) }
        waitFor("se abre la ficha") { onAllNodesWithText("Calle 1").fetchSemanticsNodes().isNotEmpty() }
        settle()
        // En otro equipo le cambian el teléfono.
        runBlocking { g.repo.saveClient(maria, "María Pérez", "8295559999", "", "", "Calle 1", "") }
        // Aquí solo se cambia la dirección.
        onNodeWithText("Calle 1").performTextReplacement("Calle 1, Santiago")
        settle()
        onAllNodesWithText("Guardar")[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitFor("se guarda la dirección", { g.repo.db.clientQueries.selectById(maria).executeAsOne().address + " · " + app.current }) { g.repo.db.clientQueries.selectById(maria).executeAsOne().address == "Calle 1, Santiago" }
        assertEquals("8295559999", g.repo.db.clientQueries.selectById(maria).executeAsOne().phone, "el teléfono del otro equipo se queda")
        g.repo.close()
    }
}
