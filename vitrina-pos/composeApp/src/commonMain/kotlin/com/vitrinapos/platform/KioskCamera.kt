package com.vitrinapos.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.StateFlow

/**
 * La cámara del ponchador (60): la de adelante en la tableta o el celular, la webcam en la computadora. Lee los carnets con
 * QR todo el tiempo (si [onQr] está puesto) y toma la foto de cada marca. La vista en vivo ([frame], como un espejo) solo
 * se arma mientras [preview] esté encendido (la cuenta 3-2-1).
 */
interface KioskCamera {
    enum class Status { STARTING, READY, UNAVAILABLE }

    val status: StateFlow<Status>
    /** Por qué no está (sin cámara, sin permiso): para el aviso al encargado. */
    val problem: StateFlow<String>
    val frame: StateFlow<ImageBitmap?>
    var preview: Boolean

    /** Toma la foto: un JPEG pequeño (unos 320 px el lado mayor). Null si no se pudo. */
    suspend fun capture(): ByteArray?
}

object KioskCameras {
    /** Lado mayor de la foto guardada (pequeña: se sube y se guarda 90 días). */
    const val PHOTO_SIDE = 320

    /** Para las pruebas y las capturas: una cámara de mentira (null = la del equipo). */
    var fake: ((onQr: (String) -> Unit) -> KioskCamera)? = null
}

/** La cámara del equipo. [qr]: leer carnets con QR. */
@Composable
expect fun rememberPlatformKioskCamera(qr: Boolean, onQr: (String) -> Unit): KioskCamera

@Composable
fun rememberKioskCamera(qr: Boolean, onQr: (String) -> Unit): KioskCamera {
    val fake = KioskCameras.fake
    return if (fake != null) remember { fake(onQr) } else rememberPlatformKioskCamera(qr, onQr)
}

/**
 * Mientras se muestra el ponchador: la pantalla no se apaga y ocupa toda la pantalla (sin barras del sistema en Android;
 * pantalla completa en la computadora).
 *
 * [lockTask] ("Fijar la app en la pantalla", solo Android): la app se fija (screen pinning) y no deja ir a otras apps ni a la
 * pantalla de inicio; al salir del ponchador se suelta. Sin ser "propietario del equipo", Android puede mostrar su propio
 * aviso o pregunta al fijarla. [onPinned]: ya quedó fijada. [onLeaveTry]: alguien salió a otra app o al inicio sin estar
 * fijada (al volver se fija otra vez). En la computadora estos tres no hacen nada (ahí cerrar la ventana pide el PIN: [KioskExit]).
 */
@Composable
expect fun KioskWindowMode(lockTask: Boolean = false, onPinned: () -> Unit = {}, onLeaveTry: () -> Unit = {})

/**
 * Cerrar Vitrina con el ponchador abierto (computadora, "Pedir el PIN para cerrar"): la ventana (Alt+F4, la ✕) no se
 * cierra, avisa aquí y el ponchador pide el PIN de un administrador ("Este equipo es el ponchador"). Apagar la computadora
 * o cerrar la sesión de Windows no pasa por aquí.
 */
object KioskExit {
    /** Se pidió cerrar la ventana con el ponchador a la vista. */
    val asked = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Cierra la app de verdad (lo pone main.kt; en las pruebas, uno de mentira). */
    var close: () -> Unit = {}
}
