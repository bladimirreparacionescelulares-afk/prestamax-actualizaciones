package com.vitrinapos.platform

import androidx.compose.runtime.Composable

/**
 * Pedidos a domicilio (77): la ubicación del celular del mensajero mientras va en camino (solo con "Ver su ubicación en el
 * mapa" encendido). Solo con la app abierta (sin servicio en segundo plano). En la computadora no hay: [supported] = false.
 */
interface LocationTracker {
    /** Si este equipo puede dar su ubicación (Android). */
    val supported: Boolean
    /** Si ya se dio el permiso de ubicación. */
    fun granted(): Boolean
    /** Pide el permiso al sistema (antes, la app explica para qué). */
    fun request(onResult: (Boolean) -> Unit)
    /** Empieza a escuchar la ubicación (mientras va en camino). */
    fun start()
    /** Deja de escucharla (al entregar o al salir de la pantalla). */
    fun stop()
    /** La última ubicación conocida (latitud, longitud) o null. */
    fun last(): Pair<Double, Double>?
}

@Composable
expect fun rememberLocationTracker(): LocationTracker
