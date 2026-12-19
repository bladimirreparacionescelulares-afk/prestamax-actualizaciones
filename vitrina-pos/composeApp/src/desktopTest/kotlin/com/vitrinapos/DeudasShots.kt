package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Banks
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Debts
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDeposits
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.DebtPreview
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Deudas sin venta (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): Por cobrar con las personales,
 * ¿de dónde viene esta deuda?, la deuda personal con interés y cuotas a gusto, su ficha, el abono cobrado en la caja, el
 * cierre de la caja con el dinero del dueño, la ficha del cliente y el préstamo del negocio. Una en modo oscuro.
 *   ./gradlew :composeApp:desktopTest --tests '*DeudasShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class DeudasShots {
    private val today = Time.local(Time.now()).date

    private class Data(val g: AppGraph, val juan: Long, val pedro: Long, val juanDebt: Long)

    private fun setup(): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("deudas-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.openCashSession(300_000)
            val bank = r.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 15_000_000, true, true)
            val juan = r.saveClient(null, "Juan Pérez", "8095550101", "juanperez@correo.com", "", "", "")
            val ramon = r.saveClient(null, "Ramón (mi primo)", "8095550102", "", "", "", "")
            val carlos = r.saveClient(null, "Carlos Díaz", "8095550103", "", "", "", "")
            val pedro = r.saveClient(null, "Pedro Ruiz", "8095550104", "", "", "", "")
            val p = r.productById(r.saveProduct(ProductDraft(null, "Cover iPhone 15", "", null, null, 40_000, 115_000, 50.0, 1.0, "und", true, true, null, "")))!!
            // Ventas de hoy y dos ventas a crédito de Juan.
            r.recordSale(listOf(CartLine.of(p, 8.0)), null, 0, PaymentMethods.CASH, 920_000, null)
            val jc = r.clientById(juan)!!
            r.setCreditLimit(jc, 2_000_000)
            r.recordSale(listOf(CartLine.of(p, 1.0)), jc, 0, PaymentMethods.CREDIT, 0, null)
            r.recordSale(listOf(CartLine.of(p, 2.0)), jc, 0, PaymentMethods.CREDIT, 0, null)
            // Las personales: el préstamo a Juan (10 % al mes, 13 semanales), lo de Ramón y la moto de Carlos (vencida).
            val since = today.minus(DatePeriod(days = 21))
            val juanDebt = r.saveDebt(Debts.PERSONAL, juan, "Juan Pérez", 1_500_000, since, "8095550101", "Le presté", 10.0, Debts.MONTH, Debts.CUOTAS, 13,
                Debts.WEEKLY, since.plus(DatePeriod(days = 7)), guarantee = "Samsung A54 · IMEI 35…9876", note = "Para la inscripción del colegio de la niña.")
            r.signDebt(juanDebt, true, "M0,0L1,1")
            r.payDebt(juanDebt, true, 300_000, Debts.HAND)
            r.payDebt(juanDebt, true, 150_000, Debts.DRAWER)
            r.saveDebt(Debts.PERSONAL, ramon, "Ramón (mi primo)", 650_000, kotlinx.datetime.LocalDate(2025, 3, 10), reason = "Me debía de antes")
            r.saveDebt(Debts.PERSONAL, carlos, "Carlos Díaz", 1_800_000, today.minus(DatePeriod(days = 60)), reason = "Le vendí algo mío", plan = Debts.ON_DATE,
                first = today.minus(DatePeriod(days = 4)))
            // Del negocio: un préstamo a Pedro desde el banco y un fiado de antes.
            r.saveDebt(Debts.LOAN, pedro, "Pedro Ruiz", 2_000_000, today, rate = 3.0, rateMode = Debts.MONTH, plan = Debts.CUOTAS, count = 4, freq = Debts.MONTHLY,
                first = today.plus(DatePeriod(months = 1)), source = Debts.FROM_BANK, bank = PayFrom(bank))
            r.saveDebt(Debts.OLD, carlos, "Carlos Díaz", 345_000, kotlinx.datetime.LocalDate(2026, 6, 1))
            Data(g, juan, pedro, juanDebt)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, tab: Screen, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(tab)
                if (screen != tab) app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = setup()
        val g = d.g
        val first = RepairDeposits.dmy(today.plus(DatePeriod(days = 7)))
        val list = listOf<Triple<String, Pair<Screen, Screen>, () -> Unit>>(
            Triple("1-por-cobrar", Screen.More to Screen.Receivables) { DebtPreview.tab = 1 },
            Triple("2-de-donde-viene", Screen.More to Screen.Receivables) { DebtPreview.tab = 1; DebtPreview.addOpen = true; DebtPreview.addChoice = Debts.PERSONAL },
            Triple("3-deuda-personal", Screen.More to Screen.DebtForm(Debts.PERSONAL, d.juan)) {
                DebtPreview.form = DebtPreview.Form(1_500_000, RepairDeposits.dmy(today), "Le presté", 10.0, Debts.MONTH, Debts.CUOTAS, 13, Debts.WEEKLY, first,
                    "Dejó un Samsung A54 · IMEI 35…9876", "Para la inscripción del colegio de la niña.")
            },
            Triple("4-ficha-deuda", Screen.More to Screen.DebtDetail(d.juanDebt)) { },
            Triple("5-abono-personal", Screen.More to Screen.DebtDetail(d.juanDebt)) { DebtPreview.payOpen = true; DebtPreview.payMethod = Debts.DRAWER },
            Triple("6-cierre-caja", Screen.More to Screen.Cash) { },
            Triple("7-ficha-cliente", Screen.More to Screen.ClientDetail(d.juan)) { },
            Triple("8-prestamo-negocio", Screen.More to Screen.DebtForm(Debts.LOAN, d.pedro)) {
                DebtPreview.form = DebtPreview.Form(2_000_000, RepairDeposits.dmy(today), rate = 3.0, mode = Debts.MONTH, plan = Debts.CUOTAS, count = 4, freq = Debts.MONTHLY,
                    first = RepairDeposits.dmy(today.plus(DatePeriod(months = 1))), source = Debts.FROM_BANK, bankId = runBlocking { g.repo.bankAccounts.value.first { it.kind == Banks.BANK }.id })
            },
        )
        val guideNames = mapOf(
            "1-por-cobrar-pc" to "deudas-por-cobrar-pc", "2-de-donde-viene-cel" to "deudas-de-donde-celular", "3-deuda-personal-pc" to "deudas-nueva-personal-pc",
            "4-ficha-deuda-pc" to "deudas-ficha-pc", "5-abono-personal-cel" to "deudas-abono-celular", "6-cierre-caja-cel" to "deudas-caja-celular",
            "7-ficha-cliente-cel" to "deudas-cliente-celular", "8-prestamo-negocio-pc" to "deudas-prestamo-pc",
        )
        val only = System.getProperty("solo")
        try {
            for ((name, screens, pre) in list.filter { only == null || it.first.startsWith(only) }) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                DebtPreview.reset(); pre()
                if (dir != null) shot(g, size.first, size.second, if (suffix == "pc") 1.4f else 2f, screens.first, screens.second) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["$name-$suffix"]
                if (guia != null && gn != null) { DebtPreview.reset(); pre(); shot(g, size.first, size.second, 1f, screens.first, screens.second) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            if (dir != null) {
                DebtPreview.reset(); DebtPreview.tab = 1
                runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                shot(g, 412, 892, 2f, Screen.More, Screen.Receivables) { img -> File(dir, "1-por-cobrar-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                DebtPreview.reset()
                shot(g, 1440, 900, 1.4f, Screen.More, Screen.DebtDetail(d.juanDebt)) { img -> File(dir, "4-ficha-deuda-pc-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            DebtPreview.reset()
            g.repo.close()
        }
    }
}
