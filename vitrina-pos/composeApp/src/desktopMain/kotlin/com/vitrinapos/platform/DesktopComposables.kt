package com.vitrinapos.platform

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Cuadro de abrir o guardar del sistema (en Windows, el moderno del Explorador; en la Mac, el panel nativo). Abre en la
 * última carpeta usada o en Descargas. Null si se canceló.
 */
private fun chooseFile(title: String, save: Boolean, extensions: Collection<String>, suggested: String? = null): File? =
    FileDialogs.show(title, save, extensions, suggested)

@Composable
actual fun rememberImagePicker(onResult: (File?) -> Unit): ImagePicker = remember(onResult) {
    object : ImagePicker {
        override val canTakePhoto = false
        override fun takePhoto() = pickFromGallery()
        override fun pickFromGallery() {
            val f = chooseFile("Elegir foto", save = false, listOf("jpg", "jpeg", "png", "bmp", "gif"))
            if (f == null) { onResult(null); return }
            val tmp = File.createTempFile("foto", "." + f.extension.ifBlank { "jpg" })
            f.copyTo(tmp, overwrite = true)
            onResult(tmp)
        }
    }
}

/** En Windows se usa un lector de código de barras USB, que escribe como un teclado. */
@Composable
actual fun rememberBarcodeScanner(onResult: (String) -> Unit): (() -> Unit)? = null

@Composable
actual fun rememberPrinterPermission(): (onGranted: () -> Unit) -> Unit = remember { { it() } }

@Composable
actual fun rememberFileExchange(): FileExchange = remember {
    object : FileExchange {
        override fun saveAs(suggestedName: String, mime: String, write: (OutputStream) -> Unit, onDone: (Boolean) -> Unit) {
            // Sin extensión se le pone la del nombre sugerido o la de su tipo (antes siempre quedaba ".zip").
            val ext = File(suggestedName).extension.ifBlank { extensionsOf(mime).firstOrNull().orEmpty() }
            val target = chooseFile("Guardar", save = true, listOfNotNull(ext.lowercase().ifBlank { null }), suggestedName) ?: return onDone(false)
            inBackground({ target.outputStream().use(write) }, onDone)
        }

        override fun open(mimes: Array<String>, read: (InputStream) -> Unit, onDone: (Boolean) -> Unit) {
            // Solo los tipos que se piden (respaldo .zip, certificado .p12, Excel, CSV…); en la Mac el filtro sí se aplica.
            val exts = mimes.flatMap { extensionsOf(it) }.toSet()
            val title = when {
                exts == setOf("zip") -> "Abrir respaldo"
                "p12" in exts -> "Abrir certificado"
                else -> "Abrir archivo"
            }
            val f = chooseFile(title, save = false, exts) ?: return onDone(false)
            inBackground({ f.inputStream().use(read) }, onDone)
        }

        override fun openNamed(mimes: Array<String>, read: (String, InputStream) -> Unit, onDone: (Boolean) -> Unit) {
            val exts = mimes.flatMap { extensionsOf(it) }.toSet()
            val f = chooseFile(if ("mp4" in exts) "Elegir video o foto" else "Abrir archivo", save = false, exts) ?: return onDone(false)
            inBackground({ f.inputStream().use { read(f.name, it) } }, onDone)
        }
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // En escritorio se vuelve con el botón de la pantalla. Esc cierra las ventanas que salen encima (DialogKeys), no las
    // pantallas completas: en una ficha a medio llenar no se pierde lo escrito por un Esc.
}

actual val scannerUsesCamera: Boolean = false

/** En Windows: un campo que recibe lo que escribe el lector USB (código + Enter). */
@Composable
actual fun ContinuousScanner(onCode: (String) -> Unit, modifier: androidx.compose.ui.Modifier) {
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val focus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.compose.foundation.layout.Column(
        modifier.background(androidx.compose.ui.graphics.Color(0xFF101614)).padding(24.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Rounded.QrCodeScanner, null,
            tint = androidx.compose.ui.graphics.Color.White, modifier = androidx.compose.ui.Modifier.size(64.dp),
        )
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
        androidx.compose.material3.Text("Pasa los productos por el lector de códigos", color = androidx.compose.ui.graphics.Color.White)
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(16.dp))
        androidx.compose.material3.OutlinedTextField(
            value = text,
            onValueChange = { v ->
                if (v.endsWith("\n")) { v.trim().takeIf { it.isNotEmpty() }?.let(onCode); text = "" } else text = v
            },
            singleLine = true,
            placeholder = { androidx.compose.material3.Text("O escribe el código y presiona Enter") },
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { text.trim().takeIf { it.isNotEmpty() }?.let(onCode); text = "" }),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            modifier = androidx.compose.ui.Modifier.focusRequester(focus).fillMaxWidth(0.8f),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedContainerColor = androidx.compose.ui.graphics.Color.White, unfocusedContainerColor = androidx.compose.ui.graphics.Color.White,
            ),
        )
    }
}

@Composable
actual fun LockLandscape() {}

@Composable
actual fun BrightScreenMode() {}

@androidx.compose.runtime.Composable
actual fun SecureWindow() {}

/** Extensiones de un tipo de archivo (vacío = cualquiera). */
private fun extensionsOf(mime: String): List<String> = when (mime.lowercase()) {
    "application/zip", "application/x-zip-compressed" -> listOf("zip")
    "application/pdf" -> listOf("pdf")
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> listOf("xlsx")
    "application/vnd.ms-excel" -> listOf("xls", "xlsx")
    "text/csv", "text/comma-separated-values" -> listOf("csv")
    "text/plain" -> listOf("txt")
    "application/x-txp" -> listOf("txp")
    "application/x-pkcs12", "application/pkcs12" -> listOf("p12", "pfx")
    "text/xml", "application/xml" -> listOf("xml")
    "image/png" -> listOf("png")
    "image/jpeg" -> listOf("jpg", "jpeg")
    "image/*" -> listOf("png", "jpg", "jpeg", "webp")
    "image/webp" -> listOf("webp")
    "video/mp4" -> listOf("mp4", "m4v")
    else -> emptyList()
}

/**
 * Leer o escribir el archivo sin trabar la ventana (un respaldo con muchas fotos tarda): se hace aparte y el
 * resultado vuelve a la pantalla.
 */
private fun inBackground(work: () -> Unit, onDone: (Boolean) -> Unit) {
    Thread({
        val ok = runCatching(work).isSuccess
        javax.swing.SwingUtilities.invokeLater { onDone(ok) }
    }, "archivo").apply { isDaemon = false }.start()
}
