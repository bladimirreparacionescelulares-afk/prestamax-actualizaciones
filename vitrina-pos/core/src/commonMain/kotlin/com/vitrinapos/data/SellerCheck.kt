package com.vitrinapos.data

/**
 * Ventas hechas sin conexión (seguridad, fase 2): quedan a nombre de quien las vendió aunque ahora esté otra persona en el
 * equipo, pero solo si esa persona entró con su PIN en ese mismo equipo hace poco (la nube o el principal lo anotan al
 * revisar el PIN). Así un equipo no puede poner una venta a nombre de otro usuario para saltarse sus permisos. Si no se
 * puede comprobar, la venta se revisa con quien esté conectado ahora (si no hay nadie, espera en la cola a que alguien entre).
 */
object SellerCheck {
    /** Cuánto vale haber entrado en el equipo para las ventas hechas sin conexión (un equipo puede pasar días sin internet). */
    const val WINDOW_MS = 30L * 24 * 60 * 60_000

    private fun key(deviceId: String, userId: Long) = "entro.$deviceId.$userId"

    /** Anota que [userId] entró con su PIN en [deviceId] (revisado por la nube o el principal). */
    fun noteLogin(repo: Repository, deviceId: String, userId: Long, now: Long = Time.now()) {
        if (deviceId.isNotBlank()) repo.metaPut(key(deviceId, userId), now.toString())
    }

    /** ¿[userId] entró en [deviceId] en los últimos 30 días? */
    fun trusted(repo: Repository, deviceId: String, userId: Long, now: Long = Time.now()): Boolean {
        val at = repo.metaGet(key(deviceId, userId))?.toLongOrNull() ?: return false
        return now - at <= WINDOW_MS
    }
}
