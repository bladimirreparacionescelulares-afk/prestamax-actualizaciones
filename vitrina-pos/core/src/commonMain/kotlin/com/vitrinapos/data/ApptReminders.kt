package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Masajes: recordatorio automático de la cita por WhatsApp (maqueta aprobada). Con el WhatsApp automático conectado
 * (Configuración → Mensajes), la nube manda sola "Recordatorio de cita" (un día antes a una hora y el mismo día unas horas
 * antes) con dos botones, "Sí, confirmo" y "Necesito cambiarla", y, si se quiere, "Cita agendada" al agendar. Solo a los
 * clientes que aceptaron recibir avisos por WhatsApp (BAJA lo apaga, como en los fiados) y nunca a una cita cancelada,
 * terminada o que no vino. Sin conectar, "Recordar mañana" sigue a mano como antes.
 *
 * Aquí está lo que comparten la app y la nube (sin red, para probarlo solo): lo que eligió el negocio, cuándo le toca a cada
 * cita, lo que va en cada {{n}} de las plantillas, los botones y las respuestas, y cómo se ve cada cita en la lista "Mañana".
 */
object ApptReminders {
    /** La clave en la configuración del negocio con lo que eligió ([Config]). */
    const val SETTING = "spaWaReminders"

    // Los recordatorios de cada cita (cada uno sale una sola vez por cita y por hora de la cita).
    const val BEFORE = "antes"
    const val SAME_DAY = "dia"
    const val BOOKED = "agendada"

    /** Horas de gracia para "un día antes" si el servidor estuvo apagado a esa hora (como los fiados). */
    const val CATCH_UP = 2
    /** El mismo día, nunca antes de esta hora (una cita a las 8:00 a. m. con "2 horas antes" sale a las 7:00 a. m.). */
    const val EARLIEST = 7
    /** "Al agendar": solo las citas hechas en estas últimas horas (las de antes de encenderlo no reciben nada). */
    const val BOOKED_HOURS = 2

    private const val HOUR = 3_600_000L

    /**
     * Lo que eligió el negocio en "Recordatorios de citas": apagado de entrada (cada negocio lo enciende al conectar su WhatsApp), un día antes a la hora [hour] (6:00 p. m. de entrada),
     * el mismo día [hoursBefore] horas antes (2 de entrada) y "Al agendar" (apagado de entrada).
     */
    @Serializable
    data class Config(
        val on: Boolean = false,
        val dayBefore: Boolean = true,
        val hour: Int = 18,
        val sameDay: Boolean = true,
        val hoursBefore: Int = 2,
        val onBooking: Boolean = false,
        /** Desde cuándo está encendido "Al agendar" (las citas de antes no reciben "Cita agendada"). */
        val bookingSince: Long = 0,
    )

    /** Las horas que se pueden elegir para "un día antes" (7:00 a. m. a 9:00 p. m.). */
    val hours = 7..21
    /** Cuántas horas antes, el mismo día. */
    val hoursBeforeChoices = listOf(1, 2, 3, 4)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun parse(text: String?): Config = if (text.isNullOrBlank()) Config() else runCatching { json.decodeFromString(Config.serializer(), text) }.getOrDefault(Config()).let(::clean)
    fun encode(c: Config): String = json.encodeToString(Config.serializer(), clean(c))
    fun of(values: Map<String, String>): Config = parse(values[SETTING])

    private fun clean(c: Config) = c.copy(hour = c.hour.coerceIn(hours.first, hours.last), hoursBefore = c.hoursBefore.coerceIn(1, 4))

    /** ¿La cita todavía espera al cliente? (Sin confirmar o Confirmada; nunca cancelada, terminada, que no vino o que ya llegó.) */
    fun active(status: String) = status == AppointmentStatus.PENDING || status == AppointmentStatus.CONFIRMED

    /** Cuándo sale "un día antes" para una cita que empieza en [start]: el día antes a la hora elegida. */
    fun dayBeforeAt(c: Config, start: Long): Long = Time.addDays(Time.startOfDay(start), -1) + c.hour * HOUR

    /** Cuándo sale "el mismo día": [Config.hoursBefore] horas antes, pero no antes de las [EARLIEST]:00 a. m. */
    fun sameDayAt(c: Config, start: Long): Long = maxOf(start - c.hoursBefore * HOUR, Time.startOfDay(start) + EARLIEST * HOUR)

    /**
     * Los recordatorios que le tocan ahora a esta cita (sin mirar si ya salieron: eso lo anota la nube, una vez por cita, por
     * tipo y por hora de la cita; si se mueve a otra hora, le vuelven a tocar).
     * - Un día antes: desde la hora elegida hasta [CATCH_UP] horas después (si el servidor estuvo apagado), y la cita es mañana.
     * - El mismo día: desde [sameDayAt] hasta 10 minutos antes, si no la agendaron ya dentro de ese rato y si el cliente no
     *   confirmó ya por WhatsApp (ya sabe que tiene la cita).
     * - Al agendar: una cita nueva (de las últimas [BOOKED_HOURS] horas, hecha después de encenderlo) que todavía no empieza.
     */
    fun due(c: Config, startAt: Long, status: String, createdAt: Long, waConfirmedAt: Long?, now: Long): List<String> {
        if (!c.on || !active(status) || startAt <= now) return emptyList()
        val out = mutableListOf<String>()
        if (c.onBooking && createdAt >= c.bookingSince && now - createdAt in 0..BOOKED_HOURS * HOUR && startAt > now + 30 * 60_000L) out += BOOKED
        val before = dayBeforeAt(c, startAt)
        if (c.dayBefore && now >= before && now < before + (CATCH_UP + 1) * HOUR && now < Time.startOfDay(startAt)) out += BEFORE
        val same = sameDayAt(c, startAt)
        if (c.sameDay && now >= same && now < startAt - 10 * 60_000L && createdAt < same && waConfirmedAt == null) out += SAME_DAY
        return out
    }

    fun due(c: Config, a: com.vitrinapos.db.Appointment, now: Long): List<String> = due(c, a.startAt, a.status, a.createdAt, a.waConfirmedAt, now)

    // ---------------- Lo que va en cada {{n}} ----------------

    fun firstName(name: String) = name.trim().substringBefore(' ').ifBlank { "cliente" }

    /** "mañana viernes 11 de diciembre, 9:00 a. m.", "hoy, 9:00 a. m." o "viernes 11 de diciembre, 9:00 a. m.". */
    fun whenText(start: Long, now: Long): String {
        val today = Time.startOfDay(now)
        val day = Time.startOfDay(start)
        val prefix = when (day) {
            today -> "hoy"
            Time.addDays(today, 1) -> "mañana " + Time.dayInWords(start)
            else -> Time.dayInWords(start)
        }
        return "$prefix, ${Time.time(start)}"
    }

    /** "Relajante 60 min con Ana". */
    fun serviceText(service: String, therapist: String) = service.trim() + if (therapist.isNotBlank()) " con ${therapist.trim()}" else ""

    /** La línea de "Cómo llegar" (si la página de masajes tiene su enlace de Google Maps); si no, "Te esperamos.". */
    fun mapsLine(url: String) = if (url.isBlank()) "Te esperamos." else "📍 Cómo llegar: ${url.trim()}"

    /** Las variables de "Recordatorio de cita" y de "Cita agendada" (las dos llevan lo mismo). */
    fun params(a: com.vitrinapos.db.Appointment, business: String, mapsUrl: String, now: Long): List<String> =
        listOf(firstName(a.clientName), business.ifBlank { "el negocio" }, whenText(a.startAt, now), serviceText(a.service, a.therapist), mapsLine(mapsUrl))
            .map(WhatsAppAuto::param)

    /** La plantilla de cada recordatorio. */
    fun template(kind: String): WhatsAppAuto.Tpl = if (kind == BOOKED) WhatsAppAuto.Tpl.APPT_BOOKED else WhatsAppAuto.Tpl.APPT_REMINDER

    // ---------------- Los botones y las respuestas ----------------

    /** Lo que lleva cada botón de "Recordatorio de cita" (vuelve en la respuesta): la cita y lo que tocó. */
    fun payloads(id: Long) = listOf("cita-si:$id", "cita-cambiar:$id")

    /** De lo que vuelve al tocar un botón: (CONFIRM o CHANGE, la cita). Null si no es de una cita. */
    fun parsePayload(p: String?): Pair<String, Long>? {
        val t = p?.trim().orEmpty()
        val id = t.substringAfter(':', "").toLongOrNull() ?: return null
        return when (t.substringBefore(':')) {
            "cita-si" -> Op.SetAppointmentWa.CONFIRM to id
            "cita-cambiar" -> Op.SetAppointmentWa.CHANGE to id
            else -> null
        }
    }

    private fun plain(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().trim()

    /** Por el texto del botón (si Meta no devolvió lo que llevaba): CONFIRM, CHANGE o null. */
    fun answerOf(buttonText: String): String? = when (plain(buttonText)) {
        plain(WhatsAppAuto.Tpl.APPT_REMINDER.buttons[0]) -> Op.SetAppointmentWa.CONFIRM
        plain(WhatsAppAuto.Tpl.APPT_REMINDER.buttons[1]) -> Op.SetAppointmentWa.CHANGE
        else -> null
    }

    /** La respuesta a "Sí, confirmo": "¡Gracias, Laura! Te esperamos mañana a las 9:00 a. m. 💚". */
    fun thanksText(clientName: String, start: Long, now: Long): String {
        val today = Time.startOfDay(now)
        val day = when (Time.startOfDay(start)) { today -> "hoy"; Time.addDays(today, 1) -> "mañana"; else -> "el " + Time.dayInWords(start) }
        return "¡Gracias, ${firstName(clientName)}! Te esperamos $day a las ${Time.time(start)} 💚"
    }

    /** La respuesta a "Necesito cambiarla". */
    const val CHANGE_REPLY = "Claro, te escribimos para buscar otra hora"

    /** El mensaje de "Abrir WhatsApp" del aviso de la agenda (a mano, desde el WhatsApp del negocio). */
    fun changeText(clientName: String, start: Long) =
        "Hola ${firstName(clientName)}, recibimos que necesitas cambiar tu cita de las ${Time.time(start)}. ¿Qué día y hora te queda mejor?"

    /** En el historial: "Cita: confirmó por WhatsApp", "Cita: pidió cambiarla por WhatsApp", "Cita: quitó el aviso de cambio". */
    fun auditTitle(kind: String) = when (kind) {
        Op.SetAppointmentWa.CONFIRM -> "Cita: confirmó por WhatsApp"
        Op.SetAppointmentWa.CHANGE -> "Cita: pidió cambiarla por WhatsApp"
        else -> "Cita: quitó el aviso de cambio"
    }

    /** Lo que un principal de antes (nivel de red anterior a [com.vitrinapos.net.NET_LEVEL_SPA_WA]) no entiende. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SetAppointmentWa

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para quitar el aviso de las citas que piden cambio"

    // ---------------- La lista "Mañana" de la pantalla ----------------

    /** Qué botón lleva cada cita de la lista: ninguno, Llamar o WhatsApp (a mano). */
    enum class Action { NONE, CALL, WHATSAPP }

    /** Cómo va el recordatorio de una cita: [text], la parte en verde [done] ("✓ Confirmó a las 6:12 p. m.") y el botón. */
    data class Row(val text: String, val done: String = "", val action: Action = Action.NONE)

    /**
     * Cómo se ve una cita en "Mañana". [auto]: los recordatorios salen solos (conectado, encendido y la plantilla aprobada);
     * [optedIn]: el cliente aceptó recibir avisos por WhatsApp; [sentAt] y [sendStatus]: el recordatorio que salió y cómo va
     * en Meta (sent, delivered, read, failed), si se sabe.
     */
    fun row(c: Config, a: com.vitrinapos.db.Appointment, auto: Boolean, optedIn: Boolean, hasPhone: Boolean, sentAt: Long?, sendStatus: String?): Row {
        val sent = sentAt ?: a.remindedAt
        return when {
            !hasPhone -> Row("Sin teléfono")
            a.waChangeAt != null -> Row("↺ Pidió cambiarla a las ${Time.time(a.waChangeAt!!)}", action = Action.WHATSAPP)
            a.waConfirmedAt != null -> Row(sent?.let { "💬 Recordatorio enviado ${Time.time(it)}" } ?: "💬 Por WhatsApp", "✓ Confirmó a las ${Time.time(a.waConfirmedAt!!)}")
            !auto -> Row(a.remindedAt?.let { "✓ Avisado a las ${Time.time(it)}" } ?: "Se manda a mano", action = Action.WHATSAPP)
            !optedIn -> Row("Sin permiso de WhatsApp automático: se manda a mano", action = Action.WHATSAPP)
            sendStatus == "failed" -> Row("No le llegó el WhatsApp: se manda a mano", action = Action.WHATSAPP)
            sent != null -> Row("💬 Enviado" + when (sendStatus) { "delivered" -> " · entregado"; "read" -> " · leído"; else -> "" } + " · todavía no responde", action = Action.CALL)
            c.dayBefore -> Row("💬 Sale solo a las ${Time.time(dayBeforeAt(c, a.startAt))}")
            c.sameDay -> Row("💬 Sale solo mañana a las ${Time.time(sameDayAt(c, a.startAt))}")
            else -> Row("Se manda a mano", action = Action.WHATSAPP)
        }
    }

    /** ¿El cliente de la cita aceptó recibir avisos por WhatsApp? (Su ficha, o la de un cliente con el mismo teléfono.) */
    fun optedIn(a: com.vitrinapos.db.Appointment, clients: List<com.vitrinapos.db.Client>, country: String): Boolean = clientOf(a, clients, country)?.waOptIn == 1L

    /** El cliente de la cita: el de la ficha, o el que aceptó avisos con el mismo teléfono (las reservas de la página no tienen ficha). */
    fun clientOf(a: com.vitrinapos.db.Appointment, clients: List<com.vitrinapos.db.Client>, country: String): com.vitrinapos.db.Client? {
        a.clientId?.let { id -> clients.firstOrNull { it.id == id }?.let { return it } }
        val num = whatsappNumber(a.phone, country) ?: return null
        return clients.firstOrNull { it.waOptIn == 1L && WhatsAppAuto.samePhone(it.phone, num, country) }
    }

    /** El teléfono de la cita (o el de su cliente). */
    fun phoneOf(a: com.vitrinapos.db.Appointment, client: com.vitrinapos.db.Client?) = a.phone.ifBlank { client?.phone.orEmpty() }
}
