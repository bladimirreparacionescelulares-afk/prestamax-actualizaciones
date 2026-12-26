package com.vitrinapos.server

import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * El vigía de afuera (server/instalar.sh → /usr/local/bin/vitrina-vigia), probado con systemctl, curl y journalctl de
 * mentira: cuenta 3 fallas antes de avisar, guarda un volcado de hilos antes de reiniciar, pone las fechas en hora de RD
 * y no cuenta fallas mientras se actualiza o mientras el servicio arranca.
 */
class VigiaScriptTest {
    private val instalar = File("instalar.sh").takeIf { it.exists() } ?: File("server/instalar.sh")
    private val dir = Files.createTempDirectory("vigia").toFile()
    private val logs = File(dir, "logs").apply { mkdirs() }
    private val datos = File(dir, "datos").apply { mkdirs() }
    private val est = File(dir, "est")
    private val candado = File(dir, "candado.lock")
    private val fakeJava: Process = ProcessBuilder("sleep", "300").start()
    private val script = File(dir, "vitrina-vigia")

    init {
        val lines = instalar.readLines()
        val from = lines.indexOfFirst { it.startsWith("poner_comando vitrina-vigia <<'VIGIA'") }
        val to = lines.withIndex().first { it.index > from && it.value == "VIGIA" }.index
        script.writeText(lines.subList(from + 1, to).joinToString("\n") + "\n")
        File(dir, "vitrina.env").writeText("RESEND_API_KEY=re_prueba\nADMIN_TOKEN=clave-panel\n")
        File(datos, "vigia.correo").writeText("dueno@ejemplo.com\n")
        val bin = File(dir, "bin").apply { mkdirs() }
        stub(bin, "curl", """
            for a in "$@"; do case "${'$'}a" in
              *resend*) printf '%s\n' "$*" >> "${'$'}LOGS/correo.log"; exit 0;;
              *admin/v1*) printf '%s\n' "$*" >> "${'$'}LOGS/admin.log"; exit 0;;
              *salud*) exit "$(cat "${'$'}LOGS/salud" 2>/dev/null || echo 0)";;
            esac; done
        """)
        stub(bin, "systemctl", """
            case "$1" in
              is-active) cat "${'$'}LOGS/estado" 2>/dev/null || echo active;;
              show) echo "${'$'}FAKE_PID";;
              restart) echo "restart $2" >> "${'$'}LOGS/systemctl.log";;
            esac
        """)
        stub(bin, "journalctl", "echo '\"main\" #1 prio=5 RUNNABLE (volcado de prueba)'")
        // Sin jcmd (el servidor tiene solo el JRE): se usa kill -3 y se copia del registro.
        stub(bin, "jcmd", "exit 1")
    }

    private fun stub(bin: File, name: String, body: String) =
        File(bin, name).apply { writeText("#!/usr/bin/env bash\n" + body.trimIndent() + "\n"); setExecutable(true) }

    @AfterTest
    fun tearDown() { fakeJava.destroyForcibly(); dir.deleteRecursively() }

    private fun salud(ok: Boolean) = File(logs, "salud").writeText(if (ok) "0" else "7")
    private fun log(name: String) = File(logs, name).takeIf { it.exists() }?.readText().orEmpty()

    private fun run() {
        val pb = ProcessBuilder("bash", script.path).redirectErrorStream(true)
        pb.environment().apply {
            put("PATH", File(dir, "bin").path + ":/usr/bin:/bin:/usr/sbin:/sbin")
            put("LOGS", logs.path); put("FAKE_PID", fakeJava.pid().toString())
            put("VIGIA_ENVF", File(dir, "vitrina.env").path); put("VIGIA_DATOS", datos.path); put("VIGIA_EST", est.path)
            put("VIGIA_CANDADO", candado.path); put("VIGIA_URL", "http://127.0.0.1:9/salud")
            put("VIGIA_MIN_ARRANQUE", "0"); put("VIGIA_ESPERA_VOLCADO", "0")
        }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "el vigía no terminó")
        assertEquals(0, p.exitValue(), out)
    }

    @Test
    fun instaladorSinErroresDeSintaxis() {
        val p = ProcessBuilder("bash", "-n", instalar.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(0, p.waitFor(), out)
        val text = instalar.readText()
        // Cada minuto, y el servicio se apaga en menos de 30 s.
        assertTrue("OnUnitActiveSec=1min" in text && "TimeoutStopSec=30" in text)
        // vitrina-actualizar ejecuta este instalador entero, que vuelve a escribir el vigía: los servidores viejos lo reciben.
        assertTrue(Regex("(?s)poner_comando vitrina-actualizar <<'ACTUALIZAR'.*bash \"\\\$D/instalar.sh\"").containsMatchIn(text))
    }

    @Test
    fun avisaALas3FallasConVolcadoYHoraDeRd() {
        salud(true); run()
        assertEquals("", log("correo.log")); assertFalse(File(est, "fallas").exists())

        salud(false); run(); run()
        assertEquals("", log("correo.log"), "con 2 fallas todavía no avisa")
        assertEquals("", log("systemctl.log"))
        // Cayó a las 01:09 UTC del 12/12 = 21:09 del 11/12 en República Dominicana.
        File(est, "caido").writeText(Instant.parse("2025-12-12T01:09:00Z").toEpochMilli().toString())
        run()
        assertEquals("restart vitrina\n", log("systemctl.log"))
        val mail = log("correo.log")
        assertTrue("El servidor no responde" in mail && "desde el 11/12/2025 a las 21:09 (hora de RD)" in mail, mail)
        val dump = File(datos, "diagnostico").listFiles()!!.single { it.name.startsWith("vigia-") }
        assertTrue(dump.path in mail, "el correo dice dónde quedó el volcado: $mail")
        val text = dump.readText()
        assertTrue("Proceso: ${fakeJava.pid()}" in text && "volcado de prueba" in text && "kill -3" in text, text)

        // Sigue caído: no repite el correo.
        run()
        assertEquals(1, log("correo.log").lines().count { it.isNotBlank() })

        // Vuelve: avisa con las fechas en hora de RD y anota la caída en el panel.
        salud(true); run()
        val back = log("correo.log").lines().last { it.isNotBlank() }
        assertTrue("volvió a funcionar" in back && "desde el 11/12/2025 a las 21:09" in back && dump.path in back, back)
        assertTrue("vigilancia/caida" in log("admin.log"))
        assertFalse(File(est, "fallas").exists() || File(est, "avisado").exists())
    }

    @Test
    fun noCuentaFallasMientrasSeActualizaOArranca() {
        salud(false)
        // vitrina-actualizar tiene el candado.
        val holder = ProcessBuilder("flock", "-o", candado.path, "sleep", "30").start()
        try {
            Thread.sleep(300)
            repeat(4) { run() }
            assertFalse(File(est, "fallas").exists(), "no debe contar fallas durante la actualización")
        } finally { holder.destroyForcibly(); holder.waitFor() }
        // El servicio está arrancando.
        File(logs, "estado").writeText("activating\n")
        repeat(4) { run() }
        assertFalse(File(est, "fallas").exists())
        assertEquals("", log("correo.log") + log("systemctl.log"))
        // Ya arrancó y no responde: ahora sí cuenta.
        File(logs, "estado").delete()
        run()
        assertEquals("1", File(est, "fallas").readText().trim())
    }
}
