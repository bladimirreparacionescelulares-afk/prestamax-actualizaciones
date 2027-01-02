package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi

/**
 * Espera a que pase [ok] con un reloj de verdad. El waitUntil de Compose cuenta su tiempo con el reloj de la prueba: con
 * `mainClock.autoAdvance = false` ese reloj no avanza, y si la condición nunca se cumple se queda esperando para siempre
 * (en GitHub trancó la compilación más de una hora). Esta avanza un cuadro cada vez, como waitUntil, y a los [ms] falla
 * diciendo qué esperaba.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.esperar(what: String, ms: Long = 15_000, ok: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (true) {
        if (runCatching(ok).getOrDefault(false)) return
        if (System.currentTimeMillis() > end) throw AssertionError("No pasó a tiempo: $what")
        if (mainClock.autoAdvance) waitForIdle() else mainClock.advanceTimeByFrame()
        Thread.sleep(15)
    }
}
