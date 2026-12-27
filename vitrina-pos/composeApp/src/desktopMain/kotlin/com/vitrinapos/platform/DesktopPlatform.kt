package com.vitrinapos.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import app.cash.sqldelight.db.SqlDriver
import com.vitrinapos.db.VitrinaDb
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.awt.Desktop
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import java.io.File
import java.util.Properties
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.print.DocFlavor
import javax.print.PrintServiceLookup
import javax.print.SimpleDoc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class DesktopPlatform : Platform {
    override fun systemDark(): kotlinx.coroutines.flow.StateFlow<Boolean>? = SystemTheme.flow

    override val isDesktop = true

    /** Ventana principal (la pone main): dueña de los cuadros del sistema, como el de imprimir. */
    @Volatile var mainWindow: java.awt.Window? = null

    /** Lo que se hace antes de cerrar la app para instalar una versión nueva (main cierra la base en orden). */
    @Volatile var beforeUpdateExit: () -> Unit = {}
    override val platformName: String = if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "Windows" else System.getProperty("os.name").orEmpty().ifBlank { "PC" }
    override val defaultDeviceName: String = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() } ?: "PC"

    override fun setNetworkActive(active: Boolean) {}

    override val io: CoroutineDispatcher = Dispatchers.IO

    override val dataDir: File = run {
        val custom = System.getProperty("vitrina.dataDir")
        val base = when {
            custom != null -> File(custom)
            System.getenv("APPDATA") != null -> File(System.getenv("APPDATA"), "VitrinaPOS")
            else -> File(System.getProperty("user.home"), ".vitrinapos")
        }
        base.apply { mkdirs() }
    }

    override val databaseFile: File get() = File(dataDir, "vitrina.db")

    override fun createDriver(): SqlDriver =
        com.vitrinapos.data.pooledSqlite(
            "jdbc:sqlite:${databaseFile.absolutePath}",
            // Varios equipos pueden escribir a la vez: se espera en vez de fallar.
            Properties().apply { put("busy_timeout", "8000"); put("journal_mode", "WAL") },
            VitrinaDb.Schema,
        )

    override val guardsAppVersion = true

    override fun peekDatabase(file: File) = com.vitrinapos.data.peekSqliteFile(file)

    /** Java no lee WebP (las fotos del Catálogo listo vienen así): esas se leen con Skia. */
    private fun readImage(file: File): BufferedImage? = ImageIO.read(file) ?: runCatching {
        org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap().toAwtImage()
    }.getOrNull()

    override fun decodeImage(file: File, maxSide: Int): ImageBitmap? = runCatching {
        val img = readImage(file) ?: return null
        scale(img, maxSide).toComposeImageBitmap()
    }.getOrNull()

    override fun saveCompressedJpeg(src: File, dest: File, maxSide: Int, quality: Int): Boolean = runCatching {
        val img = readImage(src) ?: return false
        val scaled = scale(img, maxSide)
        val rgb = BufferedImage(scaled.width, scaled.height, BufferedImage.TYPE_INT_RGB)
        rgb.createGraphics().apply {
            color = java.awt.Color.WHITE
            fillRect(0, 0, rgb.width, rgb.height)
            drawImage(scaled, 0, 0, null)
            dispose()
        }
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        dest.parentFile?.mkdirs()
        ImageIO.createImageOutputStream(dest).use { out ->
            writer.output = out
            val params = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = quality / 100f
            }
            writer.write(null, IIOImage(rgb, null, null), params)
            writer.dispose()
        }
        true
    }.getOrDefault(false)

    private fun scale(img: BufferedImage, maxSide: Int): BufferedImage {
        val longest = max(img.width, img.height)
        if (longest <= maxSide) return img
        val f = maxSide.toDouble() / longest
        val w = (img.width * f).roundToInt().coerceAtLeast(1)
        val h = (img.height * f).roundToInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, if (img.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            drawImage(img, 0, 0, w, h, null)
            dispose()
        }
        return out
    }

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /**
     * Windows dice si hay pantalla táctil: SM_DIGITIZER (94) con NID_INTEGRATED_TOUCH (1) o NID_EXTERNAL_TOUCH (2), o
     * SM_MAXIMUMTOUCHES (95) mayor que cero. En la Mac y Linux, no (se puede encender a mano en Más).
     */
    private val touchScreen: Boolean by lazy {
        if (!isWindows) false else runCatching {
            val u = com.sun.jna.platform.win32.User32.INSTANCE
            (u.GetSystemMetrics(94) and 0x3) != 0 || u.GetSystemMetrics(95) > 0
        }.getOrDefault(false)
    }

    override fun hasTouchScreen(): Boolean = touchScreen

    /**
     * Impresoras de esta computadora: las instaladas en el sistema (Windows o la Mac) y, en la Mac, también las USB
     * directas (sin instalarlas). Las de red se buscan aparte ("Buscar en la red").
     */
    override suspend fun listPrinters(link: String): List<PrinterDevice> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (link != com.vitrinapos.data.PrinterLink.USB) return@withContext emptyList()
        val uris = if (isWindows) emptyMap() else cupsDeviceUris()
        val system = PrintServiceLookup.lookupPrintServices(null, null).map { ps ->
            val how = uris[ps.name].orEmpty().let { u ->
                when {
                    u.startsWith("usb:") -> " · por USB"
                    u.startsWith("socket:") || u.startsWith("ipp") || u.startsWith("lpd:") || u.startsWith("dnssd:") -> " · por red"
                    else -> ""
                }
            }
            PrinterDevice(ps.name, ps.name, (if (isWindows) "Impresora de Windows" else "Impresora de la computadora") + how)
        }
        UsbDirectPrinters.list() + system
    }

    /** "cola → dirección" de las impresoras de la Mac o Linux (lpstat -v), para decir si van por USB o por red. */
    private fun cupsDeviceUris(): Map<String, String> = runCatching {
        val p = ProcessBuilder("lpstat", "-v").redirectErrorStream(true).apply { environment()["LANG"] = "C"; environment()["LC_ALL"] = "C" }.start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
        // "device for POS_80: usb://Printer/POS-80?serial=…"
        com.vitrinapos.data.PrinterQueues.parseLpstat(text)
    }.getOrDefault(emptyMap())

    override suspend fun systemPrinterUris(): Map<String, String> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (isWindows) PrintServiceLookup.lookupPrintServices(null, null).associate { it.name to "" } else cupsDeviceUris()
    }

    override suspend fun printRaw(printer: PrinterDevice, bytes: ByteArray) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (printer.id.startsWith(com.vitrinapos.data.PrinterLink.USB_PREFIX)) return@withContext UsbDirectPrinters.print(printer.id, bytes)
        val service = PrintServiceLookup.lookupPrintServices(null, null).firstOrNull { it.name == printer.id }
            ?: throw com.vitrinapos.print.PrinterOffException()
        // En la Mac (y Linux) se manda "en crudo" (lp -o raw): así el sistema no la pasa por su controlador, que
        // convertiría los comandos de la impresora de tickets en texto o en una hoja en blanco.
        // Con lp en la computadora no se cae al otro camino: ese pasa el ticket por el controlador del sistema, que
        // cambia los comandos (logo con letras raras). Si lp no lo acepta, se dice por qué.
        if (!isWindows && lpAvailable) { printViaLp(lpQueueFor(service.name), bytes); return@withContext }
        service.createPrintJob().print(SimpleDoc(bytes, DocFlavor.BYTE_ARRAY.AUTOSENSE, null), null)
    }

    /** Salida de un comando corto en inglés (LANG=C), o "" si falla. */
    private fun runQuiet(vararg cmd: String): String = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).apply { environment()["LANG"] = "C"; environment()["LC_ALL"] = "C" }.start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
        text
    }.getOrDefault("")

    /**
     * El nombre de la cola que entiende lp para la impresora que Java llama [name]. En la Mac no es el mismo: Java da el
     * nombre que se ve ("POS-80") y la cola se llama "POS_80"; con el otro, lp dice "No such file or directory".
     */
    private fun lpQueueFor(name: String): String {
        val desc = com.vitrinapos.data.PrinterQueues.parseDescriptions(runQuiet("lpstat", "-l", "-p"))
        val queues = cupsDeviceUris().keys + runQuiet("lpstat", "-e").lines().map { it.trim() }.filter { it.isNotEmpty() && ' ' !in it }
        return com.vitrinapos.data.PrinterQueues.lpQueue(name, desc, queues)
            ?: throw com.vitrinapos.print.PrinterException("La computadora no tiene una cola de impresión llamada \"$name\". Elige la impresora otra vez en Configuración → Impresora y ticket.")
    }

    private val lpAvailable: Boolean by lazy { listOf("/usr/bin/lp", "/usr/local/bin/lp", "/bin/lp").any { File(it).canExecute() } }

    /**
     * Imprime los bytes tal cual con "lp -d cola -o raw". El archivo se borra solo cuando lp terminó de entregarlo
     * (antes se borraba aunque lp siguiera mandándolo y el ticket salía cortado). Lanza [PrinterException] si no lo aceptó.
     */
    private fun printViaLp(queue: String, bytes: ByteArray) {
        val f = File.createTempFile("vitrina-ticket", ".bin")
        f.writeBytes(bytes)
        val p = ProcessBuilder("lp", "-d", queue, "-o", "raw", "-t", "Vitrina POS", f.absolutePath).redirectErrorStream(true).start()
        val said = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
            f.deleteOnExit()
            return
        }
        f.delete()
        if (p.exitValue() != 0) throw com.vitrinapos.print.PrinterException("La computadora no aceptó el ticket (${said.trim().take(160).ifBlank { "lp ${p.exitValue()}" }}).")
    }

    override fun writePdf(file: File, widthPt: Float, heightPt: Float, draw: (PdfCanvas) -> Unit) {
        file.parentFile?.mkdirs()
        PDDocument().use { doc ->
            val canvas = PdfBoxCanvas(doc, PDRectangle(widthPt, heightPt))
            try { draw(canvas) } finally { canvas.close() }
            doc.save(file)
        }
    }

    override fun writePng(image: ImageBitmap, file: File) {
        file.parentFile?.mkdirs()
        ImageIO.write(image.toAwtImage(), "png", file)
    }

    override fun openPdf(file: File): PdfPages? = runCatching { PdfBoxPages(file) }.getOrNull()

    /** En la computadora el PDF lo lee PDFBox (ya viene con la app): cualquier letra, con contraseña vacía. */
    override fun pdfText(bytes: ByteArray): com.vitrinapos.data.PdfText.Result = PdfBoxText.read(bytes)

    override suspend fun printPdf(file: File, title: String): String? = runCatching {
        kotlinx.coroutines.withContext(io) { org.apache.pdfbox.Loader.loadPDF(file) }.use { doc ->
            val job = java.awt.print.PrinterJob.getPrinterJob()
            job.jobName = title
            job.setPageable(org.apache.pdfbox.printing.PDFPageable(doc))
            val attrs = javax.print.attribute.HashPrintRequestAttributeSet()
            // El cuadro de impresión del sistema (la persona elige la impresora y las copias) se abre en el hilo de la
            // ventana y pegado a ella: así sale delante aunque la app esté en pantalla completa y no parece congelada.
            val chosen = kotlinx.coroutines.withContext(Dispatchers.Main) {
                attrs.add(javax.print.attribute.standard.DialogTypeSelection.NATIVE)
                dialogOwner()?.let { attrs.add(javax.print.attribute.standard.DialogOwner(it)) }
                job.printDialog(attrs)
            }
            // La impresión en sí va aparte, sin trabar la pantalla.
            if (chosen) kotlinx.coroutines.withContext(io) { job.print(attrs) }
        }
        null
    }.getOrElse {
        if (it is kotlinx.coroutines.CancellationException) throw it
        "No se pudo imprimir: ${it.message ?: "revisa la impresora"}"
    }

    /** La ventana de la app que está a la vista (para que los cuadros del sistema salgan delante de ella). */
    private fun dialogOwner(): java.awt.Window? =
        mainWindow?.takeIf { it.isShowing }
            ?: java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            ?: java.awt.Window.getWindows().firstOrNull { it.isShowing }

    // ---------- Báscula conectada a la caja (1.69): puertos serie / USB-serie ----------

    override suspend fun serialPorts(): List<PrinterDevice> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        runCatching {
            com.fazecast.jSerialComm.SerialPort.getCommPorts().map { p ->
                PrinterDevice(p.systemPortName, "${p.systemPortName} · ${p.portDescription.ifBlank { p.descriptivePortName }}", p.descriptivePortName)
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun openSerial(id: String, baud: Int, format: String): com.vitrinapos.data.LiveScale.Link =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val (data, parity, stop) = com.vitrinapos.data.LiveScale.format(format)
            val port = com.fazecast.jSerialComm.SerialPort.getCommPort(id)
            port.setComPortParameters(baud, data,
                if (stop == 2) com.fazecast.jSerialComm.SerialPort.TWO_STOP_BITS else com.fazecast.jSerialComm.SerialPort.ONE_STOP_BIT,
                when (parity) { 'E' -> com.fazecast.jSerialComm.SerialPort.EVEN_PARITY; 'O' -> com.fazecast.jSerialComm.SerialPort.ODD_PARITY; else -> com.fazecast.jSerialComm.SerialPort.NO_PARITY })
            port.setFlowControl(com.fazecast.jSerialComm.SerialPort.FLOW_CONTROL_DISABLED)
            if (!port.openPort()) throw IllegalStateException("No se pudo abrir $id. Revisa que la báscula esté conectada y que otro programa no esté usando ese puerto.")
            object : com.vitrinapos.data.LiveScale.Link {
                override fun write(bytes: ByteArray) { port.writeBytes(bytes, bytes.size) }
                override fun read(maxMs: Int): ByteArray {
                    port.setComPortTimeouts(com.fazecast.jSerialComm.SerialPort.TIMEOUT_READ_SEMI_BLOCKING, maxMs.coerceAtLeast(1), 0)
                    val buf = ByteArray(512)
                    val n = port.readBytes(buf, buf.size)
                    return if (n > 0) buf.copyOf(n) else ByteArray(0)
                }
                override fun close() { runCatching { port.closePort() } }
            }
        }

    // ---------- Báscula: USB directa (HID), USB-serie y Bluetooth (como puerto COM) ----------

    /** hidapi (con hid4java): se arranca la primera vez que se busca una báscula USB. */
    private val hid: org.hid4java.HidServices? by lazy {
        runCatching {
            val spec = org.hid4java.HidServicesSpecification().apply {
                setAutoStart(false); setAutoDataRead(false); setScanMode(org.hid4java.ScanMode.NO_SCAN)
            }
            org.hid4java.HidManager.getHidServices(spec)
        }.getOrNull()
    }

    /** Básculas USB directas: los equipos HID de la página de uso 0x8D ("báscula de punto de venta"). */
    private fun hidScales(): List<org.hid4java.HidDevice> = runCatching {
        val h = hid ?: return emptyList()
        h.scan()
        h.attachedHidDevices.filter { it.usagePage == 0x8D }
    }.getOrDefault(emptyList())

    private fun hidName(d: org.hid4java.HidDevice) = listOfNotNull(d.manufacturer?.trim()?.ifBlank { null }, d.product?.trim()?.ifBlank { null })
        .joinToString(" ").ifBlank { "Báscula USB" }

    override suspend fun scalePorts(link: String): List<PrinterDevice> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val serial = serialPorts()
        when (link) {
            com.vitrinapos.data.LiveScale.LINK_USB -> {
                val hids = hidScales().map { d ->
                    PrinterDevice(com.vitrinapos.data.LiveScale.HID_PREFIX + d.path, "${hidName(d)} · USB directo", "USB %04X:%04X".format(d.vendorId, d.productId))
                }
                // USB-serie: los puertos que dicen USB (CH340, Prolific, FTDI…); si ninguno lo dice, todos.
                val usb = serial.filter { it.name.contains("usb", true) || it.detail.contains("usb", true) || it.id.contains("usb", true) || it.id.contains("ACM") }
                hids + usb.ifEmpty { serial }.map { it.copy(name = it.name + " · USB-serie") }
            }
            // En la computadora la báscula Bluetooth emparejada sale como un puerto COM ("Serie estándar sobre Bluetooth").
            com.vitrinapos.data.LiveScale.LINK_BT -> serial.sortedByDescending { it.name.contains("bluetooth", true) || it.detail.contains("bluetooth", true) }
            else -> serial
        }
    }

    override suspend fun openScale(link: String, id: String, baud: Int, format: String): com.vitrinapos.data.LiveScale.Link {
        if (!com.vitrinapos.data.LiveScale.isHidPort(id)) return openSerial(id, baud, format)
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val path = id.removePrefix(com.vitrinapos.data.LiveScale.HID_PREFIX)
            val dev = hidScales().firstOrNull { it.path == path } ?: hidScales().firstOrNull()
                ?: throw IllegalStateException("No se ve la báscula USB. Revisa el cable y vuelve a conectarla.")
            if (!dev.isOpen && !dev.open()) throw IllegalStateException("No se pudo abrir la báscula USB. Cierra otro programa que la esté usando.")
            object : com.vitrinapos.data.LiveScale.Link {
                override fun write(bytes: ByteArray) {}
                override fun read(maxMs: Int): ByteArray {
                    val buf = ByteArray(64)
                    val n = dev.read(buf, maxMs.coerceAtLeast(1))
                    if (n < 0) throw java.io.IOException(dev.lastErrorMessage ?: "Se desconectó la báscula USB")
                    return if (n > 0) buf.copyOf(n) else ByteArray(0)
                }
                override fun close() { runCatching { dev.close() } }
            }
        }
    }

    override fun scanFeedback(ok: Boolean) {
        runCatching { Toolkit.getDefaultToolkit().beep() }
    }

    override fun shareFile(file: File, mime: String, title: String) {
        // En Windows no hay hoja de compartir: se abre la carpeta para adjuntar el archivo donde se quiera.
        runCatching { Desktop.getDesktop().open(file.parentFile) }
    }

    override fun downloadsDir(): File? {
        val home = File(System.getProperty("user.home") ?: return null)
        // En Windows y la Mac la carpeta se llama Downloads (el sistema la muestra como "Descargas"); en Linux puede ser Descargas.
        return listOf("Downloads", "Descargas").map { File(home, it) }.firstOrNull { it.isDirectory } ?: File(home, "Downloads").takeIf { it.mkdirs() || it.isDirectory }
    }

    override fun shareText(text: String, title: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    override fun openFile(file: File) {
        runCatching { Desktop.getDesktop().open(file) }
    }

    /** Llave de la app guardada en su carpeta privada (solo legible por el usuario de Windows o del sistema). */
    private val vaultKey: javax.crypto.SecretKey by lazy {
        val f = File(dataDir, ".vault.key")
        val bytes = if (f.exists() && f.length() == 32L) f.readBytes() else ByteArray(32).also {
            java.security.SecureRandom().nextBytes(it)
            f.writeBytes(it)
            runCatching { f.setReadable(false, false); f.setReadable(true, true); f.setWritable(false, false); f.setWritable(true, true) }
        }
        javax.crypto.spec.SecretKeySpec(bytes, "AES")
    }

    override fun protect(data: ByteArray): ByteArray {
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, vaultKey, javax.crypto.spec.GCMParameterSpec(128, iv))
        return iv + c.doFinal(data)
    }

    override fun unprotect(data: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, vaultKey, javax.crypto.spec.GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }

    private val os = System.getProperty("os.name").orEmpty().lowercase()

    override val updateExtension: String = when {
        os.startsWith("windows") -> "msi"
        // Hay un instalador para cada tipo de Mac: con chip de Apple (M1, M2…) y con procesador Intel.
        os.contains("mac") -> if (System.getProperty("os.arch").orEmpty().contains("aarch64")) MAC_APPLE else MAC_INTEL
        else -> ""
    }

    override val updateDir: File get() = File(dataDir, "actualizaciones")

    override fun installUpdate(file: File): String? = when (updateExtension) {
        "msi" -> installMsi(file)
        MAC_APPLE, MAC_INTEL -> {
            ProcessBuilder("open", file.absolutePath).start()
            "Arrastra Vitrina POS a la carpeta Aplicaciones (reemplázala) y vuelve a abrirla."
        }
        else -> { openFile(file.parentFile); "Abre el instalador que se descargó." }
    }

    /**
     * Abre el instalador de Windows. La instalación es para toda la computadora (como la primera vez): Windows pide
     * permiso de administrador. Solo se cierra la app cuando msiexec de verdad quedó abierto; si no arranca o termina
     * enseguida con error, la app sigue abierta y se dice por qué.
     */
    private fun installMsi(file: File): String? {
        msiProblem(file)?.let { return it }
        val log = File(file.parentFile, "instalacion.log")
        val process = try {
            ProcessBuilder("msiexec", "/i", file.absolutePath, "/l*v", log.absolutePath).start()
        } catch (e: Exception) {
            return "No se pudo abrir el instalador (${e.message ?: "error de Windows"}). La app sigue abierta."
        }
        // Si msiexec termina enseguida con un error, la app no se cierra.
        if (process.waitFor(1_500, java.util.concurrent.TimeUnit.MILLISECONDS) && process.exitValue() != 0) return msiError(process.exitValue())
        exitForUpdate()
        return null
    }

    /** Nunca se abre un archivo vacío o cortado: un .msi empieza con la firma de los archivos de Windows Installer. */
    private fun msiProblem(file: File): String? {
        val head = runCatching { file.inputStream().use { it.readNBytes(MSI_MAGIC.size) } }.getOrDefault(ByteArray(0))
        if (file.length() >= 64 * 1024 && head.contentEquals(MSI_MAGIC)) return null
        file.delete()
        return "El instalador descargado está incompleto o dañado. Toca Intentar de nuevo."
    }

    /**
     * El instalador ya está en marcha: se ocultan las ventanas, se guarda y se cierra la base en orden, y la app sale
     * para liberar sus archivos (el instalador los reemplaza).
     */
    private fun exitForUpdate() {
        Thread({
            runCatching { javax.swing.SwingUtilities.invokeAndWait { java.awt.Window.getWindows().forEach { it.isVisible = false } } }
            runCatching { beforeUpdateExit() }
            kotlin.system.exitProcess(0)
        }, "salir-para-actualizar").start()
    }

    // ---------- Actualizar sin pasos (ver AutoUpdate) ----------

    /** El ejecutable de la app instalada (lo pone el instalador; no existe si se corre desde el código). */
    private val installedExe: File? get() = System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { it.isFile }

    private val macBundle: File? get() = installedExe?.let(AutoUpdate::macBundle)

    override val updateAutoNote: String?
        get() = when {
            installedExe == null -> null
            updateExtension == "msi" -> "Al terminar de bajar, Vitrina POS se cierra, se instala y se vuelve a abrir sola."
            updateExtension == MAC_APPLE || updateExtension == MAC_INTEL -> macBundle?.takeIf(AutoUpdate::macCanReplace)?.let {
                "Al terminar de bajar, Vitrina POS se cierra, se reemplaza en Aplicaciones y se vuelve a abrir sola. No hay que arrastrar nada."
            }
            else -> null
        }

    override fun updateHandoff(file: File, version: String): UpdateHandoff? {
        val exe = installedExe ?: return null
        return when (updateExtension) {
            "msi" -> UpdateHandoff("Instalando… Windows te va a pedir permiso: toca Sí. La app se cierra y se abre sola en un momento.", false) {
                msiProblem(file) ?: runHelper(AutoUpdate.WINDOWS_SCRIPT, version, mapOf(
                    "VITRINA_MSI" to file.absolutePath, "VITRINA_DIR" to AutoUpdate.windowsInstallDir(exe), "VITRINA_EXE" to exe.absolutePath,
                ))
            }
            MAC_APPLE, MAC_INTEL -> {
                val bundle = macBundle ?: return null
                val base = mapOf("VITRINA_DMG" to file.absolutePath, "VITRINA_APP" to bundle.absolutePath, "VITRINA_NEW" to version)
                if (AutoUpdate.macCanReplace(bundle)) UpdateHandoff("Instalando… La app se cierra y se abre sola en un momento.", false) {
                    runHelper(AutoUpdate.MAC_SCRIPT, version, base + ("VITRINA_MODO" to "reemplazar"))
                } else UpdateHandoff(
                    "Esta Mac no deja reemplazarla sola. Al tocar Seguir, la app se cierra y se abre la ventana: arrastra Vitrina POS a " +
                        "Aplicaciones (reemplázala). Cuando termines, se abre sola.", true,
                ) {
                    runHelper(AutoUpdate.MAC_SCRIPT, version, base + ("VITRINA_MODO" to "esperar")) {
                        ProcessBuilder("open", file.absolutePath).start()
                    }
                }
            }
            else -> null
        }
    }

    /**
     * Arranca el script que termina la actualización (aparte de la app, sigue cuando ella se cierra), hace [also] y cierra
     * la app. Si algo falla antes de cerrar, la app sigue abierta y se dice por qué.
     */
    private fun runHelper(script: String, version: String, env: Map<String, String>, also: () -> Unit = {}): String? {
        val dir = updateDir
        return try {
            val file = AutoUpdate.writeScript(dir, script)
            AutoUpdate.mark(dir, version)
            val cmd = if (script.endsWith(".cmd")) listOf("cmd.exe", "/d", "/c", file.name) else listOf("/bin/bash", file.absolutePath)
            ProcessBuilder(cmd).directory(dir)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(File(dir, "script.log")))
                .apply {
                    environment().putAll(env)
                    environment()["VITRINA_PID"] = ProcessHandle.current().pid().toString()
                    environment()["VITRINA_RES"] = File(dir, AutoUpdate.RESULT).absolutePath
                    environment()["VITRINA_LOG"] = File(dir, AutoUpdate.LOG).absolutePath
                }
                .start()
            also()
            exitForUpdate()
            null
        } catch (e: Exception) {
            AutoUpdate.unmark(dir)
            "No se pudo empezar la instalación (${e.message ?: "error"}). La app sigue abierta."
        }
    }

    override fun takeUpdateOutcome(): UpdateOutcome? = runCatching { AutoUpdate.take(updateDir, com.vitrinapos.AppInfo.VERSION) }.getOrNull()

    private fun msiError(code: Int): String = when (code) {
        1602 -> "Se canceló la instalación. La app sigue abierta; puedes intentarlo de nuevo."
        1618 -> "Windows está instalando otra cosa. Espera a que termine y toca Intentar de nuevo."
        1625, 1643, 1925 -> "Windows no dio permiso para instalar. Hace falta una cuenta de administrador de la computadora."
        1619, 1620 -> "Windows no pudo abrir el instalador descargado. Toca Intentar de nuevo."
        else -> "El instalador terminó sin instalar (código $code). La app sigue abierta."
    }

    override fun openUrl(url: String): Boolean = runCatching { Desktop.getDesktop().browse(java.net.URI(url)) }.isSuccess

    /**
     * La pantalla para clientes en el segundo monitor: abre Edge o Chrome en modo aplicación, en ese monitor y a pantalla
     * completa (con su propio perfil, para que no se mezcle con el navegador de siempre). Sin esos navegadores, el de siempre.
     */
    override fun openOnSecondScreen(url: String): String? {
        val ge = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment() }.getOrNull()
        val main = runCatching { ge?.defaultScreenDevice }.getOrNull()
        val other = runCatching { ge?.screenDevices?.firstOrNull { it != main } }.getOrNull()
        val bounds = (other ?: main)?.defaultConfiguration?.bounds
        val browser = browserForScreen()
        if (browser == null) {
            if (!openUrl(url)) return "No se encontró un navegador para abrir la pantalla."
            return "Se abrió en el navegador: llévalo al otro monitor y pulsa F11 para verla completa."
        }
        val profile = File(dataDir, "pantalla-clientes").apply { mkdirs() }
        val args = mutableListOf(browser, "--user-data-dir=${profile.absolutePath}", "--no-first-run", "--no-default-browser-check",
            "--autoplay-policy=no-user-gesture-required")
        if (bounds != null) { args += "--window-position=${bounds.x},${bounds.y}"; args += "--window-size=${bounds.width},${bounds.height}" }
        args += "--start-fullscreen"
        args += "--app=$url"
        return runCatching { ProcessBuilder(args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.fold(
            { if (other == null) "Solo se ve un monitor: la pantalla se abrió en este. Conecta el segundo monitor y vuelve a tocar el botón." else null },
            { if (openUrl(url)) "Se abrió en el navegador: llévalo al otro monitor y pulsa F11 para verla completa." else "No se pudo abrir la pantalla." },
        )
    }

    private fun browserForScreen(): String? {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val env = System.getenv()
        val list = when {
            os.contains("win") -> listOfNotNull(env["ProgramFiles(x86)"], env["ProgramFiles"], env["LOCALAPPDATA"]).flatMap { base ->
                listOf("$base\\Microsoft\\Edge\\Application\\msedge.exe", "$base\\Google\\Chrome\\Application\\chrome.exe")
            }
            os.contains("mac") -> listOf("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome", "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
                "/Applications/Chromium.app/Contents/MacOS/Chromium")
            else -> listOf("/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser", "/usr/bin/microsoft-edge", "/snap/bin/chromium")
        }
        return list.firstOrNull { File(it).canExecute() }
    }
}

/** Hojas de un PDF con PDFBox para el visor (2.6). */
private class PdfBoxPages(file: File) : PdfPages {
    private val doc = org.apache.pdfbox.Loader.loadPDF(file)
    private val renderer = org.apache.pdfbox.rendering.PDFRenderer(doc)
    override val count: Int = doc.numberOfPages
    override fun size(page: Int): Pair<Float, Float> = doc.getPage(page).mediaBox.let { it.width to it.height }
    override fun render(page: Int, widthPx: Int): androidx.compose.ui.graphics.ImageBitmap = synchronized(this) {
        val scale = widthPx / size(page).first
        renderer.renderImage(page, scale, org.apache.pdfbox.rendering.ImageType.RGB).toComposeImageBitmap()
    }
    override fun close() = synchronized(this) { doc.close() }
}

/** PDF con PDFBox; convierte las coordenadas (PDFBox cuenta desde abajo). */
private class PdfBoxCanvas(private val doc: PDDocument, private val size: PDRectangle) : PdfCanvas {
    override val pageWidth = size.width
    override val pageHeight = size.height
    private val regular = PDType1Font(Standard14Fonts.FontName.HELVETICA)
    private val bold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
    private var stream: PDPageContentStream? = null
    private val images = HashMap<String, PDImageXObject?>()

    init { newPage() }

    override fun newPage() {
        stream?.close()
        val page = PDPage(size)
        doc.addPage(page)
        stream = PDPageContentStream(doc, page)
    }

    fun close() { stream?.close(); stream = null }

    private val s get() = stream!!
    private fun fy(y: Float) = pageHeight - y

    private fun setFill(color: Long) {
        s.setNonStrokingColor(((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f)
    }

    private fun setStroke(color: Long) {
        s.setStrokingColor(((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f)
    }

    /** Helvetica solo tiene los caracteres de Windows-1252; el resto se reemplaza. */
    private fun clean(text: String, font: PDType1Font): String = buildString {
        text.forEach { c ->
            val ok = runCatching { font.encode(c.toString()); true }.getOrDefault(false)
            // Los que tienen uno parecido en la fuente (el signo menos, comillas tipográficas…) se cambian por ese.
            append(if (ok) c else when (c) { '−', '‐', '‑' -> '-'; '\u2009', '\u202F', '\u00A0' -> ' '; else -> '?' })
        }
    }

    override fun text(x: Float, y: Float, text: String, size: Float, bold: Boolean, color: Long, align: PdfCanvas.TextAlign) {
        val font = if (bold) this.bold else regular
        val t = clean(text, font)
        val w = font.getStringWidth(t) / 1000f * size
        val px = when (align) { PdfCanvas.TextAlign.Left -> x; PdfCanvas.TextAlign.Right -> x - w; PdfCanvas.TextAlign.Center -> x - w / 2 }
        s.beginText()
        s.setFont(font, size)
        setFill(color)
        s.newLineAtOffset(px, fy(y))
        s.showText(t)
        s.endText()
    }

    override fun textWidth(text: String, size: Float, bold: Boolean): Float {
        val font = if (bold) this.bold else regular
        return font.getStringWidth(clean(text, font)) / 1000f * size
    }

    override fun rect(x: Float, y: Float, w: Float, h: Float, color: Long, radius: Float) {
        setFill(color)
        val bx = x
        val by = fy(y + h)
        val r = min(radius, min(w, h) / 2)
        if (r <= 0f) {
            s.addRect(bx, by, w, h)
        } else {
            val k = 0.5523f * r
            s.moveTo(bx + r, by)
            s.lineTo(bx + w - r, by)
            s.curveTo(bx + w - r + k, by, bx + w, by + r - k, bx + w, by + r)
            s.lineTo(bx + w, by + h - r)
            s.curveTo(bx + w, by + h - r + k, bx + w - r + k, by + h, bx + w - r, by + h)
            s.lineTo(bx + r, by + h)
            s.curveTo(bx + r - k, by + h, bx, by + h - r + k, bx, by + h - r)
            s.lineTo(bx, by + r)
            s.curveTo(bx, by + r - k, bx + r - k, by, bx + r, by)
            s.closePath()
        }
        s.fill()
    }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Long, width: Float) {
        setStroke(color)
        s.setLineWidth(width)
        s.moveTo(x1, fy(y1))
        s.lineTo(x2, fy(y2))
        s.stroke()
    }

    override fun image(file: File, x: Float, y: Float, w: Float, h: Float) {
        val img = images.getOrPut(file.path) {
            runCatching {
                // Reducir antes de incrustar para que el PDF pese poco.
                val src = ImageIO.read(file) ?: return@runCatching null
                val f = 300.0 / max(src.width, src.height)
                val alpha = src.colorModel.hasAlpha()
                val scaled = if (f < 1) {
                    val out = BufferedImage((src.width * f).roundToInt(), (src.height * f).roundToInt(), if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
                    out.createGraphics().apply {
                        setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                        drawImage(src, 0, 0, out.width, out.height, null); dispose()
                    }
                    out
                } else src
                // Con transparencia (un logo PNG) sin pérdida, para que el fondo no salga negro.
                if (alpha) org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, scaled)
                else JPEGFactory.createFromImage(doc, scaled, 0.85f)
            }.getOrNull()
        } ?: return
        // Ajustar sin deformar, centrado en la caja.
        val ratio = min(w / img.width, h / img.height)
        val dw = img.width * ratio
        val dh = img.height * ratio
        s.drawImage(img, x + (w - dw) / 2, fy(y + (h + dh) / 2), dw, dh)
    }
}

/** Final del nombre del instalador de Mac según el tipo de Mac (lo usa la búsqueda de actualizaciones). */
const val MAC_APPLE = "-Mac-Apple.dmg"
const val MAC_INTEL = "-Mac-Intel.dmg"

/** Firma con la que empieza todo archivo .msi (formato de Windows Installer). */
private val MSI_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
