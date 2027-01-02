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
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ClientDetailScreen
import com.vitrinapos.ui.screens.UseSessionDialog
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas del centro de masajes (fase A), con las pantallas de verdad.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.SpaShots -Dscreenshots=/carpeta
 */
class SpaShots {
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
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("spa").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val day = 86_400_000L
        var laura = 0L; var lastUse = 0L; var packId = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.saveUser(null, "Carlos", "1357", Roles.SELLER, true)
            repo.saveUser(null, "Rosa", "9753", Roles.SELLER, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(100_000)
            suspend fun pack(name: String, sessions: Int, price: Long, days: Int) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false, null, "",
                    isService = true, sessions = sessions, sessionDays = days)))!!
            val relax = pack("Relajante 60 min", 10, 1_500_000, 180)
            val descon = pack("Descontracturante 60 min", 5, 900_000, 120)
            val piedras = pack("Piedras calientes 90 min", 4, 1_040_000, 120)
            pack("Masaje en pareja", 2, 650_000, 60)
            suspend fun client(name: String, phone: String, health: String = "") = repo.clientById(repo.saveClient(null, name, phone, "", "", "", "", healthNotes = health))!!
            val l = client("Laura Méndez", "829-555-0172", "Alergia al aceite de almendra · Hernia lumbar: evitar presión fuerte en la espalda baja · Prefiere presión media.")
            val j = client("Juan Pérez", "809-555-0101")
            val m = client("María Gómez", "849-555-0190", "Embarazo de 5 meses: solo masaje prenatal.")
            suspend fun sell(p: com.vitrinapos.db.Product, c: com.vitrinapos.db.Client) = repo.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 10_000_000, null)
            sell(relax, l); sell(piedras, l); sell(descon, j); sell(relax, m)
            val packs = repo.packagesOfClient(l.id)
            val relaxPack = packs.first { it.name.startsWith("Relajante") }
            val piedrasPack = packs.first { it.name.startsWith("Piedras") }
            repeat(4) { lastUse = repo.useSession(piedrasPack.id, "Carlos", "Cabina 1", "") }
            repeat(3) { i -> lastUse = repo.useSession(relaxPack.id, "Ana", "Cabina 2", if (i == 2) "Presión media, aceite de lavanda" else "") }
            val jp = repo.packagesOfClient(j.id).single(); repeat(4) { repo.useSession(jp.id, "Rosa", "Cabina 3") }
            val mp = repo.packagesOfClient(m.id).single(); repo.useSession(mp.id, "Ana", "Cabina 2")
            laura = l.id; packId = relaxPack.id
        }
        shoot(dir, g, "spa-01-clientes", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.Spa) }
        shoot(dir, g, "spa-02-ficha", 1500, 412) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(laura)) }
        val pack = repo.db.spaQueries.packageById(packId).executeAsOne()
        val client = repo.db.clientQueries.selectById(laura).executeAsOne()
        scene(dir, "spa-03-usar", 1000, 412) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { ClientDetailScreen(laura); UseSessionDialog(pack, client) {} }
                }
            }
        }
        shoot(dir, g, "spa-04-ticket", 1100, 412) { it.selectTab(Screen.More); it.open(Screen.SessionTicket(lastUse)) }
        val productId = repo.db.productQueries.selectActive().executeAsList().first { it.name.startsWith("Relajante") }.id
        shoot(dir, g, "spa-05-paquete", 1300, 412) { it.selectTab(Screen.More); it.open(Screen.ProductForm(productId)) }
        shoot(dir, g, "spa-pc-01-ficha", 800, 1280) { it.open(Screen.ClientDetail(laura)) }
        shoot(dir, g, "spa-pc-02-paquetes", 800, 1280) { it.open(Screen.Spa) }
        repo.close()
    }
}
