package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de la 2.7b (envío e-CF firme): "Por revisar", números e-NCF sin uso y venta "Por confirmar".
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Fase27bShots -Dscreenshots=/carpeta
 */
class Fase27bShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shoot(dir: File, g: AppGraph, name: String, screen: Screen, h: Int, w: Int) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(Screen.More); app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("fe-27b").toString())
        val p = DesktopPlatform()
        val now = System.currentTimeMillis()
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, fiscalRnc = "101010632",
                    fiscalName = "REPUESTOS SANCHEZ SRL", fiscalAddress = "Av. Duarte #45", taxRate = 18.0, fiscalEnabled = true))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
            }
            fun doc(type: Int, encf: String, status: String, total: Long, who: String, rnc: String, msg: String, ago: Long) {
                db.fiscalQueries.insertDoc(null, type.toLong(), encf, EcfStatus.SIGNED, "<ECF/>", "", "Ab3xY9",
                    now - ago, total, rnc, who, "", "eq", "TEST", now - ago, now - ago)
                val id = db.fiscalQueries.docByEncf(encf).executeAsOne().id
                db.fiscalQueries.setDocStatus(status, "track-$encf", msg, 1, now - ago, now - ago, id)
            }
            doc(31, "E310000000051", EcfStatus.REVIEW, 2124000, "TALLER CENTRO SRL", "131000001",
                "La DGII no dio un estado definitivo en 72 horas. Se dejó de consultar: revísalo y toca Reintentar.", 80 * 3_600_000L)
            doc(32, "E320000000310", EcfStatus.SENT, 118000, "", "", "La DGII lo está procesando", 120_000)
            doc(32, "E320000000311", EcfStatus.ACCEPTED, 354000, "", "", "", 60_000)
            doc(31, "E310000000052", EcfStatus.ACCEPTED, 826000, "FERRETERIA LA ESQUINA SRL", "131880600", "", 30_000)
            metaPut("ecf.sinUso", "E320000000305|${now - 3_600_000}")
            // Venta guardada en el equipo después de un corte a mitad del cobro.
            com.vitrinapos.net.RowCodec.upsert(driver, "sale", buildJsonObject {
                put("id", JsonPrimitive(-1)); put("number", JsonPrimitive(0))
                put("clientName", JsonPrimitive("Consumidor final")); put("total", JsonPrimitive(354000))
                put("gross", JsonPrimitive(354000)); put("tax", JsonPrimitive(54000))
                put("status", JsonPrimitive("OK")); put("createdAt", JsonPrimitive(now - 120_000))
                put("paymentMethod", JsonPrimitive("Efectivo")); put("received", JsonPrimitive(400000))
                put("userName", JsonPrimitive("María")); put("branchId", JsonPrimitive(1))
            })
            metaPut("dudosa.-1", "1")
            close()
        }
        val g = AppGraph(p)
        shoot(dir, g, "27b-01-comprobantes", Screen.FiscalDocs, 1100, 412)
        shoot(dir, g, "27b-02-venta-por-confirmar", Screen.SaleDetail(-1), 1000, 412)
        shoot(dir, g, "27b-pc-01-comprobantes", Screen.FiscalDocs, 800, 1280)
        g.repo.close()
    }
}
