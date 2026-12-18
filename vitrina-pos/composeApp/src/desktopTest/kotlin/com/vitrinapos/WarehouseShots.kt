package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.TransferLine
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas de almacenes. ./gradlew :composeApp:desktopTest --tests com.vitrinapos.WarehouseShots -Dscreenshots=/carpeta */
class WarehouseShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, h: Int, w: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, h: Int, w: Int, setup: (AppState) -> Unit) = scene(dir, name, h, w) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("almacen").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var depot = 0L
        var cargador = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Celulares RD", onboarded = true))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.saveBranch(1, "Tienda", "Av. Duarte 45", "809-555-0100", true)
            depot = repo.saveBranch(null, "Depósito trasero", "", "", true, warehouse = true)
            val santiago = repo.saveBranch(null, "Sucursal Santiago", "Calle del Sol 12", "809-555-0200", true)
            suspend fun p(name: String, code: String, cost: Long, price: Long, tienda: Double, min: Double, dep: Double, sti: Double): Long {
                val id = repo.saveProduct(ProductDraft(null, name, code, null, null, cost, price, tienda, min, "und", true, true, null, ""))
                if (dep > 0) repo.savePurchase(null, "Distribuidora Caribe", "", "", Time.startOfDay(), listOf(PurchaseLine(id, dep + sti, cost)), 0, "Contado", "", branchId = depot)
                if (sti > 0) repo.moveStock(depot, santiago, listOf(TransferLine(id, sti)))
                return id
            }
            cargador = p("Cargador 20W", "CRG-20", 40_000, 95_000, 3.0, 10.0, 48.0, 12.0)
            p("Funda iPhone 15", "FND-15", 15_000, 45_000, 14.0, 10.0, 120.0, 9.0)
            p("Audífonos BT Pro", "AUD-BT", 90_000, 220_000, 0.0, 5.0, 25.0, 4.0)
            p("Cable USB-C 1 m", "CBL-C1", 8_000, 25_000, 40.0, 15.0, 200.0, 30.0)
            p("Mica de vidrio A54", "MIC-54", 5_000, 25_000, 6.0, 12.0, 80.0, 10.0)
        }
        shoot(dir, g, "almacen-pc-01", 860, 1440) { it.open(Screen.Warehouses()) }
        shoot(dir, g, "almacen-pc-02-pasar", 860, 1440) { it.open(Screen.Warehouses(1)) }
        shoot(dir, g, "almacen-01", 1300, 412) { it.selectTab(Screen.More); it.open(Screen.Warehouses()) }
        shoot(dir, g, "almacen-01b-pasar", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.Warehouses(1)) }
        shoot(dir, g, "almacen-02-mover", 900, 412) { it.selectTab(Screen.More); it.open(Screen.MoveStock(depot, 1, cargador, 7.0)) }
        repo.close()
    }
}
