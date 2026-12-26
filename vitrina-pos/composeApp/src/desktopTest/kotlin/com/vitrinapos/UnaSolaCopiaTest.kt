package com.vitrinapos

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Abrir la app dos veces: la segunda no arranca y le pide a la primera que se ponga delante. */
class UnaSolaCopiaTest {
    @Test
    fun laSegundaCopiaAvisaALaPrimera() {
        val dir = Files.createTempDirectory("una-copia").toFile()
        val shown = CountDownLatch(1)
        assertTrue(SingleInstance.acquire(dir) { shown.countDown() })
        assertFalse(SingleInstance.acquire(dir) { error("la segunda no debe recibir avisos") })
        assertTrue(shown.await(5, TimeUnit.SECONDS), "la primera copia no recibió el aviso")
    }
}
