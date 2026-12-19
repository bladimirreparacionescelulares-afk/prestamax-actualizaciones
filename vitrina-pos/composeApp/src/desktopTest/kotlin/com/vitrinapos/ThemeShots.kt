package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SampleData
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas del tema (2.5) con las pantallas de verdad.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.ThemeShots -Dscreenshots=/carpeta
 */
class ThemeShots {
    private fun graph(mode: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("tema").toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, themeMode = mode))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
                SampleData.load(this@apply)
                openCashSession(200000)
            }
            close()
        }
        return AppGraph(p)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shoot(dir: File, g: AppGraph, name: String, screen: Screen, w: Int = 412, h: Int = 900) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                if (screen == Screen.Home || screen == Screen.Pos || screen == Screen.More) app.selectTab(screen) else app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val dark = graph("DARK")
        shoot(dir, dark, "t-01-inicio", Screen.Home)
        shoot(dir, dark, "t-02-vender", Screen.Pos)
        shoot(dir, dark, "t-03-mas", Screen.More, h = 1100)
        shoot(dir, dark, "t-pc-01-inicio", Screen.Home, 1280, 800)
        shoot(dir, dark, "t-pc-02-vender", Screen.Pos, 1280, 800)
        dark.repo.close()
        val light = graph("LIGHT")
        shoot(dir, light, "t-04-mas-claro", Screen.More, h = 1100)
        shoot(dir, light, "t-pc-03-inicio-claro", Screen.Home, 1280, 800)
        light.repo.close()
    }
}
