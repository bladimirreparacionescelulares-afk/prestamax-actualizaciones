package com.vitrinapos.platform

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.Window
import java.io.File

/** Un tipo de archivo de la lista del cuadro ("Excel (*.xlsx)"). Sin extensiones = todos los archivos. */
internal data class FileFilter(val label: String, val extensions: List<String>) {
    /** "*.xlsx;*.xls" (o "*.*") como lo pide Windows. */
    val spec: String get() = if (extensions.isEmpty()) "*.*" else extensions.joinToString(";") { "*.$it" }
    val name: String get() = "$label (" + (if (extensions.isEmpty()) "*.*" else extensions.joinToString("; ") { "*.$it" }) + ")"
}

/** Qué se le pide al cuadro de abrir o guardar. */
internal data class FileDialogRequest(
    val title: String,
    val save: Boolean,
    /** Extensiones que sirven (vacío = cualquiera), en minúsculas y sin punto. */
    val extensions: List<String>,
    /** Nombre que ya viene escrito al guardar. */
    val suggestedName: String? = null,
    /** Carpeta donde abre (la última usada o Descargas). */
    val folder: File? = null,
) {
    /** La extensión que se le pone al guardar si la persona no la escribe. */
    val defaultExtension: String get() = FileDialogs.defaultExtension(suggestedName, extensions)
    val filters: List<FileFilter> get() = FileDialogs.filtersFor(if (save) listOfNotNull(defaultExtension.ifBlank { null }) else extensions)
}

/**
 * Cuadros de abrir y guardar del sistema. En Windows, el cuadro moderno (el mismo del Explorador, Office y el Bloc de
 * notas: panel de la izquierda con Inicio, OneDrive, Escritorio, Descargas…, buscador y vistas). En la Mac,
 * java.awt.FileDialog, que ya es el panel nativo (NSOpenPanel / NSSavePanel), en Intel y en Apple. Si el cuadro moderno no
 * abre por cualquier motivo, se usa el de antes para que nunca quede trabado; el motivo queda anotado.
 */
internal object FileDialogs {
    private val os = System.getProperty("os.name").orEmpty().lowercase()
    private val windows = "win" in os

    private val labels = listOf(
        listOf("xlsx", "xls") to "Excel",
        listOf("csv") to "CSV",
        listOf("pdf") to "PDF",
        listOf("png", "jpg", "jpeg", "webp", "bmp", "gif") to "Imágenes",
        listOf("zip") to "Respaldo",
        listOf("p12", "pfx") to "Certificado digital",
        listOf("txp") to "Archivo PLU de la báscula",
        listOf("txt") to "Texto",
        listOf("xml") to "XML",
        listOf("mp4", "m4v") to "Video",
    )
    const val ALL_FILES = "Todos los archivos"

    /**
     * Lista de tipos del cuadro: cada grupo con su nombre ("Excel", "Imágenes"…), antes uno con todos los que sirven si
     * son de varios grupos, y al final "Todos los archivos" (en Windows el filtro de antes no se aplicaba nunca).
     */
    fun filtersFor(extensions: Collection<String>): List<FileFilter> {
        val exts = extensions.map { it.lowercase().removePrefix(".") }.filter { it.isNotBlank() }.distinct()
        if (exts.isEmpty()) return listOf(FileFilter(ALL_FILES, emptyList()))
        val groups = LinkedHashMap<String, MutableList<String>>()
        for (e in exts) {
            val label = labels.firstOrNull { e in it.first }?.second ?: e.uppercase()
            groups.getOrPut(label) { mutableListOf() } += e
        }
        val named = groups.map { (label, list) -> FileFilter(label, list) }
        val combined = if (named.size > 1) listOf(FileFilter("Archivos compatibles", exts)) else emptyList()
        return combined + named + FileFilter(ALL_FILES, emptyList())
    }

    /** Extensión del nombre sugerido o, si no trae, la primera que sirve. */
    fun defaultExtension(suggestedName: String?, extensions: List<String>): String =
        suggestedName?.let { File(it).extension }?.lowercase()?.ifBlank { null } ?: extensions.firstOrNull().orEmpty()

    /** Al guardar sin extensión se le pone la que corresponde (el cuadro de Windows ya lo hace; el de respaldo no). */
    fun withExtension(file: File, extension: String): File =
        if (file.extension.isBlank() && extension.isNotBlank()) File(file.path + "." + extension) else file

    /** Si el archivo elegido es de un tipo que sirve (para el cuadro de respaldo de la Mac, que sí filtra). */
    fun accepts(name: String, extensions: Collection<String>): Boolean =
        extensions.isEmpty() || name.substringAfterLast('.', "").lowercase() in extensions

    /**
     * El cuadro moderno y, si falla, el de respaldo. [native] devuelve null si la persona cancela y lanza un error si no
     * pudo abrir (entonces se usa [fallback]). Null en [native] = este equipo no tiene cuadro moderno.
     */
    fun choose(
        request: FileDialogRequest,
        native: ((FileDialogRequest) -> File?)?,
        fallback: (FileDialogRequest) -> File?,
        onNativeFailed: (Throwable) -> Unit = ::logFailure,
    ): File? {
        if (native != null) {
            try {
                return native(request)
            } catch (e: Throwable) {
                onNativeFailed(e)
            }
        }
        return fallback(request)
    }

    /** Lo que usa la app: el cuadro del sistema con la carpeta recordada; recuerda dónde se eligió el archivo. */
    fun show(title: String, save: Boolean, extensions: Collection<String>, suggestedName: String? = null): File? {
        if (GraphicsEnvironment.isHeadless()) return null
        val request = FileDialogRequest(
            title = title, save = save, extensions = extensions.map { it.lowercase() }.distinct(),
            suggestedName = suggestedName, folder = startFolder(),
        )
        val owner = ownerWindow()
        val native: ((FileDialogRequest) -> File?)? = if (windows && !forceFallback) { r -> WindowsFileDialog.show(r, owner) } else null
        val chosen = choose(request, native, { r -> awtDialog(r, owner) }) ?: return null
        val result = if (save) withExtension(chosen, request.defaultExtension) else chosen
        result.parentFile?.let { remember(it) }
        return result
    }

    /** -Dvitrina.dialogoClasico=true: usar siempre el cuadro de antes (por si un equipo da problemas). */
    private val forceFallback = System.getProperty("vitrina.dialogoClasico") == "true"

    // --- Carpeta recordada (en este equipo y para este usuario de Windows/Mac) ---

    private val prefs by lazy { runCatching { java.util.prefs.Preferences.userRoot().node("com/vitrinapos/dialogos") }.getOrNull() }

    private fun remember(folder: File) { runCatching { prefs?.put("carpeta", folder.absolutePath) } }

    private fun startFolder(): File? =
        prefs?.let { p -> runCatching { p.get("carpeta", null) }.getOrNull() }?.let(::File)?.takeIf { it.isDirectory } ?: downloads()

    /** Descargas (en Windows, la de verdad aunque la hayan movido; si no, la de la carpeta del usuario). */
    private fun downloads(): File? {
        if (windows) runCatching { Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Downloads) }.getOrNull()
            ?.let(::File)?.takeIf { it.isDirectory }?.let { return it }
        val home = File(System.getProperty("user.home").orEmpty())
        return File(home, "Downloads").takeIf { it.isDirectory } ?: home.takeIf { it.isDirectory }
    }

    /** La ventana de la app que está al frente: el cuadro queda encima de ella y no deja tocarla hasta cerrarlo. */
    private fun ownerWindow(): Window? =
        KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            ?: Window.getWindows().firstOrNull { it.isShowing && it is Frame }

    // --- Cuadro de respaldo: el de antes (java.awt.FileDialog; en la Mac es el panel nativo) ---

    private fun awtDialog(request: FileDialogRequest, owner: Window?): File? {
        val mode = if (request.save) FileDialog.SAVE else FileDialog.LOAD
        val dialog = when (owner) {
            is Frame -> FileDialog(owner, request.title, mode)
            is java.awt.Dialog -> FileDialog(owner, request.title, mode)
            else -> FileDialog(null as Frame?, request.title, mode)
        }
        request.folder?.let { dialog.directory = it.absolutePath }
        if (request.suggestedName != null) dialog.file = request.suggestedName
        if (!request.save && request.extensions.isNotEmpty()) dialog.setFilenameFilter { _, name -> accepts(name, request.extensions) }
        dialog.isVisible = true
        val name = dialog.file ?: return null
        return File(dialog.directory, name)
    }

    // --- Registro del motivo cuando el cuadro moderno no abre ---

    @Volatile private var reported = false

    private fun logFailure(e: Throwable) {
        System.err.println("Cuadro de archivos de Windows no disponible; se usa el clásico: $e")
        if (reported) return
        reported = true   // una vez por sesión basta para saber qué pasa en ese equipo
        runCatching { com.vitrinapos.data.CrashLog.record(NativeFileDialogException("Cuadro de archivos moderno no disponible (se usó el clásico)", e)) }
    }
}

internal class NativeFileDialogException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * El cuadro moderno de Windows (Vista en adelante): IFileOpenDialog / IFileSaveDialog por COM con JNA (ya viene en la
 * app). Corre en un hilo propio (COM pide un hilo STA) mientras la ventana sigue dibujándose; la ventana de la app queda
 * como dueña, así el cuadro es modal a ella.
 */
internal object WindowsFileDialog {
    private val CLSID_FileOpenDialog = Guid.GUID("{DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7}")
    private val CLSID_FileSaveDialog = Guid.GUID("{C0B4E2F3-BA21-4773-8DBA-335EC946EB8B}")
    private val IID_IFileOpenDialog = Guid.GUID("{D57C7288-D4AD-4768-BE02-9D969532D960}")
    private val IID_IFileSaveDialog = Guid.GUID("{84BCCD23-5FDE-4CDB-AEA4-AF64B83D78AB}")
    private val IID_IShellItem = Guid.GUID("{43826D1E-E718-42EE-BC55-A1E261C37BFE}")

    // Posiciones en la tabla de IFileDialog (IUnknown 0-2, IModalWindow::Show 3, luego IFileDialog en orden).
    private const val RELEASE = 2
    private const val SHOW = 3
    private const val SET_FILE_TYPES = 4
    private const val SET_FILE_TYPE_INDEX = 5
    private const val SET_OPTIONS = 9
    private const val GET_OPTIONS = 10
    private const val SET_FOLDER = 12
    private const val SET_FILE_NAME = 15
    private const val SET_TITLE = 17
    private const val GET_RESULT = 20
    private const val SET_DEFAULT_EXTENSION = 22
    // IShellItem
    private const val GET_DISPLAY_NAME = 5

    private const val FOS_OVERWRITEPROMPT = 0x2
    private const val FOS_NOCHANGEDIR = 0x8
    private const val FOS_FORCEFILESYSTEM = 0x40
    private const val FOS_PATHMUSTEXIST = 0x800
    private const val FOS_FILEMUSTEXIST = 0x1000
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()
    private const val COINIT_APARTMENTTHREADED = 0x2
    private const val CLSCTX_INPROC_SERVER = 0x1
    private const val ERROR_CANCELLED = 0x800704C7.toInt()

    @Suppress("FunctionName")
    private interface Shell32Ex : Library {
        fun SHCreateItemFromParsingName(path: WString, bindCtx: Pointer?, riid: Guid.GUID, item: PointerByReference): WinNT.HRESULT
    }
    private val shell32 by lazy { Native.load("shell32", Shell32Ex::class.java) }

    @Structure.FieldOrder("pszName", "pszSpec")
    class FilterSpec : Structure() {
        @JvmField var pszName: WString? = null
        @JvmField var pszSpec: WString? = null
    }

    /** Null si la persona canceló; un error si el cuadro no se pudo abrir. */
    fun show(request: FileDialogRequest, owner: Window?): File? {
        val hwnd = owner?.let { runCatching { Native.getWindowPointer(it) }.getOrNull() }
        return offUiThread { showOnStaThread(request, hwnd) }
    }

    /**
     * Corre [work] en un hilo propio. Si se llama desde el hilo de la pantalla, este sigue atendiendo sus eventos
     * mientras tanto (se sigue dibujando), igual que con el cuadro de antes; vuelve cuando el cuadro se cierra.
     */
    private fun <T> offUiThread(work: () -> T): T {
        val holder = arrayOfNulls<Result<T>>(1)
        val loop = if (EventQueue.isDispatchThread()) Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop() else null
        val thread = Thread({
            holder[0] = runCatching(work)
            // Se avisa por la cola de eventos: así llega cuando el ciclo ya está corriendo (no se pierde si el cuadro cierra enseguida).
            if (loop != null) EventQueue.invokeLater { loop.exit() }
        }, "cuadro-de-archivos").apply { isDaemon = true }
        thread.start()
        loop?.enter()
        thread.join()
        return holder[0]!!.getOrThrow()
    }

    private fun check(hr: Int, what: String) {
        if (hr < 0) throw NativeFileDialogException("$what falló (HRESULT 0x%08X)".format(hr))
    }

    private fun method(obj: Pointer, index: Int): Function =
        Function.getFunction(obj.getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION)

    private fun call(obj: Pointer, index: Int, vararg args: Any?): Int = method(obj, index).invokeInt(arrayOf(obj, *args))

    private fun release(obj: Pointer?) { if (obj != null) runCatching { call(obj, RELEASE) } }

    private fun showOnStaThread(request: FileDialogRequest, hwnd: Pointer?): File? {
        val init = Ole32.INSTANCE.CoInitializeEx(null, COINIT_APARTMENTTHREADED).toInt()
        check(init, "CoInitializeEx")
        var dialog: Pointer? = null
        var folder: Pointer? = null
        var item: Pointer? = null
        try {
            val ref = PointerByReference()
            check(
                Ole32.INSTANCE.CoCreateInstance(
                    if (request.save) CLSID_FileSaveDialog else CLSID_FileOpenDialog, null, CLSCTX_INPROC_SERVER,
                    if (request.save) IID_IFileSaveDialog else IID_IFileOpenDialog, ref,
                ).toInt(), "CoCreateInstance",
            )
            val d = ref.value ?: throw NativeFileDialogException("CoCreateInstance sin cuadro")
            dialog = d

            val opts = IntByReference()
            check(call(d, GET_OPTIONS, opts), "GetOptions")
            var flags = opts.value or FOS_FORCEFILESYSTEM or FOS_NOCHANGEDIR or FOS_PATHMUSTEXIST
            flags = if (request.save) flags or FOS_OVERWRITEPROMPT else flags or FOS_FILEMUSTEXIST
            check(call(d, SET_OPTIONS, flags), "SetOptions")

            check(call(d, SET_TITLE, WString(request.title)), "SetTitle")

            val filters = request.filters
            val specs = FilterSpec().toArray(filters.size).map { it as FilterSpec }
            filters.forEachIndexed { i, f -> specs[i].pszName = WString(f.name); specs[i].pszSpec = WString(f.spec); specs[i].write() }
            check(call(d, SET_FILE_TYPES, filters.size, specs[0].pointer), "SetFileTypes")
            check(call(d, SET_FILE_TYPE_INDEX, 1), "SetFileTypeIndex")   // empieza en 1

            if (request.save) {
                // Al escribir el nombre sin ".xlsx" Windows se lo pone (y avisa si ya existe con ese nombre).
                request.defaultExtension.takeIf { it.isNotBlank() }?.let { check(call(d, SET_DEFAULT_EXTENSION, WString(it)), "SetDefaultExtension") }
                request.suggestedName?.takeIf { it.isNotBlank() }?.let { check(call(d, SET_FILE_NAME, WString(it)), "SetFileName") }
            }

            request.folder?.takeIf { it.isDirectory }?.let { dir ->
                val f = PointerByReference()
                // Si la carpeta no se puede usar, el cuadro abre donde Windows quiera (no es motivo para no abrirlo).
                if (shell32.SHCreateItemFromParsingName(WString(dir.absolutePath), null, IID_IShellItem, f).toInt() >= 0 && f.value != null) {
                    folder = f.value
                    call(d, SET_FOLDER, f.value)
                }
            }

            val shown = call(d, SHOW, hwnd)
            java.lang.ref.Reference.reachabilityFence(specs)   // la lista de tipos sigue viva mientras el cuadro está abierto
            if (shown == ERROR_CANCELLED) return null
            check(shown, "Show")

            val result = PointerByReference()
            check(call(d, GET_RESULT, result), "GetResult")
            item = result.value ?: return null
            val name = PointerByReference()
            check(call(item, GET_DISPLAY_NAME, SIGDN_FILESYSPATH, name), "GetDisplayName")
            val path = name.value ?: return null
            try {
                return File(path.getWideString(0))
            } finally {
                Ole32.INSTANCE.CoTaskMemFree(path)
            }
        } finally {
            release(item)
            release(folder)
            release(dialog)
            Ole32.INSTANCE.CoUninitialize()
        }
    }
}
