package com.vitrinapos.server

import com.vitrinapos.data.Repository
import com.vitrinapos.data.SpaExtras
import kotlinx.serialization.Serializable

// Masajes: extras dentro de la cita en la página de reservas (95). "¿Le agregas algo?" con las casillas de los extras del
// masaje elegido y el total; las horas libres se buscan con la duración con extras y el depósito por porcentaje se calcula
// sobre el total con extras (lo hace la misma operación de la reserva, con el precio de ahora: no se confía en la página).

/** Un extra del masaje en la página: [minutes] = 0, sin tiempo extra. */
@Serializable data class PubExtra(val id: Long, val name: String, val price: Long, val minutes: Int = 0)

object ReservasExtras {
    /** Los extras del servicio [productId] para la página. */
    fun of(repo: Repository, productId: Long): List<PubExtra> =
        SpaExtras.forService(SpaExtras.all(repo), productId).map { PubExtra(it.id, it.name, it.price, it.minutes) }

    /** "12,34" (de la dirección de las horas libres) → los números de los extras. */
    fun ids(q: String?): List<Long> = q.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.take(SpaExtras.MAX_PER_APPT)
}
