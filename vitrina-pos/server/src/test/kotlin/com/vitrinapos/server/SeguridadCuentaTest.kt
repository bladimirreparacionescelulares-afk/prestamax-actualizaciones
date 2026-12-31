package com.vitrinapos.server

import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** La base de la verificación en dos pasos, los navegadores, las sesiones y el registro del panel (V33). */
class SeguridadCuentaTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var control: ControlStore
    private lateinit var seg: SeguridadCuenta
    private var acc = 0L

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        control = ControlStore(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?"))
        seg = SeguridadCuenta(control, Secure.bytes(32))
        acc = control.createAccount("dueno@tienda.com", Secure.hashPassword("Mostrador2026"), "Dueño", "Tienda", "PHONES", "pro", 14).first
    }

    @AfterTest
    fun tearDown() {
        control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    @Test
    fun encenderConLaAppEntrarYRespaldo() {
        assertFalse(seg.active(acc))
        val secret = assertNotNull(seg.startApp(acc))
        val now = System.currentTimeMillis()
        assertNull(seg.confirm(acc, "000000", now).takeIf { Totp.code(secret, now / Totp.STEP_MS) != "000000" })
        val codes = assertNotNull(seg.confirm(acc, Totp.code(secret, now / Totp.STEP_MS), now))
        assertEquals(10, codes.size)
        assertTrue(seg.active(acc))
        assertEquals(10, seg.state(acc).backupLeft)
        assertNull(seg.startApp(acc), "encendida no cambia la clave")
        // El mismo código ya usado no entra; el siguiente sí.
        assertIs<SeguridadCuenta.Check.Wrong>(seg.verify(acc, Totp.code(secret, now / Totp.STEP_MS), now = now))
        val later = now + Totp.STEP_MS
        assertEquals(SeguridadCuenta.Check.Ok, seg.verify(acc, Totp.code(secret, later / Totp.STEP_MS), now = later))
        // Respaldo: sirve una vez.
        assertEquals(SeguridadCuenta.Check.Ok, seg.verify(acc, codes[3].lowercase(), backup = true))
        assertIs<SeguridadCuenta.Check.Wrong>(seg.verify(acc, codes[3], backup = true))
        assertEquals(9, seg.state(acc).backupLeft)
        // 5 malos seguidos (el respaldo repetido ya fue uno): bloqueo de 15 minutos, aunque después venga uno bueno.
        repeat(3) { assertIs<SeguridadCuenta.Check.Wrong>(seg.verify(acc, "111111".takeIf { it != Totp.code(secret, later / Totp.STEP_MS) } ?: "222222", now = later)) }
        assertIs<SeguridadCuenta.Check.Locked>(seg.verify(acc, "333333", now = later))
        assertIs<SeguridadCuenta.Check.Locked>(seg.verify(acc, codes[4], backup = true, now = later))
        // Apagarla borra todo.
        seg.disable(acc)
        assertFalse(seg.active(acc))
        assertEquals(0, seg.state(acc).backupLeft)
    }

    @Test
    fun porCorreo() {
        assertTrue(seg.startEmail(acc))
        val code = assertNotNull(seg.newEmailCode(acc))
        assertNull(seg.newEmailCode(acc), "otro antes de 45 segundos, no")
        assertNotNull(seg.confirm(acc, code))
        assertTrue(seg.active(acc))
        assertEquals("correo", seg.method(acc))
        val c2 = assertNotNull(seg.newEmailCode(acc, now = System.currentTimeMillis() + 60_000))
        assertEquals(SeguridadCuenta.Check.Ok, seg.verify(acc, c2))
        assertIs<SeguridadCuenta.Check.Wrong>(seg.verify(acc, c2), "ya se usó")
    }

    @Test
    fun navegadoresSesionesYPanel() {
        val p = seg.browserPrint(acc, "galleta-1")
        assertFalse(seg.knownBrowser(acc, p))
        seg.rememberBrowser(acc, p)
        assertTrue(seg.knownBrowser(acc, p))
        assertFalse(seg.trustedBrowser(acc, p))
        seg.rememberBrowser(acc, p, trustDays = 30)
        assertTrue(seg.trustedBrowser(acc, p))
        seg.rememberBrowser(acc, p) // entrar otra vez no le quita la confianza
        assertTrue(seg.trustedBrowser(acc, p))
        seg.untrustBrowsers(acc)
        assertFalse(seg.trustedBrowser(acc, p))

        val s1 = Secure.token(16); val s2 = Secure.token(16)
        val id1 = seg.logAccess(acc, "mi-cuenta", "Chrome en Windows", "Santiago, RD", s1)
        seg.logAccess(acc, "mi-cuenta", "Safari en iPhone", "", s2)
        seg.logAccess(acc, "fallido", "", "Miami, EE. UU.")
        assertEquals(3, seg.accesses(acc).size)
        assertTrue(seg.sessionOpen(acc, s1))
        assertFalse(seg.confirmed(acc, s1))
        seg.confirmSession(acc, s1)
        assertTrue(seg.confirmed(acc, s1))
        assertTrue(seg.closeSession(acc, id1))
        assertFalse(seg.sessionOpen(acc, s1))
        assertFalse(seg.confirmed(acc, s1))
        assertTrue(seg.sessionOpen(acc, s2))
        assertFalse(seg.closeSession(acc + 1, id1), "solo las suyas")
        seg.closeAllSessions(acc)
        assertFalse(seg.sessionOpen(acc, s2))

        seg.panelLog("Entró al panel", "", "Santiago, RD")
        assertEquals("Entró al panel", seg.panelLogs().single().action)
        assertEquals("Chrome en Windows", SeguridadCuenta.browserName("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"))
        assertEquals("Safari en iPhone", SeguridadCuenta.browserName("Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"))
        assertEquals("Santiago, RD", SeguridadCuenta.place("Santiago", "DO"))
    }
}
