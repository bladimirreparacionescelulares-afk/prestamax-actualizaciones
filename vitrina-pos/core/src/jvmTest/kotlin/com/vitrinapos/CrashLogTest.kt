package com.vitrinapos

import com.vitrinapos.data.CrashLog
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 2.7g: el error con el que se cierra la app queda anotado (tipo, lugar del código, pantalla) y se borra al enviarlo. */
class CrashLogTest {
    private fun boom(): Nothing = throw IllegalStateException("Se acabó el papel", IndexOutOfBoundsException("Index 3 out of bounds for length 3"))

    @Test
    fun anotaYBorra() {
        CrashLog.install(Files.createTempDirectory("crash").toFile(), "Android", "Samsung A14")
        CrashLog.screen = { "Pos" }
        CrashLog.record(runCatching { boom() }.exceptionOrNull()!!)
        val r = CrashLog.pending().single()
        assertEquals("IndexOutOfBoundsException: Index 3 out of bounds for length 3", r.type)
        assertTrue(r.where.startsWith("CrashLogTest.kt:"), r.where)
        assertEquals("Pos", r.screen); assertEquals("Samsung A14", r.model); assertEquals(AppInfo.VERSION, r.version)
        assertTrue(r.stack.contains("Se acabó el papel"))
        CrashLog.clear()
        assertTrue(CrashLog.pending().isEmpty())
    }
}
