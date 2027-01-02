package com.vitrinapos.server

import com.vitrinapos.data.ApptReminders
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Repository
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.net.WaApptReply
import com.vitrinapos.net.WaApptSend
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory

/**
 * Masajes: el recordatorio de la cita por WhatsApp automático (maqueta aprobada). La nube revisa cada 15 minutos las citas de
 * los negocios con masajes y WhatsApp automático conectado y manda sola "Recordatorio de cita" (un día antes a la hora elegida
 * y el mismo día unas horas antes) y, si se encendió, "Cita agendada" (también enseguida al agendar, desde un equipo o desde la
 * página de reservas). Cuándo le toca a cada cita está en [ApptReminders].
 *
 * - Una sola vez por cita, por tipo y por hora de la cita: se aparta en la base central (whatsapp_cita) antes de mandarlo, así
 *   no se repite aunque el servidor se reinicie. Si la cita se mueve a otra hora, le vuelve a tocar.
 * - Solo a los clientes que aceptaron recibir avisos por WhatsApp (y no dijeron BAJA), y nunca para citas canceladas,
 *   terminadas, que no vinieron o que ya llegaron. Si Meta está ocupado, queda en la fila de reintentos de [WhatsAppCloud].
 * - Fuera de los pedidos: nadie espera a Meta.
 * - Las respuestas con los botones ("Sí, confirmo" / "Necesito cambiarla") las anota aquí la nube con una operación
 *   ([Op.SetAppointmentWa]), así llegan a todos los equipos, y se le contesta al cliente con texto libre (dentro de las 24 horas).
 */
class CitasWhatsApp(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("citas-whatsapp")

    /** La hora (las pruebas la cambian). */
    var clock: () -> Long = { System.currentTimeMillis() }

    /** Los negocios que pueden recibirlos: con masajes en el plan, sin suspender ni en solo lectura. */
    private fun eligible(): List<Long> = s.control.allBusinesses().filter { b ->
        if (b.suspended || !s.tenants.exists(b.id)) return@filter false
        val ent = runCatching { s.entitlements(b.id) }.getOrNull() ?: return@filter false
        Modules.SPA in ent.modules && PlanState.valueOf(ent.state) !in setOf(PlanState.READ_ONLY, PlanState.SUSPENDED)
    }.map { it.id }

    /** ¿Este negocio manda recordatorios solos? Masajes encendido, lo eligió y WhatsApp automático conectado (sin "Revisar la conexión"). */
    private fun on(repo: Repository): Boolean {
        val p = repo.waConfNow()
        return repo.currentSettings().modSpa && repo.apptRemindConfNow().on && p.on && p.check.isBlank()
    }

    /** Cada 15 minutos: los recordatorios que les tocan a las citas de todos los negocios. Devuelve cuántos salieron. */
    fun runAll(now: Long = clock()): Int {
        var sent = 0
        for (id in eligible()) runCatching { sent += s.tenants.use(id) { repo -> runOne(id, repo, now) } }
            .onFailure { log.error("Falló los recordatorios de citas del negocio {}", id, it) }
        if (sent > 0) log.info("Recordatorios de citas enviados por WhatsApp: {}", sent)
        return sent
    }

    /** Los recordatorios que le tocan ahora a las citas de un negocio (de hoy y mañana, y las recién agendadas). */
    fun runOne(biz: Long, repo: Repository, now: Long = clock()): Int {
        if (!on(repo)) return 0
        val cfg = repo.apptRemindConfNow()
        val today = com.vitrinapos.data.Time.startOfDay(now)
        val list = (repo.db.agendaQueries.between(today, com.vitrinapos.data.Time.addDays(today, 2)).executeAsList() +
            (if (cfg.onBooking) repo.db.agendaQueries.createdSince(now - ApptReminders.BOOKED_HOURS * 3_600_000L).executeAsList() else emptyList()))
            .distinctBy { it.id }
        var sent = 0
        for (a in list) for (kind in ApptReminders.due(cfg, a, now)) {
            if (kind == ApptReminders.BOOKED && repo.db.bookingQueries.holdOfAppointment(a.id).executeAsOne() > 0) continue
            if (send(biz, repo, a, kind, now, "Recordatorios de citas") == WhatsAppCloud.Result.SENT) sent++
        }
        return sent
    }

    /** "Al agendar": enseguida, sin esperar la revisión de cada 15 minutos (si está encendido y le toca). */
    fun booked(biz: Long, repo: Repository, appointmentId: Long, who: String) {
        if (!on(repo)) return
        val a = repo.db.agendaQueries.byId(appointmentId).executeAsOneOrNull() ?: return
        val now = clock()
        if (ApptReminders.BOOKED !in ApptReminders.due(repo.apptRemindConfNow(), a, now)) return
        if (repo.db.bookingQueries.holdOfAppointment(a.id).executeAsOne() > 0) return
        send(biz, repo, a, ApptReminders.BOOKED, now, who)
    }

    /** Por qué esta cita no recibe el recordatorio solo (null = sí lo recibe). */
    private fun whyNot(repo: Repository, a: com.vitrinapos.db.Appointment, t: WhatsAppAuto.Tpl): String? {
        val country = repo.currentSettings().whatsappCountry
        val client = ApptReminders.clientOf(a, repo.db.clientQueries.selectAll().executeAsList(), country)
        return when {
            !WhatsAppAuto.ready(repo.waConfNow(), t) -> "\"${t.title}\" no está lista"
            !WhatsAppAuto.optedIn(client) -> "No aceptó recibir avisos por WhatsApp"
            whatsappNumber(ApptReminders.phoneOf(a, client), country) == null -> "No tiene teléfono"
            else -> null
        }
    }

    /**
     * Manda el recordatorio [kind] de la cita (si el cliente lo recibe y no salió ya para esa hora). Lo aparta antes en la base
     * central. Al salir "un día antes" o "el mismo día", la cita queda como avisada (lo ven todos los equipos).
     */
    private fun send(biz: Long, repo: Repository, a: com.vitrinapos.db.Appointment, kind: String, now: Long, who: String): WhatsAppCloud.Result? {
        val t = ApptReminders.template(kind)
        whyNot(repo, a, t)?.let { return null }
        val row = s.control.waApptClaim(biz, a.id, kind, a.startAt) ?: return null
        val res = deliver(biz, repo, a, kind, now, who)
        when (res.result) {
            WhatsAppCloud.Result.SENT -> s.control.waApptSet(row, "enviado", res.wamid)
            WhatsAppCloud.Result.RETRY -> {
                s.control.waApptSet(row, "fila")
                s.whatsapp.enqueue(biz, repo, WhatsAppCloud.Retry(t.key, 0, emptyList(), who, next = now + WhatsAppCloud.BACKOFF_MIN[0] * 60_000L, first = now,
                    citaId = a.id, citaKind = kind, citaRow = row))
            }
            else -> s.control.waApptSet(row, "error", detail = res.detail)
        }
        return res.result
    }

    private fun deliver(biz: Long, repo: Repository, a: com.vitrinapos.db.Appointment, kind: String, now: Long, who: String): WhatsAppCloud.Sent {
        val st = repo.currentSettings()
        val t = ApptReminders.template(kind)
        val client = ApptReminders.clientOf(a, repo.db.clientQueries.selectAll().executeAsList(), st.whatsappCountry)
        val params = ApptReminders.params(a, Bookings.pageName(st, BookingKind.SPA), Bookings.mapsUrl(st, BookingKind.SPA), now)
        val res = s.whatsapp.sendTemplate(biz, repo, t.metaName, WhatsAppAuto.LANG, ApptReminders.phoneOf(a, client), params, t.key, null, who,
            payloads = if (t.buttons.isNotEmpty()) ApptReminders.payloads(a.id) else emptyList())
        if (res.result == WhatsAppCloud.Result.SENT && kind != ApptReminders.BOOKED)
            repo.applyLocal(Op.MarkReminded(a.id), "WhatsApp automático", "Nube", MAIN_BRANCH)
        return res
    }

    /** La fila de reintentos (Meta estaba ocupado): se arma de nuevo; si la cita ya no espera al cliente, no sale. */
    fun retry(biz: Long, repo: Repository, r: WhatsAppCloud.Retry, now: Long): WhatsAppCloud.Result? {
        val a = repo.db.agendaQueries.byId(r.citaId).executeAsOneOrNull()
        val t = ApptReminders.template(r.citaKind)
        if (a == null || !ApptReminders.active(a.status) || a.startAt <= now || !on(repo) || whyNot(repo, a, t) != null) {
            runCatching { s.control.waApptSet(r.citaRow, "error", detail = "Ya no tocaba") }
            return null
        }
        val res = deliver(biz, repo, a, r.citaKind, now, r.who)
        when (res.result) {
            WhatsAppCloud.Result.SENT -> s.control.waApptSet(r.citaRow, "enviado", res.wamid)
            WhatsAppCloud.Result.RETRY -> {}
            else -> s.control.waApptSet(r.citaRow, "error", detail = res.detail)
        }
        return res.result
    }

    // ---------- Las respuestas con los botones ----------

    /**
     * El cliente tocó un botón del recordatorio: "Sí, confirmo" (la cita queda Confirmada) o "Necesito cambiarla" (el aviso
     * amarillo en la agenda). Se anota con una operación y se le contesta. Devuelve false si el botón no es de una cita.
     */
    fun onButton(biz: Long, repo: Repository, c: WhatsAppCloud.Creds, m: JsonObject, from: String, country: String): Boolean {
        val b = m["button"]?.jsonObject ?: return false
        val (kind, id) = ApptReminders.parsePayload(b["payload"]?.jsonPrimitive?.contentOrNull) ?: run {
            // Sin lo que llevaba el botón: por su texto y el mensaje al que responde.
            val k = ApptReminders.answerOf(b["text"]?.jsonPrimitive?.contentOrNull.orEmpty()) ?: return false
            val ctx = m["context"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull ?: return false
            k to (s.control.waApptByWamid(biz, ctx) ?: return false)
        }
        val a = repo.db.agendaQueries.byId(id).executeAsOneOrNull() ?: return false
        // Solo el cliente de esa cita (con el mismo teléfono) puede responder por ella.
        val client = ApptReminders.clientOf(a, repo.db.clientQueries.selectAll().executeAsList(), country)
        if (!WhatsAppAuto.samePhone(ApptReminders.phoneOf(a, client), from, country)) return false
        val now = clock()
        val at = m["timestamp"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.times(1000)?.takeIf { it in (now - 7 * 86_400_000L)..(now + 60_000L) } ?: now
        if (!ApptReminders.active(a.status)) return true
        repo.applyLocal(Op.SetAppointmentWa(a.id, kind, at), "WhatsApp automático", "Nube", MAIN_BRANCH)
        val text = if (kind == Op.SetAppointmentWa.CONFIRM) ApptReminders.thanksText(a.clientName, a.startAt, now) else ApptReminders.CHANGE_REPLY
        // De fondo: Meta espera la respuesta del webhook enseguida y no tiene que esperar a su propio envío.
        s.background.run("whatsapp-cita") { runCatching { s.whatsapp.sendText(c, from, text) } }
        return true
    }

    // ---------- La pantalla ----------

    /** Cómo van los recordatorios de las citas que empiezan entre [from] y [to] (para la lista "Mañana"). */
    fun sends(biz: Long, from: Long, to: Long): WaApptReply =
        WaApptReply(s.control.waApptSends(biz, from, to).map { WaApptSend(it.cita, it.kind, it.status, it.at) })
}

/** Lo que pide la pantalla "Recordatorios de citas" (quien trabaja en la agenda). */
fun Route.citasWhatsappApi(s: VitrinaServer) {
    get("/whatsapp/citas") {
        val ctx = s.device(call)
        val biz = ctx.claims.business
        val repo = s.tenants.repo(biz)
        val u = s.user(call, ctx, repo)
        val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
        if (users.isNotEmpty() && (u == null || !(Rules.can(u, Permission.SELL) || Rules.can(u, Permission.CLIENTS))))
            throw ApiError(HttpStatusCode.Forbidden, "No tienes permiso para ver los recordatorios")
        val p = call.request.queryParameters
        val from = p["desde"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Falta desde cuándo")
        val to = p["hasta"]?.toLongOrNull()?.coerceAtMost(from + 8 * 86_400_000L) ?: (from + 86_400_000L)
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(s.citas.sends(biz, from, to))
    }
}
