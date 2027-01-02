package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.ui.screens.washCardLink
import com.vitrinapos.ui.screens.memberCardPdf
import com.vitrinapos.ui.screens.renewText
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Roles
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItem
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.Washes
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Lavadero: el lector de códigos automático, la espera y capturas de las pantallas. */
class WashShots {
    @Test
    fun lectorAutomatico() {
        ScanWedge.reset()
        val got = mutableListOf<String>()
        val stop = ScanWedge.listen { got += it; it.startsWith("L") }
        // Un lector: letras cada 8 ms y Enter.
        var t = 1_000L
        "L034-7K3P".forEach { ScanWedge.char(it, t); t += 8 }
        assertTrue(ScanWedge.enter(t))
        assertEquals(listOf("L034-7K3P"), got)
        // Una persona escribiendo: 150 ms entre teclas → no es un escaneo (el Enter sigue su camino).
        t += 5_000
        "L034-7K3P".forEach { ScanWedge.char(it, t); t += 150 }
        assertFalse(ScanWedge.enter(t))
        // Muy corto, o nadie lo quiere: tampoco.
        "ABC".forEach { ScanWedge.char(it, t); t += 5 }
        assertFalse(ScanWedge.enter(t))
        "7501234567890".forEach { ScanWedge.char(it, t); t += 5 }
        assertFalse(ScanWedge.enter(t))
        assertEquals(2, got.size)
        // Después de dejar de escuchar, no llega nada.
        stop()
        "L035-AAAA".forEach { ScanWedge.char(it, t); t += 5 }
        assertFalse(ScanWedge.enter(t))
        ScanWedge.reset()
    }

    @Test
    fun codigoDeReserva() {
        val b = com.vitrinapos.data.Bookings
        assertEquals("R-RPP8", b.normalize("R-RPP8"))
        assertEquals("R-RPP8", b.normalize("rrpp8"))
        assertEquals("R-7K3P", b.normalize(" r-7k3p "))
        assertTrue(b.looksLikeCode("R-RRRR") && b.looksLikeCode("r7k3p") && !b.looksLikeCode("L034-7K3P"))
    }

    @Test
    fun sellos() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("sellos").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero", onboarded = true).copy(washStampsEvery = 3)))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val sv = repo.washServices(repo.products.first { it.size >= 5 })
            val completo = sv.first { it.name == "Lavado completo" }; val encerado = sv.first { it.name == "Encerado" }
            fun item(p: com.vitrinapos.db.Product) = WashItem(p.id, p.name, WashPrices.parse(p.washPrices)!!.priceFor(VehicleType.CARRO, p.price), 20)
            suspend fun wash(reward: Boolean = false): Long {
                val id = repo.saveWashTicket(null, "A123456", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo), item(encerado)), reward = reward)
                repo.setWashStatus(id, WashStatus.WASHING, 1, ""); repo.setWashStatus(id, WashStatus.READY)
                return id
            }
            // Con 1 lavado no le toca todavía.
            wash()
            assertTrue(runCatching { repo.saveWashTicket(null, "A123456", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo)), reward = true) }.isFailure)
            wash()
            // Con 2 (cada 3), el tercero es gratis: el servicio más caro (completo RD$500) sale en 0; el encerado se cobra.
            val free = repo.washById(wash(reward = true))!!
            assertEquals(1L, free.reward)
            assertEquals(40_000L, free.total)
            assertTrue(WashItems.parse(free.items).any { it.name.endsWith("(gratis por sellos)") && it.price == 0L })
            // Los sellos vuelven a empezar.
            assertEquals(0, Washes.stamps(repo.plateHistory("A123456", 500), 3))
            assertTrue(runCatching { repo.saveWashTicket(null, "A123456", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo)), reward = true) }.isFailure)
        }
    }

    @Test
    fun insumosYFotos() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("insumos").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero", onboarded = true)))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            val shampoo = repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Shampoo", "", null, null, 30_000, 45_000, 4.0, 2.0, "gal", true, true, null, ""))
            val prices = WashPrices(mapOf("CARRO" to 50_000L), 30, listOf(com.vitrinapos.data.WashSupply(shampoo, 0.5)))
            val svc = repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Lavado completo", "", null, null, 0, 50_000, 0.0, 0.0, "servicio", true, false, null, "",
                isService = true, washPrices = prices))
            suspend fun stock() = repo.db.productQueries.selectById(shampoo).executeAsOne().stock
            val id = repo.saveWashTicket(null, "A1", VehicleType.CARRO, "", "", null, "", "", listOf(WashItem(svc, "Lavado completo", 50_000, 30)))
            repo.setWashStatus(id, WashStatus.WASHING, 0, "")
            assertEquals(4.0, stock())
            repo.setWashStatus(id, WashStatus.READY)
            assertEquals(3.5, stock())
            // Volver atrás y marcar listo otra vez no descuenta de nuevo; entregar tampoco.
            repo.setWashStatus(id, WashStatus.DETAIL); repo.setWashStatus(id, WashStatus.READY); repo.setWashStatus(id, WashStatus.DELIVERED)
            assertEquals(3.5, stock())
            for (p in listOf("B2", "C3", "D4")) {
                val t = repo.saveWashTicket(null, p, VehicleType.CARRO, "", "", null, "", "", listOf(WashItem(svc, "Lavado completo", 50_000, 30)))
                repo.setWashStatus(t, WashStatus.WASHING, 0, ""); repo.setWashStatus(t, WashStatus.READY)
            }
            assertEquals(2.0, stock())
            // Llegó a su mínimo: sale en "Se están acabando".
            assertEquals(listOf("Shampoo"), repo.lowWashSupplies(repo.products.first { list -> list.any { it.id == shampoo && it.stock == 2.0 } }).map { it.name })
            // Fotos del vehículo.
            repo.setWashPhotos(id, listOf("w_1.jpg", "w_2.jpg"))
            assertEquals("w_1.jpg,w_2.jpg", repo.washById(id)!!.photos)
        }
    }

    @Test
    fun pagoDeLavadores() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("lavadores").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero", onboarded = true).copy(washBays = 3, washers = "Pedro:20;Luis:30")))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val sv = repo.washServices(repo.products.first { it.size >= 5 })
            val completo = sv.first { it.name == "Lavado completo" }
            val ambientador = repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Ambientador", "", null, null, 5_000, 15_000, 10.0, 1.0, "und", true, true, null, ""))
            fun item(p: com.vitrinapos.db.Product) = WashItem(p.id, p.name, WashPrices.parse(p.washPrices)!!.priceFor(VehicleType.CARRO, p.price), 40)
            // Pedro lava dos: uno con un ambientador (la comisión no cuenta el producto) y deja propina en uno.
            val a = repo.saveWashTicket(null, "A1", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo), WashItem(ambientador, "Ambientador", 15_000, 0)))
            val b = repo.saveWashTicket(null, "B2", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo)))
            val c = repo.saveWashTicket(null, "C3", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo)))
            for (id in listOf(a, b)) { repo.setWashStatus(id, WashStatus.WASHING, 1, "Pedro"); repo.setWashStatus(id, WashStatus.READY) }
            repo.setWashStatus(c, WashStatus.WASHING, 2, "Luis"); repo.setWashStatus(c, WashStatus.READY)
            repo.setWashTip(b, 10_000)
            // Después le suben la comisión a Pedro: lo que ya lavó no cambia.
            repo.updateSettings { it.copy(washers = "Pedro:50;Luis:30") }
            val today = Time.startOfDay()
            val r = repo.washerReport(today, Time.addDays(today, 1)).associateBy { it.name }
            val pedro = r.getValue("Pedro")
            assertEquals(2, pedro.washes)
            assertEquals(100_000L, pedro.services)          // 2 × RD$500 (sin el ambientador)
            assertEquals(20_000L, pedro.commission)         // 20 %
            assertEquals(10_000L, pedro.tips)
            assertEquals(30_000L, pedro.toPay)
            assertEquals(15_000L, r.getValue("Luis").commission) // 30 % de RD$500
            // Sin lavador no se anota propina; un turno cancelado tampoco.
            val q = repo.saveWashTicket(null, "D4", VehicleType.CARRO, "", "", null, "", "", listOf(item(completo)))
            assertTrue(runCatching { repo.setWashTip(q, 5_000) }.isFailure)
        }
    }

    @Test
    fun espera() {
        val now = 10_000_000L
        // 2 bahías: dos lavando (les faltan 20 y 10), tres en cola de 40, 20 y 30.
        val open = listOf(
            Triple(WashStatus.WASHING, 40L, now - 20 * 60_000), Triple(WashStatus.DETAIL, 20L, now - 10 * 60_000),
            Triple(WashStatus.QUEUE, 40L, null), Triple(WashStatus.QUEUE, 20L, null), Triple(WashStatus.QUEUE, 30L, null),
        )
        val (list, next) = com.vitrinapos.data.Washes.waits(open, 2, now)
        assertEquals(listOf(15, 35, 45), list)
        assertEquals(60, next)
        assertEquals(0, com.vitrinapos.data.Washes.waits(emptyList(), 3, now).second)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("lavadero").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero Bladi", onboarded = true, currencySymbol = "RD$",
                requireCash = false, whatsappCountry = "1").copy(washBays = 3, washStampsEvery = 2, washers = "Pedro:20;Luis:20;Ana:25", washSetupDone = true)))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val sv = repo.products.first { it.size >= 5 }.let { repo.washServices(it) }
            fun item(name: String, type: VehicleType) = sv.first { it.name == name }.let { p ->
                val w = WashPrices.parse(p.washPrices)!!
                WashItem(p.id, p.name, w.priceFor(type, p.price), w.minutes)
            }
            data class V(val plate: String, val type: VehicleType, val color: String, val model: String, val client: String, val phone: String, val services: List<String>, val status: String, val bay: Int, val washer: String)
            listOf(
                V("A555123", VehicleType.CARRO, "Blanco", "Nissan Sentra", "Carlos Gómez", "8095550111", listOf("Lavado completo"), WashStatus.READY, 1, "Pedro"),
                V("G101010", VehicleType.YIPETA, "Azul", "Mazda CX-5", "", "", listOf("Lavado básico", "Aspirado profundo"), WashStatus.READY, 2, "Luis"),
                V("G223344", VehicleType.YIPETA, "Plateado", "Hyundai Tucson", "Ana Reyes", "", listOf("Lavado completo", "Encerado"), WashStatus.DETAIL, 3, "Ana"),
                V("L998877", VehicleType.CAMIONETA, "Blanco", "Toyota Hilux", "", "", listOf("Lavado completo", "Lavado de motor", "Aspirado profundo"), WashStatus.WASHING, 1, "Pedro"),
                V("A777001", VehicleType.CARRO, "Negro", "Kia Picanto", "", "", listOf("Lavado básico", "Aspirado profundo"), WashStatus.WASHING, 2, "Luis"),
                V("A123456", VehicleType.YIPETA, "Gris", "Toyota RAV4", "María Pérez", "8095550199", listOf("Lavado completo", "Encerado"), WashStatus.QUEUE, 0, ""),
                V("G456789", VehicleType.CARRO, "Rojo", "Honda Civic", "Juan", "8095550101", listOf("Lavado básico"), WashStatus.QUEUE, 0, ""),
                V("K001234", VehicleType.MOTO, "Azul", "Yamaha", "", "", listOf("Lavado básico"), WashStatus.QUEUE, 0, ""),
            ).forEach { v ->
                val id = repo.saveWashTicket(null, v.plate, v.type, v.color, v.model, null, v.client, v.phone, v.services.map { item(it, v.type) })
                if (v.status != WashStatus.QUEUE) repo.setWashStatus(id, WashStatus.WASHING, v.bay, v.washer)
                if (v.status == WashStatus.DETAIL || v.status == WashStatus.READY) repo.setWashStatus(id, WashStatus.DETAIL)
                if (v.status == WashStatus.READY) repo.setWashStatus(id, WashStatus.READY)
            }
            // Planes y un socio con la placa A123456 (para ver la franja verde al crear su turno).
            val oro = repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Club Oro", "", null, null, 0, 180_000, 0.0, 0.0, "plan", true, false, null, "", isService = true,
                washPlan = com.vitrinapos.data.WashPlan(true, 4, listOf(sv.first { it.name == "Lavado completo" }.id, sv.first { it.name == "Aspirado profundo" }.id),
                    listOf("CARRO", "YIPETA"), 1, 1)))
            repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Club Ilimitado", "", null, null, 0, 250_000, 0.0, 0.0, "plan", true, false, null, "", isService = true,
                washPlan = com.vitrinapos.data.WashPlan(true, 0, listOf(sv.first { it.name == "Lavado básico" }.id), emptyList(), 2, 1)))
            repo.saveProduct(com.vitrinapos.data.ProductDraft(null, "Paquete 10 lavados", "", null, null, 0, 450_000, 0.0, 0.0, "plan", true, false, null, "", isService = true,
                washPlan = com.vitrinapos.data.WashPlan(false, 10, listOf(sv.first { it.name == "Lavado completo" }.id), emptyList(), 1, 1, days = 180)))
            for ((name, phone, plate) in listOf(Triple("María Pérez", "8095550199", "A123456"), Triple("Carlos Gómez", "8095550111", "L554433"))) {
                val cid = repo.saveClient(null, name, phone, "", "", "", "")
                val c = repo.db.clientQueries.selectById(cid).executeAsOne()
                repo.recordSale(listOf(com.vitrinapos.data.CartLine.of(repo.db.productQueries.selectById(oro).executeAsOne())), c, 0,
                    com.vitrinapos.data.PaymentMethods.CASH, 180_000, null, washPlan = com.vitrinapos.data.WashPlanSale(oro, listOf(plate)))
            }
            // Carlos renueva en 2 días; María ya fue avisada hoy (para ver los avisos de renovación).
            repo.db.washMemberQueries.all().executeAsList().forEach { m ->
                repo.db.washMemberQueries.renew(m.washes, if (m.clientName.startsWith("Carlos")) 3 else 1, Time.now() + (if (m.clientName.startsWith("Carlos")) 2 else 1) * 86_400_000L + 3_600_000L,
                    m.saleId, m.paidUntil, m.used, m.washes, Time.now(), m.id)
                if (m.clientName.startsWith("María")) repo.markWashReminded(m.id)
            }
            // Propinas para el reporte de lavadores.
            repo.washBoard().first().filter { it.status == WashStatus.READY }.forEach { repo.setWashTip(it.id, 10_000) }
            // Un turno ya pagado (para ver "Pagado").
            val paid = repo.washBoard().first().first { it.plate == "G101010" }
            repo.recordSale(repo.washCartLines(paid), null, 0, com.vitrinapos.data.PaymentMethods.CASH, paid.total, null, washTicketId = paid.id)
        }
        val ticket = runBlocking { repo.washBoard().first().first { it.plate == "A123456" } }
        val washing = runBlocking { repo.washBoard().first().first { it.plate == "L998877" } }
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("lav-inicio-pc", 1440 to 900) { it.selectTab(Screen.WashHome) },
            Triple("lav-turnos-pc", 1440 to 900) { it.selectTab(Screen.WashBoard) },
            Triple("lav-menu-abierto-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.mainMenuOpen = true },
            Triple("lav-nuevo-pc", 1280 to 860) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketForm(plate = "A123456")) },
            Triple("lav-detalle-pc", 1280 to 860) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketDetail(washing.id)) },
            Triple("lav-detalle-cola-pc", 1280 to 860) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketDetail(ticket.id)) },
            Triple("lav-servicios-pc", 1280 to 860) { it.selectTab(Screen.WashServices) },
            Triple("lav-bahias-pc", 1280 to 860) { it.selectTab(Screen.WashSetup) },
            Triple("lav-escanear-pc", 1280 to 860) { it.selectTab(Screen.WashBoard); it.washScanOpen = true },
            Triple("lav-inicio-cel", 412 to 880) { it.selectTab(Screen.WashHome) },
            Triple("lav-turnos-cel", 412 to 880) { it.selectTab(Screen.WashBoard) },
            Triple("lav-nuevo-cel", 412 to 880) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketForm(plate = "A123456")) },
            Triple("lav-detalle-cel", 412 to 880) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketDetail(washing.id)) },
            Triple("lav-menu-cel", 412 to 880) { it.selectTab(Screen.WashHome); it.mainMenuOpen = true },
            Triple("lav-vehiculo-pc", 1280 to 860) { it.selectTab(Screen.WashHome); it.open(Screen.WashVehicle("A123456")) },
            Triple("lav-reportes-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.WashReports) },
            Triple("lav-nuevo-sellos-cel", 412 to 880) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketForm(plate = "A123456")) },
            Triple("lav-planes-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.WashPlans) },
            Triple("lav-socios-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.WashMembers) },
            Triple("lav-socios-cel", 412 to 880) { it.selectTab(Screen.WashHome); it.open(Screen.WashMembers) },
            Triple("lav-reporte-socios-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.WashMembersReport) },
            Triple("lav-nuevo-socio-cel", 412 to 880) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTicketForm(plate = "A123456")) },
            Triple("lav-lavadores-pc", 1280 to 860) { it.selectTab(Screen.WashHome); it.open(Screen.WashWashers) },
            Triple("lav-lavadores-cel", 412 to 880) { it.selectTab(Screen.WashHome); it.open(Screen.WashWashers) },
            Triple("lav-tv-pc", 1600 to 900) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTv) },
            Triple("lav-tv-cel", 412 to 880) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTv) },
        )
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
        // El carnet en PDF y en el ticket.
        runBlocking {
            val m = repo.db.washMemberQueries.all().executeAsList().first { it.clientName.startsWith("Carlos") }
            val (code, secret) = repo.washMemberCard(m.id)
            val st = AppState(g, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
            st.bookingBaseUrl = "https://reservas.facturaprord.online"
            val link = st.washCardLink(code, secret) ?: code
            st.memberCardPdf(repo.washMemberById(m.id)!!, code, link).copyTo(File(dir, "lav-carnet.pdf"), overwrite = true)
            File(dir, "lav-carnet-ticket.txt").writeText(com.vitrinapos.print.Ticket.forMemberCard(repo.settings.value, repo.washMemberById(m.id)!!, code, link).preview())
            File(dir, "lav-aviso.txt").writeText(st.renewText(repo.washMemberById(m.id)!!, repo.products.first(), link))
        }
        // El ticket impreso (texto).
        val t = runBlocking { repo.washById(ticket.id)!! }
        File(dir, "lav-ticket.txt").writeText(com.vitrinapos.print.Ticket.forWash(repo.settings.value, t, 2, 35).preview())
    }
}
