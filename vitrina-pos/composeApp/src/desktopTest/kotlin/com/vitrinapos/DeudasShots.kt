package com.vitrinapos

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import com.vitrinapos.ui.components.DatePickerPreview
import com.vitrinapos.ui.components.LocalSheetInsets
import com.vitrinapos.ui.components.SheetInsets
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
 * Deudas (el rediseño aprobado), en la computadora (1440×900) y el celular (412×892), claro y oscuro: Por cobrar con el total
 * arriba y cada deuda en su tarjeta, "Agregar deuda" (las opciones llevan directo al formulario), el formulario en dos pasos
 * (con "Otro" y el porqué escrito; las cuotas con sus fechas), el calendario, la ficha, el abono, la caja, la ficha del cliente
 * y el préstamo del negocio. En el celular las hojas de abajo dejan el espacio de la barra de gestos (simulada: 20 dp).
 *   ./gradlew :composeApp:desktopTest --tests '*DeudasShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas] [-Dsolo=1-]
 */
class DeudasShots {
    private val today = Time.local(Time.now()).date

    private class Data(val g: AppGraph, val juan: Long, val pedro: Long, val maria: Long, val juanDebt: Long, val luisDebt: Long)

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
            val maria = r.saveClient(null, "María Rodríguez", "8095550182", "", "", "", "")
            val jose = r.saveClient(null, "José Pérez", "8095550133", "", "", "", "")
            val ana = r.saveClient(null, "Ana López", "8095550144", "", "", "", "")
            val luis = r.saveClient(null, "Luis Gómez", "8095550155", "", "", "", "")
            val pedro = r.saveClient(null, "Pedro Ruiz", "8095550104", "", "", "", "")
            val p = r.productById(r.saveProduct(ProductDraft(null, "Cover iPhone 15", "", null, null, 40_000, 115_000, 50.0, 1.0, "und", true, true, null, "")))!!
            r.recordSale(listOf(CartLine.of(p, 8.0)), null, 0, PaymentMethods.CASH, 920_000, null)
            val jc = r.clientById(juan)!!
            r.setCreditLimit(jc, 2_000_000)
            r.recordSale(listOf(CartLine.of(p, 2.0)), jc, 0, PaymentMethods.CREDIT, 0, null)
            // Del negocio: el fiado de María (vencido hace 5 días), el préstamo a José, lo de Ana cuando pueda y lo de Luis (escrito en "Otro").
            r.saveDebt(Debts.OLD, maria, "María Rodríguez", 300_000, today.minus(DatePeriod(days = 40)), "8095550182", "Fiado de antes", plan = Debts.ON_DATE,
                first = today.minus(DatePeriod(days = 5)))
            val joseDebt = r.saveDebt(Debts.LOAN, jose, "José Pérez", 1_000_000, today, "8095550133", rate = 5.0, rateMode = Debts.ONCE, plan = Debts.CUOTAS, count = 4,
                freq = Debts.BIWEEKLY, first = today.plus(DatePeriod(days = 5)), source = Debts.FROM_CASH)
            r.payDebt(joseDebt, false, 250_000, PaymentMethods.CASH)
            val anaDebt = r.saveDebt(Debts.OLD, ana, "Ana López", 1_500_000, today.minus(DatePeriod(days = 90)), "8095550144", "Le vendí algo")
            r.payDebt(anaDebt, false, 150_000, PaymentMethods.CASH)
            val luisDebt = r.saveDebt(Debts.OLD, luis, "Luis Gómez", 250_000, today.minus(DatePeriod(days = 10)), "8095550155", "Le arreglé la pantalla y quedó en pagar",
                plan = Debts.CUOTAS, count = 2, freq = Debts.BIWEEKLY, first = today.plus(DatePeriod(days = 6)))
            // Las personales: el préstamo a Juan (10 % al mes, 13 semanales) y lo de Ramón.
            val since = today.minus(DatePeriod(days = 21))
            val juanDebt = r.saveDebt(Debts.PERSONAL, juan, "Juan Pérez", 1_500_000, since, "8095550101", "Le presté", 10.0, Debts.MONTH, Debts.CUOTAS, 13,
                Debts.WEEKLY, since.plus(DatePeriod(days = 7)), guarantee = "Samsung A54 · IMEI 35…9876", note = "Para la inscripción del colegio de la niña.")
            r.signDebt(juanDebt, true, "M0,0L1,1")
            r.payDebt(juanDebt, true, 300_000, Debts.HAND)
            r.payDebt(juanDebt, true, 150_000, Debts.DRAWER)
            r.saveDebt(Debts.PERSONAL, ramon, "Ramón (mi primo)", 650_000, kotlinx.datetime.LocalDate(2025, 3, 10), reason = "Me debía de antes")
            Data(g, juan, pedro, maria, juanDebt, luisDebt)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, tab: Screen, screen: Screen, out: (Image) -> Unit) {
        val phone = w < 600
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            val insets = if (phone) SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 20.dp), WindowInsets(0, 0, 0, 0)) else null
            CompositionLocalProvider(LocalSheetInsets provides insets) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    app.selectTab(tab)
                    if (screen != tab) app.open(screen)
                }
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    private fun theme(g: AppGraph, mode: String) = runBlocking { g.repo.updateSettings { it.copy(themeMode = mode) } }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = setup()
        val g = d.g
        val first = RepairDeposits.dmy(today.plus(DatePeriod(days = 15)))
        val otro = DebtPreview.Form(300_000, RepairDeposits.dmy(today), Debts.OTHER, other = "Le arreglé la pantalla y quedó en pagar")
        val cuotas = DebtPreview.Form(300_000, RepairDeposits.dmy(today), "Fiado de antes", 5.0, Debts.ONCE, Debts.CUOTAS, 4, Debts.BIWEEKLY, first, step = 2)
        // nombre, (pestaña, pantalla), preparar, tamaños ("pc", "cel"), tema
        data class S(val name: String, val screens: Pair<Screen, Screen>, val sizes: List<String>, val dark: Boolean = false, val pre: () -> Unit)
        val list = listOf(
            S("1-por-cobrar", Screen.More to Screen.Receivables, listOf("pc", "cel")) { },
            S("1-por-cobrar", Screen.More to Screen.Receivables, listOf("cel"), dark = true) { },
            S("1b-personales", Screen.More to Screen.Receivables, listOf("pc", "cel")) { DebtPreview.tab = 1 },
            S("2-agregar-deuda", Screen.More to Screen.Receivables, listOf("pc", "cel")) { DebtPreview.addOpen = true },
            S("2-agregar-deuda", Screen.More to Screen.Receivables, listOf("cel"), dark = true) { DebtPreview.addOpen = true },
            S("3-formulario-otro", Screen.More to Screen.DebtForm(Debts.OLD, d.maria), listOf("pc", "cel")) { DebtPreview.form = otro },
            S("3-formulario-otro", Screen.More to Screen.DebtForm(Debts.OLD, d.maria), listOf("cel"), dark = true) { DebtPreview.form = otro },
            S("4-formulario-cuotas", Screen.More to Screen.DebtForm(Debts.OLD, d.maria), listOf("pc", "cel")) { DebtPreview.form = cuotas },
            S("4-formulario-cuotas", Screen.More to Screen.DebtForm(Debts.OLD, d.maria), listOf("cel"), dark = true) { DebtPreview.form = cuotas },
            S("5-calendario", Screen.More to Screen.DebtForm(Debts.OLD, d.maria), listOf("pc", "cel")) { DebtPreview.form = otro; DatePickerPreview.open = "desde-cuando" },
            S("5-calendario", Screen.More to Screen.DebtForm(Debts.OLD, d.maria), listOf("cel"), dark = true) { DebtPreview.form = otro; DatePickerPreview.open = "desde-cuando" },
            S("6-ficha-otro", Screen.More to Screen.DebtDetail(d.luisDebt), listOf("pc", "cel")) { },
            S("6-ficha-personal", Screen.More to Screen.DebtDetail(d.juanDebt), listOf("pc")) { },
            S("7-abono-personal", Screen.More to Screen.DebtDetail(d.juanDebt), listOf("cel", "pc")) { DebtPreview.payOpen = true; DebtPreview.payMethod = Debts.DRAWER },
            S("7-abono-personal", Screen.More to Screen.DebtDetail(d.juanDebt), listOf("cel"), dark = true) { DebtPreview.payOpen = true; DebtPreview.payMethod = Debts.DRAWER },
            S("8-cierre-caja", Screen.More to Screen.Cash, listOf("cel")) { },
            S("9-ficha-cliente", Screen.More to Screen.ClientDetail(d.juan), listOf("cel")) { },
            S("10-prestamo-negocio", Screen.More to Screen.DebtForm(Debts.LOAN, d.pedro), listOf("pc", "cel")) {
                DebtPreview.form = DebtPreview.Form(2_000_000, RepairDeposits.dmy(today), rate = 3.0, mode = Debts.MONTH, plan = Debts.CUOTAS, count = 4, freq = Debts.MONTHLY,
                    first = RepairDeposits.dmy(today.plus(DatePeriod(months = 1))), source = Debts.FROM_BANK, bankId = runBlocking { g.repo.bankAccounts.value.first { it.kind == Banks.BANK }.id })
            },
            S("11-personal-paso1", Screen.More to Screen.DebtForm(Debts.PERSONAL, d.juan), listOf("cel")) {
                DebtPreview.form = DebtPreview.Form(1_500_000, RepairDeposits.dmy(today), "Le presté")
            },
        )
        // Las de la guía (en 1×, webp).
        val guideNames = mapOf(
            "1-por-cobrar-pc" to "deudas-por-cobrar-pc", "1-por-cobrar-cel" to "deudas-por-cobrar-celular", "2-agregar-deuda-cel" to "deudas-de-donde-celular",
            "3-formulario-otro-cel" to "deudas-formulario-1-celular", "4-formulario-cuotas-cel" to "deudas-formulario-2-celular",
            "4-formulario-cuotas-pc" to "deudas-nueva-personal-pc", "5-calendario-cel" to "calendario-celular",
            "6-ficha-personal-pc" to "deudas-ficha-pc", "7-abono-personal-cel" to "deudas-abono-celular", "8-cierre-caja-cel" to "deudas-caja-celular",
            "9-ficha-cliente-cel" to "deudas-cliente-celular", "10-prestamo-negocio-pc" to "deudas-prestamo-pc",
        )
        val only = System.getProperty("solo")
        try {
            for (s in list.filter { only == null || it.name.startsWith(only) }) {
                theme(g, if (s.dark) "DARK" else "LIGHT")
                for (suffix in s.sizes) {
                    val (w, h) = if (suffix == "pc") 1440 to 900 else 412 to 892
                    val file = "${s.name}-$suffix" + if (s.dark) "-oscuro" else ""
                    DebtPreview.reset(); DatePickerPreview.open = null; s.pre()
                    if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.screens.first, s.screens.second) { img ->
                        File(dir, "$file.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    }
                    val gn = guideNames[file]
                    if (guia != null && gn != null) {
                        DebtPreview.reset(); DatePickerPreview.open = null; s.pre()
                        shot(g, w, h, 1f, s.screens.first, s.screens.second) { img -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) } }
                    }
                }
            }
        } finally {
            DebtPreview.reset(); DatePickerPreview.open = null
            g.repo.close()
        }
    }
}
