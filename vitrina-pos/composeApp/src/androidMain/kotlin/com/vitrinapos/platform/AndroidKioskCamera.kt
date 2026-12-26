package com.vitrinapos.platform

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.cancel
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * La cámara del ponchador en Android: la de adelante (o la de atrás si no hay), con CameraX. Un solo análisis de imágenes
 * hace todo: lee los QR (ML Kit), arma la vista en vivo (como un espejo, solo mientras se pide) y toma la foto.
 */
private class AndroidKioskCamera : KioskCamera {
    override val status = MutableStateFlow(KioskCamera.Status.STARTING)
    override val problem = MutableStateFlow("")
    override val frame = MutableStateFlow<ImageBitmap?>(null)
    @Volatile override var preview: Boolean = false
    @Volatile var front = true
    @Volatile private var lastPreview = 0L
    @Volatile private var lastQr = 0L
    @Volatile private var pending: CompletableDeferred<ByteArray?>? = null

    fun unavailable(why: String) { problem.value = why; status.value = KioskCamera.Status.UNAVAILABLE }

    /** Lo de cada imagen: la foto pedida, la vista en vivo y (unas 4 veces por segundo) el QR. */
    fun analyze(proxy: ImageProxy, qr: Boolean, scan: (Bitmap, Int) -> Unit) {
        if (status.value != KioskCamera.Status.READY) status.value = KioskCamera.Status.READY
        val now = System.currentTimeMillis()
        val wantPhoto = pending != null
        val wantPreview = preview && now - lastPreview > 70
        val wantQr = qr && now - lastQr > 250
        val rot = proxy.imageInfo.rotationDegrees
        // La imagen se copia y la cámara sigue enseguida.
        val raw = if (wantPhoto || wantPreview || wantQr) runCatching { proxy.toBitmap() }.getOrNull() else null
        proxy.close()
        if (raw == null) return
        if (wantPhoto || wantPreview) {
            val upright = runCatching { rotate(raw, rot) }.getOrNull()
            if (upright != null) {
                pending?.let { p ->
                    pending = null
                    p.complete(runCatching { jpeg(upright) }.getOrNull())
                }
                if (wantPreview) {
                    lastPreview = now
                    frame.value = mirror(scaleDown(upright, 480)).asImageBitmap()
                }
            }
        }
        if (wantQr) { lastQr = now; scan(raw, rot) }
    }

    private fun rotate(b: Bitmap, deg: Int): Bitmap = if (deg == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    private fun mirror(b: Bitmap): Bitmap = if (!front) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { preScale(-1f, 1f) }, true)
    private fun scaleDown(b: Bitmap, side: Int): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= side) return b
        val f = side.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }
    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { scaleDown(b, KioskCameras.PHOTO_SIDE).compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()

    override suspend fun capture(): ByteArray? {
        if (status.value != KioskCamera.Status.READY) return null
        val d = CompletableDeferred<ByteArray?>()
        pending = d
        return withTimeoutOrNull(3_000) { d.await() }.also { if (pending === d) pending = null }
    }
}

@Composable
actual fun rememberPlatformKioskCamera(qr: Boolean, onQr: (String) -> Unit): KioskCamera {
    val context = LocalContext.current
    val cam = remember { AndroidKioskCamera() }
    val callback by rememberUpdatedState(onQr)
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) cam.unavailable("No hay permiso para usar la cámara")
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    if (granted) DisposableEffect(qr) {
        val executor = Executors.newSingleThreadExecutor()
        val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        val main = Handler(Looper.getMainLooper())
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: run { cam.unavailable("La cámara no está disponible"); return@addListener }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(executor) { proxy ->
                cam.analyze(proxy, qr) { bitmap, rotation ->
                    scanner.process(InputImage.fromBitmap(bitmap, rotation))
                        .addOnSuccessListener { codes -> codes.firstNotNullOfOrNull { it.rawValue?.trim()?.takeIf { v -> v.isNotEmpty() } }?.let { v -> main.post { callback(v) } } }
                }
            }
            val front = runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
            val back = runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
            if (!front && !back) { cam.unavailable("Este equipo no tiene cámara"); return@addListener }
            cam.front = front
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(context as LifecycleOwner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, analysis)
            }.onFailure { cam.unavailable("La cámara no está disponible") }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            scanner.close()
            executor.shutdown()
        }
    }
    return cam
}

/**
 * El ponchador fijado en la pantalla (screen pinning). MainActivity avisa aquí cuando alguien se va a otra app o al inicio
 * (onUserLeaveHint): con la app fijada Android no deja irse (muestra su propio aviso) y eso no llega.
 */
object AndroidKiosk {
    /** Cambia cada vez que la persona sale de la app (la casita o las apps recientes). */
    val leaves = MutableStateFlow(0)

    fun pinned(activity: android.app.Activity): Boolean = runCatching {
        val am = activity.getSystemService(android.app.ActivityManager::class.java)
        am.lockTaskModeState != android.app.ActivityManager.LOCK_TASK_MODE_NONE
    }.getOrDefault(false)
}

@Composable
actual fun KioskWindowMode(lockTask: Boolean, onPinned: () -> Unit, onLeaveTry: () -> Unit) {
    val context = LocalContext.current
    val pinnedNow by rememberUpdatedState(onPinned)
    val leftNow by rememberUpdatedState(onLeaveTry)
    DisposableEffect(context, lockTask) {
        var c: android.content.Context? = context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val activity = c as? android.app.Activity
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        // "Fijar la app en la pantalla": se fija al encender el ponchador, al abrir la app ya en el ponchador y al volver
        // a ella (si alguien la soltó o no estaba fijada). Se avisa cuando Android ya la fijó (puede preguntar antes).
        val main = Handler(Looper.getMainLooper())
        var checks = 0
        val watch = object : Runnable {
            override fun run() {
                if (activity == null) return
                if (AndroidKiosk.pinned(activity)) { pinnedNow(); return }
                if (++checks < 30) main.postDelayed(this, 500)
            }
        }
        fun pin() {
            if (!lockTask || activity == null || AndroidKiosk.pinned(activity)) return
            runCatching { activity.startLockTask() }.onSuccess { checks = 0; main.removeCallbacks(watch); main.postDelayed(watch, 400) }
        }
        var away = false
        val seen = AndroidKiosk.leaves.value
        val owner = activity as? LifecycleOwner
        // ON_START (no ON_RESUME): la pregunta de Android al fijar pausa la pantalla, y fijar otra vez al volver de ella
        // la volvería a preguntar sin parar.
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) {
                pin()
                if (away) { away = false; leftNow() }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        val leaveJob = kotlinx.coroutines.MainScope().let { scope ->
            scope.launch { AndroidKiosk.leaves.collect { n -> if (n != seen && lockTask) away = true } }
            scope
        }
        pin()
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            owner?.lifecycle?.removeObserver(observer)
            leaveJob.cancel()
            main.removeCallbacks(watch)
            // Al salir del ponchador (con el PIN del administrador) la app se suelta.
            if (activity != null && AndroidKiosk.pinned(activity)) runCatching { activity.stopLockTask() }
        }
    }
}
