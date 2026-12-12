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
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.InputStream
import java.io.OutputStream

private fun chooseFile(title: String, mode: Int, suggested: String? = null, filter: ((String) -> Boolean)? = null): File? {
    val dialog = FileDialog(null as Frame?, title, mode)
    if (suggested != null) dialog.file = suggested
    if (filter != null) dialog.setFilenameFilter { _, name -> filter(name.lowercase()) }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}

@Composable
actual fun rememberImagePicker(onResult: (File?) -> Unit): ImagePicker = remember(onResult) {
    object : ImagePicker {
        override val canTakePhoto = false
        override fun takePhoto() = pickFromGallery()
        override fun pickFromGallery() {
            val f = chooseFile("Elegir foto", FileDialog.LOAD) { n ->
                n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".bmp") || n.endsWith(".gif")
            }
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
            val f = chooseFile("Guardar", FileDialog.SAVE, suggestedName) ?: return onDone(false)
            // Sin extensión: la del nombre sugerido o la de su tipo (antes siempre quedaba ".zip").
            val ext = File(suggestedName).extension.ifBlank { extensionsOf(mime).firstOrNull().orEmpty() }
            val target = if (f.extension.isBlank() && ext.isNotBlank()) File(f.path + "." + ext) else f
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
            val f = chooseFile(title, FileDialog.LOAD) { name -> exts.isEmpty() || name.substringAfterLast('.', "").lowercase() in exts } ?: return onDone(false)
            inBackground({ f.inputStream().use(read) }, onDone)
        }

        override fun openNamed(mimes: Array<String>, read: (String, InputStream) -> Unit, onDone: (Boolean) -> Unit) {
            val exts = mimes.flatMap { extensionsOf(it) }.toSet()
            val f = chooseFile(if ("mp4" in exts) "Elegir video o foto" else "Abrir archivo", FileDialog.LOAD) { name -> exts.isEmpty() || name.substringAfterLast('.', "").lowercase() in exts } ?: return onDone(false)
            inBackground({ f.inputStream().use { read(f.name, it) } }, onDone)
        }
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // En escritorio se vuelve con el botón de la pantalla o con la tecla Esc (ver main.kt).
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
