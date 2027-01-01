package com.vitrinapos.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class PrinterDevice(val id: String, val name: String, val detail: String = "")

/** Un PDF abierto para verlo dentro de la app (2.6): cuántas hojas tiene y cada hoja como imagen. */
interface PdfPages : AutoCloseable {
    val count: Int
    /** Ancho y alto de la hoja en puntos (A4 = 595 x 842). */
    fun size(page: Int): Pair<Float, Float>
    /** Dibuja la hoja con [widthPx] píxeles de ancho (fondo blanco). */
    fun render(page: Int, widthPx: Int): ImageBitmap
}

/** Servicios que cambian entre Android y Windows. */
interface Platform : CorePlatform {
    val isDesktop: Boolean
    /** El sistema ya avisa solo cuando se copia algo (Android 13 en adelante): la app no repite su aviso. */
    val systemConfirmsCopy: Boolean get() = false

    /**
     * Modo oscuro del sistema, al día aunque la app esté abierta (2.5). Null: se usa el de Compose
     * (en el celular ya cambia solo al cambiar el sistema).
     */
    fun systemDark(): kotlinx.coroutines.flow.StateFlow<Boolean>? = null
    /** Decodifica una imagen reduciéndola a [maxSide] píxeles como máximo. */
    fun decodeImage(file: File, maxSide: Int): ImageBitmap?

    /** Formas de conectar una impresora en este equipo ([com.vitrinapos.data.PrinterLink]), en el orden en que salen. */
    val printerLinks: List<String> get() = com.vitrinapos.data.PrinterLink.choices(isDesktop)

    /**
     * Impresoras que se ven por esa forma de conexión: [com.vitrinapos.data.PrinterLink.USB] (en la computadora, las
     * instaladas en el sistema y las USB directas; en Android, las USB con cable OTG) o BT (las vinculadas por Bluetooth).
     * Las de red se buscan con [scanNetworkPrinters].
     */
    suspend fun listPrinters(link: String): List<PrinterDevice>

    /** Manda bytes a una impresora de [listPrinters] (las de red van directo por [com.vitrinapos.print.NetworkPrinter]). */
    suspend fun printRaw(printer: PrinterDevice, bytes: ByteArray)

    /**
     * Las impresoras instaladas en la computadora con su dirección ("POS_80" → "usb://Printer/POS-80?serial=…", de
     * `lpstat -v`; en Windows sin dirección). Sirve para encontrar otra vez la impresora guardada ([com.vitrinapos.data.PrinterQueues]).
     */
    suspend fun systemPrinterUris(): Map<String, String> = emptyMap()

    /** "Buscar en la red": las impresoras que contestan en el puerto 9100 de las redes de este equipo. */
    suspend fun scanNetworkPrinters(): com.vitrinapos.print.NetScan = com.vitrinapos.print.NetworkPrinter.scanLocal()

    /** Las IP de este equipo en la red del local (para decir "este equipo está en 192.168.1.x"). */
    suspend fun localAddresses(): List<String> = com.vitrinapos.print.NetworkPrinter.localIpv4()

    /** Dibuja un PDF. Por omisión, A4 (595 x 842 puntos). */
    fun writePdf(file: File, widthPt: Float = 595f, heightPt: Float = 842f, draw: (PdfCanvas) -> Unit)

    /** Guarda una imagen como PNG (el ticket como imagen para compartir). */
    fun writePng(image: ImageBitmap, file: File)

    /** Abre un PDF para el visor de la app. Null si no se pudo leer. */
    fun openPdf(file: File): PdfPages?

    /** El texto con su posición de un PDF (importar el reporte de inventario de otro programa). */
    fun pdfText(bytes: ByteArray): com.vitrinapos.data.PdfText.Result = com.vitrinapos.data.PdfText.read(bytes)

    /** Imprime el PDF en hojas con el cuadro de impresión del sistema. Devuelve un aviso si no se pudo (null si se envió). */
    suspend fun printPdf(file: File, title: String): String?

    /** Puertos donde puede estar una báscula conectada a la caja (serie o USB). Vacío si este sistema no tiene. */
    suspend fun serialPorts(): List<PrinterDevice> = emptyList()

    /**
     * Abre el puerto de la báscula con esa velocidad y formato ("7E1", "8N1"). Lanza un error con el motivo si no se
     * puede (en Android pide permiso para usar el USB la primera vez).
     */
    suspend fun openSerial(id: String, baud: Int, format: String): com.vitrinapos.data.LiveScale.Link =
        throw IllegalStateException("Este equipo no puede conectar básculas por cable.")

    /**
     * Básculas que se ven por esa forma de conexión ([com.vitrinapos.data.LiveScale.LINK_USB], LINK_SERIAL o LINK_BT):
     * por USB, las USB-serie y las USB directas (HID, con id "hid:…"); por cable serie, los puertos COM; por Bluetooth,
     * las emparejadas (en la computadora salen como puerto COM). Vacío si este sistema no tiene.
     */
    suspend fun scalePorts(link: String): List<PrinterDevice> =
        if (link == com.vitrinapos.data.LiveScale.LINK_SERIAL || link == com.vitrinapos.data.LiveScale.LINK_USB) serialPorts() else emptyList()

    /** Abre la báscula de [scalePorts] (por la red y por teclado no pasa por aquí). */
    suspend fun openScale(link: String, id: String, baud: Int, format: String): com.vitrinapos.data.LiveScale.Link = openSerial(id, baud, format)

    /**
     * Hay un teclado de verdad (la computadora, o una tableta con teclado o lector USB/Bluetooth conectado): Vender puede
     * poner el cursor en el buscador sin que salga el teclado de la pantalla.
     */
    fun hasHardwareKeyboard(): Boolean = isDesktop

    /**
     * La computadora tiene pantalla táctil (Windows lo dice). Con "Pantalla táctil: Automático" se enciende el deslizar
     * con el dedo en las listas ([com.vitrinapos.ui.components.TouchScroll]). En el celular no hace falta: ya desliza.
     */
    fun hasTouchScreen(): Boolean = false

    /** Pitido (y vibración en el celular) al escanear: [ok] = encontrado. */
    fun scanFeedback(ok: Boolean)

    fun shareFile(file: File, mime: String, title: String)

    /** La carpeta Descargas de la computadora (donde MKPLU busca el archivo de la báscula). Null en el celular: allá se comparte. */
    fun downloadsDir(): File? = null
    fun shareText(text: String, title: String)
    fun openFile(file: File)

    /** Abre un enlace (por ejemplo, WhatsApp). Devuelve false si no hay con qué abrirlo. */
    fun openUrl(url: String): Boolean

    /**
     * Abre los ajustes de seguridad del equipo (Android: donde se pone el PIN de bloqueo y "Pedir PIN para no fijar"; si no
     * abren, los ajustes generales). false si no se pudo o el equipo no los tiene (la computadora).
     */
    fun openSecuritySettings(): Boolean = false

    /**
     * Abre la página a pantalla completa en el otro monitor (la pantalla para clientes en la computadora de la caja).
     * Devuelve un aviso para la persona (null si abrió sin novedad). En el celular solo abre el navegador.
     */
    fun openOnSecondScreen(url: String): String? = if (openUrl(url)) "Se abrió en el navegador." else "No se pudo abrir el navegador."

    /** Instalador de este sistema para actualizarse: "apk", "msi" o "dmg" (vacío si no se puede). */
    val updateExtension: String

    /** Carpeta donde se descargan las actualizaciones. */
    val updateDir: java.io.File

    /** Abre el instalador descargado. Devuelve un aviso si hace falta un paso de la persona (null si ya arrancó). */
    fun installUpdate(file: java.io.File): String?

    /**
     * Actualizar sin pasos (computadoras): cómo sigue con la versión [version] ya bajada. La ventana muestra
     * [UpdateHandoff.note] y llama [UpdateHandoff.go] (enseguida, o al tocar "Seguir" si [UpdateHandoff.needsConfirm]):
     * la app se cierra, se instala y se vuelve a abrir sola. null: como siempre, con [installUpdate].
     */
    fun updateHandoff(file: java.io.File, version: String): UpdateHandoff? = null

    /** Lo que se dice antes de bajar: qué pasa al terminar (null: nada que decir). */
    val updateAutoNote: String? get() = null

    /** Cómo fue la última actualización sin pasos (una sola vez, al abrir). null: no hubo ninguna. */
    fun takeUpdateOutcome(): UpdateOutcome? = null
}

/** El paso final de una actualización sin pasos. [go]: cierra la app para instalar (null) o dice por qué no pudo. */
class UpdateHandoff(val note: String, val needsConfirm: Boolean, val go: () -> String?)

/** [updated]: ya está en la versión nueva; si no, [message] dice qué pasó y en cuál sigue. */
class UpdateOutcome(val updated: Boolean, val message: String)

interface ImagePicker {
    val canTakePhoto: Boolean
    fun takePhoto()
    fun pickFromGallery()
}

/** Elige una foto con la cámara o la galería. Devuelve un archivo temporal o null si se canceló. */
@Composable
expect fun rememberImagePicker(onResult: (File?) -> Unit): ImagePicker

/** Escáner de códigos de barras con la cámara. Null si el equipo no tiene cámara (Windows). */
@Composable
expect fun rememberBarcodeScanner(onResult: (String) -> Unit): (() -> Unit)?

/** Pide permiso para usar la impresora (Bluetooth en Android) y ejecuta [onGranted]. */
@Composable
expect fun rememberPrinterPermission(): (onGranted: () -> Unit) -> Unit

interface FileExchange {
    fun saveAs(suggestedName: String, mime: String, write: (OutputStream) -> Unit, onDone: (Boolean) -> Unit)
    fun open(mimes: Array<String>, read: (InputStream) -> Unit, onDone: (Boolean) -> Unit)
    /** Como [open], y también da el nombre del archivo elegido (vacío si el sistema no lo dice). */
    fun openNamed(mimes: Array<String>, read: (String, InputStream) -> Unit, onDone: (Boolean) -> Unit) = open(mimes, { read("", it) }, onDone)
}

/** Guardar o abrir archivos fuera de la app (respaldos). */
@Composable
expect fun rememberFileExchange(): FileExchange

@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/**
 * Vista del escáner continuo: en Android, la cámara leyendo códigos sin parar;
 * en Windows, espera el lector USB. [onCode] se llama por cada código leído.
 */
@Composable
expect fun ContinuousScanner(onCode: (String) -> Unit, modifier: androidx.compose.ui.Modifier)

/** true si el escáner usa la cámara (Android); false si espera un lector USB (Windows). */
expect val scannerUsesCamera: Boolean

/** Mientras se muestra, la pantalla del celular se pone de lado (para firmar con más espacio). En la PC no hace nada. */
@Composable
expect fun LockLandscape()

/**
 * Mi carnet (87): mientras se ve, la pantalla no se apaga, va al brillo más alto (para que el lector lo lea) y no sale en
 * las capturas de pantalla. En la computadora no hace nada.
 */
@Composable
expect fun BrightScreenMode()

/**
 * Seguridad (fase 2): mientras se ve un campo de contraseña o PIN, la pantalla del celular no sale en las capturas ni en la
 * vista de apps recientes. En la computadora no hace nada.
 */
@Composable
expect fun SecureWindow()
