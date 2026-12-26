package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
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
import com.vitrinapos.platform.DesktopKiosk
import com.vitrinapos.platform.KioskCameras
import com.vitrinapos.platform.KioskExit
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
 * contar como intento malo; la pantalla no dice cómo salir (ni "Para salir: PIN del administrador" ni el candado); cerrar
 * la ventana (Alt+F4, la ✕) pide el PIN de un administrador y queda en la actividad; un PIN de nadie sigue contando para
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
    fun clean() { KioskCameras.fake = null; ScanWedge.reset(); TypingFocus.reset(); KioskExit.asked.value = false; KioskExit.close = {}; DesktopKiosk.full.value = false }

    private fun ComposeUiTest.settle(n: Int = 4) { repeat(n) { mainClock.advanceTimeBy(100) } }

    /** Lo que se revisa en otro hilo (el PIN, la marca en la base): se espera con el reloj de la pantalla corriendo poco a poco. */
    private fun ComposeUiTest.waitFor(what: String, step: Long = 20, cond: () -> Boolean) {
        repeat(300) { if (cond()) return; Thread.sleep(15); mainClock.advanceTimeBy(step) }
        assertTrue(cond(), what)
    }

    /**
     * La configuración y los usuarios de la app (los flujos) se ponen al día en otro hilo un instante después de guardar: con
     * la suite completa a veces todavía no tenían el PIN de Marta o el ajuste recién cambiado. Se espera a que estén como la base.
     */
    private fun ComposeUiTest.caughtUp(k: Kiosk) = waitFor("la app se puso al día con la base") {
        k.r.users.value == k.r.db.appUserQueries.selectAll().executeAsList() && k.r.settings.value.toMap() == k.r.currentSettings().toMap()
    }

    private fun ComposeUiTest.start(k: Kiosk): AppState {
        caughtUp(k)
        ScanWedge.reset(); TypingFocus.reset()
        PonchadorPreview.state = null; PonchadorPreview.now = null; PonchadorPreview.pin = ""
        KioskCameras.fake = { _ -> FakeKioskCamera(PonchadorShots.anaFace) }
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent { App(k.g) { a -> a.kiosk = true; app = a } }
        settle()
        waitFor("se ve el teclado del ponchador") { runCatching { onNodeWithText("Pon tu PIN de ponchar").assertExists() }.isSuccess }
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
    fun noDiceComoSalir() = runDesktopComposeUiTest(width = 1440, height = 900) {
        // Lo pidió el dueño: ni el botón "Para salir: PIN del administrador" ni el candado; a los empleados no se les dice.
        val k = sample("ponchador-sin-pista")
        start(k)
        onNodeWithTag("ponchador-salir").assertDoesNotExist()
        onAllNodesWithText("Para salir", substring = true).assertCountEquals(0)
        onAllNodesWithText("PIN del administrador", substring = true).assertCountEquals(0)
        k.r.close()
    }

    @Test
    fun noDiceComoSalirEnElCelular() = runDesktopComposeUiTest(width = 412, height = 915) {
        val k = sample("ponchador-sin-pista-celular")
        start(k)
        onNodeWithTag("ponchador-salir").assertDoesNotExist()
        onAllNodesWithText("Para salir", substring = true).assertCountEquals(0)
        k.r.close()
    }

    /** Alt+F4 o la ✕ con el ponchador abierto: "Este equipo es el ponchador" y solo cierra con el PIN de un administrador. */
    @Test
    fun cerrarLaVentanaPideElPin() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-cerrar")
        var closed = 0
        KioskExit.close = { closed++ }
        val app = start(k)
        assertTrue(DesktopKiosk.full.value, "el ponchador está a la vista")
        DesktopKiosk.closeRequest(k.r.settings.value) { closed += 100 }
        settle()
        assertTrue(KioskExit.asked.value, "no se cierra: pide el PIN")
        onNodeWithText("Este equipo es el ponchador").assertExists()
        onNodeWithText("Queda anotado en la actividad: quién cerró el ponchador y a qué hora.").assertExists()
        // El PIN de ponchar de un empleado no sirve.
        onNodeWithTag("ponchador-cerrar-pin").performTextInput("8642")
        onNodeWithTag("ponchador-cerrar-ok").performClick(); settle()
        onNodeWithText("PIN incorrecto. Quedan 4 intentos.").assertExists()
        assertEquals(0, closed)
        assertEquals(1, adminFails(k))
        // El del administrador cierra y queda en la actividad (quién y qué ponchador).
        onNodeWithTag("ponchador-cerrar-pin").performTextInput("2468")
        onNodeWithTag("ponchador-cerrar-ok").performClick()
        waitFor("cerró la app") { closed == 1 }
        assertFalse(KioskExit.asked.value)
        assertEquals(0, adminFails(k))
        val a = runBlocking { k.r.activity(0, Long.MAX_VALUE) }.first { it.action == Ponchador.CLOSED_ACTION }
        assertTrue(a.detail.startsWith("Bladimir"), a.detail)
        assertTrue(app.kiosk, "el ponchador sigue encendido: al abrir vuelve a la pantalla de marcar")
        k.r.close()
    }

    @Test
    fun cancelarSigueEnElPonchador() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-cerrar-cancelar")
        var closed = false
        KioskExit.close = { closed = true }
        val app = start(k)
        DesktopKiosk.closeRequest(k.r.settings.value) { closed = true }
        settle()
        onNodeWithTag("ponchador-cerrar-cancelar").performClick(); settle()
        assertFalse(KioskExit.asked.value)
        onNodeWithText("Este equipo es el ponchador").assertDoesNotExist()
        assertFalse(closed)
        assertTrue(app.kiosk)
        onNodeWithText("Pon tu PIN de ponchar").assertExists()
        k.r.close()
    }

    @Test
    fun cincoPinMalosParaCerrarPausan() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-cerrar-pausa")
        var closed = false
        KioskExit.close = { closed = true }
        start(k)
        DesktopKiosk.closeRequest(k.r.settings.value) { closed = true }
        settle()
        repeat(Ponchador.MAX_TRIES) {
            onNodeWithTag("ponchador-cerrar-pin").performTextInput("1111")
            onNodeWithTag("ponchador-cerrar-ok").performClick(); settle(2)
        }
        onNodeWithText("Demasiados intentos. Espera un minuto.").assertExists()
        // Ni el PIN bueno sirve durante la pausa (la misma de "Permitir sin foto").
        onNodeWithTag("ponchador-cerrar-pin").performTextInput("2468")
        onNodeWithTag("ponchador-cerrar-ok").performClick(); settle()
        onNodeWithText("Demasiados intentos. Espera un minuto.").assertExists()
        assertFalse(closed)
        k.r.close()
    }

    /** Configuración → Ponchador: "Que no se pueda salir" con los dos encendidos; lo que se cambia se guarda al encender. */
    @Test
    fun queNoSePuedaSalirEnConfiguracion() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-config-salir")
        caughtUp(k)
        KioskCameras.fake = { _ -> FakeKioskCamera(PonchadorShots.anaFace) }
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(k.g) { a ->
                a.kiosk = false
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectById(k.admin).executeAsOne()
                app = a
                a.open(Screen.Settings); a.open(Screen.PonchadorSettings)
            }
        }
        settle(6)
        waitFor("abrió Configuración → Ponchador") { runCatching { onNodeWithText("Que no se pueda salir").assertExists() }.isSuccess }
        onNodeWithText("Fijar la app en la pantalla").assertExists()
        onNodeWithTag("ponchador-consejo-windows").assertExists()
        onNodeWithTag("ponchador-consejo-android").assertExists()
        // En la computadora no hay ajustes de la tableta que abrir.
        onAllNodesWithText("Abrir los ajustes de la tableta", substring = true).assertCountEquals(0)
        onNodeWithText("Pedir el PIN para cerrar").performClick(); settle()
        onNodeWithText("Encender el ponchador").performClick(); settle()
        onAllNodes(hasSetTextAction()).onLast().performTextInput("2468")
        onNodeWithText("Aceptar").performClick()
        waitFor("encendió el ponchador") { app!!.kiosk }
        waitFor("guardó los ajustes") { !k.r.settings.value.kioskClosePin }
        assertTrue(k.r.settings.value.kioskLockTask)
        k.r.close()
    }

    @Test
    fun sinPonchadorOSinElAjusteCierraComoSiempre() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val k = sample("ponchador-cerrar-libre")
        var closed = 0
        // Sin el ponchador a la vista, cierra.
        DesktopKiosk.full.value = false
        DesktopKiosk.closeRequest(k.r.settings.value) { closed++ }
        assertEquals(1, closed); assertFalse(KioskExit.asked.value)
        // Con el ponchador a la vista pero "Pedir el PIN para cerrar" apagado, también.
        runBlocking { k.r.updateSettings { it.copy(kioskClosePin = false) } }
        start(k)
        assertTrue(DesktopKiosk.full.value)
        DesktopKiosk.closeRequest(k.r.settings.value) { closed++ }
        assertEquals(2, closed); assertFalse(KioskExit.asked.value)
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
        // También cuentan para la pausa del PIN del administrador (adivinarlo en el teclado no es más fácil que en su ventana).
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
