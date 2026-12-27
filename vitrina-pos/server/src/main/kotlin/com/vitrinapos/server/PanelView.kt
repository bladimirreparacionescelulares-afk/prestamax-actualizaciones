package com.vitrinapos.server

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZonedDateTime

/** Lo que muestra Inicio en el panel: ingreso al mes (negocios al día) y cómo va contra el mes pasado. */
@Serializable data class PanelHome(
    /** Lo que pagan cada mes los negocios al día: plan + módulos extra (centavos). */
    val monthly: Long,
    /** Lo mismo, como quedó el mes pasado (null si el panel no lo vio ese mes). */
    val monthlyPrev: Long? = null,
    /** Nombre del mes pasado ("noviembre"). */
    val prevMonthName: String = "",
    /** Negocios al día (pagando). */
    val paying: Int = 0,
    /** Cobrado este mes y el mes pasado (pagos aprobados, centavos). */
    val paidMonth: Long = 0, val paidPrevMonth: Long = 0,
    /** Equipos que se conectaron en los últimos 7 días. */
    val devices7d: Int = 0,
)

@Serializable data class DeleteBusiness(val confirm: String = "")

/**
 * Actividad del panel en palabras (las filas guardadas no cambian): nombres de negocios en vez de "negocio 6",
 * RD$ en vez de centavos, fechas en vez de milisegundos y el nombre de cada plan y módulo.
 */
object PanelActivity {
    private val MONTHS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic")
    val MONTH_NAMES = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

    /** "RD$ 1,500" (con centavos solo si los hay). */
    fun money(cents: Long): String {
        val s = String.format(java.util.Locale.US, "%,.2f", cents / 100.0)
        return "RD$ " + s.removeSuffix(".00")
    }

    /** "12 ene 2027" en hora de RD. */
    fun date(ms: Long): String {
        val d = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), Tenants.ZONE)
        return "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"
    }

    /** "2026-12-01" → "1 dic 2026". */
    private fun day(iso: String): String = runCatching {
        val d = java.time.LocalDate.parse(iso.trim())
        "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"
    }.getOrDefault(iso)

    private fun limit(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

    /** Una fila de la actividad en palabras. [kind]: pagos, planes, negocios o servidor (para filtrar). */
    fun render(action: String, detail: String, at: Long, businesses: Map<Long, String>, plans: Map<String, String>): AdminLogEntry {
        fun biz(id: Long?) = id?.let { businesses[it] } ?: if (id != null) "un negocio que ya no está (#$id)" else "un negocio"
        fun plan(id: String) = plans[id.trim()] ?: id.trim()
        fun module(k: String) = Modules.label(k.trim())
        // "negocio 6 …": de qué negocio habla y lo que sigue.
        val nm = Regex("^negocio (\\d+)\\s*(.*)$").find(detail)
        val bizId = nm?.groupValues?.get(1)?.toLongOrNull()
        val rest = nm?.groupValues?.get(2)?.removePrefix("·")?.trim().orEmpty()
        // "plan: lo demás".
        val pm = Regex("^([a-z0-9-]+): (.*)$").find(detail)
        val pid = pm?.groupValues?.get(1).orEmpty()
        val prest = pm?.groupValues?.get(2).orEmpty()
        val dot = detail.split(" · ").map { it.trim() }

        fun e(text: String, sub: String, kind: String, icon: String) = AdminLogEntry(action, detail, at, text, sub, kind, icon)
        return when (action) {
            "Registró un pago" -> {
                val until = Regex("hasta (\\d{11,})").find(rest)?.groupValues?.get(1)?.toLongOrNull()
                e("Registró un pago", listOfNotNull(biz(bizId), until?.let { "plan hasta el ${date(it)}" }).joinToString(" · "), "pagos", "💵")
            }
            "Cambió el plan" -> e("Cambió el plan de ${biz(bizId)}", rest.removePrefix("→").trim().takeIf { it.isNotEmpty() }?.let { "ahora en ${plan(it)}" }.orEmpty(), "negocios", "🔁")
            "Extendió la prueba" -> {
                val d = Regex("(\\d+) días").find(rest)?.groupValues?.get(1)?.toIntOrNull()
                e("Dio más días de prueba", listOfNotNull(biz(bizId), d?.let { limit(it, "día más", "días más") }).joinToString(" · "), "negocios", "⏳")
            }
            "Suspendió" -> e("Suspendió ${biz(bizId)}", rest.takeIf { it.isNotEmpty() }?.let { "por $it" }.orEmpty(), "negocios", "⛔")
            "Reactivó" -> e("Reactivó ${biz(bizId)}", "", "negocios", "✅")
            Suspension.LOG -> e("${biz(bizId).replaceFirstChar { it.uppercase() }} se reactivó al pagar", Suspension.LOG + rest.removePrefix("pago").trim().takeIf { it.isNotEmpty() }?.let { " · pago n.º $it" }.orEmpty(), "negocios", "✅")
            "Agregó un módulo" -> e("Agregó el módulo ${module(rest)}", "a ${biz(bizId)}", "negocios", "🧩")
            "Quitó un módulo" -> e("Quitó el módulo ${module(rest)}", "de ${biz(bizId)}", "negocios", "🧩")
            "Quitó un equipo" -> e("Quitó un equipo de ${biz(bizId)}", "", "negocios", "📵")
            "Descargó un respaldo" -> e("Descargó un respaldo de ${biz(bizId)}", "", "negocios", "⬇️")
            "Restauró un negocio" -> {
                val m = Regex("copia del ([0-9-]+)(.*)").find(rest)
                e("Restauró ${biz(bizId)}", m?.let { "con la copia del ${day(it.groupValues[1])}${it.groupValues[2]}" } ?: rest, "negocios", "♻️")
            }
            "Cambió el nombre de un negocio" -> {
                val m = Regex("«(.*)» → «(.*)»").find(rest)
                e(if (m != null) "Cambió el nombre de «${m.groupValues[1]}» a «${m.groupValues[2]}»" else "Cambió el nombre de ${biz(bizId)}", "", "negocios", "✏️")
            }
            // Datos de la ficha (panel → Editar datos): "Cambió el tipo de negocio · «Farmacia» → «Supermercado»", de qué negocio abajo.
            "Cambió el tipo de negocio", "Cambió el nombre del dueño", "Cambió el correo del dueño", "Cambió el WhatsApp", "Cambió el teléfono", "Cambió el RNC" -> {
                val m = Regex("«(.*)» → «(.*)»").find(rest)
                e(if (m != null) "$action · «${m.groupValues[1]}» → «${m.groupValues[2]}»" else action, biz(bizId), "negocios", if (action == "Cambió el correo del dueño") "📧" else "✏️")
            }
            "Borró un negocio" -> e("Borró ${rest.ifBlank { biz(bizId) }}", "", "negocios", "🗑️")
            "Restableció una contraseña" -> e("Creó una contraseña temporal", detail, "negocios", "🔑")
            "Cambió precios" -> {
                val p = Regex("^(\\d+)/(\\d+)$").find(prest.trim())
                e("Cambió el precio del plan ${plan(pid)}", p?.let { "${money(it.groupValues[1].toLong())}/mes · ${money(it.groupValues[2].toLong())}/año" } ?: prest, "planes", "🏷️")
            }
            "Cambió los límites de un plan" -> {
                val p = Regex("^(\\d+) equipos, (\\d+) usuarios, (\\d+) sucursales").find(prest.trim())
                val sub = p?.let {
                    val dev = it.groupValues[1].toInt(); val us = it.groupValues[2].toInt(); val br = it.groupValues[3].toInt()
                    val unlimited = listOfNotNull("usuarios".takeIf { us == 0 }, "sucursales".takeIf { br == 0 })
                    listOfNotNull(limit(dev, "equipo", "equipos"), us.takeIf { it > 0 }?.let { limit(it, "usuario", "usuarios") },
                        br.takeIf { it > 0 }?.let { limit(it, "sucursal", "sucursales") },
                        unlimited.takeIf { it.isNotEmpty() }?.let { it.joinToString(" y ") + " sin límite" }).joinToString(" · ")
                } ?: prest
                e("Cambió los límites del plan ${plan(pid)}", sub, "planes", "📏")
            }
            "Creó un plan" -> e("Creó el plan ${dot.getOrNull(1) ?: plan(dot[0])}", "", "planes", "📦")
            "Cambió un plan" -> {
                val hidden = prest.endsWith("(oculto al crear cuenta)")
                e("Cambió el nombre o la descripción del plan ${prest.removeSuffix("(oculto al crear cuenta)").trim().ifBlank { plan(pid) }}",
                    if (hidden) "no se ofrece a los clientes nuevos" else "", "planes", "✏️")
            }
            "Agregó un módulo a un plan" -> e("Agregó ${module(dot.getOrElse(1) { "" })} al plan ${plan(dot[0])}", "", "planes", "🧩")
            "Quitó un módulo de un plan" -> e("Quitó ${module(dot.getOrElse(1) { "" })} del plan ${plan(dot[0])}", "", "planes", "🧩")
            "Aprobó un pago" -> e("Aprobó un pago", detail.replace(".00", ""), "pagos", "✅")
            "Rechazó un pago" -> e("Rechazó un pago", detail.replace(".00", ""), "pagos", "✖️")
            "Encendió el cobro automático", "Apagó el cobro automático", "Cambió los ajustes de cobro" -> e(action, "", "pagos", "⚙️")
            "Reintentó un cobro automático" -> e(action, detail, "pagos", "🔁")
            "Envió el enlace de pago" -> e(action, detail, "pagos", "✉️")
            "Pidió hacer las copias ahora" -> e(action, "", "servidor", "💾")
            "Cambió el correo de las alertas" -> e(action, detail, "servidor", "🔔")
            else -> {
                // Algo que todavía no sabe decir: la acción tal cual, con nombres y montos donde se reconocen.
                val sub = detail
                    .replace(Regex("negocio (\\d+)")) { biz(it.groupValues[1].toLongOrNull()) }
                    .replace(Regex("\\b(\\d{12,13})\\b")) { date(it.groupValues[1].toLong()) }
                e(action, sub, "otros", "•")
            }
        }
    }

    /** Desde cuándo está suspendido cada negocio (la última vez que se suspendió desde el panel). */
    fun suspendedSince(rows: List<Triple<String, String, Long>>): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        val done = HashSet<Long>()
        // Las filas vienen de la más nueva a la más vieja: la primera de cada negocio manda.
        for ((action, detail, at) in rows) {
            val id = Regex("^negocio (\\d+)").find(detail)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            if (id in done) continue
            when (action) { "Suspendió" -> { out[id] = at; done += id }; "Reactivó", Suspension.LOG -> done += id }
        }
        return out
    }
}
