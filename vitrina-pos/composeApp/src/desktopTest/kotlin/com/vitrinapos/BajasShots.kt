package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.Hr
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Bajas sin perder el historial (la maqueta aprobada): desactivar y reactivar un usuario desde su ficha, el menú ⋮ del
 * cliente (Editar, Archivar, Eliminar), "No se puede archivar todavía" con saldo, "Quitar saldo" y los archivados. Y las
 * capturas del celular y la computadora:
 *   ./gradlew :composeApp:desktopTest --tests '*BajasShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class BajasShots {

    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Celulares Bladimir", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                modTaller = false, modImei = false, modVariants = false, taxRate = 0.0,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            r.saveUser(null, "Ana Martínez", "2468", Roles.SELLER, true)
            val cover = r.saveProduct(ProductDraft(null, "Cover iPhone 15 Pro Max", "7460010", null, null, 15_000, 35_000, 30.0, 0.0, "und", true, true, null, ""))
            val juan = r.saveClient(null, "Juan Pérez", "809-555-1234", "", "", "", "")
            r.saveClient(null, "María Gómez", "809-555-0101", "", "", "", "")
            r.saveClient(null, "Pedro Núñez", "809-555-0303", "", "", "", "")
            // Juan compró varias veces; un cover que devolvió quedó como saldo a favor.
            val p = r.productById(cover)!!
            val c = r.clientById(juan)!!
            repeat(3) { r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 35_000, null) }
            r.giveClientCredit(juan, 35_000, "Devolución venta #0002")
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun ana(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana Martínez" }
    private fun client(g: AppGraph, name: String) = g.repo.db.clientQueries.selectAll().executeAsList().first { it.name == name }

    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) throw AssertionError("No salió: $what")
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { has(hasTestTag(tag)) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.click(text: String, scroll: Boolean = true) =
        onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().also { if (scroll) runCatching { it.performScrollTo() } }.performClick()

    private fun ComposeUiTest.start(g: AppGraph, setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = admin(g)
                a.selectTab(Screen.More)
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    /** Lo que se ve (con -Dscreenshots y -Dguia), a 1 punto por dp. */
    private fun ComposeUiTest.shot(name: String) {
        settle(); Thread.sleep(300); settle()
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val img = Image.makeFromBitmap((this as SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        guia?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(d, "$name.webp").writeBytes(it.bytes) } }
    }

    // ---------------- Usuario: desactivar y reactivar ----------------

    @Test fun usuarioPc() = runDesktopComposeUiTest(1280, 900) { usuario("pc") }
    @Test fun usuarioCelular() = runDesktopComposeUiTest(412, 1640) { usuario("celular") }

    private fun ComposeUiTest.usuario(suffix: String) {
        val g = graph("bajas-usuario-$suffix")
        val ana = ana(g)
        start(g) { it.open(Screen.UserDetail(ana.id)) }
        waitTag("usuario-acceso")
        waitText("Puede entrar con su PIN")
        waitTag("usuario-desactivar")
        // Ana no vendió ni ponchó nada todavía: sale "Eliminar usuario".
        waitTag("usuario-eliminar")
        shot("bajas-usuario-$suffix")
        onNodeWithTag("usuario-desactivar").performClick(); settle()
        waitTag("desactivar-dialogo")
        waitText("¿Desactivar a Ana Martínez?")
        waitText("Sale de las listas (vendedor, técnico, ponchador).")
        shot("bajas-usuario-confirmar-$suffix")
        onNodeWithTag("desactivar-ok").performClick(); settle()
        until("se desactivó") { g.repo.db.appUserQueries.selectById(ana.id).executeAsOne().active == 0L }
        waitTag("usuario-reactivar")
        waitText("No puede entrar en ningún equipo")
        assertFalse(Hr.loginUsers(g.repo.users.value).any { it.id == ana.id }, "ya no sale para entrar")
        // Reactivar: vuelve a entrar.
        onNodeWithTag("usuario-reactivar").performClick(); settle()
        until("se reactivó") { g.repo.db.appUserQueries.selectById(ana.id).executeAsOne().active == 1L }
        waitTag("usuario-desactivar")
        g.repo.close()
    }

    @Test
    fun noSeDesactivaASiMismo() = runDesktopComposeUiTest(412, 1250) {
        val g = graph("bajas-yo")
        start(g) { it.open(Screen.UserDetail(admin(g).id)) }
        waitTag("usuario-acceso")
        waitText("No puedes desactivarte a ti mismo")
        assertFalse(has(hasTestTag("usuario-desactivar")))
        g.repo.close()
    }

    // ---------------- Cliente: menú, archivar con saldo y quitar saldo ----------------

    @Test fun clientePc() = runDesktopComposeUiTest(1280, 900) { cliente("pc") }
    @Test fun clienteCelular() = runDesktopComposeUiTest(412, 1250) { cliente("celular") }

    private fun ComposeUiTest.cliente(suffix: String) {
        val g = graph("bajas-cliente-$suffix")
        val juan = client(g, "Juan Pérez")
        start(g) { it.open(Screen.ClientDetail(juan.id)) }
        waitTag("ficha-saldo")
        waitTag("saldo-quitar")
        shot("saldo-quitar-boton-$suffix")
        // El menú ⋮: Editar, Archivar cliente y Eliminar (gris: tiene ventas).
        onNodeWithTag("cliente-menu").performClick(); settle()
        waitText("Archivar cliente")
        waitText("(tiene ventas)")
        shot("bajas-cliente-menu-$suffix")
        click("Archivar cliente", scroll = false); settle()
        // Tiene saldo a favor: primero hay que devolvérselo o quitárselo.
        waitTag("cliente-bloqueado")
        waitText("No se puede archivar todavía")
        shot("bajas-cliente-bloqueado-$suffix")
        onNodeWithTag("bloqueo-quitar").performClick(); settle()
        // "Quitar saldo a favor": Todo, el motivo con sus atajos y la nota amarilla.
        waitTag("quitar-monto")
        waitText("No sale dinero de la caja")
        click("Se puso por error", scroll = false); settle()
        waitText("Quitar RD$350.00")
        shot("saldo-quitar-$suffix")
        onNodeWithTag("quitar-ok").performClick(); settle()
        until("se quitó el saldo") { g.repo.db.clientCreditQueries.balanceOf(juan.id).executeAsOne() == 0L }
        val last = g.repo.db.clientCreditQueries.byClient(juan.id).executeAsList().first()
        assertEquals(ClientCredits.REMOVED, last.kind)
        assertEquals("Se puso por error", last.note)
        assertEquals("Bladimir", last.userName)
        waitText("Quitado · “Se puso por error”")
        shot("saldo-quitar-historial-$suffix")
        // Ahora sí se archiva.
        onNodeWithTag("cliente-menu").performClick(); settle()
        click("Archivar cliente", scroll = false); settle()
        waitText("¿Archivar a Juan Pérez?")
        click("Archivar", scroll = false); settle()
        until("se archivó") { g.repo.db.clientQueries.selectById(juan.id).executeAsOne().archived == 1L }
        g.repo.close()
    }

    // ---------------- Clientes: ver archivados y recuperar ----------------

    @Test fun archivadosPc() = runDesktopComposeUiTest(1280, 800) { archivados("pc") }
    @Test fun archivadosCelular() = runDesktopComposeUiTest(412, 900) { archivados("celular") }

    private fun ComposeUiTest.archivados(suffix: String) {
        val g = graph("bajas-archivados-$suffix")
        val pedro = client(g, "Pedro Núñez")
        runBlocking { g.repo.setClientArchived(pedro.id, true) }
        val app = start(g) { it.open(Screen.Clients) }
        waitTag("ver-archivados")
        waitText("Ver archivados (1)")
        // El archivado no sale en la lista ni al elegir cliente en Vender.
        assertFalse(has(hasText("Pedro Núñez")))
        shot("bajas-clientes-archivados-$suffix")
        onNodeWithTag("ver-archivados").performClick(); settle()
        waitText("Clientes archivados")
        waitText("Pedro Núñez")
        click("Pedro Núñez", scroll = false); settle()
        waitText("Cliente archivado")
        click("Recuperar", scroll = false); settle()
        until("se recuperó") { g.repo.db.clientQueries.selectById(pedro.id).executeAsOne().archived == 0L }
        assertTrue(app.repo.clients.value.any { it.id == pedro.id && it.archived == 0L })
        g.repo.close()
    }
}
