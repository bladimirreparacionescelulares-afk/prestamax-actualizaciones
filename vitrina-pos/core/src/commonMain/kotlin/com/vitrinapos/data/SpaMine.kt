package com.vitrinapos.data

import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Appointment
import com.vitrinapos.db.SpaNote
import com.vitrinapos.net.Change
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Una cita de "Mi agenda" con lo que necesita la terapeuta: el aviso de salud, la última vez y lo que le queda del paquete. */
data class MyAppt(
    val a: Appointment, val health: String = "", val last: SpaNote? = null, val packLeft: Int? = null, val packSessions: Int? = null,
    val gift: Boolean = false, val note: SpaNote? = null,
)

/** "Mi agenda" de un día: las citas de la terapeuta, su comisión y sus propinas de ese día. */
data class MyDay(val therapist: String?, val list: List<MyAppt>, val commission: Long = 0, val tips: Long = 0)

/**
 * Masajes (96): "Solo mi agenda" ([Permission.SPA_OWN]). La terapeuta entra con su PIN (o con su correo en su celular) y solo
 * ve sus citas de hoy y mañana: marca Llegó, En cabina y Terminar y anota la nota de la sesión. No ve la caja, ni precios de
 * otros, ni reportes. Se la reconoce por su ficha en la lista de terapeutas (":u<id>") o por su nombre. Las reglas las revisan
 * la nube y el principal ([deny], [denyOwn]); su celular propio no recibe la caja, las ventas ni las cuentas ([filter]).
 */
object SpaMine {
    /** ¿Este usuario solo ve "Mi agenda"? (un administrador nunca: lo ve todo). */
    fun only(u: AppUser?): Boolean = u != null && u.role != Roles.ADMIN && Permission.SPA_OWN in Permissions.effective(u.role, u.permissions)

    /** El nombre con que sale en la agenda: su ficha en la lista de terapeutas o el mismo nombre (null = no está en la lista). */
    fun therapistOf(staff: List<Therapist>, u: AppUser): String? =
        (staff.firstOrNull { it.userId == u.id } ?: staff.firstOrNull { it.name.trim().equals(u.name.trim(), ignoreCase = true) })?.name

    fun therapistOf(s: AppSettings, u: AppUser): String? = therapistOf(Therapists.parse(s.spaTherapists), u)

    /** Lo que puede marcar en su cita. */
    val STATUSES = setOf(AppointmentStatus.ARRIVED, AppointmentStatus.IN_ROOM, AppointmentStatus.DONE)

    const val ONLY_TEXT = "Con \"Solo mi agenda\" solo puedes marcar tus citas y anotar la nota de la sesión"
    const val OTHER_TEXT = "Esa cita es de otra terapeuta"

    /** Lo que no puede hacer con "Solo mi agenda" (null = sí puede, o no tiene ese permiso). Lo revisa [OpRules.deny]. */
    fun deny(op: Op, u: AppUser): String? {
        if (!only(u)) return null
        return when (op) {
            is Op.SetAppointmentStatus -> when {
                op.status !in STATUSES -> "Con \"Solo mi agenda\" solo se marca Llegó, En cabina o Terminar"
                op.tip > 0 -> "La propina la anota la caja"
                else -> null
            }
            is Op.SaveSpaNote -> null
            // Lo que no pide permiso (ponchar, cambiar su PIN, anotar en la actividad) sigue igual.
            else -> if (OpRules.permissionFor(op) == null) null else ONLY_TEXT
        }
    }

    /** Que la cita sea suya (lo revisan la nube y el principal, que tienen la cita). */
    fun denyOwn(r: Repository, op: Op, u: AppUser?): String? {
        if (u == null || !only(u)) return null
        val id = when (op) { is Op.SetAppointmentStatus -> op.id; is Op.SaveSpaNote -> op.appointmentId; else -> return null }
        val a = r.db.agendaQueries.byId(id).executeAsOneOrNull() ?: return null
        val me = therapistOf(r.currentSettings(), u) ?: return "No estás en la lista de terapeutas: pide que te agreguen en Masajes → Terapeutas"
        return if (a.therapist.trim() == me.trim()) null else OTHER_TEXT
    }

    /** Las citas de la terapeuta ese día que se muestran (sin las canceladas). */
    fun mine(list: List<Appointment>, therapist: String): List<Appointment> =
        list.filter { it.therapist.trim() == therapist.trim() && it.status != AppointmentStatus.CANCELLED }.sortedBy { it.startAt }

    /** Lo de su día: sus citas con la salud, la última vez y el paquete; su comisión y sus propinas (de [Repository.therapistReport]). */
    fun day(r: Repository, u: AppUser, day: Long): MyDay {
        val me = therapistOf(r.currentSettings(), u) ?: return MyDay(null, emptyList())
        val list = mine(r.db.agendaQueries.between(day, Time.addDays(day, 1)).executeAsList(), me).map { a ->
            val client = a.clientId?.let { r.db.clientQueries.selectById(it).executeAsOneOrNull() }
            val pack = a.packageId?.let { r.db.spaQueries.packageById(it).executeAsOneOrNull() }
            MyAppt(
                a, client?.healthNotes.orEmpty(), SpaNotes.lastBefore(r, a),
                pack?.let { (it.sessions - it.used).toInt().coerceAtLeast(0) }, pack?.sessions?.toInt(),
                gift = pack?.giftFrom?.isNotBlank() == true, note = r.db.spaNoteQueries.byAppointment(a.id).executeAsOneOrNull(),
            )
        }
        return MyDay(me, list)
    }

    // ---------- Su celular propio (la nube) ----------

    /** La caja, las ventas, los bancos, las cuentas y la actividad: no le llegan a su celular. */
    val HIDDEN_TABLES = setOf(
        "sale", "saleItem", "saleLot", "saleOrder", "salePay", "saleReturn", "saleReturnItem", "payment", "payLink", "autoPay",
        "cashSession", "cashMove", "cashCount", "bankAccount", "bankMove", "bankRecon", "cardSettle", "creditPayment", "clientCredit", "pointMove",
        "purchase", "purchaseItem", "purchaseOrder", "payable", "payablePayment", "supplier", "supplierItem", "asset", "loan", "loanPayment", "ownerDraw",
        "debt", "debtPayment", "quote", "quoteItem", "ecfDoc", "ecfReceived", "ecfVoid", "fiado", "fiadoPay", "fiadoProof", "giftBatch", "giftCard", "giftUse",
        "yearClose", "stockMove", "insuranceClaim", "insuranceAuth", "auditLog", "authLog",
    )

    /**
     * Lo que se manda al celular propio de una terapeuta con "Solo mi agenda" ([therapist]: su nombre en la agenda): sin las
     * tablas de [HIDDEN_TABLES]; las citas y sesiones de las demás llegan sin precio, propina, teléfono ni nota (siguen
     * llegando para que la agenda quede al día si se la cambian); los productos sin el costo.
     */
    fun filter(changes: List<Change>, therapist: String?): List<Change> = changes.mapNotNull { c ->
        val row = c.row ?: return@mapNotNull c.takeIf { it.t !in HIDDEN_TABLES }
        when (c.t) {
            in HIDDEN_TABLES -> null
            "appointment" -> if (therapist != null && row.str("therapist")?.trim() == therapist.trim()) c
                else c.copy(row = row.with(mapOf("price" to JsonPrimitive(0), "tip" to JsonPrimitive(0), "phone" to JsonPrimitive(""), "note" to JsonPrimitive(""))))
            "sessionUse" -> if (therapist != null && row.str("therapist")?.trim() == therapist.trim()) c else c.copy(row = row.with(mapOf("tip" to JsonPrimitive(0))))
            "product" -> c.copy(row = row.with(mapOf("cost" to JsonPrimitive(0))))
            else -> c
        }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.with(values: Map<String, JsonPrimitive>) = JsonObject(this + values.filterKeys { it in this })
}

/** "Mi agenda" de [day] para quien entró (vacía si no es terapeuta), con su comisión y propinas de ese día. */
suspend fun Repository.myDay(day: Long): MyDay {
    val u = currentUser.value ?: return MyDay(null, emptyList())
    val d = withContext(io) { SpaMine.day(this@myDay, u, day) }
    val me = d.therapist ?: return d
    val earn = therapistReport(day, Time.addDays(day, 1)).firstOrNull { it.name.trim() == me.trim() }
    return d.copy(commission = earn?.commission ?: 0, tips = earn?.tips ?: 0)
}
