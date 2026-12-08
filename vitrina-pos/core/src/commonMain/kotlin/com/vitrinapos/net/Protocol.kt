package com.vitrinapos.net

import com.vitrinapos.data.Op
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

const val SYNC_PORT = 8740
const val DISCOVERY_PORT = 8741
const val PROTOCOL_VERSION = 1

@Serializable
data class PairRequest(val deviceId: String, val name: String, val platform: String, val version: Int = PROTOCOL_VERSION)

@Serializable
data class PairResponse(val keyHex: String, val serverId: String, val serverName: String, val epoch: String)

@Serializable
data class ApiRequest(
    val type: String,
    val since: Long = 0,
    val opId: String = "",
    val op: Op? = null,
    val name: String = "",
    val data: String = "",
    /** Usuario que hizo la operación en el equipo (para la actividad). */
    val user: String = "",
    /** Su número (equipos nuevos): el principal revisa que exista, esté activo y tenga el permiso. */
    val userId: Long? = null,
    /** PIN de quien hace la operación sin haber entrado a la app (ponchar desde la pantalla de entrada). */
    val pin: String = "",
    /** Primera descarga de un equipo: sin el historial viejo (2.7f). */
    val recent: Boolean = false,
    /** Ventas viejas que el equipo pide al abrirlas (2.7f). */
    val history: HistoryQuery? = null,
)

/** Pedido de ventas viejas: una venta (por id o número), o las anteriores a [before] (de un cliente o todas). */
@Serializable
data class HistoryQuery(val before: Long? = null, val limit: Int = 200, val saleId: Long? = null, val number: Long? = null, val clientId: Long? = null)

@Serializable
data class Change(val t: String, val k: String, val row: JsonObject? = null)

@Serializable
data class ApiResponse(
    val ok: Boolean = true,
    val error: String = "",
    /** Por qué no se pudo (como en la nube): 422 = una regla no lo permite. Así la caja sabe si reintentar. */
    val code: Int = 0,
    val result: JsonElement = JsonNull,
    val epoch: String = "",
    val last: Long = 0,
    val more: Boolean = false,
    val changes: List<Change> = emptyList(),
    val data: String = "",
    /**
     * Venta reenviada que ya estaba aplicada con otro comprobante (2.7b): el e-NCF que el equipo firmó sin conexión
     * no se usó y queda para anular ante la DGII.
     */
    val orphanEncf: String = "",
    /** Versión mínima obligatoria (solo en la nube, con los cambios): null si no se pide ninguna. */
    val required: MinVersionInfo? = null,
)

/**
 * La petición salió pero no llegó la respuesta (se cortó o tardó demasiado): pudo haberse aplicado (2.7b).
 * Quien la recibe no debe dar por hecho que no pasó nada: reintenta la misma operación (no se duplica) o la deja por confirmar.
 */
class MaybeDeliveredException(message: String) : java.io.IOException(message)

/** Respuesta del principal cuando un equipo pregunta por la red quién es el principal. */
@Serializable
data class DiscoveryInfo(val name: String, val port: Int, val serverId: String, val platform: String)

data class FoundServer(val host: String, val info: DiscoveryInfo)
