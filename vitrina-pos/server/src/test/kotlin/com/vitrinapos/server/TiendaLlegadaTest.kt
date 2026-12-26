package com.vitrinapos.server

import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Vitrina Pedidos (diseño nuevo): la hora en que llega el pedido, en horas del reloj, y la oferta destacada en el ajuste. */
class TiendaLlegadaTest {
    private fun at(h: Int, m: Int) = LocalDate.now().atTime(LocalTime.of(h, m)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun horaDeLlegada() {
        // Aceptado a las 4:12 p. m. con 40-60 min: entre 4:50 y 5:15 (redondeado a 5 minutos hacia afuera).
        val (a, z) = Tienda.arrival(at(16, 12), "40-60", now = at(16, 13))!!
        assertEquals(at(16, 50), a); assertEquals(at(17, 15), z)
        assertEquals("4:50 – 5:15 p. m.", Tienda.windowText(a, z))
        assertEquals("4:50–5:15", Tienda.windowText(a, z, short = true))
        // Cruza el mediodía: a. m. y p. m. en los dos lados.
        val (b, y) = Tienda.arrival(at(11, 30), "20-40", now = at(11, 31))!!
        assertEquals("11:50 a. m. – 12:10 p. m.", Tienda.windowText(b, y))
        // Ya pasó la hora o el tiempo no se entiende: no se dice una hora (sale "Ya casi llega").
        assertNull(Tienda.arrival(at(16, 12), "40-60", now = at(17, 20)))
        assertNull(Tienda.arrival(at(16, 12), "pronto", now = at(16, 13)))
    }

    @Test
    fun ofertaDestacadaEnElAjuste() {
        val c = Shop.parse(Shop.encode(ShopConfig(featuredTitle = "  Envío gratis  ", featuredText = "x".repeat(200))))
        assertEquals("Envío gratis", c.featuredTitle)
        assertEquals(Shop.FEATURED_TEXT_MAX, c.featuredText.length)
        // Sin oferta no se guarda nada nuevo (los ajustes de antes leen igual).
        assertEquals("", Shop.parse(Shop.encode(ShopConfig())).featuredTitle)
        assertEquals(false, Shop.encode(ShopConfig()).contains("featured"))
    }
}
