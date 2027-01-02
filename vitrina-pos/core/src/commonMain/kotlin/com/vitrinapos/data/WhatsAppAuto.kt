package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * WhatsApp automático (API de WhatsApp Cloud de Meta): cada negocio conecta SU número de WhatsApp Business y la nube manda
 * sola los avisos (recordatorio de cuota, cuota atrasada, recibo de pago y "equipo listo" del taller) con plantillas
 * aprobadas por Meta. Sin conectar, todo sigue como antes: "Recordar" abre WhatsApp con el mensaje listo.
 *
 * Aquí está lo que comparten la app y la nube (sin red, para probarlo solo): las plantillas con su texto en español, lo que
 * va en cada {{n}}, lo público de la conexión (la clave de Meta nunca está aquí: la guarda cifrada la nube y no vuelve a
 * ningún equipo), quién recibe mensajes (solo los clientes que aceptaron) y el "BAJA" para no recibir más.
 */
object WhatsAppAuto {
    /** La clave en la configuración del negocio con lo público de la conexión ([Public]). Solo la escribe la nube. */
    const val SETTING = "waCloud"
    /** Precio aproximado de cada mensaje de utilidad en República Dominicana (US$, lo puede cambiar el negocio). */
    const val DEFAULT_RATE = 0.0113
    /** La versión del API de Meta que se usa. */
    const val GRAPH = "https://graph.facebook.com/v21.0"
    /** El idioma de las plantillas (español). */
    const val LANG = "es"

    // El estado de cada plantilla en Meta.
    const val APPROVED = "APPROVED"
    const val PENDING = "PENDING"
    const val REJECTED = "REJECTED"
    const val PAUSED = "PAUSED"
    const val NONE = "NONE"

    /** "Revisar la conexión": la clave dejó de servir (Meta contestó que no vale). Mientras tanto no se manda nada. */
    const val CHECK_TOKEN = "Revisar la conexión: Meta dice que la clave de acceso no sirve"

    /**
     * Las plantillas que usamos (categoría UTILIDAD: avisos de una cuenta, nunca promociones). Meta no deja que una plantilla
     * empiece o termine con una variable ni que dos variables vayan pegadas; cada {{n}} lleva un ejemplo para la revisión.
     * [preview]: el mismo texto con nombres fáciles ({nombre}, {monto}…) para la pantalla. [buttons]: los botones de respuesta
     * rápida (lo que tocan vuelve al webhook).
     */
    enum class Tpl(val key: String, val title: String, val metaName: String, val body: String, val example: List<String>, val preview: String,
                   val buttons: List<String> = emptyList()) {
        REMINDER(
            "recordatorio", "Recordatorio de cuota", "vitrina_recordatorio_cuota",
            "Hola {{1}}, te recordamos que tu cuota de {{2}} del {{3}} vence {{4}}. Para ver tus cuotas o pagar: {{5}}. " +
                "Si no quieres recibir estos avisos, responde BAJA.",
            listOf("María", "RD\$1,250", "Galaxy A15 128 GB", "mañana, vie 20 dic", "https://vitrinapos.com/fiado/12.abc/F-0012.def"),
            "\"Hola {nombre}, tu cuota de {monto} del {equipo} vence {fecha}. Para ver tus cuotas o pagar: {enlace}\"",
        ),
        LATE(
            "atrasada", "Cuota atrasada", "vitrina_cuota_atrasada",
            "Hola {{1}}, tu cuota del {{2}} tiene {{3}} de atraso. Lo pendiente es {{4}}. Para ver tus cuotas o pagar: {{5}}. " +
                "Si ya pagaste, ignora este mensaje. Para no recibir estos avisos, responde BAJA.",
            listOf("María", "Galaxy A15 128 GB", "3 días", "RD\$1,250 más RD\$150 de recargo", "https://vitrinapos.com/fiado/12.abc/F-0012.def"),
            "\"Tu cuota de {monto} tiene {días} de atraso…\"",
        ),
        RECEIPT(
            "recibo", "Recibo de pago", "vitrina_recibo_pago",
            "Hola {{1}}, recibimos tu pago de {{2}} del {{3}}. {{4}} ¡Gracias por tu pago!",
            listOf("María", "RD\$1,250", "Galaxy A15 128 GB", "Te falta RD\$13,600."),
            "\"Recibimos tu pago de {monto}. Te falta {saldo}.\"",
        ),
        REPAIR_READY(
            "listo", "Equipo listo (Taller)", "vitrina_equipo_listo",
            "Hola {{1}}, tu {{2}} (orden {{3}}) ya está listo para retirar. {{4}} ¡Te esperamos!",
            listOf("María", "Galaxy A15", "T-0042", "Saldo pendiente: RD\$1,500."),
            "\"Tu {equipo} está listo para recoger\"",
        ),
        /** Fiados (90): el resumen de cada mañana para el dueño (a su número, si lo pidió en Configuración de fiados). */
        DAILY(
            "resumen", "Resumen diario (para el dueño)", "vitrina_resumen_diario",
            "Resumen de fiados de {{1}} ({{2}}): vencen hoy {{3}}; atrasados {{4}}; cobrado ayer {{5}}; pagos en línea por revisar {{6}}; " +
                "comprobantes por aprobar {{7}}. Los detalles están en Vitrina.",
            listOf("Bladi Tech", "martes 24 dic", "3 por RD\$4,617", "2 por RD\$11,600", "RD\$6,250 en 5 cobros", "1", "0"),
            "\"Vencen hoy {n} · Atrasados {n} · Cobrado ayer {monto}…\"",
        ),
        /** Masajes (93): el recordatorio de la cita (un día antes y el mismo día), con sus dos botones (ver [ApptReminders]). */
        APPT_REMINDER(
            "cita", "Recordatorio de cita", "vitrina_recordatorio_cita",
            "Hola {{1}} 👋 Te recordamos tu cita en {{2}}:\n📅 {{3}}\n💆 {{4}}\n{{5}}\n\n¿Nos confirmas?",
            listOf("Laura", "Spa Armonía", "mañana viernes 11 de diciembre, 9:00 a. m.", "Relajante 60 min con Ana", "📍 Cómo llegar: https://maps.app.goo.gl/abc123"),
            "\"Te recordamos tu cita en {negocio}: {día y hora} · {servicio} con {terapeuta}. ¿Nos confirmas?\" · Sí, confirmo · Necesito cambiarla",
            listOf("Sí, confirmo", "Necesito cambiarla"),
        ),
        /** Masajes (93): al agendar una cita (también las de la página de reservas), si el negocio lo encendió. */
        APPT_BOOKED(
            "agendada", "Cita agendada", "vitrina_cita_agendada",
            "Hola {{1}} 👋 Tu cita en {{2}} quedó agendada:\n📅 {{3}}\n💆 {{4}}\n{{5}}\n\nSi necesitas cambiarla, respóndenos por aquí.",
            listOf("Laura", "Spa Armonía", "viernes 11 de diciembre, 9:00 a. m.", "Relajante 60 min con Ana", "📍 Cómo llegar: https://maps.app.goo.gl/abc123"),
            "\"Tu cita quedó agendada: {día y hora} · {servicio} con {terapeuta}…\"",
        );

        /** Las de Masajes (salen en la pantalla de WhatsApp automático solo con el módulo de masajes). */
        val spa: Boolean get() = this == APPT_REMINDER || this == APPT_BOOKED

        /** El módulo de cada plantilla: cuotas, recibo y resumen son de Fiados de equipos; "Equipo listo", del taller; las citas, de masajes. */
        val feature: Feature get() = when (this) {
            REMINDER, LATE, RECEIPT, DAILY -> Feature.FIADOS
            REPAIR_READY -> Feature.TALLER
            APPT_REMINDER, APPT_BOOKED -> Feature.SPA
        }

        companion object {
            fun of(key: String): Tpl? = entries.firstOrNull { it.key == key }
            fun byMeta(name: String): Tpl? = entries.firstOrNull { it.metaName == name }
        }
    }

    /**
     * ¿Le aplica esta plantilla al negocio? Cada una con su módulo, con la regla única ([BusinessFeatures.shown]): las de cuotas,
     * recibo y resumen con Fiados de equipos; "Equipo listo" con el taller; las de citas con masajes. Un spa no ve (ni se le
     * crean en Meta) las de fiados ni la del taller. La usan la pantalla de la app, el estado y "Crear las plantillas" de la nube.
     */
    fun applies(t: Tpl, ctx: FeatureCtx): Boolean = BusinessFeatures.shown(ctx, t.feature)

    /** Las plantillas que le aplican (vacío = al negocio no le sirve WhatsApp automático: la fila no sale en Configuración). */
    fun applying(ctx: FeatureCtx): List<Tpl> = Tpl.entries.filter { applies(it, ctx) }

    /**
     * "Acepta recibir avisos por WhatsApp": lo que recibe el cliente, según lo que le aplica al negocio (null = ninguna
     * plantilla le aplica: la casilla no sale).
     */
    fun optInText(ctx: FeatureCtx): String? {
        val parts = buildList {
            if (BusinessFeatures.shown(ctx, Feature.SPA)) add("Recordatorios de sus citas")
            if (BusinessFeatures.shown(ctx, Feature.TALLER)) add("Aviso cuando su equipo esté listo")
            if (BusinessFeatures.shown(ctx, Feature.FIADOS)) add("Recordatorios de cuotas y recibos")
        }
        if (parts.isEmpty()) return null
        val first = parts.first()
        val rest = parts.drop(1).map { it.replaceFirstChar(Char::lowercase) }
        return (listOf(first) + rest).let { l -> if (l.size == 1) l[0] else l.dropLast(1).joinToString(", ") + " y " + l.last() }
    }

    /** Una plantilla: si se usa (el interruptor) y cómo está en Meta. */
    @Serializable
    data class TplState(val on: Boolean = false, val status: String = NONE)

    /**
     * Lo público de la conexión (lo ven todos los equipos del negocio; nunca lleva claves): conectado, el número y su nombre,
     * el aviso de "Revisar la conexión", el precio por mensaje y las plantillas.
     */
    @Serializable
    data class Public(
        val on: Boolean = false,
        val number: String = "",
        val name: String = "",
        val check: String = "",
        val rate: Double = DEFAULT_RATE,
        val templates: Map<String, TplState> = emptyMap(),
    ) {
        fun tpl(t: Tpl): TplState = templates[t.key] ?: TplState()
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun parse(text: String?): Public = if (text.isNullOrBlank()) Public() else runCatching { json.decodeFromString(Public.serializer(), text) }.getOrDefault(Public()).let(::clean)
    fun encode(p: Public): String = json.encodeToString(Public.serializer(), clean(p))
    fun of(values: Map<String, String>): Public = parse(values[SETTING])

    private fun clean(p: Public) = p.copy(
        number = p.number.take(30), name = p.name.take(80), check = p.check.take(200),
        rate = if (p.rate.isNaN() || p.rate < 0) DEFAULT_RATE else p.rate.coerceAtMost(1.0),
        templates = p.templates.filterKeys { Tpl.of(it) != null }.mapValues { (_, v) -> v.copy(status = v.status.takeIf { it in statuses } ?: NONE) },
    )

    private val statuses = setOf(APPROVED, PENDING, REJECTED, PAUSED, NONE)

    /** El estado que contesta Meta, a uno de los nuestros (APPROVED, PENDING, REJECTED, PAUSED). */
    fun metaStatus(s: String): String = when (s.uppercase()) {
        "APPROVED" -> APPROVED
        "PENDING", "IN_APPEAL", "PENDING_DELETION" -> PENDING
        "PAUSED" -> PAUSED
        "REJECTED", "DISABLED", "DELETED", "LIMIT_EXCEEDED" -> REJECTED
        else -> NONE
    }

    /** "Aprobada", "En revisión", "Rechazada", "Pausada", "No creada". */
    fun statusLabel(s: String): String = when (s) {
        APPROVED -> "Aprobada"; PENDING -> "En revisión"; REJECTED -> "Rechazada"; PAUSED -> "Pausada"; else -> "No creada"
    }

    /** ¿Se manda sola esta plantilla? Conectado, sin "Revisar la conexión", encendida y aprobada por Meta. */
    fun ready(p: Public, t: Tpl): Boolean = p.on && p.check.isBlank() && p.tpl(t).let { it.on && it.status == APPROVED }

    /** ¿Este cliente recibe mensajes automáticos? Solo si aceptó y tiene un teléfono de WhatsApp. */
    fun optedIn(c: com.vitrinapos.db.Client?): Boolean = c != null && c.waOptIn == 1L

    /** ¿Le llega sola esta plantilla a este cliente? (lo que hace la nube; la app lo usa para decir "le llega solo"). */
    fun willSend(p: Public, t: Tpl, c: com.vitrinapos.db.Client?, country: String): Boolean =
        ready(p, t) && optedIn(c) && whatsappNumber(c!!.phone, country) != null

    /** El costo aproximado de [count] mensajes: "US$3.80". */
    fun cost(count: Int, rate: Double): String = "US$" + String.format(java.util.Locale.US, "%,.2f", count * rate)

    // ---------------- Lo que va en cada {{n}} ----------------

    /** Meta no acepta saltos de línea, tabuladores ni más de 4 espacios seguidos en una variable, ni una variable vacía. */
    fun param(s: String): String = s.replace(Regex("[\\n\\r\\t]+"), " ").replace(Regex(" {2,}"), " ").trim().take(300).ifBlank { "-" }

    /** Sin la página del cliente (sin la llave de los enlaces), lo que va donde iría el enlace. */
    const val NO_LINK = "pasa por la tienda"

    /** "hoy", "mañana, vie 20 dic" o "el vie 20 dic". */
    fun whenText(due: LocalDate, today: LocalDate): String = when (due) {
        today -> "hoy"
        today.plus(DatePeriod(days = 1)) -> "mañana, ${DatePick.dayShort(due)}"
        else -> "el ${DatePick.dayShort(due)}"
    }

    /** El recordatorio que toca (la plantilla y sus variables): atrasada si tiene atraso; si no, el de la próxima cuota. */
    fun reminder(r: Fiados.Row, sym: String, link: String, today: LocalDate = r.today): Pair<Tpl, List<String>> {
        val l = link.ifBlank { NO_LINK }
        if (r.lateDays > 0) return Tpl.LATE to listOf(
            r.firstName, r.f.device, "${r.lateDays} ${if (r.lateDays == 1) "día" else "días"}",
            Money.whole(r.dueNow, sym) + if (r.feesDue > 0) " más ${Money.whole(r.feesDue, sym)} de recargo" else "", l,
        ).map(::param)
        val n = r.next
        return Tpl.REMINDER to listOf(r.firstName, Money.whole(n?.left ?: 0, sym), r.f.device, n?.c?.due?.let { whenText(it, today) } ?: "pronto", l).map(::param)
    }

    /** El recibo de un cobro: lo que pagó y lo que falta (o "¡Tu fiado quedó saldado!"). */
    fun receipt(r: Fiados.Row, amount: Long, left: Long, sym: String): List<String> =
        listOf(r.firstName, Money.whole(amount, sym), r.f.device, if (left <= 0) "¡Tu fiado quedó saldado!" else "Te falta ${Money.whole(left, sym)}.").map(::param)

    /** "Equipo listo" del taller: el saldo de "Debe pagar al retirar" (o "Ya está pagado"). */
    fun repairReady(s: AppSettings, r: com.vitrinapos.db.RepairOrder, linesTotal: Long? = null): List<String> {
        val due = r.due(linesTotal)
        val money = when {
            due.kind == RepairDue.Kind.OWES -> "Saldo pendiente: ${Money.whole(due.amount, s.currencySymbol)}."
            due.kind == RepairDue.Kind.PAID && due.price > 0 -> "Ya está pagado, solo pasa a buscarlo."
            else -> "Pasa a buscarlo cuando quieras."
        }
        return listOf(r.clientName.trim().substringBefore(' ').ifBlank { "cliente" }, r.deviceName, r.code, money).map(::param)
    }

    /** El resumen diario del dueño (90): lo que va en cada {{n}}. */
    fun daily(d: Fiados.Daily, business: String, day: LocalDate, sym: String): List<String> = listOf(
        business, DatePick.dayShort(day), "${d.todayCount} por ${Money.whole(d.todayAmount, sym)}", "${d.lateCount} por ${Money.whole(d.lateAmount, sym)}",
        "${Money.whole(d.yesterdayAmount, sym)} en ${d.yesterdayCount} ${if (d.yesterdayCount == 1) "cobro" else "cobros"}", d.onlineToCheck.toString(), d.proofs.toString(),
    ).map(::param)

    /** El texto de la plantilla con sus variables (para la prueba y lo que se anota). */
    fun fill(t: Tpl, params: List<String>): String = params.foldIndexed(t.body) { i, acc, p -> acc.replace("{{${i + 1}}}", p) }

    // ---------------- No recibir más ----------------

    private val stopWords = setOf("BAJA", "STOP", "PARAR", "NO MAS", "CANCELAR", "DARME DE BAJA", "UNSUBSCRIBE")

    /** ¿El cliente pidió no recibir más? ("BAJA", "Stop", "no más"…, sin importar acentos ni puntos). */
    fun isOptOut(text: String): Boolean {
        val n = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
            .uppercase().replace(Regex("[^A-Z ]"), " ").replace(Regex(" +"), " ").trim()
        return n in stopWords
    }

    /** ¿Este teléfono (como lo escribió el negocio) es el que escribió por WhatsApp? Compara los últimos 10 números. */
    fun samePhone(phone: String, waFrom: String, country: String): Boolean {
        val a = whatsappNumber(phone, country) ?: return false
        val b = waFrom.filter(Char::isDigit)
        return b.length >= 7 && (a == b || a.takeLast(10) == b.takeLast(10))
    }

    /** Lo que queda en el historial del fiado: "WhatsApp automático · entregado · Recordatorio de cuota". */
    fun logText(t: Tpl, state: String): String = "WhatsApp automático · $state · ${t.title}"

    /** Cómo se dice cada estado de un envío en el historial. */
    fun stateText(status: String): String = when (status) {
        "sent" -> "enviado"; "delivered" -> "entregado"; "read" -> "leído"; "failed" -> "no llegó"; else -> status
    }
}
