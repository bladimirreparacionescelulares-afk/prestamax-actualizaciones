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
}
