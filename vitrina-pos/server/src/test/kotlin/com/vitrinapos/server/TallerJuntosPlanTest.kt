package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairHandoff
import kotlin.test.Test
import kotlin.test.assertEquals

/** Cobrar juntos varios equipos (85): es del módulo Taller del plan, como entregar uno. */
class TallerJuntosPlanTest {
    @Test
    fun cobrarJuntosEsDelModuloTaller() {
        val op = Op.DeliverRepairs(listOf(RepairHandoff(1, emptyList(), true), RepairHandoff(2, emptyList(), false)), PaymentMethods.CASH, 0, "", "d", null, "u")
        assertEquals(Modules.WORKSHOP, Rules.moduleFor(op))
        assertEquals(Rules.moduleFor(Op.DeliverRepair(1, emptyList(), true, PaymentMethods.CASH, 0, "", "d", null, "u")), Rules.moduleFor(op))
    }
}
