package com.vitrinapos

import com.vitrinapos.data.Repository
import com.vitrinapos.data.TasaDolar
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Una pantalla de Configuración abierta desde antes no devuelve la tasa de PayPal que puso la nube ("Sola cada día"). */
class TasaDolarGuardarTest {
    private suspend fun Repository.waitRate(cents: Long) {
        repeat(100) { if (settings.value.payPaypalRate == cents) return; delay(20) }
        assertEquals(cents, settings.value.payPaypalRate)
    }

    private fun repo(n: String) = Repository(ServerLikePlatform(Files.createTempDirectory(n).toFile()))

    @Test
    fun conLaTasaSolaUnaPantallaViejaNoLaDevuelve() = runBlocking {
        val r = repo("tasa-guardar-auto")
        r.savePayRate(auto = TasaDolar.Auto(on = true, margin = 3), rate = 6_113)
        r.waitRate(6_113)
        val vieja = r.settings.value          // la pantalla se abrió con la tasa de ayer
        r.savePayRate(rate = 6_310)           // a las 7:00 a. m. la nube pone la de hoy
        r.waitRate(6_310)
        r.saveSettings(vieja.copy(businessName = "Spa Armonía"))
        repeat(20) { delay(20) }
        assertEquals(6_310, r.currentSettings().payPaypalRate)
        assertEquals("Spa Armonía", r.currentSettings().businessName)
        r.close()
    }

    @Test
    fun aManoSeGuardaComoAntes() = runBlocking {
        val r = repo("tasa-guardar-mano")
        r.savePayRate(rate = 6_113)
        r.waitRate(6_113)
        r.saveSettings(r.settings.value.copy(payPaypalRate = 6_200))
        repeat(20) { delay(20) }
        assertEquals(6_200, r.currentSettings().payPaypalRate)
        r.close()
    }
}
