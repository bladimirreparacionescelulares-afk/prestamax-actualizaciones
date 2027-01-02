package com.vitrinapos

import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.accountantSheets
import com.vitrinapos.data.debtRows
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * El calendario de los campos de fecha (escribir y leer la fecha, el mes en cuadrícula que empieza en domingo, los atajos y la
 * fecha en palabras) y el motivo "Otro" de las deudas (lo escrito es lo que se guarda y sale en la lista, la ficha y el paquete del contador).
 */
class CalendarioYMotivoTest {

    @Test
    fun escribirYLeerLaFecha() {
        val d = LocalDate(2026, 12, 21)
        assertEquals("21/12/2026", DatePick.format(d))
        assertEquals("12/2026", DatePick.format(d, DatePick.Format.MONTH))
        assertEquals("21/12", DatePick.format(d, DatePick.Format.DAY_MONTH))
        assertEquals(d, DatePick.parse("21/12/2026"))
        assertEquals(LocalDate(2026, 1, 5), DatePick.parse("5/1/2026"))
        assertNull(DatePick.parse("31/02/2026"))
        assertNull(DatePick.parse("21-12-2026"))
        assertEquals(LocalDate(2028, 3, 1), DatePick.parse("03/2028", DatePick.Format.MONTH))
        assertEquals(LocalDate(2026, 12, 4), DatePick.parse("4/12", DatePick.Format.DAY_MONTH, 2026))
        assertEquals(LocalDate(2000, 2, 29), DatePick.parse("29/2", DatePick.Format.DAY_MONTH, 2026), "el 29 de febrero vale como cumpleaños")
        assertEquals("21/12/2026", DatePick.typed("21/12/2026xx99"))
        assertEquals("03/2028", DatePick.typed("03/20289", DatePick.Format.MONTH))
    }

    @Test
    fun laFechaEnPalabras() {
        assertEquals("lunes 21 dic 2026", DatePick.big(LocalDate(2026, 12, 21)))
        assertEquals("domingo 27 dic 2026", DatePick.big(LocalDate(2026, 12, 27)))
        assertEquals("marzo 2028", DatePick.big(LocalDate(2028, 3, 1), DatePick.Format.MONTH))
        assertEquals("4 de diciembre", DatePick.big(LocalDate(2026, 12, 4), DatePick.Format.DAY_MONTH))
        assertEquals("diciembre 2026", DatePick.monthTitle(2026, 12))
        assertEquals("vie 25 dic", DatePick.dayShort(LocalDate(2026, 12, 25)))
        assertEquals("mié 23 dic", DatePick.dayShort(LocalDate(2026, 12, 23)))
        assertEquals("5 ene", DatePick.dayMonth(LocalDate(2027, 1, 5)))
    }

    @Test
    fun elMesEmpiezaEnDomingo() {
        // Diciembre 2026 empieza un martes: dos casillas vacías (domingo y lunes) y 31 días → 5 semanas.
        val w = DatePick.weeks(2026, 12)
        assertEquals(5, w.size)
        assertTrue(w.all { it.size == 7 })
        assertEquals(listOf(null, null), w[0].take(2))
        assertEquals(LocalDate(2026, 12, 1), w[0][2])
        assertEquals(LocalDate(2026, 12, 31), w[4][4])
        assertEquals(listOf("D", "L", "M", "M", "J", "V", "S"), DatePick.weekLetters)
        // Febrero 2026 empieza en domingo y tiene 28 días: 4 semanas justas.
        assertEquals(4, DatePick.weeks(2026, 2).size)
        assertEquals(LocalDate(2026, 2, 1), DatePick.weeks(2026, 2)[0][0])
        assertEquals(2027 to 1, DatePick.shiftMonth(2026, 12, 1))
        assertEquals(2025 to 12, DatePick.shiftMonth(2026, 1, -1))
    }

    @Test
    fun atajosYLimites() {
        val today = LocalDate(2026, 12, 21)
        assertEquals(listOf("Hoy" to today, "Ayer" to LocalDate(2026, 12, 20), "Hace 1 semana" to LocalDate(2026, 12, 14)), DatePick.quick(today, future = false))
        assertEquals(listOf("Hoy" to today, "En 15 días" to LocalDate(2027, 1, 5), "En 1 mes" to LocalDate(2027, 1, 21)), DatePick.quick(today, future = true))
        assertEquals("En 6 meses", DatePick.quick(today, true, DatePick.Format.MONTH).first().first)
        assertTrue(DatePick.allowed(today, today, null))
        assertFalse(DatePick.allowed(LocalDate(2026, 12, 20), today, null))
        assertFalse(DatePick.allowed(LocalDate(2026, 12, 23), null, LocalDate(2026, 12, 22)))
        assertNull(DatePick.problem("", DatePick.Format.DAY, null, null, today))
        assertEquals("Escríbela así: 21/12/2026", DatePick.problem("40/12/2026", DatePick.Format.DAY, null, null, today))
        assertEquals("Desde el 21/12/2026", DatePick.problem("20/12/2026", DatePick.Format.DAY, today, null, today))
        assertNull(DatePick.problem("22/12/2026", DatePick.Format.DAY, today, null, today))
    }

    @Test
    fun elMotivoOtro() {
        assertEquals(listOf("Fiado de antes", "Le presté", "Le vendí algo", "Otro"), Debts.reasonsFor(Debts.OLD))
        assertEquals(Debts.reasons, Debts.reasonsFor(Debts.PERSONAL))
        assertTrue(Debts.reasonsFor(Debts.LOAN).isEmpty())
        assertEquals("Le presté", Debts.reasonToSave("Le presté", "lo que sea"))
        assertNull(Debts.reasonToSave(Debts.OTHER, "   "), "Otro sin escribir no se puede guardar")
        assertEquals("Le arreglé la pantalla", Debts.reasonToSave(Debts.OTHER, "  Le arreglé   la pantalla "))
        assertEquals(Debts.OTHER_MAX, Debts.reasonToSave(Debts.OTHER, "x".repeat(200))!!.length)
        assertTrue(Debts.isWrittenReason(Debts.OLD, "Le arreglé la pantalla"))
        assertFalse(Debts.isWrittenReason(Debts.OLD, "Fiado de antes"))
        assertEquals("Préstamo", Debts.reasonLabel(Debts.LOAN, ""))
        assertEquals("Fiado de antes", Debts.reasonLabel(Debts.OLD, ""))
        assertEquals("Personal", Debts.reasonLabel(Debts.PERSONAL, ""))
        assertEquals("✏️", Debts.reasonIcon("Le arreglé la pantalla"))
    }

    @Test
    fun loEscritoSeGuardaYSaleEnElPaqueteDelContador() = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("motivo-otro").toFile()))
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Bladi Tech"))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val c = r.saveClient(null, "Luis Gómez", "8095550155", "", "", "", "")
        r.openCashSession(500_000)
        val today = Time.local(Time.now()).date
        val why = "Le arreglé la pantalla y quedó en pagar"
        r.saveDebt(Debts.OLD, c, "Luis Gómez", 250_000, today, reason = why)
        r.saveDebt(Debts.LOAN, c, "Luis Gómez", 100_000, today, reason = "no va", source = Debts.FROM_CASH)
        val rows = r.debtRows(false)
        val old = rows.first { it.d.kind == Debts.OLD }
        assertEquals(why, old.d.reason)
        assertEquals("", rows.first { it.d.kind == Debts.LOAN }.d.reason, "el préstamo del negocio no lleva motivo")
        assertTrue(Debts.summaryLine(old).startsWith(why))
        val sheet = r.accountantSheets(today.year, today.monthNumber, setOf("cuentas")).first { it.first == "Por cobrar" }.second
        assertTrue(sheet.any { row -> row.first() == "Me debía de antes · $why" }, "el porqué sale en Por cobrar del contador: $sheet")
        r.close()
    }
}
