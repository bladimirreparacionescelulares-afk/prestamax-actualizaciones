package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.YearEnd
import com.vitrinapos.data.yearReport
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.AccountingPreview
import com.vitrinapos.ui.screens.CashOutPreview
import com.vitrinapos.ui.screens.YearClosePreview
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Cierre del año (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): la pestaña con los 7 pasos,
 * equipos con "Nuevo equipo", préstamos y retiros, "Sacar dinero de la caja" con "Es para mí", el balance, la ayuda para
 * la declaración y "¿Cerrar el año?".
 *   ./gradlew :composeApp:desktopTest --tests '*CierreDelAnoShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class CierreDelAnoShots {
    private val year = Time.local(Time.now()).date.year

    private fun ms(m: Int, d: Int, h: Int = 11) = Time.startOfDay(LocalDate(year, m, d)) + h * 3_600_000L

    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$", taxRate = 0.0, requireCash = false).copy(
                accountantEmail = "contador@correo.com"))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val bank = r.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 45_000_000, true, true)
            suspend fun p(n: String, cost: Long, price: Long) = r.productById(r.saveProduct(ProductDraft(null, n, "", null, null, cost, price, 600.0, 1.0, "und", true, true, null, "")))!!
            val pantalla = p("Pantalla iPhone 13", 450_000, 750_000)
            val cover = p("Cover iPhone 15 Pro Max", 20_000, 50_000)
            // Ventas de todos los meses del año (y algunos gastos del banco).
            val dev = r.deviceId
            for (m in 1..Time.local(Time.now()).date.monthNumber) {
                r.applyLocal(Op.RecordSale(listOf(CartLine.of(pantalla, 30.0 + m), CartLine.of(cover, 40.0)), null, "Consumidor final", 0, PaymentMethods.CASH, 0, null, dev, null, "Bladimir", ms(m, 10)))
                r.applyLocal(Op.BankEntry(bank, 1_800_000, "Alquiler del local", "Alquiler", at = ms(m, 1), user = "Bladimir"))
            }
            r.openCashSession(3_000_000)
            r.recordSale(listOf(CartLine.of(pantalla, 4.0)), null, 0, PaymentMethods.CASH, 3_000_000, null)
            // Los equipos de la maqueta.
            r.saveAsset(null, "Computadora de la caja", "computadoras", LocalDate(year - 1, 1, 15), 4_500_000)
            r.saveAsset(null, "Vitrina de cristal", "muebles", LocalDate(year - 2, 3, 3), 3_800_000)
            r.saveAsset(null, "Aire acondicionado", "maquinas", LocalDate(year, 6, 20), 3_200_000)
            r.saveAsset(null, "Estación de soldar", "computadoras", LocalDate(year, 8, 5), 1_250_000)
            // El préstamo del banco y los retiros del dueño.
            r.saveLoan(null, "Banco · capital de trabajo", 21_430_000, 0.0, 985_000, 5, LocalDate(year, 11, 5))
            listOf(Triple(800_000L, YearEnd.CASH, ms(12, 12)), Triple(1_500_000L, YearEnd.BANK, ms(11, 30)), Triple(650_000L, YearEnd.CASH, ms(11, 15)),
                Triple(1_000_000L, YearEnd.BANK, ms(10, 30)), Triple(500_000L, YearEnd.CASH, ms(9, 14))).forEach { (a, src, at) ->
                val id = r.addOwnerDraw(a, src, if (src == YearEnd.BANK) PayFrom(bank) else null)
                r.driver.execute(null, "UPDATE ownerDraw SET drawnAt = $at WHERE id = $id", 0)
            }
        }
        return g
    }

    private fun reset() {
        AccountingPreview.tab = 0; YearClosePreview.year = null; YearClosePreview.sheet = null; YearClosePreview.assetDraft = null
        CashOutPreview.open = false; CashOutPreview.amount = null; CashOutPreview.choice = -1
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, name: String, w: Int, h: Int, density: Float, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.open(screen) }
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
        val g = setup("cierre-shots")
        // Lo que se ve en la maqueta: 4 equipos (RD$21,706 de desgaste), 1 préstamo, 5 retiros; faltan el conteo, la declaración y cerrar.
        val rep = runBlocking { g.repo.yearReport(year) }
        assertEquals(4, rep.assets.size)
        assertEquals("RD$21,706", YearEnd.pesos(rep.numbers.wear, "RD$"))
        assertEquals(listOf(true, true, true, false, true, false, false), rep.steps)
        assertTrue(rep.balance.balances)
        val list = listOf<Triple<String, Screen, () -> Unit>>(
            Triple("1-cierre", Screen.Accounting) { AccountingPreview.tab = 4 },
            Triple("2-equipos", Screen.YearClose(year, 2)) { YearClosePreview.sheet = "asset"; YearClosePreview.assetDraft = Triple("Impresora de etiquetas", "10/12/$year", 890_000) },
            Triple("3-prestamos", Screen.YearClose(year, 3)) { },
            Triple("3b-sacar-dinero", Screen.Cash) { CashOutPreview.open = true; CashOutPreview.amount = 500_000; CashOutPreview.choice = 1 },
            Triple("4-balance", Screen.YearClose(year, 5)) { },
            Triple("5-declaracion", Screen.YearClose(year, 6)) { },
            Triple("6-cerrar", Screen.Accounting) { AccountingPreview.tab = 4; YearClosePreview.sheet = "close" },
        )
        for ((name, screen, pre) in list) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
            reset(); pre()
            if (dir != null) shot(g, "$name-$suffix", size.first, size.second, 2f, screen) { img ->
                File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            // La guía: la pestaña en la computadora y cerrar el año en el celular (a 1 punto por dp).
            val guideName = when ("$name-$suffix") { "1-cierre-pc" -> "cierre-ano-pc"; "6-cerrar-cel" -> "cierre-cerrar-celular"; else -> null }
            if (guia != null && guideName != null) shot(g, guideName, size.first, size.second, 1f, screen) { img ->
                img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$guideName.webp").writeBytes(it.bytes) }
            }
        }
        reset()
        g.repo.close()
    }
}
