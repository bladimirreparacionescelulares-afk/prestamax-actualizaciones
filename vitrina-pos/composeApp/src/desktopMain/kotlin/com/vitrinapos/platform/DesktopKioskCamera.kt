package com.vitrinapos.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * La cámara del ponchador en la computadora: la webcam (la primera que haya). Si no hay, o no abre, el ponchador lo dice
 * ("La cámara no está disponible") y, con la foto obligatoria, no anota sin el permiso de un administrador. El carnet con
 * QR se lee con la webcam o con un lector de códigos USB (ese llega como teclado, ver ScanWedge).
 */
private class DesktopKioskCamera : KioskCamera {
    override val status = MutableStateFlow(KioskCamera.Status.STARTING)
    override val problem = MutableStateFlow("")
    override val frame = MutableStateFlow<ImageBitmap?>(null)
    @Volatile override var preview: Boolean = false
    @Volatile private var latest: BufferedImage? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start(qr: Boolean, onQr: (String) -> Unit) {
        running = true
        thread = Thread({ loop(qr, onQr) }, "ponchador-camara").apply { isDaemon = true; start() }
    }

    fun stop() { running = false; thread?.interrupt(); thread = null }

    private fun unavailable(why: String) { problem.value = why; status.value = KioskCamera.Status.UNAVAILABLE }

    private fun loop(qr: Boolean, onQr: (String) -> Unit) {
        var cam: com.github.sarxos.webcam.Webcam? = null
        try {
            cam = com.github.sarxos.webcam.Webcam.getDefault(5_000)
            if (cam == null) { unavailable("No se encontró una cámara en esta computadora"); return }
            val sizes = cam.viewSizes.orEmpty()
            sizes.filter { it.width <= 800 }.maxByOrNull { it.width }?.let { cam.viewSize = it }
            if (!cam.open()) { unavailable("La cámara no abre (puede que otro programa la esté usando)"); return }
            status.value = KioskCamera.Status.READY
            var lastQr = 0L
            var lastText = ""
            while (running) {
                val img = cam.image ?: run { Thread.sleep(80); null } ?: continue
                latest = img
                if (preview) frame.value = mirror(scale(img, 480)).toComposeImageBitmap()
                val now = System.currentTimeMillis()
                if (qr && now - lastQr > 250) {
                    lastQr = now
                    decode(img)?.let { t -> if (t != lastText || now % 3_000 < 300) { lastText = t; onQr(t) } }
                }
                Thread.sleep(60)
            }
        } catch (e: InterruptedException) {
            return
        } catch (e: Throwable) {
            // La webcam no se pudo usar en este sistema (sin controlador, otro programa la tiene…).
            unavailable("La cámara no está disponible")
        } finally {
            runCatching { cam?.close() }
        }
    }

    private fun decode(img: BufferedImage): String? = runCatching {
        val w = img.width; val h = img.height
        val px = IntArray(w * h)
        img.getRGB(0, 0, w, h, px, 0, w)
        val bitmap = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(w, h, px)))
        com.google.zxing.qrcode.QRCodeReader().decode(bitmap, mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).text
    }.getOrNull()

    private fun scale(img: BufferedImage, side: Int): BufferedImage {
        val m = maxOf(img.width, img.height)
        if (m <= side) return img
        val f = side.toDouble() / m
        val out = BufferedImage((img.width * f).toInt().coerceAtLeast(1), (img.height * f).toInt().coerceAtLeast(1), BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(img, 0, 0, out.width, out.height, null); dispose()
        }
        return out
    }

    private fun mirror(img: BufferedImage): BufferedImage {
        val out = BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply { drawImage(img, img.width, 0, -img.width, img.height, null); dispose() }
        return out
    }

    override suspend fun capture(): ByteArray? = withContext(Dispatchers.IO) {
        val img = latest ?: return@withContext null
        runCatching { jpeg(scale(img, KioskCameras.PHOTO_SIDE)) }.getOrNull()
    }
}

/** JPEG con calidad 80 %. */
internal fun jpeg(img: BufferedImage): ByteArray {
    val rgb = if (img.type == BufferedImage.TYPE_INT_RGB) img else BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().apply { drawImage(img, 0, 0, null); dispose() } }
    val out = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpg").next()
    ImageIO.createImageOutputStream(out).use { ios ->
        writer.output = ios
        val p = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.8f }
        writer.write(null, IIOImage(rgb, null, null), p)
        writer.dispose()
    }
    return out.toByteArray()
}

@Composable
actual fun rememberPlatformKioskCamera(qr: Boolean, onQr: (String) -> Unit): KioskCamera {
    val cam = remember { DesktopKioskCamera() }
    val callback by rememberUpdatedState(onQr)
    DisposableEffect(qr) {
        cam.start(qr) { callback(it) }
        onDispose { cam.stop() }
    }
    return cam
}

/** La ventana pide pantalla completa mientras el ponchador está a la vista (la escucha main.kt). */
object DesktopKiosk {
    val full = MutableStateFlow(false)

    /**
     * La ventana pidió cerrarse (Alt+F4, la ✕): con el ponchador a la vista y "Pedir el PIN para cerrar" no se cierra y el
     * ponchador pide el PIN ([KioskExit]); si no, se cierra como siempre con [exit].
     */
    fun closeRequest(s: com.vitrinapos.data.AppSettings, exit: () -> Unit) {
        if (com.vitrinapos.data.Ponchador.closeNeedsPin(full.value, s)) KioskExit.asked.value = true else exit()
    }
}

@Composable
actual fun KioskWindowMode(lockTask: Boolean, onPinned: () -> Unit, onLeaveTry: () -> Unit) {
    DisposableEffect(Unit) {
        DesktopKiosk.full.value = true
        val awake = KeepAwake.start()
        onDispose { DesktopKiosk.full.value = false; awake() }
    }
}

/** Que Windows no apague la pantalla ni se suspenda mientras el ponchador está encendido. */
private object KeepAwake {
    fun start(): () -> Unit {
        if (!System.getProperty("os.name").orEmpty().lowercase().contains("win")) return {}
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = Thread({
            runCatching {
                val k = com.sun.jna.platform.win32.Kernel32.INSTANCE
                // ES_CONTINUOUS | ES_SYSTEM_REQUIRED | ES_DISPLAY_REQUIRED (vale mientras este hilo siga vivo).
                k.SetThreadExecutionState(0x80000000.toInt() or 0x00000001 or 0x00000002)
                while (on.get()) Thread.sleep(30_000)
                k.SetThreadExecutionState(0x80000000.toInt())
            }
        }, "ponchador-despierto").apply { isDaemon = true; start() }
        return { on.set(false); t.interrupt() }
    }
}
