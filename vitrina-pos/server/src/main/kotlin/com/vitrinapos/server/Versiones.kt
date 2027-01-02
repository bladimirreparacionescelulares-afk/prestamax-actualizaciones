package com.vitrinapos.server

import com.vitrinapos.data.MinVersion
import com.vitrinapos.data.Op
import com.vitrinapos.net.MinVersionInfo
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

// ================= Versión mínima obligatoria =================
// El dueño de Vitrina POS pone en el panel una versión y una fecha. Antes de la fecha la app avisa; desde la fecha,
// un equipo con una versión menor no puede cobrar ni guardar cambios (la nube responde 426), pero sí ver y entrar.
// Lo que viene de la cola sin internet (ventas y abonos ya cobrados) entra igual: el dinero no se pierde.

/** Hora de República Dominicana: "desde el 20/12" es desde la medianoche de ese día aquí. */
val RD_ZONE: ZoneId = ZoneId.of("America/Santo_Domingo")

/** Lo que el panel muestra y guarda. [deadlineDay]: "2026-12-20". */
@Serializable
data class MinVersionAdmin(
    val minVersion: String? = null, val deadline: Long? = null, val deadlineDay: String = "", val message: String = "",
    /** Última versión publicada (null si no se pudo saber ahora). */
    val latest: String? = null,
    /** La versión de este servidor (para comparar). */
    val server: String = "",
    /** Aviso sin impedir guardar (por ejemplo, no se pudo confirmar la última publicada). */
    val warning: String = "",
)

@Serializable
data class MinVersionSave(val minVersion: String? = null, val deadline: String = "", val message: String = "")

/** Un negocio con equipos en una versión (para llamarlo). */
@Serializable
data class VersionBusiness(val id: Long, val name: String, val whatsapp: String, val devices: Int, val lastUse: Long)

/** Equipos y negocios en una versión de la app. [upToDate]: no le toca actualizar. */
@Serializable
data class VersionGroup(val version: String, val devices: Int, val businesses: Int, val upToDate: Boolean, val list: List<VersionBusiness>)

@Serializable
data class VersionsView(val minVersion: String? = null, val days: Int, val groups: List<VersionGroup>)

/** Lo que se le manda a la app (con los cambios): null si no se pide ninguna versión. */
fun VitrinaServer.minVersionInfo(): MinVersionInfo? {
    val r = control.minVersion()
    val min = r.version?.takeIf { MinVersion.valid(it) } ?: return null
    val latest = latestKnown()?.takeIf { MinVersion.compare(it, min) >= 0 } ?: min
    return MinVersionInfo(min, r.deadline, r.message, latest, Sitio.supportLink())
}

/**
 * Si la operación no se acepta por la versión de la app, el mensaje; null si pasa.
 * Pasa: sin requisito, antes de la fecha, una versión igual o mayor, una llamada que no dice su versión, lo que
 * viene de la cola sin internet (ventas y abonos ya cobrados, o hechos antes de la fecha) y anotar en la actividad.
 */
fun VitrinaServer.versionBlock(userAgent: String?, op: Op, now: Long = System.currentTimeMillis()): String? {
    val r = control.minVersion()
    val min = r.version ?: return null
    val deadline = r.deadline ?: return null
    if (now < deadline) return null
    val version = MinVersion.fromUserAgent(userAgent) ?: return null
    if (!MinVersion.below(version, min)) return null
    if (fromOfflineQueue(op, deadline) || Rules.allowedReadOnly(op)) return null
    return MinVersion.blockedText(version)
}

/** Lo que ya se cobró o se hizo sin internet: lleva su marca, o su hora es de antes de la fecha. */
internal fun fromOfflineQueue(op: Op, deadline: Long): Boolean = when (op) {
    is Op.RecordSale -> op.offline || op.createdAt < deadline
    is Op.ReceiveCreditPayment -> op.offline
    is Op.PayPayable -> op.offline
    // Entregar en el taller y cobrar un fiado sin internet: ya se cobró.
    is Op.DeliverRepair -> op.offline
    is Op.DeliverRepairs -> op.offline
    is Op.CollectFiado -> op.offline
    is Op.CashMove -> (op.at ?: Long.MAX_VALUE) < deadline
    is Op.CashCount -> (op.at ?: Long.MAX_VALUE) < deadline
    // Carnet de permisos (87): la autorización anotada sin internet (la hora es la del equipo).
    is Op.LogAuthorization -> op.at in 1 until deadline
    is Op.OpenCash -> (op.at ?: Long.MAX_VALUE) < deadline
    is Op.CloseCash -> (op.at ?: Long.MAX_VALUE) < deadline
    is Op.ClockPunch -> op.at < deadline
    is Op.KioskPunch -> op.at < deadline
    is Op.CashFromBank -> (op.at ?: Long.MAX_VALUE) < deadline
    is Op.SettleCards -> (op.at ?: Long.MAX_VALUE) < deadline
    else -> false
}

/** El requisito como lo ve el panel. [latest]: la última publicada (si se pudo saber). */
fun VitrinaServer.minVersionAdmin(latest: String?, warning: String = ""): MinVersionAdmin {
    val r = control.minVersion()
    return MinVersionAdmin(
        r.version, r.deadline, r.deadline?.let { java.time.Instant.ofEpochMilli(it).atZone(RD_ZONE).toLocalDate().toString() }.orEmpty(),
        r.message, latest, com.vitrinapos.AppInfo.VERSION, warning,
    )
}

/**
 * Guarda el requisito desde el panel. Sin versión, lo quita. Devuelve el aviso (vacío si no hay).
 * No se puede pedir una versión que todavía no está publicada; si no se sabe cuál es la última, se avisa.
 */
fun VitrinaServer.saveMinVersion(req: MinVersionSave, latest: String?, today: LocalDate = LocalDate.now(RD_ZONE)): String {
    val v = req.minVersion?.trim().orEmpty()
    if (v.isEmpty()) {
        control.setMinVersion(null, null, "")
        control.adminLog("Versión mínima", "Quitó el requisito")
        return ""
    }
    require(MinVersion.valid(v)) { "Escribe la versión con tres números, por ejemplo 1.80.0" }
    if (latest != null && MinVersion.compare(v, latest) > 0) throw ApiError(io.ktor.http.HttpStatusCode.UnprocessableEntity,
        "La versión $v todavía no está publicada (la última es $latest). Publica la nueva antes de pedirla.")
    val day = runCatching { LocalDate.parse(req.deadline.trim()) }.getOrNull() ?: throw IllegalArgumentException("Elige desde qué día se deja de cobrar")
    if (day.isBefore(today)) throw IllegalArgumentException("Esa fecha ya pasó: elige hoy o un día después")
    val deadline = day.atStartOfDay(RD_ZONE).toInstant().toEpochMilli()
    control.setMinVersion(v, deadline, req.message)
    control.adminLog("Versión mínima", "Pide la $v desde el $day" + req.message.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty())
    return if (latest == null) "No se pudo confirmar cuál es la última versión publicada: revisa que la $v ya esté publicada." else ""
}

/** Equipos por versión (los usados en los últimos [days] días), de la más nueva a la más vieja; los sin dato al final. */
fun VitrinaServer.versionsView(days: Int = 60, now: Long = System.currentTimeMillis()): VersionsView {
    val min = control.minVersion().version
    val rows = control.devicesByVersion(now - days * 86_400_000L)
    val groups = rows.groupBy { it.version }.map { (v, list) ->
        VersionGroup(
            version = v, devices = list.sumOf { it.devices }, businesses = list.size,
            upToDate = v.isNotBlank() && !MinVersion.below(v, min),
            list = list.sortedWith(compareByDescending<DeviceVersionRow> { it.devices }.thenBy { it.business.lowercase() })
                .map { VersionBusiness(it.businessId, it.business, it.whatsapp, it.devices, it.lastUse) },
        )
    }.sortedWith { a, b ->
        when {
            a.version.isBlank() && b.version.isBlank() -> 0
            a.version.isBlank() -> 1
            b.version.isBlank() -> -1
            else -> MinVersion.compare(b.version, a.version)
        }
    }
    return VersionsView(min, days, groups)
}
