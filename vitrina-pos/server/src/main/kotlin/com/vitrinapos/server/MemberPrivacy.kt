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

    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull

    fun filter(changes: List<Change>, me: Long): List<Change> = changes.mapNotNull { c ->
        val row = c.row ?: return@mapNotNull c
        when (c.t) {
            "payroll", "govPayment" -> null
            in own -> c.takeIf { row.long("userId") == me }
            // El PIN de los administradores sí llega: con él se autorizan descuentos y anulaciones en ese celular.
            "appUser" -> if (row.long("id") == me) c else c.copy(row = JsonObject(row + hidden.filterKeys { it in row } +
                if (row["role"]?.jsonPrimitive?.content == "ADMIN") emptyMap() else pin.filterKeys { it in row }))
            else -> c
        }
    }
}
