package com.vitrinapos.platform

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Tema del sistema en Windows y Mac (2.5): se revisa cada 2 segundos para que la app cambie al momento,
 * aunque esté abierta, cuando el sistema pasa de claro a oscuro. En otros sistemas, null (se usa el de Compose).
 */
object SystemTheme {
    private val os = System.getProperty("os.name").orEmpty().lowercase()
    private val windows = "win" in os
    private val mac = "mac" in os

    private fun readDark(): Boolean? = runCatching {
        when {
            windows -> Advapi32Util.registryGetIntValue(
                WinReg.HKEY_CURRENT_USER, "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme",
            ) == 0
            mac -> ProcessBuilder("defaults", "read", "-g", "AppleInterfaceStyle").redirectErrorStream(true).start().let { p ->
                val out = p.inputStream.bufferedReader().readText(); p.waitFor(); out.trim().equals("Dark", ignoreCase = true)
            }
            else -> null
        }
    }.getOrNull()

    val flow: StateFlow<Boolean>? by lazy {
        val first = readDark() ?: return@lazy null
        val state = MutableStateFlow(first)
        Thread({
            while (true) {
                Thread.sleep(2_000)
                readDark()?.let { state.value = it }
            }
        }, "tema-del-sistema").apply { isDaemon = true }.start()
        state
    }

    private interface Dwm : Library {
        fun DwmSetWindowAttribute(hwnd: WinDef.HWND, attribute: Int, value: IntByReference, size: Int): Int
    }

    /**
     * Pantalla completa de verdad en Windows 11: sin las esquinas redondeadas ni el borde fino que pone el sistema
     * (por las esquinas se veía el fondo del escritorio). Al salir vuelven a ser las de siempre.
     */
    fun fullscreenLook(window: java.awt.Window, full: Boolean) {
        if (!windows) return
        runCatching {
            val dwm = Native.load("dwmapi", Dwm::class.java)
            val hwnd = WinDef.HWND(Native.getWindowPointer(window))
            // 33 = DWMWA_WINDOW_CORNER_PREFERENCE: 1 = sin redondear, 0 = lo normal.
            dwm.DwmSetWindowAttribute(hwnd, 33, IntByReference(if (full) 1 else 0), 4)
            // 34 = DWMWA_BORDER_COLOR: 0xFFFFFFFE = sin borde, 0xFFFFFFFF = el normal.
            dwm.DwmSetWindowAttribute(hwnd, 34, IntByReference(if (full) 0xFFFFFFFE.toInt() else 0xFFFFFFFF.toInt()), 4)
        }
    }

    /** Barra de título oscura o clara, según el tema de la app (Windows 10/11 y Mac). */
    fun applyToWindow(window: java.awt.Window, dark: Boolean) {
        runCatching {
            when {
                windows -> {
                    val dwm = Native.load("dwmapi", Dwm::class.java)
                    val hwnd = WinDef.HWND(Native.getWindowPointer(window))
                    val v = IntByReference(if (dark) 1 else 0)
                    // 20 = DWMWA_USE_IMMERSIVE_DARK_MODE (Windows 11 y 10 20H1+); 19 en versiones anteriores de Windows 10.
                    if (dwm.DwmSetWindowAttribute(hwnd, 20, v, 4) != 0) dwm.DwmSetWindowAttribute(hwnd, 19, v, 4)
                    // Se vuelve a dibujar el marco para que se vea el cambio enseguida.
                    User32.INSTANCE.SetWindowPos(hwnd, null, 0, 0, 0, 0, 0x0001 or 0x0002 or 0x0004 or 0x0020)
                }
                mac -> (window as? javax.swing.RootPaneContainer)?.rootPane?.putClientProperty(
                    "apple.awt.windowAppearance", if (dark) "NSAppearanceNameDarkAqua" else "NSAppearanceNameAqua",
                )
            }
        }
    }
}
