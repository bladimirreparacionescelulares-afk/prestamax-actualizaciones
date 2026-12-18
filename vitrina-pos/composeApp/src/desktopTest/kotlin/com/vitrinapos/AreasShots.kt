package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.TicketPreview
import com.vitrinapos.ui.screens.addByCode
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Áreas del negocio: las 5 pantallas de la maqueta en celular y computadora (configuración, ficha del producto, vender,
 * ticket, inicio y reportes) y el mismo selector en inventario, gastos, cierre de caja y la pantalla para clientes.
 * Con -Dscreenshots=DIR.
 */
class AreasShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            println("Captura: $name")
        }

    private fun shoot(dir: File, g: AppGraph, name: String, w: Int, h: Int, user: String = "Bladimir", setup: (AppState) -> Unit) = scene(dir, name, w, h) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == user }; setup(app) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("areas").toString())
        val g = AppGraph(DesktopPlatform())
        val x = AreasSample(g.repo).build()
        val repo = g.repo

        // 1 · Configuración → Áreas del negocio.
        shoot(dir, g, "1-config-celular", 412, 1500) { it.selectTab(Screen.Home); it.open(Screen.Settings); it.open(Screen.AreaSettings) }
        shoot(dir, g, "1-config-pc", 1280, 860) { it.selectTab(Screen.Home); it.open(Screen.Settings); it.open(Screen.AreaSettings) }

        // 2 · Ficha del producto con su área.
        shoot(dir, g, "2-producto-celular", 412, 1300) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(x.cemento.id)) }
        shoot(dir, g, "2-producto-pc", 1280, 860) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(x.cemento.id)) }

        // 3 · Vender: el celular del dueño ve las dos áreas; el carrito lleva de las dos (cada línea con su punto de color).
        x.device("Celular", "Dueño")
        val mixed = { app: AppState -> app.cart.addAll(listOf(CartLine.of(x.arroz, 1.0), CartLine.of(x.tubo, 3.0))) }
        shoot(dir, g, "3-vender-celular", 412, 880) { app -> mixed(app); app.selectTab(Screen.Pos) }
        shoot(dir, g, "3-cobro-celular", 412, 880) { app -> mixed(app); app.selectTab(Screen.Pos); app.open(Screen.Checkout) }
        shoot(dir, g, "3-vender-pc", 1280, 800) { app -> mixed(app); app.selectTab(Screen.Pos) }
        // La Caja 2 vende solo la ferretería: ve solo sus productos y, si escanean uno del colmado, el aviso.
        x.device("Caja 2", "Computadora · lado de la ferretería", x.ferreteria)
        // (En la captura este equipo hace de Caja 2: la Caja 1 del colmado es otro.)
        runBlocking { repo.setDeviceAreas(com.vitrinapos.data.AreaDevice("caja-1", "Caja 1", "Computadora · lado del colmado", listOf(x.colmado))) }
        shoot(dir, g, "3-caja-ferreteria-pc", 1280, 800, "Pedro") { app -> app.cart.addAll(listOf(CartLine.of(x.tubo, 3.0), CartLine.of(x.llave, 1.0))); app.selectTab(Screen.Pos) }
        shoot(dir, g, "3-aviso-otra-area-celular", 412, 880, "Pedro") { app -> app.selectTab(Screen.Pos); app.addByCode(x.arroz.code, app.repo.products.value) }

        // 4 · El ticket: el área debajo del nombre y, al pie, la caja y quién atendió (80 y 58 mm); y el de una venta de las dos.
        val s = repo.currentSettings()
        fun ticket(name: String, saleId: Long, w: Int) = scene(dir, name, if (w == 80) 380 else 300, 720) {
            val sale = runBlocking { repo.saleById(saleId)!! }
            val items = runBlocking { repo.saleItems(saleId) }
            VitrinaTheme(dark = false) {
                Box(Modifier.fillMaxSize().background(Color(0xFFE9ECEB)), contentAlignment = Alignment.TopCenter) {
                    androidx.compose.material3.Surface(color = Color.White, modifier = Modifier.padding(12.dp)) {
                        TicketPreview(Ticket.forSale(s.copy(paperWidthMm = w), sale, items, area = repo.ticketArea(sale, items, s), station = repo.ticketStation(sale, s)), Modifier.padding(12.dp))
                    }
                }
            }
        }
        ticket("4-ticket-80mm", x.ferreSale, 80)
        ticket("4-ticket-58mm", x.ferreSale, 58)
        ticket("4-ticket-dos-areas-80mm", x.mixedSale, 80)

        // 5 · Inicio y reportes por área (y el mismo selector en inventario, gastos, cierre de caja y la pantalla para clientes).
        x.device("Caja 1", "Computadora · lado del colmado", x.colmado)
        shoot(dir, g, "5-inicio-pc", 1280, 860) { it.selectTab(Screen.Home) }
        shoot(dir, g, "5-inicio-celular", 412, 1100) { it.selectTab(Screen.Home) }
        shoot(dir, g, "5-reportes-pc", 1280, 1000) { it.selectTab(Screen.Home); it.open(Screen.Reports) }
        shoot(dir, g, "5-reportes-ferreteria-celular", 412, 1200) { it.areaFilter = x.ferreteria; it.selectTab(Screen.Home); it.open(Screen.Reports) }
        shoot(dir, g, "5-inventario-celular", 412, 880) { it.areaFilter = x.ferreteria; it.selectTab(Screen.Home); it.open(Screen.Inventory) }
        shoot(dir, g, "5-gastos-celular", 412, 880) { it.areaFilter = x.ferreteria; it.selectTab(Screen.More); it.open(Screen.Payables) }
        runBlocking {
            // Un cierre de cada caja para el reporte de cierres.
            repo.openCash.value?.let { repo.closeCashSession(it, repo.expectedCash(it), "") }
                ?: repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOneOrNull()?.let { repo.closeCashSession(it, repo.expectedCash(it), "") }
            repo.db.cashSessionQueries.selectOpen("caja-2").executeAsOneOrNull()?.let { s2 ->
                repo.applyLocal(com.vitrinapos.data.Op.CloseCash(s2.id, repo.expectedCash(s2), "", user = "Pedro"))
            }
            repo.openCashSession(200_000)
        }
        shoot(dir, g, "5-cierre-celular", 412, 2650) { it.areaFilter = null; it.selectTab(Screen.More); it.open(Screen.Cash) }
        shoot(dir, g, "5-cierre-ferreteria-pc", 1280, 2000) { it.areaFilter = x.ferreteria; it.selectTab(Screen.More); it.open(Screen.Cash) }
        repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
        runBlocking { repo.updateSettings { it.copy(tvOfferIds = listOf(x.arroz, x.leche, x.tubo, x.cemento).joinToString(",") { p -> p.id.toString() }, tvArea = x.ferreteria) } }
        shoot(dir, g, "5-pantalla-celular", 412, 1000) { it.selectTab(Screen.More); it.open(Screen.PharmaTv) }
        repo.metaPut("role", com.vitrinapos.data.NetRole.SOLO)
        // Pedro (ferretería) con "Cada empleado ve solo su área": su inicio y sus reportes son de la ferretería.
        x.device("Celular", "Dueño")
        shoot(dir, g, "5-empleado-ferreteria-celular", 412, 1000, "Pedro") { it.selectTab(Screen.Home) }
        repo.close()
    }
}
