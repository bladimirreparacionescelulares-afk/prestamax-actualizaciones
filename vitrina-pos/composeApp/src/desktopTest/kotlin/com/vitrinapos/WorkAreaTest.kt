package com.vitrinapos

import com.vitrinapos.platform.WorkArea
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkAreaTest {
    // Pantalla 1920 × 1080 con la barra de tareas de 48 abajo.
    private val area = Rectangle(0, 0, 1920, 1032)

    @Test
    fun laVentanaMaximizadaNoPasaPorDebajoDeLaBarra() {
        // Maximizada pero del alto de toda la pantalla: tapaba los botones de abajo.
        assertEquals(area, WorkArea.target(Rectangle(-8, -8, 1936, 1096), area, maximized = true, move = false))
        // Maximizada normal (los 8 px de borde invisible de Windows): no se toca.
        assertNull(WorkArea.target(Rectangle(-8, -8, 1936, 1048), area, maximized = true, move = false))
    }

    @Test
    fun enUnaPantallaChicaLaVentanaCabe() {
        // 1366 × 768 con barra de 40: la ventana de 1280 × 820 de entrada no cabía.
        val small = Rectangle(0, 0, 1366, 728)
        assertEquals(Rectangle(43, 0, 1280, 728), WorkArea.target(Rectangle(43, 0, 1280, 820), small, maximized = false, move = true))
        // Al arrastrarla no se mueve; solo se achica si es más alta que el área.
        assertNull(WorkArea.target(Rectangle(900, 300, 800, 400), area, maximized = false, move = false))
        assertEquals(Rectangle(900, 300, 800, 1032), WorkArea.target(Rectangle(900, 300, 800, 1100), area, maximized = false, move = false))
    }
}
