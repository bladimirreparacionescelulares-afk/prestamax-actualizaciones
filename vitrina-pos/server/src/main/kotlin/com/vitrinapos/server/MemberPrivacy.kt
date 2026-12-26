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
 * Los equipos compartidos del negocio tienen su propia regla, según quién entró en ellos ([com.vitrinapos.data.HrPrivacy]).
 */
object MemberPrivacy {
    private val own = setOf("timeClock", "advance", "vacation", "payrollAdjust", "commissionPay", "severance", "hrEvent", "hrDoc", "hrOvertime")
    private val hidden = mapOf(
        "salary" to JsonPrimitive(0), "salesPct" to JsonPrimitive(0.0), "payFreq" to JsonPrimitive("QUINCENAL"),
        "cedula" to JsonPrimitive(""), "address" to JsonPrimitive(""), "phone" to JsonPrimitive(""),
        "emergencyName" to JsonPrimitive(""), "emergencyPhone" to JsonPrimitive(""), "notes" to JsonPrimitive(""),
        // Recursos Humanos (59): cumpleaños, correo, contrato, cómo cobra, su cuenta y su seguridad social.
        "birthday" to JsonPrimitive(""), "email" to JsonPrimitive(""), "contract" to JsonPrimitive("FIJO"), "payMethod" to JsonPrimitive("EFECTIVO"),
        "bankName" to JsonPrimitive(""), "bankAccount" to JsonPrimitive(""), "nss" to JsonPrimitive(""), "afp" to JsonPrimitive(""), "ars" to JsonPrimitive(""),
    )
    // Carnet de permisos (87): la semilla de Mi carnet de otro tampoco (con ella se haría su código).
    private val pin = mapOf("pinHash" to JsonPrimitive(""), "punchPin" to JsonPrimitive(""), "staffCardSeed" to JsonPrimitive(""))

    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull

    /** Una fila de las cuentas personales del dueño: una deuda personal, uno de sus abonos o su actividad. */
    fun isPersonal(c: Change): Boolean {
        val row = c.row ?: return false
        return when (c.t) {
            "debt" -> row["kind"]?.jsonPrimitive?.content == com.vitrinapos.data.Debts.PERSONAL
            "debtPayment" -> row.long("personal") == 1L
            "auditLog" -> row["action"]?.jsonPrimitive?.content == com.vitrinapos.data.Debts.PERSONAL_ACTION
            else -> false
        }
    }

    /**
     * [personal]: si este empleado puede ver las cuentas personales del dueño (deudas personales, permiso
     * [com.vitrinapos.data.Permission.PERSONAL_DEBTS]). Si no, no le llegan las deudas personales, sus abonos ni su actividad.
     */
    fun filter(changes: List<Change>, me: Long, personal: Boolean = false): List<Change> = changes.mapNotNull { c ->
        val row = c.row ?: return@mapNotNull c
        if (!personal && isPersonal(c)) return@mapNotNull null
        when (c.t) {
            "payroll", "govPayment" -> null
            // La actividad de nómina, avances, comisiones, liquidaciones y TSS no le llega (trae nombres y montos).
            "auditLog" -> c.takeIf { !com.vitrinapos.data.HrPrivacy.isHrAction(row["action"]?.jsonPrimitive?.content.orEmpty()) }
            // Los movimientos de caja de pagos a empleados llegan sin el nombre (la caja sigue cuadrando).
            "cashMove" -> row["note"]?.jsonPrimitive?.content?.takeIf(com.vitrinapos.data.HrPrivacy::isHrNote)
                ?.let { c.copy(row = JsonObject(row + ("note" to JsonPrimitive(com.vitrinapos.data.HrPrivacy.CASH_NOTE)))) } ?: c
            // Sus propias marcas le llegan sin la foto del ponchador (las fotos solo las ve Recursos Humanos).
            "timeClock" -> c.takeIf { row.long("userId") == me }?.let { if ("photo" in row) it.copy(row = JsonObject(row + ("photo" to JsonPrimitive("")))) else it }
            // La llave de los carnets del ponchador no le llega (con ella se podría hacer un carnet de otro).
            // Tampoco la de los carnets de permisos.
            "setting" -> c.takeIf { row["key"]?.jsonPrimitive?.content.let { k -> k != "punchKey" && k != "staffCardKey" } }
            in own -> c.takeIf { row.long("userId") == me }
            // Ningún PIN ajeno llega al celular personal (ni el del administrador): la autorización de un administrador
            // ahí se revisa en la nube.
            "appUser" -> if (row.long("id") == me) c else c.copy(row = JsonObject(row + hidden.filterKeys { it in row } + pin.filterKeys { it in row }))
            else -> c
        }
    }
}
