package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItem
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.Washes
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lavadero: turnos con su número del día y código, etapas, cobro una sola vez y precios por tamaño. */
class CarwashTest {
    @Test
    fun turnosDelLavadero(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("lavadero").toString())
        val repo = AppGraph(DesktopPlatform()).repo
        repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value).copy(requireCash = false))
        assertTrue(kotlinx.coroutines.withTimeout(5_000) { repo.settings.first { it.modCarwash } }.modCarwash)
        repo.seedWashServices()
        repo.seedWashServices() // la segunda vez no repite
        val services = repo.washServices(repo.db.productQueries.selectActive().executeAsList())
        assertEquals(5, services.size)
        val completo = services.first { it.name == "Lavado completo" }
        val w = WashPrices.parse(completo.washPrices)!!
        assertEquals(60_000, w.priceFor(VehicleType.YIPETA, completo.price))
        assertEquals(40, w.minutes)

        // Turno 1 (yipeta) y turno 2: números del día seguidos y códigos de ticket.
        val items = listOf(WashItem(completo.id, completo.name, w.priceFor(VehicleType.YIPETA, completo.price), w.minutes))
        val t1 = repo.saveWashTicket(null, "a 123-456", VehicleType.YIPETA, "Gris", "Toyota RAV4", null, "María Pérez", "809-555-0199", items)
        val t2 = repo.saveWashTicket(null, "G456789", VehicleType.CARRO, "Rojo", "", null, "", "", listOf(WashItem(null, "Lavado básico", 35_000, 20)))
        val a = repo.washById(t1)!!; val b = repo.washById(t2)!!
        assertEquals(1, a.number); assertEquals(2, b.number)
        assertEquals("A123456", a.plate)
        assertEquals(60_000, a.total); assertEquals(40, a.minutes)
        assertTrue(Washes.looksLikeCode(a.code), a.code)
        assertEquals("L-001", Washes.turn(a.number))
        assertEquals(t1, repo.washByCode(a.code.lowercase())!!.id)

        // Etapas: lavando (anota la hora), listo, y no se puede saltar a algo raro.
        repo.setWashStatus(t1, WashStatus.WASHING, bay = 1, washer = "Pedro")
        assertNotNull(repo.washById(t1)!!.startedAt)
        assertEquals("Pedro", repo.washById(t1)!!.washer)
        repo.setWashStatus(t1, WashStatus.READY)
        assertNotNull(repo.washById(t1)!!.readyAt)
        assertTrue(runCatching { repo.setWashStatus(t1, "VOLANDO") }.isFailure)
        assertTrue(runCatching { repo.setWashStatus(t1, WashStatus.WASHING, bay = 9) }.exceptionOrNull()?.message?.contains("bahía") == true)

        // Se cobra en Vender una sola vez; anular la venta lo deja sin cobrar otra vez.
        val lines = repo.washCartLines(repo.washById(t1)!!)
        assertEquals(listOf(60_000L), lines.map { it.price })
        assertTrue(lines.all { !it.trackStock })
        val sale = repo.recordSale(lines, null, 0, PaymentMethods.CASH, 60_000, null, washTicketId = t1)
        assertEquals(sale, repo.washById(t1)!!.saleId)
        val twice = runCatching { repo.recordSale(lines, null, 0, PaymentMethods.CASH, 60_000, null, washTicketId = t1) }.exceptionOrNull()
        assertTrue(twice?.message?.contains("ya se cobró") == true, "$twice")
        assertTrue(runCatching { repo.setWashStatus(t1, WashStatus.CANCELLED) }.exceptionOrNull()?.message?.contains("cobró") == true)
        repo.voidSale(sale, "Error")
        assertNull(repo.washById(t1)!!.saleId)
        repo.setWashStatus(t1, WashStatus.DELIVERED)
        assertEquals(WashStatus.DELIVERED, repo.washById(t1)!!.status)
        assertTrue(runCatching { repo.setWashStatus(t1, WashStatus.QUEUE) }.isFailure, "uno entregado ya no cambia")

        // La placa recuerda las visitas.
        assertEquals(1, repo.plateHistory("A-123456").size)
        assertEquals(listOf("Lavado completo"), WashItems.parse(repo.washById(t1)!!.items).map { it.name })
        // Sin servicios no hay turno.
        assertTrue(runCatching { repo.saveWashTicket(null, "X1", VehicleType.CARRO, "", "", null, "", "", emptyList()) }.isFailure)
        repo.close()
    }
}
