package com.vitrinapos.data

import com.vitrinapos.db.AppUser
import com.vitrinapos.net.Change
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Nómina y cédulas en los equipos compartidos del negocio (la caja, la computadora de la tienda). Recursos Humanos ya
 * esconde en pantalla lo privado a quien no tiene el permiso; aquí se decide qué llega a la copia de los datos del equipo,
 * según quién entró en él:
 * - [FULL] ("Salarios, nómina y préstamos" o "Usuarios y permisos", o un negocio sin usuarios con PIN): todo.
 * - [STAFF] ("Recursos Humanos" o "Aprobar permisos y vacaciones"): la ficha (correo, cumpleaños, contrato, contacto de
 *   emergencia), los documentos y las horas extras, sin salario, cédula, cuenta, seguridad social, dirección ni notas.
 * - [NONE] (cualquier otro, o nadie): nombre, foto, rol, horario, teléfono y lo que hace falta para entrar con el PIN y
 *   ponchar sin conexión (PIN, PIN de ponchar, carnet). La nómina llega con un solo total del negocio (la contabilidad y
 *   el flujo de dinero cuadran), los avances, comisiones y liquidaciones sin el nombre, y no llegan los bonos y
 *   descuentos, el historial, los documentos ni las horas extras.
 *
 * La nube (y el principal de la red del local, con la sesión que abre cada equipo) filtra con [filter] lo que manda; el
 * equipo usa lo mismo para su copia ([redact]) cuando sale quien podía verlo. Lo de la nube y del principal queda completo
 * (respaldos, otros equipos).
 */
object HrPrivacy {
    const val NONE = 0
    const val STAFF = 1
    const val FULL = 2

    /** Nombre que queda en un avance, una comisión o una liquidación sin el empleado (la caja y la contabilidad lo muestran). */
    const val NO_NAME = "Empleado"

    /** Nota de un pago a empleados en la caja, sin el nombre ni el período. */
    const val CASH_NOTE = "Pago a empleados"

    const val WAIT_TEXT = "Se están bajando de la nube los datos de Recursos Humanos (salarios y fichas). Espera unos segundos y vuelve a intentarlo."

    /** Lo mismo en un equipo conectado al principal: si su sesión venció (8 horas), hay que volver a entrar con el PIN. */
    const val WAIT_TEXT_LOCAL = "Se están bajando del equipo principal los datos de Recursos Humanos (salarios y fichas). Espera unos segundos y vuelve a intentarlo. Si sigue igual, toca Cambiar de usuario y entra de nuevo con tu PIN."

    /**
     * El nivel que necesita este equipo para mandar [op] sin borrar nada en la nube: las que llevan la ficha o el salario
     * como están en el equipo, o montos calculados aquí con la nómina (pagar la nómina, la liquidación, comisiones y regalía).
     */
    fun needs(op: Op): Int? = when (op) {
        is Op.SaveEmployee -> if (op.e.id == null) null else if (op.e.pay != null) FULL else STAFF
        is Op.SetUserWork -> if (op.salary != null) FULL else null
        is Op.SetUserProfile, is Op.PayPayroll, is Op.PaySeverance, is Op.MarkCommissionPaid -> FULL
        else -> null
    }

    /** Lo que ve un usuario de la ficha y la nómina de los demás ([users]: todos, para saber si el negocio tiene usuarios con PIN). */
    fun level(u: AppUser?, users: List<AppUser>): Int {
        if (Hr.loginUsers(users).isEmpty()) return FULL
        if (u == null) return NONE
        return when {
            OpRules.can(u, Permission.HR_PAY) || OpRules.can(u, Permission.USERS) -> FULL
            OpRules.can(u, Permission.HR_STAFF) || OpRules.can(u, Permission.HR_LEAVE) -> STAFF
            else -> NONE
        }
    }

    /** Las tablas que cambian según el nivel: al entrar alguien que ve más, el equipo las pide de nuevo completas. */
    val TABLES = listOf("appUser", "payroll", "payrollAdjust", "advance", "severance", "commissionPay", "hrEvent", "hrDoc", "hrOvertime")

    /**
     * Notas de la caja y actividad: se esconden solo de ida (son muchas filas para pedirlas otra vez). El dinero cuadra igual;
     * después de un turno sin Recursos Humanos en el equipo, esas notas se ven como "Pago a empleados" y sin el detalle.
     */
    val ONE_WAY = listOf("cashMove", "auditLog")

    // Salario, cédula, cuenta, seguridad social, dirección y notas: solo con FULL.
    private val payFields = mapOf(
        "salary" to JsonPrimitive(0), "cedula" to JsonPrimitive(""), "address" to JsonPrimitive(""), "notes" to JsonPrimitive(""),
        "payMethod" to JsonPrimitive(Hr.CASH), "bankName" to JsonPrimitive(""), "bankAccount" to JsonPrimitive(""),
        "nss" to JsonPrimitive(""), "afp" to JsonPrimitive(""), "ars" to JsonPrimitive(""),
    )
    // La ficha que ve Recursos Humanos: con STAFF o más.
    private val staffFields = mapOf(
        "birthday" to JsonPrimitive(""), "email" to JsonPrimitive(""), "contract" to JsonPrimitive(Hr.FIXED),
        "emergencyName" to JsonPrimitive(""), "emergencyPhone" to JsonPrimitive(""),
    )

    /** El historial con montos (aumentos, préstamos, abonos, volantes): solo con FULL. */
    private val moneyEvents = setOf(Hr.EV_RAISE, Hr.EV_LOAN, Hr.EV_REPAY, Hr.EV_PAYSLIP)

    /** Actividad de Recursos Humanos (nómina, avances, comisiones, liquidaciones, TSS, ponchador): trae nombres y montos. */
    val HR_ACTIONS = listOf(
        "Pagó la nómina", "Bono en la nómina", "Descuento en la nómina", "Dio un avance", "Vacaciones", "Anuló vacaciones",
        "Corrigió la asistencia", "Cambió el horario o la comisión", "Pagó comisión", "Cambió la ficha de un usuario",
        "Pagó TSS", "Pagó INFOTEP", "Pagó IR-3", "Anuló un pago a la TSS", "Liquidó a un empleado", "Firmó el recibo de descargo", "Cambió una firma",
        // Recursos Humanos (59)
        "Registró un empleado", "Cambió la ficha de un empleado", "Dio un préstamo", "Dio un aumento", "Recibió un pago de préstamo", "Anotó horas extras",
        "Quitó horas extras", "Agregó un documento de un empleado", "Quitó un documento de un empleado", "Pidió ", "Dio vacaciones", "Dio licencia",
        "Dio permiso", "Aprobó ", "No aprobó ", "Quitó vacaciones", "Quitó licencia", "Quitó permiso",
        // Modo ponchador (60)
        "Ponchó en el ponchador", "Ponchó sin foto", "Anuló una marca", "Volvió a contar una marca", "Cambió el PIN de ponchar", "Quitó el PIN de ponchar",
        "Imprimió un carnet de ponchar", "Encendió un ponchador", "Apagó un ponchador", "Cerró el ponchador",
    )

    /** Notas de la caja de los pagos a empleados (llevan el nombre). */
    val HR_NOTES = listOf("Nómina ", "Avance a ", "Préstamo a ", "Pago de préstamo de ", "Pago de avance de ", "Liquidación de ", "Comisión · ", "Regalía pascual · ", "Pago TSS", "Pago INFOTEP", "Pago IR-3")

    fun isHrAction(action: String) = HR_ACTIONS.any { action.startsWith(it) }
    fun isHrNote(note: String) = HR_NOTES.any { note.startsWith(it) }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull
    private fun JsonObject.with(values: Map<String, JsonElement>) = JsonObject(this + values.filterKeys { it in this })

    /** La fila como la ve [level] (null = no llega). [row] null (borrada) se deja igual. */
    fun redact(table: String, row: JsonObject?, level: Int): JsonObject? {
        if (row == null || level >= FULL) return row
        return when (table) {
            "appUser" -> row.with(if (level >= STAFF) payFields else payFields + staffFields)
            // La nómina, con una sola línea con los totales del negocio (la contabilidad usa las sumas).
            "payroll" -> row.str("lines")?.let { row.with(mapOf("lines" to JsonPrimitive(Payroll.encodeLines(listOfNotNull(total(Payroll.decodeLines(it))))))) } ?: row
            "payrollAdjust" -> null
            // Avances y préstamos: el monto (caja, contabilidad), sin quién ni la nota.
            "advance" -> row.with(mapOf("userId" to JsonPrimitive(0), "userName" to JsonPrimitive(NO_NAME), "note" to JsonPrimitive("")))
            "commissionPay" -> row.with(mapOf("userId" to JsonNull, "name" to JsonPrimitive(NO_NAME)))
            "severance" -> row.with(mapOf(
                "userId" to JsonPrimitive(0), "userName" to JsonPrimitive(NO_NAME), "empSign" to JsonPrimitive(""), "bizSign" to JsonPrimitive(""),
                "bizSigner" to JsonPrimitive(""), "detail" to JsonPrimitive(row.str("detail")?.let(Severance::decode)?.let(::anonymous)?.encode() ?: ""),
            ))
            "hrDoc", "hrOvertime" -> row.takeIf { level >= STAFF }
            "hrEvent" -> when {
                level < STAFF || row.str("kind") in moneyEvents -> null
                row.str("kind") == Hr.EV_HIRED -> row.with(mapOf("amount" to JsonPrimitive(0),
                    "detail" to JsonPrimitive(row.str("detail").orEmpty().split(" · ").filterNot { it.startsWith("salario ") }.joinToString(" · "))))
                else -> row.with(mapOf("amount" to JsonPrimitive(0)))
            }
            "cashMove" -> if (row.str("note")?.let(::isHrNote) == true) row.with(mapOf("note" to JsonPrimitive(CASH_NOTE))) else row
            "auditLog" -> if (row.str("action")?.let(::isHrAction) == true && !row.str("detail").isNullOrEmpty()) row.with(mapOf("detail" to JsonPrimitive(""))) else row
            else -> row
        }
    }

    /** Las sumas de todas las líneas, sin nombres (lo que usan la contabilidad y el flujo de dinero). */
    private fun total(lines: List<PayLine>): PayLine? = if (lines.isEmpty()) null else PayLine(
        0, NO_NAME + "s", "", lines.sumOf { it.salary }, lines.sumOf { it.commissions }, lines.sumOf { it.overtime }, 0, lines.sumOf { it.bonus }, "",
        lines.sumOf { it.afp }, lines.sumOf { it.sfs }, lines.sumOf { it.isr }, lines.sumOf { it.advances }, lines.sumOf { it.deductions }, "",
        lines.sumOf { it.afpPat }, lines.sumOf { it.sfsPat }, lines.sumOf { it.srl }, lines.sumOf { it.infotep }, tips = lines.sumOf { it.tips },
    )

    /** La liquidación sin el empleado: solo lo que usa la contabilidad (retenciones, aportes, avances) y el total. */
    private fun anonymous(s: Severance) = Severance(
        0, NO_NAME, reason = s.reason, hiredAt = 0, lastDay = s.lastDay, monthly = 0, monthlySalary = 0, daily = 0,
        salary = s.gross, afp = s.afp, sfs = s.sfs, isr = s.isr, afpPat = s.afpPat, sfsPat = s.sfsPat, srl = s.srl, infotep = s.infotep, advances = s.advances,
    )

    /** Lo que se manda (o se guarda) con [level]; [altered] si algo cambió o no llegó. */
    data class Filtered(val changes: List<Change>, val altered: Boolean)

    fun filter(changes: List<Change>, level: Int): Filtered {
        if (level >= FULL) return Filtered(changes, false)
        var altered = false
        val out = changes.mapNotNull { c ->
            val row = c.row ?: return@mapNotNull c
            val r = redact(c.t, row, level)
            if (r != row) altered = true
            if (r == null) null else if (r === row) c else c.copy(row = r)
        }
        return Filtered(out, altered)
    }
}
