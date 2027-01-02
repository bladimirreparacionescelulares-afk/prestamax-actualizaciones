package com.vitrinapos

import com.vitrinapos.data.CashCounts
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_CASH_COUNT
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Caja: "Anotar conteo (sin cerrar)" guarda lo contado, lo que debía haber y quién contó, sin mover dinero (lo que debe
 * haber, el flujo de dinero y el cierre no cambian) y la caja sigue abierta; viaja a los otros equipos. Y cómo se describe
 * cada caja abierta en Caja y bancos (el nombre del equipo y las que se quedaron abiertas de otros días).
 */
class CajaConteoTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private fun Repository.session() = db.cashSessionQueries.selectOpen(deviceId).executeAsOne()

    @Test
    fun anotarConteoNoMueveDineroYLaCajaSigueAbierta(): Unit = runBlocking {
        val r = repo("conteo")
        r.openCashSession(100_000)
        r.cashMove(CashMoveType.IN, 20_000, "Cambio")
        r.cashMove(CashMoveType.EXPENSE, 10_000, "comida")
        val s = r.session()
        assertEquals(110_000, r.expectedCash(s))
        val (from, to) = Time.startOfDay() to Time.addDays(Time.startOfDay(), 1)
        val flowBefore = r.moneyFlow(from, to)

        // Faltan RD$50: se anota con su nota; no se toca el dinero.
        val id = r.cashCount(105_000, "faltó un cambio")
        val c = r.db.cashSessionQueries.countById(id).executeAsOne()
        assertEquals(s.id, c.sessionId)
        assertEquals(105_000, c.counted)
        assertEquals(110_000, c.expected)
        assertEquals("faltó un cambio", c.note)
        assertEquals("Bladimir", c.userName)
        assertEquals("faltaban RD$50.00", CashCounts.status(c.counted, c.expected, "RD$"))
        assertEquals("Conteo de prueba · ${Time.time(c.createdAt)} · contó RD$1,050.00 · faltaban RD$50.00", CashCounts.line(c, "RD$"))
        assertEquals(110_000, r.expectedCash(r.session()))
        assertEquals(null, r.session().closedAt)

        // Sale en los movimientos de la caja, aparte: no cuenta como entrada ni salida.
        val sm = r.cashSummary(r.session())
        assertEquals(1, sm.counts.size)
        assertEquals(2, sm.moves.size)
        assertEquals(20_000, sm.ins)
        assertEquals(10_000, sm.outs)
        assertEquals(110_000, sm.expected)
        assertEquals(flowBefore.toString(), r.moneyFlow(from, to).toString())
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any {
            it.action == "Anotó un conteo de la caja (sin cerrar)" && it.detail.contains("faltaban RD$50.00")
        })

        // Otro conteo que cuadra, y el cierre compara con lo de siempre.
        r.cashCount(110_000)
        assertEquals(listOf("faltaban RD$50.00", "cuadraba"), r.cashSummary(r.session()).counts.map { CashCounts.status(it.counted, it.expected, "RD$") })
        r.closeCashSession(r.session(), 110_000, "")
        val closed = r.db.cashSessionQueries.selectById(s.id).executeAsOne()
        assertEquals(110_000, closed.expectedAmount)
        assertEquals(2, r.cashSummary(closed).counts.size)
        // Con la caja cerrada no se anota.
        assertFailsWith<RuleException> { r.cashCount(1_000) }
        assertFailsWith<RuleException> { r.applyLocal(Op.CashCount(r.deviceId, -1)) }
        r.close()
    }

    @Test
    fun reglasYSinInternet() {
        assertEquals(listOf(Permission.CASH), OpRules.permissionFor(Op.CashCount("x", 1)))
        assertTrue(OfflineQueue.allowed(Op.CashCount("x", 1)))
        assertTrue(NET_LEVEL >= NET_LEVEL_CASH_COUNT)
        assertTrue(CashCounts.needsNewPrincipal(Op.CashCount("x", 1)))
        assertFalse(CashCounts.needsNewPrincipal(Op.CashMove("x", CashMoveType.IN, 1, "a", "b")))
        assertEquals("sobraban RD$20.00", CashCounts.status(102_000, 100_000, "RD$"))
    }

    @Test
    fun viajaAOtroEquipo(): Unit = runBlocking {
        val cloud = repo("conteo-nube")
        cloud.openCashSession(50_000)
        val id = cloud.cashCount(50_000, "a media mañana")
        val device = Repository(ServerLikePlatform(dir("conteo-equipo")))
        val page = cloud.changesPage(0, 1_000_000, false)
        assertTrue("cashCount" in page.changes.map { it.t }.toSet())
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        val c = device.db.cashSessionQueries.countById(id).executeAsOne()
        assertEquals(50_000, c.expected)
        assertEquals("a media mañana", c.note)
        assertEquals("50000", RowCodec.read(cloud.driver, "cashCount", id.toString())!!["counted"]!!.jsonPrimitive.content)
        device.close(); cloud.close()
    }

    @Test
    fun cajasAbiertasDeOtrosDias(): Unit = runBlocking {
        val r = repo("cajas-abiertas")
        r.metaPut("deviceName", "imac-de-bladi")
        r.openCashSession(0)
        val today = Time.startOfDay()
        val now = today + 15 * 3_600_000L
        // Otro equipo abrió ayer a las 9:05 y nadie la cerró.
        r.applyLocal(Op.OpenCash(20_000, "laptop", "Bladimir", at = Time.addDays(today, -1) + (9 * 60 + 5) * 60_000L), device = "Laptop")
        val ov = r.moneyOverview()
        val mine = ov.accounts.first { it.deviceId == r.deviceId }
        val laptop = ov.accounts.first { it.deviceId == "laptop" }
        assertEquals("imac-de-bladi", mine.deviceName)
        assertEquals("Laptop", laptop.deviceName)
        assertEquals(listOf("laptop"), ov.staleCash().map { it.deviceId })
        assertEquals(20_000, ov.inCash)
        assertEquals("Abierta ayer 9:05 a. m.", CashCounts.openedLine(laptop.session!!.openedAt, null, now))
        assertEquals("Abierta hoy 10:14 a. m.", CashCounts.openedLine(today + (10 * 60 + 14) * 60_000L, null, now))
        assertEquals("Última venta 1:02 p. m.", CashCounts.openedLine(today + 10 * 3_600_000L, today + (13 * 60 + 2) * 60_000L, now))
        val fiveDays = Time.addDays(today, -5) + 8 * 3_600_000L
        assertTrue(CashCounts.openedLine(fiveDays, null, now).endsWith(" · hace 5 días"))
        assertTrue(CashCounts.openedLine(Time.addDays(today, -9), null, now).let { it.startsWith("Abierta el ") && it.contains(" de ") && it.endsWith("hace 9 días") })
        assertFalse(CashCounts.stale(today + 60_000L, now))
        r.close()
    }
}
