package com.vitrinapos.data

import com.vitrinapos.AppInfo
import com.vitrinapos.net.MinVersionInfo

/**
 * Versión mínima obligatoria. Vitrina POS pone en el panel una versión y una fecha: antes de la fecha la app avisa
 * (se puede posponer); desde la fecha, una versión menor no puede cobrar ni guardar cambios en la nube, pero sí ver.
 */
object MinVersion {
    /** Código con el que responde la nube a una versión vieja. No está entre los que deshacen la cola (ver REJECTED). */
    const val CODE = 426

    private val FORMAT = Regex("""\d{1,4}\.\d{1,4}\.\d{1,4}""")
    private val AGENT = Regex("""VitrinaPOS/(\d{1,4}(?:\.\d{1,4}){1,3})""")

    /** "1.80.0": tres números separados por puntos. */
    fun valid(v: String?): Boolean = v != null && FORMAT.matches(v.trim())

    /** Compara por partes numéricas: 1.80.0 es mayor que 1.9.0. Negativo si [a] es menor. */
    fun compare(a: String, b: String): Int {
        val x = a.trim().split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.trim().split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** La versión que manda la app en cada llamada ("VitrinaPOS/1.79.0"); null si no es la app. */
    fun fromUserAgent(ua: String?): String? = ua?.let { AGENT.find(it)?.groupValues?.get(1) }

    /** [version] es menor que la mínima. */
    fun below(version: String, min: String?): Boolean = valid(min) && compare(version, min!!) < 0

    /** El mensaje cuando ya no se puede cobrar. */
    fun blockedText(version: String = AppInfo.VERSION) = "Esta versión ($version) ya no puede cobrar ni guardar cambios. Actualiza la app para seguir."

    /** Qué le toca a este equipo: nada, el aviso (todavía puede cobrar) o el bloqueo (ya pasó la fecha). */
    enum class Gate { OK, WARN, BLOCKED }

    fun gate(info: MinVersionInfo?, current: String = AppInfo.VERSION, now: Long = Time.now()): Gate {
        if (info == null || !below(current, info.minVersion)) return Gate.OK
        val d = info.deadline ?: return Gate.WARN
        return if (now >= d) Gate.BLOCKED else Gate.WARN
    }

    /** Días que faltan para la fecha (contando días del calendario; 0 = es hoy). */
    fun daysLeft(deadline: Long, now: Long = Time.now()): Int {
        val a = Time.local(Time.startOfDay(now)).date
        val b = Time.local(Time.startOfDay(deadline)).date
        return (b.toEpochDays() - a.toEpochDays()).coerceAtLeast(0)
    }
}

/**
 * Versión mínima en los equipos sin nube (los que guardan los datos solo en el equipo, o en la red local). Con internet
 * le preguntan a la página pública de Vitrina POS al abrir y cada pocas horas, y guardan la respuesta en el equipo: sin
 * internet se usa la guardada. Un equipo que nunca tuvo internet no tiene nada guardado y trabaja normal.
 * Las reglas y las pantallas son las mismas de los equipos en la nube (MinVersion.gate).
 */
object LocalMinVersion {
    /** Lo último que respondió la página (JSON de MinVersionInfo; vacío = no se pide ninguna versión). */
    const val META = "minver.local"
    /** Cuándo se preguntó con éxito por última vez. */
    const val META_AT = "minver.localAt"
    /** Cada cuánto se vuelve a preguntar con la app abierta. */
    const val EVERY_MS = 4 * 3_600_000L

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /** Lo guardado en el equipo (null = nada guardado o no se pide ninguna versión). */
    fun cached(repo: Repository): MinVersionInfo? =
        repo.metaGet(META)?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(MinVersionInfo.serializer(), it) }.getOrNull() }
            ?.takeIf { MinVersion.valid(it.minVersion) }

    /** Ya toca volver a preguntar. */
    fun due(repo: Repository, now: Long = Time.now()): Boolean {
        val last = repo.metaGet(META_AT)?.toLongOrNull() ?: return true
        return now - last >= EVERY_MS || now < last
    }

    /**
     * Pregunta con [fetch] y guarda la respuesta. Sin internet (o si falla) queda lo guardado. Devuelve lo que vale ahora.
     */
    fun refresh(repo: Repository, now: Long = Time.now(), fetch: () -> MinVersionInfo): MinVersionInfo? {
        val got = runCatching(fetch).getOrNull() ?: return cached(repo)
        val keep = got.takeIf { MinVersion.valid(it.minVersion) }
        repo.metaPut(META, keep?.let { json.encodeToString(MinVersionInfo.serializer(), it) }.orEmpty())
        repo.metaPut(META_AT, now.toString())
        return keep
    }
}
