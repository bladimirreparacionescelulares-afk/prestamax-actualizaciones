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
import com.vitrinapos.data.InsuranceGloss
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SaleInsurance
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** 1.72: capturas de las ventas con seguro (ARS) con datos de ejemplo. */
class InsuranceShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("farmacia-shots").toString())
        val g = AppGraph(DesktopPlatform())
        lateinit var cart: List<CartLine>
        var humano = 0L
        var saleId = 0L
        var claimId = 0L
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHARMACY.apply(r.settings.value).copy(businessName = "Farmacia Los Ángeles", onboarded = true, currencySymbol = "RD$", taxId = "131-00000-1",
                printerName = "XP-80C", printerId = "XP-80C", paperWidthMm = 80))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            humano = r.saveInsurer(null, "ARS Humano", "101-00000-0", 70, 45, "FAR-20931", "https://portal.ejemplo.com", false, true)
            val universal = r.saveInsurer(null, "ARS Universal", "", 70, 30, "", "", true, true)
            r.saveInsurer(null, "SENASA", "", 80, 60, "", "", true, true)
            r.saveInsurer(null, "ARS Palic", "", 70, 45, "", "", false, true)
            fun d(n: String, c: String, p: Long, t: Boolean) = ProductDraft(null, n, c, null, null, p / 2, p, 80.0, 1.0, "und", t, true, null, "")
            val los = r.productById(r.saveProduct(d("Losartán 50 mg · caja 30", "LOS-50", 65000, false)))!!
            val met = r.productById(r.saveProduct(d("Metformina 850 mg · caja 30", "MET-85", 42000, false)))!!
            val crema = r.productById(r.saveProduct(d("Crema hidratante 200 ml", "CRE-1", 38000, true)))!!
            cart = listOf(CartLine.of(los), CartLine.of(met), CartLine.of(crema))
            r.openCashSession(200000)
            val names = listOf("Juan Martínez", "Rosa Santos", "Miguel Peña", "Luis Díaz", "Ana Rosario", "Carmen Gil")
            names.forEachIndexed { i, n ->
                val c = r.db.clientQueries.let { r.saveClient(null, n, "809555000$i", "", "", "", "") }
                val client = r.db.clientQueries.selectById(c).executeAsOne()
                val lines = listOf(CartLine.of(los, (1 + i % 2).toDouble()), CartLine.of(met))
                val total = lines.sumOf { it.amount }
                r.recordSale(lines, client, 0, PaymentMethods.CASH, total - total * 70 / 100 + 50000, null,
                    insurance = SaleInsurance(if (i % 3 == 2) universal else humano, if (i % 3 == 2) "ARS Universal" else "ARS Humano", "00${130 + i}-55120-01", "A-78015${50 + i}",
                        total * 70 / 100, rx = i != 3, doctor = listOf("Dr. Gómez", "Dra. Luna", "Dr. Pérez").getOrElse(i % 3) { "" }, patient = n))
            }
            saleId = r.db.saleQueries.selectRecent(1).executeAsOne().id
            val now = System.currentTimeMillis()
            claimId = r.createInsuranceClaim(universal, now - 86_400_000, now + 1)
            val a = r.authsOfClaim(claimId).first()
            r.payInsuranceClaim(claimId, 30000, "Transferencia", listOf(InsuranceGloss(a.id, 8200, "Receta vencida")))
        }
        fun app(act: (AppState) -> Unit): @Composable () -> Unit = {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first(); act(a) }
        }
        val ins = SaleInsurance(humano, "ARS Humano", "00145-88213-01", "A-7845123", 74900, rx = true, doctor = "Dr. Pérez")
        shot(dir, "cobro-seguro-cel", 412, 1300, app { a -> a.cart.addAll(cart); a.cartInsurance = ins; a.open(Screen.Checkout) })
        val st = AppState(g, kotlinx.coroutines.MainScope()).also { it.cart.addAll(cart) }
        shot(dir, "hoja-seguro-cel", 412, 1150) {
            androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) { com.vitrinapos.ui.screens.InsuranceSheet(cart.sumOf { it.amount }) {} }
                    }
                }
            }
        }
        shot(dir, "seguros-cel", 412, 1300, app { it.open(Screen.Insurance) })
        shot(dir, "ars-cel", 412, 1300, app { it.open(Screen.InsurerClaims(humano)) })
        shot(dir, "reclamacion-cel", 412, 1400, app { it.open(Screen.InsuranceClaimDetail(claimId)) })
        shot(dir, "config-ars-cel", 412, 1100, app { it.open(Screen.SettingsSection("seguros")) })
        shot(dir, "venta-seguro-cel", 412, 1500, app { it.open(Screen.SaleDetail(saleId)) })
        shot(dir, "seguros-pc", 1440, 900, app { it.open(Screen.Insurance) })
        shot(dir, "cobro-seguro-pc", 1440, 900, app { a -> a.cart.addAll(cart); a.cartInsurance = ins; a.open(Screen.Checkout) })
    }
}
