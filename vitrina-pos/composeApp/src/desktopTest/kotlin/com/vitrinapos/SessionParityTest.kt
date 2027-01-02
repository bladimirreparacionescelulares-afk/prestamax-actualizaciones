package com.vitrinapos

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.net.Crypto
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Celular y computadora tienen las mismas opciones de sesión: "Cambiar de usuario" y "Cerrar sesión de la cuenta",
 * y las dos hacen lo mismo. Si a una de las dos le falta una opción, esta prueba falla y no se publica.
 */
@OptIn(ExperimentalTestApi::class)
class SessionParityTest {

    /** Un equipo que trabaja con la nube (sin conexión en la prueba), con María como administradora. */
    private fun cloudGraph(extraBranch: String? = null, brokenKey: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("paridad").toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
                extraBranch?.let { saveBranch(null, it, "Calle del Sol #12", "809-555-0199") }
            }
            metaPut("role", NetRole.CLOUD)
            metaPut("cloud.device", "eq_prueba")
            metaPut("cloud.secret", if (brokenKey) "00ff00ff" else Crypto.hex(p.protect("secreto".toByteArray())))
            metaPut("cloud.url", "http://127.0.0.1:1")
            metaPut("cloud.email", "dueno@tienda.com")
            metaPut("cloud.businessName", "Repuestos Sánchez")
            close()
        }
        return AppGraph(p)
    }

    /** La app tiene ciclos que no terminan (bloqueo por inactividad, estado de la nube): el reloj se avanza a mano. */
    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    /** Espera (hasta 5 s) a que se guarde algo que se hace en segundo plano: en una máquina lenta tarda más. */
    private fun ComposeUiTest.settleUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        settle()
        while (!cond() && System.currentTimeMillis() < end) { Thread.sleep(50); settle() }
    }

    /** Abre la app en una ventana del tamaño de un celular o de una computadora. */
    private fun run(graph: AppGraph, phone: Boolean, setup: (AppState) -> Unit, checks: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = if (phone) 412 else 1280, height = if (phone) 2400 else 800) {
            mainClock.autoAdvance = false
            setContent {
                App(graph) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    setup(app)
                }
            }
            settle()
            checks()
        }

    /** En la computadora las opciones están en el menú del usuario, al pie de la barra lateral. */
    private fun ComposeUiTest.openDesktopMenu() {
        onNode(hasClickAction() and hasContentDescription("Opciones de la sesión")).performClick()
        settle()
    }

    @Test
    fun celularTieneCambiarUsuarioYCerrarCuenta() {
        val graph = cloudGraph()
        var state: AppState? = null
        run(graph, phone = true, { state = it; it.selectTab(Screen.More) }) {
        onNodeWithText("Cambiar de usuario").assertExists()
        onNodeWithText("Cerrar sesión de la cuenta").performClick()
        settle()
        onNodeWithText("¿Cerrar la sesión de la cuenta?").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        onNodeWithText("Cambiar de usuario").performClick()
        settle()
        assertTrue(state!!.repo.currentUser.value == null, "Cambiar de usuario cierra la sesión del usuario")
        onNodeWithText("¿Quién va a usar la app?").assertExists()
        onNodeWithText("Cerrar sesión de la cuenta").assertExists()
        }
        graph.repo.close()
    }

    @Test
    fun computadoraTieneCambiarUsuarioYCerrarCuenta() {
        val graph = cloudGraph()
        var state: AppState? = null
        run(graph, phone = false, { state = it; it.selectTab(Screen.Home) }) {
        openDesktopMenu()
        onNodeWithText("dueno@tienda.com").assertExists()
        onNodeWithText("Cambiar de usuario").assertExists()
        onNodeWithText("Cerrar sesión de la cuenta").performClick()
        settle()
        onNodeWithText("¿Cerrar la sesión de la cuenta?").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        openDesktopMenu()
        onNodeWithText("Cambiar de usuario").performClick()
        settle()
        assertTrue(state!!.repo.currentUser.value == null, "Cambiar de usuario cierra la sesión del usuario")
        onNodeWithText("¿Quién va a usar la app?").assertExists()
        onNodeWithText("Cerrar sesión de la cuenta").assertExists()
        // Y también se puede pasar a "Más" desde la barra lateral, como en el celular.
        assertTrue(onAllNodesWithText("María").fetchSemanticsNodes().isNotEmpty())
        }
        graph.repo.close()
    }

    @Test
    fun sucursalesEnCelularYComputadora() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph()
            run(graph, phone = phone, { it.selectTab(Screen.More) }) {
                onNodeWithText("Sucursales").performClick()
                settle()
                // La pantalla de sucursales (en la computadora, con el detalle al lado).
                onNode(hasText("Productos, precios y clientes son los mismos", substring = true)).assertExists()
                assertTrue(onAllNodesWithText("Principal").fetchSemanticsNodes().isNotEmpty())
            }
            graph.repo.close()
        }
    }

    @Test
    fun transferenciasYReportesPorSucursalEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph("Sucursal Norte")
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.Transfers) }) {
                onNodeWithText("Nueva transferencia").assertExists()
            }
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.Reports) }) {
                onNodeWithText("Todas las sucursales").assertExists()
                onNodeWithText("Por sucursal").assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun ticketConLosDatosDeLaSucursal() {
        val graph = cloudGraph("Sucursal Norte")
        val b = graph.repo.db.branchQueries.selectAll().executeAsList().first { it.name == "Sucursal Norte" }
        val norte = b.id
        val sale = com.vitrinapos.db.Sale(1, 7, null, "", 100000, 0, 15254, 100000, 50000, 1, "Efectivo", 100000, 0, "OK", null, 0, "d", null, "María", norte, 0, null, 0, 0, null, "", null, null, 0, 0)
        val text = com.vitrinapos.print.Ticket.forSale(graph.repo.settings.value, sale, emptyList(), branch = b).preview()
        assertTrue("Sucursal Norte" in text && "Calle del Sol #12" in text && "809-555-0199" in text, text)
        graph.repo.close()
    }

    @Test
    fun invitacionesPorCorreoEnLosDos() {
        for (phone in listOf(true, false)) {
            // Equipo nuevo: en "Iniciar sesión" está "¿Te invitaron? Activa tu acceso".
            System.setProperty("vitrina.dataDir", Files.createTempDirectory("nuevo").toString())
            val fresh = AppGraph(DesktopPlatform())
            runDesktopComposeUiTest(width = if (phone) 412 else 1280, height = if (phone) 1400 else 800) {
                mainClock.autoAdvance = false
                setContent { App(fresh) }
                settle()
                onNodeWithText("¿Te invitaron? Activa tu acceso").performClick()
                settle()
                onNodeWithText("Activa tu acceso").assertExists()
                onNodeWithText("Activar y entrar").assertExists()
            }
            fresh.repo.close()
            // En la ficha de un usuario: "Acceso con su propio correo".
            val graph = cloudGraph()
            val id = graph.repo.db.appUserQueries.selectAll().executeAsList().first().id
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.UserDetail(id)) }) {
                onNodeWithText("Acceso con su propio correo (opcional)").assertExists()
                onNodeWithText("Enviar invitación").assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun cerrarCuentaSinConexionConVentasPendientesNoDejaSalir() {
        val graph = cloudGraph()
        // Una venta guardada sin conexión.
        graph.repo.db.syncQueries.outboxAdd("op-1", "{}", null, 0)
        run(graph, phone = true, { it.askCloseAccount = true }) {
        onNode(hasText("Primero hay que enviar", substring = true)).assertExists()
        onNodeWithText("Enviar ahora").assertExists()
        }
        graph.repo.close()
    }

    @Test
    fun facturacionEnLaNubeEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph()
            // Sin certificado: se sube a la nube (no a este equipo).
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.Fiscal) }) {
                onNodeWithText("La nube firma y envía a la DGII").assertExists()
                onNodeWithText("Cómo conseguirlo y subirlo a la nube").performClick()
                settle()
                onNodeWithText("Verificar y subir a la nube").assertExists()
            }
            // Con el certificado en la nube: la opción de firmar sin internet y los equipos con copia.
            val cc = com.vitrinapos.data.CloudCert("MARIA PEREZ", "00113918205", "Avansi", 0, System.currentTimeMillis() + 300L * 86_400_000L, "abc", "María", 0)
            graph.repo.db.settingQueries.upsert("fiscalCloudCert", cc.format())
            graph.repo.db.settingQueries.upsert("fiscalCertOnClients", "true")
            graph.repo.db.settingQueries.upsert("fiscalCertCopies", com.vitrinapos.data.CertCopy.format(listOf(com.vitrinapos.data.CertCopy(graph.repo.deviceId, "Caja 1", 0))))
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.FiscalCert) }) {
                onNodeWithText("MARIA PEREZ").assertExists()
                onNodeWithText("Firmar sin internet en los equipos").assertExists()
                onNodeWithText("Este equipo").assertExists()
                onNodeWithText("Quitar el certificado de la nube").assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun sinConexionConLaNubeSePuedeCerrarLaSesion() {
        for (phone in listOf(true, false)) {
            // El equipo dice "En la nube" pero no pudo abrir la conexión (por ejemplo, no puede leer su llave).
            val graph = cloudGraph(brokenKey = true)
            assertTrue(graph.cloud == null && graph.inCloud)
            assertTrue(graph.cloudProblem!!.contains("llave"))
            run(graph, phone = phone, { it.selectTab(if (phone) Screen.More else Screen.Home) }) {
                if (phone) {
                    onNodeWithText("Cerrar sesión de la cuenta").assertExists()
                } else {
                    onNodeWithText("● Nube · desconectada").assertExists()
                    openDesktopMenu()
                    onNodeWithText("Cerrar sesión de la cuenta").assertExists()
                }
            }
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.Network) }) {
                onNode(hasText("No se pudo leer la llave", substring = true)).assertExists()
                onNodeWithText("Cerrar sesión de la cuenta").assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun ejemplosSoloEnUnNegocioVacio() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("ejemplos").toString())
        val graph = AppGraph(DesktopPlatform())
        runBlocking {
            com.vitrinapos.data.SampleData.load(graph.repo)
            val cats = graph.repo.db.categoryQueries.selectAll().executeAsList().size
            val second = runCatching { com.vitrinapos.data.SampleData.load(graph.repo) }.exceptionOrNull()
            assertTrue(second?.message?.contains("negocio vacío") == true, "$second")
            assertTrue(cats == graph.repo.db.categoryQueries.selectAll().executeAsList().size, "no se repiten categorías")
        }
        graph.repo.close()
    }

    @Test
    fun entrarConLaCuentaEnUnEquipoConDatosNoPreguntaDosVeces() {
        for (phone in listOf(true, false)) {
            // Un equipo que salió de la nube: trabaja solo y conserva productos.
            System.setProperty("vitrina.dataDir", Files.createTempDirectory("salio").toString())
            val p = DesktopPlatform()
            Repository(p).apply {
                runBlocking {
                    saveSettings(settings.value.copy(businessName = "Prueba", onboarded = true))
                    saveUser(null, "María", "2468", Roles.ADMIN, true)
                    saveProduct(com.vitrinapos.data.ProductDraft(null, "Funda", "F-1", null, null, 100, 300, 1.0, 0.0, "und", true, true, null, ""))
                }
                metaPut("cloud.url", "http://127.0.0.1:1")
                close()
            }
            val graph = AppGraph(p)
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.Network) }) {
                onNodeWithText("En la nube").performClick(); settle()
                onNodeWithText("Ya tengo cuenta: entrar").performClick(); settle()
                onNode(hasText("Correo *") and androidx.compose.ui.test.hasSetTextAction()).performTextInput("dueno@tienda.com")
                onNode(hasText("Contraseña *") and androidx.compose.ui.test.hasSetTextAction()).performTextInput("Mostrador2026")
                settle()
                onNode(hasText("Entrar") and hasClickAction()).performClick(); settle()
                onNodeWithText("Reemplazar los datos de este equipo").assertExists()
                onNodeWithText("Reemplazar").performClick(); settle()
                // Antes el aviso volvía a salir y nunca se entraba.
                assertTrue(onAllNodesWithText("Reemplazar los datos de este equipo").fetchSemanticsNodes().isEmpty(), "no vuelve a preguntar")
            }
            graph.repo.close()
        }
    }

    @Test
    fun facturasRecibidasEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph()
            val now = System.currentTimeMillis()
            graph.repo.db.settingQueries.upsert("fiscalRnc", "101010632")
            graph.repo.db.settingQueries.upsert("fiscalCloudCert", com.vitrinapos.data.CloudCert("MARIA PEREZ", "00113918205", "Avansi", 0, now + 300L * 86_400_000L, "abc", "María", 0).format())
            graph.repo.db.ecfReceivedQueries.insert("131880600", "TECNOIMPORT SRL", "E310000004521", 31, "28-11-2026", 3840000, 691200, 4531200, "<ECF/>", now)
            val id = graph.repo.db.ecfReceivedQueries.recent(1).executeAsOne().id
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.FiscalServices) }) {
                onNodeWithText("Dirección para la DGII").assertExists()
                onNodeWithText("http://127.0.0.1:1/dgii/101010632").assertExists()
                onNodeWithText("http://127.0.0.1:1/dgii/101010632/fe/recepcion/api/ecf").assertExists()
            }
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.FiscalReceived) }) {
                onNodeWithText("TECNOIMPORT SRL").assertExists()
                onNodeWithText("Por aprobar · 1").assertExists()
                onNodeWithText("Sin entrar").assertExists()
            }
            // Entrar mercancía: una factura sin el detalle de sus artículos (las de antes) lo dice y ofrece la compra a mano.
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.FiscalReceived); it.open(Screen.EcfGoods(id)) }) {
                onNodeWithText("Esta factura no trae el detalle de sus artículos").assertExists()
                onNodeWithText("Registrar como compra (con su NCF)").assertExists()
            }
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.FiscalReceivedDetail(id)) }) {
                onNodeWithText("Aprobar").assertExists()
                onNodeWithText("Rechazar").assertExists()
                onNodeWithText("Registrar como compra (con su NCF)").performClick(); settle()
                onNodeWithText("Nueva compra").assertExists()
                onNodeWithText("E310000004521").assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun entregaAlClienteEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph()
            val db = graph.repo.db
            val now = System.currentTimeMillis()
            // Una venta con su e-CF de crédito fiscal entregada, otra a un cliente que no es emisor electrónico y otra que no se pudo entregar.
            com.vitrinapos.net.RowCodec.upsert(graph.repo.driver, "sale", kotlinx.serialization.json.buildJsonObject {
                put("id", kotlinx.serialization.json.JsonPrimitive(1)); put("number", kotlinx.serialization.json.JsonPrimitive(123))
                put("clientName", kotlinx.serialization.json.JsonPrimitive("Ferretería La Esquina SRL")); put("total", kotlinx.serialization.json.JsonPrimitive(1298000))
                put("status", kotlinx.serialization.json.JsonPrimitive("OK")); put("createdAt", kotlinx.serialization.json.JsonPrimitive(now))
                put("paymentMethod", kotlinx.serialization.json.JsonPrimitive("Efectivo")); put("branchId", kotlinx.serialization.json.JsonPrimitive(1))
            })
            fun doc(saleId: Long?, encf: String, rnc: String, state: String, note: String) {
                db.fiscalQueries.insertDoc(saleId, 31, encf, com.vitrinapos.data.EcfStatus.ACCEPTED, "<ECF/>", "", "Ab3xY9", now, 1298000, rnc, "CLIENTE SRL", "", "eq", "TEST", now, now)
                val id = db.fiscalQueries.docByEncf(encf).executeAsOne().id
                db.fiscalQueries.setDelivery(state, note, now, "", 1, id)
            }
            doc(1, "E310000000045", "131880600", "DELIVERED", "")
            doc(null, "E310000000047", "131000000", "NOT_ELECTRONIC", "")
            doc(null, "E310000000048", "131880600", "ERROR", "No se pudo entregar: el servicio del cliente no responde")
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.FiscalDocs) }) {
                onNode(hasText("Entregada al cliente", substring = true)).assertExists()
                onNodeWithText("El cliente no es emisor electrónico: dale el ticket o el PDF").assertExists()
                onNodeWithText("No se pudo entregar: el servicio del cliente no responde").assertExists()
                onNodeWithText("Reintentar").assertExists()
            }
            run(graph, phone = phone, { it.selectTab(Screen.More); it.open(Screen.SaleDetail(1)) }) {
                onNodeWithText("Entrega al cliente").assertExists()
                onNode(hasText("Entregada a su servicio de recepción", substring = true)).assertExists()
                onNodeWithText("Su acuse de recibo: recibida (firma válida)").assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun temaEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph()
            var state: AppState? = null
            run(graph, phone = phone, { state = it; it.selectTab(if (phone) Screen.More else Screen.Home) }) {
                // En la computadora está al pie de la barra lateral; en el celular, en Más.
                onNode(hasClickAction() and hasText("Oscuro")).performClick()
                settleUntil { state!!.repo.metaGet("s.themeMode") == "DARK" && com.vitrinapos.ui.theme.ThemeState.dark }
                assertTrue(state!!.repo.metaGet("s.themeMode") == "DARK" && com.vitrinapos.ui.theme.ThemeState.dark, "pasa a oscuro")
                onNode(hasClickAction() and hasText("Claro")).performClick()
                settleUntil { state!!.repo.metaGet("s.themeMode") == "LIGHT" && !com.vitrinapos.ui.theme.ThemeState.dark }
                assertTrue(state!!.repo.metaGet("s.themeMode") == "LIGHT" && !com.vitrinapos.ui.theme.ThemeState.dark, "pasa a claro")
                onNode(hasClickAction() and hasText("Sistema")).performClick()
                settleUntil { state!!.repo.metaGet("s.themeMode") == "SYSTEM" }
                assertTrue(state!!.repo.metaGet("s.themeMode") == "SYSTEM")
            }
            graph.repo.close()
        }
    }

    /** Un equipo que trabaja solo, con productos de ejemplo, la caja abierta y una venta hecha (2.6). */
    private fun soloGraph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("paridad-solo").toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
                com.vitrinapos.data.SampleData.load(this@apply)
                openCashSession(0)
                val products = db.productQueries.selectActive().executeAsList()
                recordSale(products.take(2).map { com.vitrinapos.data.CartLine.of(it, 1.0) }, null, 0, com.vitrinapos.data.PaymentMethods.CASH, 1_000_000, null)
            }
            close()
        }
        return AppGraph(p)
    }

    @Test
    fun ventaCompartirYVisorEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = soloGraph()
            val saleId = graph.repo.db.saleQueries.selectRecent(1).executeAsList().first().id
            var state: AppState? = null
            run(graph, phone = phone, { state = it; it.open(Screen.SaleDetail(saleId)) }) {
                // Los botones de la venta en una sola fila (ícono y nombre), iguales en los dos.
                listOf("Imprimir", "Compartir", "Devolver", "Anular").forEach { onNode(hasClickAction() and hasText(it)).assertExists() }
                onNode(hasClickAction() and hasText("Compartir")).performClick(); settle()
                listOf("Factura en PDF (A4)", "Texto por WhatsApp").forEach { onNodeWithText(it).assertExists() }
                onNodeWithText("como imagen", substring = true).assertExists()
                onNodeWithText("Factura en PDF (A4)").performClick()
                // El PDF se arma fuera de la pantalla: se espera de verdad, avanzando el reloj de la prueba.
                for (i in 0 until 200) { if (state!!.stack.lastOrNull() is Screen.PdfViewer) break; mainClock.advanceTimeBy(100); Thread.sleep(50) }
                assertTrue(state!!.stack.lastOrNull() is Screen.PdfViewer, "se abre el visor")
                settle()
                // El visor de PDF: acercar, alejar, la hoja en la que se está, y Compartir, Imprimir y Guardar.
                listOf("Compartir", "Imprimir", "Guardar").forEach { onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty().let { ok -> assertTrue(ok, "$it en el visor") } }
                onNode(hasContentDescription("Acercar")).assertExists()
                onNode(hasContentDescription("Alejar")).assertExists()
                onNodeWithText("Pág. 1 / 1", substring = true).assertExists()
            }
            graph.repo.close()
        }
    }

    @Test
    fun venderEnListaEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = soloGraph()
            var state: AppState? = null
            run(graph, phone = phone, { state = it; it.selectTab(Screen.Pos) }) {
                onNode(hasContentDescription("Ver en lista")).performClick(); settleUntil { state!!.repo.metaGet("s.posView") == "LIST" }
                assertTrue(state!!.repo.metaGet("s.posView") == "LIST", "pasa a lista")
                onNode(hasContentDescription("Ver en cuadrícula")).performClick(); settleUntil { state!!.repo.metaGet("s.posView") == "GRID" }
                assertTrue(state!!.repo.metaGet("s.posView") == "GRID", "vuelve a cuadrícula")
            }
            graph.repo.close()
        }
    }

    @Test
    fun cambiarDeNegocioEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = cloudGraph()
            var state: AppState? = null
            // En el celular está en Más; en la computadora, en el menú del usuario (junto a "Cerrar sesión de la cuenta").
            run(graph, phone = phone, { state = it; it.selectTab(if (phone) Screen.More else Screen.Home) }) {
                if (!phone) openDesktopMenu()
                onNode(hasClickAction() and hasText("Cambiar de negocio")).performClick(); settle()
                assertTrue(state!!.askSwitchBusiness)
                onNodeWithText("Contraseña de la cuenta").assertExists()
                assertTrue(onAllNodesWithText("dueno@tienda.com", substring = true).fetchSemanticsNodes().isNotEmpty())
            }
            graph.repo.close()
        }
    }

    @Test
    fun entrarConLaCuentaDesdeLosPinEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = soloGraph()
            var state: AppState? = null
            run(graph, phone = phone, { state = it; it.repo.currentUser.value = null }) {
                onNodeWithText("¿Quién va a usar la app?").assertExists()
                onNode(hasClickAction() and hasText("Entrar con la cuenta de un negocio")).performClick(); settle()
                assertTrue(state!!.cloudEntry == com.vitrinapos.ui.screens.CloudMode.LOGIN)
            }
            graph.repo.close()
        }
    }

    @Test
    fun disenoDelTicketEnLosDos() {
        for (phone in listOf(true, false)) {
            val graph = soloGraph()
            run(graph, phone = phone, { it.open(Screen.SettingsSection("impresora")) }) {
                onNodeWithText("Diseño del ticket").assertExists()
                // El elegido y "Cambiar diseño" (la galería con los 10).
                onNodeWithText("2. Ordenado").assertExists()
                onNode(hasClickAction() and hasText("Cambiar diseño")).assertExists()
                onNodeWithText("Logo en el ticket").assertExists()
                onNodeWithText("Código de barras de la venta").assertExists()
            }
            graph.repo.close()
        }
    }
}
