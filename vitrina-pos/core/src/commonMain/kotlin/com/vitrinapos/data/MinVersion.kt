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
