package com.vitrinapos.server

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// ================= La fila de correos (incidente del 11/12) =================
// Ningún pedido espera a Resend: el correo se pone en la fila y el pedido contesta enseguida. Dos hilos lo envían; si Resend
// no contesta (o está ocupado), se intenta otra vez a los 10 s y al minuto, y después queda guardado en la base central
// (correo_pendiente, cifrado) para intentarlo solo cada vez más espaciado, hasta 48 horas. Al apagar el servidor, lo que
// estaba en la fila se guarda en la base: no se pierde. Sin la llave de Resend no hay nada que esperar (solo se anota en el
// registro) y se hace al momento, como antes.

/** Fila de correos: implementa [Mailer], así que se usa igual (send devuelve true cuando el correo quedó en la fila). */
class MailQueue(
    private val inner: Mailer,
    private val store: MailStore?,
    private val guard: Guard,
    private val workers: Int = 2,
    private val capacity: Int = 1_000,
    /** Esperas entre los intentos en memoria; después del último, el correo pasa a la base. */
    private val retryMs: List<Long> = listOf(10_000L, 60_000L),
    /** Cada cuánto se miran los correos guardados en la base que ya les toca. */
    private val rescueMs: Long = 30_000L,
    /** Espera antes del intento n desde la base (las pruebas la acortan). */
    private val dbDelay: (Int) -> Long = { delayFor(it) },
    private val clock: () -> Long = System::currentTimeMillis,
) : Mailer {
    private val log = LoggerFactory.getLogger("correo")

    /** Un correo por salir. [dbId]: su fila en correo_pendiente (si ya se guardó). */
    class Item(
        val to: String, val subject: String, val text: String, val created: Long, val tries: Int = 0, val dbId: Long? = null, val dbTries: Int = 0,
        /** Ya quedó guardado en la base: compartido con sus próximos intentos (al apagar no se guarda dos veces). */
        internal val saved: AtomicBoolean = AtomicBoolean(false),
    ) {
        fun next() = Item(to, subject, text, created, tries + 1, dbId, dbTries, saved)
    }

    private val queue = LinkedBlockingQueue<Item>(capacity)
    /** Esperando su próximo intento en memoria. */
    private val later: MutableSet<Item> = ConcurrentHashMap.newKeySet()
    /** Enviándose ahora. */
    private val inFlight: MutableSet<Item> = ConcurrentHashMap.newKeySet()
    private val started = AtomicBoolean(false)
    @Volatile private var stopping = false
    @Volatile private var stopped = false
    private val threads = mutableListOf<Thread>()
    private var timer: ScheduledExecutorService? = null
    private val sentCount = AtomicLong()
    private val lost = AtomicLong()

    override val configured: Boolean get() = inner.configured

    override fun send(to: String, subject: String, text: String): Boolean {
        // Sin Resend (solo se anota en el registro): no hay a quién esperar.
        if (!inner.configured) return inner.send(to, subject, text)
        val item = Item(to, subject, text, clock())
        if (!stopping && queue.offer(item)) { start(); return true }
        // La fila está llena o el servidor se está apagando: queda en la base y sale después.
        return persist(item, if (stopping) "El servidor se estaba apagando" else "La fila de correos estaba llena")
    }

    /**
     * Un intento ahora mismo, esperando la respuesta (solo el correo de prueba del panel, que quiere saber si Resend
     * funciona). Pasa por el mismo corte y el mismo límite de llamadas que la fila.
     */
    fun sendNow(to: String, subject: String, text: String): Boolean {
        if (!inner.configured) return inner.send(to, subject, text)
        return try {
            guard.call({ it == MailResult.RETRY }) { inner.deliver(to, subject, text) } == MailResult.SENT
        } catch (e: ServiceDown) { throw e } catch (e: Exception) { log.warn("No se pudo enviar el correo de prueba: {}", e.toString()); false }
    }

    /** Arranca los hilos (la primera vez que hace falta; el servidor la llama al arrancar para mandar lo que quedó guardado). */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        repeat(workers) { i -> threads += Thread({ work() }, "correo-${i + 1}").apply { isDaemon = true; start() } }
        timer = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "correo-reloj").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay({ runCatching { rescue() }.onFailure { e -> log.warn("No se pudieron leer los correos guardados: {}", e.toString()) } },
                minOf(5_000L, rescueMs), rescueMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun work() {
        while (!stopped) {
            val item = try { queue.poll(500, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { break } ?: continue
            inFlight += item
            try { attempt(item) } finally { inFlight -= item }
        }
    }

    private fun attempt(item: Item) {
        val r = try {
            guard.call({ it == MailResult.RETRY }) { inner.deliver(item.to, item.subject, item.text) }
        } catch (e: ServiceDown) {
            MailResult.RETRY
        } catch (e: Exception) {
            log.warn("No se pudo enviar el correo (intento {}): {}", item.tries + 1, e.toString())
            MailResult.RETRY
        }
        when (r) {
            MailResult.SENT -> { sentCount.incrementAndGet(); item.dbId?.let { id -> runCatching { store?.delete(id) } } }
            MailResult.FAILED -> {
                lost.incrementAndGet()
                log.warn("Un correo no se envió: Resend no lo aceptó (no se repite)")
                item.dbId?.let { id -> runCatching { store?.delete(id) } }
            }
            MailResult.RETRY -> retryLater(item)
        }
    }

    private fun retryLater(item: Item) {
        val next = item.next()
        val t = timer
        if (item.dbId == null && next.tries <= retryMs.size && !stopping && t != null) {
            later += next
            try {
                t.schedule(Runnable { if (later.remove(next)) requeue(next) }, retryMs[next.tries - 1], TimeUnit.MILLISECONDS)
                return
            } catch (e: Exception) { later.remove(next) }
        }
        persist(next, "Resend no contestó")
    }

    private fun requeue(item: Item) {
        if (stopping || !queue.offer(item)) persist(item, if (stopping) "El servidor se estaba apagando" else "La fila de correos estaba llena")
    }

    /** Lo guarda en la base para más tarde (una sola vez por intento). false si no se pudo guardar (se pierde, queda en el registro). */
    private fun persist(item: Item, why: String): Boolean {
        if (!item.saved.compareAndSet(false, true)) return true
        val st = store ?: run { lost.incrementAndGet(); log.error("Un correo no se pudo enviar ni guardar ({})", why); return false }
        return try {
            val id = item.dbId
            if (id == null) st.add(item, dbDelay(0), why)
            else if (clock() - item.created > MAX_AGE_MS) {
                st.delete(id); lost.incrementAndGet()
                log.warn("Un correo se descartó: pasaron 48 horas sin poder enviarlo")
            } else st.retry(id, item.dbTries + 1, dbDelay(item.dbTries + 1), why)
            true
        } catch (e: Exception) {
            lost.incrementAndGet()
            log.error("Un correo no se pudo enviar ni guardar ({}): {}", why, e.toString())
            false
        }
    }

    /** Los correos guardados que ya les toca vuelven a la fila (los que caben). */
    private fun rescue() {
        val st = store ?: return
        if (stopping) return
        val room = capacity - queue.size - 10
        if (room <= 0) return
        for (item in st.claimDue(minOf(50, room), LEASE_MS)) requeue(item)
    }

    /** Lo que hay en la fila (para Vigilancia). Sin [withSaved] no pregunta a la base (el volcado de hilos, que no debe esperarla). */
    fun info(withSaved: Boolean = true): QueueInfo {
        val db = if (!withSaved) null else store?.let { runCatching { it.stats() }.getOrNull() }
        val mem = queue.toList() + later + inFlight
        val oldest = (mem.map { it.created } + listOfNotNull(db?.second)).minOrNull()
        return QueueInfo("correo", "Correos por salir", mem.count { it.dbId == null }, db?.first ?: 0,
            oldest?.let { (clock() - it).coerceAtLeast(0) } ?: 0, lost.get())
    }

    /** Para las pruebas: espera a que no quede nada en memoria (ni enviándose ni esperando su próximo intento). */
    fun drain(timeoutMs: Long = 10_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (queue.isEmpty() && later.isEmpty() && inFlight.isEmpty()) return true
            Thread.sleep(20)
        }
        return false
    }

    /** Correos enviados desde que arrancó (para las pruebas y el registro). */
    val sent: Long get() = sentCount.get()

    /**
     * Al apagar: no se aceptan más en memoria (lo nuevo va directo a la base), los que se están enviando tienen hasta
     * [waitMs] para terminar y todo lo que quede (en la fila, esperando o sin terminar) se guarda en la base.
     * Devuelve cuántos se guardaron.
     */
    fun stop(waitMs: Long = 2_500): Int {
        stopping = true
        timer?.shutdownNow()
        val end = System.currentTimeMillis() + waitMs
        while (inFlight.isNotEmpty() && System.currentTimeMillis() < end) Thread.sleep(25)
        stopped = true
        threads.forEach { it.interrupt() }
        val left = ArrayList<Item>()
        queue.drainTo(left)
        left += later.toList(); later.clear()
        // Los que todavía se están enviando también se guardan: mejor un correo repetido que uno perdido.
        left += inFlight.toList()
        var n = 0
        for (item in left) if (!item.saved.get() && persist(item, "El servidor se apagó antes de enviarlo")) n++
        if (n > 0) log.info("Al apagar quedaron {} correos guardados para enviarlos al volver", n)
        return n
    }

    companion object {
        /** Mientras uno envía un correo guardado, nadie más lo toma. */
        const val LEASE_MS = 10 * 60_000L
        /** Un correo que no sale en 48 horas se descarta (un código para entrar ya no sirve; un recibo, se ve en la app). */
        const val MAX_AGE_MS = 48 * 3_600_000L

        /** Espera antes del intento [n] desde la base: 2, 5, 15, 30 y después cada 60 minutos. */
        fun delayFor(n: Int): Long = listOf(2L, 5L, 15L, 30L, 60L).getOrElse(n) { 60L } * 60_000L
    }
}

/** Los correos guardados en la base central (correo_pendiente), cifrados con la llave maestra. */
class MailStore(private val control: ControlStore, private val key: ByteArray) {
    private val log = LoggerFactory.getLogger("correo")

    private fun seal(i: MailQueue.Item): String = Base64.getEncoder().encodeToString(ServerPlatform.seal(key, buildJsonObject {
        put("para", i.to); put("asunto", i.subject); put("texto", i.text); put("creado", i.created)
    }.toString().toByteArray()))

    private fun open(id: Long, raw: String, tries: Int): MailQueue.Item {
        val j = Json.parseToJsonElement(String(ServerPlatform.open(key, Base64.getDecoder().decode(raw)))).jsonObject
        return MailQueue.Item(j.s("para"), j.s("asunto"), j.s("texto"), j["creado"]!!.jsonPrimitive.long, 0, id, tries)
    }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun interval(ms: Long) = "$ms milliseconds"

    fun add(i: MailQueue.Item, delayMs: Long, why: String): Long = control.txOwn { c ->
        c.q("INSERT INTO correo_pendiente(datos, proximo, creado, error) VALUES (?, now() + ?::interval, ?, ?) RETURNING id",
            seal(i), interval(delayMs), java.sql.Timestamp(i.created), why.take(300)) { it.getLong(1) }.single()
    }

    fun retry(id: Long, tries: Int, delayMs: Long, why: String) {
        control.txOwn { c -> c.u("UPDATE correo_pendiente SET intentos = ?, proximo = now() + ?::interval, error = ? WHERE id = ?", tries, interval(delayMs), why.take(300), id) }
    }

    fun delete(id: Long) { control.txOwn { c -> c.u("DELETE FROM correo_pendiente WHERE id = ?", id) } }

    /** Toma hasta [limit] correos que ya les toca y los aparta [leaseMs] (si el servidor se cae enviándolos, se retoman después). */
    fun claimDue(limit: Int, leaseMs: Long): List<MailQueue.Item> {
        val rows = control.txOwn { c ->
            c.q("""UPDATE correo_pendiente SET proximo = now() + ?::interval WHERE id IN
                   (SELECT id FROM correo_pendiente WHERE proximo <= now() ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED)
                   RETURNING id, datos, intentos""", interval(leaseMs), limit) { Triple(it.getLong(1), it.getString(2), it.getInt(3)) }
        }
        return rows.mapNotNull { (id, raw, tries) ->
            runCatching { open(id, raw, tries) }.getOrElse {
                // No se puede abrir (otra llave maestra): no hay forma de enviarlo.
                log.warn("Un correo guardado no se pudo abrir y se descartó: {}", it.toString())
                runCatching { delete(id) }
                null
            }
        }
    }

    /** Cuántos hay guardados y cuándo se pidió el más viejo. */
    fun stats(): Pair<Int, Long?> = control.txOwn { c ->
        c.q("SELECT COUNT(*), MIN(creado) FROM correo_pendiente") { it.getInt(1) to it.getTimestamp(2)?.time }.single()
    }
}
