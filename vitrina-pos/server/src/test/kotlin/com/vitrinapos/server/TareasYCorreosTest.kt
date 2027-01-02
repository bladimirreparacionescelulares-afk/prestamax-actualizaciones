package com.vitrinapos.server

import java.io.IOException
import java.nio.file.Files
import java.sql.DriverManager
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tareas de la noche, reintentos del correo, avisos de vencimiento que no salieron y bases abiertas según la memoria. */
class TareasYCorreosTest {
    private val zone = Tenants.ZONE
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun tareaPerdidaCorreAlArrancarYVuelveALas3SinCorrerse() {
        val store = HashMap<String, String>()
        var now = at(10, 3, 0)
        val jobs = DailyJobs(store::get, { k, v -> store[k] = v }, zone, 3) { now }
        var copias = 0; var avisos = 0
        jobs.add("copias") { copias++ }
        jobs.add("avisos") { avisos++ }

        // A las 3:00 corren las dos; diez minutos después, ninguna.
        assertEquals(listOf("copias", "avisos"), jobs.runDue())
        now = at(10, 3, 10)
        assertEquals(emptyList(), jobs.runDue())

        // El servidor estuvo apagado a las 3:00 del día 11 y arranca a las 9:00: las tareas livianas corren al arrancar.
        now = at(11, 9, 0)
        assertEquals(listOf("copias", "avisos"), jobs.runDue())
        assertEquals(2, copias); assertEquals(2, avisos)
        now = at(11, 14, 0)
        assertEquals(emptyList(), jobs.runDue(), "una vez por noche")
        // A las 3:00 del día siguiente vuelven a su hora (antes esperaban 20 horas y la hora se corría a las 5:00, 7:37...).
        now = at(12, 3, 0)
        assertEquals(listOf("copias", "avisos"), jobs.runDue())
        now = at(12, 5, 0)
        assertEquals(emptyList(), jobs.runDue())
        now = at(13, 3, 0)
        assertEquals(listOf("copias", "avisos"), jobs.runDue(), "de vuelta a las 3:00")
        assertEquals(4, copias)
    }

    @Test
    fun laHoraNoSeCorreDespuesDeUnaCopiaTarde() {
        // Lo que pasó en producción: la copia corrió a las 7:37 (después de un reinicio) y con la regla de 20 horas la de la
        // noche siguiente habría sido a las 3:37 o más tarde. Ahora vuelve a las 3:00.
        val store = HashMap<String, String>()
        var now = at(10, 3, 0)
        val jobs = DailyJobs(store::get, { k, v -> store[k] = v }, zone, 3) { now }
        store["tarea.copias.ultima"] = at(9, 7, 37).toString()
        jobs.add("copias") {}
        assertTrue(jobs.due(DailyJobs.Job("copias", { 0L }) {}, now))
        assertEquals(listOf("copias"), jobs.runDue())
        assertEquals(at(10, 3, 0).toString(), store["tarea.copias.ultima"])
        now = at(10, 3, 10)
        assertEquals(emptyList(), jobs.runDue(), "no dos veces la misma noche")
    }

    @Test
    fun ponerseAlDiaAntesDeLas3NoRepiteALas3() {
        val store = HashMap<String, String>()
        // La última vez fue anteayer; el servidor arranca a las 2:50 y se pone al día.
        var now = at(10, 2, 50)
        val jobs = DailyJobs(store::get, { k, v -> store[k] = v }, zone, 3) { now }
        var n = 0
        jobs.add("avisos", lastFallback = { at(8, 3, 0) }) { n++ }
        assertEquals(listOf("avisos"), jobs.runDue())
        // A las 3:00, a las 4:50 y a las 5:00 no se repite: esa corrida de las 2:50 ya cuenta por esta noche.
        for (h in listOf(at(10, 3, 0), at(10, 4, 50), at(10, 5, 0), at(10, 23, 0))) { now = h; assertEquals(emptyList(), jobs.runDue()) }
        // La noche siguiente, a su hora.
        now = at(11, 3, 0)
        assertEquals(listOf("avisos"), jobs.runDue())
        assertEquals(2, n)
        // Una corrida más de 2 horas antes de las 3:00 (a las 0:30) no cuenta: a las 3:00 corre otra vez.
        store["tarea.avisos.ultima"] = at(12, 0, 30).toString()
        now = at(12, 3, 0)
        assertEquals(listOf("avisos"), jobs.runDue())
    }

    @Test
    fun lasCopiasNoSePonenAlDiaEnHorasDeTrabajo() {
        val store = HashMap<String, String>()
        var lastOk = at(10, 3, 0)
        var now = at(11, 8, 0)
        val jobs = DailyJobs(store::get, { k, v -> store[k] = v }, zone, 3) { now }
        var copias = 0; var avisos = 0
        store["tarea.copias.ultima"] = at(10, 3, 0).toString()
        store["tarea.avisos.ultima"] = at(10, 3, 0).toString()
        jobs.add("copias", heavy = true, lastOk = { lastOk }) { copias++; lastOk = now }
        jobs.add("avisos") { avisos++ }
        // El servidor estuvo apagado a las 3:00 del 11 y arranca a las 8:00: los avisos sí, la copia espera (la última buena
        // tiene 29 horas).
        assertEquals(listOf("avisos"), jobs.runDue())
        now = at(11, 8, 50)
        assertEquals(emptyList(), jobs.runDue())
        // A las 9:10 la última copia buena ya pasa de 30 horas: corre aunque sea de día.
        now = at(11, 9, 10)
        assertEquals(listOf("copias"), jobs.runDue())
        // Y vuelve a su hora la noche siguiente.
        now = at(12, 3, 0)
        assertEquals(listOf("copias", "avisos"), jobs.runDue())
        assertEquals(2, copias)

        // Copia de la noche fallida (la anotación dice que corrió, pero la última buena es vieja) y reinicio a las 10:00:
        // la última buena tiene 31 horas: corre ya. Si la última buena es reciente, espera a las 3:00.
        val store2 = HashMap<String, String>()
        var ok2 = at(12, 3, 0)
        now = at(13, 10, 0)
        val jobs2 = DailyJobs(store2::get, { k, v -> store2[k] = v }, zone, 3) { now }
        store2["tarea.copias.ultima"] = at(12, 3, 0).toString()
        jobs2.add("copias", heavy = true, lastOk = { ok2 }) { ok2 = now }
        assertEquals(listOf("copias"), jobs2.runDue())
        val store3 = HashMap<String, String>()
        now = at(13, 10, 0)
        val jobs3 = DailyJobs(store3::get, { k, v -> store3[k] = v }, zone, 3) { now }
        store3["tarea.copias.ultima"] = at(12, 3, 0).toString()
        jobs3.add("copias", heavy = true, lastOk = { at(12, 8, 0) }) {}
        assertEquals(emptyList(), jobs3.runDue(), "la buena tiene 26 horas: espera a las 3:00")
        now = at(13, 22, 0)
        assertEquals(listOf("copias"), jobs3.runDue(), "fuera de las horas de trabajo se pone al día")
        now = at(14, 3, 0)
        assertEquals(listOf("copias"), jobs3.runDue(), "y a las 3:00 vuelve a su hora (5 horas después, no 2)")
    }

    @Test
    fun arrancarPocoAntesDeLas3NoHaceDosCopiasSeguidas() {
        val store = HashMap<String, String>()
        var now = at(10, 2, 57)
        // La última copia (anterior a la anotación) fue ayer a las 3:05.
        val jobs = DailyJobs(store::get, { k, v -> store[k] = v }, zone, 3) { now }
        var copias = 0
        jobs.add("copias", lastFallback = { at(9, 3, 5) }) { copias++ }
        assertEquals(emptyList(), jobs.runDue(), "al arrancar a las 2:57 todavía no toca")
        now = at(10, 3, 5)
        assertEquals(listOf("copias"), jobs.runDue())
        now = at(10, 3, 15)
        assertEquals(emptyList(), jobs.runDue())
        assertEquals(1, copias)
        // Una tarea que falla queda anotada igual (se intenta en su próxima hora, no cada pocos minutos).
        val store2 = HashMap<String, String>()
        val jobs2 = DailyJobs(store2::get, { k, v -> store2[k] = v }, zone, 3) { now }
        jobs2.add("falla") { error("sin disco") }
        assertEquals(listOf("falla"), jobs2.runDue())
        assertEquals(emptyList(), jobs2.runDue())
    }

    @Test
    fun resendReintentaSoloLoPasajero() {
        var calls = 0
        val waits = mutableListOf<Long>()
        val flaky = ResendMailer("k", "Vitrina <a@b.do>", { waits += it }) { calls++; if (calls < 3) throw IOException("sin red") else 200 to "{}" }
        assertTrue(flaky.send("x@y.do", "Hola", "texto"))
        assertEquals(3, calls); assertEquals(2, waits.size)

        calls = 0
        val down = ResendMailer("k", "Vitrina <a@b.do>", {}) { calls++; 503 to "caído" }
        assertFalse(down.send("x@y.do", "Hola", "texto"))
        assertEquals(ResendMailer.ATTEMPTS, calls)

        calls = 0
        val bad = ResendMailer("k", "Vitrina <a@b.do>", {}) { calls++; 422 to "correo inválido" }
        assertFalse(bad.send("x@y.do", "Hola", "texto"))
        assertEquals(1, calls, "un error nuestro no se repite")
    }

    @Test
    fun logMailerGuardaSoloLosUltimos() {
        val m = LogMailer(keep = 5)
        repeat(12) { m.send("a$it@b.do", "Asunto $it", "texto") }
        assertEquals(5, m.sent.size)
        assertEquals("a11@b.do", m.sent.last().first)
        assertEquals("a7@b.do", m.sent.first().first)
        assertEquals(50, (1..60).fold(LogMailer()) { acc, i -> acc.also { it.send("$i@b.do", "s", "t") } }.sent.size)
    }

    @Test
    fun basesAbiertasSegunLaMemoria() {
        val gb = 1024L * 1024 * 1024
        assertEquals(20, Tenants.maxOpenFor(1 * gb))
        assertEquals(20, Tenants.maxOpenFor(gb * 195 / 100))
        assertEquals(40, Tenants.maxOpenFor(4 * gb))
        assertEquals(200, Tenants.maxOpenFor(64 * gb))
        assertEquals(200, Tenants.maxOpenFor(0))
    }

    /** Un correo que se puede hacer fallar. */
    private class SwitchMailer : Mailer {
        var ok = false
        val sent = mutableListOf<String>()
        override fun send(to: String, subject: String, text: String): Boolean { if (ok) sent += subject; return ok }
    }

    @Test
    fun avisoDeVencimientoNoSeAnotaSiElCorreoFalla() {
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin")
        val mailer = SwitchMailer()
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
        try {
            val (_, biz) = server.control.createAccount("dueno@tienda.do", "x", "Dueña", "Tienda", "", "pro", 14)
            val until = server.control.subscription(biz)!!.trialUntil!!
            val now = until - 6L * 86_400_000
            // Falla el correo: no se anota, y al día siguiente (mismo aviso de 7 días) se intenta otra vez.
            assertEquals(0, server.billing.sendReminders(now))
            assertFalse(server.control.reminderSent(biz, until, 7))
            mailer.ok = true
            assertEquals(1, server.billing.sendReminders(now + 86_400_000L))
            assertTrue(server.control.reminderSent(biz, until, 7))
            assertEquals(1, mailer.sent.size)
            assertTrue(mailer.sent.single().contains("vence en"))
            // Ya salió: no se repite.
            assertEquals(0, server.billing.sendReminders(now + 86_400_000L))
            assertEquals(1, mailer.sent.size)

            // Sin la llave de Resend queda un aviso abierto en el panel (uno solo); con la llave se cierra.
            warnIfMailOff(server.control, LogMailer()); warnIfMailOff(server.control, LogMailer())
            assertEquals(1, server.control.openAlerts().count { it.kind == MAIL_ALERT })
            warnIfMailOff(server.control, ResendMailer("k", "a@b.do", {}) { 200 to "{}" })
            assertEquals(0, server.control.openAlerts().count { it.kind == MAIL_ALERT })
        } finally {
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
