package com.vitrinapos.platform

import com.vitrinapos.data.PrinterLink
import com.vitrinapos.print.PrinterException
import org.usb4java.Context
import org.usb4java.Device
import org.usb4java.DeviceDescriptor
import org.usb4java.DeviceHandle
import org.usb4java.DeviceList
import org.usb4java.LibUsb
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Impresoras USB directas en la Mac (y Linux), sin instalarlas en el sistema: se buscan los equipos USB que son impresoras
 * (clase 7) o de un fabricante de impresoras de tickets, y se les escriben los bytes por su salida de datos (usb4java,
 * que trae libusb adentro). En Windows no se usa: ahí haría falta cambiarle el controlador a la impresora (WinUSB), así
 * que se imprime por la impresora instalada en Windows.
 */
object UsbDirectPrinters {
    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    private val isMac = System.getProperty("os.name").orEmpty().startsWith("Mac")

    /** libusb arrancada (una sola vez). Null si este sistema no la tiene (por ejemplo, un procesador sin la librería). */
    private val context: Context? by lazy {
        if (isWindows) return@lazy null
        runCatching { Context().takeIf { LibUsb.init(it) == LibUsb.SUCCESS } }.getOrNull()
    }

    val available: Boolean get() = context != null

    /** Una interfaz que recibe datos: el número de la interfaz, su opción y la salida (endpoint) por donde se escribe. */
    private data class Target(val iface: Int, val alt: Int, val endpoint: Byte)

    /** Dónde escribirle a ese equipo, o null si no es una impresora. */
    private fun target(device: Device, vendorId: Int): Target? {
        val cfg = org.usb4java.ConfigDescriptor()
        if (LibUsb.getActiveConfigDescriptor(device, cfg) != LibUsb.SUCCESS &&
            LibUsb.getConfigDescriptor(device, 0, cfg) != LibUsb.SUCCESS) return null
        try {
            for (itf in cfg.iface()) for (alt in itf.altsetting()) {
                val out = alt.endpoint().firstOrNull { e ->
                    (e.bEndpointAddress().toInt() and 0x80) == 0 && (e.bmAttributes().toInt() and 0x03) == LibUsb.TRANSFER_TYPE_BULK.toInt()
                } ?: continue
                val cls = alt.bInterfaceClass().toInt() and 0xFF
                if (PrinterLink.isPrinterInterface(vendorId, cls, true))
                    return Target(alt.bInterfaceNumber().toInt() and 0xFF, alt.bAlternateSetting().toInt() and 0xFF, out.bEndpointAddress())
            }
        } finally {
            LibUsb.freeConfigDescriptor(cfg)
        }
        return null
    }

    private fun <T> withDevices(block: (List<Pair<Device, DeviceDescriptor>>) -> T): T {
        val ctx = context ?: throw PrinterException("Este equipo no puede usar impresoras USB directo. Usa la impresora instalada en el sistema o una de red.")
        val list = DeviceList()
        val n = LibUsb.getDeviceList(ctx, list)
        if (n < 0) throw PrinterException("No se pudo revisar el USB de este equipo.")
        try {
            val devs = list.mapNotNull { d ->
                val desc = DeviceDescriptor()
                if (LibUsb.getDeviceDescriptor(d, desc) == LibUsb.SUCCESS) d to desc else null
            }
            return block(devs)
        } finally {
            LibUsb.freeDeviceList(list, true)
        }
    }

    private fun DeviceDescriptor.vid() = idVendor().toInt() and 0xFFFF
    private fun DeviceDescriptor.pid() = idProduct().toInt() and 0xFFFF

    /** Las impresoras USB conectadas (vacío si este sistema no puede verlas). */
    fun list(): List<PrinterDevice> {
        if (context == null) return emptyList()
        return runCatching {
            withDevices { devs ->
                devs.mapNotNull { (d, desc) ->
                    target(d, desc.vid()) ?: return@mapNotNull null
                    val name = productName(d, desc) ?: "Impresora USB"
                    PrinterDevice(PrinterLink.usbId(desc.vid(), desc.pid()), "$name · USB directo", "USB directo · %04X:%04X".format(desc.vid(), desc.pid()))
                }.distinctBy { it.id }
            }
        }.getOrDefault(emptyList())
    }

    /** Fabricante y modelo que dice la impresora (hay que abrirla; si está ocupada, null). */
    private fun productName(d: Device, desc: DeviceDescriptor): String? {
        val h = DeviceHandle()
        if (LibUsb.open(d, h) != LibUsb.SUCCESS) return null
        return try {
            val maker = desc.iManufacturer().takeIf { it.toInt() != 0 }?.let { LibUsb.getStringDescriptor(h, it) }?.trim()
            val product = desc.iProduct().takeIf { it.toInt() != 0 }?.let { LibUsb.getStringDescriptor(h, it) }?.trim()
            listOfNotNull(maker?.ifBlank { null }, product?.ifBlank { null }?.takeIf { p -> maker == null || !p.startsWith(maker, true) })
                .joinToString(" ").ifBlank { null }
        } catch (_: Exception) {
            null
        } finally {
            LibUsb.close(h)
        }
    }

    /** Escribe [bytes] en la impresora USB de ese id ("usb:VVVV:PPPP"). Lanza [PrinterException] con el motivo. */
    fun print(id: String, bytes: ByteArray) {
        val (vid, pid) = PrinterLink.parseUsb(id) ?: throw PrinterException("Esa impresora no es USB directa.")
        withDevices { devs ->
            val (dev, _) = devs.firstOrNull { (_, desc) -> desc.vid() == vid && desc.pid() == pid }
                ?: throw com.vitrinapos.print.PrinterOffException()
            val t = target(dev, vid) ?: throw PrinterException("Ese equipo USB no recibe tickets.")
            val h = DeviceHandle()
            val opened = LibUsb.open(dev, h)
            if (opened != LibUsb.SUCCESS) throw busy(opened)
            try {
                // En Linux la toma el sistema: se le pide que la suelte mientras se imprime (en la Mac no hace falta).
                LibUsb.setAutoDetachKernelDriver(h, true)
                val claimed = LibUsb.claimInterface(h, t.iface)
                if (claimed != LibUsb.SUCCESS) throw busy(claimed)
                try {
                    if (t.alt != 0) LibUsb.setInterfaceAltSetting(h, t.iface, t.alt)
                    val sent = org.usb4java.BufferUtils.allocateIntBuffer()
                    var from = 0
                    var stuck = 0
                    while (from < bytes.size) {
                        val n = minOf(4096, bytes.size - from)
                        val buf = ByteBuffer.allocateDirect(n).order(ByteOrder.LITTLE_ENDIAN)
                        buf.put(bytes, from, n); buf.rewind()
                        sent.clear()
                        val r = LibUsb.bulkTransfer(h, t.endpoint, buf, sent, 10_000L)
                        if (r == LibUsb.ERROR_TIMEOUT) throw PrinterException("La impresora USB dejó de recibir el ticket. Revisa que tenga papel y la tapa bien cerrada.")
                        if (r != LibUsb.SUCCESS) throw PrinterException("Se cortó la conexión con la impresora USB (${LibUsb.errorName(r)}). Revisa el cable y vuelve a probar.")
                        // Si no tomó nada se vuelve a mandar lo mismo (antes se saltaba un byte y el ticket salía con letras raras).
                        val took = sent.get(0)
                        if (took <= 0) { if (++stuck > 20) throw PrinterException("La impresora USB dejó de recibir el ticket. Revisa que tenga papel y la tapa bien cerrada."); Thread.sleep(50) }
                        else { stuck = 0; from += took }
                    }
                } finally {
                    LibUsb.releaseInterface(h, t.iface)
                }
            } finally {
                LibUsb.close(h)
            }
        }
    }

    /** Sin el equipo: apagada o sin cable. Si no, la tiene tomada el sistema (en la Mac se imprime por su cola). */
    private fun busy(code: Int): PrinterException =
        if (code == LibUsb.ERROR_NO_DEVICE || code == LibUsb.ERROR_NOT_FOUND) com.vitrinapos.print.PrinterOffException()
        else com.vitrinapos.print.PrinterBusyException(busyMessage(code))

    private fun busyMessage(code: Int): String = when (code) {
        LibUsb.ERROR_NO_DEVICE, LibUsb.ERROR_NOT_FOUND -> "No se ve la impresora USB. Revisa que esté encendida y con el cable USB puesto."
        else -> if (isMac)
            "La Mac está usando esta impresora y no se encontró en sus impresoras. Agrégala una vez en Ajustes del Sistema → " +
                "Impresoras y escáneres: Vitrina imprimirá por ahí sola (o elígela como Impresora de la computadora · por USB)."
        else "El sistema no deja usar esta impresora por USB directo. Instálala en el sistema y elígela en la lista."
    }
}
