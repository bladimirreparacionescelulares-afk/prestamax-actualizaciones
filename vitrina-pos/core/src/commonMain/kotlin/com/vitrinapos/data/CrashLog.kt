package com.vitrinapos.data

import com.vitrinapos.AppInfo
import com.vitrinapos.net.AppErrorReport
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Errores con los que se cierra la app (2.7g · D3). Se anotan en el equipo al momento del cierre y, la próxima vez que
 * el equipo se conecta a la nube, se mandan al panel de Vitrina POS. No llevan datos del negocio: solo el error y dónde pasó.
 */
object CrashLog {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var file: File? = null
    @Volatile private var platform = ""
    @Volatile private var model = ""
    @Volatile private var installed = false
    /** Pantalla que estaba abierta (la pone la app). */
    @Volatile var screen: () -> String = { "" }

    @Synchronized
    fun install(dir: File, platformName: String, deviceModel: String) {
        file = File(dir, "errores-pendientes.jsonl")
        platform = platformName; model = deviceModel
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record(e) }
            previous?.uncaughtException(t, e)
        }
    }

    /** El error como lo verá el panel: tipo y mensaje, el lugar del código de la app y la pila (recortada). */
    fun report(e: Throwable, at: Long = System.currentTimeMillis()): AppErrorReport {
        val root = generateSequence(e) { it.cause }.last()
        val frame = (root.stackTrace.asSequence() + e.stackTrace.asSequence()).firstOrNull { it.className.startsWith("com.vitrinapos") }
        return AppErrorReport(
            type = "${root.javaClass.simpleName}: ${root.message.orEmpty()}".trimEnd(' ', ':').take(300),
            where = frame?.let { "${it.fileName}:${it.lineNumber}" }.orEmpty(),
            screen = runCatching { screen() }.getOrDefault(""),
            stack = e.stackTraceToString().take(8000),
            version = AppInfo.VERSION, platform = platform, model = model, at = at,
        )
    }

    @Synchronized
    fun record(e: Throwable) {
        val f = file ?: return
        if (f.exists() && f.length() > 200_000) return   // como mucho unos cuantos; no llenar el equipo
        f.appendText(json.encodeToString(AppErrorReport.serializer(), report(e)) + "\n")
    }

    @Synchronized
    fun pending(): List<AppErrorReport> = file?.takeIf { it.exists() }?.readLines().orEmpty()
        .mapNotNull { runCatching { json.decodeFromString(AppErrorReport.serializer(), it) }.getOrNull() }

    @Synchronized
    fun clear() { file?.delete() }
}
