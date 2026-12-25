package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reservas en el programa: del mostrador, llegada al lavadero, y capturas de las pantallas. */
class BookingShots {
    private fun graph(dir: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(dir).toString())
        return AppGraph(DesktopPlatform())
    }

    @Test
    fun mostradorYLlegada() {
        val g = graph("reservas")
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero Bladi", onboarded = true).copy(bookingDays = "1,2,3,4,5,6,7",
                bookingOpen = "00:00", bookingClose = "23:30", bookingMinHours = 0)))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val svc = repo.bookableServices(BookingKind.WASH, web = false).first { it.name == "Lavado completo" }
            val at = Time.addDays(Time.startOfDay(), 1) + 10 * 3_600_000L
            // Del mostrador: entra confirmada, con el precio de su tamaño.
            val id = repo.createBooking(Op.CreateBooking(BookingKind.WASH, at, listOf(svc.id), "Carlos Gómez", "809-555-0111", VehicleType.CAMIONETA.name, "L554433",
                source = BookingSource.COUNTER))
            val b = repo.bookingById(id)!!
            assertEquals(BookingStatus.CONFIRMED, b.status)
            assertEquals(70_000L, b.total)
            // Por internet, con las reservas apagadas, no se puede.
            assertTrue(runCatching { repo.applyLocal(Op.CreateBooking(BookingKind.WASH, at, listOf(svc.id), "X", "8095550000")) }.isFailure)
            // Llega: entra a la cola con su turno y el código de la reserva.
            val ticketId = repo.arriveBooking(id)
            val t = repo.washById(ticketId)!!
            assertEquals("L554433", t.plate)
            assertEquals(b.code, t.reservation)
            assertEquals(ticketId, repo.arriveBooking(id)) // escanearla dos veces no crea otro turno
            assertEquals(1, repo.washBoard().first().size)
        }
    }

    /** Al cambiar de negocio la base vieja se cierra y se borra: lo que todavía la lea no da error (error del panel "no such table: meta"). */
    @Test
    fun baseCerradaNoDaError() {
        val g = graph("cerrada")
        val old = g.repo
        old.metaPut("x", "1")
        assertEquals("1", old.metaGet("x"))
        old.close()
        val db = g.platform.databaseFile
        listOf("", "-wal", "-shm", "-journal").forEach { File(db.path + it).delete() }
        assertEquals(null, old.metaGet("x"))
        old.metaPut("x", "2")
        old.close()
        assertTrue(!File(db.path).exists() || File(db.path).length() == 0L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        com.vitrinapos.ui.screens.BookingPreview.base = "https://reservas.facturaprord.online"
        val g = graph("reservas-shots")
        val repo = g.repo
        val ids = mutableListOf<Long>()
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero Bladi", onboarded = true, currencySymbol = "RD$",
                requireCash = false).copy(washBays = 3, washers = "Pedro:20;Luis:20", washSetupDone = true, bookingOn = true, bookingSlug = "lavadero-bladi",
                bookingDays = "1,2,3,4,5,6,7", bookingOpen = "00:00", bookingClose = "23:30", bookingMinHours = 0)))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val sv = repo.bookableServices(BookingKind.WASH, web = false)
            fun id(n: String) = sv.first { it.name == n }.id
            val day = Time.startOfDay()
            val soon = ((Time.now() - day) / 1_800_000 + 2) * 1_800_000 + day
            listOf(
                Triple("María Pérez", VehicleType.YIPETA, listOf(id("Lavado completo"), id("Encerado"))) to (soon to "A123456"),
                Triple("Carlos Gómez", VehicleType.CAMIONETA, listOf(id("Lavado completo"))) to (soon + 5_400_000 to "L554433"),
                Triple("Ana Reyes", VehicleType.CARRO, listOf(id("Lavado básico"), id("Aspirado profundo"))) to (Time.addDays(day, 1) + 9 * 3_600_000L to "A887766"),
            ).forEachIndexed { i, (who, whenPlate) ->
                val (name, type, svcs) = who
                val r = repo.applyLocal(Op.CreateBooking(BookingKind.WASH, whenPlate.first, svcs, name, "80955501${10 + i}", type.name, whenPlate.second,
                    source = if (i == 2) BookingSource.COUNTER else BookingSource.WEB))
                ids += r.toString().trim('"').toLong()
            }
            val gone = repo.applyLocal(Op.CreateBooking(BookingKind.WASH, soon + 3_600_000, listOf(id("Lavado básico")), "Luis Taveras", "8095550199", "CARRO", ""))
            repo.applyLocal(Op.SetBookingStatus(gone.toString().trim('"').toLong(), BookingStatus.CANCELLED, "Cliente"))
        }
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("rs-lista-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(com.vitrinapos.data.BookingKind.WASH)) },
            Triple("rs-reserva-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(com.vitrinapos.data.BookingKind.WASH)); it.bookingShown = ids[0] },
            Triple("rs-inicio-pc", 1440 to 900) { it.selectTab(Screen.WashHome) },
            Triple("rs-mostrador-pc", 1280 to 860) { it.selectTab(Screen.WashHome); it.open(Screen.BookingForm()) },
            Triple("rs-lista-cel", 412 to 880) { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(com.vitrinapos.data.BookingKind.WASH)) },
            Triple("rs-menu-modulo-cel", 412 to 880) { it.selectTab(Screen.WashHome); it.moduleMenuOpen = true },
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
    }
}
