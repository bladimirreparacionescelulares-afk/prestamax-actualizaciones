package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BankReconcile
import com.vitrinapos.data.Banks
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.WeighInfo
import com.vitrinapos.net.PublicPlan
import com.vitrinapos.net.PublicPlans
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.BankReconScreen
import com.vitrinapos.ui.screens.BanksScreen
import com.vitrinapos.ui.screens.CashFromBankDialog
import com.vitrinapos.ui.screens.CashScreen
import com.vitrinapos.ui.screens.CloudAccountScreen
import com.vitrinapos.ui.screens.CloudMode
import com.vitrinapos.ui.screens.DepositCashDialog
import com.vitrinapos.ui.screens.LoadedStatement
import com.vitrinapos.ui.screens.PayPayableDialog
import com.vitrinapos.ui.screens.PayablesScreen
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test

/**
 * Las capturas de la Guía de uso (/guia), con la app de verdad y un colmado de ejemplo. Quedan ya reducidas (WebP) en
 * la carpeta de la guía. Solo corre con -Dguia=CARPETA:
 *   ./gradlew :composeApp:desktopTest --tests '*GuiaShots*' -Dguia=$PWD/server/src/main/resources/guia/capturas
 * El nombre de cada captura es el que usa la sección: ![texto](nombre). Las que terminan en -celular salen angostas.
 */
class GuiaShots {
    private lateinit var dir: File

    /**
     * Pinta la pantalla de [w] x [h] (en dp) y la guarda en WebP: celular a 1.5x (618 px de ancho) y computadora a
     * 1.25x. [crop] = la parte de arriba a abajo (en dp) que se guarda, si no es toda.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, crop: IntRange? = null, frames: Int = 45, content: @Composable () -> Unit) {
        val d = if (name.endsWith("-celular")) 1.5f else 1.25f
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(frames) { sc.render(t); t += 50_000_000L; Thread.sleep(35) }
            var img = sc.render(t)
            if (crop != null) {
                val top = (crop.first * d).toInt(); val height = ((crop.last - crop.first) * d).toInt()
                val surface = Surface.makeRasterN32Premul(img.width, height)
                surface.canvas.drawImageRect(img, Rect.makeXYWH(0f, top.toFloat(), img.width.toFloat(), height.toFloat()), Rect.makeWH(img.width.toFloat(), height.toFloat()))
                img = surface.makeImageSnapshot()
            }
            save(img, name)
        }
    }

    private fun save(img: Image, name: String) {
        listOf("webp", "png", "jpg").forEach { File(dir, "$name.$it").delete() }
        val webp = img.encodeToData(EncodedImageFormat.WEBP, 80)
        if (webp != null) File(dir, "$name.webp").writeBytes(webp.bytes)
        else File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        println("Guía: $name (${File(dir, "$name.webp").takeIf { it.exists() }?.length() ?: File(dir, "$name.png").length()} bytes)")
    }

    /** La app completa (con su menú), ya con un usuario adentro. */
    private fun shoot(g: AppGraph, name: String, w: Int, h: Int, crop: IntRange? = null, frames: Int = 45, setup: (AppState) -> Unit) = scene(name, w, h, crop, frames) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }; setup(app) }
    }

    /** Una pantalla suelta (con su ventana encima). */
    private fun bare(g: AppGraph, name: String, w: Int, h: Int, content: @Composable () -> Unit) = scene(name, w, h) {
        val scope = rememberCoroutineScope()
        val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } } }
        VitrinaTheme(dark = false) {
            CompositionLocalProvider(LocalAppState provides app) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test
    fun capturas() {
        dir = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() } ?: return
        // -Dguia.solo=pantalla: solo las de una sección (así no cambian las demás capturas).
        when (System.getProperty("guia.solo")) {
            "pantalla" -> pantalla()
            "caja" -> caja()
            "areas" -> areas()
            "rrhh" -> rrhh()
            "parte6" -> parte6()
            "parte10" -> parte10()
            else -> { crearLaCuenta(); negocio(); bascula(); pantalla(); caja(); areas(); rrhh(); parte6(); parte10() }
        }
    }

    /** 2.10: vender y cobrar en caja en una ferretería (el vendedor, la caja y la configuración). */
    private fun caja() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-caja").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val me = repo.deviceId
        lateinit var lines: List<CartLine>
        lateinit var juan: com.vitrinapos.db.Client
        var sent = 0L
        runBlocking {
            repo.saveSettings(BusinessType.HARDWARE.apply(repo.settings.value.copy(businessName = "Ferretería Los Pinos", onboarded = true, currencySymbol = "RD$",
                taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false, ordersOn = true, orderExpiry = 120, orderDispatch = true)))
            repo.metaPut("deviceName", "Caja 1")
            repo.saveUser(null, "Ana", "1111", Roles.ADMIN, true)
            val luis = repo.saveUser(null, "Luis", "2222", Roles.SELLER, true)
            val carla = repo.saveUser(null, "Carla", "3333", Roles.SELLER, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
            suspend fun p(name: String, code: String, price: Long, stock: Double = 40.0) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 6 / 10, price, stock, 2.0, "und", true, true, null, "")))!!
            val taladro = p("Taladro DeWalt 20 V", "TAL-20", 895_000, 6.0)
            val brocas = p("Brocas para concreto (5)", "BRO-05", 45_000)
            val tarugos = p("Tarugos 1/4 (100)", "TAR-14", 18_000)
            val cemento = p("Cemento gris Titán", "CEM-42", 64_000, 200.0)
            val varillas = p("Varillas 3/8", "VAR-38", 35_000, 500.0)
            juan = repo.clientById(repo.saveClient(null, "Juan Méndez", "8095550147", "", "131000002", "", ""))!!
            val lara = repo.clientById(repo.saveClient(null, "Constructora Lara", "8095550199", "", "101000123", "", ""))!!
            lines = listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 1.0))
            fun order(l: List<CartLine>, client: com.vitrinapos.db.Client?, seller: Long, name: String, mins: Int, note: String = "", callName: String = "") =
                repo.applyLocal(Op.CreateOrder(java.util.UUID.randomUUID().toString(), l, client?.id, client?.name ?: "Consumidor final", client?.docId.orEmpty(), note, 0, null,
                    seller, name, "celular", Time.now() - mins * 60_000L, callName = callName))
            order(listOf(CartLine.of(tarugos, 1.0)), null, carla, "Carla", 116, callName = "María Pérez")
            order(listOf(CartLine.of(cemento, 20.0), CartLine.of(varillas, 40.0)), lara, luis, "Luis", 38, callName = "Ingeniero Ramírez")
            order(listOf(CartLine.of(cemento, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 3.0)), null, carla, "Carla", 9, callName = "Juan Martínez")
            sent = order(lines, juan, luis, "Luis", 2, "Lleva factura con RNC").let { it.jsonPrimitive.content.toLong() }
            // updateSettings parte de lo guardado en la base (repo.settings.value puede ir atrasado justo después de guardar).
            repo.updateSettings { it.copy(orderStations = com.vitrinapos.data.Orders.encodeStations(listOf(
                com.vitrinapos.data.OrderStation("celular-luis", "Celular de Luis", "Mostrador", sells = true, charges = false),
                com.vitrinapos.data.OrderStation("tableta-2", "Tableta pasillo 2", "Pasillo", sells = true, charges = false),
                com.vitrinapos.data.OrderStation(me, "Caja 1", "Computadora", sells = true, charges = true),
                com.vitrinapos.data.OrderStation("almacen", "Almacén", "Tableta", sells = false, charges = false, delivers = true),
            ))) }
        }
        fun app(name: String, w: Int, h: Int, user: String, crop: IntRange? = null, setup: (AppState) -> Unit) = scene(name, w, h, crop) {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == user }; setup(a) }
        }
        // Con la cuenta en la nube, como la mayoría de los negocios ("Llamar el pedido en la TV" funciona por la nube).
        repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
        app("caja-config-celular", 412, 880, "Ana", 0..770) { it.selectTab(Screen.Home); it.open(Screen.OrderSettings) }
        repo.metaPut("role", com.vitrinapos.data.NetRole.SOLO)
        app("caja-cobrar-pc", 1280, 800, "Ana") { it.selectTab(Screen.OrdersToCharge) }
        // El celular del vendedor: este equipo solo vende.
        runBlocking {
            repo.updateSettings { cur -> cur.copy(orderStations = com.vitrinapos.data.Orders.encodeStations(com.vitrinapos.data.Orders.stations(cur)
                .map { if (it.id == me) it.copy(charges = false) else it })) }
        }
        // Consumidor final: el vendedor escribe "¿A nombre de quién?".
        app("caja-vendedor-celular", 412, 880, "Luis", 0..760) { a ->
            a.cart.addAll(lines); a.setCartCallName("Pedro Gómez"); a.cartNote = "Lleva factura con RNC"
            a.selectTab(Screen.Pos); a.open(Screen.OrderNew)
        }
        // "Pedido enviado": el número y el nombre grandes.
        val uid = runBlocking { repo.orderById(sent)!!.uid }
        app("caja-enviado-celular", 412, 880, "Luis", 0..560) { a -> a.selectTab(Screen.Pos); a.open(Screen.OrderSent(uid)) }
        repo.close()
    }

    /** 8.1 a 8.3: Recursos Humanos (los empleados de Repuestos Sánchez, la ficha, permisos y vacaciones, el préstamo y el volante). */
    private fun rrhh() {
        val x = HrShots.sample()
        val g = x.g
        shoot(g, "rrhh-empleados-pc", 1280, 760, 0..620) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 0; it.open(Screen.Employees) }
        shoot(g, "rrhh-nuevo-celular", 412, 1180, 0..1120) {
            com.vitrinapos.ui.screens.HrPreview.prefill = com.vitrinapos.data.EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "", "Delivery",
                g.repo.areas.value.firstOrNull()?.id, Time.startOfDay(LocalDate(2026, 4, 2)), emergencyName = "Rosa", emergencyPhone = "829-555-0101",
                pay = com.vitrinapos.data.EmployeePay(1_800_000, 0.0, com.vitrinapos.data.Bonus.FORTNIGHTLY, com.vitrinapos.data.Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano"))
            it.open(Screen.EmployeeForm())
        }
        shoot(g, "rrhh-ficha-celular", 412, 1240, 0..1120) { it.open(Screen.EmployeeFile(x.carla)) }
        shoot(g, "rrhh-permisos-pc", 1280, 760, 0..640) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 2; it.open(Screen.Employees) }
        shoot(g, "rrhh-prestamo-celular", 412, 1000) { com.vitrinapos.ui.screens.HrPreview.dialog = "prestamo"; com.vitrinapos.ui.screens.HrPreview.amount = "9000"; it.open(Screen.EmployeeFile(x.carla)) }
        shoot(g, "rrhh-volante-celular", 412, 1000) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 4; com.vitrinapos.ui.screens.PayrollPreview.openUser = x.carla; it.open(Screen.Employees) }
        g.repo.close()
    }

    /**
     * 6 · Facturación electrónica: Repuestos Sánchez SRL, ya autorizado y en producción, con el certificado en la nube.
     * Los comprobantes se ponen directo en la base (sin certificado de verdad no se puede firmar): aceptados, en proceso,
     * por enviar, uno rechazado, la nota de crédito, el E41 con retenciones, los E43 y una factura recibida de un suplidor.
     */
    private fun parte6() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-ecf").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val q = repo.db.fiscalQueries
        val now = Time.now()
        val hour = 3_600_000L
        val today = Time.local(now).date
        // El mes que se declara (en los primeros 20 días, Reportes para la DGII abre el mes pasado).
        val month = if (today.dayOfMonth <= 20) LocalDate(today.year, today.monthNumber, 1).minus(DatePeriod(months = 1)) else LocalDate(today.year, today.monthNumber, 1)
        fun inMonth(d: Int, h: Int = 11) = Time.startOfDay(LocalDate(month.year, month.monthNumber, d)) + h * hour
        fun dmy(d: Int) = "%02d-%02d-%d".format(d, month.monthNumber, month.year)
        // RNC con su dígito verificador correcto (la caja los revisa).
        fun rnc(base: String) = (0..9).map { "$base$it" }.first { com.vitrinapos.fiscal.TaxId.check(it).valid }
        val taller = rnc("13188060")
        val cibao = rnc("13045218")
        lateinit var lines: List<CartLine>
        lateinit var tallerClient: com.vitrinapos.db.Client
        var saleTaller = 0L
        var rid = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Repuestos Sánchez", onboarded = true, currencySymbol = "RD$", taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true,
                requireCash = false, modTaller = false, modImei = false, modVariants = false, address = "Av. Estrella Sadhalá #45, Santiago", phone = "809-555-0188",
                taxId = "101010632", fiscalEnv = "PROD",
            ))
            repo.metaPut("deviceName", "Caja 1")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            suspend fun p(name: String, code: String, price: Long) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 6 / 10, price, 40.0, 4.0, "und", true, true, null, "")))!!
            val bateria = p("Batería 12 V 55 Ah", "BAT-55", 650_000)
            val aceite = p("Aceite 20W-50 (cuarto)", "ACE-2050", 45_000)
            val filtro = p("Filtro de aceite Toyota", "FIL-TOY", 38_000)
            val pastillas = p("Pastillas de freno Corolla", "PAS-COR", 185_000)
            val bujias = p("Bujías NGK (4)", "BUJ-NGK", 120_000)
            tallerClient = repo.clientById(repo.saveClient(null, "Taller Centro SRL", "809-555-0170", "", taller, "Calle del Sol 18, Santiago", ""))!!
            lines = listOf(CartLine.of(pastillas, 2.0), CartLine.of(aceite, 4.0), CartLine.of(filtro, 1.0))
            val dev = repo.deviceId
            // Ventas del mes que se declara (el ITBIS cobrado para el IT-1).
            listOf(5 to 4_850_000L, 12 to 6_320_000L, 19 to 5_210_000L, 26 to 7_400_000L).forEach { (d, total) ->
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(bateria, 1.0).copy(price = total)), null, "Consumidor final", 0, PaymentMethods.CASH, total, null, dev, null, "Bladimir Sánchez", inMonth(d)))
            }
            // Hoy: las ventas de los comprobantes.
            val s1 = repo.recordSale(listOf(CartLine.of(aceite, 2.0), CartLine.of(filtro, 1.0)), null, 0, PaymentMethods.CASH, 130_000, null)
            saleTaller = repo.recordSale(lines, tallerClient, 0, PaymentMethods.TRANSFER, 0, null)
            val s3 = repo.recordSale(listOf(CartLine.of(bateria, 1.0)), null, 0, PaymentMethods.CARD, 0, null)
            val s4 = repo.recordSale(listOf(CartLine.of(bujias, 1.0)), null, 0, PaymentMethods.CASH, 120_000, null)
            val s5 = repo.recordSale(listOf(CartLine.of(pastillas, 1.0)), tallerClient, 0, PaymentMethods.TRANSFER, 0, null)
            repo.saveFiscalRange(32, 1, 5000, null); repo.saveFiscalRange(31, 1, 1000, Time.addDays(now, 380)); repo.saveFiscalRange(34, 1, 500, null)
            repo.saveFiscalRange(33, 1, 200, Time.addDays(now, 380)); repo.saveFiscalRange(41, 1, 200, Time.addDays(now, 380)); repo.saveFiscalRange(43, 1, 500, Time.addDays(now, 380))

            fun doc(sale: Long?, type: Int, encf: String, status: String, total: Long, buyerRnc: String = "", buyer: String = "", at: Long = now, msg: String = "",
                    xml: String = "<ECF/>", ref: String = ""): Long {
                q.insertDoc(sale, type.toLong(), encf, status, xml, "", "Ab3xY9", at, total, buyerRnc, buyer, ref, dev, "PROD", at, at)
                val id = q.docByEncf(encf).executeAsOne().id
                if (msg.isNotBlank()) q.setDocStatus(status, "", msg, 0, null, at, id)
                return id
            }
            val ok = com.vitrinapos.data.EcfStatus.ACCEPTED
            suspend fun total(id: Long) = repo.saleById(id)!!.total
            doc(s1, 32, "E320000001523", ok, total(s1), at = now - 5 * hour)
            val t = doc(saleTaller, 31, "E310000000412", ok, total(saleTaller), taller, "TALLER CENTRO SRL", now - 4 * hour)
            q.setDelivery("DELIVERED", "", now - 4 * hour + 120_000, "", 1, t)
            q.setBuyerApproval("APPROVED", "", now - 2 * hour, "E310000000412")
            doc(s3, 32, "E320000001524", com.vitrinapos.data.EcfStatus.SENT, total(s3), at = now - 20 * 60_000L)
            doc(s4, 32, "E320000001525", com.vitrinapos.data.EcfStatus.SIGNED, total(s4), at = now - 3 * hour)
            doc(s5, 31, "E310000000411", com.vitrinapos.data.EcfStatus.REJECTED, total(s5), rnc("13000000"), "TALLER CENTRO", now - 6 * hour,
                "El RNC del comprador no es válido o no está activo en la DGII.")
            doc(null, 34, "E340000000031", ok, 118_000, at = now - 26 * hour, ref = "E320000001498")
            // El mes que se declara: un E41 con retenciones (servicio de una persona física) y dos gastos menores.
            val e41 = "<ECF><Encabezado><IdDoc><TipoeCF>41</TipoeCF><eNCF>E410000000007</eNCF></IdDoc><Totales><MontoGravadoTotal>8000.00</MontoGravadoTotal>" +
                "<TotalITBIS>1440.00</TotalITBIS><MontoTotal>9440.00</MontoTotal><TotalITBISRetenido>1440.00</TotalITBISRetenido><TotalISRRetencion>800.00</TotalISRRetencion></Totales>" +
                "<TablaFormasPago><FormaDePago><FormaPago>1</FormaPago><MontoPago>7200.00</MontoPago></FormaDePago></TablaFormasPago></Encabezado>" +
                "<DetallesItems><Item><NombreItem>Reparación del aire acondicionado del local</NombreItem><IndicadorBienoServicio>2</IndicadorBienoServicio>" +
                "<CantidadItem>1</CantidadItem><MontoItem>8000.00</MontoItem></Item></DetallesItems></ECF>"
            doc(null, 41, "E410000000007", ok, 944_000, rnc("0011234567"), "José Ramírez Peña", inMonth(14), xml = e41)
            val e43 = "<ECF><Encabezado><IdDoc><TipoeCF>43</TipoeCF></IdDoc></Encabezado></ECF>"
            doc(null, 43, "E430000000012", ok, 30_000, at = inMonth(9), xml = e43)
            doc(null, 43, "E430000000013", ok, 75_000, at = inMonth(21), xml = e43)
            // Una factura electrónica de un suplidor, confirmada con la DGII y por responder.
            val items = listOf("Pastillas de freno Corolla" to ("20.00" to "22000.00"), "Filtro de aceite Toyota" to ("30.00" to "6840.00"), "Bujías NGK (4)" to ("10.00" to "7200.00"))
            val xml = "<ECF><Encabezado><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000008841</eNCF></IdDoc><Emisor><RNCEmisor>$cibao</RNCEmisor>" +
                "<RazonSocialEmisor>AUTOPARTES DEL CIBAO SRL</RazonSocialEmisor><FechaEmision>${dmy(24)}</FechaEmision></Emisor><Comprador><RNCComprador>101010632</RNCComprador></Comprador>" +
                "<Totales><TotalITBIS>6490.80</TotalITBIS><MontoTotal>42530.80</MontoTotal></Totales><TablaFormasPago><FormaDePago><FormaPago>4</FormaPago><MontoPago>42530.80</MontoPago></FormaDePago></TablaFormasPago></Encabezado><DetallesItems>" +
                items.joinToString("") { (n, qa) -> "<Item><NombreItem>$n</NombreItem><IndicadorBienoServicio>1</IndicadorBienoServicio><CantidadItem>${qa.first}</CantidadItem><MontoItem>${qa.second}</MontoItem></Item>" } +
                "</DetallesItems></ECF>"
            repo.db.ecfReceivedQueries.insert(cibao, "AUTOPARTES DEL CIBAO SRL", "E310000008841", 31, dmy(24), 3_604_000, 649_080, 4_253_080, xml, inMonth(24, 15))
            rid = repo.db.ecfReceivedQueries.recent(5).executeAsList().first { it.encf == "E310000008841" }.id
            repo.db.ecfReceivedQueries.setCheck("OK", "", inMonth(24, 16), 1, rid)

            val cert = com.vitrinapos.data.CloudCert("BLADIMIR SANCHEZ ROSARIO", "03100456789", "Avansi S.R.L.", now - 40L * 86_400_000L, now + 325L * 86_400_000L, "f1", "Bladimir Sánchez", now - 40L * 86_400_000L)
            repo.updateSettings { it.copy(
                fiscalEnabled = true, fiscalEnv = "PROD", fiscalKind = "JURIDICA", fiscalRnc = "101010632", fiscalName = "REPUESTOS SANCHEZ SRL", fiscalTradeName = "Repuestos Sánchez",
                fiscalAddress = "Av. Estrella Sadhalá #45, Santiago", fiscalPhone = "809-555-0188", fiscalEmail = "facturas@repuestossanchez.do",
                fiscalSteps = "aprobacion,autorizado,declaracion,firmante,impresa,ofv,pruebas,revision,solicitud,url",
                fiscalCloudCert = cert.format(), fiscalCertOnClients = true,
                fiscalCertCopies = com.vitrinapos.data.CertCopy.format(listOf(com.vitrinapos.data.CertCopy(dev, "Caja 1", now), com.vitrinapos.data.CertCopy("eq_cel", "Celular de Bladimir", now))),
            ) }
        }
        // Con la cuenta en la nube, como la mayoría de los negocios: la nube firma y envía, y recibe las facturas de los suplidores.
        repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
        shoot(g, "ecf-panel-pc", 1280, 900) { it.selectTab(Screen.More); it.open(Screen.Fiscal) }
        shoot(g, "ecf-cobrar-celular", 412, 1300, 418..1270) { a ->
            a.clearCart(); a.cart.addAll(lines); a.cartClient = tallerClient; a.cartEcfType = 31
            a.selectTab(Screen.Pos); a.open(Screen.Checkout)
        }
        shoot(g, "ecf-venta-celular", 412, 1100) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.SalesHistory); a.open(Screen.SaleDetail(saleTaller)) }
        shoot(g, "ecf-comprobantes-pc", 1280, 860) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalDocs) }
        shoot(g, "ecf-recibida-celular", 412, 1100, 0..760) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived); a.open(Screen.FiscalReceivedDetail(rid)) }
        shoot(g, "dgii-reportes-pc", 1300, 860, 0..700) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.DgiiReports) }
        // El asistente de certificación, como lo ve un negocio que empieza (solo con los datos del negocio).
        runBlocking { repo.updateSettings { it.copy(fiscalSteps = "", fiscalEnabled = false, fiscalCloudCert = "", fiscalCertCopies = "") } }
        shoot(g, "ecf-certificacion-pc", 1280, 860) { a -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalDgii) }
        repo.close()
    }

    /**
     * 10 · Sin internet, copias y seguridad: un colmado que trabaja solo (respaldo, seguridad, el aviso de actualizar),
     * después como equipo principal de la red del local, y otro equipo en la nube sin internet.
     */
    private fun parte10() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-p10").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val day = 86_400_000L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", taxRate = 18.0,
                pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false,
                lockMinutes = 5, blindClose = true, cashDiffLimit = 20_000, approvalAmount = 300_000, returnMaxDays = 15,
                lastBackupAt = Time.now() - 3 * day - 5 * 3_600_000L,
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.saveUser(null, "Ana Pérez", "1357", Roles.SELLER, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            repo.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "7460170303012", null, null, 17_000, 24_500, 80.0, 5.0, "und", false, true, null, ""))
        }
        shoot(g, "respaldo-celular", 412, 760, 0..500) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("datos")) }
        shoot(g, "seguridad-celular", 412, 760, 0..470) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("seguridad")) }
        // El aviso de actualizar antes de la fecha (todavía se puede cobrar).
        val newer = com.vitrinapos.AppInfo.VERSION.split('.').let { "${it[0]}.${it[1].toInt() + 1}.0" }
        shoot(g, "actualizar-aviso-celular", 412, 860) { a ->
            a.minVersion = com.vitrinapos.net.MinVersionInfo(newer, Time.addDays(Time.startOfDay(), 6) + 12 * 3_600_000L, "Mejoras en la facturación electrónica y en la caja.", newer)
            a.minVersionNotice = true
            a.selectTab(Screen.Home)
        }
        // La computadora de la caja como equipo principal de la red del local (solo los modos: el código QR necesita una red de verdad).
        runCatching { g.becomeServer() }.onSuccess {
            shoot(g, "red-principal-pc", 1280, 900, 0..596) { it.selectTab(Screen.More); it.open(Screen.Network) }
        }.onFailure { println("Guía: no se pudo abrir el equipo principal (${it.message})") }
        g.becomeSolo()
        repo.close()

        // Un equipo en la nube que se quedó sin internet, con ventas esperando para enviarse.
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-p10-nube").toString())
        val p = DesktopPlatform()
        com.vitrinapos.data.Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                    taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false))
                saveUser(null, "Ana Pérez", "1357", Roles.ADMIN, true)
                listOf("Arroz Selecto 5 lb" to 24_500L, "Aceite Crisol 1 L" to 21_000L, "Refresco Coca-Cola 2 L" to 12_500L).forEach { (n, pr) ->
                    saveProduct(ProductDraft(null, n, "", null, null, pr * 7 / 10, pr, 80.0, 5.0, "und", false, true, null, ""))
                }
            }
            metaPut("deviceName", "Caja 1")
            metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
            metaPut("cloud.device", "eq_guia")
            metaPut("cloud.secret", com.vitrinapos.net.Crypto.hex(p.protect("secreto".toByteArray())))
            metaPut("cloud.url", "http://127.0.0.1:1")
            metaPut("cloud.email", "colmadolaesquina@gmail.com")
            metaPut("cloud.businessName", "Colmado La Esquina")
            close()
        }
        val g2 = AppGraph(p)
        val r2 = g2.repo
        r2.currentUser.value = r2.db.appUserQueries.selectAll().executeAsList().first()
        Thread.sleep(1500)
        runBlocking {
            val ps = r2.products.value
            listOf(2.0, 1.0, 3.0).forEachIndexed { i, qty ->
                runCatching { r2.recordSale(listOf(CartLine.of(ps[i], qty)), null, 0, PaymentMethods.CASH, 100_000, null) }
                    .onFailure { println("Guía: venta sin internet: ${it.message}") }
            }
        }
        shoot(g2, "sin-internet-pc", 1280, 800, 0..320, frames = 80) { it.selectTab(Screen.Home) }
        g2.becomeSolo()
        r2.close()
    }

    /** 1.8: áreas del negocio (el colmado y la ferretería de La Esquina, un solo RNC). */
    private fun areas() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-areas").toString())
        val g = AppGraph(DesktopPlatform())
        val x = AreasSample(g.repo).build()
        shoot(g, "areas-config-celular", 412, 1500, 0..1270) { it.selectTab(Screen.Home); it.open(Screen.Settings); it.open(Screen.AreaSettings) }
        x.device("Celular", "Dueño")
        shoot(g, "areas-vender-pc", 1280, 800) { a -> a.cart.addAll(listOf(CartLine.of(x.arroz, 1.0), CartLine.of(x.tubo, 3.0))); a.selectTab(Screen.Pos) }
        x.device("Caja 1", "Computadora · lado del colmado", x.colmado)
        shoot(g, "areas-inicio-pc", 1280, 800, 0..560) { it.selectTab(Screen.Home) }
        g.repo.close()
    }

    /** 2.9: la Pantalla para clientes de un colmado (tipo, diseño y tarjetas). */
    private fun pantalla() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-pantalla").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            val ids = listOf("Arroz Campo 5 lb" to 19_500L, "Pollo entero" to 9_500L, "Leche Rica 1 L" to 8_500L, "Aceite Crisol 32 oz" to 24_500L, "Fab 2 kg" to 29_900L, "Refresco 2 L" to 11_000L)
                .map { (n, p) -> repo.saveProduct(ProductDraft(null, n, "", null, null, p * 7 / 10, p, 50.0, 5.0, "und", false, true, null, "")) }
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", phone = "809-555-0123",
                modTaller = false, modImei = false, modVariants = false, tvTemplate = 3, tvOfferIds = ids.joinToString(","),
                tvServices = "Hielo en funda=6000\nGas propano (libra)=14500\nAgua 5 galones=9000",
                tvExtra = com.vitrinapos.data.CustomerTv.formatExtra(com.vitrinapos.data.CustomerTv.Extra(payNote = "Fiamos a clientes de la casa",
                    recharges = "Recargas Claro · Altice · Viva\nPago de luz y agua", deliveryTitle = "Gratis", deliveryNote = "desde RD$ 500")),
            ))
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        }
        shoot(g, "pantalla-tarjetas-celular", 412, 1400, 0..1145) { it.selectTab(Screen.More); it.open(Screen.PharmaTv) }
        repo.close()
    }

    /** 1.1: crear la cuenta (contra una nube de prueba que da los planes). */
    private fun crearLaCuenta() {
        val offer = PublicPlans(14, listOf(
            PublicPlan("esencial", "Esencial", "Para empezar: vender, cobrar e imprimir etiquetas en un equipo.", 99_000, 990_000, 1, 2, 1, listOf("ventas", "etiquetas")),
            PublicPlan("negocio", "Negocio", "Tienda con inventario, cotizaciones y variantes, en varios equipos.", 169_000, 1_690_000, 3, 6, 2,
                listOf("ventas", "etiquetas", "inventario", "cotizaciones", "variantes", "actividad", "multiequipo")),
            PublicPlan("pro", "Pro", "Todo: taller, IMEI, facturación electrónica y sucursales sin límite.", 299_000, 2_990_000, 10, 0, 0,
                listOf("ventas", "etiquetas", "inventario", "cotizaciones", "variantes", "actividad", "multiequipo", "imei", "taller", "facturacion")),
        ))
        val body = Json.encodeToString(PublicPlans.serializer(), offer).toByteArray()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/planes") { ex -> ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
            start()
        }
        System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${http.address.port}")
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-cuenta").toString())
        val graph = AppGraph(DesktopPlatform())
        fun signup(name: String, w: Int, h: Int, step: Int) = scene(name, w, h) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(graph, scope) }
            VitrinaTheme(dark = false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        CloudAccountScreen(CloudMode.SIGNUP, initialType = BusinessType.COLMADO, initialBusiness = "Colmado La Esquina", initialStep = step) {}
                    }
                }
            }
        }
        signup("cuenta-negocio-celular", 412, 860, 0)
        signup("cuenta-plan-pc", 1280, 800, 1)
        http.stop(0); graph.repo.close()
        System.clearProperty("vitrina.cloudUrl")
    }

    /** Un colmado con su caja, bancos, ventas de varios meses, báscula y tarjetas de regalo. */
    private fun negocio() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-colmado").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var popular = 0L
        var cards = 0L
        var payable = 0L
        var ana = 0L
        var carmen = 0L
        var saleId = 0L
        var quoteId = 0L
        var statement: LoadedStatement? = null
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false,
                address = "Calle Duarte 12, Santiago", phone = "809-555-0123", taxId = "131-45678-9",
                printerId = "guia-pos80", printerName = "POS-80 (USB)", paperWidthMm = 80, autoPrint = true, openDrawer = true,
                ticketFooter = "¡Gracias por su compra!", modQuotes = true, modLabels = true, maxDiscountPct = 10,
                scaleOn = true, scalePrefixes = "20,21", modTaller = false, modImei = false, modVariants = false,
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            ana = repo.saveUser(null, "Ana Pérez", "1357", Roles.SELLER, true)
            repo.setUserPermissions(ana, Permissions.defaults(Roles.SELLER) + Permission.SELL_CREDIT)
            repo.saveUser(null, "Luis Gómez", "8642", Roles.SELLER, true)

            popular = repo.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 45_000_000, true, true)
            repo.saveBankAccount(null, Banks.BANK, "Banreservas", Banks.SAVINGS, "0012", 6_120_000, true, false)

            suspend fun p(name: String, code: String, price: Long, rate: Double, unit: String = "und", scale: String? = null) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 7 / 10, price, 120.0, 5.0, unit, rate > 0, true, null, "",
                    scale = scale?.let { ScaleInfo(it, 7) }, taxRate = rate)))!!
            val arroz = p("Arroz Selecto 5 lb", "7460170303012", 24_500, 0.0)
            val habichuelas = p("Habichuelas rojas La Famosa", "7460170311208", 6_500, 0.0)
            val aceite = p("Aceite Crisol 1 L", "7460170320019", 21_000, 16.0)
            val cafe = p("Café Santo Domingo 1 lb", "7460170330018", 32_000, 16.0)
            val refresco = p("Refresco Coca-Cola 2 L", "7501055300075", 12_500, 18.0)
            val cerveza = p("Cerveza Presidente grande", "7460170340017", 17_500, 18.0)
            p("Pan sobao", "PAN-01", 1_000, 0.0)
            p("Huevos (unidad)", "HUE-01", 900, 0.0)
            p("Salami Induveca", "", 32_000, 18.0, "lb", "01236")
            p("Queso de freír", "", 21_000, 18.0, "lb", "01235")
            val dev = repo.deviceId

            // Meses anteriores (para el flujo de dinero).
            val today = Time.local(Time.now()).date
            val inMonth = listOf(41_200_000L, 44_800_000L, 39_900_000L, 47_300_000L, 52_100_000L)
            val outMonth = listOf(33_000_000L, 35_400_000L, 37_900_000L, 34_200_000L, 38_600_000L)
            for (back in 5 downTo 1) {
                val first = LocalDate(today.year, today.monthNumber, 1).minus(DatePeriod(months = back))
                val at = Time.startOfDay(first) + 10L * 86_400_000L + 11 * 3_600_000L
                val sold = inMonth[5 - back]
                repo.applyLocal(Op.RecordSale(listOf(CartLine.of(arroz, 1.0).copy(price = sold)), null, "Consumidor final", 0, PaymentMethods.CASH, sold, null, dev, null, "Ana", at))
                val out = outMonth[5 - back]
                repo.db.payableQueries.insert(Payables.PURCHASE, null, "Distribuidora Caribe", "Compra", "", null, null, out * 7 / 10, 0, at, "", "", "Ana", at, at)
                val pid = repo.db.payableQueries.lastId().executeAsOne()
                repo.db.payableQueries.insertPayment(pid, out * 7 / 10, PaymentMethods.TRANSFER, "", "Ana", dev, at)
                repo.db.payableQueries.setBalance(0, Payables.PAID, at, pid)
                repo.bankEntry(popular, out / 10, "Alquiler del local", "Alquiler", at = at)
            }

            // Hoy: la caja con su efectivo, sus movimientos y las ventas del día.
            repo.openCashSession(300_000)
            repo.cashMove(CashMoveType.IN, 200_000, "Cambio para la caja")
            repo.cashMove(CashMoveType.EXPENSE, 15_000, "Mensajería", category = "Mensajería")
            saleId = repo.recordSale(listOf(CartLine.of(arroz, 2.0), CartLine.of(aceite, 1.0), CartLine.of(refresco, 1.0)), null, 0, PaymentMethods.CASH, 100_000, null)
            repo.recordSale(listOf(CartLine.of(cerveza, 6.0)), null, 0, PaymentMethods.CASH, 110_000, null)
            repo.recordSale(listOf(CartLine.of(cafe, 2.0), CartLine.of(habichuelas, 4.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 90_000, accountId = popular, ref = "778812")))
            repo.recordSale(listOf(CartLine.of(arroz, 4.0), CartLine.of(aceite, 2.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 140_000, accountId = popular, ref = "556120")))
            repo.recordSale(listOf(CartLine.of(refresco, 2.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 25_000, accountId = popular)))
            repo.recordSale(listOf(CartLine.of(cerveza, 2.0), CartLine.of(refresco, 1.0)), null, 0, PaymentMethods.CASH, 0, null,
                pays = listOf(PayPart(PaymentMethods.CASH, 27_500, received = 30_000), PayPart(PaymentMethods.TRANSFER, 20_000, accountId = popular, ref = "901233")))
            // Tarjetas: un depósito ya registrado y cobros por depositar.
            repeat(3) { repo.recordSale(listOf(CartLine.of(arroz, 10.0)), null, 0, PaymentMethods.CARD, 0, null) }
            cards = repo.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }.id
            repo.settleCards(cards, popular, repo.unsettledCards(cards), 3.5, Banks.settle(735_000, 3.5, 0, arrived = 709_800), "Azul", "LQ-1207")
            listOf(1.0, 3.0, 2.0, 5.0).forEach { q -> repo.recordSale(listOf(CartLine.of(cafe, q)), null, 0, PaymentMethods.CARD, 0, null) }
            repo.depositCash(popular, 200_000, "00451")
            // Clientes: doña Carmen tiene crédito.
            carmen = repo.saveClient(null, "Carmen Rosario", "809-555-0199", "", "", "Calle 5 #8", "")
            repo.applyLocal(Op.SaveClient(carmen, "Carmen Rosario", "809-555-0199", "", "", "Calle 5 #8", "", creditLimit = 1_000_000))
            repo.recordSale(listOf(CartLine.of(arroz, 4.0), CartLine.of(habichuelas, 6.0)), repo.clientById(carmen), 0, PaymentMethods.CREDIT, 0, null)
            // Una factura del suplidor por pagar y la luz pagada desde el banco.
            payable = repo.savePayable(null, Payables.OTHER, null, "Distribuidora Caribe", "Factura B0100004512", "B0100004512", 1_850_000,
                Time.startOfDay(LocalDate(today.year, today.monthNumber, 15)), "", "")
            val luz = repo.savePayable(null, Payables.EXPENSE, null, "Edenorte", "Luz de este mes", "", 680_000, null, "", "")
            repo.payPayable(luz, 680_000, PaymentMethods.TRANSFER, bank = com.vitrinapos.data.PayFrom(popular, Banks.FORM_TRANSFER, "TRF-77120"))
            // Una cotización para una fiesta.
            val colegio = repo.saveClient(null, "Colegio San José", "809-555-0144", "", "", "", "")
            quoteId = repo.saveQuote(null, repo.clientById(colegio), "Colegio San José",
                listOf(CartLine.of(refresco, 24.0), CartLine.of(habichuelas, 10.0), CartLine.of(arroz, 6.0)), 0, 15, "", QuoteStatus.SENT)
            // Tarjetas de regalo.
            fun exp(days: Int) = Time.addDays(Time.startOfDay(), days) + 86_399_000L
            val nav = repo.createGiftBatch("Navidad 2026", GiftCards.AMOUNT, 100_000, null, 100_000, true, 30, exp(90), "nav", "Feliz Navidad", "¡Feliz Navidad!", null)
            repo.createGiftBatch("Clientes fieles", GiftCards.AMOUNT, 50_000, null, 0, false, 20, exp(45), "eleg", "Gracias por preferirnos", "", null)
            repo.giftCardsOfBatch(nav).take(8).forEach { repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(it.code)!!)), null, 0, PaymentMethods.CASH, 100_000, null) }

            // El estado de cuenta del Popular (CSV), con un cargo que Vitrina no tiene y una transferencia que no aparece.
            fun dmy(d: LocalDate) = "%02d/%02d/%d".format(d.dayOfMonth, d.monthNumber, d.year)
            val until = Time.addDays(Time.startOfDay(), 1)
            val closing = repo.balanceAt(popular, until) - 25_000 - 15_000
            val csv = "Fecha,Descripción,Referencia,Débito,Crédito,Balance\n" +
                "${dmy(today)},DEP EFECTIVO 00451,00451,,\"2,000.00\",\n" +
                "${dmy(today)},TRF 778812 JOSE MARTINEZ,778812,,\"900.00\",\n" +
                "${dmy(today)},TRF 556120 MARIA PENA,556120,,\"1,400.00\",\n" +
                "${dmy(today)},TRF 901233,901233,,\"200.00\",\n" +
                "${dmy(today)},PAGO EDENORTE TRF-77120,TRF-77120,\"6,800.00\",,\n" +
                "${dmy(today)},DEPOSITO AZUL LQ-1207,LQ-1207,,\"7,098.00\",\n" +
                "${dmy(today)},CARGO MANEJO CUENTA,,150.00,,\"${"%,.2f".format(java.util.Locale.US, closing / 100.0)}\"\n"
            val rows = Sheets.read("estado-popular.csv", csv.toByteArray())
            statement = LoadedStatement("estado-popular-diciembre.csv", rows, BankReconcile.read(rows))
        }
        val ps = repo.products.value
        fun cart(app: AppState) {
            app.clearCart()
            app.cart += CartLine.of(ps.first { it.code == "7460170303012" }, 2.0)
            app.cart += CartLine.of(ps.first { it.code == "7460170320019" }, 1.0)
            app.cart += CartLine.of(ps.first { it.code == "7501055300075" }, 3.0)
            app.cart += CartLine.of(ps.first { it.code == "PAN-01" }, 10.0)
        }
        val p = runBlocking { repo.payable(payable)!! }
        val carmenClient = runBlocking { repo.clientById(carmen) }

        // ---- 1 · Primeros pasos ----
        scene("quien-usa-pc", 1280, 760) { App(g) { app -> app.repo.currentUser.value = null } }
        shoot(g, "usuarios-pc", 1280, 760) { it.selectTab(Screen.More); it.open(Screen.Users) }
        shoot(g, "permisos-celular", 412, 3200, 1870..2460) { it.selectTab(Screen.More); it.open(Screen.Users); it.open(Screen.UserDetail(ana)) }
        shoot(g, "config-impuestos-celular", 412, 620, 0..250) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("impuestos")) }
        shoot(g, "config-impresora-celular", 412, 1150, 0..880) { it.selectTab(Screen.More); it.open(Screen.Settings); it.open(Screen.SettingsSection("impresora")) }
        // ---- 2 · Vender y cobrar ----
        shoot(g, "vender-pc", 1280, 760) { cart(it); it.selectTab(Screen.Pos) }
        shoot(g, "vender-celular", 412, 860) { cart(it); it.selectTab(Screen.Pos) }
        shoot(g, "cobrar-celular", 412, 1250, 520..1250) { cart(it); it.selectTab(Screen.Pos); it.open(Screen.Checkout) }
        shoot(g, "combinado-celular", 412, 1600, 520..1600) {
            cart(it); it.cartPayMethod = PaymentMethods.COMBINED
            it.cartPays += PayPart(PaymentMethods.CASH, 50_000, received = 50_000)
            it.cartPays += PayPart(PaymentMethods.TRANSFER, 67_500, accountId = popular, ref = "445120")
            it.selectTab(Screen.Pos); it.open(Screen.Checkout)
        }
        shoot(g, "credito-celular", 412, 1450, 520..1450) {
            cart(it); it.cartPayMethod = PaymentMethods.CREDIT; it.cartClient = carmenClient
            it.selectTab(Screen.Pos); it.open(Screen.Checkout)
        }
        shoot(g, "regalo-pc", 1280, 600) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.GiftCards) }
        shoot(g, "cotizacion-pc", 1280, 860) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Quotes); it.open(Screen.QuoteEditor(quoteId)) }
        shoot(g, "venta-celular", 412, 1000) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.SalesHistory); it.open(Screen.SaleDetail(saleId)) }
        shoot(g, "devolucion-celular", 412, 900) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.SaleDetail(saleId)); it.open(Screen.SaleReturn(saleId)) }
        // ---- 3 · Caja y bancos ----
        shoot(g, "caja-celular", 412, 1100, 0..960) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Banks); it.open(Screen.Cash) }
        bare(g, "depositar-celular", 412, 860) { Box(Modifier.fillMaxSize()) { CashScreen(); DepositCashDialog({}, {}) } }
        shoot(g, "bancos-pc", 1280, 900) { it.clearCart(); it.selectTab(Screen.Banks) }
        shoot(g, "cuenta-banco-pc", 1280, 800) { it.clearCart(); it.selectTab(Screen.Banks); it.open(Screen.BankAccount(popular)) }
        bare(g, "pagar-desde-celular", 412, 980) { Box(Modifier.fillMaxSize()) { PayablesScreen(); PayPayableDialog(p) {} } }
        shoot(g, "tarjetas-pc", 1280, 860) { it.clearCart(); it.selectTab(Screen.Banks); it.open(Screen.CardDeposit(cards)) }
        bare(g, "sacar-efectivo-celular", 412, 860) { Box(Modifier.fillMaxSize()) { BanksScreen(false); CashFromBankDialog(popular, {}, initial = 300_000) {} } }
        bare(g, "cuadre-pc", 1300, 860) { BankReconScreen(popular, true, statement) }
        shoot(g, "flujo-pc", 1300, 560) { it.clearCart(); it.selectTab(Screen.Reports); it.open(Screen.MoneyFlow) }
        // ---- 5 · Báscula (las etiquetas; lo de la báscula conectada va en bascula()) ----
        shoot(g, "bascula-pc", 1300, 860) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.ScaleLabels) }
        repo.close()
    }

    /** Lo que dice la báscula de prueba (null = no contesta). */
    @Volatile private var frame: String? = "ST,GS,  1.250lb\r\n"

    /**
     * 5 · La báscula conectada a la caja: el mismo colmado, con una báscula Toledo de prueba por USB-serie (COM4),
     * sus pesables (con tara, mínimo y "Mostrar en Pesables") y algo de lo demás.
     */
    private fun bascula() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("guia-bascula").toString())
        val g = AppGraph(BasculaDePrueba(DesktopPlatform()) { frame })
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$",
                taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modVariants = false,
                liveScaleOn = true, liveScaleLink = LiveScale.LINK_USB, liveScalePort = "COM4", liveScalePortName = "COM4 · USB-SERIAL CH340",
                liveScaleProto = LiveScale.TOLEDO, liveScaleFormat = "7E1", liveScaleBaud = 9600, liveScaleTare = 0.0,
            ))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
            suspend fun p(name: String, code: String, price: Long, unit: String = "und", rate: Double = 18.0, scale: String? = null, weigh: WeighInfo? = null) =
                repo.saveProduct(ProductDraft(null, name, code, null, null, price * 7 / 10, price, 120.0, 5.0, unit, rate > 0, true, null, "",
                    scale = scale?.let { ScaleInfo(it, 7) }, taxRate = rate, weigh = weigh ?: WeighInfo()))
            // Los pesables salen por nombre: en el celular, los 4 primeros y "Ver todos"; en la computadora, 6.
            p("Chuleta ahumada", "", 22_000, "lb", weigh = WeighInfo(quick = true))
            p("Jamón de pierna", "", 28_000, "lb", scale = "01237", weigh = WeighInfo(quick = true))
            p("Pechuga de pollo", "", 18_500, "lb", rate = 0.0, weigh = WeighInfo(quick = true))
            p("Queso de freír", "", 26_000, "lb", scale = "01235", weigh = WeighInfo(quick = true))
            p("Salami Induveca", "", 32_000, "lb", scale = "01236", weigh = WeighInfo(tare = 0.02, min = 0.1, quick = true))
            p("Yuca", "", 4_000, "lb", rate = 0.0, weigh = WeighInfo(quick = true))
            p("Zanahoria", "", 4_500, "lb", rate = 0.0, weigh = WeighInfo(quick = true))
            p("Arroz suelto", "", 3_500, "lb", rate = 0.0)
            p("Carne de res", "", 70_000, "kg", rate = 0.0)
            p("Refresco Coca-Cola 2 L", "7501055300075", 12_500)
            p("Pan sobao", "PAN-01", 1_000, rate = 0.0)
            p("Aceite Crisol 1 L", "7460170320019", 21_000, rate = 16.0)
            p("Cerveza Presidente grande", "7460170340017", 17_500)
        }
        val ps = repo.products.value
        fun prod(n: String) = ps.first { it.name.startsWith(n) }
        // Lo que lleva la venta: dos cosas pesadas y un refresco (son 3 artículos, aunque las libras sumen 2.125).
        // Se ponen directo (como las deja la báscula) para que no salga el aviso de "agregado" encima.
        fun cart(app: AppState) {
            app.clearCart()
            app.cart += CartLine.of(prod("Jamón"), 1.25).copy(scale = "peso:1:0")
            app.cart += CartLine.of(prod("Queso"), 0.875).copy(scale = "peso:2:1")
            app.cart += CartLine.of(prod("Refresco"), 1.0)
        }
        frame = "ST,GS,  1.250lb\r\n"
        shoot(g, "bascula-caja-pc", 1280, 800, frames = 70) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.ScaleDevice) }
        shoot(g, "vender-peso-pc", 1280, 800, frames = 70) { cart(it); it.selectTab(Screen.Pos) }
        shoot(g, "vender-peso-celular", 412, 860, frames = 70) { cart(it); it.selectTab(Screen.Pos) }
        frame = "ST,GS,  1.270lb\r\n"
        shoot(g, "pesar-celular", 412, 860, 470..860, frames = 70) { it.clearCart(); it.weighAutoMs = 600_000; it.selectTab(Screen.Pos); it.weighing = prod("Salami").id }
        frame = "US,GS,  0.640lb\r\n"
        shoot(g, "pesar-moviendose-celular", 412, 860, 470..860, frames = 70) { it.clearCart(); it.selectTab(Screen.Pos); it.weighing = prod("Queso").id }
        frame = null
        shoot(g, "bascula-sin-respuesta-celular", 412, 860, 0..130, frames = 220) { it.clearCart(); it.selectTab(Screen.Pos) }
        frame = "ST,GS,  1.250lb\r\n"
        shoot(g, "producto-peso-celular", 412, 2000, 1240..1760, frames = 50) { it.clearCart(); it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(prod("Salami").id)) }
        repo.close()
    }
}
