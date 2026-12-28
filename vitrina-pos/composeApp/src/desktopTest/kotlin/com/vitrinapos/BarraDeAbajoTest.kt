package com.vitrinapos

import kotlin.test.Test
import kotlin.test.assertEquals

/** La barra de abajo del celular y la tableta: siempre 5 con Vender justo al centro (maqueta maq-cuenta, B). */
class BarraDeAbajoTest {
    @Test
    fun siempreCincoConVenderAlCentro() {
        // Sin taller (colmado, súper, ropa…): el cuarto lugar es Ventas.
        assertEquals(listOf("Inicio", "Catálogo", "Vender", "Ventas", "Más"), bottomNavLabels(charges = false, taller = false))
        // Con taller: como antes.
        assertEquals(listOf("Inicio", "Catálogo", "Vender", "Taller", "Más"), bottomNavLabels(charges = false, taller = true))
        // El celular que cobra los pedidos: Por cobrar (el taller pasa a Más).
        assertEquals(listOf("Inicio", "Catálogo", "Vender", "Por cobrar", "Más"), bottomNavLabels(charges = true, taller = true))
        assertEquals(listOf("Inicio", "Catálogo", "Vender", "Por cobrar", "Más"), bottomNavLabels(charges = true, taller = false))
    }

    @Test
    fun sinPermisoParaAlgunoEntraOtroYVenderNoSeCorre() {
        // Sin permiso para el catálogo: entra el siguiente que sí puede ver y Vender sigue en el medio.
        val noCatalog = bottomNavLabels(false, false) { it != Screen.Catalog }
        assertEquals(5, noCatalog.size); assertEquals("Vender", noCatalog[2])
        // Sin permiso para el historial de ventas: Clientes.
        assertEquals(listOf("Inicio", "Catálogo", "Vender", "Clientes", "Más"), bottomNavLabels(false, false) { it != Screen.SalesHistory })
        // Sin poder vender: los que sí puede ver, sin centro.
        assertEquals(false, "Vender" in bottomNavLabels(false, false) { it != Screen.Pos })
    }
}
