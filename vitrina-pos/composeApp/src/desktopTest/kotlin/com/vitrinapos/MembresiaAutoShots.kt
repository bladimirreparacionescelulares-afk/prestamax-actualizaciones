package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashPlan
import com.vitrinapos.data.WashPlanSale
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.AutoPayDialog
import com.vitrinapos.ui.screens.AutoPayPreview
import com.vitrinapos.ui.screens.MemberDialog
import com.vitrinapos.ui.screens.MembershipsScreen
import com.vitrinapos.ui.screens.PayPreview
import com.vitrinapos.ui.screens.WashMembersScreen
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Cobros 2 · Parte B: membresías que se cobran solas (lavadero y masajes), en celular y computadora.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.MembresiaAutoShots -Dscreenshots=/carpeta
 */
class MembresiaAutoShots {
    private val day = 86_400_000L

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

    /** Una pantalla con una ventana encima. */
    private fun withDialog(dir: File, g: AppGraph, name: String, h: Int, w: Int, back: @Composable () -> Unit, dialog: @Composable (AppState) -> Unit) = scene(dir, name, h, w) {
        val scope = rememberCoroutineScope()
        val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
        com.vitrinapos.ui.theme.VitrinaTheme(false) {
            CompositionLocalProvider(LocalAppState provides app) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { back(); dialog(app) }
            }
        }
    }

    /** Vendida hace un mes para que venza en [dueAt] (como si se hubiera cobrado en la caja ese día). */
    private fun createdFor(dueAt: Long): Long {
        val tz = TimeZone.currentSystemDefault()
        val d = Time.local(dueAt).date.minus(1, DateTimeUnit.MONTH)
        return d.atStartOfDayIn(tz).toEpochMilliseconds() + (dueAt - Time.startOfDay(dueAt))
    }

    private fun card(repo: Repository, kind: String, member: Long, code: String, last4: String = "1177", brand: String = "Visa"): Long {
        val id = repo.applyLocal(Op.AutoPayLink(kind, member, code, 7, "Bladimir")).toString().trim('"').toLong()
        repo.applyLocal(Op.AutoPayCard(id, Payments.AZUL, brand, last4, "202808", Time.now() - 20 * day))
        return id
    }

    private fun failed(repo: Repository, id: Long, dueAt: Long, amount: Long, why: String) {
        val c = repo.applyLocal(Op.AutoPayCharge(id, dueAt, 1, "V" + Time.now().toString(36).uppercase() + id, Payments.AZUL, "REAL", amount)).toString().toLong()
        repo.applyLocal(Op.AutoPayResult(c, Payments.DECLINED, message = why))
    }

    @Test
    fun lavadero() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("membresia-auto").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val now = Time.now()
        var maria = 0L; var juan = 0L
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero El Brillo", onboarded = true, requireCash = false,
                currencySymbol = "RD$").copy(payAutoMembers = true, payAccounts = "AZUL:REAL:0035:V")))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val completo = repo.washServices(repo.db.productQueries.selectActive().executeAsList()).first { it.name == "Lavado completo" }
            val ilimitado = repo.saveProduct(ProductDraft(null, "Lavado ilimitado", "", null, null, 0, 250_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true,
                washPlan = WashPlan(monthly = true, washes = 0, services = listOf(completo.id), plates = 1, perDay = 1)))
            val oro = repo.saveProduct(ProductDraft(null, "Club Oro", "", null, null, 0, 180_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true,
                washPlan = WashPlan(monthly = true, washes = 4, services = listOf(completo.id), plates = 1, perDay = 1)))
            val user = repo.currentUser.value!!
            fun sell(name: String, phone: String, plate: String, plan: Long, dueAt: Long): Long {
                val c = runBlocking { repo.saveClient(null, name, phone, "", "", "", "") }
                val p = repo.db.productQueries.selectById(plan).executeAsOne()
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(p).copy(trackStock = false, service = true)), c, name, 0, PaymentMethods.CASH, 1_000_000, null,
                    repo.deviceId, user.id, user.name, createdFor(dueAt), washPlan = WashPlanSale(plan, listOf(plate))))
                return repo.db.washMemberQueries.all().executeAsList().first { it.clientId == c }.id
            }
            val in3 = Time.startOfDay(now) + 2 * day + 10 * 3_600_000L
            maria = sell("María Peña", "8095550133", "A123456", ilimitado, in3)
            juan = sell("Juan Rosario", "8295550144", "G456789", oro, Time.startOfDay(now) + day + 9 * 3_600_000L)
            val ana = sell("Ana Díaz", "8095550155", "L789012", ilimitado, Time.startOfDay(now) - day + 11 * 3_600_000L)
            val pedro = sell("Pedro Gómez", "8495550166", "X345678", oro, Time.startOfDay(now) + 2 * day + 15 * 3_600_000L)
            val luisa = sell("Luisa Marte", "8095550177", "B901234", ilimitado, Time.startOfDay(now) + 20 * day)
            card(repo, Payments.AUTO_WASH, maria, "1-MARIAPEN")
            val anaPay = card(repo, Payments.AUTO_WASH, ana, "1-ANADIAZ1", "4021")
            failed(repo, anaPay, repo.db.washMemberQueries.byId(ana).executeAsOne().paidUntil, 295_000, "Fondos insuficientes")
            val pedroPay = card(repo, Payments.AUTO_WASH, pedro, "1-PEDROGOM", "8890", "Mastercard")
            repo.applyLocal(Op.AutoPayState(pedroPay, Payments.AUTO_EXPIRED_CARD, "Tarjeta vencida", active = false))
            card(repo, Payments.AUTO_WASH, luisa, "1-LUISAMAR", "5512")
        }
        AutoPayPreview.on = true
        val m = repo.db.washMemberQueries.byId(maria).executeAsOne()
        val j = repo.db.washMemberQueries.byId(juan).executeAsOne()
        shoot(dir, g, "lavadero-por-renovar-cel", 900, 412) { it.open(Screen.WashMembers) }
        shoot(dir, g, "lavadero-por-renovar-pc", 800, 1280) { it.open(Screen.WashMembers) }
        withDialog(dir, g, "lavadero-membresia-cel", 1000, 412, { WashMembersScreen() }) { app -> MemberDialog(app, m) {} }
        withDialog(dir, g, "lavadero-membresia-pc", 860, 1280, { WashMembersScreen() }) { app -> MemberDialog(app, m) {} }
        withDialog(dir, g, "lavadero-membresia-sin-tarjeta-cel", 1000, 412, { WashMembersScreen() }) { app -> MemberDialog(app, j) {} }
        // Sin el interruptor del negocio: el aviso corto con el camino para activarlo.
        runBlocking { repo.updateSettings { it.copy(payAutoMembers = false) } }
        withDialog(dir, g, "lavadero-membresia-apagado-cel", 1000, 412, { WashMembersScreen() }) { app -> MemberDialog(app, j) {} }
        runBlocking { repo.updateSettings { it.copy(payAutoMembers = true) } }
        // Cobros en línea: el interruptor "Cobrar membresías solas".
        PayPreview.on = true
        shoot(dir, g, "cobros-en-linea-membresias-cel", 1500, 412) { it.open(Screen.PayOnline) }
        shoot(dir, g, "cobros-en-linea-membresias-pc", 900, 1280) { it.open(Screen.PayOnline) }
        PayPreview.on = false
        AutoPayPreview.on = false
        repo.close()
    }

    @Test
    fun masajes() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("membresia-auto-spa").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val now = Time.now()
        var rosa = 0L; var rosaClient = 0L
        runBlocking {
            repo.saveSettings(BusinessType.SPA.apply(repo.settings.value.copy(businessName = "Centro Relax", onboarded = true, requireCash = false,
                currencySymbol = "RD$").copy(payAutoMembers = true, payAccounts = "AZUL:REAL:0035:V")))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            val plan = repo.saveProduct(ProductDraft(null, "Relax mensual", "", null, null, 0, 300_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true,
                sessions = 4, sessionDays = 30, membership = true))
            val user = repo.currentUser.value!!
            fun enroll(name: String, phone: String, dueAt: Long): Pair<Long, Long> {
                val c = runBlocking { repo.saveClient(null, name, phone, "", "", "", "") }
                val p = repo.db.productQueries.selectById(plan).executeAsOne()
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(p)), c, name, 0, PaymentMethods.CASH, 1_000_000, null, repo.deviceId, user.id, user.name, createdFor(dueAt)))
                return repo.db.membershipQueries.all().executeAsList().first { it.clientId == c }.id to c
            }
            val (r, rc) = enroll("Rosa Almonte", "8095550188", Time.startOfDay(now) + 2 * day + 10 * 3_600_000L)
            rosa = r; rosaClient = rc
            val (carmen, _) = enroll("Carmen Ureña", "8095550199", Time.startOfDay(now) - day + 10 * 3_600_000L)
            enroll("Laura Peralta", "8295550100", Time.startOfDay(now) + 5 * day)
            card(repo, Payments.AUTO_SPA, rosa, "1-ROSAALMO")
            val cp = card(repo, Payments.AUTO_SPA, carmen, "1-CARMENUR", "4021")
            failed(repo, cp, repo.db.membershipQueries.byId(carmen).executeAsOne().paidUntil, 300_000, "El banco no autorizó la tarjeta")
        }
        AutoPayPreview.on = true
        val m = repo.db.membershipQueries.byId(rosa).executeAsOne()
        val client = repo.db.clientQueries.selectById(rosaClient).executeAsOne()
        shoot(dir, g, "masajes-membresias-cel", 900, 412) { it.open(Screen.Memberships) }
        shoot(dir, g, "masajes-membresias-pc", 800, 1280) { it.open(Screen.Memberships) }
        withDialog(dir, g, "masajes-cobro-automatico-cel", 900, 412, { MembershipsScreen() }) { _ ->
            AutoPayDialog(Payments.AUTO_SPA, m.id, client.name, client.phone, "Relax mensual", "RD$3,000.00", m.paidUntil, true) {}
        }
        withDialog(dir, g, "masajes-cobro-automatico-pc", 800, 1280, { MembershipsScreen() }) { _ ->
            AutoPayDialog(Payments.AUTO_SPA, m.id, client.name, client.phone, "Relax mensual", "RD$3,000.00", m.paidUntil, true) {}
        }
        AutoPayPreview.on = false
        repo.close()
    }
}
