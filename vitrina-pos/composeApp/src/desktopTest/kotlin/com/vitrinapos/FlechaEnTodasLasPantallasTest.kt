package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * En el celular, TODA pantalla que se abre desde un menú (o la barra de abajo) y no es principal tiene su flecha arriba,
 * y "atrás" vuelve a la principal de donde se entró. Se revisan todas las pantallas sin datos de la app en cada tipo de
 * negocio (tienda, masajes, lavadero, farmacia y súper): si alguna dibuja su propio encabezado sin flecha, sale aquí.
 */
@OptIn(ExperimentalTestApi::class)
class FlechaEnTodasLasPantallasTest {
    private fun graph(type: BusinessType): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("flecha-${type.name}").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(type.apply(r.settings.value).copy(businessName = "Negocio", onboarded = true, currencySymbol = "RD$", requireCash = false))
            r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        }
        return g
    }

    /** Las pantallas de la app que no llevan datos (las que abre un menú). */
    private val screens: List<Screen> = Screen::class.java.classes.mapNotNull { c ->
        runCatching { c.getField("INSTANCE").get(null) as? Screen }.getOrNull()
    }.sortedBy { it::class.simpleName }

    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(100); waitForIdle() } }

    private fun check(type: BusinessType): List<String> {
        val bad = mutableListOf<String>()
        runDesktopComposeUiTest(width = 412, height = 860) {
            val g = graph(type)
            var app: AppState? = null
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first(); app = a } }
            settle()
            val a = app!!
            for (s in screens) {
                if (a.isMainTab(s) || !a.allows(s)) continue
                val start = a.homeTab
                a.selectTab(start); settle()
                a.selectTab(s); settle()
                if (a.current != s) continue // no es para este negocio (te lleva a otra parte)
                val arrow = runCatching { onAllNodesWithContentDescription("Volver").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
                a.backKey(); settle()
                val back = a.current == start && !a.exitArmed
                if (!arrow || !back) bad += "${s::class.simpleName}${if (!arrow) " sin flecha" else ""}${if (!back) " atrás→${a.current::class.simpleName}" else ""}"
            }
            g.repo.close()
        }
        return bad
    }

    @Test
    fun todasTienenFlechaYAtrasVuelve() {
        val bad = listOf(BusinessType.PHONES, BusinessType.SPA, BusinessType.CARWASH, BusinessType.PHARMACY, BusinessType.SUPER)
            .associateWith { check(it) }.filterValues { it.isNotEmpty() }
        println("PANTALLAS SIN FLECHA O SIN VOLVER: $bad")
        assertTrue(bad.isEmpty(), "$bad")
    }
}
