package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.LiveScale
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

/**
 * Báscula conectada a la caja (1.69): abre el puerto mientras alguien la usa (la ventana de pesar o Ajustes),
 * le pide el peso varias veces por segundo y lo publica. Si se desconecta, vuelve a intentar sola.
 * Al dejar de usarla, cierra el puerto a los 20 segundos (por si se pesa otra cosa enseguida).
 */
class LiveScaleService(private val platform: Platform, private val scope: CoroutineScope) {
    enum class Status { OFF, CONNECTING, OK, NO_ANSWER, ERROR }
    data class Ui(val status: Status, val reading: LiveScale.Reading? = null, val message: String = "", val config: String = "")

    private val _state = MutableStateFlow(Ui(Status.OFF))
    val state: StateFlow<Ui> = _state.asStateFlow()

    private var job: Job? = null
    private var idle: Job? = null
    private var users = 0
    private var key = ""

    private fun keyOf(s: AppSettings) = listOf(s.liveScalePort, s.liveScaleProto, s.liveScaleBaud, s.liveScaleFormat, s.liveScaleUnit, s.liveScaleDecimals).joinToString("|")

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
        if (users == 0 && job == null) return
        job?.cancel(); job = null; key = ""
        start(s)
    }

    @Synchronized
    private fun stopNow() {
        if (users > 0) return
        job?.cancel(); job = null; key = ""
        _state.value = Ui(Status.OFF)
    }

    private fun start(s: AppSettings) {
        val k = keyOf(s)
        if (job?.isActive == true && k == key) return
        job?.cancel()
        key = k
        _state.value = Ui(Status.CONNECTING, message = "Conectando con la báscula…")
        val config = "${LiveScale.shortName(s.liveScaleProto)} · ${s.liveScalePortName.ifBlank { s.liveScalePort }.substringBefore(" · ")} · ${s.liveScaleBaud}"
        job = scope.launch(Dispatchers.IO) { loop(s, config) }
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.loop(s: AppSettings, config: String) {
        if (s.liveScalePort.isBlank()) { _state.value = Ui(Status.ERROR, message = "Elige el puerto donde está conectada la báscula.", config = config); return }
        while (isActive) {
            // "No responde" se queda a la vista mientras se reintenta (no vuelve a "Conectando…").
            if (_state.value.status == Status.OFF) _state.value = Ui(Status.CONNECTING, message = "Conectando con la báscula…", config = config)
            val link = try { platform.openSerial(s.liveScalePort, s.liveScaleBaud, s.liveScaleFormat) } catch (e: Exception) {
                _state.value = Ui(Status.ERROR, message = e.message ?: "No se pudo abrir la báscula.", config = config)
                delay(3_000); continue
            }
            try {
                val steady = LiveScale.Steady()
                var misses = 0
                while (isActive) {
                    val r = LiveScale.poll(link, s.liveScaleProto, s.liveScaleUnit, s.liveScaleDecimals)
                    if (r == null) {
                        misses++
                        if (misses >= 4) _state.value = Ui(Status.NO_ANSWER, message = "Revisa el cable y que esté encendida.", config = config)
                        if (misses >= 12) break // se vuelve a abrir el puerto
                    } else {
                        misses = 0
                        // Toledo, cuando se mueve, no dice el peso: se deja el último que se vio.
                        val prev = _state.value.reading
                        val reading = if (r.first.state == LiveScale.State.MOTION && r.first.weight == 0.0 && prev != null) r.first.copy(weight = prev.weight) else r.first
                        _state.value = Ui(Status.OK, steady.feed(reading, r.second), config = config)
                    }
                    delay(120)
                }
            } catch (e: Exception) {
                _state.value = Ui(Status.ERROR, message = "Se perdió la conexión con la báscula.", config = config)
            } finally {
                runCatching { link.close() }
            }
            delay(1_000)
        }
    }

    /** "Detectar sola": prueba cada forma de hablar en ese puerto. Devuelve la que respondió (o null). */
    suspend fun detect(port: String, unit: String, progress: (String) -> Unit): LiveScale.Found? {
        // Se suelta el puerto mientras se prueba.
        val running = synchronized(this) { val j = job; job = null; key = ""; j }
        running?.cancel()
        // Espera a que la lectura de ahora cierre el puerto (si no, la prueba no lo puede abrir).
        kotlinx.coroutines.withTimeoutOrNull(3_000) { running?.join() }
        delay(200)
        // Se puede cancelar (cerrar la ventana corta la búsqueda): entre una prueba y otra se revisa, y abrir el puerto
        // (en Android puede quedar esperando el permiso USB) tiene tiempo límite, sin bloquear el hilo.
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val plan = LiveScale.detectPlan()
            for ((i, f) in plan.withIndex()) {
                ensureActive()
                progress("Probando ${LiveScale.shortName(f.protocol)} · ${f.baud} · ${f.format} (${i + 1} de ${plan.size})…")
                val link = try {
                    kotlinx.coroutines.withTimeoutOrNull(OPEN_TIMEOUT_MS) { platform.openSerial(port, f.baud, f.format) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } ?: continue
                val ok = try {
                    (1..2).any { ensureActive(); LiveScale.poll(link, f.protocol, unit) != null }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                } finally {
                    runCatching { link.close() }
                }
                if (ok) return@withContext f
            }
            null
        }
    }

    private companion object {
        /** Tiempo para abrir el puerto en cada prueba (alcanza para tocar Aceptar en el permiso USB de Android). */
        const val OPEN_TIMEOUT_MS = 45_000L
    }
}
