package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CertWizard
import com.vitrinapos.data.FiscalSteps
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.EcfEmitter
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Asistente de certificación con la DGII: pasos, revisión previa y capturas. */
class CertWizardTest {
    private val emitter = EcfEmitter("130000001", "LAVADERO EL BRILLO SRL", "El Brillo", "Av. Principal 10, Santo Domingo", "809-555-1234")

    @Test
    fun pasosSinCertificado() {
        val st = CertWizard.steps(CertWizard.Input(emptySet(), emitterOk = true, hasCert = false))
        assertEquals(CertWizard.State.NOW, st[0].state)
        assertEquals(CertWizard.State.WAIT, st[1].state)
        assertEquals(CertWizard.State.LOCKED, st[3].state)
        assertEquals(CertWizard.State.LOCKED, st[4].state)
        assertEquals(1, CertWizard.current(st))
        // Con el formulario enviado, sigue la revisión previa (el certificado espera).
        val st2 = CertWizard.steps(CertWizard.Input(setOf(FiscalSteps.REQUEST_SENT, FiscalSteps.SIGNER_ROLE), emitterOk = true, hasCert = false))
        assertEquals(CertWizard.State.DONE, st2[0].state)
        assertEquals(3, CertWizard.current(st2))
        // Con certificado y revisión hecha: el set de pruebas.
        val st3 = CertWizard.steps(CertWizard.Input(setOf(FiscalSteps.REQUEST_SENT, FiscalSteps.SIGNER_ROLE, CertWizard.REVIEW), emitterOk = true, hasCert = true))
        assertEquals(4, CertWizard.current(st3))
        // En producción, todo listo.
        val all = setOf(FiscalSteps.REQUEST_SENT, FiscalSteps.SIGNER_ROLE, CertWizard.REVIEW, FiscalSteps.TESTS_DONE, CertWizard.APPROVALS,
            CertWizard.PRINTED, CertWizard.URLS, FiscalSteps.SWORN, FiscalSteps.AUTHORIZED)
        assertEquals(9, CertWizard.doneCount(CertWizard.steps(CertWizard.Input(all, true, true, env = DgiiEnv.PROD))))
    }

    @Test
    fun revisionPreviaLocal() {
        val s = com.vitrinapos.data.AppSettings().copy(fiscalRnc = "130000001", fiscalName = emitter.name, fiscalAddress = emitter.address, fiscalPhone = emitter.phone)
        val ok = CertWizard.reviewLocal(s, emitter, Time.now())
        assertTrue(ok.all { it.level == CertWizard.Level.OK }, ok.toString())
        val bad = CertWizard.reviewLocal(s.copy(fiscalAddress = ""), emitter.copy(address = ""), Time.now())
        assertTrue(bad.any { it.level == CertWizard.Level.FAIL && it.fix == CertWizard.Fix.EMITTER })
        // Sin la nube, los servicios para la DGII se marcan; la DGII se consulta igual (aquí, sin internet).
        val net = CertWizard.reviewNetwork(null, "130000001", false) { 0 }
        assertEquals(CertWizard.Level.FAIL, net[0].level)
        assertEquals(CertWizard.Level.WARN, net[1].level)
        val net2 = CertWizard.reviewNetwork("https://api.ejemplo.do", "130000001", false) { 200 }
        assertTrue(net2.all { it.level == CertWizard.Level.OK })
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("dgii").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Lavadero El Brillo", onboarded = true, currencySymbol = "RD$", fiscalKind = "JURIDICA",
                fiscalRnc = "130000001", fiscalName = "LAVADERO EL BRILLO SRL", fiscalAddress = "", fiscalPhone = "809-555-1234",
                fiscalSteps = FiscalSteps.format(setOf(FiscalSteps.OFV_ACCESS, FiscalSteps.REQUEST_SENT)), fiscalEnabled = true, fiscalEnv = "CERT", taxRate = 18.0))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            val s = repo.settings.value
            val checks = CertWizard.reviewLocal(s, repo.fiscal.emitter(s), Time.now()) +
                CertWizard.reviewNetwork("https://api.facturaprord.online", s.fiscalRnc, false) { 200 }
            repo.metaPut("cert.review", Json.encodeToString(CertWizard.Review.serializer(), CertWizard.Review(checks, Time.now())))
        }
        fun c(n: Int, t: Int, e: String, tot: String, st: String, msg: String = "", e32: String = "") =
            com.vitrinapos.data.CertTestCase(n, t, e, tot, status = st, message = msg, signedE32 = e32)
        com.vitrinapos.ui.screens.CertTestPreview.sets = mapOf(
            com.vitrinapos.data.CertTests.ECF to com.vitrinapos.data.CertTestSet("ecf", "SetDePruebas.xlsx", Time.now(), "130000001", listOf(
                c(1, 31, "E310000000001", "11800.00", "ACEPTADO"), c(2, 31, "E310000000002", "4720.00", "ACEPTADO"),
                c(3, 32, "E320000000005", "312400.00", "EN_PROCESO", "En proceso"), c(4, 32, "E320000000008", "1180.00", "ACEPTADO", e32 = "1"),
                c(5, 33, "E330000000001", "590.00", "PENDIENTE"),
                c(6, 34, "E340000000001", "2360.00", "RECHAZADO", "La fecha del comprobante modificado no coincide con la del e-CF original."),
                c(7, 41, "E410000000001", "25000.00", "ACEPTADO"), c(8, 43, "E430000000001", "1500.00", "ACEPTADO"),
                c(9, 46, "E460000000001", "1200.00", "PENDIENTE"),
            )),
            com.vitrinapos.data.CertTests.ACECF to com.vitrinapos.data.CertTestSet("acecf", "AprobacionComercial.xlsx", Time.now(), "130000001", listOf(
                c(1, 31, "E310000000123", "1180.00", "ACEPTADO"), c(2, 31, "E310000000124", "500.00", "ACEPTADO"),
            )),
        )
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("dgii-inicio-pc", 1360 to 900) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgii) },
            Triple("dgii-lista-cel", 412 to 880) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgii) },
            Triple("dgii-revision-pc", 1360 to 900) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(3)) },
            Triple("dgii-cert-cel", 412 to 880) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(2)) },
            Triple("dgii-pruebas-pc", 1360 to 1000) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(4)) },
            Triple("dgii-pruebas-cel", 412 to 1400) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(4)) },
            Triple("dgii-aprobaciones-pc", 1360 to 900) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(5)) },
            Triple("dgii-simulacion-pc", 1360 to 1900) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(4)) },
            Triple("dgii-e41-pc", 1360 to 900) { it.selectTab(Screen.Settings); it.open(Screen.PurchaseEcf) },
            Triple("dgii-e41-cel", 412 to 1500) { it.selectTab(Screen.Settings); it.open(Screen.PurchaseEcf) },
            Triple("dgii-impresa-pc", 1360 to 900) { it.selectTab(Screen.Settings); it.open(Screen.FiscalDgiiStep(6)) },
        )
        runBlocking {
            val f = com.vitrinapos.ui.screens.sampleEcfPdf(repo, g.platform, repo.settings.value.copy(fiscalAddress = "Av. Principal 10, Santo Domingo"), com.vitrinapos.fiscal.EcfType.CREDITO_FISCAL)
            f.copyTo(File(dir, "dgii-ejemplo-e31.pdf"), overwrite = true)
        }
        for ((name, size, setup) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        com.vitrinapos.ui.screens.CertTestPreview.sets = emptyMap()
    }
}
