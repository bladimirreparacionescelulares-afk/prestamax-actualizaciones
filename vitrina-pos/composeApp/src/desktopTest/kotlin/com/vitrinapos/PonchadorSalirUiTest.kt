package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Roles
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.data.setPunchPin
import com.vitrinapos.platform.KioskCameras
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.PonchadorPreview
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Salir del ponchador (el dueño en una iMac puso el PIN del administrador en el teclado y salía "Ese PIN no es de nadie"):
 * el PIN de entrar de un administrador en el teclado ofrece "Salir del ponchador" (y "Ponchar" si también poncha) sin
 * contar como intento malo; "Para salir: PIN del administrador" se toca y pide el PIN; un PIN de nadie sigue contando para
 * la pausa y el PIN de ponchar de un empleado sigue marcando.
 */
@OptIn(ExperimentalTestApi::class)
class PonchadorSalirUiTest {
    private class Kiosk(val g: AppGraph, val admin: Long, val marta: Long) { val r get() = g.repo }

    /** El colmado de las capturas: Bladimir (administrador, PIN de entrar 2468, sin PIN de ponchar) y Marta (PIN de ponchar 8642, sin marcas). */
    private fun sample(tag: String): Kiosk {
        val s = PonchadorShots.sample(tag)
        val r = s.g.repo
        val admin = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }.id
        var marta = 0L
        runBlocking {
            marta = r.saveEmployee(EmployeeDraft(null, "Marta Rosario", jobTitle = "Ayudante"))
            r.setPunchPin(marta, "8642")
        }
        r.currentUser.value = null
        return Kiosk(s.g, admin, marta)
    }

    @AfterTest
    fun clean() { KioskCameras.fake = null; ScanWedge.reset(); TypingFocus.reset() }

    private fun ComposeUiTest.settle(n: Int = 4) { repeat(n) { mainClock.advanceTimeBy(100) } }

    /** Lo que se revisa en otro hilo (el PIN, la marca en la base): se espera con el reloj de la pantalla corriendo poco a poco. */
    private fun ComposeUiTest.waitFor(what: String, step: Long = 20, cond: () -> Boolean) {
        repeat(300) { if (cond()) return; Thread.sleep(15); mainClock.advanceTimeBy(step) }
        assertTrue(cond(), what)
    }

    private fun ComposeUiTest.start(k: Kiosk): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        PonchadorPreview.state = null; PonchadorPreview.now = null; PonchadorPreview.pin = ""
        KioskCameras.fake = { _ -> FakeKioskCamera(PonchadorShots.anaFace) }
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent { App(k.g) { a -> a.kiosk = true; app = a } }
        settle()
        onNodeWithText("Pon tu PIN de ponchar").assertExists()
        return app!!
    }

    /** El resultado (rojo) vuelve solo al teclado a los 4 segundos. */
    private fun ComposeUiTest.backToKeypad() =
        waitFor("volvió al teclado", step = 250) { runCatching { onNodeWithTag("ponchador-tecla-1").assertExists() }.isSuccess }

    private fun ComposeUiTest.type(pin: String) { pin.forEach { onNodeWithTag("ponchador-tecla-$it").performClick(); mainClock.advanceTimeBy(30) } }

    private fun fails(k: Kiosk) = k.r.metaGet("kiosk.fail")?.substringBefore(':')?.toIntOrNull() ?: 0
    private fun adminFails(k: Kiosk) = k.r.metaGet("kiosk.adminFail")?.substringBefore(':')?.toIntOrNull() ?: 0

    @Test
    fun pinDelAdministradorEnElTecladoSale() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-salir-teclado")
        val app = start(k)
        // Un intento malo antes: el PIN bueno del administrador lo borra (y él nunca cuenta como malo).
        type("9999"); onNodeWithTag("ponchador-tecla-Listo").performClick()
        waitFor("PIN de nadie") { fails(k) == 1 }
        onNodeWithText("Ese PIN no es de nadie").assertExists()
        backToKeypad()
        type("2468")
        waitFor("pregunta qué quiere hacer") { runCatching { onNodeWithTag("ponchador-admin-salir").assertExists() }.isSuccess }
        onNodeWithText("Hola, Bladimir").assertExists()
        // No tiene PIN de ponchar ni marcas: solo "Salir del ponchador".
        onNodeWithTag("ponchador-admin-ponchar").assertDoesNotExist()
        onNodeWithText("Ese PIN no es de nadie").assertDoesNotExist()
        assertEquals(0, fails(k), "el PIN del administrador no es un intento malo")
        assertEquals(0, adminFails(k))
        onNodeWithTag("ponchador-admin-salir").performClick()
        settle()
        assertFalse(app.kiosk, "salió del ponchador")
        waitFor("queda apagado el modo ponchador en este equipo") { !k.r.settings.value.kioskOn }
        k.r.close()
    }

    @Test
    fun administradorQuePonchaEligePonchar() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-salir-ponchar")
        runBlocking { k.r.setPunchPin(k.admin, "5050") }
        val app = start(k)
        type("2468")
        waitFor("pregunta qué quiere hacer") { runCatching { onNodeWithTag("ponchador-admin-ponchar").assertExists() }.isSuccess }
        onNodeWithTag("ponchador-admin-salir").assertExists()
        onNodeWithTag("ponchador-admin-ponchar").performClick()
        // La cuenta 3-2-1 con la cámara y la marca.
        waitFor("marcó su entrada", step = 200) { k.r.lastClock(k.admin) != null }
        assertEquals(Attendance.IN, k.r.lastClock(k.admin)!!.kind)
        assertEquals(Ponchador.PIN, k.r.lastClock(k.admin)!!.method)
        assertTrue(app.kiosk, "sigue en el ponchador")
        assertEquals(0, fails(k))
        k.r.close()
    }

    @Test
    fun pinLargoDelAdministradorEnElTeclado() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-salir-largo")
        // El PIN de entrar del dueño (el de la cuenta) puede tener 6 números: antes el teclado se paraba en 4.
        runBlocking { k.r.saveUser(k.admin, "Bladimir Sánchez", "246813", Roles.ADMIN, true) }
        val app = start(k)
        type("2468")
        // Con 4 números que no son de nadie espera por si sigue escribiendo (no sale rojo enseguida).
        Thread.sleep(300); settle(3)
        onNodeWithText("Ese PIN no es de nadie").assertDoesNotExist()
        type("13")
        onNodeWithTag("ponchador-tecla-Listo").performClick()
        waitFor("pregunta qué quiere hacer") { runCatching { onNodeWithTag("ponchador-admin-salir").assertExists() }.isSuccess }
        assertEquals(0, fails(k))
        onNodeWithTag("ponchador-admin-salir").performClick(); settle()
        assertFalse(app.kiosk)
        k.r.close()
    }

    @Test
    fun elCandadoAbreElPinParaSalir() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-salir-candado")
        val app = start(k)
        onNodeWithTag("ponchador-salir").performClick()
        settle()
        onNodeWithText("Pon el PIN de un administrador o de alguien con permiso de Recursos Humanos.").assertExists()
        // Un PIN de empleado no sirve para salir.
        onNodeWithTag("ponchador-admin-pin").performTextInput("8642")
        onNodeWithTag("ponchador-admin-aceptar").performClick(); settle()
        onNodeWithText("PIN incorrecto. Quedan 4 intentos.").assertExists()
        assertTrue(app.kiosk)
        onNodeWithTag("ponchador-admin-pin").performTextInput("2468")
        onNodeWithTag("ponchador-admin-aceptar").performClick(); settle()
        assertFalse(app.kiosk, "salió con el PIN del administrador")
        assertEquals(0, adminFails(k))
        k.r.close()
    }

    @Test
    fun pinDeNadieSigueContandoParaLaPausa() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-salir-pausa")
        val app = start(k)
        for (i in 1..Ponchador.MAX_TRIES) {
            type("1111")
            // Sin tocar Listo: al dejar de escribir se revisa solo.
            mainClock.advanceTimeBy(Ponchador.PIN_IDLE_MS + 100)
            waitFor("intento $i") { fails(k) == i % Ponchador.MAX_TRIES && (i < Ponchador.MAX_TRIES || k.r.metaGet("kiosk.fail")!!.substringAfter(':').toLong() > 0) }
            if (i == 2) onNodeWithText("Después de 5 intentos se pausa 1 minuto").assertExists()
            if (i == 4) onNodeWithText("Te queda 1 intento; después se pausa 1 minuto").assertExists()
            if (i < Ponchador.MAX_TRIES) backToKeypad()
        }
        onNodeWithText("Espera un minuto").assertExists()
        // También cuentan para la pausa del PIN del administrador (adivinarlo en el teclado no es más fácil que en "Para salir").
        assertNotNull(k.r.metaGet("kiosk.adminFail"))
        assertTrue(k.r.metaGet("kiosk.adminFail")!!.substringAfter(':').toLong() > 0)
        assertTrue(app.kiosk)
        k.r.close()
    }

    @Test
    fun pinDeEmpleadoSiguePonchando() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-salir-empleado")
        val app = start(k)
        assertNull(k.r.lastClock(k.marta))
        type("8642")
        waitFor("marcó su entrada", step = 200) { k.r.lastClock(k.marta) != null }
        assertEquals(Attendance.IN, k.r.lastClock(k.marta)!!.kind)
        onNodeWithTag("ponchador-admin-salir").assertDoesNotExist()
        assertEquals(0, fails(k))
        assertTrue(app.kiosk)
        k.r.close()
    }
}
