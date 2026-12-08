package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DrugInfo
import com.vitrinapos.data.LotIn
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** 1.73: capturas de medicamentos, lotes y vencimientos con datos de ejemplo. */
class PharmaShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("farmacia-lotes").toString())
        val g = AppGraph(DesktopPlatform())
        var los = 0L; var coz = 0L
        lateinit var cart: List<CartLine>
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHARMACY.apply(r.settings.value).copy(businessName = "Farmacia Los Ángeles", onboarded = true, currencySymbol = "RD$", posView = "LIST"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val day = 86_400_000L
            fun d(n: String, c: String, cost: Long, price: Long, drug: DrugInfo) = ProductDraft(null, n, c, null, null, cost, price, 0.0, 3.0, "und", false, true, null, "", drug = drug)
            coz = r.saveProduct(d("Cozaar 50 mg", "COZ-50", 70000, 135000, DrugInfo("Losartán potásico", "50 mg", "Tabletas", "MSD")))
            los = r.saveProduct(d("Losartán 50 mg", "LOS-50", 31000, 65000, DrugInfo("Losartán potásico", "50 mg", "Tabletas", "Lab. Rowe")))
            val lasar = r.saveProduct(d("Lasartan 50 mg", "LAS-50", 26000, 52000, DrugInfo("Losartán potásico", "50 mg", "Tabletas", "Magnachem")))
            val amx = r.saveProduct(d("Amoxicilina 500 mg", "AMX-500", 14500, 29000, DrugInfo("Amoxicilina", "500 mg", "Cápsulas", "Lab. Rowe")))
            val ibu = r.saveProduct(d("Ibuprofeno 400 mg", "IBU-400", 4500, 12000, DrugInfo("Ibuprofeno", "400 mg", "Tabletas", "Lab. Rowe")))
            val clo = r.saveProduct(d("Clonazepam 2 mg", "CLO-2", 24000, 48000, DrugInfo("Clonazepam", "2 mg", "Tabletas", "Roche", rx = true)))
            val dic = r.saveProduct(d("Diclofenaco gel", "DIC-G", 19500, 39000, DrugInfo("Diclofenaco", "1 %", "Gel", "Novartis")))
            fun t(days: Int) = Time.startOfDay(Time.now() + days * day)
            r.savePurchase(null, "Distribuidora Caribe", "", "", Time.now(), listOf(
                PurchaseLine(coz, 28.0, 70000, lots = listOf(LotIn("C7781", t(520), 28.0))),
                PurchaseLine(los, 40.0, 31000, lots = listOf(LotIn("L2311", t(25), 6.0), LotIn("L2405", t(480), 24.0), LotIn("L2410", t(690), 10.0))),
                PurchaseLine(dic, 5.0, 19500, lots = listOf(LotIn("D5521", t(-8), 5.0))),
            ), 0, "Contado", "")
            r.savePurchase(null, "Farmacéutica del Este", "", "", Time.now(), listOf(
                PurchaseLine(amx, 30.0, 14500, lots = listOf(LotIn("A9810", t(4), 8.0), LotIn("A9921", t(300), 22.0))),
                PurchaseLine(ibu, 20.0, 4500, lots = listOf(LotIn("I0071", t(28), 20.0))),
                PurchaseLine(clo, 12.0, 24000, lots = listOf(LotIn("K1102", t(55), 12.0))),
            ), 0, "Contado", "")
            cart = listOf(CartLine.of(r.productById(los)!!, 2.0), CartLine.of(r.productById(amx)!!), CartLine.of(r.productById(clo)!!))
        }
        fun app(act: (AppState) -> Unit): @Composable () -> Unit = {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first(); act(a) }
        }
        shot(dir, "vender-farmacia-cel", 412, 1100, app { it.selectTab(Screen.Pos) })
        val st = AppState(g, kotlinx.coroutines.MainScope())
        shot(dir, "equivalentes-cel", 412, 900) {
            androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) {
                            val products = g.repo.products.value
                            com.vitrinapos.ui.screens.EquivalentsSheet(products.first { it.id == coz }, products, {}, {})
                        }
                    }
                }
            }
        }
        shot(dir, "ficha-lotes-cel", 412, 2400, app { it.open(Screen.ProductForm(los)) })
        shot(dir, "vencimientos-cel", 412, 1100, app { it.open(Screen.Expiry) })
        shot(dir, "vencimientos-pc", 1440, 900, app { it.open(Screen.Expiry) })
        shot(dir, "inicio-farmacia-cel", 412, 900, app { it.selectTab(Screen.Home) })
        shot(dir, "carrito-farmacia-cel", 412, 1300, app { a -> a.cart.addAll(cart); a.open(Screen.Checkout) })
    }
}
