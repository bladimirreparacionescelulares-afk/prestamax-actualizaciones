package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.GiftPay
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.giftPdf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de las tarjetas de regalo en lote.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.GiftShots -Dscreenshots=/carpeta
 */
class GiftShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, h: Int, w: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, h: Int, w: Int, setup: (AppState) -> Unit) = scene(dir, name, h, w) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.spaSetupLater = true; setup(app) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("regalo").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var nav = 0L
        var amountCode = ""
        var serviceCode = ""
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA",
                address = "Av. Duarte 45, Santiago", phone = "809-555-0100").copy(spaSetupDone = true))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(100_000)
            val relax = repo.saveProduct(ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true))
            val pack = repo.saveProduct(ProductDraft(null, "Paquete relajante · 10 sesiones", "", null, null, 0, 1_440_000, 0.0, 0.0, "servicio", true, false, null, "",
                isService = true, sessions = 10, sessionDays = 180))
            repo.saveProduct(ProductDraft(null, "Aceite de lavanda", "ACE-1", null, null, 100_000, 500_000, 200.0, 0.0, "und", true, true, null, ""))
            repo.products.first { it.size == 3 }
            fun exp(days: Int) = Time.addDays(Time.startOfDay(), days) + 86_399_000L
            nav = repo.createGiftBatch("Navidad 2026", GiftCards.PRODUCT, 0, relax, 180_000, true, 40, exp(120), "nav", "Feliz Navidad", "¡Feliz Navidad! Un momento para ti.", null)
            val ani = repo.createGiftBatch("Aniversario 5 años", GiftCards.AMOUNT, 50_000, null, 0, false, 100, exp(45), "ani", "5 años contigo", "Gracias por estos 5 años.", null)
            val mom = repo.createGiftBatch("Día de las Madres", GiftCards.PRODUCT, 0, pack, 1_440_000, true, 15, exp(200), "rosa", "Para ti, mamá", "", null)
            val eleg = repo.createGiftBatch("Monto de regalo", GiftCards.AMOUNT, 300_000, null, 300_000, true, 20, exp(365), "eleg", "Tarjeta de regalo", "", null)
            val navCards = repo.giftCardsOfBatch(nav)
            for (c in navCards.take(22)) repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(c.code)!!)), null, 0, PaymentMethods.CASH, 180_000, null)
            val laura = repo.saveClient(null, "Laura Méndez", "829-555-0172", "", "", "", "")
            navCards.take(5).forEach { repo.redeemGift(it.code, laura) }
            serviceCode = navCards[6].code
            for (c in repo.giftCardsOfBatch(mom).take(9)) repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(c.code)!!)), null, 0, PaymentMethods.CARD, 0, null)
            repo.giftCardsOfBatch(ani).take(41).forEach { c ->
                repo.recordSale(listOf(CartLine.of(repo.products.value.first { it.code == "ACE-1" })), null, 0, PaymentMethods.CASH, 500_000, null, giftPays = listOf(GiftPay(c.code, 50_000)))
            }
            val e = repo.giftCardsOfBatch(eleg)
            e.take(6).forEach { repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(it.code)!!)), null, 0, PaymentMethods.CASH, 300_000, null) }
            amountCode = e[0].code
            repo.recordSale(listOf(CartLine.of(repo.products.value.first { it.code == "ACE-1" }).copy(price = 180_000)), null, 0, PaymentMethods.GIFT, 0, null,
                giftPays = listOf(GiftPay(amountCode, 180_000)))
        }
        shoot(dir, g, "regalo-pc-01-control", 820, 1280) { it.open(Screen.GiftCards) }
        shoot(dir, g, "regalo-01-control", 1150, 412) { it.selectTab(Screen.More); it.open(Screen.GiftCards) }
        shoot(dir, g, "regalo-pc-02-nuevo", 1250, 1280) { it.open(Screen.GiftBatchForm()) }
        shoot(dir, g, "regalo-02-nuevo", 2300, 412) { it.selectTab(Screen.More); it.open(Screen.GiftBatchForm()) }
        shoot(dir, g, "regalo-03-lote", 1250, 412) { it.selectTab(Screen.More); it.open(Screen.GiftBatchDetail(nav)) }
        shoot(dir, g, "regalo-04-canjear-servicio", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.GiftRedeem(serviceCode)) }
        shoot(dir, g, "regalo-05-canjear-monto", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.GiftRedeem(amountCode)) }
        shoot(dir, g, "regalo-06-cobrar", 1150, 412) { app ->
            app.cart.add(CartLine.of(app.repo.products.value.first { it.code == "ACE-1" }))
            app.cartGiftPays.add(GiftPay(amountCode, 120_000))
            app.selectTab(Screen.Pos); app.open(Screen.Checkout)
        }
        // La hoja para imprimir, como imagen.
        runBlocking {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            val app = AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() }
            val pdf = app.giftPdf(nav, back = true)!!
            val pages = g.platform.openPdf(pdf)!!
            for (p in 0..1) {
                g.platform.writePng(pages.render(p, 1300), File(dir, "regalo-07-hoja-${p + 1}.png"))
            }
            pages.close()
        }
        repo.close()
    }
}
