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
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.EcfVoidReason
import com.vitrinapos.data.EcfVoidStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.FiscalDocsScreen
import com.vitrinapos.ui.screens.ReissueEcfDialog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de la 2.7c: volver a emitir, números anulados ante la DGII y avisos de vencimiento.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Fase27cShots -Dscreenshots=/carpeta
 */
class Fase27cShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, h: Int, w: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, screen: Screen?, h: Int, w: Int) = scene(dir, name, h, w) {
        App(g) { app ->
            app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
            if (screen != null) { app.selectTab(Screen.More); app.open(screen) }
        }
    }

    private fun p12(days: Int): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", days.toString(), "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", "clave-prueba", "-keypass", "clave-prueba").redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("fe-27c").toString())
        val p = DesktopPlatform()
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, fiscalRnc = "101010632",
                    fiscalName = "REPUESTOS SANCHEZ SRL", fiscalAddress = "Av. Duarte #45", taxRate = 18.0, fiscalEnabled = true))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
                saveFiscalRange(32, 1, 5000, now + 200 * day)
                saveFiscalRange(31, 1, 100, now + 200 * day)
                saveFiscalRange(33, 1, 50, now - 40 * day)
            }
            fiscal.installCertificate(p12(20), "clave-prueba".toCharArray())
            fun doc(sale: Long?, type: Int, n: Long, status: String, total: Long, who: String, rnc: String, msg: String, ago: Long, replacedBy: String = "") {
                val t = com.vitrinapos.fiscal.EcfType.of(type)
                val encf = com.vitrinapos.fiscal.Ecf.encf(t, n)
                db.fiscalQueries.insertDoc(sale, type.toLong(), encf, EcfStatus.SIGNED, "<ECF/>", "", "Ab3xY9", now - ago, total, rnc, who, "", "eq", "TEST", now - ago, now - ago)
                val id = db.fiscalQueries.docByEncf(encf).executeAsOne().id
                db.fiscalQueries.setDocStatus(status, "track-$encf", msg, 1, now - ago, now - ago, id)
                if (replacedBy.isNotBlank()) db.fiscalQueries.setReplacedBy(replacedBy, now - ago, id)
            }
            // Números de crédito fiscal casi agotados (92 de 100).
            (1L..88L).forEach { doc(null, 31, it, EcfStatus.ACCEPTED, 118000, "CLIENTE SRL", "131880600", "", 30 * day + it * 1000) }
            doc(null, 31, 89, EcfStatus.REJECTED, 354000, "FERRETERIA LA ESQUINA SRL", "131000002", "RNC del comprador no válido", 3 * day, replacedBy = "E310000000090")
            doc(null, 31, 90, EcfStatus.ACCEPTED, 354000, "FERRETERIA LA ESQUINA SRL", "131880600", "", 3 * day - 60_000)
            doc(1, 31, 91, EcfStatus.REJECTED, 2124000, "TALLER CENTRO SRL", "131000001",
                "El RNC del comprador no está registrado como contribuyente.", 600_000)
            doc(null, 32, 412, EcfStatus.ACCEPTED, 118000, "", "", "", 60_000)
            com.vitrinapos.net.RowCodec.upsert(driver, "sale", buildJsonObject {
                put("id", JsonPrimitive(1)); put("number", JsonPrimitive(245))
                put("clientName", JsonPrimitive("Taller Centro SRL")); put("total", JsonPrimitive(2124000))
                put("gross", JsonPrimitive(2124000)); put("tax", JsonPrimitive(324000))
                put("status", JsonPrimitive("OK")); put("createdAt", JsonPrimitive(now - 600_000)); put("taxIncluded", JsonPrimitive(1))
                put("paymentMethod", JsonPrimitive("Transferencia")); put("received", JsonPrimitive(2124000))
                put("userName", JsonPrimitive("María")); put("branchId", JsonPrimitive(1))
            })
            fun void(type: Long, from: Long, to: Long, reason: String, status: String, msg: String, ago: Long) {
                db.fiscalQueries.insertVoid(type, from, to, reason, "TEST", now - ago, now - ago)
                val id = db.fiscalQueries.recentVoids(1).executeAsOne().id
                db.fiscalQueries.setVoidStatus(status, msg, 1, if (status == EcfVoidStatus.PENDING) now else now - ago, id)
            }
            void(32, 301, 350, EcfVoidReason.RELEASE, EcfVoidStatus.DONE, "Anulación exitosa", 5 * day)
            void(32, 305, 305, EcfVoidReason.ORPHAN, EcfVoidStatus.DONE, "Anulación exitosa", 2 * day)
            void(33, 4, 50, EcfVoidReason.EXPIRED, EcfVoidStatus.PENDING, "", 3_600_000)
            metaPut("anecf.revisado", com.vitrinapos.fiscal.Ecf.day(now))
            close()
        }
        val g = AppGraph(p)
        // Sin salir a la DGII de verdad.
        g.repo.fiscal.http = object : com.vitrinapos.fiscal.DgiiClient.Http {
            override fun get(url: String, headers: Map<String, String>): Pair<Int, String> = throw java.io.IOException("sin red")
            override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> = throw java.io.IOException("sin red")
        }
        shoot(dir, g, "27c-01-inicio-avisos", null, 1000, 412)
        shoot(dir, g, "27c-02-comprobantes", Screen.FiscalDocs, 1000, 412)
        shoot(dir, g, "27c-03-venta-rechazada", Screen.SaleDetail(1), 1000, 412)
        val rejected = g.repo.db.fiscalQueries.docByEncf("E310000000091").executeAsOne()
        scene(dir, "27c-04-volver-a-emitir", 1000, 412) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        FiscalDocsScreen()
                        ReissueEcfDialog(rejected) {}
                    }
                }
            }
        }
        shoot(dir, g, "27c-05-secuencias", Screen.FiscalSequences, 1400, 412)
        shoot(dir, g, "27c-pc-01-comprobantes", Screen.FiscalDocs, 800, 1280)
        shoot(dir, g, "27c-pc-02-inicio", null, 800, 1280)
        g.repo.close()
    }
}
