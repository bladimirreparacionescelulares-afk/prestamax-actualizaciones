package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Roles
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItem
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.WashStatus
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
                requireCash = false, washBays = 3, washers = "Pedro:20;Luis:20;Ana:25", washSetupDone = true, whatsappCountry = "1")))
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
            Triple("lav-tv-pc", 1600 to 900) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTv) },
            Triple("lav-tv-cel", 412 to 880) { it.selectTab(Screen.WashBoard); it.open(Screen.WashTv) },
        )
        for ((name, size, setup) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // El ticket impreso (texto).
        val t = runBlocking { repo.washById(ticket.id)!! }
        File(dir, "lav-ticket.txt").writeText(com.vitrinapos.print.Ticket.forWash(repo.settings.value, t, 2, 35).preview())
    }
}
