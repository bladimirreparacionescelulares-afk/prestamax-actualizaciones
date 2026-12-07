package com.vitrinapos.server

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SitioTest {
    @Test
    fun plantillaYPaginas() {
        val v = mapOf("A" to "x<y", "B" to "")
        assertEquals("hola x&lt;y", Sitio.render("hola {{A}}", v))
        assertEquals("[sí]", Sitio.render("[{{#A}}sí{{/A}}{{#B}}no{{/B}}]", v))
        assertEquals("falta", Sitio.render("{{^B}}falta{{/B}}", v))
        assertEquals("<x&lt;y>", Sitio.render("{{#A}}<{{#A}}{{A}}{{/A}}{{#B}}no{{/B}}>{{/A}}", v))
        for (p in listOf("", "terminos", "privacidad", "reembolsos")) {
            val html = assertNotNull(Sitio.page(p))
            assertFalse(html.contains("{{"), "sin marcas sin llenar en '$p'")
            assertTrue(html.contains("/sitio/terminos") && html.contains("/sitio/privacidad") && html.contains("/sitio/reembolsos"))
        }
        assertNull(Sitio.page("otra"))
        // Vista previa al compartir el enlace (WhatsApp, Facebook): imagen con la dirección completa.
        val home = Sitio.page("", "https://api.ejemplo.com")!!
        assertTrue(home.contains("<meta property=\"og:image\" content=\"https://api.ejemplo.com/sitio/a/compartir.jpg?v="))
        assertTrue(home.contains("og:url\" content=\"https://api.ejemplo.com/sitio\"") && home.contains("apple-touch-icon"))
        for (f in listOf("compartir.jpg", "icono.png")) assertNotNull(Sitio::class.java.getResource("/sitio/$f"))
        assertTrue(Sitio.page("terminos")!!.contains("Ley 126-02"))
        assertTrue(Sitio.page("reembolsos")!!.contains("no ve ni guarda los datos de tu tarjeta"))
        // Para mirarlas en un navegador (-Dsitio=carpeta).
        (System.getProperty("sitio") ?: System.getenv("SITIO_DUMP"))?.let { dir ->
            val out = File(dir, "sitio").apply { mkdirs() }
            File(out, "a").mkdirs()
            File(out, "index.html").writeText(Sitio.page("")!!)
            for (p in listOf("terminos", "privacidad", "reembolsos")) File(out, "$p.html").writeText(Sitio.page(p)!!)
            for (f in listOf("sitio.css", "sitio.js", "logo.svg", "vender.jpg", "inventario.jpg", "nomina.jpg", "contabilidad.jpg", "celular.jpg"))
                File(out, "a/$f").writeBytes(Sitio::class.java.getResource("/sitio/$f")!!.readBytes())
        }
    }
}
