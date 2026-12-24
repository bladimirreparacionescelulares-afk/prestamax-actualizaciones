package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.OrderStation
import com.vitrinapos.data.Orders
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.TicketPreview
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test

/**
 * Vender y cobrar en caja: las pantallas de la maqueta en celular y computadora (el vendedor, el pedido enviado, el
 * papelito, la caja, el despacho y la configuración). Con -Dscreenshots=DIR. La TV sale en el servidor (CajaTvShots).
 */
class CajaShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            println("Captura: $name")
        }

    private fun shoot(dir: File, g: AppGraph, name: String, w: Int, h: Int, user: String, setup: (AppState) -> Unit) = scene(dir, name, w, h) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == user }; setup(app) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("caja").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val me = repo.deviceId
        fun stations(vararg l: OrderStation) = Orders.encodeStations(l.toList())
        lateinit var taladro: com.vitrinapos.db.Product
        lateinit var brocas: com.vitrinapos.db.Product
        lateinit var tarugos: com.vitrinapos.db.Product
        lateinit var juan: com.vitrinapos.db.Client
        var sentUid = ""
        runBlocking {
            repo.saveSettings(BusinessType.HARDWARE.apply(repo.settings.value.copy(businessName = "Ferretería Los Pinos", onboarded = true, currencySymbol = "RD$",
                taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false).copy(ordersOn = true, orderExpiry = 120,
                orderDispatch = true, orderPrices = Orders.PRICES_PIN)))
            repo.metaPut("deviceName", "Caja 1")
            repo.saveUser(null, "Ana", "1111", Roles.ADMIN, true)
            val luis = repo.saveUser(null, "Luis", "2222", Roles.SELLER, true)
            val carla = repo.saveUser(null, "Carla", "3333", Roles.SELLER, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
            suspend fun p(name: String, code: String, price: Long, stock: Double = 40.0) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price * 6 / 10, price, stock, 2.0, "und", true, true, null, "")))!!
            taladro = p("Taladro DeWalt 20 V", "TAL-20", 895_000, 6.0)
            brocas = p("Brocas para concreto (5)", "BRO-05", 45_000)
            tarugos = p("Tarugos 1/4 (100)", "TAR-14", 18_000)
            val cemento = p("Cemento gris Titán", "CEM-42", 64_000, 200.0)
            val varillas = p("Varillas 3/8", "VAR-38", 35_000, 500.0)
            p("Martillo Truper 16 oz", "MAR-16", 65_000); p("Cinta métrica 5 m", "CIN-05", 38_000); p("Pintura Tropical blanca (galón)", "PIN-01", 145_000)
            p("Llave inglesa 10\"", "LLA-10", 52_000); p("Disco de corte 4 1/2", "DIS-45", 12_500)
            juan = repo.clientById(repo.saveClient(null, "Juan Méndez", "8095550147", "", "131000002", "", ""))!!
            val lara = repo.clientById(repo.saveClient(null, "Constructora Lara", "8095550199", "", "101000123", "", ""))!!
            fun order(lines: List<CartLine>, client: com.vitrinapos.db.Client?, seller: Long, sellerName: String, minsAgo: Int, note: String = "", ecf: Int = 0, callName: String = ""): Long =
                repo.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), lines, client?.id, client?.name ?: "Consumidor final", client?.docId.orEmpty(), note, ecf, null,
                    seller, sellerName, "celular", Time.now() - minsAgo * 60_000L, callName = callName)).jsonPrimitive.content.toLong()
            // Los pedidos de antes (para que el número del ejemplo sea el P-0157 de la maqueta no hace falta: los números siguen solos).
            order(listOf(CartLine.of(tarugos, 1.0).copy(price = 46_500)), null, carla, "Carla", 116, callName = "María Pérez")
            order(listOf(CartLine.of(cemento, 20.0), CartLine.of(varillas, 40.0).copy(price = 35_000 - 15_000 * 0)), lara, luis, "Luis", 38, callName = "Ingeniero Ramírez").let { }
            // Otro Juan esperando: por eso el cliente dice su número y su nombre.
            order(listOf(CartLine.of(cemento, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 3.0)), null, carla, "Carla", 9, callName = "Juan Martínez")
            order(listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 1.0)), juan, luis, "Luis", 2, "Lleva factura con RNC", 31)
            // Pagados por entregar (despacho).
            val a = order(listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 1.0)), juan, luis, "Luis", 30)
            val b = order(listOf(CartLine.of(cemento, 20.0), CartLine.of(varillas, 40.0)), lara, luis, "Luis", 95)
            for (id in listOf(b, a)) {
                val o = repo.orderById(id)!!
                repo.recordSale(Orders.items(o), repo.clientById(o.clientId!!), 0, PaymentMethods.CASH, o.total, null, orderId = id)
            }
            // Con facturación electrónica (el comprobante que pidió el vendedor sale en el pedido). Con updateSettings: parte
            // de lo guardado en la base (repo.settings.value puede ir unos milisegundos atrasado justo después de guardar).
            repo.updateSettings { it.copy(fiscalEnabled = true).copy(orderStations = stations(
                OrderStation("celular-luis", "Celular de Luis", "Mostrador", sells = true, charges = false),
                OrderStation("tableta-2", "Tableta pasillo 2", "Pasillo", sells = true, charges = false),
                OrderStation(me, "Caja 1", "Computadora", sells = true, charges = true),
                OrderStation("almacen", "Almacén", "Tableta", sells = false, charges = false, delivers = true),
            )) }
        }
        val cart = { app: AppState ->
            app.cart.addAll(listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 1.0)))
            app.cartClient = juan
            app.cartNote = "Lleva factura con RNC"
        }
        // 1 · El vendedor arma el pedido (este equipo solo vende).
        // Antes se partía de repo.settings.value justo después de guardar: a veces todavía era la configuración de antes
        // (sin la lista de equipos), se guardaba la lista vacía y este equipo volvía a su papel de fábrica (computadora:
        // vende y cobra), por eso "1-vendedor-pc" salía con "Enviar a caja" y "Cobrar". updateSettings lee la base.
        fun onlySells(on: Boolean) = runBlocking {
            repo.updateSettings { cur -> cur.copy(orderStations = Orders.encodeStations(Orders.stations(cur).map { if (it.id == me) it.copy(charges = !on) else it })) }
            check(Orders.station(repo.currentSettings(), me, "", true).charges == !on)
        }
        onlySells(true)
        shoot(dir, g, "1-vendedor-celular", 412, 880, "Luis") { app -> cart(app); app.selectTab(Screen.Pos); app.open(Screen.OrderNew) }
        // Consumidor final: el vendedor escribe "¿A nombre de quién?".
        shoot(dir, g, "1-vendedor-nombre-celular", 412, 880, "Luis") { app ->
            cart(app); app.cartClient = null; app.cartNote = ""; app.setCartCallName("Pedro Gómez"); app.selectTab(Screen.Pos); app.open(Screen.OrderNew)
        }
        shoot(dir, g, "1-vendedor-pc", 1280, 800, "Luis") { app -> cart(app); app.selectTab(Screen.Pos) }
        // 2 · Enviado a caja.
        runBlocking {
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Luis" }
            sentUid = UUID.randomUUID().toString()
            repo.createOrder(sentUid, listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0), CartLine.of(tarugos, 1.0)), juan, "Lleva factura con RNC", 31)
        }
        shoot(dir, g, "2-enviado-celular", 412, 880, "Luis") { app -> app.selectTab(Screen.Pos); app.open(Screen.OrderSent(sentUid)) }
        shoot(dir, g, "2-enviado-pc", 1280, 800, "Luis") { app -> app.selectTab(Screen.Pos); app.open(Screen.OrderSent(sentUid)) }
        onlySells(false)
        // 3 · El papelito (impresora de 80 mm y de 58 mm).
        val sent = runBlocking { repo.orderByUid(sentUid)!! }
        for ((w, name) in listOf(80 to "3-papelito-80mm", 58 to "3-papelito-58mm")) scene(dir, name, if (w == 80) 380 else 300, 1000) {
            VitrinaTheme(dark = false) {
                Box(Modifier.fillMaxSize().background(Color(0xFFE9ECEB)), contentAlignment = Alignment.TopCenter) {
                    androidx.compose.material3.Surface(color = Color.White, modifier = Modifier.padding(12.dp)) {
                        TicketPreview(Ticket.forOrder(repo.settings.value.copy(paperWidthMm = w), sent, Orders.qr(sent)), Modifier.padding(12.dp))
                    }
                }
            }
        }
        // 4 · La caja (computadora y celular), el pedido abierto y el cobro.
        shoot(dir, g, "4-caja-pc", 1280, 800, "Ana") { app -> app.selectTab(Screen.OrdersToCharge) }
        shoot(dir, g, "4-caja-celular", 412, 880, "Ana") { app -> app.selectTab(Screen.OrdersToCharge) }
        shoot(dir, g, "4-pedido-celular", 412, 880, "Ana") { app -> app.selectTab(Screen.OrdersToCharge); app.open(Screen.OrderDetail(sent.id)) }
        shoot(dir, g, "4-cobro-pc", 1280, 800, "Ana") { app -> app.selectTab(Screen.OrdersToCharge); app.chargeOrder(sent) }
        // 5 · Despacho.
        shoot(dir, g, "5-despacho-celular", 412, 880, "Ana") { app -> app.selectTab(Screen.OrdersToDeliver) }
        shoot(dir, g, "5-despacho-pc", 1280, 800, "Ana") { app -> app.selectTab(Screen.OrdersToDeliver) }
        // 6 · Configuración. El celular de Carla se anotó solo al abrir la app (con su papel de fábrica: vende).
        repo.applyLocal(Op.RegisterStation(OrderStation("celular-carla", "Celular de Carla", "Celular", sells = true, charges = false)), "Carla", "Celular de Carla")
        // Con la cuenta en la nube (la TV funciona por la nube).
        repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
        shoot(dir, g, "6-config-celular", 412, 880, "Ana") { app -> app.selectTab(Screen.Home); app.open(Screen.OrderSettings) }
        shoot(dir, g, "6-config-pc", 1280, 800, "Ana") { app -> app.selectTab(Screen.Home); app.open(Screen.OrderSettings) }
        repo.metaPut("role", com.vitrinapos.data.NetRole.SOLO)
        // Solo en la red del local (o en un equipo, sin nube): "Llamar el pedido en la TV" desactivado, con la explicación.
        shoot(dir, g, "6-config-sin-nube-celular", 412, 880, "Ana") { app -> app.selectTab(Screen.Home); app.open(Screen.OrderSettings) }
        // 7 · Se anula la venta de un pedido cobrado: el pedido queda "Anulado (se anuló su venta)" con la fecha y quién.
        val paidOrder = runBlocking { repo.db.saleOrderQueries.toDeliver().executeAsList().first { it.clientId == juan.id } }
        runBlocking {
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
            repo.voidSale(paidOrder.saleId!!, "Se equivocó de taladro")
        }
        shoot(dir, g, "7-anulado-vendedor-celular", 412, 880, "Luis") { app -> app.selectTab(Screen.Pos); app.open(Screen.OrderSent(paidOrder.uid)) }
        shoot(dir, g, "7-anulado-caja-celular", 412, 880, "Ana") { app -> app.selectTab(Screen.OrdersToCharge); app.open(Screen.OrderDetail(paidOrder.id)) }
        shoot(dir, g, "7-anulado-despacho-pc", 1280, 800, "Ana") { app -> app.selectTab(Screen.OrdersToDeliver) }
        scene(dir, "7-reporte-pedidos", 520, 420) {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val app = remember { AppState(g, scope) }
            VitrinaTheme(dark = false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.padding(16.dp)) { com.vitrinapos.ui.screens.OrdersReportCard(0, Long.MAX_VALUE, null) }
                    }
                }
            }
        }
        // 8 · Red del local con el principal en una versión vieja: el aviso y el pedido guardado en el equipo con su QR.
        repo.oldPrincipal.value = "Caja 1"
        onlySells(true)
        shoot(dir, g, "8-principal-viejo-pedido-celular", 412, 880, "Luis") { app -> cart(app); app.selectTab(Screen.Pos); app.open(Screen.OrderNew) }
        val kept = runBlocking {
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Luis" }
            val uid = UUID.randomUUID().toString()
            repo.applyOffline(Op.CreateOrder(uid, listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0)), juan.id, juan.name, "", "", 0, null,
                null, "Luis", me, Time.now(), callName = "Juan Méndez"), UUID.randomUUID().toString())
            uid
        }
        shoot(dir, g, "8-principal-viejo-enviado-celular", 412, 880, "Luis") { app -> app.selectTab(Screen.Pos); app.open(Screen.OrderSent(kept)) }
        repo.oldPrincipal.value = null
        onlySells(false)
        // Cotización aceptada → Enviar a caja (el botón en la cotización).
        shoot(dir, g, "cotizacion-enviar-celular", 412, 880, "Luis") { app ->
            runBlocking { repo.saveQuote(null, juan, "Juan Méndez", listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 3.0)), 0, 15, "", com.vitrinapos.data.QuoteStatus.SENT) }
                .let { q -> app.selectTab(Screen.Home); app.open(Screen.QuoteEditor(q)) }
        }
    }
}
