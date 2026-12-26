package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItem
import com.vitrinapos.data.WashMembers
import com.vitrinapos.data.WashPlan
import com.vitrinapos.data.WashPlanSale
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.WashItems
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Membresías y paquetes de lavados: vender, usar, límites, renovar y anular. */
class WashMembersTest {
    @Test
    fun membresias() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("socios").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero", onboarded = true, requireCash = false).copy(
                washers = "Pedro:20")))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val sv = repo.washServices(repo.products.first { it.size >= 5 })
            val completo = sv.first { it.name == "Lavado completo" }; val encerado = sv.first { it.name == "Encerado" }
            fun item(p: com.vitrinapos.db.Product, t: VehicleType = VehicleType.YIPETA) = WashItem(p.id, p.name, WashPrices.parse(p.washPrices)!!.priceFor(t, p.price), 30)
            // El plan: Club Oro, 2 lavados completos al mes, carro y yipeta, 1 placa, 1 por día.
            val oro = repo.saveProduct(ProductDraft(null, "Club Oro", "", null, null, 0, 180_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true,
                washPlan = WashPlan(monthly = true, washes = 2, services = listOf(completo.id), sizes = listOf("CARRO", "YIPETA"), plates = 1, perDay = 1)))
            val maria = repo.saveClient(null, "María Pérez", "8095550199", "", "", "", "")
            val client = repo.db.clientQueries.selectById(maria).executeAsOne()
            val plan = repo.db.productQueries.selectById(oro).executeAsOne()
            assertEquals(listOf("Club Oro"), repo.washPlans(repo.products.first { l -> l.any { it.id == oro } }).map { it.name })
            // Sin cliente no se vende.
            assertTrue(runCatching { repo.recordSale(listOf(CartLine.of(plan)), null, 0, PaymentMethods.CASH, 180_000, null, washPlan = WashPlanSale(oro, listOf("A123456"))) }.isFailure)
            val sale1 = repo.recordSale(listOf(CartLine.of(plan)), client, 0, PaymentMethods.CASH, 180_000, null, washPlan = WashPlanSale(oro, listOf("a 123-456")))
            val m = assertNotNull(repo.washMemberForPlate("A123456"))
            assertEquals(2L, m.washes); assertEquals(0L, m.used); assertTrue(m.paidUntil > Time.now() + 27 * 86_400_000L)
            // Otro socio no puede tener la misma placa.
            assertTrue(runCatching { repo.recordSale(listOf(CartLine.of(plan)), client, 0, PaymentMethods.CASH, 180_000, null, washPlan = WashPlanSale(oro, listOf("A123456"))) }.isFailure)

            // Usar la membresía: el completo sale en 0 (con su precio de lista) y el encerado se cobra.
            val t1 = repo.washById(repo.saveWashTicket(null, "A123456", VehicleType.YIPETA, "", "", client, "", "", listOf(item(completo), item(encerado)), memberId = m.id))!!
            assertEquals(45_000L, t1.total)
            val covered = WashItems.parse(t1.items).first { it.productId == completo.id }
            assertEquals(0L, covered.price); assertEquals(60_000L, covered.listPrice)
            assertEquals(1L, repo.washMemberById(m.id)!!.used)
            // Máximo 1 por día; otra placa no; un camión no.
            assertTrue(runCatching { repo.saveWashTicket(null, "A123456", VehicleType.YIPETA, "", "", client, "", "", listOf(item(completo)), memberId = m.id) }.isFailure)
            assertTrue(runCatching { repo.saveWashTicket(null, "B999999", VehicleType.YIPETA, "", "", client, "", "", listOf(item(completo)), memberId = m.id) }.isFailure)
            // Si se cancela el turno, el lavado vuelve.
            repo.setWashStatus(t1.id, WashStatus.CANCELLED)
            assertEquals(0L, repo.washMemberById(m.id)!!.used)
            // Ya cancelado, puede volver a usarla hoy; el lavador cobra comisión sobre el precio de lista.
            val t2 = repo.saveWashTicket(null, "A123456", VehicleType.YIPETA, "", "", client, "", "", listOf(item(completo)), memberId = m.id)
            repo.setWashStatus(t2, WashStatus.WASHING, 0, "Pedro"); repo.setWashStatus(t2, WashStatus.READY)
            val today = Time.startOfDay()
            assertEquals(12_000L, repo.washerReport(today, Time.addDays(today, 1)).first { it.name == "Pedro" }.commission)

            // Carnet: código "S-XXXX" y clave desde que se vende; se encuentra por lo escaneado (el código solo o su enlace).
            val card = repo.washMemberCard(m.id)
            assertTrue(Regex("S-[2-9A-HJ-NP-Z]{4}").matches(card.first) && card.second.length >= 12, card.toString())
            assertEquals(card, repo.washMemberCard(m.id), "el carnet no cambia al volver a pedirlo")
            assertEquals(card.first, WashMembers.codeIn("https://reservas.ejemplo.do/lavadero/s/${card.first}?k=${card.second}"))
            assertEquals(card.first, WashMembers.codeIn(card.first.lowercase()))
            assertEquals(null, WashMembers.codeIn("L034-7K3P"))
            assertEquals(m.id, repo.washMemberByCode(card.first)!!.id)
            // Aviso de renovación: se anota y el mensaje lleva sus datos.
            assertEquals(null, repo.washMemberById(m.id)!!.remindedAt)
            repo.markWashReminded(m.id)
            assertTrue((repo.washMemberById(m.id)!!.remindedAt ?: 0) >= Time.startOfDay())
            val msg = WashMembers.renewMessage("", "María", "Club Oro", "Lavadero", "A123456", "4/1/2027", "RD$1,800.00", "Tu carnet: x/s/${card.first}")
            assertTrue("María" in msg && "Club Oro" in msg && "A123456" in msg && "RD$1,800.00" in msg && card.first in msg, msg)
            // Reporte del mes: lo vendido en planes, el socio nuevo y los lavados cubiertos con su valor normal.
            val rep = repo.washMembersReport(Time.startOfMonth(Time.now()), Time.addDays(Time.startOfDay(), 1))
            assertEquals(180_000L, rep.income)
            assertEquals(1, rep.newMembers)
            assertEquals(1, rep.washesUsed)
            assertTrue(rep.coveredValue > 0)

            // Renovar: el mes se suma desde donde terminaba y el uso vuelve a 0.
            val before = repo.washMemberById(m.id)!!
            val sale2 = repo.recordSale(listOf(CartLine.of(plan)), client, 0, PaymentMethods.CASH, 180_000, null, washPlan = WashPlanSale(oro, emptyList(), m.id))
            val renewed = repo.washMemberById(m.id)!!
            assertEquals(0L, renewed.used); assertTrue(renewed.paidUntil > before.paidUntil + 27 * 86_400_000L)
            // Anular la renovación: vuelve a como estaba.
            repo.voidSale(sale2, "Prueba")
            val back = repo.washMemberById(m.id)!!
            assertEquals(before.paidUntil, back.paidUntil); assertEquals(before.used, back.used)
            // Anular la venta original: la membresía queda cancelada.
            repo.voidSale(sale1, "Prueba")
            assertEquals(WashMembers.CANCELLED, repo.washMemberById(m.id)!!.status)
            assertEquals(null, repo.washMemberForPlate("A123456"))
        }
    }
}
