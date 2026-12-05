package com.vitrinapos.server

import com.vitrinapos.net.Change
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * El celular propio de un empleado (entra con su correo) recibe solo lo suyo de Recursos Humanos:
 * sus ponchados, avances, vacaciones y comisiones; de sus compañeros, solo nombre, foto y rol (sin salario,
 * cédula, dirección, contacto de emergencia, notas ni PIN, salvo el de los administradores). La nómina completa no le llega.
 */
object MemberPrivacy {
    private val own = setOf("timeClock", "advance", "vacation", "payrollAdjust", "commissionPay", "severance")
    private val hidden = mapOf(
        "salary" to JsonPrimitive(0), "salesPct" to JsonPrimitive(0.0), "payFreq" to JsonPrimitive("QUINCENAL"),
        "cedula" to JsonPrimitive(""), "address" to JsonPrimitive(""), "phone" to JsonPrimitive(""),
        "emergencyName" to JsonPrimitive(""), "emergencyPhone" to JsonPrimitive(""), "notes" to JsonPrimitive(""),
    )
    private val pin = mapOf("pinHash" to JsonPrimitive(""))

    private val hrActions = listOf(
        "Pagó la nómina", "Bono en la nómina", "Descuento en la nómina", "Dio un avance", "Vacaciones", "Anuló vacaciones",
        "Corrigió la asistencia", "Cambió el horario o la comisión", "Pagó comisión", "Cambió la ficha de un usuario",
        "Pagó TSS", "Pagó INFOTEP", "Pagó IR-3", "Anuló un pago a la TSS", "Liquidó a un empleado", "Firmó el recibo de descargo", "Cambió una firma",
    )
    private val hrNotes = listOf("Nómina ", "Avance a ", "Liquidación de ", "Comisión · ", "Regalía pascual · ", "Pago TSS", "Pago INFOTEP", "Pago IR-3")

    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull

    fun filter(changes: List<Change>, me: Long): List<Change> = changes.mapNotNull { c ->
        val row = c.row ?: return@mapNotNull c
        when (c.t) {
            "payroll", "govPayment" -> null
            // La actividad de nómina, avances, comisiones, liquidaciones y TSS no le llega (trae nombres y montos).
            "auditLog" -> c.takeIf { row["action"]?.jsonPrimitive?.content.orEmpty().let { a -> hrActions.none { a.startsWith(it) } } }
            // Los movimientos de caja de pagos a empleados llegan sin el nombre (la caja sigue cuadrando).
            "cashMove" -> row["note"]?.jsonPrimitive?.content?.takeIf { n -> hrNotes.any { n.startsWith(it) } }
                ?.let { c.copy(row = JsonObject(row + ("note" to JsonPrimitive("Pago a empleados")))) } ?: c
            in own -> c.takeIf { row.long("userId") == me }
            // El PIN de los administradores sí llega: con él se autorizan descuentos y anulaciones en ese celular.
            "appUser" -> if (row.long("id") == me) c else c.copy(row = JsonObject(row + hidden.filterKeys { it in row } +
                if (row["role"]?.jsonPrimitive?.content == "ADMIN") emptyMap() else pin.filterKeys { it in row }))
            else -> c
        }
    }
}
