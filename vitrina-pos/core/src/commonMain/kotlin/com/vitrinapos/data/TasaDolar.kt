package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/**
 * Tasa del dólar automática (maqueta aprobada): cada mañana a las 7:00 (hora de RD; si falla, cada hora hasta las 12:00) la
 * nube lee la tasa del dólar ("Banco Central · venta" u "Otra fuente de mercado") y le suma el margen. Si la tasa leída
 * cambia menos de [JUMP_PCT] % contra la última que se aplicó, se pone sola; si cambia más, no se pone: se pregunta (aviso
 * amarillo con "Usar X" o "Seguir con Y"). Si no se pudo leer, se sigue con la última. Un pago que ya empezó se queda con
 * la tasa con que empezó (los dólares se guardan en el pago al empezarlo).
 *
 * Sirve para el panel (la tasa con que se cobran los planes de Vitrina) y para cada negocio (su tasa de PayPal en Cobros en
 * línea). La de cada negocio la calcula la nube con la misma lectura del día y su margen, y la guarda en su
 * [AppSettings.payPaypalRate] como si la hubiera escrito: todo lo que ya usa esa tasa sigue igual.
 *
 * Lo del negocio va en dos claves fuera de [AppSettings] (como "waCloud"; ver la explicación en Settings.kt), así una
 * pantalla de Configuración abierta no las devuelve a lo de antes, y un equipo de antes no las conoce ni las borra:
 *  - [AUTO_KEY]: lo que eligió el negocio ([Auto]: "Sola cada día" y su margen). La escribe la app.
 *  - [CLOUD_KEY]: lo que calculó la nube ([Cloud]: la tasa leída que se aplicó, de dónde, cuándo, y la que espera respuesta).
 *    La escribe la nube; la app solo la cambia al aceptar o dejar pasar un salto, y al encender "Sola cada día".
 */
object TasaDolar {
    const val AUTO_KEY = "payRateAuto"
    const val CLOUD_KEY = "payRateCloud"

    // De dónde se lee.
    const val BC = "bc"
    const val MARKET = "mercado"
    val sources = listOf(BC, MARKET)

    /** Margen de 0 % a 10 % (3 % de entrada): para la comisión de PayPal y el retiro. */
    const val MARGIN_DEFAULT = 3
    const val MARGIN_MAX = 10
    /** Desde este cambio (en %) contra la última aplicada, no se pone sola: se pregunta. */
    const val JUMP_PCT = 5.0
    /** A las 7:00 a. m. se lee; si falla, se reintenta cada hora hasta las 12:00 (hora de RD). */
    const val HOUR = 7
    const val LAST_HOUR = 12
    /** Lo que se acepta como tasa leída (centavos de RD$ por US$1): fuera de esto, la lectura salió mal. */
    val SANE = 20_00L..500_00L

    fun sourceName(src: String) = if (src == MARKET) "Otra fuente de mercado" else "Banco Central · venta"
    fun sourceShort(src: String) = if (src == MARKET) "Mercado" else "Banco Central"

    /** Tasa final = tasa leída × (1 + margen). */
    fun final(read: Long, margin: Int): Long = Math.round(read * (100 + margin.coerceIn(0, MARGIN_MAX)) / 100.0)

    /** Cuánto cambió (en %, con signo) de [from] a [to]. */
    fun changePct(from: Long, to: Long): Double = if (from <= 0) 0.0 else (to - from) * 100.0 / from

    /** Qué se hace con una tasa leída. */
    enum class Decision { APPLY, ASK }

    /** Sin una aplicada antes, se pone; si cambia menos de 5 %, se pone sola; si cambia 5 % o más, se pregunta. */
    fun decide(lastBase: Long, read: Long): Decision =
        if (lastBase > 0 && abs(changePct(lastBase, read)) >= JUMP_PCT) Decision.ASK else Decision.APPLY

    /** Lo que eligió el negocio: "Sola cada día" ([on]) con su margen, o "La escribo yo". */
    @Serializable
    data class Auto(val on: Boolean = false, val margin: Int = MARGIN_DEFAULT)

    /**
     * Lo que calculó la nube: [base] = la tasa leída que se aplicó (sin el margen), de dónde ([src]) y cuándo ([at]);
     * [pend] = una tasa leída que saltó 5 % o más y espera "Usar" o "Seguir" (0 = nada), leída en [pendAt].
     */
    @Serializable
    data class Cloud(val base: Long = 0, val src: String = BC, val at: Long = 0, val pend: Long = 0, val pendAt: Long = 0)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun parseAuto(text: String?): Auto = if (text.isNullOrBlank()) Auto() else
        runCatching { json.decodeFromString(Auto.serializer(), text) }.getOrDefault(Auto()).let { it.copy(margin = it.margin.coerceIn(0, MARGIN_MAX)) }
    fun encodeAuto(a: Auto): String = json.encodeToString(Auto.serializer(), a.copy(margin = a.margin.coerceIn(0, MARGIN_MAX)))
    fun parseCloud(text: String?): Cloud = if (text.isNullOrBlank()) Cloud() else
        runCatching { json.decodeFromString(Cloud.serializer(), text) }.getOrDefault(Cloud()).let { if (it.src in sources) it else it.copy(src = BC) }
    fun encodeCloud(c: Cloud): String = json.encodeToString(Cloud.serializer(), c)

    fun auto(values: Map<String, String>): Auto = parseAuto(values[AUTO_KEY])
    fun cloud(values: Map<String, String>): Cloud = parseCloud(values[CLOUD_KEY])

    /** "61.26" */
    fun rateText(c: Long): String = "%.2f".format(c / 100.0)
    /** "6.2" (sin signo). */
    fun pctText(p: Double): String = "%.1f".format(abs(p))
    /** "subió" o "bajó". */
    fun moved(p: Double): String = if (p >= 0) "subió" else "bajó"
}
