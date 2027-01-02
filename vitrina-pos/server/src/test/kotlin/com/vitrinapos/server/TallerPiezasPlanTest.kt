package com.vitrinapos.server

import com.vitrinapos.data.Op
import kotlin.test.Test
import kotlin.test.assertEquals

/** Las piezas y servicios de la orden del taller (65) son del módulo Taller del plan, como recibir y entregar. */
class TallerPiezasPlanTest {
    @Test
    fun lasPiezasDelTallerSonDelModuloTaller() {
        assertEquals(Modules.WORKSHOP, Rules.moduleFor(Op.AddRepairLine(1, 2, 1.0, 100)))
        assertEquals(Modules.WORKSHOP, Rules.moduleFor(Op.RemoveRepairLine(1, false)))
        assertEquals(Modules.WORKSHOP, Rules.moduleFor(Op.SetRepairLabor(1, null)))
    }
}
