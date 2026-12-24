package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.LocalSeasons
import com.vitrinapos.data.Repository
import com.vitrinapos.data.SeasonsResponse
import com.vitrinapos.data.Seasons
import kotlinx.datetime.LocalDate
import java.io.IOException
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Temporadas: el calendario de RD, cuándo está puesta (hora de RD) y lo que guarda el equipo. */
class TemporadasTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun rd(y: Int, m: Int, day: Int, h: Int, min: Int = 0, s: Int = 0) =
        ZonedDateTime.of(y, m, day, h, min, s, 0, ZoneId.of("America/Santo_Domingo")).toInstant().toEpochMilli()

    @Test
    fun calendarioDeRd2027() {
        assertEquals(d("2027-03-28"), Seasons.easter(2027))
        assertEquals(d("2026-04-05"), Seasons.easter(2026))
        assertEquals(d("2028-04-16"), Seasons.easter(2028))
        assertEquals(d("2027-03-21") to d("2027-03-28"), Seasons.suggested("santa", 2027))
        assertEquals(d("2027-05-24") to d("2027-05-30"), Seasons.suggested("madres", 2027))
        assertEquals(d("2027-07-19") to d("2027-07-25"), Seasons.suggested("padres", 2027))
        assertEquals(d("2027-11-26"), Seasons.blackFriday(2027))
        assertEquals(d("2026-11-27"), Seasons.blackFriday(2026))
        assertEquals(d("2027-11-26") to d("2027-11-29"), Seasons.suggested("black", 2027))
        assertEquals(d("2026-12-01") to d("2027-01-06"), Seasons.suggested("navidad", 2026))
        assertEquals(d("2027-02-20") to d("2027-02-27"), Seasons.suggested("independencia", 2027))
        assertEquals(d("2027-02-07") to d("2027-02-14"), Seasons.suggested("valentin", 2027))
    }

    @Test
    fun proximasFechas() {
        val today = d("2026-12-22")
        // Navidad de este año todavía no termina (hasta el 6 de enero).
        assertEquals(d("2026-12-01") to d("2027-01-06"), Seasons.nextOccurrence("navidad", today))
        assertEquals(d("2027-03-21") to d("2027-03-28"), Seasons.nextOccurrence("santa", today))
        // Black Friday ya pasó: el del año que viene.
        assertEquals(d("2027-11-26") to d("2027-11-29"), Seasons.nextOccurrence("black", today))
        val list = Seasons.upcoming(today)
        assertEquals(8, list.size)
        assertEquals("navidad", list.first().first.key)
        assertTrue(list.zipWithNext().all { (a, b) -> a.second.first <= b.second.first })
    }

    @Test
    fun seQuitaSolaAlTerminarElDiaEnRd() {
        val s = Seasons.resolve(1, "navidad", d("2026-12-01"), d("2027-01-06"))
        assertFalse(Seasons.isActive(s, rd(2026, 11, 30, 23, 59, 59)))
        assertTrue(Seasons.isActive(s, rd(2026, 12, 1, 0, 0, 0)))
        assertTrue(Seasons.isActive(s, rd(2027, 1, 6, 23, 59, 59)))
        assertFalse(Seasons.isActive(s, rd(2027, 1, 7, 0, 0, 0)))
        // 11:30 p. m. del 6 en RD ya es 7 de enero en UTC: sigue puesta (manda la hora de RD).
        assertTrue(Seasons.isActive(s, rd(2027, 1, 6, 23, 30)))
        assertEquals(15, Seasons.daysLeft(s, rd(2026, 12, 22, 10)))
        assertEquals(0, Seasons.daysLeft(s, rd(2027, 1, 6, 20)))
        // Solo en la caja si se eligió "Caja de Vitrina POS".
        val soloPedidos = Seasons.resolve(2, "madres", d("2027-05-24"), d("2027-05-30"), pos = false)
        assertNull(Seasons.activeForPos(listOf(soloPedidos), rd(2027, 5, 25, 12)))
        assertNotNull(Seasons.activeForPedidos(listOf(soloPedidos), rd(2027, 5, 25, 12)))
    }

    @Test
    fun coloresDeLasPlantillas() {
        val n = Seasons.resolve(1, "navidad", d("2026-12-01"), d("2027-01-06"))
        assertEquals("#C62828", n.frame); assertEquals("#B3261E", n.talon1); assertEquals("#8E1B1B", n.talon2)
        assertTrue(n.bow); assertEquals("branch", n.corner); assertEquals("¡Felices fiestas!", n.message)
        // Las demás: el marco y el botón del color del botón; el talón, el degradado de la plantilla.
        val m = Seasons.resolve(2, "madres", d("2027-05-24"), d("2027-05-30"), message = "¡Felicidades, mamá!")
        assertEquals("#D4668D", m.frame); assertEquals("#C2547A", m.talon1); assertEquals("#EB8AA4", m.talon2); assertEquals("¡Felicidades, mamá!", m.message)
        // En los botones dorados la letra va oscura para que se lea.
        assertEquals("#1F1A10", Seasons.resolve(3, "black", d("2027-11-26"), d("2027-11-29")).buttonInk)
        assertEquals("#FFFFFF", m.buttonInk)
        // La mía: con un color muy claro, Vitrina lo oscurece para que la letra blanca se lea.
        val c = Seasons.resolve(4, Seasons.CUSTOM, d("2027-04-01"), d("2027-04-03"), color1 = "#FFF4B0", color2 = "#FFE0E0", emoji = "🎂", name = "Aniversario")
        assertTrue(Seasons.contrastWithWhite(c.talon1) >= 3.0)
        assertEquals("emoji", c.corner); assertEquals("🎂", c.emoji)
        assertEquals("image", Seasons.resolve(5, Seasons.CUSTOM, d("2027-04-01"), d("2027-04-03"), image = "/v1/temporadas/5/imagen?h=ab").corner)
    }

    @Test
    fun loGuardadoEnElEquipoSinInternet() {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("temporadas").toFile()))
        assertTrue(LocalSeasons.cached(r).isEmpty())
        assertTrue(LocalSeasons.due(r))
        assertTrue(LocalSeasons.refresh(r) { throw IOException("sin internet") }.isEmpty())
        val now = rd(2026, 12, 22, 10)
        val navidad = Seasons.resolve(1, "navidad", d("2026-12-01"), d("2027-01-06"))
        val vieja = Seasons.resolve(9, "black", d("2026-11-27"), d("2026-11-30"))
        assertEquals(listOf(navidad), LocalSeasons.refresh(r, now) { SeasonsResponse(now, listOf(navidad, vieja)) })
        assertFalse(LocalSeasons.due(r, now + 60_000))
        assertTrue(LocalSeasons.due(r, now + LocalSeasons.EVERY_MS))
        // Sin internet después: queda lo guardado y la temporada se quita sola a su hora.
        val later = rd(2027, 1, 7, 0, 1)
        val kept = LocalSeasons.refresh(r, later) { throw IOException("sin internet") }
        assertEquals(listOf(navidad), kept)
        assertNull(Seasons.activeForPos(kept, later))
        assertNotNull(Seasons.activeForPos(kept, now))
        r.close()
    }

    @Test
    fun elInterruptorDelNegocioVaEnLaConfiguracion() {
        assertTrue(AppSettings().seasonDesigns)
        assertFalse(AppSettings.fromMap(AppSettings().copy(seasonDesigns = false).toMap()).seasonDesigns)
        assertTrue(AppSettings.fromMap(emptyMap()).seasonDesigns)
        assertFalse("seasonDesigns" in AppSettings.LOCAL_KEYS)
    }
}
