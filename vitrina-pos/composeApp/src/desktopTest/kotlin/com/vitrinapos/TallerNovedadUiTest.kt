package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.RepairNews
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.ui.screens.RepairNewsPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Novedad al cliente en el taller: "⏳ 3 días sin novedad · Enviar" en la lista (después de N días, configurable, nunca en
 * los listos), la ventana "Enviar novedad al cliente" (mensajes rápidos, texto, entrega estimada) que la envía, y el
 * recordatorio que se quita al enviarla. En la computadora y el celular.
 *   Capturas: ./gradlew :composeApp:desktopTest --tests '*TallerNovedadUiTest*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class TallerNovedadUiTest {
    /** El taller de las maquetas con el Xiaomi de REP-0003 en diagnóstico desde hace 3 días (sin novedad). */
    private fun seed(name: String): Pair<TallerTableroShots.Data, Long> {
        val d = TallerTableroShots.seed(name)
        val r = d.g.repo
        val xiaomi = r.repairs.value.first { it.number == 3L }.id
        val ms = Time.now() - 3 * 86_400_000L
        r.driver.execute(null, "UPDATE repairEvent SET createdAt = $ms WHERE repairId = $xiaomi", 0)
        r.driver.execute(null, "UPDATE repairOrder SET createdAt = $ms, updatedAt = $ms WHERE id = $xiaomi", 0)
        r.driver.notifyListeners("repairOrder", "repairEvent")
        return d to xiaomi
    }

    @Test
    fun recordatorioYEnviarDesdeLaLista() {
        for (phone in listOf(false, true)) {
            val (d, xiaomi) = seed("taller-novedad-ui")
            app(d.g, phone, { it.selectTab(Screen.Taller) }) { app ->
                waitFor { has("REP-0003") }
                // Solo el que lleva 3 días sin novedad (no los listos, ni el que cambió de estado ayer).
                waitFor { has(RepairNews.staleText(3)) }
                assertEquals(1, onAllNodesWithText("sin novedad", substring = true).fetchSemanticsNodes().size)
                onNode(hasTestTag("sin-novedad")).tap(); settle()
                waitFor { has("Enviar novedad al cliente") }
                onNode(hasText("Redmi 12", substring = true) and hasText("sigue", substring = true)).assertExists()
                onNode(hasTestTag("novedad-rapida-1")).tap(); settle()
                onNode(hasTestTag("novedad-enviar")).tap(); settle()
                waitFor { RepairNews.last(runBlocking { app.repo.repairEvents(xiaomi) })?.note == RepairNews.defaults[1] }
                waitFor { !has("Enviar novedad al cliente") }
                // Se quita el recordatorio.
                waitFor { !has(RepairNews.staleText(3)) }
                assertEquals("Bladimir", RepairNews.last(runBlocking { app.repo.repairEvents(xiaomi) })!!.userName)
            }
            d.g.repo.close()
        }
    }

    @Test
    fun enviarDesdeLaOrdenConOtroTextoYOtraEntrega() {
        val (d, _) = seed("taller-novedad-orden-ui")
        app(d.g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(d.iphone)) }) { app ->
            waitFor { has("💬 Enviar novedad al cliente") }
            onNode(hasTestTag("enviar-novedad-orden")).tap(); settle()
            waitFor { has("MENSAJES RÁPIDOS") }
            onNode(hasSetTextAction() and hasTestTag("novedad-texto")).performTextReplacement("La pantalla nueva llega mañana; la ponemos y te avisamos."); settle()
            onNode(hasTestTag("novedad-entrega")).tap(); settle()
            waitFor { has("Mañana") }
            onNode(hasTestTag("novedad-enviar")).tap(); settle()
            val eta = Time.addDays(Time.startOfDay(), 1) + 18 * 3_600_000L
            waitFor { app.repo.repairs.value.first { it.id == d.iphone }.estimatedAt == eta }
            val news = RepairNews.last(runBlocking { app.repo.repairEvents(d.iphone) })
            assertNotNull(news)
            assertEquals("La pantalla nueva llega mañana; la ponemos y te avisamos.", news.note)
            // En el historial de la orden.
            waitFor { has("💬 Novedad al cliente") }
        }
        d.g.repo.close()
    }

    @Test
    fun nuncaNoRecuerda() {
        val (d, xiaomi) = seed("taller-novedad-nunca-ui")
        runBlocking { d.g.repo.updateSettings { it.copy(repairNewsDays = 0) } }
        app(d.g, false, { it.selectTab(Screen.Taller) }) {
            waitFor { has("REP-0003") }
            settle()
            assertTrue(!has("sin novedad", substring = true))
        }
        assertNull(RepairNews.staleDays(runBlocking { d.g.repo.repairById(xiaomi) }!!, d.g.repo.db.repairQueries.openEvents().executeAsList(), 0))
        d.g.repo.close()
    }

    // ---------------- Capturas ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(Screen.Taller)
                if (screen != Screen.Taller) app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val (d, xiaomi) = seed("taller-novedad-shots")
        val g = d.g
        val edited = "Seguimos trabajando con tu equipo. La falla está en la placa y estamos haciendo pruebas para repararla bien. No te preocupes, te avisamos en cuanto esté listo."
        data class S(val name: String, val screen: Screen, val sizes: List<String>, val pre: () -> Unit)
        val list = listOf(
            S("1-lista-recordatorio", Screen.Taller, listOf("pc", "cel")) {},
            S("2-enviar-novedad", Screen.Taller, listOf("pc", "cel")) { RepairNewsPreview.listFor = xiaomi; RepairNewsPreview.text = edited; RepairNewsPreview.eta = true; RepairNewsPreview.online = true },
            S("3-orden-boton", Screen.RepairDetail(xiaomi), listOf("pc")) {},
        )
        val guide = mapOf("2-enviar-novedad-pc" to "taller-novedad-pc", "2-enviar-novedad-cel" to "taller-novedad-celular", "1-lista-recordatorio-pc" to "taller-novedad-recordatorio-pc")
        try {
            for (s in list) for (suffix in s.sizes) {
                val (w, h) = if (suffix == "pc") 1440 to 900 else 412 to 892
                RepairNewsPreview.clear(); g.repo.metaPut("taller.vista", "lista"); s.pre()
                if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.screen) { img ->
                    File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gname = guide["${s.name}-$suffix"]
                if (guia != null && gname != null) {
                    RepairNewsPreview.clear(); s.pre()
                    shot(g, w, h, 1f, s.screen) { img -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gname.webp").writeBytes(it.bytes) } }
                }
            }
            // Después de enviarla: el historial de la orden con la novedad.
            if (dir != null) {
                RepairNewsPreview.clear()
                runBlocking { g.repo.sendRepairNews(xiaomi, edited) }
                shot(g, 1440, 1300, 1.4f, Screen.RepairDetail(xiaomi)) { img -> File(dir, "4-orden-historial-pc.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                shot(g, 1440, 900, 1.4f, Screen.Taller) { img -> File(dir, "5-lista-sin-recordatorio-pc.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            RepairNewsPreview.clear()
            g.repo.close()
        }
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2400 else 1440 to 1400
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
