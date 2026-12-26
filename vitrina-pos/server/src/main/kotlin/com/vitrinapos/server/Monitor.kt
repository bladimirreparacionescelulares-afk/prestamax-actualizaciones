package com.vitrinapos.server

import com.vitrinapos.AppInfo
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Cómo está el servidor ahora (pestaña Vigilancia del panel). */
@Serializable
data class Health(
    val version: String = AppInfo.VERSION,
    val startedAt: Long = 0,
    val checkedAt: Long = 0,
    val diskUsed: Long = 0,
    val diskTotal: Long = 0,
    val memUsed: Long = 0,
    val memMax: Long = 0,
    val openBusinesses: Int = 0,
    val backupsOn: Boolean = false,
    val backupLastRun: Long = 0,
    val backupOk: Boolean = true,
    val backupCount: Int = 0,
    val backupCloud: Boolean = false,
    val backupError: String = "",
    val ecfRejected: Int = 0,
    val ecfStuck: Int = 0,
    val ecfCheckedAt: Long = 0,
    val errorsHour: Int = 0,
    val errorsDay: Int = 0,
    /** Tipos de aviso activos ahora mismo. */
    val problems: List<String> = emptyList(),
    /** Las filas de lo que sale aparte (correos, recibos y avisos): cuántos esperan y desde cuándo. */
    val queues: List<QueueInfo> = emptyList(),
    /** Los servicios de afuera (bancos, correo, WhatsApp, DGII): si contestan, cuántas llamadas hay y si están cortados. */
    val services: List<ServiceInfo> = emptyList(),
)

/** Todo lo de la pestaña Vigilancia: la salud, a quién se avisa, de qué y los avisos recientes. */
@Serializable
data class Vigilance(
    val health: Health, val email: String, val mailConfigured: Boolean, val kinds: Map<String, Boolean>, val alerts: List<AlertInfo>,
    val publicUrl: String = "",
)

/**
 * Vigilancia del servidor (2.7g · C7). Cada 5 minutos mira el disco, la memoria, las copias de la noche, la facturación
 * electrónica (cada hora) y los errores de la app. Cuando algo empieza a fallar se anota un aviso y se manda un correo;
 * cuando se arregla, se cierra y se avisa otra vez. Un mismo problema no se repite mientras siga abierto.
 * Que el servidor no responda lo vigila aparte el "vigía" del instalador (un servidor caído no puede avisar de sí mismo).
 */
class Monitor(private val server: VitrinaServer, private val clock: () -> Long = System::currentTimeMillis) {
    private val log = LoggerFactory.getLogger("vigilancia")
    private val control get() = server.control
    val startedAt = clock()
    @Volatile var last = Health(startedAt = startedAt)
        private set
    private var memHigh = 0
    private var fiscal: Triple<Int, Int, Long> = Triple(0, 0, 0L)
    private var executor: java.util.concurrent.ScheduledExecutorService? = null

    /** Umbrales (se pueden cambiar en las pruebas). */
    var diskLimit = 0.85
    var memLimit = 0.90
    var errorsPerHour = 10
    var memChecks = 3

    companion object {
        val KINDS = linkedMapOf(
            "caida" to "El servidor no responde", "disco" to "El disco pasa del 85 %", "copias" to "Falla una copia de la noche",
            "memoria" to "La memoria pasa del 90 %", "ecf" to "Hay e-CF rechazados o atascados", "errores" to "La app da errores seguidos",
            "colas" to "Se atrasan los correos o avisos por salir", "servicios" to "Un banco, el correo, WhatsApp o la DGII no contesta",
        )
        /** Los avisos que salen de las filas y los servicios de afuera (se miran al momento, no solo cada 5 minutos). */
        val LIVE = setOf("colas", "servicios")
        const val EMAIL_KEY = "alertas.correo"
        private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")
    }

    fun email(): String = control.setting(EMAIL_KEY).orEmpty()
    fun kinds(): Map<String, Boolean> = KINDS.keys.associateWith { control.setting("alertas.$it") != "0" }

    fun setEmail(email: String) {
        val e = email.trim().lowercase()
        if (e.isNotEmpty() && !EMAIL.matches(e)) throw ApiError(io.ktor.http.HttpStatusCode.BadRequest, "Escribe un correo válido")
        control.setSetting(EMAIL_KEY, e)
        writeWatchFile()
    }

    fun setKind(kind: String, on: Boolean) {
        if (kind !in KINDS) throw ApiError(io.ktor.http.HttpStatusCode.BadRequest, "Ese aviso no existe")
        control.setSetting("alertas.$kind", if (on) "1" else "0")
        writeWatchFile()
    }

    /** El vigía de afuera (instalador) lee aquí a quién avisar si el servidor no responde (vacío = a nadie). */
    fun writeWatchFile() = runCatching {
        val f = File(server.config.dataDir, "vigia.correo")
        f.writeText(if (kinds()["caida"] == true) email() else "")
    }

    /** Lo de la pestaña Vigilancia. Las filas y los servicios de afuera se leen al momento (cambian en segundos). */
    fun vigilance(): Vigilance {
        val q = server.salidas.queues(); val sv = server.salidas.services()
        val live = server.salidas.problems(clock(), q, sv).keys
        val h = last.copy(queues = q, services = sv, problems = last.problems.filter { it !in LIVE } + live)
        return Vigilance(h, email(), server.mailer.configured, kinds(), control.alerts(30))
    }

    private fun send(subject: String, text: String): Boolean {
        val to = email().takeIf { it.isNotBlank() } ?: return false
        return server.mail.send(to, "Vitrina POS · $subject", text + "\n\n— Vigilancia del servidor de Vitrina POS")
    }

    /** Correo de prueba: se anota como aviso ya resuelto. */
    fun sendTest(): Boolean {
        val to = email().takeIf { it.isNotBlank() } ?: throw ApiError(io.ktor.http.HttpStatusCode.BadRequest, "Primero guarda el correo para las alertas")
        // La prueba espera la respuesta de Resend (quiere saber si funciona); los avisos de verdad salen por la fila.
        val ok = server.mail.sendNow(to, "Vitrina POS · Prueba de alertas", "Esta es una prueba: así te llegarán los avisos del servidor." + "\n\n— Vigilancia del servidor de Vitrina POS")
        val id = control.addAlert("prueba", "Prueba de alertas", if (ok) "Enviado a $to" else "No se pudo enviar a $to", ok)
        control.resolveAlert(id)
        if (!ok) throw ApiError(io.ktor.http.HttpStatusCode.BadGateway, "No se pudo enviar el correo. Revisa la llave de Resend con vitrina-correo.")
        return true
    }

    /** Revisa todo y abre o cierra avisos. */
    @Synchronized
    fun check(): Health {
        val now = clock()
        val dir = server.config.dataDir
        val total = dir.totalSpace
        val used = total - dir.usableSpace
        val rt = Runtime.getRuntime()
        val memUsed = rt.totalMemory() - rt.freeMemory()
        val memMax = rt.maxMemory()
        memHigh = if (memMax > 0 && memUsed.toDouble() / memMax >= memLimit) memHigh + 1 else 0

        val b = server.backups?.state()
        val entries = listOfNotNull(b?.central) + b?.businesses?.values.orEmpty()
        val lastDay = entries.maxOfOrNull { it.day }.orEmpty()
        val todays = entries.filter { it.day == lastDay }
        val failed = todays.filter { !it.ok }
        // De día la copia que faltó espera a las 3:00 hasta que la última tenga 30 horas (DailyJobs): se avisa si después de
        // eso tampoco se hizo (las tareas se revisan cada 10 minutos y la copia tarda unos minutos).
        val backupStale = b != null && b.lastRun > 0 && now - b.lastRun > DailyJobs.OVERDUE_MS + 45 * 60_000L
        // Copias sanas que se quedaron solo en este servidor: si se pierde el servidor, se pierden con él.
        val notInCloud = if (b?.cloudConfigured == true) todays.filter { it.ok && !it.cloud } else emptyList()
        val testFailed = b?.restoreTest?.takeIf { !it.ok }

        if (now - fiscal.third > 3_600_000L) fiscal = fiscalCounts(now)
        val errorsHour = runCatching { control.errorsSince(now - 3_600_000L) }.getOrDefault(0)
        val errorsDay = runCatching { control.errorsSince(now - 86_400_000L) }.getOrDefault(0)

        val problems = linkedMapOf<String, Pair<String, String>>()
        if (total > 0 && used.toDouble() / total >= diskLimit)
            problems["disco"] = "El disco del servidor está al ${pct(used, total)} %" to "Usados ${gb(used)} de ${gb(total)}. Libera espacio o agranda el disco del Droplet."
        if (memHigh >= memChecks)
            problems["memoria"] = "La memoria de Java está al ${pct(memUsed, memMax)} %" to "${mb(memUsed)} de ${mb(memMax)} con ${server.tenants.openCount()} negocios abiertos. Si sigue así, agranda el Droplet."
        if (failed.isNotEmpty() || backupStale)
            problems["copias"] = (if (backupStale) "Las copias de la noche no se hicieron" else "Fallaron ${failed.size} copias de la noche") to
                (if (backupStale) "La última fue hace más de 30 horas." else failed.take(5).joinToString("\n") { it.error.ifBlank { "Copia del ${it.day} sin revisar" } })
        else if (testFailed != null)
            problems["copias"] = "Falló la prueba semanal de restaurar una copia" to
                (testFailed.detail.ifBlank { "Una copia no se pudo abrir." } + "\nMíralo en el panel → Copias.")
        else if (notInCloud.isNotEmpty())
            problems["copias"] = "Las copias no están subiendo a la nube" to
                ("${notInCloud.size} copias de la noche quedaron solo en este servidor. Se vuelven a subir solas en la próxima copia; " +
                    "si sigue, revisa Spaces con el comando vitrina-copias.\n" + notInCloud.take(3).joinToString("\n") { it.error })
        if (fiscal.first > 0 || fiscal.second > 0)
            problems["ecf"] = "Facturación electrónica: ${fiscal.first} rechazados, ${fiscal.second} atascados" to
                "Revisa en el panel → Negocios cuáles tienen comprobantes rechazados o por enviar. Los rechazos los corrige cada negocio desde la app."
        if (errorsHour >= errorsPerHour)
            problems["errores"] = "La app dio $errorsHour errores en la última hora" to "Míralos en el panel → Errores."
        // Filas atrasadas (más de 500 o algo esperando más de 15 minutos) y servicios de afuera cortados (o que se cortaron hace poco).
        val queues = runCatching { server.salidas.queues() }.getOrDefault(emptyList())
        val services = runCatching { server.salidas.services() }.getOrDefault(emptyList())
        problems.putAll(server.salidas.problems(now, queues, services))

        val open = control.openAlerts().filter { it.kind in KINDS }
        val enabled = kinds()
        for ((kind, msg) in problems) if (open.none { it.kind == kind }) {
            val sent = enabled[kind] == true && send(msg.first, msg.second)
            control.addAlert(kind, msg.first, msg.second, sent)
            log.warn("Aviso: {}", msg.first)
        }
        for (a in open) if (a.kind != "caida" && a.kind !in problems) {
            control.resolveAlert(a.id)
            if (enabled[a.kind] == true) send("Resuelto: ${a.title}", "Ya se normalizó: ${a.title}.")
            log.info("Resuelto: {}", a.title)
        }

        last = Health(
            startedAt = startedAt, checkedAt = now, diskUsed = used, diskTotal = total, memUsed = memUsed, memMax = memMax,
            openBusinesses = server.tenants.openCount(), backupsOn = b != null, backupLastRun = b?.lastRun ?: 0, backupOk = failed.isEmpty() && !backupStale && testFailed == null && notInCloud.isEmpty(),
            backupCount = todays.size, backupCloud = todays.isNotEmpty() && todays.all { it.cloud },
            backupError = failed.firstOrNull()?.error ?: (if (testFailed != null) "Falló la prueba de restaurar" else notInCloud.firstOrNull()?.let { "No subieron a la nube" }).orEmpty(),
            ecfRejected = fiscal.first, ecfStuck = fiscal.second, ecfCheckedAt = fiscal.third, errorsHour = errorsHour, errorsDay = errorsDay,
            problems = problems.keys.toList(), queues = queues, services = services,
        )
        return last
    }

    /**
     * Un servicio de afuera se acaba de cortar (lo llama la fila de fondo, nunca quien llamó al servicio): se abre el aviso
     * enseguida (sin esperar la revisión de cada 5 minutos) y se manda el correo si está encendido. La revisión lo cierra
     * cuando pasan 15 minutos sin cortes.
     */
    @Synchronized
    fun serviceDown(info: ServiceInfo) {
        log.warn("Aviso: {} no contesta", info.label)
        if (control.openAlerts().any { it.kind == "servicios" }) return
        val msg = server.salidas.problems(clock())["servicios"] ?: ("No contesta: ${info.label}" to "Se cortó por un minuto para no trabar el servidor; se vuelve a probar solo.")
        val sent = kinds()["servicios"] == true && send(msg.first, msg.second)
        control.addAlert("servicios", msg.first, msg.second, sent)
    }

    /** Rechazados y atascados (más de 20 por enviar) de los negocios con facturación electrónica, uno por uno. */
    private fun fiscalCounts(now: Long): Triple<Int, Int, Long> {
        var rejected = 0; var stuck = 0
        for (b in control.allBusinesses()) {
            if (!server.tenants.exists(b.id)) continue
            runCatching {
                if (com.vitrinapos.server.Modules.FISCAL !in server.entitlements(b.id).modules) return@runCatching
                server.tenants.use(b.id) { repo -> AdminFiscal.of(repo) }.let { f -> if (f.on) { rejected += f.rejected; if (f.pending > 20) stuck += f.pending } }
            }
        }
        return Triple(rejected, stuck, now)
    }

    /** Vuelve a contar la facturación en la próxima revisión. */
    fun refreshFiscal() { fiscal = Triple(fiscal.first, fiscal.second, 0L) }

    fun start(periodMinutes: Long = 5) {
        writeWatchFile()
        executor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vigilancia").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay({ runCatching { check() }.onFailure { e -> log.error("Falló la revisión", e) } }, 1, periodMinutes, TimeUnit.MINUTES)
        }
    }

    fun stop() { executor?.shutdownNow() }

    private fun pct(a: Long, b: Long) = if (b <= 0) 0 else (a * 100 / b).toInt()
    private fun gb(v: Long) = String.format(java.util.Locale.US, "%.1f GB", v / 1e9)
    private fun mb(v: Long) = "${v / (1024 * 1024)} MB"
}
