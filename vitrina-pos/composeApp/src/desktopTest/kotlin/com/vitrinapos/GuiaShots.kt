package com.vitrinapos

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.vitrinapos.ui.screens.addByCode

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BankReconcile
import com.vitrinapos.data.Banks
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.TransferLine
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.WeighInfo
import com.vitrinapos.net.PublicPlan
import com.vitrinapos.net.PublicPlans
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.BankReconScreen
import com.vitrinapos.ui.screens.BanksScreen
import com.vitrinapos.ui.screens.CashFromBankDialog
import com.vitrinapos.ui.screens.CashScreen
import com.vitrinapos.ui.screens.CloudAccountScreen
import com.vitrinapos.ui.screens.CloudMode
import com.vitrinapos.ui.screens.DepositCashDialog
import com.vitrinapos.ui.screens.LoadedStatement
import com.vitrinapos.ui.screens.PayPayableDialog
import com.vitrinapos.ui.screens.PayablesScreen
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test

/**
 * Las capturas de la Guía de uso (/guia), con la app de verdad y un colmado de ejemplo. Quedan ya reducidas (WebP) en
 * la carpeta de la guía. Solo corre con -Dguia=CARPETA:
 *   ./gradlew :composeApp:desktopTest --tests '*GuiaShots*' -Dguia=$PWD/server/src/main/resources/guia/capturas
 * El nombre de cada captura es el que usa la sección: ![texto](nombre). Las que terminan en -celular salen angostas.
 */
class GuiaShots {
    private lateinit var dir: File

    /**
     * Pinta la pantalla de [w] x [h] (en dp) y la guarda en WebP: celular a 1.5x (618 px de ancho) y computadora a
     * 1.25x. [crop] = la parte de arriba a abajo (en dp) que se guarda, si no es toda.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, crop: IntRange? = null, frames: Int = 45, taps: List<Pair<Int, Int>> = emptyList(), content: @Composable () -> Unit) {
        val d = if (name.endsWith("-celular")) 1.5f else 1.25f
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(frames) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
            // [taps]: toques (en dp) cuando la pantalla ya está lista, por ejemplo elegir "Funda (100)" en una compra.
            taps.forEach { (x, y) ->
                val at = androidx.compose.ui.geometry.Offset(x * d, y * d)
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at)
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at)
                repeat(15) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
            }
            var img = sc.render(t)
            if (crop != null) {
                val top = (crop.first * d).toInt(); val height = ((crop.last - crop.first) * d).toInt()
                val surface = Surface.makeRasterN32Premul(img.width, height)
                surface.canvas.drawImageRect(img, Rect.makeXYWH(0f, top.toFloat(), img.width.toFloat(), height.toFloat()), Rect.makeWH(img.width.toFloat(), height.toFloat()))
                img = surface.makeImageSnapshot()
            }
            save(img, name)
        }
    }

    private fun save(img: Image, name: String) {
        listOf("webp", "png", "jpg").forEach { File(dir, "$name.$it").delete() }
        val webp = img.encodeToData(EncodedImageFormat.WEBP, 80)
        if (webp != null) File(dir, "$name.webp").writeBytes(webp.bytes)
        else File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        println("Guía: $name (${File(dir, "$name.webp").takeIf { it.exists() }?.length() ?: File(dir, "$name.png").length()} bytes)")
    }

    /** La app completa (con su menú), ya con un usuario adentro. */
    private fun shoot(g: AppGraph, name: String, w: Int, h: Int, crop: IntRange? = null, frames: Int = 45, taps: List<Pair<Int, Int>> = emptyList(), setup: (AppState) -> Unit) = scene(name, w, h, crop, frames, taps) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }; setup(app) }
    }

    /** La app completa y, encima, una ventana [over] (la categoría, la unidad…) con la app de esa pantalla. */
    private fun shootOver(g: AppGraph, name: String, w: Int, h: Int, crop: IntRange? = null, setup: (AppState) -> Unit, over: @Composable (AppState) -> Unit) =
        scene(name, w, h, crop) {
            var holder by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<AppState?>(null) }
            Box {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }; setup(app); holder = app }
                holder?.let { a -> CompositionLocalProvider(LocalAppState provides a) { VitrinaTheme(dark = false) { over(a) } } }
            }
        }

    /** Una pantalla suelta (con su ventana encima). */
    private fun bare(g: AppGraph, name: String, w: Int, h: Int, content: @Composable () -> Unit) = scene(name, w, h) {
        val scope = rememberCoroutineScope()
        val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } } }
        VitrinaTheme(dark = false) {
            CompositionLocalProvider(LocalAppState provides app) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test
    fun capturas() {
        dir = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() } ?: return
        // -Dguia.solo=pantalla: solo las de una sección (así no cambian las demás capturas).
        when (System.getProperty("guia.solo")) {
            "pantalla" -> pantalla()
            "caja" -> caja()
            "areas" -> areas()
            "rrhh" -> rrhh()
            "ponchador" -> ponchador()
            "parte4" -> parte4()
            // Solo las capturas con campos de fecha (ahora con el botón 📅 del calendario): la ficha nueva del empleado (8.1).
            "fechas" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-fechas").toFile()
                rrhh()
                listOf("rrhh-nuevo-celular").forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            // Solo la captura de "Elige tu plan" (1.1): se pinta la creación de la cuenta aparte y se copia esa sola.
            "plan" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-plan").toFile()
                crearLaCuenta()
                File(dir, "cuenta-plan-pc.webp").copyTo(File(keep, "cuenta-plan-pc.webp"), overwrite = true)
                dir = keep
            }
            // Solo la captura de Importar (4.4): la parte 4 se pinta aparte y se copia esa sola.
            "importar" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-importar").toFile()
                parte4()
                listOf("importar-pc", "importar-inicio-pc", "importar-pegar-pc", "importar-columnas-pc", "importar-guia-celular")
                    .forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            // Solo las capturas de la categoría, "¿Cómo lo vendes?" y vender varios de una vez (4.1, 4.2 y 2.1).
            "ventarapida" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-ventarapida").toFile()
                parte4()
                listOf("producto-ficha-celular", "producto-categoria-pc", "producto-unidad-celular", "vender-funda-celular", "vender-rapido-pc", "vender-20-pc")
                    .forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            // Solo las capturas de la menta (4.2, 4.3 y 4.5), sin tocar la ventana de Vender.
            "mentas" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-mentas").toFile()
                parte4()
                listOf("presentaciones-celular", "mentas-ficha-pc", "mentas-precio-celular", "mentas-existencia-celular", "ofertas-carrito-pc", "compra-celular")
                    .forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            // Solo las capturas de la ficha del producto (4.1, 4.2, 5.1 y 5.7), sin tocar las demás.
            "ficha" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-ficha").toFile()
                parte4(); bascula(); basculaMejoras()
                listOf("producto-ficha-celular", "producto-ficha-pc", "producto-categoria-pc", "producto-unidad-celular", "presentaciones-celular", "mentas-ficha-pc",
                    "mentas-precio-celular", "mentas-existencia-celular", "producto-peso-celular", "bascula-nombre-largo-celular")
                    .forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            // Solo la caja y Caja y bancos (3.1 y 3.4): el colmado se pinta aparte y se copian esas.
            "cajaybancos" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-cajaybancos").toFile()
                negocio()
                listOf("caja-celular", "caja-pc", "depositar-celular", "bancos-pc")
                    .forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            "escanear" -> escanear()
            "parte6" -> parte6()
            "parte7" -> parte7()
            "parte9" -> parte9()
            // Solo las dos capturas de la agenda de masajes (9.8).
            "masajes" -> {
                val keep = dir
                dir = Files.createTempDirectory("guia-masajes-solo").toFile()
                parte9()
                listOf("masajes-agenda-pc", "masajes-cita-celular").forEach { n -> File(dir, "$n.webp").copyTo(File(keep, "$n.webp"), overwrite = true) }
                dir = keep
            }
            // Solo las reservas en línea separadas (9.10): el lavadero y masajes, cada uno con su página.
            "reservas" -> reservas()
            "taller" -> taller()
            "parte10" -> parte10()
            "plantillas" -> plantillas()
            "ecfcompra" -> ecfcompra()
            "basculaenvio" -> basculaEnvio()
            "basculaverificar" -> basculaVerificar()
            "basculavender" -> basculaVender()
            "basculamejoras" -> basculaMejoras()
            "hoja" -> hoja()
            // Solo el pedido sugerido (4.14) y su captura de la farmacia (9.4).
            "pedido" -> {
                pedido()
                val keep = dir
                dir = Files.createTempDirectory("guia-pedido").toFile()
                parte9()
                File(dir, "farmacia-pedido-pc.webp").copyTo(File(keep, "farmacia-pedido-pc.webp"), overwrite = true)
                dir = keep
            }
            else -> { crearLaCuenta(); negocio(); bascula(); pantalla(); caja(); areas(); rrhh(); ponchador(); parte4(); escanear(); parte6(); parte7(); parte9(); reservas(); parte10(); plantillas(); ecfcompra(); basculaEnvio(); basculaVerificar(); basculaVender(); basculaMejoras(); hoja(); pedido() }
        }
    }

    /**
     * 2.1 y 5.7 · Escanear enseguida en Vender (una etiqueta de báscula en el carrito) y "Traer de la báscula" con un número
     * que en Vitrina tiene otro nombre (el caso de la tienda: el 1 era "Chinese Cabbage").
     */
    private fun basculaVender() {
        val g = VenderEscanearTest.sample("guia-bascula-vender")
        try {
            shoot(g, "vender-escanear-pc", 1280, 760, frames = 60) { a ->
                a.selectTab(Screen.Pos)
                a.addByCode(VenderEscanearTest.ARROZ, a.repo.products.value); a.addByCode(VenderEscanearTest.LABEL, a.repo.products.value)
            }
            runBlocking {
                val q = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Queso de freir" }
                g.repo.saveProduct(com.vitrinapos.data.ProductDraft(q.id, "Chinese Cabbage", q.code, null, null, 0, 25_000, 0.0, 0.0, "lb", true, true, null, "",
                    scale = com.vitrinapos.data.ScaleInfo("00001", 15)))
                g.repo.adjustStock(q.id, 20.0, "Conteo")
            }
            com.vitrinapos.ui.screens.ScaleSendPreview.importFile = com.vitrinapos.data.Txp.write(listOf(
                com.vitrinapos.data.ScaleItem(1, "Queso de freir", 25_000, 15), com.vitrinapos.data.ScaleItem(4, "Salami de pollo", 15_000, 10),
                com.vitrinapos.data.ScaleItem(5, "Queso blanco", 21_000, 12),
            ), "22")
            shoot(g, "bascula-traer-nombre-pc", 1280, 820, frames = 60) { a -> a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        } finally {
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            g.repo.close()
        }
    }

    /** 4.9: Escanear y crear (el celular con un producto del catálogo Vitrina y la computadora con el lector y la lista). */
    /** 5.7 · La báscula no guardó un producto (al comprobar), "¿Es el mismo producto?" al traer y "Buscar en la red". */
    private fun basculaVerificar() {
        val s = BasculaEnvioShots.sample("guia-bascula-verificar")
        val g = s.g
        fun send(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        try {
            BasculaEnvioShots.withIp(g)
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            com.vitrinapos.ui.screens.ScaleSendPreview.job = com.vitrinapos.ui.screens.ScaleJob("Enviando 1 producto…", 1, 1, tone = com.vitrinapos.data.ScaleSend.Tone.FAIL,
                result = "La báscula no guardó: Queso de Freir (4). Usa \"Reemplazar todo en la báscula\".")
            shoot(g, "bascula-no-guardo-celular", 412, 900, 240..660, frames = 60) { a -> send(a) }
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            com.vitrinapos.ui.screens.ScaleSendPreview.importFile = BasculaEnvioShots.twinFile()
            shoot(g, "bascula-mismo-producto-celular", 412, 900, 150..750, frames = 60) { a -> send(a) }
            // "Buscar en la red": encontró la báscula, con "Usar esta".
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            runBlocking { g.repo.updateSettings { it.copy(scaleIp = "") } }
            com.vitrinapos.ui.screens.ScaleSendPreview.scan = com.vitrinapos.ui.screens.ScaleScanState(running = false, done = 254, nets = listOf("192.168.1.x"), found = listOf("192.168.1.25"))
            bare(g, "bascula-buscar-celular", 412, 520) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) { com.vitrinapos.ui.screens.ScaleIpCard() }
            }
        } finally {
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            g.repo.close()
        }
    }

    /**
     * 5.7 · Las mejoras antes de entregar la báscula: la IP con su bolita (Conectada) y lo de este equipo, "Copias de la
     * báscula", el aviso de precio viejo en Vender y lo que cabe del nombre en la etiqueta.
     */
    private fun basculaMejoras() {
        val s = BasculaEnvioShots.sample("guia-bascula-mejoras")
        val g = s.g
        val p = com.vitrinapos.ui.screens.ScaleSendPreview
        fun send(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        try {
            BasculaEnvioShots.withIp(g)
            runBlocking {
                g.repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Queso de freir blanco tipo campesino", "", null, null, 0, 30_000, 10.0, 0.0, "lb", true, true, null, "",
                    scale = com.vitrinapos.data.ScaleInfo("00019", 10)))
            }
            val ids = g.repo.db.productQueries.selectActive().executeAsList().associate { it.name to it.id }
            val store = com.vitrinapos.data.ScaleBackups(File(g.platform.dataDir, "bascula-copias"))
            val day = com.vitrinapos.data.Time.startOfDay()
            val all = com.vitrinapos.data.ScaleSend.allItems(g.repo.db.productQueries.selectActive().executeAsList(), 5)
            store.save(com.vitrinapos.data.ScaleBackup.of(com.vitrinapos.data.Time.addDays(day, -2) + 10 * 3_600_000L, "192.168.1.150",
                all.take(3).map { com.vitrinapos.data.Rongta.record(it.second.copy(price = it.second.price - 500), "22") }, null))
            store.save(com.vitrinapos.data.ScaleBackup.of(day + 9 * 3_600_000L + 15 * 60_000L, "192.168.1.150", all.map { com.vitrinapos.data.Rongta.record(it.second, "22") }, null))
            p.reset(); p.dotCheck = { true }
            p.ipResult = true to "✓ Báscula conectada"
            shoot(g, "bascula-ip-pc", 1440, 900, 0..700, frames = 60) { a -> send(a) }
            p.reset(); p.backups = true
            shoot(g, "bascula-copias-celular", 412, 900, 150..760, frames = 60) { a -> send(a) }
            p.reset()
            com.vitrinapos.ui.screens.ScaleOldPriceAlerts.reset()
            shoot(g, "bascula-precio-viejo-celular", 412, 900, 0..420, frames = 60) { a ->
                a.selectTab(Screen.Pos)
                val d12 = "22000010012" + "7"
                a.addScaleCode(d12 + com.vitrinapos.data.Scale.checkDigit(d12), a.repo.db.productQueries.selectActive().executeAsList())
            }
            shoot(g, "bascula-nombre-largo-celular", 412, 2000, 1180..1462, frames = 60) { a -> a.open(Screen.ProductForm(ids.getValue("Queso de freir blanco tipo campesino"))) }
        } finally {
            p.reset(); p.dotCheck = null
            com.vitrinapos.ui.screens.ScaleOldPriceAlerts.reset()
            g.repo.close()
        }
    }

    /** 5.7 · Enviar los productos a la báscula de etiquetas (el colmado de la maqueta: 4 precios cambiaron y 2 nuevos). */
    private fun basculaEnvio() {
        val s = BasculaEnvioShots.sample("guia-bascula-envio")
        val g = s.g
        fun send(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        try {
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            shoot(g, "bascula-envio-pc", 1440, 900, frames = 60) { a -> send(a) }
            shoot(g, "bascula-aviso-celular", 412, 900, 0..420, frames = 60) { a -> a.selectTab(Screen.Home) }
            com.vitrinapos.ui.screens.ScaleSendPreview.importFile = BasculaEnvioShots.scaleFile()
            shoot(g, "bascula-traer-celular", 412, 900, 60..860, frames = 60) { a -> send(a) }
            // Directo por la red, con la IP de la báscula.
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            BasculaEnvioShots.withIp(g)
            shoot(g, "bascula-directo-pc", 1440, 900, frames = 60) { a -> send(a) }
            com.vitrinapos.ui.screens.ScaleSendPreview.ipResult = true to "✓ Báscula conectada"
            com.vitrinapos.ui.screens.ScaleSendPreview.dotCheck = { true }
            shoot(g, "bascula-ip-pc", 1440, 900, 0..700, frames = 60) { a -> send(a) }
            com.vitrinapos.ui.screens.ScaleSendPreview.dotCheck = null
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            com.vitrinapos.ui.screens.ScaleSendPreview.job = com.vitrinapos.ui.screens.ScaleJob("Enviando 14 productos…", 6, 14)
            shoot(g, "bascula-enviando-celular", 412, 900, 160..700, frames = 60) { a -> send(a) }
            // El menú ⋮ del celular con "Reemplazar todo en la báscula".
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            val ids = g.repo.db.productQueries.selectActive().executeAsList().associate { it.name to it.id }
            com.vitrinapos.ui.screens.ScaleSendPreview.menu = true
            shoot(g, "bascula-menu-celular", 412, 900, 0..640, frames = 60) { a -> send(a) }
            // ⋮ → "Hoja del teclado" y "Imprimir lista" (5.7), y la hoja como sale en el PDF.
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            com.vitrinapos.ui.screens.ScaleSendPreview.keyboard = true
            shoot(g, "bascula-hoja-teclado-celular", 412, 900, 60..860, frames = 60) { a -> send(a) }
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            com.vitrinapos.ui.screens.ScaleSendPreview.list = true
            shoot(g, "bascula-lista-celular", 412, 900, 200..700, frames = 60) { a -> send(a) }
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            hojaTecladoPdf(g)
            // Al guardar un producto por peso: "¿Enviarlo a la báscula ahora?".
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            shoot(g, "bascula-enviarlo-ahora-celular", 412, 900, 220..680, frames = 60) { a -> send(a); a.scaleAsk = AppState.ScaleAsk(ids.getValue("Queso de freir")) }
            // "Reemplazar todo": el tomate ya no se vende (estaba en la báscula), así que se borra de ella.
            runBlocking { g.repo.deleteProduct(ids.getValue("Tomate")) }
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            com.vitrinapos.ui.screens.ScaleSendPreview.replace = true
            shoot(g, "bascula-reemplazar-celular", 412, 900, 200..700, frames = 60) { a -> send(a) }
        } finally {
            com.vitrinapos.ui.screens.ScaleSendPreview.reset()
            g.repo.close()
        }
    }

    /** La hoja del teclado (con los productos, sin números) y la lista en hoja, pasadas a imagen para la guía (5.7). */
    private fun hojaTecladoPdf(g: AppGraph) {
        val s = g.repo.currentSettings()
        val rows = com.vitrinapos.data.ScaleSend.rows(g.repo.db.productQueries.selectActive().executeAsList(), emptyMap())
        val items = com.vitrinapos.data.ScaleKeyboard.items(rows, s.scaleCodeLen)
        val tmp = Files.createTempDirectory("guia-hoja-teclado").toFile()
        val paper = com.vitrinapos.data.ScaleKeyboard.Paper.CARTA
        val sheet = File(tmp, "hoja.pdf")
        g.platform.writePdf(sheet, paper.wPt, paper.hPt) { c ->
            com.vitrinapos.pdf.ScaleKeyboardPdf.drawSheet(c, com.vitrinapos.pdf.ScaleKeyboardPdf.Options(true, false, paper),
                com.vitrinapos.data.ScaleKeyboard.byKey(items), s.currencySymbol, s.businessName, "16/12/2026")
        }
        val list = File(tmp, "lista.pdf")
        val (lw, lh) = com.vitrinapos.pdf.ScaleKeyboardPdf.listSize(paper)
        g.platform.writePdf(list, lw, lh) { c -> com.vitrinapos.pdf.ScaleKeyboardPdf.drawList(c, paper, items, s.currencySymbol, s.businessName, "16/12/2026 5:15 p. m.") }
        fun render(f: File, dpi: Float, crop: java.awt.Rectangle?): Image = org.apache.pdfbox.Loader.loadPDF(f).use { d ->
            var img = org.apache.pdfbox.rendering.PDFRenderer(d).renderImageWithDPI(0, dpi)
            if (crop != null) img = img.getSubimage(crop.x, crop.y, crop.width, crop.height)
            val bytes = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
            Image.makeFromEncoded(bytes)
        }
        // La hoja: solo lo que se recorta y el pie (a 150 ppp).
        val l = com.vitrinapos.data.ScaleKeyboard.Layout(paper)
        fun px(mm: Double) = (mm / 25.4 * 150).toInt()
        save(render(sheet, 150f, java.awt.Rectangle(px(l.cutLeft - 6), px(l.titleY - 6), px(l.cutRight - l.cutLeft + 12), px(l.footerY - l.titleY + 10))), "bascula-hoja-teclado")
        save(render(list, 110f, java.awt.Rectangle(0, 0, (lw / 72 * 110).toInt(), (lh / 72 * 110 * 0.62f).toInt())), "bascula-lista-hoja")
        tmp.deleteRecursively()
    }

    /** 4.13 · Editar en hoja (el colmado de la maqueta: 9 cambios en 6 productos, Leche Rica por debajo del costo). */
    /** 4.14 · Pedido sugerido por proveedor (el colmado de la maqueta: Distribuidora Rica, Almacenes ABC y sin proveedor). */
    private fun pedido() {
        val s = PedidoSugeridoUiTest.sample("guia-pedido")
        val toReorder = { a: AppState -> a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.Reorder) }
        shoot(s.g, "pedido-proveedor-pc", 1280, 1180, frames = 70) { toReorder(it) }
        shoot(s.g, "pedido-proveedor-celular", 412, 1150, frames = 70) { toReorder(it) }
        val order = runBlocking {
            s.g.repo.savePurchaseOrder(null, s.rica, "", listOf(
                com.vitrinapos.data.SupplierOrders.orderLine(s.leche, 78.0, null, 5_800),
                com.vitrinapos.data.SupplierOrders.orderLine(s.jugo, 30.0, null, 4_000),
            ))
        }
        shoot(s.g, "pedido-compra-celular", 412, 1150, frames = 60) { a -> toReorder(a); a.open(purchaseOrderEntryFor(s.g, order)) }
        s.g.repo.close()
    }

    private fun hoja() {
        val s = HojaShots.sample("guia-hoja")
        val g = s.g
        val pv = com.vitrinapos.ui.screens.ProductSheetPreview
        fun prep() { pv.reset(); pv.pending = HojaShots.mockupEdits(s); pv.marked = HojaShots.marked(s) }
        try {
            prep(); pv.select = s.ids.getValue("Habichuela roja Goya 15 oz") to com.vitrinapos.data.SheetEdit.Col.STOCK; pv.editText = "24"
            shoot(g, "hoja-pc", 1440, 980, frames = 60) { a -> HojaShots.open(a) }
            prep(); pv.bulk = true; pv.bulkAmount = "5"
            shoot(g, "hoja-cambiar-varios-pc", 1440, 980, 100..880, frames = 60) { a -> HojaShots.open(a) }
            prep(); pv.save = true
            shoot(g, "hoja-guardar-pc", 1440, 980, 212..770, frames = 60) { a -> HojaShots.open(a) }
            prep(); pv.marked = emptySet(); pv.phoneCol = com.vitrinapos.data.SheetEdit.Col.PRICE
            shoot(g, "hoja-celular", 412, 900, frames = 60) { a -> HojaShots.open(a) }
        } finally {
            pv.reset()
            g.repo.close()
        }
    }

    /** 4.12 · Entrar mercancía desde la factura del suplidor (la factura de ejemplo de la Distribuidora Caribe). */
    private fun ecfcompra() {
        val s = EcfCompraShots.sample("guia-ecfcompra")
        val g = s.g
        fun goods(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived); a.open(Screen.EcfGoods(s.caribe)) }
        try {
            com.vitrinapos.ui.screens.EcfGoodsPreview.reset()
            shoot(g, "ecf-compra-lista-pc", 1440, 620) { a -> a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived) }
            shoot(g, "ecf-compra-entrar-pc", 1440, 1040, frames = 60) { a -> goods(a) }
            com.vitrinapos.ui.screens.EcfGoodsPreview.chooserLine = 2; com.vitrinapos.ui.screens.EcfGoodsPreview.chooserQuery = "salsa victo"
            shoot(g, "ecf-compra-elegir-celular", 412, 1000, 0..760, frames = 60) { a -> goods(a) }
            com.vitrinapos.ui.screens.EcfGoodsPreview.reset(); com.vitrinapos.ui.screens.EcfGoodsPreview.autoEnter = true
            shoot(g, "ecf-compra-listo-celular", 412, 900, 0..660, frames = 70) { a -> goods(a) }
        } finally {
            com.vitrinapos.ui.screens.EcfGoodsPreview.reset()
            g.repo.close()
        }
    }

    private fun escanear() {
        fun app(tag: String, desktop: Boolean): Pair<AppGraph, EscanearSample> {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val s = EscanearSample(g.repo).build(desktop)
            return g to s
        }
        val (g1, s1) = app("guia-escanear-cel", desktop = false)
        shoot(g1, "escanear-celular", 412, 820) { it.catalogApi = s1.catalog; it.scanOpen = s1.arroz; it.selectTab(Screen.Catalog); it.open(Screen.ScanCreate) }
        val (g3, s3) = app("guia-escanear-pc", desktop = true)
        shoot(g3, "escanear-pc", 1440, 860) { it.catalogApi = s3.catalog; it.wedgeSeen = true; it.scanOpen = s3.aceite; it.selectTab(Screen.Catalog); it.open(Screen.ScanCreate) }
    }

    /** 2.10: vender y cobrar en caja en una ferretería (el vendedor, la caja y la configuración). */
    private fun caja() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-caja").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val me = repo.deviceId
        lateinit var lines: List<CartLine>
        lateinit var juan: com.vitrinapos.db.Client
        var sent = 0L
        runBlocking {
            repo.saveSettings(BusinessType.HARDWARE.apply(repo.settings.value.copy(businessName = "Ferretería Los Pinos", onboarded = true, currencySymbol = "RD$",
                taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false).copy(ordersOn = true, orderExpiry = 120, orderDispatch = true)))
            repo.metaPut("deviceName", "Caja 1")
            repo.saveUser(null, "Ana", "1111", Roles.ADMIN, true)
            val luis = repo.saveUser(null, "Luis", "2222", Roles.SELLER, true)
            val carla = repo.saveUser(null, "Carla", "3333", Roles.SELLER, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
            suspend fun p(name: String, code: String, price: Long, stock: Double = 40.0) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 6 / 10, price, stock, 2.0, "und", true, true, null, "")))!!
            val taladro = p("Taladro DeWalt 20 V", "TAL-20", 895_000, 6.0)
            val brocas = p("Brocas para concreto (5)", "BRO-05", 45_000)
            val tarugos = p("Tarugos 1/4 (100)", "TAR-14", 18_000)
            val cemento = p("Cemento gris Titán", "CEM-42", 64_000, 200.0)
            val varillas = p("Varillas 3/8", "VAR-38", 35_000, 500.0)
            juan = repo.clientById(repo.saveClient(null, "Juan Méndez", "8095550147", "", "131000002", "", ""))!!
            val lara = repo.clientById(repo.saveClient(null, "Constructora Lara", "8095550199", "", "101000123", "", ""))!!
            lines = listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 1.0))
            fun order(l: List<CartLine>, client: com.vitrinapos.db.Client?, seller: Long, name: String, mins: Int, note: String = "", callName: String = "") =
                repo.applyLocal(Op.CreateOrder(java.util.UUID.randomUUID().toString(), l, client?.id, client?.name ?: "Consumidor final", client?.docId.orEmpty(), note, 0, null,
                    seller, name, "celular", Time.now() - mins * 60_000L, callName = callName))
            order(listOf(CartLine.of(tarugos, 1.0)), null, carla, "Carla", 116, callName = "María Pérez")
            order(listOf(CartLine.of(cemento, 20.0), CartLine.of(varillas, 40.0)), lara, luis, "Luis", 38, callName = "Ingeniero Ramírez")
            order(listOf(CartLine.of(cemento, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 3.0)), null, carla, "Carla", 9, callName = "Juan Martínez")
            sent = order(lines, juan, luis, "Luis", 2, "Lleva factura con RNC").let { it.jsonPrimitive.content.toLong() }
            // updateSettings parte de lo guardado en la base (repo.settings.value puede ir atrasado justo después de guardar).
            repo.updateSettings { it.copy(orderStations = com.vitrinapos.data.Orders.encodeStations(listOf(
                com.vitrinapos.data.OrderStation("celular-luis", "Celular de Luis", "Mostrador", sells = true, charges = false),
                com.vitrinapos.data.OrderStation("tableta-2", "Tableta pasillo 2", "Pasillo", sells = true, charges = false),
                com.vitrinapos.data.OrderStation(me, "Caja 1", "Computadora", sells = true, charges = true),
                com.vitrinapos.data.OrderStation("almacen", "Almacén", "Tableta", sells = false, charges = false, delivers = true),
            ))) }
        }
        fun app(name: String, w: Int, h: Int, user: String, crop: IntRange? = null, setup: (AppState) -> Unit) = scene(name, w, h, crop) {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == user }; setup(a) }
        }
        // Con la cuenta en la nube, como la mayoría de los negocios ("Llamar el pedido en la TV" funciona por la nube).
        repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
        app("caja-config-celular", 412, 880, "Ana", 0..770) { it.selectTab(Screen.Home); it.open(Screen.OrderSettings) }
        repo.metaPut("role", com.vitrinapos.data.NetRole.SOLO)
        app("caja-cobrar-pc", 1280, 800, "Ana") { it.selectTab(Screen.OrdersToCharge) }
        // El celular del vendedor: este equipo solo vende.
        runBlocking {
            repo.updateSettings { cur -> cur.copy(orderStations = com.vitrinapos.data.Orders.encodeStations(com.vitrinapos.data.Orders.stations(cur)
                .map { if (it.id == me) it.copy(charges = false) else it })) }
        }
        // Consumidor final: el vendedor escribe "¿A nombre de quién?".
        app("caja-vendedor-celular", 412, 880, "Luis", 0..760) { a ->
            a.cart.addAll(lines); a.setCartCallName("Pedro Gómez"); a.cartNote = "Lleva factura con RNC"
            a.selectTab(Screen.Pos); a.open(Screen.OrderNew)
        }
        // "Pedido enviado": el número y el nombre grandes.
        val uid = runBlocking { repo.orderById(sent)!!.uid }
        app("caja-enviado-celular", 412, 880, "Luis", 0..560) { a -> a.selectTab(Screen.Pos); a.open(Screen.OrderSent(uid)) }
        repo.close()
    }

    /** 8.1 a 8.3: Recursos Humanos (los empleados de Repuestos Sánchez, la ficha, permisos y vacaciones, el préstamo y el volante). */
    private fun rrhh() {
        val x = HrShots.sample()
        val g = x.g
        shoot(g, "rrhh-empleados-pc", 1280, 760, 0..620) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 0; it.open(Screen.Employees) }
        shoot(g, "rrhh-nuevo-celular", 412, 1180, 0..1120) {
            com.vitrinapos.ui.screens.HrPreview.prefill = com.vitrinapos.data.EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "", "Delivery",
                g.repo.areas.value.firstOrNull()?.id, Time.startOfDay(LocalDate(2026, 4, 2)), emergencyName = "Rosa", emergencyPhone = "829-555-0101",
                pay = com.vitrinapos.data.EmployeePay(1_800_000, 0.0, com.vitrinapos.data.Bonus.FORTNIGHTLY, com.vitrinapos.data.Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano"))
            it.open(Screen.EmployeeForm())
        }
        shoot(g, "rrhh-ficha-celular", 412, 1240, 0..1120) { it.open(Screen.EmployeeFile(x.carla)) }
        shoot(g, "rrhh-permisos-pc", 1280, 760, 0..640) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 2; it.open(Screen.Employees) }
        shoot(g, "rrhh-prestamo-celular", 412, 1000) { com.vitrinapos.ui.screens.HrPreview.dialog = "prestamo"; com.vitrinapos.ui.screens.HrPreview.amount = "9000"; it.open(Screen.EmployeeFile(x.carla)) }
        shoot(g, "rrhh-volante-celular", 412, 1000) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 4; com.vitrinapos.ui.screens.PayrollPreview.openUser = x.carla; it.open(Screen.Employees) }
        g.repo.close()
    }

    /** 8.4: el ponchador (la tableta esperando, la cámara, la entrada, sin cámara, Configuración, la ficha y Revisar fotos). */
    private fun ponchador() {
        val x = PonchadorShots.sample("guia-ponchador")
        val g = x.g
        val r = g.repo
        fun u(id: Long) = r.db.appUserQueries.selectById(id).executeAsOne()
        fun kiosk(name: String, w: Int, h: Int, state: com.vitrinapos.ui.screens.KioskState?, camera: Boolean = true) {
            com.vitrinapos.ui.screens.PonchadorPreview.state = state
            com.vitrinapos.ui.screens.PonchadorPreview.now = PonchadorShots.todayAt(7, 58)
            com.vitrinapos.ui.screens.PonchadorPreview.pin = if (state == null) "48" else ""
            com.vitrinapos.platform.KioskCameras.fake = { _ -> FakeKioskCamera(PonchadorShots.anaFace, ready = camera, why = "No se encontró una cámara") }
            scene(name, w, h) { App(g) { it.kiosk = true } }
        }
        val entry = com.vitrinapos.data.Ponchador.result(u(x.ana), com.vitrinapos.data.Attendance.IN, PonchadorShots.todayAt(7, 58), emptyList())
        kiosk("ponchador-tableta", 1280, 800, null)
        kiosk("ponchador-camara-tableta", 1280, 800, com.vitrinapos.ui.screens.KioskState.Camera(u(x.ana), com.vitrinapos.data.Attendance.IN, com.vitrinapos.data.Ponchador.PIN, "", 2))
        kiosk("ponchador-entrada-tableta", 1280, 800, com.vitrinapos.ui.screens.KioskState.Done(u(x.ana), entry, PonchadorShots.anaFace.toComposeImageBitmap()))
        kiosk("ponchador-sin-camara-tableta", 1280, 800, com.vitrinapos.ui.screens.KioskState.NoCamera(u(x.pedro), com.vitrinapos.data.Attendance.IN,
            com.vitrinapos.data.Ponchador.PIN, "", "No se encontró una cámara en esta computadora"), camera = false)
        // El PIN del administrador puesto en el teclado: salir del ponchador o ponchar.
        val owner = r.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
        kiosk("ponchador-salir-tableta", 1280, 800, com.vitrinapos.ui.screens.KioskState.Admin(owner, canPunch = true))
        // Alt+F4 o la ✕ en la computadora con el ponchador abierto: pide el PIN de un administrador.
        com.vitrinapos.ui.screens.PonchadorPreview.closeDialog = true
        kiosk("ponchador-cerrar-pc", 1280, 800, null)
        com.vitrinapos.ui.screens.PonchadorPreview.closeDialog = false
        com.vitrinapos.ui.screens.PonchadorPreview.state = null; com.vitrinapos.ui.screens.PonchadorPreview.now = null; com.vitrinapos.ui.screens.PonchadorPreview.pin = ""
        // Como en la tableta Android (con "Abrir los ajustes de la tableta"), hasta "Que no se pueda salir".
        com.vitrinapos.ui.screens.PonchadorScreensPreview.android = true
        shoot(g, "ponchador-config-celular", 412, 1300, 0..1180) { it.kiosk = false; it.open(Screen.Settings); it.open(Screen.PonchadorSettings) }
        com.vitrinapos.ui.screens.PonchadorScreensPreview.android = null
        shoot(g, "ponchador-ficha-celular", 412, 1000, 0..940) { it.kiosk = false; it.open(Screen.Employees); it.open(Screen.EmployeeFile(x.pedro, 5)) }
        shoot(g, "ponchador-fotos-pc", 1280, 800, 0..760) { it.kiosk = false; it.open(Screen.Employees); it.open(Screen.PunchPhotos) }
        com.vitrinapos.platform.KioskCameras.fake = null
        r.close()
    }

    /**
     * 6 · Facturación electrónica: Repuestos Sánchez SRL, ya autorizado y en producción, con el certificado en la nube.
     * Los comprobantes se ponen directo en la base (sin certificado de verdad no se puede firmar): aceptados, en proceso,
     * por enviar, uno rechazado, la nota de crédito, el E41 con retenciones, los E43 y una factura recibida de un suplidor.
     */
    private fun parte6() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-ecf").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val q = repo.db.fiscalQueries
        val now = Time.now()
        val hour = 3_600_000L
        val today = Time.local(now).date
        // El mes que se declara (en los primeros 20 días, Reportes para la DGII abre el mes pasado).
        val month = if (today.dayOfMonth <= 20) LocalDate(today.year, today.monthNumber, 1).minus(DatePeriod(months = 1)) else LocalDate(today.year, today.monthNumber, 1)
        fun inMonth(d: Int, h: Int = 11) = Time.startOfDay(LocalDate(month.year, month.monthNumber, d)) + h * hour
        fun dmy(d: Int) = "%02d-%02d-%d".format(d, month.monthNumber, month.year)
        // RNC con su dígito verificador correcto (la caja los revisa).
        fun rnc(base: String) = (0..9).map { "$base$it" }.first { com.vitrinapos.fiscal.TaxId.check(it).valid }
        val taller = rnc("13188060")
        val cibao = rnc("13045218")
        lateinit var lines: List<CartLine>
        lateinit var tallerClient: com.vitrinapos.db.Client
        var saleTaller = 0L
        var rid = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Repuestos Sánchez", onboarded = true, currencySymbol = "RD$", taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true,
                requireCash = false, modTaller = false, modImei = false, modVariants = false, address = "Av. Estrella Sadhalá #45, Santiago", phone = "809-555-0188",
                taxId = "101010632", fiscalEnv = "PROD",
            ))
            repo.metaPut("deviceName", "Caja 1")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            suspend fun p(name: String, code: String, price: Long) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 6 / 10, price, 40.0, 4.0, "und", true, true, null, "")))!!
            val bateria = p("Batería 12 V 55 Ah", "BAT-55", 650_000)
            val aceite = p("Aceite 20W-50 (cuarto)", "ACE-2050", 45_000)
            val filtro = p("Filtro de aceite Toyota", "FIL-TOY", 38_000)
            val pastillas = p("Pastillas de freno Corolla", "PAS-COR", 185_000)
            val bujias = p("Bujías NGK (4)", "BUJ-NGK", 120_000)
            tallerClient = repo.clientById(repo.saveClient(null, "Taller Centro SRL", "809-555-0170", "", taller, "Calle del Sol 18, Santiago", ""))!!
            lines = listOf(CartLine.of(pastillas, 2.0), CartLine.of(aceite, 4.0), CartLine.of(filtro, 1.0))
            val dev = repo.deviceId
            // Ventas del mes que se declara (el ITBIS cobrado para el IT-1).
            listOf(5 to 4_850_000L, 12 to 6_320_000L, 19 to 5_210_000L, 26 to 7_400_000L).forEach { (d, total) ->
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(bateria, 1.0).copy(price = total)), null, "Consumidor final", 0, PaymentMethods.CASH, total, null, dev, null, "Bladimir Sánchez", inMonth(d)))
            }
            // Hoy: las ventas de los comprobantes.
            val s1 = repo.recordSale(listOf(CartLine.of(aceite, 2.0), CartLine.of(filtro, 1.0)), null, 0, PaymentMethods.CASH, 130_000, null)
            saleTaller = repo.recordSale(lines, tallerClient, 0, PaymentMethods.TRANSFER, 0, null)
            val s3 = repo.recordSale(listOf(CartLine.of(bateria, 1.0)), null, 0, PaymentMethods.CARD, 0, null)
            val s4 = repo.recordSale(listOf(CartLine.of(bujias, 1.0)), null, 0, PaymentMethods.CASH, 120_000, null)
            val s5 = repo.recordSale(listOf(CartLine.of(pastillas, 1.0)), tallerClient, 0, PaymentMethods.TRANSFER, 0, null)
            repo.saveFiscalRange(32, 1, 5000, null); repo.saveFiscalRange(31, 1, 1000, Time.addDays(now, 380)); repo.saveFiscalRange(34, 1, 500, null)
            repo.saveFiscalRange(33, 1, 200, Time.addDays(now, 380)); repo.saveFiscalRange(41, 1, 200, Time.addDays(now, 380)); repo.saveFiscalRange(43, 1, 500, Time.addDays(now, 380))

            fun doc(sale: Long?, type: Int, encf: String, status: String, total: Long, buyerRnc: String = "", buyer: String = "", at: Long = now, msg: String = "",
                    xml: String = "<ECF/>", ref: String = ""): Long {
                q.insertDoc(sale, type.toLong(), encf, status, xml, "", "Ab3xY9", at, total, buyerRnc, buyer, ref, dev, "PROD", at, at)
                val id = q.docByEncf(encf).executeAsOne().id
                if (msg.isNotBlank()) q.setDocStatus(status, "", msg, 0, null, at, id)
                return id
            }
            val ok = com.vitrinapos.data.EcfStatus.ACCEPTED
            suspend fun total(id: Long) = repo.saleById(id)!!.total
            doc(s1, 32, "E320000001523", ok, total(s1), at = now - 5 * hour)
            val t = doc(saleTaller, 31, "E310000000412", ok, total(saleTaller), taller, "TALLER CENTRO SRL", now - 4 * hour)
            q.setDelivery("DELIVERED", "", now - 4 * hour + 120_000, "", 1, t)
            q.setBuyerApproval("APPROVED", "", now - 2 * hour, "E310000000412")
            doc(s3, 32, "E320000001524", com.vitrinapos.data.EcfStatus.SENT, total(s3), at = now - 20 * 60_000L)
            doc(s4, 32, "E320000001525", com.vitrinapos.data.EcfStatus.SIGNED, total(s4), at = now - 3 * hour)
            doc(s5, 31, "E310000000411", com.vitrinapos.data.EcfStatus.REJECTED, total(s5), rnc("13000000"), "TALLER CENTRO", now - 6 * hour,
                "El RNC del comprador no es válido o no está activo en la DGII.")
            doc(null, 34, "E340000000031", ok, 118_000, at = now - 26 * hour, ref = "E320000001498")
            // El mes que se declara: un E41 con retenciones (servicio de una persona física) y dos gastos menores.
            val e41 = "<ECF><Encabezado><IdDoc><TipoeCF>41</TipoeCF><eNCF>E410000000007</eNCF></IdDoc><Totales><MontoGravadoTotal>8000.00</MontoGravadoTotal>" +
                "<TotalITBIS>1440.00</TotalITBIS><MontoTotal>9440.00</MontoTotal><TotalITBISRetenido>1440.00</TotalITBISRetenido><TotalISRRetencion>800.00</TotalISRRetencion></Totales>" +
                "<TablaFormasPago><FormaDePago><FormaPago>1</FormaPago><MontoPago>7200.00</MontoPago></FormaDePago></TablaFormasPago></Encabezado>" +
                "<DetallesItems><Item><NombreItem>Reparación del aire acondicionado del local</NombreItem><IndicadorBienoServicio>2</IndicadorBienoServicio>" +
                "<CantidadItem>1</CantidadItem><MontoItem>8000.00</MontoItem></Item></DetallesItems></ECF>"
            doc(null, 41, "E410000000007", ok, 944_000, rnc("0011234567"), "José Ramírez Peña", inMonth(14), xml = e41)
            val e43 = "<ECF><Encabezado><IdDoc><TipoeCF>43</TipoeCF></IdDoc></Encabezado></ECF>"
            doc(null, 43, "E430000000012", ok, 30_000, at = inMonth(9), xml = e43)
            doc(null, 43, "E430000000013", ok, 75_000, at = inMonth(21), xml = e43)
            // Una factura electrónica de un suplidor, confirmada con la DGII y por responder.
            val items = listOf("Pastillas de freno Corolla" to ("20.00" to "22000.00"), "Filtro de aceite Toyota" to ("30.00" to "6840.00"), "Bujías NGK (4)" to ("10.00" to "7200.00"))
            val xml = "<ECF><Encabezado><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000008841</eNCF></IdDoc><Emisor><RNCEmisor>$cibao</RNCEmisor>" +
                "<RazonSocialEmisor>AUTOPARTES DEL CIBAO SRL</RazonSocialEmisor><FechaEmision>${dmy(24)}</FechaEmision></Emisor><Comprador><RNCComprador>101010632</RNCComprador></Comprador>" +
                "<Totales><TotalITBIS>6490.80</TotalITBIS><MontoTotal>42530.80</MontoTotal></Totales><TablaFormasPago><FormaDePago><FormaPago>4</FormaPago><MontoPago>42530.80</MontoPago></FormaDePago></TablaFormasPago></Encabezado><DetallesItems>" +
                items.joinToString("") { (n, qa) -> "<Item><NombreItem>$n</NombreItem><IndicadorBienoServicio>1</IndicadorBienoServicio><CantidadItem>${qa.first}</CantidadItem><MontoItem>${qa.second}</MontoItem></Item>" } +
                "</DetallesItems></ECF>"
            repo.db.ecfReceivedQueries.insert(cibao, "AUTOPARTES DEL CIBAO SRL", "E310000008841", 31, dmy(24), 3_604_000, 649_080, 4_253_080, xml, inMonth(24, 15))
            rid = repo.db.ecfReceivedQueries.recent(5).executeAsList().first { it.encf == "E310000008841" }.id
            repo.db.ecfReceivedQueries.setCheck("OK", "", inMonth(24, 16), 1, rid)

            val cert = com.vitrinapos.data.CloudCert("BLADIMIR SANCHEZ ROSARIO", "03100456789", "Avansi S.R.L.", now - 40L * 86_400_000L, now + 325L * 86_400_000L, "f1", "Bladimir Sánchez", now - 40L * 86_400_000L)
            repo.updateSettings { it.copy(
                fiscalEnabled = true, fiscalEnv = "PROD", fiscalKind = "JURIDICA", fiscalRnc = "101010632", fiscalName = "REPUESTOS SANCHEZ SRL", fiscalTradeName = "Repuestos Sánchez",
                fiscalAddress = "Av. Estrella Sadhalá #45, Santiago", fiscalPhone = "809-555-0188", fiscalEmail = "facturas@repuestossanchez.do",
                fiscalSteps = "aprobacion,autorizado,declaracion,firmante,impresa,ofv,pruebas,revision,solicitud,url",
                fiscalCloudCert = cert.format(), fiscalCertOnClients = true,
                fiscalCertCopies = com.vitrinapos.data.CertCopy.format(listOf(com.vitrinapos.data.CertCopy(dev, "Caja 1", now), com.vitrinapos.data.CertCopy("eq_cel", "Celular de Bladimir", now))),
            ) }
        }
        // Con la cuenta en la nube, como la mayoría de los negocios: la nube firma y envía, y recibe las facturas de los suplidores.
        repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
        shoot(g, "ecf-panel-pc", 1280, 900) { it.selectTab(Screen.More); it.open(Screen.Fiscal) }
        shoot(g, "ecf-cobrar-celular", 412, 1300, 418..1270) { a ->
            a.clearCart(); a.cart.addAll(lines); a.cartClient = tallerClient; a.cartEcfType = 31
            a.selectTab(Screen.Pos); a.open(Screen.Checkout)
        }
        shoot(g, "ecf-venta-celular", 412, 1100) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.SalesHistory); a.open(Screen.SaleDetail(saleTaller)) }
        shoot(g, "ecf-comprobantes-pc", 1280, 860) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalDocs) }
        shoot(g, "ecf-recibida-celular", 412, 1100, 0..760) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived); a.open(Screen.FiscalReceivedDetail(rid)) }
        shoot(g, "dgii-reportes-pc", 1300, 860, 0..700) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.DgiiReports) }
        // El asistente de certificación, como lo ve un negocio que empieza (solo con los datos del negocio).
        runBlocking { repo.updateSettings { it.copy(fiscalSteps = "", fiscalEnabled = false, fiscalCloudCert = "", fiscalCertCopies = "") } }
        shoot(g, "ecf-certificacion-pc", 1280, 860) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalDgii) }
        repo.close()
    }

    /**
     * 10 · Sin internet, copias y seguridad: un colmado que trabaja solo (respaldo, seguridad, el aviso de actualizar),
     * después como equipo principal de la red del local, y otro equipo en la nube sin internet.
     */
    private fun parte10() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-p10").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val day = 86_400_000L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", taxRate = 18.0,
                pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false,
                lockMinutes = 5, blindClose = true, cashDiffLimit = 20_000, approvalAmount = 300_000, returnMaxDays = 15,
                lastBackupAt = Time.now() - 3 * day - 5 * 3_600_000L,
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.saveUser(null, "Ana Pérez", "1357", Roles.SELLER, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            repo.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "7460170303012", null, null, 17_000, 24_500, 80.0, 5.0, "und", false, true, null, ""))
        }
        shoot(g, "respaldo-celular", 412, 760, 0..500) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("datos")) }
        shoot(g, "seguridad-celular", 412, 760, 0..470) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("seguridad")) }
        // El aviso de actualizar antes de la fecha (todavía se puede cobrar).
        val newer = com.vitrinapos.AppInfo.VERSION.split('.').let { "${it[0]}.${it[1].toInt() + 1}.0" }
        shoot(g, "actualizar-aviso-celular", 412, 860) { a ->
            a.minVersion = com.vitrinapos.net.MinVersionInfo(newer, Time.addDays(Time.startOfDay(), 6) + 12 * 3_600_000L, "Mejoras en la facturación electrónica y en la caja.", newer)
            a.minVersionNotice = true
            a.selectTab(Screen.Home)
        }
        // La computadora de la caja como equipo principal de la red del local (solo los modos: el código QR necesita una red de verdad).
        runCatching { g.becomeServer() }.onSuccess {
            shoot(g, "red-principal-pc", 1280, 900, 0..596) { it.selectTab(Screen.More); it.open(Screen.Network) }
        }.onFailure { println("Guía: no se pudo abrir el equipo principal (${it.message})") }
        g.becomeSolo()
        repo.close()

        // Un equipo en la nube que se quedó sin internet, con ventas esperando para enviarse.
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-p10-nube").toString())
        val p = DesktopPlatform()
        com.vitrinapos.data.Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                    taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false))
                saveUser(null, "Ana Pérez", "1357", Roles.ADMIN, true)
                listOf("Arroz Selecto 5 lb" to 24_500L, "Aceite Crisol 1 L" to 21_000L, "Refresco Coca-Cola 2 L" to 12_500L).forEach { (n, pr) ->
                    saveProduct(ProductDraft(null, n, "", null, null, pr * 7 / 10, pr, 80.0, 5.0, "und", false, true, null, ""))
                }
            }
            metaPut("deviceName", "Caja 1")
            metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
            metaPut("cloud.device", "eq_guia")
            metaPut("cloud.secret", com.vitrinapos.net.Crypto.hex(p.protect("secreto".toByteArray())))
            metaPut("cloud.url", "http://127.0.0.1:1")
            metaPut("cloud.email", "colmadolaesquina@gmail.com")
            metaPut("cloud.businessName", "Colmado La Esquina")
            close()
        }
        val g2 = AppGraph(p)
        val r2 = g2.repo
        r2.currentUser.value = r2.db.appUserQueries.selectAll().executeAsList().first()
        Thread.sleep(1500)
        runBlocking {
            val ps = r2.products.value
            listOf(2.0, 1.0, 3.0).forEachIndexed { i, qty ->
                runCatching { r2.recordSale(listOf(CartLine.of(ps[i], qty)), null, 0, PaymentMethods.CASH, 100_000, null) }
                    .onFailure { println("Guía: venta sin internet: ${it.message}") }
            }
        }
        shoot(g2, "sin-internet-pc", 1280, 800, 0..320, frames = 80) { it.selectTab(Screen.Home) }
        g2.becomeSolo()
        r2.close()
    }

    /**
     * 9 · Cada negocio, su capítulo: una farmacia (seguros, lotes, controlados, pedido), una tienda de celulares con taller,
     * un lavadero (turnos, socios y reservas) y un centro de masajes (agenda y paquetes).
     */
    /** 9.5 · Taller: la lista, la ficha de la orden ("Debe pagar al retirar") y Recibir equipo. */
    private fun taller() {
        val day = 86_400_000L
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-taller").toString())
        val tg = AppGraph(DesktopPlatform())
        var working = 0L
        runBlocking {
            val r = tg.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Celulares El Mellizo", onboarded = true, currencySymbol = "RD$", requireCash = false))
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val base = com.vitrinapos.data.RepairDraft(diagnosisFee = 30_000, warrantyDays = 30)
            working = r.saveRepair(base.copy(clientName = "María Pérez", clientPhone = "8095550101", brand = "Samsung", model = "Galaxy A54", serial = "356938035643809",
                color = "Negro", unlockType = com.vitrinapos.data.UnlockTypes.PATTERN, unlockCode = "1-2-3-6-9", problem = "Pantalla rota, no da imagen",
                conditionText = com.vitrinapos.data.Condition.format(mapOf("Pantalla" to "mal", "Carga" to "ok", "Cámara" to "ok", "Botones" to "ok")),
                accessories = "Cargador,Funda", estimate = 350_000, deposit = 100_000, estimatedAt = Time.addDays(Time.startOfDay(), 2) + 18 * 3_600_000L, technician = "Luis"))
            r.setRepairStatus(working, com.vitrinapos.data.RepairStatus.DIAGNOSIS, "Display dañado, el táctil funciona")
            r.setRepairStatus(working, com.vitrinapos.data.RepairStatus.REPAIRING)
            val late = r.saveRepair(base.copy(clientName = "Pedro Almonte", clientPhone = "829-555-0190", brand = "Apple", model = "iPhone 12",
                problem = "No carga", estimate = 180_000, estimatedAt = Time.now() - 3 * day))
            r.setRepairStatus(late, com.vitrinapos.data.RepairStatus.PARTS, "Se pidió el puerto de carga")
            val ready = r.saveRepair(base.copy(clientName = "José Rodríguez", clientPhone = "829-555-0177", deviceType = com.vitrinapos.data.DeviceTypes.LAPTOP,
                brand = "HP", model = "Pavilion 15", problem = "Muy lenta: limpieza y cambio a SSD", estimate = 450_000, deposit = 200_000, estimatedAt = Time.now()))
            r.setRepairStatus(ready, com.vitrinapos.data.RepairStatus.READY)
            r.saveRepair(base.copy(clientName = "Ana Castillo", clientPhone = "849-555-0123", deviceType = com.vitrinapos.data.DeviceTypes.TABLET, brand = "Lenovo",
                model = "Tab M10", problem = "La batería se descarga rápido", estimatedAt = Time.now() + day))
        }
        shoot(tg, "taller-orden-celular", 412, 1100, 0..1000) { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(working)) }
        shoot(tg, "taller-orden-pc", 1280, 820) { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(working)) }
        // Recibir equipo: el teléfono y el IMEI revisados (paso 1) y "¿Llega con algún daño?" (paso 2).
        val nuevo = com.vitrinapos.data.RepairDraft(clientName = "Carlos Méndez", clientPhone = "80955512", brand = "Apple", model = "XS Max",
            serial = "35721609123456", color = "Dorado", problem = "Batería mala (realizar cambio)", diagnosisFee = 15_000, warrantyDays = 30,
            conditionText = com.vitrinapos.data.Condition.format(linkedMapOf("Pantalla" to "mal", "Enciende" to "ok", "Carga" to "ok", "Táctil" to "ok")), accessories = "SIM")
        try {
            com.vitrinapos.ui.screens.RepairReceivePreview.draft = nuevo
            com.vitrinapos.ui.screens.RepairReceivePreview.step = 0
            shoot(tg, "taller-recibir-celular", 412, 1080, 0..985) { it.selectTab(Screen.Taller); it.open(Screen.RepairReceive()) }
            com.vitrinapos.ui.screens.RepairReceivePreview.step = 1
            shoot(tg, "taller-danos-celular", 412, 900, 0..640) { it.selectTab(Screen.Taller); it.open(Screen.RepairReceive()) }
        } finally {
            com.vitrinapos.ui.screens.RepairReceivePreview.draft = null
            com.vitrinapos.ui.screens.RepairReceivePreview.step = 0
        }
        tg.repo.close()
    }

    private fun parte9() {
        val day = 86_400_000L
        // ---- Farmacia ----
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-farmacia").toString())
        val fg = AppGraph(DesktopPlatform())
        var humano = 0L
        var claimId = 0L
        lateinit var insCart: List<CartLine>
        runBlocking {
            val r = fg.repo
            r.saveSettings(BusinessType.PHARMACY.apply(r.settings.value).copy(businessName = "Farmacia Los Ángeles", onboarded = true, currencySymbol = "RD$",
                taxId = "131-22345-6", requireCash = false).copy(regent = "Lic. María Gómez (exequátur 4455-10)"))
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            humano = r.saveInsurer(null, "ARS Humano", "101-00000-0", 70, 45, "FAR-20931", "https://portal.ejemplo.com", false, true)
            val universal = r.saveInsurer(null, "ARS Universal", "", 70, 30, "", "", true, true)
            r.saveInsurer(null, "SENASA", "", 80, 60, "", "", true, true)
            val caribe = r.saveSupplier(null, "Distribuidora Caribe", "", "8095550000", "", "", "", "")
            fun d(n: String, c: String, cost: Long, price: Long, drug: com.vitrinapos.data.DrugInfo, tax: Boolean = false) =
                ProductDraft(null, n, c, null, caribe, cost, price, 0.0, 10.0, "und", tax, true, null, "", drug = drug)
            val coz = r.saveProduct(d("Cozaar 50 mg", "COZ-50", 70_000, 135_000, com.vitrinapos.data.DrugInfo("Losartán potásico", "50 mg", "Tabletas", "MSD")))
            val los = r.saveProduct(d("Losartán 50 mg · caja 30", "LOS-50", 31_000, 65_000, com.vitrinapos.data.DrugInfo("Losartán potásico", "50 mg", "Tabletas", "Lab. Rowe")))
            val met = r.saveProduct(d("Metformina 850 mg · caja 30", "MET-85", 21_000, 42_000, com.vitrinapos.data.DrugInfo("Metformina", "850 mg", "Tabletas", "Lab. Rowe")))
            val amx = r.saveProduct(d("Amoxicilina 500 mg", "AMX-500", 14_500, 29_000, com.vitrinapos.data.DrugInfo("Amoxicilina", "500 mg", "Cápsulas", "Lab. Rowe")))
            val ibu = r.saveProduct(d("Ibuprofeno 400 mg", "IBU-400", 4_500, 12_000, com.vitrinapos.data.DrugInfo("Ibuprofeno", "400 mg", "Tabletas", "Lab. Rowe")))
            val clo = r.saveProduct(d("Clonazepam 2 mg", "CLO-2", 24_000, 48_000, com.vitrinapos.data.DrugInfo("Clonazepam", "2 mg", "Tabletas", "Roche", rx = true,
                controlled = com.vitrinapos.data.Controlled.PSICO)))
            val dic = r.saveProduct(d("Diclofenaco gel", "DIC-G", 19_500, 39_000, com.vitrinapos.data.DrugInfo("Diclofenaco", "1 %", "Gel", "Novartis")))
            val crema = r.saveProduct(d("Crema hidratante 200 ml", "CRE-1", 19_000, 38_000, com.vitrinapos.data.DrugInfo("", "", "", ""), tax = true))
            fun t(days: Int) = Time.startOfDay(Time.now() + days * day)
            r.savePurchase(null, "Distribuidora Caribe", "", "", Time.now(), listOf(
                com.vitrinapos.data.PurchaseLine(coz, 34.0, 70_000, lots = listOf(com.vitrinapos.data.LotIn("C7700", t(18), 6.0), com.vitrinapos.data.LotIn("C7781", t(520), 28.0))),
                com.vitrinapos.data.PurchaseLine(los, 60.0, 31_000, lots = listOf(com.vitrinapos.data.LotIn("L2311", t(25), 6.0), com.vitrinapos.data.LotIn("L2405", t(480), 54.0))),
                com.vitrinapos.data.PurchaseLine(met, 50.0, 21_000, lots = listOf(com.vitrinapos.data.LotIn("M3290", t(12), 10.0), com.vitrinapos.data.LotIn("M3302", t(400), 40.0))),
                com.vitrinapos.data.PurchaseLine(dic, 5.0, 19_500, lots = listOf(com.vitrinapos.data.LotIn("D5521", t(-8), 5.0))),
                com.vitrinapos.data.PurchaseLine(crema, 12.0, 19_000),
            ), 0, "Contado", "")
            r.savePurchase(null, "Farmacéutica del Este", "", "", Time.now(), listOf(
                com.vitrinapos.data.PurchaseLine(amx, 30.0, 14_500, lots = listOf(com.vitrinapos.data.LotIn("A9810", t(4), 8.0), com.vitrinapos.data.LotIn("A9921", t(300), 22.0))),
                com.vitrinapos.data.PurchaseLine(ibu, 24.0, 4_500, lots = listOf(com.vitrinapos.data.LotIn("I0071", t(28), 24.0))),
                com.vitrinapos.data.PurchaseLine(clo, 12.0, 24_000, lots = listOf(com.vitrinapos.data.LotIn("K1102", t(55), 12.0))),
            ), 0, "Contado", "")
            fun p(id: Long) = runBlocking { r.productById(id)!! }
            // Ventas del mes: llenan el pedido sugerido y el libro de controlados.
            r.recordSale(listOf(CartLine.of(p(los), 40.0), CartLine.of(p(ibu), 20.0), CartLine.of(p(amx), 6.0)), null, 0, PaymentMethods.CASH, 4_000_000, null)
            r.recordSale(listOf(CartLine.of(p(clo), 2.0)), null, 0, PaymentMethods.CASH, 100_000, null,
                rx = com.vitrinapos.data.ControlledRx("José Peña", "402-2233445-1", "Dra. Ana Luna", "33210-01", "77812", Time.now()))
            // Ventas con seguro.
            val names = listOf("Juan Martínez", "Rosa Santos", "Miguel Peña", "Luis Díaz", "Ana Rosario", "Carmen Gil")
            names.forEachIndexed { i, n ->
                val client = r.clientById(r.saveClient(null, n, "809555010$i", "", "", "", ""))!!
                val lines = listOf(CartLine.of(p(los), (1 + i % 2).toDouble()), CartLine.of(p(met)))
                val total = lines.sumOf { it.amount }
                r.recordSale(lines, client, 0, PaymentMethods.CASH, total - total * 70 / 100 + 50_000, null,
                    insurance = com.vitrinapos.data.SaleInsurance(if (i % 3 == 2) universal else humano, if (i % 3 == 2) "ARS Universal" else "ARS Humano",
                        "00${130 + i}-55120-01", "A-78015${50 + i}", total * 70 / 100, rx = i != 3, doctor = listOf("Dr. Gómez", "Dra. Luna", "Dr. Pérez")[i % 3], patient = n))
            }
            claimId = r.createInsuranceClaim(universal, Time.now() - day, Time.now() + 1)
            val a = r.authsOfClaim(claimId).first()
            r.payInsuranceClaim(claimId, 30_000, "Transferencia", listOf(com.vitrinapos.data.InsuranceGloss(a.id, 8_200, "Receta vencida")))
            insCart = listOf(CartLine.of(p(los)), CartLine.of(p(met)), CartLine.of(p(crema)))
        }
        shoot(fg, "farmacia-seguro-celular", 412, 1500, 585..1172) {
            it.cart.addAll(insCart)
            it.cartInsurance = com.vitrinapos.data.SaleInsurance(humano, "ARS Humano", "00145-88213-01", "A-7845123", 74_900, rx = true, doctor = "Dr. Pérez")
            it.selectTab(Screen.Pos); it.open(Screen.Checkout)
        }
        shoot(fg, "farmacia-ars-pc", 1280, 820) { it.open(Screen.InsurerClaims(humano)) }
        shoot(fg, "farmacia-reclamacion-celular", 430, 1000, 0..960) { it.open(Screen.InsuranceClaimDetail(claimId)) }
        shoot(fg, "farmacia-vencimientos-pc", 1280, 760) { it.open(Screen.Expiry) }
        // La hoja de la receta sola (sin lo oscuro de arriba).
        scene("farmacia-receta-celular", 412, 720, 54..720) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(fg, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            VitrinaTheme(dark = false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) { com.vitrinapos.ui.screens.ControlledSheet("Clonazepam 2 mg · 1 und") {} }
                    }
                }
            }
        }
        shoot(fg, "farmacia-pedido-pc", 1280, 760) { it.open(Screen.Reorder) }
        fg.repo.close()

        taller()

        // ---- Lavadero (con socios y reservas en línea) ----
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-lavadero").toString())
        com.vitrinapos.ui.screens.BookingPreview.base = "https://reservas.vitrinapos.com"
        val wg = AppGraph(DesktopPlatform())
        runBlocking {
            val r = wg.repo
            r.saveSettings(BusinessType.CARWASH.apply(r.settings.value.copy(businessName = "Lavadero El Pino", onboarded = true, currencySymbol = "RD$",
                requireCash = false, whatsappCountry = "1").copy(washBays = 3, washStampsEvery = 10, washers = "Pedro:20;Luis:20;Ana:25", washSetupDone = true,
                bookingOn = true, bookingSlug = "lavadero-el-pino", bookingDays = "1,2,3,4,5,6,7", bookingOpen = "08:00", bookingClose = "18:00", bookingMinHours = 0)))
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.seedWashServices()
            val sv = r.washServices(r.db.productQueries.selectActive().executeAsList())
            fun svc(name: String) = sv.first { it.name == name }
            fun item(name: String, type: com.vitrinapos.data.VehicleType) = svc(name).let { p ->
                val w = com.vitrinapos.data.WashPrices.parse(p.washPrices)!!
                com.vitrinapos.data.WashItem(p.id, p.name, w.priceFor(type, p.price), w.minutes)
            }
            val S = com.vitrinapos.data.WashStatus
            data class W(val plate: String, val type: com.vitrinapos.data.VehicleType, val color: String, val model: String, val client: String, val phone: String,
                         val services: List<String>, val status: String, val bay: Int, val washer: String)
            listOf(
                W("A555123", com.vitrinapos.data.VehicleType.CARRO, "Blanco", "Nissan Sentra", "Carlos Gómez", "8095550111", listOf("Lavado completo"), S.READY, 1, "Pedro"),
                W("G223344", com.vitrinapos.data.VehicleType.YIPETA, "Plateado", "Hyundai Tucson", "Ana Reyes", "", listOf("Lavado completo", "Encerado"), S.DETAIL, 3, "Ana"),
                W("L998877", com.vitrinapos.data.VehicleType.CAMIONETA, "Blanco", "Toyota Hilux", "", "", listOf("Lavado completo", "Lavado de motor"), S.WASHING, 1, "Pedro"),
                W("A777001", com.vitrinapos.data.VehicleType.CARRO, "Negro", "Kia Picanto", "", "", listOf("Lavado básico", "Aspirado profundo"), S.WASHING, 2, "Luis"),
                W("G456789", com.vitrinapos.data.VehicleType.CARRO, "Rojo", "Honda Civic", "Juan Taveras", "8095550101", listOf("Lavado básico"), S.QUEUE, 0, ""),
                W("K001234", com.vitrinapos.data.VehicleType.MOTO, "Azul", "Yamaha", "", "", listOf("Lavado básico"), S.QUEUE, 0, ""),
            ).forEach { v ->
                val id = r.saveWashTicket(null, v.plate, v.type, v.color, v.model, null, v.client, v.phone, v.services.map { item(it, v.type) })
                if (v.status != S.QUEUE) r.setWashStatus(id, S.WASHING, v.bay, v.washer)
                if (v.status == S.DETAIL || v.status == S.READY) r.setWashStatus(id, S.DETAIL)
                if (v.status == S.READY) r.setWashStatus(id, S.READY)
            }
            // Planes y socios.
            val oro = r.saveProduct(ProductDraft(null, "Club Oro", "", null, null, 0, 180_000, 0.0, 0.0, "plan", true, false, null, "", isService = true,
                washPlan = com.vitrinapos.data.WashPlan(true, 4, listOf(svc("Lavado completo").id, svc("Aspirado profundo").id), listOf("CARRO", "YIPETA"), 1, 1)))
            r.saveProduct(ProductDraft(null, "Paquete 10 lavados", "", null, null, 0, 450_000, 0.0, 0.0, "plan", true, false, null, "", isService = true,
                washPlan = com.vitrinapos.data.WashPlan(false, 10, listOf(svc("Lavado completo").id), emptyList(), 1, 1, days = 180)))
            for ((name, phone, plate) in listOf(Triple("María Pérez", "8095550199", "A123456"), Triple("Carlos Gómez", "8095550111", "L554433"), Triple("Rafael Almonte", "8295550122", "G778899"))) {
                val c = r.clientById(r.saveClient(null, name, phone, "", "", "", ""))!!
                r.recordSale(listOf(CartLine.of(r.productById(oro)!!)), c, 0, PaymentMethods.CASH, 180_000, null, washPlan = com.vitrinapos.data.WashPlanSale(oro, listOf(plate)))
            }
            r.db.washMemberQueries.all().executeAsList().forEach { m ->
                if (m.clientName.startsWith("Carlos")) r.db.washMemberQueries.renew(m.washes, 3, Time.now() + 2 * day + 3_600_000L, m.saleId, m.paidUntil, m.used, m.washes, Time.now(), m.id)
            }
            // Reservas que llegaron por la página.
            val bday = Time.startOfDay()
            // Mañana y pasado (dentro del horario de la página, a cualquier hora que corra la prueba).
            val soon = Time.addDays(bday, 1) + 9 * 3_600_000L
            listOf(
                Triple("María Pérez", com.vitrinapos.data.VehicleType.YIPETA, listOf(svc("Lavado completo").id, svc("Encerado").id)) to (soon to "A123456"),
                Triple("Luis Taveras", com.vitrinapos.data.VehicleType.CAMIONETA, listOf(svc("Lavado completo").id)) to (soon + 5_400_000 to "L554433"),
                Triple("Ana Reyes", com.vitrinapos.data.VehicleType.CARRO, listOf(svc("Lavado básico").id, svc("Aspirado profundo").id)) to (Time.addDays(bday, 2) + 10 * 3_600_000L to "A887766"),
            ).forEachIndexed { i, (who, whenPlate) ->
                val (name, type, ids) = who
                r.applyLocal(Op.CreateBooking(com.vitrinapos.data.BookingKind.WASH, whenPlate.first, ids, name, "80955501${10 + i}", type.name, whenPlate.second,
                    source = if (i == 2) com.vitrinapos.data.BookingSource.COUNTER else com.vitrinapos.data.BookingSource.WEB))
            }
        }
        shoot(wg, "lavadero-turnos-pc", 1440, 700, 0..500) { it.selectTab(Screen.WashBoard) }
        shoot(wg, "lavadero-nuevo-celular", 412, 1200, 0..1080) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketForm(plate = "G456789")) }
        shoot(wg, "lavadero-socios-pc", 1280, 760) { it.selectTab(Screen.WashHome); it.open(Screen.WashMembers) }
        com.vitrinapos.ui.screens.BookingPreview.base = null
        wg.repo.close()

        // ---- Centro de masajes ----
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-masajes").toString())
        val sg = AppGraph(DesktopPlatform())
        var arrived = 0L
        var lauraId = 0L
        runBlocking {
            val r = sg.repo
            r.saveSettings(BusinessType.SPA.apply(r.settings.value).copy(businessName = "Spa Armonía", onboarded = true, currencySymbol = "RD$", requireCash = false).copy(
                spaTherapists = "Ana:30;Carlos:25;Rosa:25", spaRooms = "Cabina 1,Cabina 2,Cabina 3"))
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            suspend fun product(name: String, sessions: Int, price: Long) = r.productById(r.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio",
                true, false, null, "", isService = true, sessions = sessions, sessionDays = if (sessions > 0) 180 else 0)))!!
            val relax = product("Relajante 60 min · 10 sesiones", 10, 1_500_000)
            val descon = product("Descontracturante 60 min · 5 sesiones", 5, 900_000)
            val piedras = product("Piedras calientes 90 min", 0, 260_000)
            val reflexo = product("Reflexología 45 min", 0, 150_000)
            suspend fun client(name: String, phone: String, health: String = "") = r.clientById(r.saveClient(null, name, phone, "", "", "", "", healthNotes = health))!!
            val laura = client("Laura Méndez", "829-555-0172", "Alergia al aceite de almendra · evitar presión fuerte en la espalda baja.")
            lauraId = laura.id
            val juan = client("Juan Pérez", "809-555-0101")
            val maria = client("María Gómez", "849-555-0190")
            val pedro = client("Pedro Rosario", "809-555-0133")
            val jose = client("José Martínez", "829-555-0144")
            for ((pr, c) in listOf(relax to laura, descon to juan, relax to maria)) r.recordSale(listOf(CartLine.of(pr)), c, 0, PaymentMethods.CASH, 10_000_000, null)
            fun pk(c: com.vitrinapos.db.Client) = runBlocking { r.packagesOfClient(c.id).first() }
            val d0 = Time.startOfDay()
            suspend fun cita(c: com.vitrinapos.db.Client, pr: com.vitrinapos.db.Product, pack: Long?, h: Double, min: Int, who: String, room: String, status: String): Long {
                val id = r.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, pr.id, pr.name, pack, who, room, d0 + (h * 3_600_000).toLong(), min))
                if (status != com.vitrinapos.data.AppointmentStatus.PENDING) r.setAppointmentStatus(id, status)
                return id
            }
            val A = com.vitrinapos.data.AppointmentStatus
            cita(juan, descon, pk(juan).id, 9.0, 60, "Carlos", "Cabina 1", A.DONE)
            arrived = cita(laura, relax, pk(laura).id, 10.0, 60, "Ana", "Cabina 2", A.ARRIVED)
            cita(pedro, piedras, null, 10.5, 90, "Rosa", "Cabina 3", A.CONFIRMED)
            cita(maria, relax, pk(maria).id, 12.0, 60, "Ana", "Cabina 1", A.CONFIRMED)
            cita(maria, relax, pk(maria).id, 14.0, 60, "Rosa", "Cabina 2", A.PENDING)
            cita(jose, reflexo, null, 16.5, 45, "Carlos", "Cabina 1", A.NO_SHOW)
            r.useSession(pk(laura).id, "Ana", "Cabina 2"); r.useSession(pk(maria).id, "Rosa", "Cabina 2")
            // Carlos tiene de 12 a 1 bloqueado (sale rayado en su columna).
            r.saveSpaBlock("Carlos", d0 + 12 * 3_600_000L, d0 + 13 * 3_600_000L, "Diligencia")
        }
        shoot(sg, "masajes-agenda-pc", 1280, 760) { it.selectTab(Screen.Agenda) }
        shoot(sg, "masajes-cita-celular", 412, 1000, 0..665) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentDetail(arrived)) }
        shoot(sg, "masajes-paquetes-celular", 412, 1300, 300..1130) { it.selectTab(Screen.Spa); it.open(Screen.ClientDetail(lauraId)) }
        sg.repo.close()
    }

    /**
     * 9.10 · Reservas en línea separadas: un negocio con lavadero y masajes. Lavadero → Reservas en línea (computadora) y
     * Masajes → Reservas en línea (celular, "¿Qué se reserva aquí?"): cada uno con su enlace, su nombre, su color y sus reservas.
     */
    private fun reservas() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-reservas").toString())
        com.vitrinapos.ui.screens.BookingPreview.base = "https://reservas.facturaprord.online"
        val g = AppGraph(DesktopPlatform())
        val K = com.vitrinapos.data.BookingKind
        val B = com.vitrinapos.data.Bookings
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.CARWASH.apply(r.settings.value).copy(businessName = "Bladitech", onboarded = true, currencySymbol = "RD$",
                requireCash = false, whatsappCountry = "1", modSpa = true).copy(washBays = 3, washers = "Pedro:20;Luis:20", washSetupDone = true,
                spaTherapists = "Bladimir Rodríguez:30;José Reyes:30", bookingSlug = "bladitech", payPractice = true, payDeposit = true, payDepositProvider = com.vitrinapos.data.Payments.PRACTICE))
            val s0 = r.currentSettings()
            r.saveSettings(s0.copy(
                bookingWash = B.encode(B.conf(s0, K.WASH).copy(on = true, slug = "bladitech-lavado", name = "Bladi Car Wash", color = "azul", days = "1,2,3,4,5,6",
                    open = "08:00", close = "18:00", confirm = true, minHours = 0, depositPct = 20, depositMin = 10_000)),
                bookingSpa = B.encode(B.conf(s0, K.SPA).copy(on = true, slug = "bladitech-spa", name = "Bladi Spa", color = "rosa", days = "2,3,4,5,6,7",
                    open = "10:00", close = "20:00", confirm = true, minHours = 0)),
            ))
            r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.seedWashServices()
            val sv = r.washServices(r.db.productQueries.selectActive().executeAsList())
            fun svc(name: String) = sv.first { it.name == name }
            // "Lavado de motor" no sale en la página (como en la maqueta).
            r.saveSettings(r.currentSettings().let { s -> s.copy(bookingWash = B.encode(B.conf(s, K.WASH).copy(hidden = svc("Lavado de motor").id.toString()))) })
            suspend fun spa(name: String, price: Long, book: Boolean) = r.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio",
                true, false, null, "", isService = true, bookSpa = book))
            spa("Limpieza facial 45 min", 150_000, true); spa("Masaje descontracturante", 220_000, true); spa("Masaje relajante", 180_000, true)
            spa("Piedras calientes 90 min", 280_000, true); spa("Lavado de KIA K5", 90_000, false); spa("Revisión Sistema de Cámaras", 250_000, false)
            // Días que abren las dos páginas (de martes a sábado), a cualquier día que corra.
            val open = (1..10).map { Time.addDays(Time.startOfDay(), it) }.filter { Time.local(it).date.dayOfWeek.ordinal in 1..5 }
            val soon = open[0] + 14 * 3_600_000L
            r.applyLocal(Op.CreateBooking(K.WASH, soon, listOf(svc("Lavado completo").id), "Juan Pérez", "8095550110", com.vitrinapos.data.VehicleType.CARRO.name, "A123456"))
            r.applyLocal(Op.CreateBooking(K.WASH, open[1] + 9 * 3_600_000L, listOf(svc("Encerado").id), "Ana Gómez", "8095550111",
                com.vitrinapos.data.VehicleType.YIPETA.name, "G778899"))
            val masaje = r.bookableServices(K.SPA).first { it.name == "Masaje relajante" }.id
            r.applyLocal(Op.CreateBooking(K.SPA, soon + 3_600_000L, listOf(masaje), "Laura Méndez", "8295550172"))
        }
        shoot(g, "reservas-pc", 1280, 1000) { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(K.WASH)) }
        com.vitrinapos.ui.screens.BookingPreview.tab = 1
        shoot(g, "reservas-masajes-celular", 412, 1500, 0..1300) { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(K.SPA)) }
        com.vitrinapos.ui.screens.BookingPreview.tab = null
        com.vitrinapos.ui.screens.BookingPreview.base = null
        g.repo.close()
    }

    /** 1.8: áreas del negocio (el colmado y la ferretería de La Esquina, un solo RNC). */
    private fun areas() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-areas").toString())
        val g = AppGraph(DesktopPlatform())
        val x = AreasSample(g.repo).build()
        shoot(g, "areas-config-celular", 412, 1500, 0..1270) { it.selectTab(Screen.Home); it.open(Screen.Settings); it.open(Screen.AreaSettings) }
        x.device("Celular", "Dueño")
        shoot(g, "areas-vender-pc", 1280, 800) { a -> a.cart.addAll(listOf(CartLine.of(x.arroz, 1.0), CartLine.of(x.tubo, 3.0))); a.selectTab(Screen.Pos) }
        x.device("Caja 1", "Computadora · lado del colmado", x.colmado)
        shoot(g, "areas-inicio-pc", 1280, 800, 0..560) { it.selectTab(Screen.Home) }
        g.repo.close()
    }

    /** 2.9: la Pantalla para clientes de un colmado (tipo, diseño y tarjetas). */
    private fun pantalla() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-pantalla").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            val ids = listOf("Arroz Campo 5 lb" to 19_500L, "Pollo entero" to 9_500L, "Leche Rica 1 L" to 8_500L, "Aceite Crisol 32 oz" to 24_500L, "Fab 2 kg" to 29_900L, "Refresco 2 L" to 11_000L)
                .map { (n, p) -> repo.saveProduct(ProductDraft(null, n, "", null, null, p * 7 / 10, p, 50.0, 5.0, "und", false, true, null, "")) }
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", phone = "809-555-0123",
                modTaller = false, modImei = false, modVariants = false).copy(tvTemplate = 3, tvOfferIds = ids.joinToString(","),
                tvServices = "Hielo en funda=6000\nGas propano (libra)=14500\nAgua 5 galones=9000",
                tvExtra = com.vitrinapos.data.CustomerTv.formatExtra(com.vitrinapos.data.CustomerTv.Extra(payNote = "Fiamos a clientes de la casa",
                    recharges = "Recargas Claro · Altice · Viva\nPago de luz y agua", deliveryTitle = "Gratis", deliveryNote = "desde RD$ 500")),
            ))
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        }
        shoot(g, "pantalla-tarjetas-celular", 412, 1400, 0..1145) { it.selectTab(Screen.More); it.open(Screen.PharmaTv) }
        repo.close()
    }

    /** 1.1: crear la cuenta (contra una nube de prueba que da los planes). */
    private fun crearLaCuenta() {
        val offer = PublicPlans(14, listOf(
            PublicPlan("esencial", "Esencial", "Para empezar: vender, cobrar e imprimir etiquetas en un equipo.", 99_000, 990_000, 1, 2, 1, listOf("ventas", "etiquetas")),
            PublicPlan("negocio", "Negocio", "Tienda con inventario, cotizaciones y variantes, en varios equipos.", 169_000, 1_690_000, 3, 6, 2,
                listOf("ventas", "etiquetas", "inventario", "cotizaciones", "variantes", "actividad", "multiequipo")),
            PublicPlan("pro", "Pro", "Todo: taller, IMEI, facturación electrónica y sucursales sin límite.", 299_000, 2_990_000, 10, 0, 0,
                listOf("ventas", "etiquetas", "inventario", "cotizaciones", "variantes", "actividad", "multiequipo", "imei", "taller", "facturacion")),
        ))
        val body = Json.encodeToString(PublicPlans.serializer(), offer).toByteArray()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/planes") { ex -> ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
            start()
        }
        System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${http.address.port}")
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-cuenta").toString())
        val graph = AppGraph(DesktopPlatform())
        fun signup(name: String, w: Int, h: Int, step: Int) = scene(name, w, h) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(graph, scope) }
            VitrinaTheme(dark = false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        CloudAccountScreen(CloudMode.SIGNUP, initialType = BusinessType.COLMADO, initialBusiness = "Colmado La Esquina", initialStep = step) {}
                    }
                }
            }
        }
        signup("cuenta-negocio-celular", 412, 860, 0)
        signup("cuenta-plan-pc", 1280, 800, 1)
        http.stop(0); graph.repo.close()
        System.clearProperty("vitrina.cloudUrl")
    }

    /** Un colmado con su caja, bancos, ventas de varios meses, báscula y tarjetas de regalo. */
    private fun negocio() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-colmado").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var popular = 0L
        var cards = 0L
        var payable = 0L
        var ana = 0L
        var carmen = 0L
        var saleId = 0L
        var quoteId = 0L
        var statement: LoadedStatement? = null
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false,
                address = "Calle Duarte 12, Santiago", phone = "809-555-0123", taxId = "131-45678-9",
                printerId = "guia-pos80", printerName = "POS-80 (USB)", paperWidthMm = 80, autoPrint = true, openDrawer = true,
                ticketFooter = "¡Gracias por su compra!", modQuotes = true, modLabels = true, maxDiscountPct = 10,
                modTaller = false, modImei = false, modVariants = false,
            ).copy(scaleOn = true, scalePrefixes = "20,21"))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            ana = repo.saveUser(null, "Ana Pérez", "1357", Roles.SELLER, true)
            repo.setUserPermissions(ana, Permissions.defaults(Roles.SELLER) + Permission.SELL_CREDIT)
            repo.saveUser(null, "Luis Gómez", "8642", Roles.SELLER, true)

            popular = repo.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 45_000_000, true, true)
            repo.saveBankAccount(null, Banks.BANK, "Banreservas", Banks.SAVINGS, "0012", 6_120_000, true, false)

            suspend fun p(name: String, code: String, price: Long, rate: Double, unit: String = "und", scale: String? = null) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 7 / 10, price, 120.0, 5.0, unit, rate > 0, true, null, "",
                    scale = scale?.let { ScaleInfo(it, 7) }, taxRate = rate)))!!
            val arroz = p("Arroz Selecto 5 lb", "7460170303012", 24_500, 0.0)
            val habichuelas = p("Habichuelas rojas La Famosa", "7460170311208", 6_500, 0.0)
            val aceite = p("Aceite Crisol 1 L", "7460170320019", 21_000, 16.0)
            val cafe = p("Café Santo Domingo 1 lb", "7460170330018", 32_000, 16.0)
            val refresco = p("Refresco Coca-Cola 2 L", "7501055300075", 12_500, 18.0)
            val cerveza = p("Cerveza Presidente grande", "7460170340017", 17_500, 18.0)
            p("Pan sobao", "PAN-01", 1_000, 0.0)
            p("Huevos (unidad)", "HUE-01", 900, 0.0)
            p("Salami Induveca", "", 32_000, 18.0, "lb", "01236")
            p("Queso de freír", "", 21_000, 18.0, "lb", "01235")
            val dev = repo.deviceId

            // Meses anteriores (para el flujo de dinero).
            val today = Time.local(Time.now()).date
            val inMonth = listOf(41_200_000L, 44_800_000L, 39_900_000L, 47_300_000L, 52_100_000L)
            val outMonth = listOf(33_000_000L, 35_400_000L, 37_900_000L, 34_200_000L, 38_600_000L)
            for (back in 5 downTo 1) {
                val first = LocalDate(today.year, today.monthNumber, 1).minus(DatePeriod(months = back))
                val at = Time.startOfDay(first) + 10L * 86_400_000L + 11 * 3_600_000L
                val sold = inMonth[5 - back]
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(arroz, 1.0).copy(price = sold)), null, "Consumidor final", 0, PaymentMethods.CASH, sold, null, dev, null, "Ana", at))
                val out = outMonth[5 - back]
                repo.db.payableQueries.insert(Payables.PURCHASE, null, "Distribuidora Caribe", "Compra", "", null, null, out * 7 / 10, 0, at, "", "", "Ana", at, at)
                val pid = repo.db.payableQueries.lastId().executeAsOne()
                repo.db.payableQueries.insertPayment(pid, out * 7 / 10, PaymentMethods.TRANSFER, "", "Ana", dev, at)
                repo.db.payableQueries.setBalance(0, Payables.PAID, at, pid)
                repo.bankEntry(popular, out / 10, "Alquiler del local", "Alquiler", at = at)
            }

            // Hoy: la caja con su efectivo, sus movimientos y las ventas del día.
            repo.openCashSession(300_000)
            repo.cashMove(CashMoveType.IN, 200_000, "Cambio para la caja")
            repo.cashMove(CashMoveType.EXPENSE, 15_000, "Mensajería", category = "Mensajería")
            saleId = repo.recordSale(listOf(CartLine.of(arroz, 2.0), CartLine.of(aceite, 1.0), CartLine.of(refresco, 1.0)), null, 0, PaymentMethods.CASH, 100_000, null)
            repo.recordSale(listOf(CartLine.of(cerveza, 6.0)), null, 0, PaymentMethods.CASH, 110_000, null)
            repo.recordSale(listOf(CartLine.of(cafe, 2.0), CartLine.of(habichuelas, 4.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 90_000, accountId = popular, ref = "778812")))
            repo.recordSale(listOf(CartLine.of(arroz, 4.0), CartLine.of(aceite, 2.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 140_000, accountId = popular, ref = "556120")))
            repo.recordSale(listOf(CartLine.of(refresco, 2.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 25_000, accountId = popular)))
            repo.recordSale(listOf(CartLine.of(cerveza, 2.0), CartLine.of(refresco, 1.0)), null, 0, PaymentMethods.CASH, 0, null,
                pays = listOf(PayPart(PaymentMethods.CASH, 27_500, received = 30_000), PayPart(PaymentMethods.TRANSFER, 20_000, accountId = popular, ref = "901233")))
            // Tarjetas: un depósito ya registrado y cobros por depositar.
            repeat(3) { repo.recordSale(listOf(CartLine.of(arroz, 10.0)), null, 0, PaymentMethods.CARD, 0, null) }
            cards = repo.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }.id
            repo.settleCards(cards, popular, repo.unsettledCards(cards), 3.5, Banks.settle(735_000, 3.5, 0, arrived = 709_800), "Azul", "LQ-1207")
            listOf(1.0, 3.0, 2.0, 5.0).forEach { q -> repo.recordSale(listOf(CartLine.of(cafe, q)), null, 0, PaymentMethods.CARD, 0, null) }
            repo.depositCash(popular, 200_000, "00451")
            // Clientes: doña Carmen tiene crédito.
            carmen = repo.saveClient(null, "Carmen Rosario", "809-555-0199", "", "", "Calle 5 #8", "")
            repo.applyLocal(Op.SaveClient(carmen, "Carmen Rosario", "809-555-0199", "", "", "Calle 5 #8", "", creditLimit = 1_000_000))
            repo.recordSale(listOf(CartLine.of(arroz, 4.0), CartLine.of(habichuelas, 6.0)), repo.clientById(carmen), 0, PaymentMethods.CREDIT, 0, null)
            // Una factura del suplidor por pagar y la luz pagada desde el banco.
            payable = repo.savePayable(null, Payables.OTHER, null, "Distribuidora Caribe", "Factura B0100004512", "B0100004512", 1_850_000,
                Time.startOfDay(LocalDate(today.year, today.monthNumber, 15)), "", "")
            val luz = repo.savePayable(null, Payables.EXPENSE, null, "Edenorte", "Luz de este mes", "", 680_000, null, "", "")
            repo.payPayable(luz, 680_000, PaymentMethods.TRANSFER, bank = com.vitrinapos.data.PayFrom(popular, Banks.FORM_TRANSFER, "TRF-77120"))
            // Una cotización para una fiesta.
            val colegio = repo.saveClient(null, "Colegio San José", "809-555-0144", "", "", "", "")
            quoteId = repo.saveQuote(null, repo.clientById(colegio), "Colegio San José",
                listOf(CartLine.of(refresco, 24.0), CartLine.of(habichuelas, 10.0), CartLine.of(arroz, 6.0)), 0, 15, "", QuoteStatus.SENT)
            // Tarjetas de regalo.
            fun exp(days: Int) = Time.addDays(Time.startOfDay(), days) + 86_399_000L
            val nav = repo.createGiftBatch("Navidad 2026", GiftCards.AMOUNT, 100_000, null, 100_000, true, 30, exp(90), "nav", "Feliz Navidad", "¡Feliz Navidad!", null)
            repo.createGiftBatch("Clientes fieles", GiftCards.AMOUNT, 50_000, null, 0, false, 20, exp(45), "eleg", "Gracias por preferirnos", "", null)
            repo.giftCardsOfBatch(nav).take(8).forEach { repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(it.code)!!)), null, 0, PaymentMethods.CASH, 100_000, null) }

            // El estado de cuenta del Popular (CSV), con un cargo que Vitrina no tiene y una transferencia que no aparece.
            fun dmy(d: LocalDate) = "%02d/%02d/%d".format(d.dayOfMonth, d.monthNumber, d.year)
            val until = Time.addDays(Time.startOfDay(), 1)
            val closing = repo.balanceAt(popular, until) - 25_000 - 15_000
            val csv = "Fecha,Descripción,Referencia,Débito,Crédito,Balance\n" +
                "${dmy(today)},DEP EFECTIVO 00451,00451,,\"2,000.00\",\n" +
                "${dmy(today)},TRF 778812 JOSE MARTINEZ,778812,,\"900.00\",\n" +
                "${dmy(today)},TRF 556120 MARIA PENA,556120,,\"1,400.00\",\n" +
                "${dmy(today)},TRF 901233,901233,,\"200.00\",\n" +
                "${dmy(today)},PAGO EDENORTE TRF-77120,TRF-77120,\"6,800.00\",,\n" +
                "${dmy(today)},DEPOSITO AZUL LQ-1207,LQ-1207,,\"7,098.00\",\n" +
                "${dmy(today)},CARGO MANEJO CUENTA,,150.00,,\"${"%,.2f".format(java.util.Locale.US, closing / 100.0)}\"\n"
            val rows = Sheets.read("estado-popular.csv", csv.toByteArray())
            statement = LoadedStatement("estado-popular-diciembre.csv", rows, BankReconcile.read(rows))
        }
        val ps = repo.products.value
        fun cart(app: AppState) {
            app.clearCart()
            app.cart += CartLine.of(ps.first { it.code == "7460170303012" }, 2.0)
            app.cart += CartLine.of(ps.first { it.code == "7460170320019" }, 1.0)
            app.cart += CartLine.of(ps.first { it.code == "7501055300075" }, 3.0)
            app.cart += CartLine.of(ps.first { it.code == "PAN-01" }, 10.0)
        }
        val p = runBlocking { repo.payable(payable)!! }
        val carmenClient = runBlocking { repo.clientById(carmen) }

        // ---- 1 · Primeros pasos ----
        scene("quien-usa-pc", 1280, 760) { App(g) { app -> app.repo.currentUser.value = null } }
        shoot(g, "usuarios-pc", 1280, 760) { it.selectTab(Screen.More); it.open(Screen.Users) }
        shoot(g, "permisos-celular", 412, 3200, 1870..2460) { it.selectTab(Screen.More); it.open(Screen.Users); it.open(Screen.UserDetail(ana)) }
        shoot(g, "config-impuestos-celular", 412, 620, 0..250) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("impuestos")) }
        // config-impresora-celular e impresora-red-celular las hace ImpresoraShots (con un celular Android de mentira).
        // ---- 2 · Vender y cobrar ----
        shoot(g, "vender-pc", 1280, 760) { cart(it); it.selectTab(Screen.Pos) }
        shoot(g, "vender-celular", 412, 860) { cart(it); it.selectTab(Screen.Pos) }
        shoot(g, "cobrar-celular", 412, 1250, 520..1250) { cart(it); it.selectTab(Screen.Pos); it.open(Screen.Checkout) }
        shoot(g, "combinado-celular", 412, 1600, 520..1600) {
            cart(it); it.cartPayMethod = PaymentMethods.COMBINED
            it.cartPays += PayPart(PaymentMethods.CASH, 50_000, received = 50_000)
            it.cartPays += PayPart(PaymentMethods.TRANSFER, 67_500, accountId = popular, ref = "445120")
            it.selectTab(Screen.Pos); it.open(Screen.Checkout)
        }
        shoot(g, "credito-celular", 412, 1450, 520..1450) {
            cart(it); it.cartPayMethod = PaymentMethods.CREDIT; it.cartClient = carmenClient
            it.selectTab(Screen.Pos); it.open(Screen.Checkout)
        }
        shoot(g, "regalo-pc", 1280, 600) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.GiftCards) }
        shoot(g, "cotizacion-pc", 1280, 860) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Quotes); it.open(Screen.QuoteEditor(quoteId)) }
        shoot(g, "venta-celular", 412, 1000) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.SalesHistory); it.open(Screen.SaleDetail(saleId)) }
        shoot(g, "devolucion-celular", 412, 900) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.SaleDetail(saleId)); it.open(Screen.SaleReturn(saleId)) }
        // ---- 3 · Caja y bancos ----
        shoot(g, "caja-celular", 412, 1100, 0..960) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Banks); it.open(Screen.Cash) }
        // La caja en la computadora, contando: lo que debe haber a la izquierda y "Contar el dinero" a la derecha.
        com.vitrinapos.ui.screens.CashCountPreview.bills = mapOf(100_000L to 2, 50_000L to 1, 10_000L to 3, 5_000L to 1, 2_500L to 2)
        try { shoot(g, "caja-pc", 1280, 900) { it.clearCart(); it.selectTab(Screen.Banks); it.open(Screen.Cash) } }
        finally { com.vitrinapos.ui.screens.CashCountPreview.bills = emptyMap() }
        bare(g, "depositar-celular", 412, 860) { Box(Modifier.fillMaxSize()) { CashScreen(); DepositCashDialog({}, {}) } }
        shoot(g, "bancos-pc", 1280, 900) { it.clearCart(); it.selectTab(Screen.Banks) }
        shoot(g, "cuenta-banco-pc", 1280, 800) { it.clearCart(); it.selectTab(Screen.Banks); it.open(Screen.BankAccount(popular)) }
        bare(g, "pagar-desde-celular", 412, 980) { Box(Modifier.fillMaxSize()) { PayablesScreen(); PayPayableDialog(p) {} } }
        shoot(g, "tarjetas-pc", 1280, 860) { it.clearCart(); it.selectTab(Screen.Banks); it.open(Screen.CardDeposit(cards)) }
        bare(g, "sacar-efectivo-celular", 412, 860) { Box(Modifier.fillMaxSize()) { BanksScreen(false); CashFromBankDialog(popular, {}, initial = 300_000) {} } }
        bare(g, "cuadre-pc", 1300, 860) { BankReconScreen(popular, true, statement) }
        shoot(g, "flujo-pc", 1300, 560) { it.clearCart(); it.selectTab(Screen.Reports); it.open(Screen.MoneyFlow) }
        // ---- 5 · Báscula (las etiquetas; lo de la báscula conectada va en bascula()) ----
        shoot(g, "bascula-pc", 1300, 860) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.ScaleLabels) }
        repo.close()
    }

    /** Lo que dice la báscula de prueba (null = no contesta). */
    @Volatile private var frame: String? = "ST,GS,  1.250lb\r\n"

    /**
     * 5 · La báscula conectada a la caja: el mismo colmado, con una báscula Toledo de prueba por USB-serie (COM4),
     * sus pesables (con tara, mínimo y "Mostrar en Pesables") y algo de lo demás.
     */
    private fun bascula() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-bascula").toString())
        val g = AppGraph(BasculaDePrueba(DesktopPlatform()) { frame })
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modVariants = false).copy(
                liveScaleOn = true, liveScaleLink = LiveScale.LINK_USB, liveScalePort = "COM4", liveScalePortName = "COM4 · USB-SERIAL CH340",
                liveScaleProto = LiveScale.TOLEDO, liveScaleFormat = "7E1", liveScaleBaud = 9600, liveScaleTare = 0.0,
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            suspend fun p(name: String, code: String, price: Long, unit: String = "und", rate: Double = 18.0, scale: String? = null, weigh: WeighInfo? = null) =
                repo.saveProduct(ProductDraft(null, name, code, null, null, price * 7 / 10, price, 120.0, 5.0, unit, rate > 0, true, null, "",
                    scale = scale?.let { ScaleInfo(it, 7) }, taxRate = rate, weigh = weigh ?: WeighInfo()))
            // Los pesables salen por nombre: en el celular, los 4 primeros y "Ver todos"; en la computadora, 6.
            p("Chuleta ahumada", "", 22_000, "lb", weigh = WeighInfo(quick = true))
            p("Jamón de pierna", "", 28_000, "lb", scale = "01237", weigh = WeighInfo(quick = true))
            p("Pechuga de pollo", "", 18_500, "lb", rate = 0.0, weigh = WeighInfo(quick = true))
            p("Queso de freír", "", 26_000, "lb", scale = "01235", weigh = WeighInfo(quick = true))
            p("Salami Induveca", "", 32_000, "lb", scale = "01236", weigh = WeighInfo(tare = 0.02, min = 0.1, quick = true))
            p("Yuca", "", 4_000, "lb", rate = 0.0, weigh = WeighInfo(quick = true))
            p("Zanahoria", "", 4_500, "lb", rate = 0.0, weigh = WeighInfo(quick = true))
            p("Arroz suelto", "", 3_500, "lb", rate = 0.0)
            p("Carne de res", "", 70_000, "kg", rate = 0.0)
            p("Refresco Coca-Cola 2 L", "7501055300075", 12_500)
            p("Pan sobao", "PAN-01", 1_000, rate = 0.0)
            p("Aceite Crisol 1 L", "7460170320019", 21_000, rate = 16.0)
            p("Cerveza Presidente grande", "7460170340017", 17_500)
        }
        val ps = repo.products.value
        fun prod(n: String) = ps.first { it.name.startsWith(n) }
        // Lo que lleva la venta: dos cosas pesadas y un refresco (son 3 artículos, aunque las libras sumen 2.125).
        // Se ponen directo (como las deja la báscula) para que no salga el aviso de "agregado" encima.
        fun cart(app: AppState) {
            app.clearCart()
            app.cart += CartLine.of(prod("Jamón"), 1.25).copy(scale = "peso:1:0")
            app.cart += CartLine.of(prod("Queso"), 0.875).copy(scale = "peso:2:1")
            app.cart += CartLine.of(prod("Refresco"), 1.0)
        }
        frame = "ST,GS,  1.250lb\r\n"
        shoot(g, "bascula-caja-pc", 1280, 800, frames = 70) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.ScaleDevice) }
        shoot(g, "vender-peso-pc", 1280, 800, frames = 70) { cart(it); it.selectTab(Screen.Pos) }
        shoot(g, "vender-peso-celular", 412, 860, frames = 70) { cart(it); it.selectTab(Screen.Pos) }
        frame = "ST,GS,  1.270lb\r\n"
        shoot(g, "pesar-celular", 412, 860, 470..860, frames = 70) { it.clearCart(); it.weighAutoMs = 600_000; it.selectTab(Screen.Pos); it.weighing = prod("Salami").id }
        frame = "US,GS,  0.640lb\r\n"
        shoot(g, "pesar-moviendose-celular", 412, 860, 470..860, frames = 70) { it.clearCart(); it.selectTab(Screen.Pos); it.weighing = prod("Queso").id }
        frame = null
        shoot(g, "bascula-sin-respuesta-celular", 412, 860, 0..130, frames = 220) { it.clearCart(); it.selectTab(Screen.Pos) }
        frame = "ST,GS,  1.250lb\r\n"
        shoot(g, "producto-peso-celular", 412, 2600, 1135..1893, frames = 50) { it.clearCart(); it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(prod("Salami").id)) }
        repo.close()
    }

    /** 4 · Productos e inventario: el Colmado La Esquina con fundas, ofertas, compras, almacén y conteo. */
    private fun parte4() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-parte4").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var menta = 0L
        var cafe = 0L
        var caribe = 0L
        var compraItems = emptyMap<Long, Double>()
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false,
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            caribe = repo.saveSupplier(null, "Distribuidora Caribe", "Ramón Peña", "809-555-0170", "", "130456782", "Av. Circunvalación, Santiago", "Visita los martes")
            val rodriguez = repo.saveSupplier(null, "Comercial Rodríguez", "Yolanda Rodríguez", "809-555-0181", "", "", "", "")
            val viveres = repo.saveCategory(null, "Víveres", 0xFF2E7D32)
            val bebidas = repo.saveCategory(null, "Bebidas", 0xFF1565C0)
            val dulces = repo.saveCategory(null, "Dulces", 0xFFC2185B)
            suspend fun p(name: String, code: String, cost: Long, price: Long, stock: Double, min: Double, cat: Long, sup: Long?, rate: Double = 18.0,
                          packs: List<com.vitrinapos.data.Pack>? = null) =
                repo.saveProduct(ProductDraft(null, name, code, cat, sup, cost, price, stock, min, "und", rate > 0, true, null, "", taxRate = rate, packs = packs))
            // La menta de la guía (4.2): cuesta RD$100 la funda de 100 (RD$1.00 c/u), se vende a RD$2.50, la funda a RD$145 y "3 por 5".
            menta = p("Menta Halls", "7622210100658", 100, 250, 1000.0, 100.0, dulces, rodriguez, packs = listOf(
                com.vitrinapos.data.Pack("Funda", 100.0, 14_500, "7622210100665"),
                com.vitrinapos.data.Pack(qty = 3.0, price = 500, deal = true),
            ))
            val huevos = p("Huevos (unidad)", "HUE-01", 650, 900, 210.0, 60.0, viveres, caribe, 0.0, listOf(com.vitrinapos.data.Pack("Cartón", 30.0, 24_000, "HUE-30")))
            val cerveza = p("Cerveza Presidente grande", "7460170340017", 13_000, 17_500, 96.0, 24.0, bebidas, caribe,
                packs = listOf(com.vitrinapos.data.Pack("Caja", 12.0, 195_000, "7460170340024")))
            cafe = p("Café Santo Domingo 1 lb", "7460170330018", 23_500, 32_000, 40.0, 10.0, viveres, caribe, 16.0)
            val arroz = p("Arroz Selecto 5 lb", "7460170303012", 18_500, 24_500, 120.0, 20.0, viveres, caribe, 0.0)
            val aceite = p("Aceite Crisol 1 L", "7460170320019", 16_000, 21_000, 4.0, 6.0, viveres, caribe, 16.0)
            val refresco = p("Refresco Coca-Cola 2 L", "7501055300075", 9_000, 12_500, 30.0, 6.0, bebidas, caribe)
            p("Habichuelas rojas La Famosa", "7460170311208", 4_800, 6_500, 0.0, 12.0, viveres, caribe, 0.0)
            p("Galletas Club Social", "7622300441937", 1_100, 1_500, 48.0, 12.0, dulces, rodriguez)
            // Una compra de la semana, una merma y el almacén del patio con mercancía.
            repo.savePurchase(repo.db.supplierQueries.selectAll().executeAsList().firstOrNull { it.id == caribe }, "Distribuidora Caribe", "130456782", "B0100004512",
                Time.addDays(Time.startOfDay(), -3), listOf(PurchaseLine(arroz, 40.0, 18_500), PurchaseLine(cerveza, 48.0, 13_000)), 112_320, PaymentMethods.CREDIT, "",
                dueAt = Time.addDays(Time.startOfDay(), 27))
            repo.savePayable(null, Payables.OTHER, null, "Comercial Rodríguez", "Factura de mercancía", "B0100000877", 640_000, Time.addDays(Time.startOfDay(), -2), "", "")
            repo.savePayable(null, Payables.EXPENSE, null, "Edenorte", "Luz del local", "", 680_000, Time.addDays(Time.startOfDay(), 5), Payables.MONTHLY, "")
            repo.savePayable(null, Payables.EXPENSE, null, "Don Rafael (dueño del local)", "Alquiler del local", "", 2_500_000, Time.addDays(Time.startOfDay(), 12), Payables.MONTHLY, "")
            repo.stockLoss(huevos, 6.0, "Dañado", "Se cayó un cartón")
            repo.saveBranch(repo.branchId, "Tienda", "Calle Duarte 12, Santiago", "809-555-0123")
            val patio = repo.saveBranch(null, "Almacén del patio", "Detrás del colmado", "", warehouse = true)
            repo.moveStock(repo.branchId, patio, listOf(TransferLine(arroz, 80.0), TransferLine(cerveza, 72.0), TransferLine(refresco, 30.0)), "Lo que no cabe en la tienda")
            // Un conteo a medias: el arroz cuadra, del aceite falta uno y del café sobra uno.
            repo.saveCountDraft(mapOf(arroz to (80.0 to 80.0), aceite to (3.0 to 4.0), cafe to (41.0 to 40.0)))
            compraItems = linkedMapOf(menta to 10.0, huevos to 120.0, cafe to 12.0)
        }
        val ps = repo.products.value
        fun prod(id: Long) = ps.first { it.id == id }
        // 4.1 La ficha de un producto: en el celular ① foto y nombre y ② el precio; en la computadora, toda.
        shoot(g, "producto-ficha-celular", 412, 1300, 0..1000) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(cafe)) }
        shoot(g, "producto-ficha-pc", 1280, 1060) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(cafe)) }
        // 4.2 Por funda o caja: la funda y las ofertas de la menta.
        shoot(g, "presentaciones-celular", 412, 3300, 1000..2062) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(menta)) }
        // 4.2 La ficha de la menta en la computadora (costo, precio, la funda, la oferta y "10 fundas (1000)") y, en el
        // celular, la existencia contada en fundas.
        shoot(g, "mentas-ficha-pc", 1280, 1900) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(menta)) }
        shoot(g, "mentas-precio-celular", 412, 3300, 570..728) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(menta)) }
        shoot(g, "mentas-existencia-celular", 412, 3300, 2262..2512) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(menta)) }
        // 4.1 La categoría con buscador ("gal": las que coinciden y "Crear") y "¿Cómo lo vendes?".
        val cats = repo.categories.value
        val catItems = cats.map { c -> com.vitrinapos.ui.components.PickItem(c.id.toString(), c.name, ps.count { it.categoryId == c.id }) }
        shootOver(g, "producto-categoria-pc", 1280, 760, setup = { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm()) }) {
            com.vitrinapos.ui.components.CategoryPickerDialog(catItems, cats.first { it.name == "Dulces" }.id.toString(), {}, {}, {}, initialQuery = "d")
        }
        shootOver(g, "producto-unidad-celular", 412, 860, 200..860, setup = { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm()) }) {
            com.vitrinapos.ui.components.UnitPickerDialog("funda", {}, {})
        }
        // 4.2 Al tocarla en Vender: unidad, ofertas o la funda, y cuántas (aquí 20).
        shoot(g, "vender-funda-celular", 412, 860, 384..860) { it.clearCart(); it.selectTab(Screen.Pos); it.packPickerQty = 20.0; it.packPicker = menta }
        // 2.1 Vender varias de una vez: la ventana pequeña en la computadora y "20*" en el buscador.
        shoot(g, "vender-rapido-pc", 1280, 760) { it.clearCart(); it.selectTab(Screen.Pos); it.packPickerQty = 20.0; it.packPicker = menta }
        shoot(g, "vender-20-pc", 1280, 760, 0..300) { it.clearCart(); it.sellTimes = 20; it.selectTab(Screen.Pos) }
        // 4.3 Siete mentas: el carrito reparte en 4 por 10 + 2 por 5 + 1.
        shoot(g, "ofertas-carrito-pc", 1280, 760) { it.clearCart(); it.addToCart(prod(menta), 7.0); it.selectTab(Screen.Pos) }
        // 4.4 Importar: un Excel con productos nuevos, cambios y un error.
        val rows = listOf(
            com.vitrinapos.data.ProductImport.exportHeader.take(9),
            listOf("7460170330018", "Café Santo Domingo 1 lb", "Víveres", "235.00", "335.00", "", "10", "und", "16"),
            listOf("7460170303012", "Arroz Selecto 5 lb", "Víveres", "185.00", "245.00", "", "20", "und", "EXENTO"),
            listOf("7460170311208", "Habichuelas rojas La Famosa", "Víveres", "50.00", "70.00", "", "12", "und", "EXENTO"),
            listOf("7460170309019", "Salsa de tomate Linda 8 oz", "Víveres", "28.00", "40.00", "36", "6", "und", "18"),
            listOf("7460170309026", "Pasta Princesa 1 lb", "Víveres", "38.00", "55.00", "48", "12", "und", "18"),
            listOf("7501055301003", "Agua Planeta Azul 20 oz", "Bebidas", "12.00", "20.00", "120", "24", "und", "18"),
            listOf("7622300441944", "Galletas Oreo", "Dulces", "22.00", "", "24", "6", "und", "18"),
        )
        val xlsx = Sheets.writeXlsx(listOf("Productos" to rows))
        shoot(g, "importar-pc", 1280, 800) { it.selectTab(Screen.Catalog); it.pendingImport = xlsx; it.open(Screen.ImportProducts) }
        // 4.4 De otro programa: la entrada, lo pegado de Excel, "¿Qué es cada columna?" y la guía en el celular.
        val pegado = listOf(
            listOf("Código", "Descripción", "P.Venta", "Costo", "Exist.", "", "Usuario"),
            listOf("7460170330018", "CAFE SANTO DOMINGO 1LB", "335.00", "235.00", "10", "S", "MARIA"),
            listOf("7460170303012", "ARROZ SELECTO 5LB", "245.00", "185.00", "20", "N", "MARIA"),
            listOf("7460170311208", "HABICHUELAS ROJAS LA FAMOSA", "70.00", "50.00", "12", "N", "JUAN"),
            listOf("7460170309019", "SALSA DE TOMATE LINDA 8OZ", "40.00", "28.00", "36", "S", "MARIA"),
            listOf("7501055301003", "AGUA PLANETA AZUL 20OZ", "20.00", "12.00", "120", "S", "JUAN"),
        )
        shoot(g, "importar-inicio-pc", 1280, 760) { it.selectTab(Screen.Catalog); it.open(Screen.ImportProducts) }
        shoot(g, "importar-pegar-pc", 1280, 640) { it.selectTab(Screen.Catalog); it.pendingPaste = pegado.joinToString("\n") { r -> r.joinToString("\t") }; it.open(Screen.ImportProducts) }
        shoot(g, "importar-columnas-pc", 1280, 820) { it.selectTab(Screen.Catalog); it.pendingImport = Sheets.writeText(pegado, '\t'); it.open(Screen.ImportProducts) }
        shoot(g, "importar-guia-celular", 412, 860) { it.selectTab(Screen.Catalog); it.pendingImportGuide = true; it.open(Screen.ImportProducts) }
        // 4.5 Una compra nueva con la funda de menta (10 fundas: se toca "Funda (100)"), huevos y café.
        shoot(g, "compra-celular", 412, 1300, 0..1160, taps = listOf(291 to 527)) { it.selectTab(Screen.More); it.open(Screen.Inventory); it.open(Screen.StockEntry(supplierId = caribe, items = compraItems)) }
        // 4.6 Inventario y conteo.
        shoot(g, "inventario-pc", 1280, 940) { it.selectTab(Screen.More); it.open(Screen.Inventory) }
        shoot(g, "conteo-celular", 412, 860) { it.selectTab(Screen.More); it.open(Screen.Inventory); it.open(Screen.StockCount) }
        // 4.7 El almacén del patio.
        shoot(g, "almacenes-pc", 1280, 800) { it.selectTab(Screen.More); it.open(Screen.Inventory); it.open(Screen.Warehouses()) }
        // 4.8 Proveedores.
        shoot(g, "proveedores-celular", 412, 860, 0..420) { it.selectTab(Screen.More); it.open(Screen.Suppliers) }
        shoot(g, "por-pagar-celular", 412, 860) { it.selectTab(Screen.More); it.open(Screen.Payables) }
        repo.close()
    }

    /** 4.10 y 4.11: el Catálogo listo de un colmado (contra una nube de prueba) y ponerles precio. */
    private fun plantillas() {
        val http = PlantillasTest.fakeCloud()
        System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${http.address.port}")
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-plantillas").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        try {
            runBlocking {
                repo.saveSettings(repo.settings.value.copy(businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true,
                    currencySymbol = "RD$", modTaller = false, modImei = false, modVariants = false))
                repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            }
            // Catálogo listo: ya tiene dos productos de la lista y lleva unos marcados, con su código, costo, precio y existencia.
            runBlocking {
                repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Arroz de segunda (libra)", "7460123000023", null, null, 3_000, 3_500, 50.0, 0.0, "lb", false, true, null, ""))
                repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Arroz Campo 5 lb", "7460123000030", null, null, 19_500, 23_500, 10.0, 0.0, "und", false, true, null, ""))
            }
            val lines = com.vitrinapos.data.ProductTemplates.merge(listOf(PlantillasTest.template("colmado")))
            fun k(n: String) = com.vitrinapos.data.ReadyCatalog.key(lines.first { it.item.name == n })
            val edits = mapOf(
                "Arroz selecto (libra)" to com.vitrinapos.data.ReadyCatalog.Edit(cost = "32", price = "40", stock = "100"),
                "Arroz premium (libra)" to com.vitrinapos.data.ReadyCatalog.Edit(code = "7460123000016", cost = "38"),
                "Arroz selecto 5 lb" to com.vitrinapos.data.ReadyCatalog.Edit(cost = "176", price = "220", stock = "12"),
            )
            val marked = listOf("Arroz selecto (libra)", "Arroz premium (libra)", "Arroz integral (libra)", "Arroz selecto 5 lb", "Arroz La Garza 5 lb", "Habichuelas rojas (libra)")
            repo.metaPut(com.vitrinapos.data.ReadyCatalog.draftKey(""), com.vitrinapos.data.ReadyCatalog.encode(com.vitrinapos.data.ReadyCatalog.Draft(marked.map(::k), edits.mapKeys { k(it.key) })))
            shoot(g, "catalogo-listo-pc", 1280, 800) { it.selectTab(Screen.Catalog); it.open(Screen.LoadTemplate()) }
            shoot(g, "catalogo-listo-celular", 412, 860) { it.selectTab(Screen.Catalog); it.open(Screen.LoadTemplate()) }
            repo.metaPut(com.vitrinapos.data.ReadyCatalog.draftKey(""), "")
            runBlocking {
                repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
                val t = PlantillasTest.template("colmado")
                repo.importProducts(com.vitrinapos.data.ProductTemplates.fileName(com.vitrinapos.data.ProductTemplates.kind("colmado")!!), com.vitrinapos.data.ImportPolicy.TEMPLATE,
                    com.vitrinapos.data.ProductTemplates.toImportItems(t.items, true))
                // Ya le puso precio a casi todo; faltan las cervezas y los licores (salen primero).
                val beer = repo.db.categoryQueries.selectAll().executeAsList().first { it.name == "Cervezas y licores" }.id
                val rows = repo.db.productQueries.selectActive().executeAsList()
                repo.setPrices(rows.filter { it.categoryId != beer }.map { com.vitrinapos.data.PriceChange(it.id, it.price) })
            }
            shoot(g, "plantillas-precios-celular", 412, 860, 0..760) { it.selectTab(Screen.Catalog); it.open(Screen.SetPrices) }
        } finally {
            repo.close(); http.stop(0); System.clearProperty("vitrina.cloudUrl")
        }
    }

    /** 7 · Clientes y crédito: los clientes del colmado, su crédito, un abono, el recibo y quién debe. */
    private fun parte7() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-parte7").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var carmen = 0L
        var recibo = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false,
                address = "Calle Duarte 12, Santiago", phone = "809-555-0123", taxId = "131-45678-9",
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            suspend fun p(name: String, code: String, price: Long, rate: Double) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 7 / 10, price, 500.0, 5.0, "und", rate > 0, true, null, "", taxRate = rate)))!!
            val arroz = p("Arroz Selecto 5 lb", "7460170303012", 24_500, 0.0)
            val habichuelas = p("Habichuelas rojas La Famosa", "7460170311208", 6_500, 0.0)
            val aceite = p("Aceite Crisol 1 L", "7460170320019", 21_000, 16.0)
            val salami = p("Salami Induveca 1 lb", "SAL-01", 32_000, 18.0)
            val leche = p("Leche Rica 1 L", "7460170350016", 8_500, 0.0)
            // Una cédula que pasa la revisión (el último número es el dígito verificador).
            fun cedula(start: String) = (0..9).map { start + it }.first { com.vitrinapos.fiscal.TaxId.check(it).valid }
            fun client(name: String, phone: String, doc: String, address: String, limit: Long) =
                repo.applyLocal(Op.SaveClient(null, name, phone, "", doc, address, "", creditLimit = limit)).jsonPrimitive.content.toLong()
            carmen = client("Carmen Rosario", "809-555-0199", cedula("0310012345"), "Calle 5 #8, Los Pinos", 1_000_000)
            val jose = client("José Martínez", "829-555-0112", cedula("0310045678"), "Calle Restauración 30", 500_000)
            val pedro = client("Pedro Almonte", "849-555-0134", "", "Callejón 2, Los Pinos", 300_000)
            client("Colegio San José", "809-555-0144", "", "", 0)
            val dev = repo.deviceId
            fun credit(c: Long, name: String, lines: List<CartLine>, daysAgo: Int, term: Int) {
                val at = Time.addDays(Time.startOfDay(), -daysAgo) + 10 * 3_600_000L
                repo.applyLocal(Op.RecordSale(lines, c, name, 0, PaymentMethods.CREDIT, 0, null, dev, null, "Bladimir Sánchez", at,
                    dueAt = Time.addDays(Time.startOfDay(at), term) + 86_399_000L))
            }
            credit(carmen, "Carmen Rosario", listOf(CartLine.of(arroz, 4.0), CartLine.of(habichuelas, 6.0), CartLine.of(aceite, 1.0)), 20, 15)
            credit(carmen, "Carmen Rosario", listOf(CartLine.of(salami, 2.0), CartLine.of(leche, 6.0)), 3, 30)
            credit(jose, "José Martínez", listOf(CartLine.of(arroz, 2.0), CartLine.of(aceite, 2.0)), 11, 15)
            credit(pedro, "Pedro Almonte", listOf(CartLine.of(arroz, 3.0), CartLine.of(leche, 4.0), CartLine.of(habichuelas, 4.0)), 27, 15)
            recibo = repo.receiveCreditPayment(carmen, null, 50_000, PaymentMethods.CASH, "")
        }
        val c = runBlocking { repo.clientById(carmen)!! }
        val owed = runBlocking { repo.clientBalance(carmen) }
        // 7.1 Los datos del cliente (la cédula revisada).
        shoot(g, "cliente-datos-celular", 412, 860, 0..600) { it.selectTab(Screen.More); it.open(Screen.Clients); it.open(Screen.ClientForm(carmen)) }
        // 7.2 La ficha con su crédito.
        shoot(g, "cliente-credito-celular", 412, 1300, 0..985) { it.selectTab(Screen.More); it.open(Screen.Clients); it.open(Screen.ClientDetail(carmen)) }
        // 7.3 Registrar un abono y su recibo.
        bare(g, "abono-celular", 412, 860) {
            Box(Modifier.fillMaxSize()) { com.vitrinapos.ui.screens.ClientDetailScreen(carmen); com.vitrinapos.ui.screens.CreditPaymentDialog(carmen, c.name, null, owed) {} }
        }
        shoot(g, "recibo-abono-celular", 412, 1000, 0..450) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(carmen)); it.open(Screen.CreditReceipt(recibo)) }
        // 7.4 Por cobrar: su captura (con las deudas sin venta) la hace DeudasShots ("deudas-por-cobrar-pc").
        repo.close()
    }
}
