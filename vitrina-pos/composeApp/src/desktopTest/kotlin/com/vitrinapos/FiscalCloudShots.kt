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
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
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
        g2.repo.db.ecfReceivedQueries.insert("131880600", "TECNOIMPORT SRL", "E310000004521", 31, "28-11-2026", 3840000, 691200, 4531200, SAMPLE_ECF, System.currentTimeMillis() - 3_600_000)
        g2.repo.db.ecfReceivedQueries.insert("101000001", "DISTRIBUIDORA CARIBE SRL", "E310000000877", 31, "27-11-2026", 1100000, 198000, 1298000, "<ECF/>", System.currentTimeMillis() - 86_400_000)
        val rid = g2.repo.db.ecfReceivedQueries.recent(5).executeAsList().first { it.encf == "E310000004521" }.id
        shoot(dir, g2, "real-06-servicios", Screen.FiscalServices, 1100)
        shoot(dir, g2, "real-07-recibidas", Screen.FiscalReceived, 1000)
        shoot(dir, g2, "real-08-recibida", Screen.FiscalReceivedDetail(rid), 1100)
        shoot(dir, g2, "real-pc-03-recibida", Screen.FiscalReceivedDetail(rid), 800, 1280)
        // 2.4c: entrega al cliente.
        val now = System.currentTimeMillis()
        com.vitrinapos.net.RowCodec.upsert(g2.repo.driver, "sale", kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive(1)); put("number", kotlinx.serialization.json.JsonPrimitive(123))
            put("clientName", kotlinx.serialization.json.JsonPrimitive("Ferretería La Esquina SRL")); put("total", kotlinx.serialization.json.JsonPrimitive(1298000))
            put("gross", kotlinx.serialization.json.JsonPrimitive(1298000)); put("tax", kotlinx.serialization.json.JsonPrimitive(198000))
            put("status", kotlinx.serialization.json.JsonPrimitive("OK")); put("createdAt", kotlinx.serialization.json.JsonPrimitive(now - 600_000))
            put("paymentMethod", kotlinx.serialization.json.JsonPrimitive("Transferencia")); put("received", kotlinx.serialization.json.JsonPrimitive(1298000))
            put("userName", kotlinx.serialization.json.JsonPrimitive("María")); put("branchId", kotlinx.serialization.json.JsonPrimitive(1))
        })
        fun doc(saleId: Long?, encf: String, total: Long, who: String, state: String, note: String) {
            g2.repo.db.fiscalQueries.insertDoc(saleId, 31, encf, com.vitrinapos.data.EcfStatus.ACCEPTED, "<ECF/>", "", "Ab3xY9", now, total, "131880600", who, "", "eq", "TEST", now, now)
            val id = g2.repo.db.fiscalQueries.docByEncf(encf).executeAsOne().id
            g2.repo.db.fiscalQueries.setDelivery(state, note, now - 300_000, "", 1, id)
        }
        doc(1, "E310000000045", 1298000, "FERRETERIA LA ESQUINA SRL", "DELIVERED", "")
        g2.repo.db.fiscalQueries.setBuyerApproval("APPROVED", "", now, "E310000000045")
        doc(null, "E310000000046", 354000, "TALLER CENTRO SRL", "PENDING", "")
        doc(null, "E310000000047", 826000, "COLMADO DON PEPE", "NOT_ELECTRONIC", "")
        doc(null, "E310000000048", 118000, "DISTRIBUIDORA CARIBE SRL", "ERROR", "No se pudo entregar: el servicio del cliente no responde")
        shoot(dir, g2, "real-09-comprobantes", Screen.FiscalDocs, 1100)
        shoot(dir, g2, "real-10-venta", Screen.SaleDetail(1), 1100)
        shoot(dir, g2, "real-pc-04-comprobantes", Screen.FiscalDocs, 800, 1280)
        shoot(dir, g2, "real-pc-01-panel", Screen.Fiscal, 800, 1280)
        shoot(dir, g2, "real-pc-02-certificado", Screen.FiscalCert, 800, 1280)
        g2.repo.close()
    }

    private val SAMPLE_ECF = """<ECF><Encabezado><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000004521</eNCF></IdDoc><Emisor><RNCEmisor>131880600</RNCEmisor><RazonSocialEmisor>TECNOIMPORT SRL</RazonSocialEmisor><FechaEmision>28-11-2026</FechaEmision></Emisor><Comprador><RNCComprador>101010632</RNCComprador></Comprador><Totales><TotalITBIS>6912.00</TotalITBIS><MontoTotal>45312.00</MontoTotal></Totales></Encabezado><DetallesItems>""" +
        listOf("Cargador USB-C 20 W" to ("20.00" to "9000.00"), "Cable USB-C 1 m" to ("50.00" to "6000.00"), "Mica cristal A54" to ("30.00" to "2400.00"))
            .joinToString("") { (n, qa) -> "<Item><NombreItem>$n</NombreItem><CantidadItem>${qa.first}</CantidadItem><MontoItem>${qa.second}</MontoItem></Item>" } +
        "</DetallesItems></ECF>"
}
