package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BankReconcile
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.BankReconScreen
import com.vitrinapos.ui.screens.BanksScreen
import com.vitrinapos.ui.screens.CashFromBankDialog
import com.vitrinapos.ui.screens.LoadedStatement
import com.vitrinapos.ui.screens.MoveMoneyDialog
import com.vitrinapos.ui.screens.PayPayableDialog
import com.vitrinapos.ui.screens.PayablesScreen
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Caja y bancos (Fase 2): pagar desde un banco, el depósito de las tarjetas, sacar efectivo para la caja, cuadrar con el
 * estado de cuenta y el flujo de dinero, en celular y computadora. Con -Dscreenshots=DIR.
 */
class Bancos2Shots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) = scene(dir, name, w, h) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
    }

    private fun bare(dir: File, g: AppGraph, name: String, w: Int, h: Int, content: @Composable () -> Unit) = scene(dir, name, w, h) {
        val scope = rememberCoroutineScope()
        val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
        VitrinaTheme(dark = false) {
            CompositionLocalProvider(LocalAppState provides app) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("bancos2").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var popular = 0L
        var cards = 0L
        var payable = 0L
        var statement: LoadedStatement? = null
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, currencySymbol = "RD$", taxRate = 0.0, pricesIncludeTax = true, requireCash = false))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            popular = repo.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 24_284_500, true, true)
            repo.saveBankAccount(null, Banks.BANK, "Banreservas", Banks.SAVINGS, "0012", 4_120_000, true, false)
            suspend fun p(name: String, code: String, price: Long) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price / 2, price, 100_000.0, 2.0, "und", true, true, null, "")))!!
            val bujia = p("Bujía NGK", "BUJ-03", 77_500)
            val filtro = p("Filtro de aceite", "FIL-02", 195_000)
            val bomba = p("Bomba de gasolina Toyota", "BOM-01", 1_000_000)
            val dev = repo.deviceId

            // Meses anteriores (para el flujo de dinero): ventas, compras pagadas, gastos, nómina y comisiones de tarjetas.
            val today = Time.local(Time.now()).date
            val inMonth = listOf(30_100_000L, 33_500_000L, 29_800_000L, 35_200_000L, 38_900_000L)
            val outMonth = listOf(24_000_000L, 26_200_000L, 28_400_000L, 25_100_000L, 27_600_000L)
            for (back in 5 downTo 1) {
                val first = LocalDate(today.year, today.monthNumber, 1).minus(DatePeriod(months = back))
                val at = Time.startOfDay(first) + 10L * 86_400_000L + 11 * 3_600_000L
                val sold = inMonth[5 - back]
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(bomba, (sold / 1_000_000).toDouble())), null, "Consumidor final", 0, PaymentMethods.CASH, sold, null, dev, null, "Ana", at))
                val out = outMonth[5 - back]
                repo.db.payableQueries.insert(Payables.PURCHASE, null, "Distribuidora Caribe", "Compra", "", null, null, out * 6 / 10, 0, at, "", "", "Ana", at, at)
                val pid = repo.db.payableQueries.lastId().executeAsOne()
                repo.db.payableQueries.insertPayment(pid, out * 6 / 10, PaymentMethods.TRANSFER, "", "Ana", dev, at)
                repo.db.payableQueries.setBalance(0, Payables.PAID, at, pid)
                repo.bankEntry(popular, out * 2 / 10, "Alquiler del local", "Alquiler", at = at)
                repo.db.payrollQueries.payrollInsert(at - 86_400_000L, at, out * 2 / 10, out * 2 / 10 - 2_000, 0, "[]", 0, "Ana", at)
            }

            // Este mes: lo de todos los días.
            repo.openCashSession(1_000_000)
            repo.recordSale(listOf(CartLine.of(bomba, 30.0)), null, 0, PaymentMethods.CASH, 30_000_000, null)
            repo.recordSale(listOf(CartLine.of(filtro, 1.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 195_000, accountId = popular, ref = "778812")))
            repo.recordSale(listOf(CartLine.of(filtro, 4.0), CartLine.of(bujia, 2.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 935_000, accountId = popular, ref = "556120")))
            repo.recordSale(listOf(CartLine.of(bujia, 1.0), CartLine.of(filtro, 1.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 100_000 + 172_500, accountId = popular)))
            // Un depósito de las tarjetas ya registrado (su comisión sale en el flujo de dinero).
            repeat(3) { repo.recordSale(listOf(CartLine.of(bomba, 4.0)), null, 0, PaymentMethods.CARD, 0, null) }
            cards = repo.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }.id
            repo.settleCards(cards, popular, repo.unsettledCards(cards), 3.5, Banks.settle(12_000_000, 3.5, 0, arrived = 11_588_000), "Azul", "LQ-1207")
            repeat(8) { repo.recordSale(listOf(CartLine.of(bujia, 1.0)), null, 0, PaymentMethods.CARD, 0, null) }
            // Lo de 3 cobros pasado al banco con "Mover entre cuentas": esos cobros ya no salen por depositar.
            repo.moveMoney(cards, popular, 232_500, "Azul del lunes")
            repo.depositCash(popular, 2_500_000, "00451")
            val taller = repo.saveClient(null, "Taller Méndez", "809-555-0199", "", "", "", "")
            repo.applyLocal(Op.SaveClient(taller, "Taller Méndez", "809-555-0199", "", "", "", "", creditLimit = 10_000_000))
            val fiado = repo.recordSale(listOf(CartLine.of(bomba, 5.0)), repo.clientById(taller), 0, PaymentMethods.CREDIT, 0, null)
            repo.receiveCreditPayment(taller, fiado, 3_890_000, PaymentMethods.CASH)
            val luz = repo.savePayable(null, Payables.EXPENSE, null, "Edenorte", "Luz de noviembre", "", 680_000, null, "", "")
            repo.payPayable(luz, 680_000, PaymentMethods.TRANSFER, bank = PayFrom(popular, Banks.FORM_TRANSFER, "TRF-77120"))
            repo.bankEntry(popular, 4_000_000, "Alquiler del local", "Alquiler")
            val maria = repo.saveUser(null, "María Pérez", "1357", Roles.SELLER, true)
            repo.giveAdvance(maria, 500_000, 2, "", false, PayFrom(popular))
            repo.db.payrollQueries.payrollInsert(Time.startOfMonth(), Time.startOfMonth() + 14L * 86_400_000L, 5_800_000, 5_300_000, 0, "[]", 0, "Ana", Time.now() - 3_600_000L)
            val compra = repo.savePayable(null, Payables.OTHER, null, "Distribuidora Caribe", "Factura B0100004511", "B0100004511", 21_045_000, null, "", "")
            repo.db.payableQueries.insertPayment(compra, 21_045_000, PaymentMethods.TRANSFER, "", "Ana", dev, Time.now() - 7_200_000L)
            repo.db.payableQueries.setBalance(0, Payables.PAID, Time.now(), compra)
            repo.driver.execute(null, "UPDATE payable SET kind = ? WHERE id = ?", 2) { bindString(0, Payables.PURCHASE); bindLong(1, compra) }
            // Lo que hay que pagar (la factura de la maqueta) y una transferencia que no aparece en el banco.
            payable = repo.savePayable(null, Payables.OTHER, null, "Distribuidora Caribe", "Factura B0100004512", "B0100004512", 1_850_000,
                Time.startOfDay(LocalDate(today.year, today.monthNumber, 15)), "", "")
            repo.recordSale(listOf(CartLine.of(filtro, 1.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 100_000, accountId = popular)))

            // El estado de cuenta del banco (Popular, CSV), con un cargo que Vitrina no tiene.
            fun dmy(d: LocalDate) = "%02d/%02d/%d".format(d.dayOfMonth, d.monthNumber, d.year)
            val y = today.minus(DatePeriod(days = 1))
            val until = Time.addDays(Time.startOfDay(), 1)
            val closing = repo.balanceAt(popular, until) - 100_000 - 15_000
            val csv = "Fecha,Descripción,Referencia,Débito,Crédito,Balance\n" +
                "${dmy(y)},DEP EFECTIVO 00451,00451,,\"25,000.00\",\n" +
                "${dmy(today)},TRF 778812 ANA RODRIGUEZ,,,\"1,950.00\",\n" +
                "${dmy(today)},TRF 556120 TALLER MENDEZ,556120,,\"9,350.00\",\n" +
                "${dmy(today)},TRANSFERENCIA RECIBIDA,,,\"2,725.00\",\n" +
                "${dmy(today)},PAGO EDENORTE TRF-77120,TRF-77120,\"6,800.00\",,\n" +
                "${dmy(today)},PAGO ALQUILER LOCAL,,\"40,000.00\",,\n" +
                "${dmy(today)},TRF AVANCE MARIA PEREZ,,\"5,000.00\",,\n" +
                "${dmy(today)},DEPOSITO AZUL LQ-1207,LQ-1207,,\"115,880.00\",\n" +
                "${dmy(today)},CARGO MANEJO CUENTA,,150.00,,\"${"%,.2f".format(java.util.Locale.US, closing / 100.0)}\"\n"
            val rows = Sheets.read("estado-popular.csv", csv.toByteArray())
            statement = LoadedStatement("estado-popular-diciembre.csv", rows, BankReconcile.read(rows))
        }
        val p = runBlocking { repo.payable(payable)!! }
        // 1 · Pagar desde (una factura de suplidor).
        bare(dir, g, "01-pagar-desde-celular", 412, 1000) { Box(Modifier.fillMaxSize()) { PayablesScreen(); PayPayableDialog(p) {} } }
        bare(dir, g, "01-pagar-desde-pc", 1280, 900) { Box(Modifier.fillMaxSize()) { PayablesScreen(); PayPayableDialog(p) {} } }
        // 2 · Tarjetas por depositar: registrar el depósito de Azul.
        shoot(dir, g, "02-deposito-tarjetas-celular", 412, 1500) { it.selectTab(Screen.More); it.open(Screen.Banks); it.open(Screen.CardDeposit(cards)) }
        shoot(dir, g, "02-deposito-tarjetas-pc", 1280, 1000) { it.selectTab(Screen.Banks); it.open(Screen.CardDeposit(cards)) }
        // 3 · Sacar efectivo del banco para la caja.
        bare(dir, g, "03-sacar-efectivo-celular", 412, 900) { Box(Modifier.fillMaxSize()) { BanksScreen(false); CashFromBankDialog(popular, {}, initial = 500_000) {} } }
        bare(dir, g, "03-sacar-efectivo-pc", 1280, 860) { Box(Modifier.fillMaxSize()) { BanksScreen(true); CashFromBankDialog(popular, {}, initial = 500_000) {} } }
        // 4 · Cuadrar con el estado de cuenta.
        bare(dir, g, "04-cuadre-celular", 412, 1500) { BankReconScreen(popular, false, statement) }
        bare(dir, g, "04-cuadre-pc", 1360, 900) { BankReconScreen(popular, true, statement) }
        // 5 · Flujo de dinero.
        shoot(dir, g, "05-flujo-de-dinero-celular", 412, 1300) { it.selectTab(Screen.More); it.open(Screen.Reports); it.open(Screen.MoneyFlow) }
        shoot(dir, g, "05-flujo-de-dinero-pc", 1360, 900) { it.selectTab(Screen.Reports); it.open(Screen.MoneyFlow) }
        // Caja y bancos con los botones nuevos, y Reportes con el botón del flujo.
        shoot(dir, g, "06-caja-y-bancos-celular", 412, 1500) { it.selectTab(Screen.More); it.open(Screen.Banks) }
        shoot(dir, g, "06-caja-y-bancos-pc", 1280, 1000) { it.selectTab(Screen.Banks) }
        shoot(dir, g, "07-reportes-celular", 412, 700) { it.selectTab(Screen.More); it.open(Screen.Reports) }
        shoot(dir, g, "08-cuenta-popular-pc", 1280, 900) { it.selectTab(Screen.Banks); it.open(Screen.BankAccount(popular)) }
        // Mover desde "Tarjetas por depositar": explica que los cobros más viejos quedan como depositados.
        bare(dir, g, "09-mover-desde-tarjetas-celular", 412, 900) { Box(Modifier.fillMaxSize()) { BanksScreen(false); MoveMoneyDialog(cards, {}) {} } }
        repo.close()
    }
}
