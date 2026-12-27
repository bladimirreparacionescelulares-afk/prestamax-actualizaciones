package com.vitrinapos

import com.vitrinapos.data.TasaDolar
import com.vitrinapos.data.TasaDolar.Decision
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tasa del dólar automática: las reglas del margen y del 5 % (lo mismo para el panel y para cada negocio). */
class TasaDolarTest {
    @Test
    fun tasaFinalEsLaLeidaMasElMargen() {
        // Los ejemplos de la maqueta.
        assertEquals(6310, TasaDolar.final(6126, 3))   // 61.26 + 3 % = 63.10
        assertEquals(6701, TasaDolar.final(6506, 3))   // 65.06 + 3 % = 67.01
        assertEquals(6249, TasaDolar.final(6126, 2))   // 61.26 + 2 % = 62.49
        assertEquals(6126, TasaDolar.final(6126, 0))
        // El margen va de 0 % a 10 %.
        assertEquals(TasaDolar.final(6000, 10), TasaDolar.final(6000, 25))
        assertEquals(6000, TasaDolar.final(6000, -4))
    }

    @Test
    fun menosDe5PorCientoSePoneSolaY5OMasPregunta() {
        assertEquals(Decision.APPLY, TasaDolar.decide(0, 6126))           // sin una aplicada antes, se pone
        assertEquals(Decision.APPLY, TasaDolar.decide(6126, 6126))
        assertEquals(Decision.APPLY, TasaDolar.decide(6000, 6299))        // 4.98 %
        assertEquals(Decision.ASK, TasaDolar.decide(6000, 6300))          // 5 % justo
        assertEquals(Decision.ASK, TasaDolar.decide(6126, 6506))          // 6.2 % (la maqueta)
        assertEquals(Decision.APPLY, TasaDolar.decide(6000, 5701))        // bajó 4.98 %
        assertEquals(Decision.ASK, TasaDolar.decide(6000, 5700))          // bajó 5 %
        assertEquals("6.2", TasaDolar.pctText(TasaDolar.changePct(6126, 6506)))
        assertEquals("subió", TasaDolar.moved(TasaDolar.changePct(6126, 6506)))
        assertEquals("bajó", TasaDolar.moved(TasaDolar.changePct(6506, 6126)))
    }

    @Test
    fun loGuardadoSeLeeAunqueVengaRaro() {
        assertEquals(TasaDolar.Auto(), TasaDolar.parseAuto(null))
        assertEquals(TasaDolar.Auto(), TasaDolar.parseAuto("no es json"))
        assertEquals(TasaDolar.MARGIN_DEFAULT, TasaDolar.Auto().margin)
        val a = TasaDolar.Auto(true, 2)
        assertEquals(a, TasaDolar.parseAuto(TasaDolar.encodeAuto(a)))
        assertEquals(10, TasaDolar.parseAuto("""{"on":true,"margin":40}""").margin)
        val c = TasaDolar.Cloud(6126, TasaDolar.MARKET, 1_000, 6506, 2_000)
        assertEquals(c, TasaDolar.parseCloud(TasaDolar.encodeCloud(c)))
        assertEquals(TasaDolar.BC, TasaDolar.parseCloud("""{"base":6126,"src":"otra"}""").src)
        // Lo de más que traiga (de una versión más nueva) no estorba.
        assertEquals(6126, TasaDolar.cloud(mapOf(TasaDolar.CLOUD_KEY to """{"base":6126,"nuevo":1}""")).base)
    }
}
