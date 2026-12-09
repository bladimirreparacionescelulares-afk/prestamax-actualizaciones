package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Time
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Membresías que se cobran solas (Cobros 2 · Parte B): lo que la app decide sin la nube. */
class MembresiasSolasTest {
    @Test
    fun cuentasConLaMarcaDelApiSiguenSiendoLegiblesParaAppsViejas() {
        val l = Payments.parseAccounts("AZUL:REAL:0035:V;PAYPAL:TEST:abcd;CARDNET:TEST:1234")
        assertTrue(l.first { it.provider == Payments.AZUL }.vault)
        assertFalse(l.first { it.provider == Payments.PAYPAL }.vault)
        assertEquals("AZUL:REAL:0035:V;PAYPAL:TEST:abcd;CARDNET:TEST:1234", Payments.formatAccounts(l))
        // Una app de antes solo lee proveedor, ambiente y los últimos 4: con ":V" al final no cambia nada para ella.
        assertEquals(listOf("AZUL", "REAL", "0035"), "AZUL:REAL:0035:V".split(':').take(3))
    }

    @Test
    fun conQueSeCobraSolo() {
        val s = AppSettings()
        assertTrue(Payments.autoProviders(s).isEmpty())
        assertFalse(Payments.autoOn(s.copy(payAutoMembers = true)), "sin pasarela no se cobra solo")
        // Azul sin su API no sirve; con ella sí. CardNET no guarda tarjetas. PayPal necesita la tasa del dólar.
        assertTrue(Payments.autoProviders(s.copy(payAccounts = "AZUL:REAL:0035;CARDNET:REAL:1")).isEmpty())
        assertEquals(listOf(Payments.AZUL), Payments.autoProviders(s.copy(payAccounts = "AZUL:REAL:0035:V")))
        assertTrue(Payments.autoProviders(s.copy(payAccounts = "PAYPAL:REAL:x")).isEmpty())
        assertEquals(listOf(Payments.PAYPAL), Payments.autoProviders(s.copy(payAccounts = "PAYPAL:REAL:x", payPaypalRate = 6000)))
        assertEquals(Payments.PRACTICE, Payments.autoCardProvider(s.copy(payPractice = true)))
        // El interruptor viene apagado: aunque haya pasarela, no se cobra hasta que el dueño lo encienda.
        assertFalse(Payments.autoOn(s.copy(payAccounts = "AZUL:REAL:0035:V")))
        assertTrue(Payments.autoOn(s.copy(payAccounts = "AZUL:REAL:0035:V", payAutoMembers = true)))
        // El interruptor viaja con la configuración (con su valor por defecto si una app vieja no lo manda).
        assertEquals("false", s.toMap()["payAutoMembers"])
    }

    @Test
    fun vencimientoDeLaTarjeta() {
        val d = Time.local(Time.now()).date
        val thisMonth = "${d.year}${d.monthNumber.toString().padStart(2, '0')}"
        assertFalse(Payments.cardExpired(thisMonth, Time.now()), "vale hasta el último día de su mes")
        assertTrue(Payments.cardExpired(thisMonth, Time.now() + 40L * 86_400_000L))
        assertTrue(Payments.cardExpired("202401", Time.now()))
        assertFalse(Payments.cardExpired("", Time.now()))
        assertEquals("08/28", Payments.expiresText("202808"))
        assertEquals("Visa ••1177", Payments.cardLabel("Visa", "1177"))
        val msg = Payments.autoLinkMessage("María Peña", "Lavadero El Brillo", "Lavado ilimitado", "https://x/m/1-ABC")
        assertTrue(msg.startsWith("Hola María") && "https://x/m/1-ABC" in msg)
        assertTrue(Payments.autoConsent("Lavadero El Brillo", "Lavado ilimitado").startsWith("Guardar mi tarjeta para renovar sola cada mes. "))
    }
}
