package com.vitrinapos.server

import com.vitrinapos.data.Repository
import com.vitrinapos.data.SpaNoShows
import io.ktor.http.HttpStatusCode

/**
 * Masajes (94): clientes que faltan en la página de reservas. La nube cuenta las faltas del teléfono al reservar (ver
 * [SpaNoShows]) y aplica la regla de la página de masajes: le pide el depósito aunque la página no lo pida, o no lo deja
 * reservar en línea (403: la página le muestra WhatsApp y Llamar). El cliente nunca ve la palabra "faltas".
 */
internal object ReservasFaltas {
    /** Lo que se responde cuando no lo deja reservar (la página lo reconoce por el 403). */
    fun blocked() = ApiError(HttpStatusCode.Forbidden, SpaNoShows.BLOCK_TEXT)

    /** true = hay que pedirle el depósito aunque la página no lo pida. Si no lo deja reservar, responde [blocked]. */
    fun forceDeposit(repo: Repository, kind: String, phone: String): Boolean = when (SpaNoShows.webAction(repo, kind, phone)) {
        SpaNoShows.BLOCK -> throw blocked()
        SpaNoShows.DEPOSIT -> true
        else -> false
    }
}
