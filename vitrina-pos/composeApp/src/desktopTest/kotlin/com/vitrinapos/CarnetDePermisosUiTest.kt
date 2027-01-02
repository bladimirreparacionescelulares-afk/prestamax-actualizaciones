package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AuthAction
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.StaffCards
import com.vitrinapos.data.Time
import com.vitrinapos.data.WholesaleInfo
import com.vitrinapos.data.authLogs
import com.vitrinapos.data.ensureStaffCardSeed
import com.vitrinapos.data.logAuthorization
import com.vitrinapos.data.newStaffCards
import com.vitrinapos.data.setStaffCard
import com.vitrinapos.data.setStaffCards
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.StaffCardPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Carnet de permisos (la maqueta aprobada): la ventana que pide permiso con el lector de códigos (el carnet impreso y Mi
 * carnet), el carnet y el PIN de las acciones delicadas, Configuración → Carnet de permisos, la parte de la ficha (imprimir y
 * anular), Reportes → Autorizaciones, el PDF (que el QR y el código de barras se lean) y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*CarnetDePermisosUi*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class CarnetDePermisosUiTest {

    private fun graph(tag: String, on: Boolean = true): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true, phone = "809-555-0000",
                wholesaleOn = true, wholesalePct = 10, wholesaleRound = 1,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.saveUser(null, "Ana Martínez", "1122", Roles.ADMIN, true)
            val pedro = r.saveUser(null, "Pedro Gómez", "9753", Roles.SELLER, true)
            r.saveUser(null, "Luis Pérez", "1357", Roles.CASHIER, true)
            r.applyLocal(Op.SetUserPermissions(pedro, (Permissions.defaults(Roles.SELLER) + Permission.WHOLESALE).joinToString(",") { it.name }))
            r.applyLocal(Op.SetUserProfile(user(g, "Ana Martínez").id, "", "", "", "Administradora", 0, "", "", "", ""))
            r.applyLocal(Op.SetUserProfile(pedro, "", "", "", "Encargado", 0, "", "", "", ""))
            r.currentUser.value = user(g, "Bladimir Sánchez")
            if (on) r.setStaffCards(true, AuthAction.entries.filter { it.pinByDefault })
            r.setStaffCard(pedro, 1)
            val cat = r.saveCategory(null, "Granos", 0xFF8D6E63)
            r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "CE-1", cat, null, 3_800, 5_000, 200.0, 0.0, "und", true, true, null, "", wholesale = WholesaleInfo(min = 12.0)))
            r.saveProduct(ProductDraft(null, "Aceite Crisol caja 6", "CE-2", cat, null, 250_000, 290_000, 50.0, 0.0, "und", true, true, null, ""))
        }
        return g
    }

    private fun user(g: AppGraph, name: String) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == name }
    private fun AppGraph.p(name: String) = repo.db.productQueries.selectActive().executeAsList().first { it.name == name }

    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) {
                System.getProperty("screenshots")?.let { File(it, "arbol-$what.txt").writeText(onRoot(useUnmergedTree = true).printToString()) }
                throw AssertionError("No salió: $what")
            }
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { has(hasTestTag(tag)) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.click(text: String) = onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()

    /** El lector de códigos: cada número a 5 ms y Enter (como lo escribe un lector USB). true si alguien lo tomó. */
    private fun wedge(code: String): Boolean {
        var at = System.currentTimeMillis()
        code.forEach { ScanWedge.char(it, at); at += 5 }
        return ScanWedge.enter(at)
    }

    private fun ComposeUiTest.start(g: AppGraph, who: String, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset(); StaffCards.usedHere.clear()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = user(g, who)
                a.selectTab(Screen.Pos)
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    @Test
    fun elCajeroPasaElCarnetDelEncargado() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("carnet-lector")
        val r = g.repo
        val token = runBlocking { r.newStaffCards(listOf(user(g, "Pedro Gómez").id)) }.values.single()
        val app = start(g, "Luis Pérez")
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 2.0); settle()
        // Sin la ventana, el carnet no busca ni agrega nada en Vender.
        assertTrue(wedge(token)); settle()
        assertEquals(1, app.cart.size)
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("auth-carnet-zona")
        assertTrue(has(hasText("Pasa el carnet por el lector")))
        assertTrue(has(hasText("o escribe el PIN del encargado", substring = true)))
        // Un carnet cambiado no sirve (y lo dice).
        val bad = token.dropLast(1) + ((token.last() - '0' + 3) % 10)
        assertTrue(wedge(bad)); settle()
        waitText("Este carnet no sirve")
        assertFalse(app.cartWholesale)
        // El carnet de Pedro (encargado con el permiso): autorizado sin PIN (no es una acción delicada).
        assertTrue(wedge(token)); settle()
        until("autorizado") { app.cartWholesale }
        assertEquals("Pedro Gómez", app.cartWholesaleBy)
        assertEquals(1, app.cart.size, "lo leído no entró a la venta")
        until("anotado") { r.authLogs(0, Long.MAX_VALUE).any { it.method == StaffCards.CARD } }
        val log = r.authLogs(0, Long.MAX_VALUE).single()
        assertEquals(AuthAction.WHOLESALE.name, log.action); assertEquals("Luis Pérez", log.cashier); assertEquals("Pedro Gómez", log.byName); assertEquals(0L, log.withPin)
        g.repo.close()
    }

    @Test
    fun accionDelicadaPideCarnetYPin() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("carnet-pin")
        val r = g.repo
        runBlocking { r.setStaffCards(true, listOf(AuthAction.WHOLESALE)) }
        val token = runBlocking { r.newStaffCards(listOf(user(g, "Ana Martínez").id)) }.values.single()
        val app = start(g, "Luis Pérez")
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 2.0); settle()
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("auth-carnet-zona")
        assertTrue(wedge(token)); settle()
        waitTag("auth-carnet-leido")
        assertTrue(has(hasText("Esta acción pide también el PIN de Ana.")))
        // El PIN de otro (el de Bladimir) no sirve: es el de la dueña del carnet.
        onNodeWithTag("mayor-pin-campo").performTextInput("2468"); settle()
        onNodeWithTag("mayor-pin-aceptar").performClick(); settle()
        waitText("PIN incorrecto")
        assertFalse(app.cartWholesale)
        onNodeWithTag("mayor-pin-campo").performTextInput("1122"); settle()
        onNodeWithTag("mayor-pin-aceptar").performClick(); settle()
        until("autorizado") { app.cartWholesale }
        assertEquals("Ana Martínez", app.cartWholesaleBy)
        until("anotado") { r.authLogs(0, Long.MAX_VALUE).any { it.withPin == 1L } }
        assertEquals(StaffCards.CARD, r.authLogs(0, Long.MAX_VALUE).single().method)
        g.repo.close()
    }

    @Test
    fun miCarnetYElPinDeSiempre() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("carnet-mi")
        val r = g.repo
        val ana = user(g, "Ana Martínez")
        runBlocking { r.ensureStaffCardSeed(ana.id) }
        val fresh = user(g, "Ana Martínez")
        val code = StaffCards.phoneToken(fresh.staffCardSeed, r.settings.value.staffCardTag, fresh.id, fresh.staffCardNo, Time.now())
        val app = start(g, "Luis Pérez")
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 2.0); settle()
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("auth-carnet-zona")
        assertTrue(wedge(code)); settle()
        until("con Mi carnet") { app.cartWholesale }
        until("anotado") { r.authLogs(0, Long.MAX_VALUE).any { it.method == StaffCards.PHONE } }
        // El mismo código otra vez (una foto del celular) ya no sirve.
        app.toggleWholesale(); settle()
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("auth-carnet-zona")
        assertTrue(wedge(code)); settle()
        waitText("Ese código ya se usó")
        // El PIN sigue sirviendo como antes.
        onNodeWithTag("mayor-pin-campo").performTextInput("9753"); settle()
        onNodeWithTag("mayor-pin-aceptar").performClick(); settle()
        until("con el PIN") { app.cartWholesale && app.cartWholesaleBy == "Pedro Gómez" }
        until("anotado el PIN") { r.authLogs(0, Long.MAX_VALUE).any { it.method == StaffCards.PIN && it.byName == "Pedro Gómez" } }
        g.repo.close()
    }

    @Test
    fun apagadoTodoSigueIgual() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("carnet-apagado", on = false)
        val app = start(g, "Luis Pérez")
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 2.0); settle()
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("mayor-pin")
        assertTrue(has(hasText("Tú no tienes permiso. Pide a un encargado que ponga su PIN.")))
        assertFalse(has(hasTestTag("auth-carnet-zona")))
        g.repo.close()
    }

    @Test
    fun configuracionFichaYReporte() = runDesktopComposeUiTest(1440, 1000) {
        val g = graph("carnet-config")
        val r = g.repo
        val app = start(g, "Bladimir Sánchez") { it.open(Screen.StaffCardSettings) }
        waitTag("carnets-tarjeta")
        assertTrue(has(hasText("ESTAS ACCIONES PIDEN CARNET Y PIN")))
        assertTrue(has(hasText("Nadie tiene carnet impreso todavía")))
        // "Dar descuento" también pide carnet y PIN.
        onNodeWithTag("carnets-pin-DISCOUNT").performClick(); settle()
        onNodeWithTag("carnets-guardar").performClick(); settle()
        until("guardado") { AuthAction.DISCOUNT in StaffCards.pinActions(r.settings.value) }
        // Ya guardado: al volver atrás no pregunta "Salir sin guardar" (se veía en el video del 31 de diciembre).
        until("sin cambios pendientes") { app.unsaved == null }
        // La ficha de Pedro: imprimir su carnet (abre el PDF) y anularlo.
        val pedro = user(g, "Pedro Gómez")
        app.open(Screen.UserDetail(pedro.id)); settle()
        waitTag("ficha-carnet")
        waitText("Sin carnet impreso")
        onNodeWithTag("ficha-carnet-imprimir").performClick(); settle()
        until("impreso") { user(g, "Pedro Gómez").staffCardPrintedAt > 0 }
        until("el PDF") { app.current is Screen.PdfViewer }
        app.back(); settle()
        waitText("Carnet #1 · activo")
        onNodeWithTag("ficha-carnet-anular").performClick(); settle()
        onNodeWithTag("ficha-carnet-anular-si").performClick(); settle()
        until("anulado") { user(g, "Pedro Gómez").staffCardPrintedAt == 0L }
        waitText("Carnet #2 · anulado")
        // Le quitan "Puede autorizar con carnet".
        onNodeWithTag("ficha-carnet-switch").performClick(); settle()
        until("sin carnet") { !StaffCards.allowed(user(g, "Pedro Gómez")) }
        // Reportes → Autorizaciones.
        runBlocking {
            r.currentUser.value = user(g, "Luis Pérez")
            r.logAuthorization(AuthAction.VOID_SALE, "Venta #128", user(g, "Ana Martínez"), "Ana Martínez", StaffCards.CARD, withPin = true, cardNo = 3)
            r.currentUser.value = user(g, "Bladimir Sánchez")
        }
        app.open(Screen.Authorizations); settle()
        waitTag("autorizaciones")
        waitText("Venta #128")
        assertTrue(has(hasText("Anular una venta")))
        g.repo.close()
    }

    /** El PDF: el carnet solo y la hoja carta; el QR y el código de barras se leen y llevan lo mismo. */
    @Test
    fun elPdfDelCarnetSeLee() {
        val g = graph("carnet-pdf")
        val r = g.repo
        val ids = listOf("Ana Martínez", "Pedro Gómez", "Bladimir Sánchez").map { user(g, it).id }
        val tokens = runBlocking { r.newStaffCards(ids) }
        val users = r.db.appUserQueries.selectAll().executeAsList().associateBy { it.id }
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: Files.createTempDirectory("carnet-pdf").toFile()
        val s = r.settings.value
        fun card(id: Long) = com.vitrinapos.pdf.StaffCardPdf.Card(users[id]!!.name, users[id]!!.jobTitle.ifBlank { Roles.label(users[id]!!.role) }, null, tokens[id]!!,
            users[id]!!.staffCardNo, "23 dic 2026")
        val single = File(dir, "carnet-uno.pdf")
        g.platform.writePdf(single, com.vitrinapos.pdf.StaffCardPdf.W, com.vitrinapos.pdf.StaffCardPdf.H) { c -> com.vitrinapos.pdf.StaffCardPdf.single(c, s.businessName, null, card(ids[0])) }
        val sheet = File(dir, "carnets-hoja.pdf")
        g.platform.writePdf(sheet, 612f, 792f) { c -> com.vitrinapos.pdf.StaffCardPdf.sheet(c, s.businessName, null, ids.map(::card)) }
        g.platform.openPdf(single)!!.use { pages ->
            assertEquals(2, pages.count, "frente y reverso")
            val front = pages.render(0, 1400)
            File(dir, "carnet-frente.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap((front).asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            File(dir, "carnet-reverso.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap((pages.render(1, 1400)).asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertEquals(tokens[ids[0]], read(front, BarcodeFormat.QR_CODE), "el QR")
            assertEquals(tokens[ids[0]], read(front, BarcodeFormat.CODE_128), "el código de barras")
        }
        g.platform.openPdf(sheet)!!.use { pages ->
            assertEquals(1, pages.count)
            val img = pages.render(0, 1700)
            File(dir, "carnets-hoja.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap((img).asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }?.let { gd ->
                // En la Guía: solo la parte de arriba de la hoja (donde están los carnets).
                val full = org.jetbrains.skia.Image.makeFromBitmap((img).asSkiaBitmap())
                val top = org.jetbrains.skia.Surface.makeRasterN32Premul(1700, 1620).also { sf -> sf.canvas.drawImage(full, 0f, 0f) }.makeImageSnapshot()
                top.encodeToData(EncodedImageFormat.WEBP, 80)?.let { File(gd, "carnet-hoja-pdf.webp").writeBytes(it.bytes) }
            }
        }
        r.close()
    }

    private fun read(img: androidx.compose.ui.graphics.ImageBitmap, format: BarcodeFormat): String {
        val pm = img.toPixelMap()
        val px = IntArray(pm.width * pm.height) { i -> val c = pm[i % pm.width, i / pm.width]; (0xFF shl 24) or ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt() }
        val bmp = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(pm.width, pm.height, px)))
        return MultiFormatReader().decode(bmp, mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(format))).text
    }

    // ---------------- Capturas (como la maqueta: computadora y celular) ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            if (name in forGuide) guia?.let { gd -> img.encodeToData(EncodedImageFormat.WEBP, 80)?.let {
                File(gd, name.replace(Regex("-cel$"), "-celular") + ".webp").writeBytes(it.bytes) } }
        }
    }

    /** Las que van en la Guía de uso (1.10). */
    private val forGuide = setOf("carnet-configuracion-pc", "carnet-ficha-cel", "carnet-pedir-pc", "carnet-pedir-cel", "carnet-pin-cel", "carnet-mi-carnet-cel", "carnet-autorizaciones-pc")

    private fun shoot(g: AppGraph, name: String, who: String = "Bladimir Sánchez", celH: Int = 892, pc: Boolean = true, cel: Boolean = true, setup: (AppState, Boolean) -> Unit) {
        val app = @Composable { phone: Boolean -> App(g) { a -> a.repo.currentUser.value = user(g, who); setup(a, phone) } }
        if (pc) scene("$name-pc", 1440, 900, 1.4f) { app(false) }
        if (cel) scene("$name-cel", 412, celH, 2f) { app(true) }
    }

    @Test
    fun capturas() {
        val g = graph("carnet-shots")
        val r = g.repo
        val ana = user(g, "Ana Martínez")
        val pedro = user(g, "Pedro Gómez")
        runBlocking {
            r.newStaffCards(listOf(ana.id, pedro.id, user(g, "Bladimir Sánchez").id))
            r.newStaffCards(listOf(ana.id)); r.newStaffCards(listOf(ana.id))
            r.ensureStaffCardSeed(ana.id)
        }
        // Lo que sale en Autorizaciones · hoy.
        val today = Time.startOfDay()
        fun at(h: Int, m: Int) = today + (h * 60 + m) * 60_000L
        listOf(
            Op.LogAuthorization("s1", AuthAction.VOID_SALE.name, "Venta #128", "Luis Pérez", ana.id, ana.name, StaffCards.CARD, true, 3, "Caja 1", at(15, 15)),
            Op.LogAuthorization("s2", AuthAction.WHOLESALE.name, "Vender al por mayor", "Luis Pérez", pedro.id, pedro.name, StaffCards.PHONE, false, 1, "Caja 1", at(14, 40)),
            Op.LogAuthorization("s3", AuthAction.DISCOUNT.name, "Descuento de RD$290.00", "Carla Díaz", ana.id, ana.name, StaffCards.CARD, false, 3, "Caja 2", at(11, 5)),
            Op.LogAuthorization("s4", AuthAction.CASH_DIFF.name, "Cierre de caja", "Carla Díaz", null, "Bladimir Sánchez", StaffCards.PIN, false, 0, "Caja 2", at(9, 30)),
        ).forEach { r.applyLocal(it) }
        val arroz = g.p("Arroz Selecto 5 lb")
        val aceite = g.p("Aceite Crisol caja 6")
        fun AppState.fill() { clearCart(); cart.addAll(listOf(CartLine.of(arroz, 24.0), CartLine.of(aceite, 2.0))) }
        // 1 · Configuración → Carnet de permisos (y las autorizaciones de hoy al lado).
        shoot(g, "carnet-configuracion", celH = 1200) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.StaffCardSettings) }
        // 2 · La ficha de Ana.
        shoot(g, "carnet-ficha", celH = 900) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.UserDetail(ana.id)) }
        // 3 · El cajero toca "Por mayor" sin permiso.
        shoot(g, "carnet-pedir", who = "Luis Pérez", celH = 1000) { a, phone -> a.fill(); a.selectTab(Screen.Pos); if (phone) a.open(Screen.Checkout); a.wholesaleAsk = true }
        // 4 · Acción delicada: carnet + PIN (anular una venta de otro día).
        val sid = runBlocking { r.recordSale(listOf(CartLine.of(arroz, 4.0)), null, 0, PaymentMethods.CASH, 20_000, null) }
        StaffCardPreview.voidAsk = true; StaffCardPreview.pinStepUser = ana.id
        try { shoot(g, "carnet-pin", who = "Luis Pérez", celH = 900) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.SaleDetail(sid)) } }
        finally { StaffCardPreview.voidAsk = false; StaffCardPreview.pinStepUser = null }
        // 5 · Mi carnet en el celular de Ana (vertical).
        StaffCardPreview.now = today + 15 * 3_600_000L + 9_000
        try { shoot(g, "carnet-mi-carnet", who = "Ana Martínez", pc = false, celH = 892) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.MiCarnet) } }
        finally { StaffCardPreview.now = null }
        // 6 · Reportes → Autorizaciones.
        shoot(g, "carnet-autorizaciones", celH = 1000) { a, _ -> a.clearCart(); a.selectTab(Screen.Reports); a.open(Screen.Authorizations) }
        r.close()
    }
}
