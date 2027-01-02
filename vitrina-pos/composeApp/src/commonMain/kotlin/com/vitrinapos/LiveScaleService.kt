package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.Scale
import com.vitrinapos.data.Weigh
import com.vitrinapos.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Báscula conectada a la caja: abre la conexión mientras alguien la usa (la franja del peso en Vender, la ventana de
 * pesar o Ajustes), le pide el peso varias veces por segundo y lo publica. Si se desconecta, vuelve a intentar sola.
 * Al dejar de usarla, cierra a los 20 segundos (por si se pesa otra cosa enseguida).
 *
 * Llega por cable serie, USB (USB-serie o USB directo HID), Bluetooth o la red. La báscula que "escribe como teclado"
 * no abre nada: lo que escribe llega por [typed].
 *
 * Los botones Cero y Tara de la caja no le mandan nada a la báscula: la caja recuerda cuánto pesaba en ese momento y lo
 * resta (así funciona igual con todas las marcas y conexiones).
 */
class LiveScaleService(private val platform: Platform, private val scope: CoroutineScope) {
    enum class Status { OFF, CONNECTING, OK, NO_ANSWER, ERROR }

    /**
     * Lo que se ve de la báscula. [reading] = lo que dice ella; [zero] y [tare] = lo que se restó con los botones Cero y
     * Tara (en su unidad). [settle] sube cada vez que un peso nuevo se queda quieto: así un mismo peso no se agrega dos veces.
     */
    data class Ui(
        val status: Status, val reading: LiveScale.Reading? = null, val message: String = "", val config: String = "",
        val zero: Double = 0.0, val tare: Double = 0.0, val settle: Int = 0, val keyboard: Boolean = false,
    ) {
        /** Lo que dice la báscula menos el Cero (sin la tara de la mano: esa se resta al calcular cada producto). */
        val zeroed: LiveScale.Reading? get() = reading?.let { Weigh.zeroed(it, zero) }
        /** El peso que se ve en la franja: sin el Cero ni la Tara. */
        val shown: LiveScale.Reading? get() = reading?.let { Weigh.zeroed(it, zero + tare) }
        val live: Boolean get() = status == Status.OK && reading != null
    }

    private val _state = MutableStateFlow(Ui(Status.OFF))
    val state: StateFlow<Ui> = _state.asStateFlow()

    private var job: Job? = null
    private var idle: Job? = null
    private var users = 0
    private var key = ""
    private var zero = 0.0
    private var tare = 0.0
    private var settle = 0
    private var lastStable: Double? = null

    private fun keyOf(s: AppSettings) = listOf(s.liveScaleLink, s.liveScalePort, s.liveScaleNet, s.liveScaleProto, s.liveScaleBaud, s.liveScaleFormat,
        s.liveScaleUnit, s.liveScaleDecimals).joinToString("|")

    /** "Torrey por USB", "USB HID por USB", "Toledo en la red"… */
    fun describe(s: AppSettings): String {
        val link = LiveScale.linkOf(s.liveScaleLink)
        val proto = if (LiveScale.isHidPort(s.liveScalePort) && link == LiveScale.LINK_USB) LiveScale.HID else s.liveScaleProto
        return when (link) {
            LiveScale.LINK_KEYB -> "Báscula que escribe como teclado"
            LiveScale.LINK_NET -> "${LiveScale.brandShort(proto)} en la red"
            LiveScale.LINK_USB -> if (proto == LiveScale.HID) "Báscula USB directa" else "${LiveScale.brandShort(proto)} por USB"
            LiveScale.LINK_BT -> "${LiveScale.brandShort(proto)} por Bluetooth"
            else -> "${LiveScale.brandShort(proto)} por cable serie"
        }
    }

    /** Empieza a leer (o sigue, si ya estaba leyendo con los mismos ajustes). */
    @Synchronized
    fun acquire(s: AppSettings) {
        users++
        idle?.cancel(); idle = null
        start(s)
    }

    @Synchronized
    fun release() {
        users = (users - 1).coerceAtLeast(0)
        if (users > 0) return
        idle?.cancel()
        idle = scope.launch { delay(20_000); stopNow() }
    }

    /** Cambiaron los ajustes: se reconecta con los nuevos. */
    @Synchronized
    fun restart(s: AppSettings) {
        if (users == 0 && job == null && !_state.value.keyboard) return
        // Lo que cambió no toca la conexión (la tara por defecto, mostrar en la TV…): se sigue leyendo sin cortar.
        val ok = _state.value.status == Status.OK || _state.value.status == Status.CONNECTING
        if (keyOf(s) == key && ok && (job?.isActive == true || _state.value.keyboard)) return
        job?.cancel(); job = null; key = ""
        start(s)
    }

    @Synchronized
    private fun stopNow() {
        if (users > 0) return
        job?.cancel(); job = null; key = ""
        zero = 0.0; tare = 0.0
        _state.value = Ui(Status.OFF)
    }

    private fun start(s: AppSettings) {
        val k = keyOf(s)
        if ((job?.isActive == true || _state.value.keyboard) && k == key) return
        job?.cancel(); job = null
        key = k
        zero = 0.0; tare = 0.0; lastStable = null
        val config = describe(s)
        if (LiveScale.linkOf(s.liveScaleLink) == LiveScale.LINK_KEYB) {
            // No hay nada que abrir: el peso llega cuando la báscula lo "escribe".
            _state.value = Ui(Status.OK, null, "Pon el producto y pulsa el botón de enviar de la báscula.", config, keyboard = true)
            return
        }
        _state.value = Ui(Status.CONNECTING, message = "Conectando con la báscula…", config = config)
        job = scope.launch(Dispatchers.IO) { loop(s, config) }
    }

    /** Publica lo que leyó, con el Cero, la Tara y la cuenta de pesos quietos. */
    @Synchronized
    private fun publish(r: LiveScale.Reading, config: String, keyboard: Boolean = false) {
        val net = Weigh.zeroed(r, zero + tare)
        if (net.state == LiveScale.State.STABLE && net.weight > 0) {
            val prev = lastStable
            if (prev == null || abs(prev - net.weight) > 0.002) settle++
            lastStable = net.weight
        } else lastStable = null
        _state.value = Ui(Status.OK, r, "", config, zero, tare, settle, keyboard)
    }

    private fun proto(s: AppSettings) =
        if (LiveScale.linkOf(s.liveScaleLink) == LiveScale.LINK_USB && LiveScale.isHidPort(s.liveScalePort)) LiveScale.HID else s.liveScaleProto

    private suspend fun open(s: AppSettings, baud: Int = s.liveScaleBaud, format: String = s.liveScaleFormat): LiveScale.Link {
        val link = LiveScale.linkOf(s.liveScaleLink)
        if (link == LiveScale.LINK_NET) {
            val (host, port) = LiveScale.netAddress(s.liveScaleNet) ?: throw IllegalStateException("Escribe la dirección de la báscula (por ejemplo 192.168.1.50:4001).")
            return kotlinx.coroutines.withContext(Dispatchers.IO) { LiveScale.NetLink(host, port) }
        }
        if (s.liveScalePort.isBlank()) throw IllegalStateException("Elige dónde está conectada la báscula.")
        // USB directo y Bluetooth tienen su forma de abrir; lo demás es un puerto serie (COM o USB-serie).
        val special = LiveScale.isHidPort(s.liveScalePort) || s.liveScalePort.startsWith(LiveScale.BT_PREFIX)
        return if (special) platform.openScale(link, s.liveScalePort, baud, format) else platform.openSerial(s.liveScalePort, baud, format)
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.loop(s: AppSettings, config: String) {
        val protocol = proto(s)
        while (isActive) {
            // "No responde" se queda a la vista mientras se reintenta (no vuelve a "Conectando…").
            if (_state.value.status == Status.OFF) _state.value = Ui(Status.CONNECTING, message = "Conectando con la báscula…", config = config)
            val link = try { open(s) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                _state.value = Ui(Status.ERROR, message = e.message ?: "No se pudo abrir la báscula.", config = config)
                delay(3_000); continue
            }
            try {
                val steady = LiveScale.Steady()
                var misses = 0
                while (isActive) {
                    val r = LiveScale.poll(link, protocol, s.liveScaleUnit, s.liveScaleDecimals, misses)
                    if (r == null) {
                        misses++
                        // La báscula USB directa solo avisa cuando cambia el peso: si ya dijo algo, sigue valiendo.
                        val quiet = protocol == LiveScale.HID && _state.value.reading != null
                        if (misses >= 4 && !quiet) _state.value = Ui(Status.NO_ANSWER, message = "Revisa el cable y que esté encendida.", config = config)
                        if (misses >= 12 && !quiet) break // se vuelve a abrir
                    } else {
                        misses = 0
                        // Toledo, cuando se mueve, no dice el peso: se deja el último que se vio.
                        val prev = _state.value.reading
                        val reading = if (r.first.state == LiveScale.State.MOTION && r.first.weight == 0.0 && prev != null) r.first.copy(weight = prev.weight) else r.first
                        publish(steady.feed(reading, r.second), config)
                    }
                    delay(120)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = Ui(Status.ERROR, message = "Se perdió la conexión con la báscula.", config = config)
            } finally {
                runCatching { link.close() }
            }
            delay(1_000)
        }
    }

    // ---------- Báscula que escribe como teclado ----------

    /** La báscula "escribió" un peso (rápido y con Enter). true si se tomó. */
    fun typed(text: String, s: AppSettings): Boolean {
        if (LiveScale.linkOf(s.liveScaleLink) != LiveScale.LINK_KEYB || !s.liveScaleOn) return false
        val r = LiveScale.parseTyped(text, s.liveScaleUnit, s.liveScaleDecimals) ?: return false
        if (!_state.value.keyboard) { key = keyOf(s); zero = 0.0; tare = 0.0 }
        // Cada peso escrito es uno nuevo, aunque sea igual al anterior.
        synchronized(this) { lastStable = null }
        publish(r, describe(s), keyboard = true)
        return true
    }

    // ---------- Botones de la caja ----------

    /** Cero: lo que hay ahora en la báscula queda como cero (y se quita la tara). Devuelve el aviso para la persona. */
    @Synchronized
    fun zeroNow(): String {
        val ui = _state.value
        val r = ui.reading ?: return "La báscula no está dando el peso."
        if (r.state == LiveScale.State.MOTION) return "Espera a que el peso se quede quieto."
        if (r.state == LiveScale.State.OVER) return "La báscula pasó su capacidad."
        zero = Scale.round3(r.weight); tare = 0.0; lastStable = null
        _state.value = ui.copy(zero = zero, tare = tare)
        return "Báscula en cero"
    }

    /** Tara: el envase que está en la báscula se resta de lo que se pese. Si ya había tara, se quita. */
    @Synchronized
    fun tareNow(): String {
        val ui = _state.value
        if (tare > 0) { tare = 0.0; lastStable = null; _state.value = ui.copy(tare = 0.0); return "Se quitó la tara" }
        val r = ui.zeroed ?: return "La báscula no está dando el peso."
        if (r.state == LiveScale.State.MOTION) return "Espera a que el peso se quede quieto."
        if (r.weight <= 0) return "Pon el envase en la báscula y toca Tara."
        tare = Scale.round3(r.weight); lastStable = null
        _state.value = ui.copy(tare = tare)
        return "Tara: ${Scale.fmt3(tare)} ${r.unit}"
    }

    // ---------- Detectar sola ----------

    /**
     * "Detectar sola": prueba cada forma de hablar con la báscula en esa conexión. Devuelve la que respondió (o null).
     * Se puede cancelar (cerrar la pantalla corta la búsqueda) y nunca traba la pantalla.
     */
    suspend fun detect(s: AppSettings, port: String, progress: (String) -> Unit): LiveScale.Found? {
        // Se suelta la conexión mientras se prueba.
        val running = synchronized(this) { val j = job; job = null; key = ""; j }
        running?.cancel()
        // Espera a que la lectura de ahora cierre el puerto (si no, la prueba no lo puede abrir).
        kotlinx.coroutines.withTimeoutOrNull(3_000) { running?.join() }
        delay(200)
        val link = LiveScale.linkOf(s.liveScaleLink)
        val net = link == LiveScale.LINK_NET
        val hid = link == LiveScale.LINK_USB && LiveScale.isHidPort(port)
        val cfg = s.copy(liveScalePort = port)
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val plan = when {
                hid -> listOf(LiveScale.Found(LiveScale.HID, s.liveScaleBaud, s.liveScaleFormat))
                net -> LiveScale.detectPlanNet()
                else -> LiveScale.detectPlan()
            }
            for ((i, f) in plan.withIndex()) {
                ensureActive()
                progress(
                    if (hid) "Probando la báscula USB…"
                    else if (net) "Probando ${LiveScale.brandShort(f.protocol)} (${i + 1} de ${plan.size})…"
                    else "Probando ${LiveScale.brandShort(f.protocol)} · ${f.baud} · ${f.format} (${i + 1} de ${plan.size})…",
                )
                val opened = try {
                    kotlinx.coroutines.withTimeoutOrNull(OPEN_TIMEOUT_MS) { open(cfg, f.baud, f.format) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } ?: continue
                val ok = try {
                    (0..1).any { ensureActive(); LiveScale.poll(opened, f.protocol, s.liveScaleUnit, 0, it) != null }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                } finally {
                    runCatching { opened.close() }
                }
                if (ok) return@withContext f
            }
            null
        }
    }

    private companion object {
        /** Tiempo para abrir la conexión en cada prueba (alcanza para tocar Aceptar en el permiso USB de Android). */
        const val OPEN_TIMEOUT_MS = 45_000L
    }
}
