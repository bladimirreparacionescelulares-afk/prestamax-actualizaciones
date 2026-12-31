package com.vitrinapos.platform

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.vitrinapos.db.VitrinaDb
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class AndroidPlatform(private val context: Context) : Platform {
    override val isDesktop = false
    override val systemConfirmsCopy = android.os.Build.VERSION.SDK_INT >= 33

    override fun hasHardwareKeyboard(): Boolean = context.resources.configuration.let {
        it.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY && it.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO
    }
    override val platformName = "Android"
    override val defaultDeviceName: String = listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
        .filter { !it.isNullOrBlank() }.joinToString(" ").replaceFirstChar { it.uppercase() }.ifBlank { "Celular" }

    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null

    override fun setNetworkActive(active: Boolean) {
        runCatching {
            if (active && multicastLock == null) {
                val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                multicastLock = wifi.createMulticastLock("vitrina").apply { setReferenceCounted(false); acquire() }
            } else if (!active) {
                multicastLock?.release(); multicastLock = null
            }
        }
    }

    override val io: CoroutineDispatcher = Dispatchers.IO
    override val dataDir: File = context.filesDir
    override val databaseFile: File get() = context.getDatabasePath(DB_NAME)

    override fun createDriver(): SqlDriver = AndroidSqliteDriver(VitrinaDb.Schema, context, DB_NAME)

    override val guardsAppVersion = true

    /** Solo lectura: no pone al día nada (Android, al abrir con el esquema, fallaría con una base más nueva). */
    override fun peekDatabase(file: File): com.vitrinapos.data.DbPeek? {
        if (!file.isFile || file.length() == 0L) return null
        return runCatching {
            android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
                val max = runCatching {
                    db.rawQuery("SELECT content FROM meta WHERE key = ?", arrayOf(com.vitrinapos.data.DataGuard.MAX)).use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull()
                com.vitrinapos.data.DbPeek(db.version.toLong(), max)
            }
        }.getOrElse { com.vitrinapos.data.DataGuard.headerUserVersion(file)?.let { com.vitrinapos.data.DbPeek(it, null) } }
    }

    override fun decodeImage(file: File, maxSide: Int): ImageBitmap? = runCatching {
        decodeSampled(file, maxSide)?.asImageBitmap()
    }.getOrNull()

    private fun decodeSampled(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    override fun saveCompressedJpeg(src: File, dest: File, maxSide: Int, quality: Int): Boolean = runCatching {
        var bmp = decodeSampled(src, maxSide) ?: return false
        // Corregir la orientación de las fotos de la cámara.
        val rotation = runCatching {
            when (ExifInterface(src.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val longest = max(bmp.width, bmp.height)
        val scale = if (longest > maxSide) maxSide.toFloat() / longest else 1f
        if (rotation != 0f || scale != 1f) {
            val m = Matrix().apply { postScale(scale, scale); postRotate(rotation) }
            val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (out != bmp) bmp.recycle()
            bmp = out
        }
        dest.parentFile?.mkdirs()
        dest.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        bmp.recycle()
        true
    }.getOrDefault(false)

    // ---------- Impresora Bluetooth ----------

    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    @SuppressLint("MissingPermission")
    override suspend fun listPrinters(link: String): List<PrinterDevice> {
        if (link == com.vitrinapos.data.PrinterLink.USB) return kotlinx.coroutines.withContext(Dispatchers.IO) { usbPrinters() }
        if (link != com.vitrinapos.data.PrinterLink.BT) return emptyList()
        val a = adapter ?: error("Este teléfono no tiene Bluetooth")
        if (!a.isEnabled) error("Enciende el Bluetooth del teléfono")
        return a.bondedDevices.orEmpty()
            .sortedByDescending { isLikelyPrinter(it) }
            .map { PrinterDevice(it.address, it.name ?: it.address, "Bluetooth · ${it.address}") }
    }

    @SuppressLint("MissingPermission")
    private fun isLikelyPrinter(d: BluetoothDevice): Boolean =
        d.bluetoothClass?.majorDeviceClass == 0x0600 || (d.name ?: "").contains(Regex("(?i)print|pos|pt-|xp|mtp|rpp|thermal"))

    @SuppressLint("MissingPermission")
    override suspend fun printRaw(printer: PrinterDevice, bytes: ByteArray) {
        if (printer.id.startsWith(com.vitrinapos.data.PrinterLink.USB_PREFIX)) return printUsb(printer, bytes)
        val a = adapter ?: error("Este teléfono no tiene Bluetooth")
        if (!a.isEnabled) error("Enciende el Bluetooth")
        val device = a.getRemoteDevice(printer.id)
        runCatching { a.cancelDiscovery() }
        var socket: BluetoothSocket? = null
        try {
            socket = runCatching {
                device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
            }.getOrElse {
                // Algunas impresoras económicas solo responden en el canal 1.
                @Suppress("DiscouragedPrivateApi")
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                (m.invoke(device, 1) as BluetoothSocket).also { it.connect() }
            }
            val out = socket.outputStream
            // De a 512 bytes sin copiar byte por byte (un ticket con logo pesa decenas de KB).
            var from = 0
            while (from < bytes.size) {
                val to = min(from + 512, bytes.size)
                out.write(bytes, from, to - from)
                out.flush()
                from = to
                delay(20)
            }
            delay(600) // dejar que la impresora reciba todo antes de cerrar
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Se canceló (por ejemplo, se salió de la pantalla): no es un error de la impresora.
            throw e
        } catch (e: Exception) {
            error("No se pudo conectar con ${printer.name}. ¿Está encendida y cerca?")
        } finally {
            runCatching { socket?.close() }
        }
    }

    // ---------- Impresora USB (tabletas de punto de venta y celulares con cable OTG) ----------

    /** Dónde escribirle a un equipo USB que es impresora: su interfaz y la salida de datos. Null si no es impresora. */
    private fun usbPrinterTarget(dev: android.hardware.usb.UsbDevice): Pair<android.hardware.usb.UsbInterface, android.hardware.usb.UsbEndpoint>? {
        for (i in 0 until dev.interfaceCount) {
            val itf = dev.getInterface(i)
            val out = (0 until itf.endpointCount).map { itf.getEndpoint(it) }.firstOrNull {
                it.direction == android.hardware.usb.UsbConstants.USB_DIR_OUT && it.type == android.hardware.usb.UsbConstants.USB_ENDPOINT_XFER_BULK
            } ?: continue
            if (com.vitrinapos.data.PrinterLink.isPrinterInterface(dev.vendorId, itf.interfaceClass, true)) return itf to out
        }
        return null
    }

    private fun usbPrinters(): List<PrinterDevice> = runCatching {
        usb.deviceList.values.filter { usbPrinterTarget(it) != null }.map { d ->
            val name = listOfNotNull(d.manufacturerName?.trim()?.ifBlank { null }, d.productName?.trim()?.ifBlank { null })
                .distinct().joinToString(" ").ifBlank { "Impresora USB" }
            PrinterDevice(com.vitrinapos.data.PrinterLink.usbId(d.vendorId, d.productId), "$name · USB", "USB · %04X:%04X".format(d.vendorId, d.productId))
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    /** Imprime por USB: pide permiso la primera vez (Android pregunta "¿Permitir…?") y manda los bytes en pedazos. */
    private suspend fun printUsb(printer: PrinterDevice, bytes: ByteArray) {
        val (vid, pid) = com.vitrinapos.data.PrinterLink.parseUsb(printer.id) ?: error("Esa impresora no es USB.")
        val dev = usb.deviceList.values.firstOrNull { it.vendorId == vid && it.productId == pid && usbPrinterTarget(it) != null }
            ?: throw com.vitrinapos.print.PrinterOffException("No encuentro la impresora. Revisa que esté encendida y con el cable puesto (en un celular, con el cable OTG).")
        if (!usb.hasPermission(dev) && !askUsb(dev))
            throw com.vitrinapos.print.PrinterException("Android no dio permiso para usar la impresora USB. Vuelve a probar y toca Aceptar.")
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val (itf, ep) = usbPrinterTarget(dev) ?: throw com.vitrinapos.print.PrinterException("Ese equipo USB no recibe tickets.")
            val conn = usb.openDevice(dev) ?: throw com.vitrinapos.print.PrinterException("No se pudo abrir la impresora USB. Desconéctala, vuelve a conectarla y prueba otra vez.")
            try {
                if (!conn.claimInterface(itf, true)) throw com.vitrinapos.print.PrinterException("Otra app está usando la impresora USB. Ciérrala y vuelve a probar.")
                var from = 0
                while (from < bytes.size) {
                    val n = min(4096, bytes.size - from)
                    val chunk = bytes.copyOfRange(from, from + n)
                    val sent = conn.bulkTransfer(ep, chunk, n, 10_000)
                    if (sent < 0) throw com.vitrinapos.print.PrinterException("La impresora USB dejó de recibir el ticket. Revisa que tenga papel y la tapa bien cerrada.")
                    from += sent.coerceAtLeast(1)
                }
                runCatching { conn.releaseInterface(itf) }
            } finally {
                conn.close()
            }
        }
    }

    // ---------- PDF ----------

    override fun writePdf(file: File, widthPt: Float, heightPt: Float, draw: (PdfCanvas) -> Unit) {
        file.parentFile?.mkdirs()
        val doc = PdfDocument()
        val canvas = AndroidPdfCanvas(doc, widthPt, heightPt)
        try {
            draw(canvas)
            canvas.finish()
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    // ---------- Compartir ----------

    private fun uriFor(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    private val tone by lazy { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }

    // ---------- Báscula conectada a la caja (1.69): USB con cable OTG ----------

    private val usb get() = context.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager

    override suspend fun serialPorts(): List<PrinterDevice> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        runCatching {
            com.hoho.android.usbserial.driver.UsbSerialProber.getDefaultProber().findAllDrivers(usb).map { d ->
                val dev = d.device
                val name = dev.productName?.takeIf { it.isNotBlank() } ?: d.javaClass.simpleName.removeSuffix("SerialDriver").removeSuffix("Driver")
                PrinterDevice(dev.deviceName, "$name USB-Serial", "USB %04X:%04X".format(dev.vendorId, dev.productId))
            }
        }.getOrDefault(emptyList())
    }

    /** Pide permiso para usar el USB (Android muestra "¿Permitir que Vitrina POS acceda…?"). */
    private suspend fun askUsb(device: android.hardware.usb.UsbDevice): Boolean = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val action = context.packageName + ".USB_PERMISSION"
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action != action) return
                runCatching { context.unregisterReceiver(this) }
                if (cont.isActive) cont.resumeWith(Result.success(i.getBooleanExtra(android.hardware.usb.UsbManager.EXTRA_PERMISSION_GRANTED, false)))
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver, android.content.IntentFilter(action), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        val flags = if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0
        val pi = android.app.PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
        usb.requestPermission(device, pi)
        cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
    }

    override suspend fun openSerial(id: String, baud: Int, format: String): com.vitrinapos.data.LiveScale.Link {
        val drivers = kotlinx.coroutines.withContext(Dispatchers.IO) { com.hoho.android.usbserial.driver.UsbSerialProber.getDefaultProber().findAllDrivers(usb) }
        val driver = drivers.firstOrNull { it.device.deviceName == id } ?: drivers.firstOrNull()
            ?: throw IllegalStateException("No se ve ninguna báscula por USB. Conéctala con el cable OTG.")
        if (!usb.hasPermission(driver.device) && !askUsb(driver.device)) throw IllegalStateException("Android no dio permiso para usar la báscula. Vuelve a intentarlo y toca Aceptar.")
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val conn = usb.openDevice(driver.device) ?: throw IllegalStateException("No se pudo abrir la báscula por USB.")
            val port = driver.ports.first()
            val (data, parity, stop) = com.vitrinapos.data.LiveScale.format(format)
            try {
                port.open(conn)
                port.setParameters(baud, data,
                    if (stop == 2) com.hoho.android.usbserial.driver.UsbSerialPort.STOPBITS_2 else com.hoho.android.usbserial.driver.UsbSerialPort.STOPBITS_1,
                    when (parity) { 'E' -> com.hoho.android.usbserial.driver.UsbSerialPort.PARITY_EVEN; 'O' -> com.hoho.android.usbserial.driver.UsbSerialPort.PARITY_ODD; else -> com.hoho.android.usbserial.driver.UsbSerialPort.PARITY_NONE })
                runCatching { port.dtr = true; port.rts = true }
            } catch (e: Exception) {
                runCatching { port.close() }
                throw IllegalStateException("No se pudo abrir la báscula por USB: ${e.message}")
            }
            object : com.vitrinapos.data.LiveScale.Link {
                override fun write(bytes: ByteArray) { port.write(bytes, 500) }
                override fun read(maxMs: Int): ByteArray {
                    val buf = ByteArray(512)
                    val n = runCatching { port.read(buf, maxMs.coerceAtLeast(1)) }.getOrDefault(0)
                    return if (n > 0) buf.copyOf(n) else ByteArray(0)
                }
                override fun close() { runCatching { port.close() } }
            }
        }
    }

    // ---------- Báscula: USB directa (HID) y Bluetooth (SPP, como puerto serie) ----------

    /** Interfaz HID de un equipo USB que puede ser una báscula (no teclado ni ratón de arranque). */
    private fun hidInterface(dev: android.hardware.usb.UsbDevice): android.hardware.usb.UsbInterface? =
        (0 until dev.interfaceCount).map { dev.getInterface(it) }.firstOrNull { i ->
            i.interfaceClass == android.hardware.usb.UsbConstants.USB_CLASS_HID && i.interfaceProtocol == 0 &&
                (0 until i.endpointCount).any { e -> i.getEndpoint(e).direction == android.hardware.usb.UsbConstants.USB_DIR_IN }
        }

    @SuppressLint("MissingPermission")
    override suspend fun scalePorts(link: String): List<PrinterDevice> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        when (link) {
            com.vitrinapos.data.LiveScale.LINK_BT -> runCatching {
                val a = adapter ?: return@runCatching emptyList()
                if (!a.isEnabled) return@runCatching emptyList()
                a.bondedDevices.orEmpty().filter { !isLikelyPrinter(it) }.map {
                    PrinterDevice(com.vitrinapos.data.LiveScale.BT_PREFIX + it.address, it.name ?: it.address, "Bluetooth · ${it.address}")
                }
            }.getOrDefault(emptyList())
            com.vitrinapos.data.LiveScale.LINK_USB -> {
                val serial = serialPorts()
                val hids = runCatching {
                    usb.deviceList.values.filter { d -> serial.none { it.id == d.deviceName } && hidInterface(d) != null }.map { d ->
                        val name = d.productName?.takeIf { it.isNotBlank() } ?: "Báscula USB"
                        PrinterDevice(com.vitrinapos.data.LiveScale.HID_PREFIX + d.deviceName, "$name · USB directo", "USB %04X:%04X".format(d.vendorId, d.productId))
                    }
                }.getOrDefault(emptyList())
                hids + serial
            }
            else -> serialPorts()
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun openScale(link: String, id: String, baud: Int, format: String): com.vitrinapos.data.LiveScale.Link {
        if (id.startsWith(com.vitrinapos.data.LiveScale.BT_PREFIX)) return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val a = adapter ?: throw IllegalStateException("Este equipo no tiene Bluetooth.")
            if (!a.isEnabled) throw IllegalStateException("Enciende el Bluetooth del equipo.")
            val device = a.getRemoteDevice(id.removePrefix(com.vitrinapos.data.LiveScale.BT_PREFIX))
            runCatching { a.cancelDiscovery() }
            val socket = runCatching { device.createRfcommSocketToServiceRecord(SPP).also { it.connect() } }.getOrElse {
                runCatching {
                    @Suppress("DiscouragedPrivateApi")
                    val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    (m.invoke(device, 1) as BluetoothSocket).also { it.connect() }
                }.getOrElse { throw IllegalStateException("No se pudo conectar con la báscula por Bluetooth. Revisa que esté encendida y emparejada.") }
            }
            val input = socket.inputStream
            val output = socket.outputStream
            object : com.vitrinapos.data.LiveScale.Link {
                override fun write(bytes: ByteArray) { if (bytes.isNotEmpty()) { output.write(bytes); output.flush() } }
                override fun read(maxMs: Int): ByteArray {
                    // El Bluetooth no tiene tiempo límite al leer: se espera a que haya algo.
                    val end = System.currentTimeMillis() + maxMs.coerceAtLeast(1)
                    while (input.available() == 0 && System.currentTimeMillis() < end) Thread.sleep(10)
                    val n = input.available().coerceAtMost(512)
                    if (n <= 0) return ByteArray(0)
                    val buf = ByteArray(n)
                    val got = input.read(buf)
                    return if (got > 0) buf.copyOf(got) else ByteArray(0)
                }
                override fun close() { runCatching { socket.close() } }
            }
        }
        if (!id.startsWith(com.vitrinapos.data.LiveScale.HID_PREFIX)) return openSerial(id, baud, format)
        val name = id.removePrefix(com.vitrinapos.data.LiveScale.HID_PREFIX)
        val dev = usb.deviceList.values.firstOrNull { it.deviceName == name }
            ?: usb.deviceList.values.firstOrNull { hidInterface(it) != null }
            ?: throw IllegalStateException("No se ve la báscula USB. Conéctala con el cable OTG.")
        if (!usb.hasPermission(dev) && !askUsb(dev)) throw IllegalStateException("Android no dio permiso para usar la báscula. Vuelve a intentarlo y toca Aceptar.")
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val itf = hidInterface(dev) ?: throw IllegalStateException("Ese equipo USB no es una báscula.")
            val ep = (0 until itf.endpointCount).map { itf.getEndpoint(it) }.first { it.direction == android.hardware.usb.UsbConstants.USB_DIR_IN }
            val conn = usb.openDevice(dev) ?: throw IllegalStateException("No se pudo abrir la báscula por USB.")
            if (!conn.claimInterface(itf, true)) { conn.close(); throw IllegalStateException("No se pudo usar la báscula por USB.") }
            object : com.vitrinapos.data.LiveScale.Link {
                override fun write(bytes: ByteArray) {}
                override fun read(maxMs: Int): ByteArray {
                    val buf = ByteArray(ep.maxPacketSize.coerceAtLeast(8))
                    val n = conn.bulkTransfer(ep, buf, buf.size, maxMs.coerceAtLeast(1))
                    return if (n > 0) buf.copyOf(n) else ByteArray(0)
                }
                override fun close() { runCatching { conn.releaseInterface(itf) }; runCatching { conn.close() } }
            }
        }
    }

    override fun scanFeedback(ok: Boolean) {
        runCatching { tone?.startTone(if (ok) android.media.ToneGenerator.TONE_PROP_BEEP else android.media.ToneGenerator.TONE_PROP_NACK, 120) }
        runCatching {
            val v = context.getSystemService(android.os.Vibrator::class.java)
            v?.vibrate(android.os.VibrationEffect.createOneShot(if (ok) 40 else 160, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun writePng(image: ImageBitmap, file: File) {
        file.parentFile?.mkdirs()
        file.outputStream().use { image.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    override fun openPdf(file: File): PdfPages? = runCatching { AndroidPdfPages(file) }.getOrNull()

    override suspend fun printPdf(file: File, title: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        runCatching {
            val pm = context.getSystemService(Context.PRINT_SERVICE) as android.print.PrintManager
            pm.print(title, object : android.print.PrintDocumentAdapter() {
                override fun onLayout(
                    old: android.print.PrintAttributes?, new: android.print.PrintAttributes?, cancel: android.os.CancellationSignal?,
                    callback: LayoutResultCallback, extras: android.os.Bundle?,
                ) {
                    if (cancel?.isCanceled == true) { callback.onLayoutCancelled(); return }
                    callback.onLayoutFinished(
                        android.print.PrintDocumentInfo.Builder(file.name).setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true,
                    )
                }

                override fun onWrite(
                    pages: Array<out android.print.PageRange>?, dest: android.os.ParcelFileDescriptor, cancel: android.os.CancellationSignal?,
                    callback: WriteResultCallback,
                ) {
                    runCatching {
                        file.inputStream().use { i -> java.io.FileOutputStream(dest.fileDescriptor).use { o -> i.copyTo(o) } }
                    }.onSuccess { callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES)) }
                        .onFailure { callback.onWriteFailed(it.message) }
                }
            }, null)
            null
        }.getOrElse { "No se pudo imprimir: ${it.message ?: "revisa la impresora"}" }
    }

    override fun shareFile(file: File, mime: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uriFor(file))
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun shareText(text: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override val extraKeyStoreProvider: java.security.Provider by lazy { org.bouncycastle.jce.provider.BouncyCastleProvider() }

    private fun vaultKey(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("vitrina-vault", null) as? javax.crypto.SecretKey)?.let { return it }
        val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                "vitrina-vault", android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build(),
        )
        return gen.generateKey()
    }

    override fun protect(data: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, vaultKey())
        return c.iv + c.doFinal(data)
    }

    override fun unprotect(data: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, vaultKey(), javax.crypto.spec.GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }

    override fun openUrl(url: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    override fun openSecuritySettings(): Boolean = listOf(android.provider.Settings.ACTION_SECURITY_SETTINGS, android.provider.Settings.ACTION_SETTINGS).any { action ->
        runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    override val updateExtension = "apk"

    override val updateDir: File get() = File(context.cacheDir, "actualizaciones")

    override fun installUpdate(file: File): String? {
        // Android pide permitir, una sola vez, que Vitrina POS instale aplicaciones.
        if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(
                    Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return "Activa \"Permitir de esta fuente\" para Vitrina POS, vuelve y toca Actualizar otra vez."
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriFor(file), "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(view); null }.getOrElse { "No se pudo abrir el instalador: ${it.message}" }
    }

    override fun openFile(file: File) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriFor(file), if (file.extension == "pdf") "application/pdf" else "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(view) }
    }

    companion object {
        const val DB_NAME = "vitrina.db"
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

/** Hojas de un PDF con el PdfRenderer de Android para el visor (2.6). Solo se puede abrir una hoja a la vez. */
private class AndroidPdfPages(file: File) : PdfPages {
    private val fd = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = android.graphics.pdf.PdfRenderer(fd)
    override val count: Int = renderer.pageCount
    private val sizes = List(count) { i -> renderer.openPage(i).use { it.width.toFloat() to it.height.toFloat() } }
    override fun size(page: Int) = sizes[page]
    override fun render(page: Int, widthPx: Int): ImageBitmap = synchronized(this) {
        val (w, h) = sizes[page]
        val bmp = android.graphics.Bitmap.createBitmap(widthPx, (widthPx * h / w).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.WHITE)
        renderer.openPage(page).use { it.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        bmp.asImageBitmap()
    }
    override fun close() = synchronized(this) { renderer.close(); fd.close() }
}

/** PDF con el PdfDocument de Android (A4 = 595 x 842 puntos). */
private class AndroidPdfCanvas(private val doc: PdfDocument, override val pageWidth: Float, override val pageHeight: Float) : PdfCanvas {
    private var pageNumber = 0
    private var page: PdfDocument.Page? = null
    private val canvas: Canvas get() = page!!.canvas
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val images = HashMap<String, Bitmap?>()

    init { newPage() }

    override fun newPage() {
        page?.let { doc.finishPage(it) }
        pageNumber++
        page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth.roundToInt(), pageHeight.roundToInt(), pageNumber).create())
    }

    fun finish() {
        page?.let { doc.finishPage(it) }
        page = null
        images.values.forEach { it?.recycle() }
    }

    private fun font(size: Float, bold: Boolean) = textPaint.apply {
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    override fun text(x: Float, y: Float, text: String, size: Float, bold: Boolean, color: Long, align: PdfCanvas.TextAlign) {
        val p = font(size, bold)
        p.color = color.toInt()
        val w = p.measureText(text)
        val px = when (align) { PdfCanvas.TextAlign.Left -> x; PdfCanvas.TextAlign.Right -> x - w; PdfCanvas.TextAlign.Center -> x - w / 2 }
        canvas.drawText(text, px, y, p)
    }

    override fun textWidth(text: String, size: Float, bold: Boolean): Float = font(size, bold).measureText(text)

    override fun rect(x: Float, y: Float, w: Float, h: Float, color: Long, radius: Float) {
        fill.color = color.toInt()
        if (radius > 0) canvas.drawRoundRect(RectF(x, y, x + w, y + h), radius, radius, fill)
        else canvas.drawRect(x, y, x + w, y + h, fill)
    }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Long, width: Float) {
        stroke.color = color.toInt()
        stroke.strokeWidth = width
        canvas.drawLine(x1, y1, x2, y2, stroke)
    }

    override fun image(file: File, x: Float, y: Float, w: Float, h: Float) {
        val bmp = images.getOrPut(file.path) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 300) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        } ?: return
        val ratio = min(w / bmp.width, h / bmp.height)
        val dw = bmp.width * ratio
        val dh = bmp.height * ratio
        val left = x + (w - dw) / 2
        val top = y + (h - dh) / 2
        canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    @Suppress("unused")
    private fun Float.px() = roundToInt()
}
