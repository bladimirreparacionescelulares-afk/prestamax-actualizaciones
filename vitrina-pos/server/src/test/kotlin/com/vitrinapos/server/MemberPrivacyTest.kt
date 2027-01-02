package com.vitrinapos.server

import com.vitrinapos.net.Change
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class MemberPrivacyTest {
    private fun user(id: Long, role: String) = Change("appUser", "$id", buildJsonObject {
        put("id", id); put("name", "U$id"); put("role", role); put("salary", 3_000_000); put("cedula", "001"); put("pinHash", "h$id")
    })
    private fun row(t: String, userId: Long) = Change(t, "1", buildJsonObject { put("id", 1); put("userId", userId) })

    @Test
    fun celularDelEmpleadoSoloRecibeLoSuyo() {
        val all = listOf(user(1, "ADMIN"), user(2, "CASHIER"), user(3, "CASHIER"), row("timeClock", 2), row("timeClock", 3),
            row("advance", 3), Change("payroll", "1", buildJsonObject { put("id", 1) }), Change("product", "1", buildJsonObject { put("id", 1) }))
        val out = MemberPrivacy.filter(all, me = 2)
        fun u(id: Long) = out.first { it.t == "appUser" && it.k == "$id" }.row!!
        // Lo suyo, completo; de los demás, sin salario, cédula ni PIN (tampoco el del administrador: se revisa en la nube).
        assertEquals("001", u(2)["cedula"]!!.jsonPrimitive.content); assertEquals("h2", u(2)["pinHash"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(0), u(3)["salary"]); assertEquals("", u(3)["cedula"]!!.jsonPrimitive.content); assertEquals("", u(3)["pinHash"]!!.jsonPrimitive.content)
        assertEquals("", u(1)["pinHash"]!!.jsonPrimitive.content); assertEquals(JsonPrimitive(0), u(1)["salary"])
        assertEquals(1, out.count { it.t == "timeClock" }); assertEquals(0, out.count { it.t == "advance" || it.t == "payroll" })
        assertEquals(1, out.count { it.t == "product" })
        // La actividad de nómina no llega; la caja llega sin el nombre.
        val more = MemberPrivacy.filter(listOf(
            Change("auditLog", "1", buildJsonObject { put("id", 1); put("action", "Liquidó a un empleado"); put("detail", "Ana · RD$ 50,000") }),
            Change("auditLog", "2", buildJsonObject { put("id", 2); put("action", "Vendió"); put("detail", "#12") }),
            Change("cashMove", "3", buildJsonObject { put("id", 3); put("note", "Avance a Ana"); put("amount", 100) }),
        ), me = 2)
        assertEquals(listOf("2"), more.filter { it.t == "auditLog" }.map { it.k })
        assertEquals("Pago a empleados", more.first { it.t == "cashMove" }.row!!["note"]!!.jsonPrimitive.content)
    }

    @Test
    fun cerrarElPonchadorNoLlegaAlCelularDelEmpleado() {
        // Como encender o apagar un ponchador: es de Recursos Humanos (quién lo cerró y cuándo).
        val out = MemberPrivacy.filter(listOf(
            Change("auditLog", "1", buildJsonObject { put("id", 1); put("action", com.vitrinapos.data.Ponchador.CLOSED_ACTION); put("detail", "Bladimir · Entrada principal") }),
            Change("auditLog", "2", buildJsonObject { put("id", 2); put("action", "Encendió un ponchador"); put("detail", "Entrada principal") }),
            Change("auditLog", "3", buildJsonObject { put("id", 3); put("action", "Vendió"); put("detail", "#12") }),
        ), me = 2)
        assertEquals(listOf("3"), out.map { it.k })
    }

    @Test
    fun lasDeudasPersonalesSoloLleganAQuienTieneElPermiso() {
        val all = listOf(
            Change("debt", "1", buildJsonObject { put("id", 1); put("kind", "PERSONAL"); put("clientName", "Juan Pérez") }),
            Change("debt", "2", buildJsonObject { put("id", 2); put("kind", "PRESTAMO"); put("clientName", "Pedro Ruiz") }),
            Change("debtPayment", "1", buildJsonObject { put("id", 1); put("debtId", 1); put("personal", 1) }),
            Change("debtPayment", "2", buildJsonObject { put("id", 2); put("debtId", 2); put("personal", 0) }),
            Change("auditLog", "9", buildJsonObject { put("id", 9); put("action", com.vitrinapos.data.Debts.PERSONAL_ACTION); put("detail", "Anotó una deuda personal") }),
        )
        // Sin el permiso: solo lo del negocio.
        val out = MemberPrivacy.filter(all, me = 2)
        assertEquals(listOf("debt:2", "debtPayment:2"), out.map { "${it.t}:${it.k}" })
        // Con el permiso (el dueño en su celular): todo.
        assertEquals(5, MemberPrivacy.filter(all, me = 1, personal = true).size)
    }

    @Test
    fun losCarnetsDePermisosNoSeFiltranAlCelularDeOtro() {
        val all = listOf(
            Change("appUser", "1", buildJsonObject { put("id", 1); put("name", "Ana"); put("staffCardSeed", "semilla1"); put("staffCardNo", 3) }),
            Change("appUser", "2", buildJsonObject { put("id", 2); put("name", "Luis"); put("staffCardSeed", "semilla2"); put("staffCardNo", 1) }),
            Change("setting", "staffCardKey", buildJsonObject { put("key", "staffCardKey"); put("content", "llave") }),
            Change("setting", "staffCardTag", buildJsonObject { put("key", "staffCardTag"); put("content", "4821") }),
        )
        val out = MemberPrivacy.filter(all, me = 2)
        fun u(id: Long) = out.first { it.t == "appUser" && it.k == "$id" }.row!!
        // Su propia semilla sí (para su Mi carnet); la de otro no (con ella haría el código de Ana). El número sí llega.
        assertEquals("semilla2", u(2)["staffCardSeed"]!!.jsonPrimitive.content)
        assertEquals("", u(1)["staffCardSeed"]!!.jsonPrimitive.content); assertEquals("3", u(1)["staffCardNo"]!!.jsonPrimitive.content)
        // La llave de los carnets no llega; los números del negocio sí (no son secretos).
        assertEquals(listOf("staffCardTag"), out.filter { it.t == "setting" }.map { it.k })
    }
}
