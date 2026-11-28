package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CertCopy
import com.vitrinapos.data.CloudCert
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.net.Crypto
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de la facturación electrónica en la nube (2.4a), con las pantallas de verdad.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.FiscalCloudShots -Dscreenshots=/carpeta
 */
class FiscalCloudShots {
    private fun graph(withCert: Boolean): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("fe-nube").toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, fiscalRnc = "101010632",
                    fiscalName = "REPUESTOS SANCHEZ SRL", fiscalAddress = "Av. Duarte #45", taxRate = 18.0, fiscalEnabled = withCert))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
                if (withCert) {
                    val exp = System.currentTimeMillis() + 300L * 86_400_000L
                    saveFiscalRange(32, 1, 1000, exp); saveFiscalRange(31, 1, 100, exp); saveFiscalRange(34, 1, 100, null)
                }
            }
            if (withCert) {
                val now = System.currentTimeMillis()
                db.settingQueries.upsert("fiscalCloudCert", CloudCert("MARIA PEREZ RODRIGUEZ", "00112345678", "Avansi S.R.L.", now, now + 365L * 86_400_000L, "abc", "María", now).format())
                db.settingQueries.upsert("fiscalCertOnClients", "true")
                db.settingQueries.upsert("fiscalCertCopies", CertCopy.format(listOf(CertCopy(deviceId, "Caja 1", now), CertCopy("eq_otro", "Celular de José", now))))
            }
            metaPut("role", NetRole.CLOUD)
            metaPut("cloud.device", "eq_prueba")
            metaPut("cloud.secret", Crypto.hex(p.protect("secreto".toByteArray())))
            metaPut("cloud.url", "http://127.0.0.1:1")
            metaPut("cloud.email", "dueno@tienda.com")
            metaPut("cloud.businessName", "Repuestos Sánchez")
            close()
        }
        return AppGraph(p)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, h: Int, w: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    private fun shoot(dir: File, g: AppGraph, name: String, screen: Screen, h: Int = 1000, w: Int = 412) = scene(dir, name, h, w) {
        App(g) { app ->
            app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
            app.selectTab(Screen.More); app.open(screen)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g1 = graph(withCert = false)
        shoot(dir, g1, "real-01-panel-sin-certificado", Screen.Fiscal)
        shoot(dir, g1, "real-02-subir-certificado", Screen.FiscalCert, 1100)
        g1.repo.close()
        val g2 = graph(withCert = true)
        shoot(dir, g2, "real-03-panel", Screen.Fiscal, 1100)
        shoot(dir, g2, "real-04-certificado-en-la-nube", Screen.FiscalCert, 1100)
        shoot(dir, g2, "real-05-tramite", Screen.FiscalDgii, 1000)
        shoot(dir, g2, "real-pc-01-panel", Screen.Fiscal, 800, 1280)
        shoot(dir, g2, "real-pc-02-certificado", Screen.FiscalCert, 800, 1280)
        g2.repo.close()
    }
}
