package com.vitrinapos.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** En la computadora no se manda la ubicación (el mensajero la manda desde su celular). */
@Composable
actual fun rememberLocationTracker(): LocationTracker = remember {
    object : LocationTracker {
        override val supported = false
        override fun granted() = false
        override fun request(onResult: (Boolean) -> Unit) = onResult(false)
        override fun start() {}
        override fun stop() {}
        override fun last(): Pair<Double, Double>? = null
    }
}
