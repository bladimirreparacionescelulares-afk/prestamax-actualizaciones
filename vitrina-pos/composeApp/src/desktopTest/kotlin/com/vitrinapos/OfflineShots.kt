package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas: el aviso "Guardando en la nube…" y el botón mientras guarda. */
class OfflineShots {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("sinred").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Colmado Ana", onboarded = true, modTaller = false))
            repo.saveUser(null, "Ana", "2468", com.vitrinapos.data.Roles.ADMIN, true)
            repo.saveProduct(ProductDraft(null, "Menta", "MEN-1", null, null, 300, 500, 50.0, 1.0, "und", true, true, null, ""))
        }
        for ((name, w, h) in listOf(Triple("guardando-pc", 1280, 800), Triple("guardando-cel", 412, 860))) {
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    app.open(Screen.ProductForm())
                    app.repo.working.value = 1
                }
            }.use { sc ->
                var t = 0L
                repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
