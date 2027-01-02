package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.PrinterLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Cómo se conecta la impresora (USB, red o Bluetooth): lo guardado, las impresoras de antes y la IP escrita a mano. */
class ImpresoraConexionTest {
    @Test
    fun lasImpresorasDeAntesSiguenFuncionando() {
        // Una configuración de antes de esta versión: sin "printerLink".
        val oldDesktop = AppSettings.fromMap(mapOf("printerId" to "XP-80C", "printerName" to "XP-80C"))
        assertEquals("", oldDesktop.printerLink)
        assertEquals("XP-80C", oldDesktop.printerId)
        // En la computadora es la impresora instalada (USB o de la computadora); en Android, la Bluetooth.
        assertEquals(PrinterLink.USB, PrinterLink.resolve(oldDesktop.printerLink, oldDesktop.printerId, isDesktop = true))
        val oldPhone = AppSettings.fromMap(mapOf("printerId" to "66:22:AA:01:02:03", "printerName" to "PT-210"))
        assertEquals(PrinterLink.BT, PrinterLink.resolve(oldPhone.printerLink, oldPhone.printerId, isDesktop = false))
        assertTrue(PrinterLink.needsBluetooth(oldPhone.printerId, isDesktop = false))
        assertFalse(PrinterLink.needsBluetooth(oldDesktop.printerId, isDesktop = true))

        // Una etiquetadora de red guardada antes: queda como de red.
        val oldNet = AppSettings.fromMap(mapOf("labelPrinterId" to "net:192.168.1.60:9100", "labelPrinterName" to "Red · 192.168.1.60"))
        assertEquals(PrinterLink.NET, oldNet.labelPrinterLink)
        assertFalse(PrinterLink.needsBluetooth(oldNet.labelPrinterId, isDesktop = false))

        // Sin impresora: lo primero de cada equipo.
        assertEquals(PrinterLink.USB, PrinterLink.resolve("", "", isDesktop = true))
        assertEquals(PrinterLink.BT, PrinterLink.resolve("", "", isDesktop = false))
        // Bluetooth guardado no sirve en la computadora: se toma lo que dice la impresora.
        assertEquals(PrinterLink.USB, PrinterLink.resolve(PrinterLink.BT, "XP-80C", isDesktop = true))
    }

    @Test
    fun laConexionSeGuardaEnCadaEquipo() {
        val s = AppSettings().copy(printerId = "net:192.168.1.50:9100", printerName = "Red · 192.168.1.50", printerLink = PrinterLink.NET).copy(
            labelPrinterId = "usb:0416:5011", labelPrinterLink = PrinterLink.USB)
        val back = AppSettings.fromMap(s.toMap())
        assertEquals(PrinterLink.NET, back.printerLink)
        assertEquals("net:192.168.1.50:9100", back.printerId)
        assertEquals(PrinterLink.USB, back.labelPrinterLink)
        // La impresora es de cada equipo: no se comparte con los demás de la red.
        listOf("printerId", "printerName", "printerLink", "labelPrinterId", "labelPrinterLink", "paperWidthMm", "openDrawer")
            .forEach { assertTrue(it in AppSettings.LOCAL_KEYS, it) }
        // Se cambia de USB a red sin elegir todavía la nueva: la de antes sigue, la pestaña queda en Red.
        assertEquals(PrinterLink.NET, PrinterLink.resolve(PrinterLink.NET, "XP-80C", isDesktop = true))
    }

    @Test
    fun laIpEscritaAMano() {
        assertEquals("192.168.1.50" to 9100, PrinterLink.parseAddress("192.168.1.50"))
        assertEquals("192.168.1.50" to 9100, PrinterLink.parseAddress(" 192,168,1,50 "))
        assertEquals("192.168.1.50" to 9101, PrinterLink.parseAddress("192.168.1.50:9101"))
        assertEquals("192.168.1.50" to 4000, PrinterLink.parseAddress("192.168.1.50", "4000"))
        assertEquals("impresora-caja" to 9100, PrinterLink.parseAddress("impresora-caja"))
        assertNull(PrinterLink.parseAddress("192.168.1"))
        assertNull(PrinterLink.parseAddress("192.168.1.300"))
        assertNull(PrinterLink.parseAddress("192.168.1.50", "70000"))
        assertNull(PrinterLink.parseAddress("la de la caja"))
        assertEquals("192.168.1.x", PrinterLink.network("192.168.1.50"))

        assertEquals("192.168.123.100" to 9100, PrinterLink.parseNet(PrinterLink.netId("192.168.123.100")))
        assertEquals("192.168.1.5" to 9100, PrinterLink.parseNet("net:192.168.1.5"))
        assertNull(PrinterLink.parseNet("XP-80C"))
        assertEquals("usb:0416:5011", PrinterLink.usbId(0x0416, 0x5011))
        assertEquals(0x0416 to 0x5011, PrinterLink.parseUsb("usb:0416:5011"))
    }

    @Test
    fun queEquipoUsbEsImpresora() {
        // Clase 7 (impresora): cualquier marca.
        assertTrue(PrinterLink.isPrinterInterface(0x1234, PrinterLink.USB_CLASS_PRINTER, hasBulkOut = true))
        // Conexión propia de un fabricante de impresoras (Epson).
        assertTrue(PrinterLink.isPrinterInterface(0x04B8, PrinterLink.USB_CLASS_VENDOR, hasBulkOut = true))
        // Un adaptador USB-serie (CH340) no es impresora: es de báscula.
        assertFalse(PrinterLink.isPrinterInterface(0x1A86, PrinterLink.USB_CLASS_VENDOR, hasBulkOut = true))
        // Un teclado o un lector (HID) no.
        assertFalse(PrinterLink.isPrinterInterface(0x04B8, 3, hasBulkOut = false))
        assertEquals(listOf(PrinterLink.USB, PrinterLink.NET), PrinterLink.choices(isDesktop = true))
        assertEquals(listOf(PrinterLink.BT, PrinterLink.USB, PrinterLink.NET), PrinterLink.choices(isDesktop = false))
    }
}
