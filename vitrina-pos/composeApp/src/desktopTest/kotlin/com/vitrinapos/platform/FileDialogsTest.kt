package com.vitrinapos.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Cuadros de abrir y guardar: tipos de archivo, extensión al guardar y el cuadro de respaldo cuando el moderno falla. */
class FileDialogsTest {
    @Test
    fun filtrosDeUnSoloTipoYTodos() {
        val f = FileDialogs.filtersFor(listOf("xlsx"))
        assertEquals(listOf("Excel (*.xlsx)", "Todos los archivos (*.*)"), f.map { it.name })
        assertEquals(listOf("*.xlsx", "*.*"), f.map { it.spec })
    }

    @Test
    fun filtrosAgrupadosConLosCompatiblesPrimero() {
        val f = FileDialogs.filtersFor(listOf("mp4", "m4v", "png", "JPG", ".jpeg"))
        assertEquals(
            listOf("Archivos compatibles", "Video", "Imágenes", FileDialogs.ALL_FILES),
            f.map { it.label },
        )
        assertEquals("*.mp4;*.m4v;*.png;*.jpg;*.jpeg", f.first().spec)
        assertEquals("Imágenes (*.png; *.jpg; *.jpeg)", f[2].name)
    }

    @Test
    fun excelViejoYNuevoVanJuntos() {
        assertEquals(listOf("Excel (*.xls; *.xlsx)", "Todos los archivos (*.*)"), FileDialogs.filtersFor(listOf("xls", "xlsx")).map { it.name })
    }

    @Test
    fun sinTiposSoloTodos() {
        assertEquals(listOf(FileFilter(FileDialogs.ALL_FILES, emptyList())), FileDialogs.filtersFor(emptyList()))
    }

    @Test
    fun tipoDesconocidoUsaSuExtension() {
        assertEquals("DAT (*.dat)", FileDialogs.filtersFor(listOf("dat")).first().name)
    }

    @Test
    fun alGuardarSePoneLaExtension() {
        val r = FileDialogRequest("Guardar", save = true, extensions = listOf("pdf"), suggestedName = "Reporte.xlsx")
        assertEquals("xlsx", r.defaultExtension)   // manda la del nombre sugerido
        assertEquals(listOf("Excel (*.xlsx)", "Todos los archivos (*.*)"), r.filters.map { it.name })
        assertEquals("pdf", FileDialogRequest("Guardar", true, listOf("pdf"), suggestedName = "reporte").defaultExtension)
        assertEquals(File("/x/reporte.pdf"), FileDialogs.withExtension(File("/x/reporte"), "pdf"))
        assertEquals(File("/x/reporte.PDF"), FileDialogs.withExtension(File("/x/reporte.PDF"), "pdf"))
        assertEquals(File("/x/reporte"), FileDialogs.withExtension(File("/x/reporte"), ""))
    }

    @Test
    fun filtroDelCuadroDeRespaldo() {
        assertTrue(FileDialogs.accepts("Lista.XLSX", setOf("xlsx")))
        assertTrue(!FileDialogs.accepts("foto.png", setOf("xlsx")))
        assertTrue(FileDialogs.accepts("lo-que-sea", emptySet()))
    }

    private val req = FileDialogRequest("Abrir archivo", save = false, extensions = listOf("xlsx"))

    @Test
    fun siElModernoFallaSeUsaElDeRespaldo() {
        val elegido = File("/tmp/productos.xlsx")
        var motivo: Throwable? = null
        var respaldo = 0
        val r = FileDialogs.choose(
            req,
            native = { throw UnsatisfiedLinkError("sin shell32") },
            fallback = { respaldo++; elegido },
            onNativeFailed = { motivo = it },
        )
        assertSame(elegido, r)
        assertEquals(1, respaldo)
        assertTrue(motivo is UnsatisfiedLinkError)
    }

    @Test
    fun errorDeComTambienUsaElDeRespaldo() {
        var respaldo = 0
        FileDialogs.choose(req, native = { throw NativeFileDialogException("Show falló (HRESULT 0x80004005)") }, fallback = { respaldo++; null }, onNativeFailed = {})
        assertEquals(1, respaldo)
    }

    @Test
    fun cancelarEnElModernoNoAbreElOtro() {
        var respaldo = 0
        assertNull(FileDialogs.choose(req, native = { null }, fallback = { respaldo++; File("x") }, onNativeFailed = { error("no debía fallar") }))
        assertEquals(0, respaldo)
    }

    @Test
    fun sinCuadroModernoVaDirectoAlDeRespaldo() {
        val f = File("/tmp/a.zip")
        assertSame(f, FileDialogs.choose(req, native = null, fallback = { f }, onNativeFailed = { error("no") }))
    }

    @Test
    fun sinPantallaNoAbreNada() {
        // En las pruebas (sin pantalla) nunca se intenta abrir un cuadro.
        if (java.awt.GraphicsEnvironment.isHeadless()) assertNull(FileDialogs.show("Abrir", save = false, extensions = listOf("xlsx")))
    }

    @Test
    fun tiposComoLosLeeWindows() {
        // COMDLG_FILTERSPEC: dos punteros a texto (nombre, patrón) seguidos, uno por tipo.
        val filters = FileDialogs.filtersFor(listOf("csv"))
        val specs = WindowsFileDialog.FilterSpec().toArray(filters.size).map { it as WindowsFileDialog.FilterSpec }
        filters.forEachIndexed { i, f -> specs[i].pszName = com.sun.jna.WString(f.name); specs[i].pszSpec = com.sun.jna.WString(f.spec); specs[i].write() }
        val base = specs[0].pointer
        val p = com.sun.jna.Native.POINTER_SIZE.toLong()
        assertEquals("CSV (*.csv)", base.getPointer(0).getWideString(0))
        assertEquals("*.csv", base.getPointer(p).getWideString(0))
        assertEquals("Todos los archivos (*.*)", base.getPointer(2 * p).getWideString(0))
        assertEquals("*.*", base.getPointer(3 * p).getWideString(0))
    }
}
