package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Rongta
import com.vitrinapos.data.Scale
import com.vitrinapos.data.ScaleBackup
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleMode
import com.vitrinapos.data.Txp
import com.vitrinapos.ui.screens.ScaleOldPriceAlerts
import com.vitrinapos.ui.screens.ScaleSendPreview
import com.vitrinapos.ui.screens.offerScaleSend
import com.vitrinapos.ui.screens.scaleBackups
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Las mejoras de la báscula para la última prueba con la de verdad: la copia antes de "Reemplazar todo" y "Devolver la
 * báscula a como estaba", el aviso de precio viejo en Vender, enviar al cambiar un precio (preguntando o solo), lo que cabe
 * del nombre en la etiqueta y la bolita de la conexión. Con una báscula de mentira por la red (UDP en este equipo).
 * Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class BasculaMejorasUiTest {
    /**
     * Una báscula de mentira en este equipo que guarda por lugar, como la de verdad: d2 01 borra, d2 02 escribe 2 lugares,
     * d2 04 una página de teclas, d2 1a / d2 1b las leen. [silent]: no contesta nada (apagada).
     */
    class FakeUdpScale(stored: List<ByteArray?> = emptyList(), keys: List<ByteArray> = List(3) { ByteArray(Rongta.BODY) }) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getLoopbackAddress())
        @Volatile var silent = false
        val got: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())
        val slots = java.util.concurrent.ConcurrentHashMap<Int, ByteArray>().also { m -> stored.forEachIndexed { i, r -> if (r != null) m[i] = r.copyOf() } }
        val keyPages: MutableList<ByteArray> = Collections.synchronizedList(keys.map { it.copyOf(Rongta.BODY) }.toMutableList())
        init {
            Thread {
                val buf = ByteArray(2048)
                while (!socket.isClosed) {
                    val p = DatagramPacket(buf, buf.size)
                    try { socket.receive(p) } catch (_: Exception) { break }
                    val f = buf.copyOf(p.length)
                    if (silent) continue
                    got += f
                    val data = f[0] == 0xd2.toByte()
                    val index = (f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)
                    val reply = when {
                        f[0] == 0x0e.toByte() && f[1] == 0x01.toByte() -> ByteArray(259).also { byteArrayOf(0x0e, 0x01, 0x00).copyInto(it); "RONGTA_PV2.0".encodeToByteArray().copyInto(it, 3) }
                        data && f[1] == Rongta.BEGIN.toByte() -> { slots.clear(); byteArrayOf(0x02) }
                        data && f[1] == Rongta.PLU.toByte() -> {
                            for (k in 0 until 2) {
                                val rec = f.copyOfRange(7 + k * Rongta.RECORD, 7 + (k + 1) * Rongta.RECORD)
                                if (rec.all { it == 0.toByte() }) slots.remove(2 * index + k) else slots[2 * index + k] = rec
                            }
                            byteArrayOf(0x02)
                        }
                        data && f[1] == Rongta.HOTKEYS.toByte() -> { keyPages[index - Rongta.HOTKEY_PAGE] = f.copyOfRange(7, 7 + Rongta.BODY); byteArrayOf(0x02) }
                        data && f[1] == Rongta.READ_PLU.toByte() -> ByteArray(263) { -1 }.also { r ->
                            f.copyInto(r, 0, 0, 7)
                            for (k in 0 until 2) slots[2 * index + k]?.copyInto(r, 7 + k * Rongta.RECORD)
                        }
                        data && f[1] == Rongta.READ_HOTKEYS.toByte() -> ByteArray(263).also { r -> f.copyInto(r, 0, 0, 7); keyPages[index - Rongta.HOTKEY_PAGE].copyInto(r, 7) }
                        else -> byteArrayOf(0x02)
                    }
                    socket.send(DatagramPacket(reply, reply.size, p.address, p.port))
                }
            }.apply { isDaemon = true; start() }
        }
        val port get() = socket.localPort
        fun names(): List<String> = slots.toSortedMap().values.mapNotNull { Rongta.parseRecord(it, 0)?.name }
        override fun close() { socket.close() }
    }

    /** Lo que tenía la báscula antes (cargado con MKPLU): bytes que Vitrina no escribe y teclas a su manera. */
    private fun oldTable(): Pair<List<ByteArray?>, List<ByteArray>> {
        val a = Rongta.record(ScaleItem(1, "Queso de freir", 25_000, 15, lf = 50), "22").also { r -> r[100] = 0x33 }
        val b = Rongta.record(ScaleItem(30, "Chinese cabbage", 9_000, 15, lf = 30), "22")
        val keys = List(3) { ByteArray(Rongta.BODY) }.also { k -> Rongta.bcd(30, 3).copyInto(k[0], 0); Rongta.bcd(50, 3).copyInto(k[0], 3) }
        return listOf(a, null, b) to keys
    }

    @BeforeTest
    fun start() { ScaleOldPriceAlerts.reset(); Txp.nameMax = Txp.NAME_MAX }

    @AfterTest
    fun clean() {
        ScaleSendPreview.reset(); ScaleSendPreview.port = null; ScaleSendPreview.dotEveryMs = null; ScaleSendPreview.dotCheck = null
        ScaleOldPriceAlerts.reset(); Txp.nameMax = Txp.NAME_MAX
    }

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    /** Espera de verdad (la báscula contesta en otro hilo) hasta [ms] milisegundos. */
    private fun ComposeUiTest.waitFor(ms: Long = 15_000, what: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { mainClock.advanceTimeBy(100); if (what()) return; Thread.sleep(30) }
        assertTrue(what(), "no pasó a tiempo")
    }

    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.hasTag(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.open(g: AppGraph, go: (AppState) -> Unit): () -> AppState {
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                go(a); app = a
            }
        }
        settle()
        return { app!! }
    }

    private fun toScaleSend(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }

    private fun id(g: AppGraph, name: String) = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == name }.id

    /** La báscula de mentira en 127.0.0.1 con su puerto. */
    private fun useFake(g: AppGraph, scale: FakeUdpScale) {
        ScaleSendPreview.port = scale.port
        runBlocking { g.repo.updateSettings { it.copy(scaleIp = "127.0.0.1") } }
    }

    /**
     * "Reemplazar todo" guarda antes una copia de lo que tenía la báscula; "Copias de la báscula" la muestra y "Devolver"
     * (con su pregunta) deja la báscula byte por byte como estaba, sin tocar los productos de Vitrina.
     */
    @Test
    fun copiaAntesDeReemplazarYDevolver() = runDesktopComposeUiTest(width = 1440, height = 1600) {
        val s = BasculaEnvioShots.sample("bascula-mejoras-copia")
        val (table, keys) = oldTable()
        FakeUdpScale(table, keys).use { scale ->
            useFake(s.g, scale)
            val app = open(s.g, ::toScaleSend)
            onNodeWithText("Reemplazar todo en la báscula").performClick()
            settle()
            onNodeWithText("Sí, reemplazar todo").performClick()
            waitFor { has("Listo: la báscula quedó igual a Vitrina") }
            assertEquals(18, scale.names().size)
            val copies = app().scaleBackups().list()
            assertEquals(1, copies.size)
            assertEquals(listOf("Queso de freir", "Chinese cabbage"), copies[0].rows().map { it.name })
            onNodeWithText("Entendido").performClick()
            settle()
            // Copias de la báscula (en la computadora, en la tarjeta de reemplazar todo).
            onNodeWithText("Copias de la báscula").performScrollTo().performClick()
            waitFor { has("2 productos · Queso de freir y Chinese cabbage") }
            onNodeWithText("Devolver").performClick()
            settle()
            onNodeWithText("Devolver la báscula a como estaba").assertExists()
            onNodeWithText("Los productos de Vitrina no cambian.").assertExists()
            val prices = s.g.repo.db.productQueries.selectActive().executeAsList().associate { it.id to it.price }
            onNodeWithText("Sí, devolverla").performClick()
            waitFor { has("Listo: la báscula quedó como estaba") }
            // Byte por byte: los mismos lugares (con el hueco) y las mismas teclas.
            assertEquals(setOf(0, 2), scale.slots.keys)
            table.forEachIndexed { i, r -> if (r != null) assertContentEquals(r, scale.slots[i]) }
            keys.indices.forEach { i -> assertContentEquals(keys[i], scale.keyPages[i]) }
            // Vitrina no cambió; lo anotado es lo que quedó en la báscula: el queso a 250.00 (Precio cambió).
            assertEquals(prices, s.g.repo.db.productQueries.selectActive().executeAsList().associate { it.id to it.price })
            val sent = s.g.repo.db.scaleSentQueries.all().executeAsList()
            assertEquals(listOf(id(s.g, "Queso de freir")), sent.map { it.productId })
            assertEquals(25_000, sent.single().price)
            // Antes de devolver también se guardó una copia (la de los 18).
            assertEquals(listOf(2, 18), app().scaleBackups().list().map { it.count }.sorted())
            onNodeWithText("Entendido").performClick()
            settle()
            // Apagada: no hay copia y pregunta antes de reemplazar.
            scale.silent = true
            onNodeWithText("Reemplazar todo en la báscula").performClick()
            settle()
            onNodeWithText("Sí, reemplazar todo").performClick()
            waitFor { has("No pude leer la báscula para guardar una copia. ¿Reemplazar igual?") }
            onNodeWithText("Sí, reemplazar igual").assertExists()
            onNodeWithText("Cancelar").performClick()
            settle()
            assertFalse(has("¿Reemplazar igual?"))
        }
        s.g.repo.close()
    }

    /** En el celular, "Copias de la báscula" está en el menú ⋮ (sin copias, lo dice). */
    @Test
    fun copiasEnElMenuDelCelular() = runDesktopComposeUiTest(width = 412, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-mejoras-menu")
        BasculaEnvioShots.withIp(s.g)
        ScaleSendPreview.dotCheck = { true }
        open(s.g, ::toScaleSend)
        onNodeWithContentDescription("Más").performClick()
        settle()
        onNodeWithText("Copias de la báscula").performClick()
        waitFor { has("Todavía no hay copias.") }
        onNodeWithText("Cerrar").performClick()
        settle()
        s.g.repo.close()
    }

    private fun label(item: Int, hundredths: Int): String {
        val d12 = "22" + item.toString().padStart(5, '0') + hundredths.toString().padStart(5, '0')
        return d12 + Scale.checkDigit(d12)
    }

    /**
     * En Vender, la etiqueta del queso (Precio cambió: la báscula tiene 250.00 y Vitrina 265.00) se cobra con el precio de
     * Vitrina y sale "La báscula tiene un precio viejo en Queso de freir · Actualizar"; Actualizar manda solo ese. El mismo
     * producto no avisa otra vez en 10 minutos; sin IP, Actualizar abre "Enviar a la báscula".
     */
    @Test
    fun avisoDePrecioViejoEnVender() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = BasculaEnvioShots.sample("bascula-mejoras-vender")
        BasculaEnvioShots.withIp(s.g)
        val app = open(s.g) { a -> a.selectTab(Screen.Pos) }
        val fake = BasculaFinalTest.FakeLink()
        ScaleSendPreview.link = fake
        assertTrue(app().addScaleCode(label(1, 127), app().repo.products.value))
        settle()
        val line = app().cart.single()
        assertEquals(1.27, line.units)
        assertEquals((1.27 * 26_500).toLong(), line.amount, "se cobra el precio de Vitrina")
        onNodeWithText("La báscula tiene un precio viejo en Queso de freir").assertExists()
        onNodeWithText("Actualizar").performClick()
        waitFor { fake.got.isNotEmpty() }
        assertEquals(listOf(1), fake.got.single().map { it.code })
        assertEquals(ScaleMode.UPDATE, fake.modes.single())
        waitFor { has("Listo: Queso de freir ya está en la báscula") }
        // Jamón picado (también con precio viejo): avisa una vez; la segunda etiqueta, no.
        app().addScaleCode(label(3, 88), app().repo.products.value)
        settle()
        onNodeWithText("La báscula tiene un precio viejo en Jamón picado").assertExists()
        settle(); settle(); settle(); settle()
        app().addScaleCode(label(3, 91), app().repo.products.value)
        settle()
        assertFalse(has("precio viejo en Jamón picado"), "no se repite en 10 minutos")
        assertEquals(3, app().cart.size)
        // Uno al día (Salami) no avisa.
        app().addScaleCode(label(2, 50), app().repo.products.value)
        settle()
        assertFalse(has("precio viejo"))
        // Sin IP: Actualizar abre la pantalla de la báscula.
        runBlocking { s.g.repo.updateSettings { it.copy(scaleIp = "") } }
        app().addScaleCode(label(5, 120), app().repo.products.value)
        settle()
        onNodeWithText("La báscula tiene un precio viejo en Pechuga de pollo").assertExists()
        onNodeWithText("Actualizar").performClick()
        settle()
        assertEquals(Screen.ScaleSend, app().current)
        assertEquals(1, fake.got.size)
        s.g.repo.close()
    }

    /**
     * Al cambiar el precio de un producto por peso: "¿Enviarlo a la báscula ahora?". Con "Enviar solo al cambiar un precio
     * (sin preguntar)" encendido (en la tarjeta de la báscula), se manda solo y sale el resultado arriba. "Editar en hoja"
     * ofrece "Enviar N cambios a la báscula".
     */
    @Test
    fun alCambiarUnPrecioPreguntaOEnviaSolo() = runDesktopComposeUiTest(width = 1440, height = 1300) {
        val s = BasculaEnvioShots.sample("bascula-mejoras-precio")
        BasculaEnvioShots.withIp(s.g)
        ScaleSendPreview.dotCheck = { true }
        val app = open(s.g, ::toScaleSend)
        val fake = BasculaFinalTest.FakeLink()
        // 1. Preguntando: cambia el precio del salami.
        app().open(Screen.ProductForm(id(s.g, "Salami Induveca")))
        waitFor { has("Precio por libra *") }
        onNodeWithText("Precio por libra *").performTextClearance()
        onNodeWithText("Precio por libra *").performTextInput("180")
        settle()
        onNodeWithText("Guardar").performClick()
        waitFor { app().scaleAsk != null }
        waitFor { has("¿Enviarlo a la báscula ahora?") }
        onNodeWithText("Después").performClick()
        settle()
        assertTrue(fake.got.isEmpty())
        // 2. El interruptor de este equipo.
        assertFalse(app().settingsNow.scaleAutoSend)
        onNodeWithText("Enviar solo al cambiar un precio (sin preguntar)").assertExists()
        onNodeWithTag("enviar-solo").performClick()
        waitFor { app().settingsNow.scaleAutoSend }
        // 3. Sin preguntar: cambia el precio del jamón y se manda solo.
        ScaleSendPreview.link = fake
        app().open(Screen.ProductForm(id(s.g, "Jamón picado")))
        waitFor { has("Precio por libra *") }
        onNodeWithText("Precio por libra *").performTextClearance()
        onNodeWithText("Precio por libra *").performTextInput("130")
        settle()
        onNodeWithText("Guardar").performClick()
        waitFor { fake.got.isNotEmpty() }
        assertNull(app().scaleAsk)
        assertEquals(listOf("Jamón picado"), fake.got.single().map { it.name })
        assertEquals(13_000, fake.got.single().single().price)
        waitFor { has("Listo: Jamón picado ya está en la báscula") }
        // 4. Editar en hoja: con el interruptor apagado ofrece "Enviar 2 cambios a la báscula".
        runBlocking { s.g.repo.updateSettings { it.copy(scaleAutoSend = false) } }
        // La configuración de la pantalla se pone al día un instante después (en otro hilo): se espera a que se vea apagado,
        // si no, "offerScaleSend" todavía lo ve encendido y lo manda solo sin ofrecer el botón.
        waitFor { !app().settingsNow.scaleAutoSend }
        app().offerScaleSend(listOf(id(s.g, "Queso de freir"), id(s.g, "Longaniza")), "Listo: se guardaron 3 cambios")
        waitFor { has("Listo: se guardaron 3 cambios") && has("Enviar 2 cambios a la báscula") }
        onNodeWithText("Enviar 2 cambios a la báscula").performClick()
        waitFor { fake.got.size == 2 }
        assertEquals(setOf("Queso de freir", "Longaniza"), fake.got[1].map { it.name }.toSet())
        waitFor { has("Listo: 2 productos ya están en la báscula") }
        s.g.repo.close()
    }

    /**
     * En la ficha de un producto por peso: "14 de 24 letras caben en la etiqueta" y, si no cabe, "En la etiqueta saldrá: …"
     * en amarillo. En la lista de la báscula, "Nombre largo". Las letras se ajustan en la tarjeta de la báscula.
     */
    @Test
    fun loQueCabeDelNombre() = runDesktopComposeUiTest(width = 1440, height = 1300) {
        val s = BasculaEnvioShots.sample("bascula-mejoras-nombre")
        BasculaEnvioShots.withIp(s.g)
        ScaleSendPreview.dotCheck = { true }
        runBlocking {
            s.g.repo.saveProduct(ProductDraft(null, "Queso de freir blanco tipo campesino", "", null, null, 0, 30_000, 10.0, 0.0, "lb", true, true, null, "",
                scale = ScaleInfo("00025", 10)))
        }
        val app = open(s.g, ::toScaleSend)
        assertEquals(1, onAllNodesWithText("Nombre largo").fetchSemanticsNodes().size)
        // La ficha: cuenta las letras mientras se escribe.
        app().open(Screen.ProductForm(weighed = true))
        waitFor { has("Nombre del producto *") }
        onNodeWithText("Nombre del producto *").performTextInput("Queso de freir")
        settle()
        onNodeWithText("14 de 24 letras caben en la etiqueta").assertExists()
        onNodeWithText("Nombre del producto *").performTextInput(" blanco tipo campesino")
        settle()
        onNodeWithText("En la etiqueta saldrá: Queso de freir blanco").assertExists()
        onNodeWithText("36 letras: en la etiqueta caben 24").assertExists()
        app().unsaved = null
        app().back()
        settle()
        // Caben 30 (se ajusta en la tarjeta de la báscula): lo que se manda se corta en 30.
        repeat(6) { n -> onNodeWithText("+").performClick(); waitFor { app().settingsNow.scaleNameMax == Txp.NAME_MAX + n + 1 } }
        waitFor { Txp.nameMax == 30 }
        onNodeWithTag("letras-etiqueta").assertExists()
        assertEquals("Queso de freir blanco tipo", Txp.cleanName("Queso de freir blanco tipo campesino"))
        s.g.repo.close()
    }

    /** La bolita al lado de la IP, con la báscula de mentira: Buscando…, No responde (con Buscar en la red) y Conectada. */
    @Test
    fun bolitaDeLaConexion() = runDesktopComposeUiTest(width = 1440, height = 1100) {
        val s = BasculaEnvioShots.sample("bascula-mejoras-bolita")
        FakeUdpScale().use { scale ->
            scale.silent = true
            useFake(s.g, scale)
            ScaleSendPreview.dotEveryMs = 2_000
            open(s.g, ::toScaleSend)
            assertTrue(hasTag("bascula-buscando"))
            onNodeWithText("Buscando…").assertExists()
            waitFor { hasTag("bascula-no-responde") }
            onNodeWithText("No responde").assertExists()
            assertTrue(onAllNodesWithText("Buscar en la red").fetchSemanticsNodes().size >= 2, "en la bolita y el botón")
            assertFalse(has("No se pudo"), "la prueba sola no saca avisos de error")
            // Se enciende: a la siguiente vuelta sale Conectada (abre y cierra la sesión).
            scale.silent = false
            waitFor { hasTag("bascula-conectada") }
            onNodeWithText("Conectada").assertExists()
            val opens = scale.got.count { it[0] == 0x0e.toByte() && it[1] == 0x01.toByte() }
            assertTrue(opens >= 1)
            assertEquals(opens, scale.got.count { it[0] == 0x0e.toByte() && it[1] == 0x02.toByte() }, "cada prueba cierra su sesión")
        }
        s.g.repo.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = BasculaEnvioShots.sample("bascula-mejoras-capturas")
        val g = s.g
        BasculaEnvioShots.withIp(g)
        runBlocking {
            g.repo.saveProduct(ProductDraft(null, "Queso de freir blanco tipo campesino", "", null, null, 0, 30_000, 10.0, 0.0, "lb", true, true, null, "",
                scale = ScaleInfo("00019", 10)))
        }
        val ids = g.repo.db.productQueries.selectActive().executeAsList().associate { it.name to it.id }
        // Dos copias guardadas en este equipo.
        val (table, keys) = oldTable()
        val store = com.vitrinapos.data.ScaleBackups(File(g.platform.dataDir, "bascula-copias"))
        val day = com.vitrinapos.data.Time.startOfDay()
        store.save(ScaleBackup.of(com.vitrinapos.data.Time.addDays(day, -2) + 10 * 3_600_000L, "192.168.1.150", table, keys))
        store.save(ScaleBackup.of(day + 9 * 3_600_000L + 15 * 60_000L, "192.168.1.150",
            com.vitrinapos.data.ScaleSend.allItems(g.repo.db.productQueries.selectActive().executeAsList(), 5).map { Rongta.record(it.second, "22") }, keys))
        data class Shot(val name: String, val w: Int, val h: Int, val prep: () -> Unit = {}, val act: (AppState) -> Unit)
        val ok = { ScaleSendPreview.dotCheck = { true } }
        val shots = listOf(
            Shot("1-copias-pc", 1440, 1000, prep = { ok(); ScaleSendPreview.backups = true }, act = ::toScaleSend),
            Shot("1-copias-celular", 412, 900, prep = { ok(); ScaleSendPreview.backups = true }, act = ::toScaleSend),
            Shot("2-devolver-celular", 412, 900, prep = { ok(); ScaleSendPreview.restoreAsk = true }, act = ::toScaleSend),
            Shot("3-copia-no-se-pudo-celular", 412, 900, prep = { ok(); ScaleSendPreview.backupFailed = true }, act = ::toScaleSend),
            Shot("4-menu-celular", 412, 900, prep = { ok(); ScaleSendPreview.menu = true }, act = ::toScaleSend),
            Shot("5-lista-nombre-largo-pc", 1440, 1300, prep = ok, act = ::toScaleSend),
            Shot("5-lista-nombre-largo-celular", 412, 2600, prep = ok, act = ::toScaleSend),
            Shot("6-tarjeta-bascula-conectada-pc", 1440, 1700, prep = ok, act = { a -> a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }),
            Shot("6-tarjeta-bascula-no-responde-celular", 412, 2600, prep = { ScaleSendPreview.dotCheck = { false } }, act = ::toScaleSend),
            Shot("7-ficha-nombre-largo-celular", 412, 1300, prep = ok, act = { a -> a.open(Screen.ProductForm(ids.getValue("Queso de freir blanco tipo campesino"))) }),
            Shot("7-ficha-nombre-cabe-pc", 1440, 1100, prep = ok, act = { a -> a.open(Screen.ProductForm(ids.getValue("Queso de freir"))) }),
            Shot("8-vender-precio-viejo-celular", 412, 900, prep = { ScaleOldPriceAlerts.reset() },
                act = { a -> a.selectTab(Screen.Pos); a.addScaleCode(label(1, 127), a.repo.db.productQueries.selectActive().executeAsList()) }),
            Shot("8-vender-precio-viejo-pc", 1440, 900, prep = { ScaleOldPriceAlerts.reset() },
                act = { a -> a.selectTab(Screen.Pos); a.addScaleCode(label(1, 127), a.repo.db.productQueries.selectActive().executeAsList()) }),
            Shot("9-hoja-enviar-cambios-celular", 412, 900,
                act = { a -> a.selectTab(Screen.More); a.open(Screen.Inventory); a.offerScaleSend(listOf(ids.getValue("Queso de freir"), ids.getValue("Longaniza")), "Listo: se guardaron 3 cambios") }),
            Shot("9-enviarlo-ahora-precio-pc", 1440, 1000, prep = ok, act = { a -> toScaleSend(a); a.scaleAsk = AppState.ScaleAsk(ids.getValue("Jamón picado")) }),
        )
        for (sh in shots) {
            ScaleSendPreview.reset(); ScaleSendPreview.dotCheck = null
            sh.prep()
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        ScaleSendPreview.reset(); ScaleSendPreview.dotCheck = null
        g.repo.close()
    }
}
