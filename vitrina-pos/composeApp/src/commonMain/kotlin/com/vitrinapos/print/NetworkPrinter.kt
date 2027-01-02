package com.vitrinapos.print

import com.vitrinapos.data.PrinterLink
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Un error de la impresora con el motivo ya dicho para la persona (sale tal cual en pantalla). */
open class PrinterException(message: String) : IOException(message)

/**
 * No se encuentra la impresora: apagada, sin el cable o (en la computadora) ya no está instalada con ese nombre. El aviso
 * trae "Reintentar"; la impresora guardada no se borra.
 */
class PrinterOffException(message: String = OFF) : PrinterException(message) {
    companion object { const val OFF = "No encuentro la impresora. Revisa que esté encendida y con el cable puesto." }
}

/** La impresora USB directa está tomada por el sistema (la Mac la agregó): se prueba por la cola del sistema. */
class PrinterBusyException(message: String) : PrinterException(message)

/** Una impresora encontrada en la red: su IP, el puerto y el nombre si lo dijo. */
data class NetPrinterFound(val host: String, val port: Int, val model: String?, val escPos: Boolean) {
    val name: String get() = model?.let { "$it ($host)" } ?: "Impresora en $host"
}

/** Lo que encontró "Buscar en la red": las redes de este equipo que se revisaron y las impresoras que contestaron. */
data class NetScan(val networks: List<String>, val found: List<NetPrinterFound>)

/**
 * Impresoras de red (cable o Wi-Fi), para tickets y etiquetas en cualquier equipo: se abre una conexión al puerto 9100
 * de la impresora y se le mandan los bytes tal cual (ESC/POS, TSPL o ZPL). Nada de esto corre en el hilo de la pantalla.
 */
object NetworkPrinter {
    const val PREFIX = PrinterLink.NET_PREFIX
    const val PORT = PrinterLink.NET_PORT

    fun id(host: String, port: Int = PORT) = PrinterLink.netId(host, port)
    fun parse(id: String): Pair<String, Int>? = PrinterLink.parseNet(id)

    /** Cierra la conexión si la impresora deja de recibir (Java no tiene tiempo límite al escribir). */
    private val watchdog: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "impresora-red").apply { isDaemon = true } }
    }

    /**
     * Manda [bytes] a la impresora. Lanza [PrinterException] con un motivo claro si no contesta, si no acepta la
     * conexión o si deja de recibir a medias (sin papel, tapa abierta).
     */
    fun send(host: String, port: Int, bytes: ByteArray, connectTimeoutMs: Int = 4000, writeTimeoutMs: Int = 20_000) {
        val socket = Socket()
        try {
            try {
                socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            } catch (e: Exception) {
                throw PrinterException(connectError(host, port, e))
            }
            val stalled = AtomicBoolean(false)
            val guard = watchdog.schedule({ stalled.set(true); runCatching { socket.close() } }, writeTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            try {
                socket.tcpNoDelay = true
                val out = socket.getOutputStream()
                var from = 0
                while (from < bytes.size) {
                    val n = minOf(4096, bytes.size - from)
                    out.write(bytes, from, n)
                    from += n
                }
                out.flush()
                // Se avisa que ya no va más y se espera un momento a que la impresora lo reciba todo antes de cerrar
                // (cerrar de golpe puede cortar el final del ticket en algunas).
                runCatching { socket.shutdownOutput() }
                socket.soTimeout = 400
                runCatching { val buf = ByteArray(256); while (socket.getInputStream().read(buf) >= 0) Unit }
            } catch (e: Exception) {
                throw PrinterException(
                    if (stalled.get()) "La impresora $host dejó de recibir el ticket. Revisa que tenga papel y la tapa bien cerrada, y vuelve a probar."
                    else "Se cortó la conexión con la impresora $host. Revisa el cable de red y vuelve a probar.",
                )
            } finally {
                guard.cancel(false)
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    /** El motivo, para la persona, de que no se pudo conectar con la impresora. */
    fun connectError(host: String, port: Int, e: Throwable, localIps: List<String> = localIpv4()): String {
        if (e is UnknownHostException) return "No se encontró la impresora \"$host\". Escribe su IP, por ejemplo 192.168.1.50."
        val refused = e is ConnectException && (e.message.orEmpty().contains("refused", true) || e.message.orEmpty().contains("rechaz", true))
        if (refused) return "La impresora $host contestó, pero no recibe tickets por el puerto $port. Revisa el número del puerto (casi siempre es 9100)."
        val nets = localIps.map(PrinterLink::network).distinct()
        val here = nets.joinToString(" o ").ifBlank { "la del local" }
        val base = "La impresora $host no responde: revisa que esté encendida, con el cable de red puesto y en la misma red que este equipo ($here)."
        val isIp = host.split('.').let { p -> p.size == 4 && p.all { s -> s.toIntOrNull() != null } }
        if (isIp && nets.isNotEmpty() && PrinterLink.network(host) !in nets)
            return "$base Este equipo está en ${nets.first()} y la impresora en ${PrinterLink.network(host)}: hay que ponerlas en la misma red (mira la guía)."
        if (nets.isEmpty() && (e is NoRouteToHostException || e is SocketTimeoutException || e is ConnectException))
            return "La impresora $host no responde y este equipo no está conectado a ninguna red. Conéctalo al Wi-Fi o al cable del local."
        return base
    }

    /** Las IP (v4) de este equipo en las redes del local (Wi-Fi o cable), sin la interna ni las de programas de VPN. */
    fun localIpv4(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.isVirtual }.getOrDefault(false) }
            .flatMap { ni -> ni.interfaceAddresses.mapNotNull { a -> (a.address as? Inet4Address)?.takeIf { it.isSiteLocalAddress } } }
            .map { it.hostAddress }
            .distinct()
    }.getOrDefault(emptyList())

    /**
     * Busca impresoras en las redes de este equipo: prueba el puerto [port] en las 254 direcciones de cada red
     * (192.168.1.1 a 192.168.1.254), muchas a la vez y con poca espera, así termina en unos segundos.
     */
    fun scanLocal(port: Int = PORT): NetScan {
        val ips = localIpv4().take(3)
        val bases = ips.map { it.substringBeforeLast('.') + "." }.distinct()
        val targets = bases.flatMap { b -> (1..254).map { "$b$it" } } - ips.toSet()
        return NetScan(bases.map { it + "x" }, scan(targets, port))
    }

    /** Prueba el puerto en cada dirección de [hosts] y pregunta el nombre a las que contestan. */
    fun scan(hosts: List<String>, port: Int = PORT, timeoutMs: Int = 450, parallel: Int = 96): List<NetPrinterFound> {
        if (hosts.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(parallel.coerceAtMost(hosts.size)) { r -> Thread(r, "buscar-impresoras").apply { isDaemon = true } }
        try {
            val open = hosts.map { h ->
                pool.submit<String?> {
                    runCatching { Socket().use { s -> s.connect(InetSocketAddress(h, port), timeoutMs); h } }.getOrNull()
                }
            }.mapNotNull { runCatching { it.get(timeoutMs + 2000L, TimeUnit.MILLISECONDS) }.getOrNull() }
            return open.map { h -> pool.submit<NetPrinterFound> { identify(h, port) } }
                .mapNotNull { runCatching { it.get(5, TimeUnit.SECONDS) }.getOrNull() }
                .sortedBy { f -> f.host.substringAfterLast('.').toIntOrNull() ?: 0 }
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * Pregunta a la impresora si está lista (DLE EOT 1, que no imprime nada). Solo si contesta como impresora de tickets
     * (ESC/POS) se le pide el fabricante y el modelo (GS I): una impresora de hojas que escuche el mismo puerto no
     * recibe nada que la haga sacar una hoja.
     */
    fun identify(host: String, port: Int = PORT, timeoutMs: Int = 600): NetPrinterFound = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 1500)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val input = s.getInputStream()
            out.write(byteArrayOf(0x10, 0x04, 0x01)); out.flush()
            val status = runCatching { input.read() }.getOrDefault(-1)
            // Respuesta de estado ESC/POS: 0xx1xx10 en bits.
            val escPos = status >= 0 && (status and 0x93) == 0x12
            if (!escPos) return@use NetPrinterFound(host, port, null, false)
            fun info(n: Int): String? {
                out.write(byteArrayOf(0x1D, 0x49, n.toByte())); out.flush()
                val buf = java.io.ByteArrayOutputStream()
                runCatching {
                    while (buf.size() < 64) {
                        val b = input.read()
                        if (b < 0 || (b == 0 && buf.size() > 0)) break
                        if (b != 0x5F || buf.size() > 0) buf.write(b)
                    }
                }
                return buf.toString(Charsets.US_ASCII.name()).filter { it.code in 0x20..0x7E }.trim().ifBlank { null }
            }
            val maker = info(66)
            val model = info(67)
            val name = listOfNotNull(maker, model?.takeIf { m -> maker == null || !m.startsWith(maker, true) }).joinToString(" ").ifBlank { null }
            NetPrinterFound(host, port, name, true)
        }
    }.getOrElse { NetPrinterFound(host, port, null, false) }
}
