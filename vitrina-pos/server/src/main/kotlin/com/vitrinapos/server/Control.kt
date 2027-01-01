package com.vitrinapos.server

import kotlinx.coroutines.flow.update
import com.vitrinapos.net.*
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

@Serializable
data class PlanInfo(
    val id: String, val name: String, val monthly: Long, val yearly: Long, val maxDevices: Int, val maxUsers: Int, val modules: List<String>, val maxBranches: Int = 1,
    /** Para quién es (se muestra al crear la cuenta). */
    val description: String = "",
    /** Se ofrece al crear la cuenta. Un plan oculto sigue valiendo para los negocios que ya lo tienen. */
    val public: Boolean = true,
    /** Espacio para fotos de cada negocio, en MB (0 = sin límite). */
    val maxPhotosMb: Int = 500,
    /** Tipo de negocio del plan: GENERAL, PHARMACY, CARWASH o SPA (al registrarse, cada uno ve solo los de su tipo). */
    val kind: String = PlanKinds.GENERAL,
    /** El que sale marcado como recomendado entre los de su tipo. */
    val recommended: Boolean = false,
)

/** Tipos de plan: los negocios especializados tienen sus propios planes. */
object PlanKinds {
    const val GENERAL = "GENERAL"
    val SPECIAL = listOf("PHARMACY", "CARWASH", "SPA")
    /** El tipo de plan que le toca a un tipo de negocio. */
    fun of(businessType: String?): String = businessType?.takeIf { it in SPECIAL } ?: GENERAL
}

/** Un aviso que se le dio al dueño de Vitrina POS (2.7g). */
@Serializable
data class AlertInfo(val id: Long, val kind: String, val title: String, val detail: String, val at: Long, val resolvedAt: Long? = null, val sent: Boolean = false)

/** Errores iguales juntos, para el panel. */
@Serializable
data class AppErrorGroup(
    val fingerprint: String, val type: String, val where: String, val screen: String, val count: Int, val devices: Int,
    val businesses: List<String>, val versions: List<String>, val platforms: List<String>, val first: Long, val last: Long,
    val resolved: Boolean, val stack: String = "", val models: List<String> = emptyList(),
)

/** La versión mínima guardada: versión, desde cuándo (ms) y el mensaje. */
data class MinVersionRow(val version: String? = null, val deadline: Long? = null, val message: String = "")

/** Equipos de un negocio con una versión de la app ('' = todavía no se sabe). */
data class DeviceVersionRow(val version: String, val businessId: Long, val business: String, val whatsapp: String, val devices: Int, val lastUse: Long)

@Serializable
data class Account(val id: Long, val email: String, val name: String, val mustChange: Boolean)

@Serializable
data class Business(
    val id: Long, val accountId: Long, val name: String, val type: String, val suspended: Boolean,
    /** Si está suspendido, por qué: [Suspension.PAY] (falta de pago: se reactiva al pagar) u [Suspension.OTHER]. Vacío si no. */
    val suspendedReason: String = "",
    /** Desde cuándo está suspendido (null si no lo está o no se sabe). */
    val suspendedSince: Long? = null,
)

@Serializable
data class Subscription(
    val planId: String, val trialUntil: Long?, val paidUntil: Long?, val period: String,
    /** Cambiar de plan (V30): el plan al que baja el día que termina lo pagado (null = ninguno). */
    val scheduledPlan: String? = null,
)

/** Tarjeta guardada para la renovación automática (el token viene cifrado: lo abre [AutoRenew]). */
data class SavedCard(
    val businessId: Long, val provider: String, val sealedToken: String, val brand: String, val last4: String, val expires: String,
    val months: Int, val active: Boolean, val reason: String, val consentText: String, val consentIp: String, val consentAt: Long,
)

/** Un intento de cobro automático. */
data class AutoCharge(
    val id: Long, val businessId: Long, val until: Long, val attempt: Int, val order: String, val paypalOrder: String, val paymentId: Long?,
    val provider: String, val card: String, val amount: Long, val months: Int, val state: String, val reason: String, val at: Long, val updated: Long,
)


/** Base de control (PostgreSQL): cuentas, negocios, planes, suscripciones y equipos. */
/** Códigos de "Olvidé mi contraseña" por cuenta en 24 horas, y fallos por cuenta en 24 horas (seguridad, fase 1). */
const val RESET_CODES_PER_DAY = 6
const val RESET_FAILS_PER_DAY = 20

class ControlStore(
    jdbcUrl: String,
    /** Conexiones a la vez (los pedidos corren en hasta 96 hilos; casi todos usan la base solo un instante). */
    poolSize: Int = 16,
    /** Lo más que un pedido espera una conexión libre: después contesta 503 "ocupado" en vez de quedarse trabado. */
    connectionTimeoutMs: Long = 10_000,
) : AutoCloseable {
    private val ds = HikariDataSource(HikariConfig().apply {
        this.jdbcUrl = jdbcUrl
        maximumPoolSize = poolSize
        poolName = "control"
        connectionTimeout = connectionTimeoutMs
        validationTimeout = minOf(5_000L, connectionTimeoutMs).coerceAtLeast(250L)
        // Una conexión prestada más de 60 s sin devolver queda en el registro (WARN) con el lugar del código que la pidió.
        leakDetectionThreshold = 60_000
        // Incidente del 11/12: nada en PostgreSQL espera sin límite (una consulta, un candado de fila, una transacción abierta).
        // Si la red con PostgreSQL se corta a mitad de una respuesta, el controlador se rinde a los 5 minutos.
        addDataSourceProperty("socketTimeout", "300")
        addDataSourceProperty("connectTimeout", "10")
        addDataSourceProperty("options", "-c statement_timeout=60000 -c lock_timeout=15000 -c idle_in_transaction_session_timeout=300000")
    })

    /** Datos en memoria (2.7d): se declara antes de migrar, que ya escribe. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Any?>>()

    /** Transacciones abiertas en este hilo: un banco, el correo o WhatsApp nunca se llaman dentro de una (ver [Salidas]). */
    private val inTx: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }
    fun inTransaction(): Boolean = inTx.get() > 0

    init { migrate() }

    override fun close() = ds.close()

    /** ¿La base central da una conexión y contesta? (vigía interno). Lanza si no. */
    fun ping() { ds.connection.use { c -> c.createStatement().use { it.execute("SELECT 1") } } }

    /** Cómo está el grupo de conexiones (para el volcado de hilos y el registro). */
    fun poolStats(): String = runCatching {
        val p = ds.hikariPoolMXBean
        "Conexiones a PostgreSQL: ${p.activeConnections} prestadas, ${p.idleConnections} libres, ${p.totalConnections} abiertas de ${ds.maximumPoolSize}, ${p.threadsAwaitingConnection} hilos esperando una"
    }.getOrElse { "Conexiones a PostgreSQL: no se pudo leer ($it)" }

    fun <T> tx(block: (Connection) -> T): T = ds.connection.use { c ->
        c.autoCommit = false
        inTx.set(inTx.get() + 1)
        try { block(c).also { c.commit(); cache.clear() } } catch (e: Throwable) { c.rollback(); throw e } finally { inTx.set(inTx.get() - 1) }
    }

    /**
     * Una transacción en tablas que no se guardan en memoria (las cuentas de los clientes de Vitrina Pedidos): no borra lo
     * guardado de los negocios, los planes y los equipos (un cliente que entra no debe hacer que todo se vuelva a leer).
     */
    fun <T> txOwn(block: (Connection) -> T): T = ds.connection.use { c ->
        c.autoCommit = false
        inTx.set(inTx.get() + 1)
        try { block(c).also { c.commit() } } catch (e: Throwable) { c.rollback(); throw e } finally { inTx.set(inTx.get() - 1) }
    }

    private fun <T> q(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> = ds.connection.use { c -> c.q(sql, *args, map = map) }
    /** Toda escritura borra lo guardado en memoria: lo siguiente se lee de la base (2.7d). */
    private fun u(sql: String, vararg args: Any?): Int = ds.connection.use { c -> c.u(sql, *args) }.also { cache.clear() }

    // ---------- Datos en memoria (2.7d) ----------
    // Cada pedido de un equipo consulta su equipo, el negocio, el plan, la suscripción y los módulos. Se guardan 30 s;
    // cualquier cambio en esta base los borra (quitar un equipo o cambiar el plan se nota enseguida).


    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String, load: () -> T): T {
        val now = System.currentTimeMillis()
        cache[key]?.let { (at, v) -> if (now - at < CACHE_MS) return v as T }
        return load().also { cache[key] = now to it }
    }

    /** Borra lo guardado en memoria (para quien cambia la base por fuera, como las pruebas). */
    fun forgetCache() = cache.clear()

    // ---------- Aviso de plan cambiado ----------
    // Un pago aprobado, el panel que cambia el plan, la fecha pagada, la prueba, los módulos o la suspensión: los equipos del
    // negocio que esperan cambios (/v1/cambios) responden enseguida con el plan nuevo, sin esperar a renovar su ficha.

    private val planRevs = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.flow.MutableStateFlow<Long>>()

    /** Sube cada vez que cambia algo del plan de [businessId]. */
    fun planRevision(businessId: Long): kotlinx.coroutines.flow.StateFlow<Long> = planRevs.getOrPut(businessId) { kotlinx.coroutines.flow.MutableStateFlow(0L) }

    fun planTouched(businessId: Long) { planRevs[businessId]?.update { it + 1 } }

    // ---------- Migraciones ----------

    private fun migrate() = tx { c ->
        // Las migraciones (al arrancar) pueden tardar más que una consulta normal: sin los límites de cada pedido.
        c.createStatement().use { it.execute("SET LOCAL statement_timeout = 0; SET LOCAL lock_timeout = 0") }
        c.createStatement().use { it.execute("CREATE TABLE IF NOT EXISTS esquema (version INT PRIMARY KEY, aplicado TIMESTAMPTZ NOT NULL DEFAULT now())") }
        // Una sola instancia aplica las migraciones a la vez.
        c.createStatement().use { it.execute("LOCK TABLE esquema IN EXCLUSIVE MODE") }
        val done = c.q("SELECT version FROM esquema") { it.getInt(1) }.toSet()
        for ((version, file) in MIGRATIONS) {
            if (version in done) continue
            val sql = javaClass.getResource("/db/$file")!!.readText()
            c.createStatement().use { it.execute(sql) }
            c.u("INSERT INTO esquema(version) VALUES (?)", version)
        }
    }

    // ---------- Catálogo en línea: "Cómo le va a tu catálogo" (solo cuentas por día) ----------
    // No pasan por lo guardado en memoria (son muchas escrituras pequeñas y no cambian negocios, planes ni equipos).

    private fun uOwn(sql: String, vararg args: Any?): Int = ds.connection.use { c -> c.u(sql, *args) }

    /** Suma uno a lo del día: "visitas", "whatsapp", "pedir" o "vistas" (con el producto de la ficha). */
    fun catalogHit(business: Long, day: java.sql.Date, kind: String, product: Long?) {
        val col = when (kind) { "visitas", "whatsapp", "pedir", "vistas" -> kind; else -> return }
        uOwn("INSERT INTO catalogo_dia(negocio_id, dia, $col) VALUES (?, ?, 1) ON CONFLICT (negocio_id, dia) DO UPDATE SET $col = catalogo_dia.$col + 1", business, day)
        if (col == "vistas" && product != null)
            uOwn("INSERT INTO catalogo_vista(negocio_id, dia, producto_id, n) VALUES (?, ?, ?, 1) ON CONFLICT (negocio_id, dia, producto_id) DO UPDATE SET n = catalogo_vista.n + 1",
                business, day, product)
    }

    /** Lo de [from] en adelante: visitas, WhatsApp, pedir, fichas y los productos más vistos (id → veces). */
    fun catalogTotals(business: Long, from: java.sql.Date, top: Int): Pair<List<Int>, List<Pair<Long, Int>>> {
        val sums = q("SELECT COALESCE(SUM(visitas), 0), COALESCE(SUM(whatsapp), 0), COALESCE(SUM(pedir), 0), COALESCE(SUM(vistas), 0) FROM catalogo_dia WHERE negocio_id = ? AND dia >= ?",
            business, from) { listOf(it.getInt(1), it.getInt(2), it.getInt(3), it.getInt(4)) }.firstOrNull() ?: listOf(0, 0, 0, 0)
        val most = q("SELECT producto_id, SUM(n) AS t FROM catalogo_vista WHERE negocio_id = ? AND dia >= ? GROUP BY producto_id ORDER BY t DESC, producto_id LIMIT ?",
            business, from, top) { it.getLong(1) to it.getInt(2) }
        return sums to most
    }

    /** Borra lo de antes de [before] (se guardan unos 90 días). */
    fun catalogPurge(before: java.sql.Date) {
        uOwn("DELETE FROM catalogo_dia WHERE dia < ?", before)
        uOwn("DELETE FROM catalogo_vista WHERE dia < ?", before)
    }

    // ---------- WhatsApp automático (V23) ----------

    /** Un mensaje que salió (o que Meta no aceptó): sin su texto ni el teléfono completo. Devuelve su id. */
    fun waLog(business: Long, wamid: String?, template: String, toLast4: String, fiadoId: Long?, who: String, status: String, detail: String = ""): Long =
        q("INSERT INTO whatsapp_envio(negocio_id, wamid, plantilla, para, fiado_id, quien, estado, detalle) VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
            business, wamid?.take(200), template.take(60), toLast4.takeLast(4), fiadoId, who.take(80), status.take(20), detail.take(300)) { it.getLong(1) }.first()

    data class WaSend(val id: Long, val business: Long, val template: String, val fiadoId: Long?, val status: String)

    /** Un mensaje de este negocio por el número que le dio Meta (null si no es suyo). */
    fun waFind(business: Long, wamid: String): WaSend? =
        q("SELECT id, negocio_id, plantilla, fiado_id, estado FROM whatsapp_envio WHERE wamid = ? AND negocio_id = ?", wamid, business) {
            WaSend(it.getLong(1), it.getLong(2), it.getString(3), (it.getObject(4) as? Number)?.toLong(), it.getString(5))
        }.firstOrNull()

    /** Lo que avisa Meta de un mensaje (entregado, leído, no llegó). */
    fun waSetStatus(id: Long, status: String, detail: String) {
        uOwn("UPDATE whatsapp_envio SET estado = ?, detalle = CASE WHEN ? = '' THEN detalle ELSE ? END, cambiado = now() WHERE id = ?", status.take(20), detail.take(300), detail.take(300), id)
    }

    /** Los mensajes que Meta aceptó desde [from] (para "Este mes: N mensajes"). */
    fun waCount(business: Long, from: Timestamp): Int =
        q("SELECT COUNT(*) FROM whatsapp_envio WHERE negocio_id = ? AND creado >= ? AND wamid IS NOT NULL", business, from) { it.getInt(1) }.first()

    /** Los últimos envíos de un negocio (para las pruebas y el diagnóstico). */
    fun waSends(business: Long, limit: Int = 50): List<Pair<String, String>> =
        q("SELECT plantilla, estado FROM whatsapp_envio WHERE negocio_id = ? ORDER BY id DESC LIMIT ?", business, limit) { it.getString(1) to it.getString(2) }

    /** Se guardan unos 13 meses. */
    fun waPurge(before: Timestamp) {
        uOwn("DELETE FROM whatsapp_envio WHERE creado < ?", before)
        uOwn("DELETE FROM whatsapp_cita WHERE creado < ?", before)
    }

    // ---------- Tasa del dólar automática (V28) ----------

    /** Una tasa leída: el día, de dónde, la tasa (centavos de RD$ por US$1, sin el margen) y cuándo se leyó. */
    data class DollarReading(val day: java.time.LocalDate, val source: String, val rate: Long, val at: Long)

    /** Guarda la tasa leída del día (si ya había una de ese día y esa fuente, queda la nueva). */
    fun saveDollarRate(day: java.time.LocalDate, source: String, rate: Long, at: Long) {
        uOwn("INSERT INTO tasa_dolar(dia, fuente, tasa, leida) VALUES (?, ?, ?, ?) ON CONFLICT (dia, fuente) DO UPDATE SET tasa = EXCLUDED.tasa, leida = EXCLUDED.leida",
            java.sql.Date.valueOf(day), source, rate, Timestamp(at))
    }

    /** Las últimas [limit] tasas leídas de [source], de la más nueva a la más vieja. */
    fun dollarRates(source: String, limit: Int = 5): List<DollarReading> =
        q("SELECT dia, fuente, tasa, leida FROM tasa_dolar WHERE fuente = ? ORDER BY dia DESC LIMIT ?", source, limit) {
            DollarReading(it.getDate(1).toLocalDate(), it.getString(2), it.getLong(3), it.getTimestamp(4).time)
        }

    // ---------- Recordatorios de las citas de masajes por WhatsApp (V27) ----------

    /**
     * Aparta el recordatorio [kind] de la cita [cita] para su hora [start] (antes de mandarlo). Devuelve el id de la fila, o
     * null si ya estaba apartado (ya salió, está en la fila o no se pudo): así nunca sale dos veces.
     */
    fun waApptClaim(business: Long, cita: Long, kind: String, start: Long): Long? =
        q("INSERT INTO whatsapp_cita(negocio_id, cita_id, tipo, inicio) VALUES (?, ?, ?, ?) ON CONFLICT (negocio_id, cita_id, tipo, inicio) DO NOTHING RETURNING id",
            business, cita, kind.take(20), start) { it.getLong(1) }.firstOrNull()

    /** Cómo le fue al recordatorio apartado: enviado (con su wamid), fila o error (con su detalle). */
    fun waApptSet(id: Long, status: String, wamid: String? = null, detail: String = "") {
        uOwn("UPDATE whatsapp_cita SET estado = ?, wamid = COALESCE(?, wamid), detalle = ? WHERE id = ?", status.take(20), wamid?.take(200), detail.take(300), id)
    }

    /** La cita a la que pertenece un recordatorio que mandó la nube (para las respuestas con los botones). */
    fun waApptByWamid(business: Long, wamid: String): Long? =
        q("SELECT cita_id FROM whatsapp_cita WHERE wamid = ? AND negocio_id = ?", wamid, business) { it.getLong(1) }.firstOrNull()

    data class WaApptRow(val cita: Long, val kind: String, val status: String, val at: Long)

    /**
     * Los recordatorios de las citas que empiezan entre [from] y [to]: el tipo, cómo van (en Meta: sent, delivered, read,
     * failed; o el estado de la fila: pendiente, fila, error) y cuándo salieron.
     */
    fun waApptSends(business: Long, from: Long, to: Long): List<WaApptRow> =
        q("SELECT c.cita_id, c.tipo, CASE WHEN c.estado = 'enviado' THEN COALESCE(e.estado, 'sent') ELSE c.estado END, c.creado FROM whatsapp_cita c " +
            "LEFT JOIN whatsapp_envio e ON e.wamid = c.wamid AND e.negocio_id = c.negocio_id WHERE c.negocio_id = ? AND c.inicio >= ? AND c.inicio < ? ORDER BY c.id",
            business, from, to) { WaApptRow(it.getLong(1), it.getString(2), it.getString(3), it.getTimestamp(4).time) }

    // ---------- Planes ----------

    fun plans(): List<PlanInfo> = cached("planes") { loadPlans() }

    private fun loadPlans(): List<PlanInfo> = q("SELECT id, nombre, precio_mensual, precio_anual, max_equipos, max_usuarios, max_sucursales, descripcion, publico, max_fotos_mb, tipo, recomendado FROM plan WHERE activo ORDER BY orden, id") {
        PlanInfo(it.getString(1), it.getString(2), it.getLong(3), it.getLong(4), it.getInt(5), it.getInt(6), emptyList(), it.getInt(7), it.getString(8), it.getBoolean(9), it.getInt(10), it.getString(11), it.getBoolean(12))
    }.map { p -> p.copy(modules = q("SELECT modulo FROM plan_modulo WHERE plan_id = ? ORDER BY modulo", p.id) { it.getString(1) }) }

    fun plan(id: String): PlanInfo? = plans().firstOrNull { it.id == id }

    fun setPlanPrices(id: String, monthly: Long, yearly: Long) = u("UPDATE plan SET precio_mensual = ?, precio_anual = ? WHERE id = ?", monthly, yearly, id)

    fun setPlanLimits(id: String, devices: Int, users: Int, branches: Int) =
        u("UPDATE plan SET max_equipos = ?, max_usuarios = ?, max_sucursales = ? WHERE id = ?", devices, users, branches, id)

    /** Todos los planes, también los inactivos (para no repetir un código). */
    fun allPlanIds(): Set<String> = q("SELECT id FROM plan") { it.getString(1) }.toSet()

    fun setPlanPhotos(id: String, mb: Int) = u("UPDATE plan SET max_fotos_mb = ? WHERE id = ?", mb, id)

    // ---------- Cobros (2.8) ----------

    fun addPayment(business: Long, plan: String, months: Int, amount: Long, method: String, reference: String, receipt: String, state: String = "pendiente"): Long =
        q("INSERT INTO pago(negocio_id, plan_id, meses, monto, metodo, referencia, comprobante, estado) VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
            business, plan, months, amount, method, reference.take(80), receipt, state) { it.getLong(1) }.first().also { cache.clear() }

    private val paySelect = "SELECT p.id, p.negocio_id, n.nombre, p.plan_id, p.meses, p.monto, p.metodo, p.referencia, p.estado, p.comprobante, p.nota, p.hasta, p.creado, p.resuelto, p.tarjeta, p.monto_usd, p.orden, p.automatico, p.plan_cambio FROM pago p JOIN negocio n ON n.id = p.negocio_id"
    private fun payRow(it: ResultSet) = PaymentInfo(it.getLong(1), it.getLong(2), it.getString(3), it.getString(4), it.getInt(5), it.getLong(6), it.getString(7),
        it.getString(8), it.getString(9), it.getString(10).isNotBlank(), it.getString(11), it.getTimestamp(12)?.time, it.getTimestamp(13).time, it.getTimestamp(14)?.time,
        it.getString(15), it.getLong(16), it.getString(17), it.getBoolean(18), changeTo = it.getString(19))

    // ---------- Renovación automática (Cobros 2) ----------

    /** El dueño marcó "Guardar la tarjeta" en la página del pago: se anota con su IP y el texto que vio. */
    fun setPaymentSave(id: Long, save: Boolean, ip: String, text: String) =
        u("UPDATE pago SET guardar = ?, guardar_ip = ?, guardar_texto = ? WHERE id = ? AND estado = 'en_linea'", save, ip.take(60), text.take(400), id)
    /** Si el dueño pidió guardar la tarjeta en ese pago: (IP, texto aceptado) o null. */
    fun paymentSave(id: Long): Pair<String, String>? =
        q("SELECT guardar, guardar_ip, guardar_texto FROM pago WHERE id = ?", id) { if (it.getBoolean(1)) it.getString(2) to it.getString(3) else null }.firstOrNull()
    fun markPaymentAuto(id: Long) = u("UPDATE pago SET automatico = true WHERE id = ?", id)

    private val cardSelect = "SELECT negocio_id, proveedor, token, marca, ultimos4, vence, meses, activa, motivo, acepto_texto, acepto_ip, acepto_fecha FROM tarjeta_plan"
    private fun cardRow(it: ResultSet) = SavedCard(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getString(6),
        it.getInt(7), it.getBoolean(8), it.getString(9), it.getString(10), it.getString(11), it.getTimestamp(12).time)
    fun savedCard(business: Long): SavedCard? = q("$cardSelect WHERE negocio_id = ?", business) { cardRow(it) }.firstOrNull()
    fun savedCards(): List<SavedCard> = q("$cardSelect ORDER BY negocio_id") { cardRow(it) }
    /** Guarda (o cambia) la tarjeta de un negocio: queda encendida. */
    fun saveCard(c: SavedCard) = u("""INSERT INTO tarjeta_plan(negocio_id, proveedor, token, marca, ultimos4, vence, meses, activa, motivo, acepto_texto, acepto_ip, acepto_fecha, actualizado)
        VALUES (?, ?, ?, ?, ?, ?, ?, true, '', ?, ?, ?, now())
        ON CONFLICT (negocio_id) DO UPDATE SET proveedor = EXCLUDED.proveedor, token = EXCLUDED.token, marca = EXCLUDED.marca, ultimos4 = EXCLUDED.ultimos4,
          vence = EXCLUDED.vence, meses = EXCLUDED.meses, activa = true, motivo = '', acepto_texto = EXCLUDED.acepto_texto, acepto_ip = EXCLUDED.acepto_ip,
          acepto_fecha = EXCLUDED.acepto_fecha, actualizado = now()""",
        c.businessId, c.provider, c.sealedToken, c.brand.take(30), c.last4.take(40), c.expires.take(6), c.months, c.consentText.take(400), c.consentIp.take(60), Timestamp(c.consentAt))
    fun setCardActive(business: Long, active: Boolean, reason: String) =
        u("UPDATE tarjeta_plan SET activa = ?, motivo = ?, actualizado = now() WHERE negocio_id = ?", active, reason.take(300), business)
    fun setCardMonths(business: Long, months: Int) = u("UPDATE tarjeta_plan SET meses = ?, actualizado = now() WHERE negocio_id = ?", months, business)
    /** Borra la tarjeta (y su clave del banco). */
    fun deleteCard(business: Long) = u("DELETE FROM tarjeta_plan WHERE negocio_id = ?", business)

    private val autoSelect = "SELECT id, negocio_id, hasta, intento, orden, pedido, pago_id, proveedor, tarjeta, monto, meses, estado, motivo, creado, actualizado FROM cobro_auto"
    private fun autoRow(it: ResultSet) = AutoCharge(it.getLong(1), it.getLong(2), it.getLong(3), it.getInt(4), it.getString(5), it.getString(6),
        it.getObject(7)?.let { _ -> it.getLong(7) }, it.getString(8), it.getString(9), it.getLong(10), it.getInt(11), it.getString(12), it.getString(13),
        it.getTimestamp(14).time, it.getTimestamp(15).time)
    /**
     * Aparta un intento de cobro ANTES de hablar con el banco. Devuelve su número, o null si ese intento ya existe
     * (otra revisión lo tomó): así nunca se cobra dos veces el mismo período.
     */
    fun claimAutoCharge(business: Long, until: Long, attempt: Int, order: String, provider: String, card: String, amount: Long, months: Int): Long? =
        q("""INSERT INTO cobro_auto(negocio_id, hasta, intento, orden, proveedor, tarjeta, monto, meses, estado) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'enviando')
            ON CONFLICT (negocio_id, hasta, intento) DO NOTHING RETURNING id""", business, until, attempt, order, provider, card.take(60), amount, months) { it.getLong(1) }.firstOrNull()
    fun autoCharge(id: Long): AutoCharge? = q("$autoSelect WHERE id = ?", id) { autoRow(it) }.firstOrNull()
    fun autoCharges(business: Long, until: Long): List<AutoCharge> = q("$autoSelect WHERE negocio_id = ? AND hasta = ? ORDER BY intento", business, until) { autoRow(it) }
    fun lastAutoCharge(business: Long): AutoCharge? = q("$autoSelect WHERE negocio_id = ? ORDER BY creado DESC, id DESC LIMIT 1", business) { autoRow(it) }.firstOrNull()
    /** Intentos sin respuesta clara del banco (o que se cortaron a la mitad) de antes de [before]: se consultan, nunca se vuelven a cobrar. */
    fun autoChargesUnsure(before: Long): List<AutoCharge> =
        q("$autoSelect WHERE (estado = 'sin_respuesta' OR (estado = 'enviando' AND actualizado < ?)) ORDER BY id", Timestamp(before)) { autoRow(it) }
    fun setAutoPayment(id: Long, paymentId: Long) = u("UPDATE cobro_auto SET pago_id = ?, actualizado = now() WHERE id = ?", paymentId, id)
    fun setAutoPaypalOrder(id: Long, order: String) = u("UPDATE cobro_auto SET pedido = ?, actualizado = now() WHERE id = ?", order.take(60), id)
    /** Cambia el estado de un intento. Solo desde [from] (si se da): dos respuestas a la vez no lo pisan. */
    fun setAutoState(id: Long, state: String, reason: String, from: Set<String>? = null): Boolean =
        if (from == null) u("UPDATE cobro_auto SET estado = ?, motivo = ?, actualizado = now() WHERE id = ?", state, reason.take(300), id) == 1
        else u("UPDATE cobro_auto SET estado = ?, motivo = ?, actualizado = now() WHERE id = ? AND estado = ANY(?)", state, reason.take(300), id, from.toTypedArray()) == 1
    /** Lo cobrado solo (aprobado) desde [since]. */
    fun autoPaidSince(since: Long): Long = q("SELECT COALESCE(SUM(monto), 0) FROM pago WHERE automatico AND estado = 'aprobado' AND resuelto >= ?", Timestamp(since)) { it.getLong(1) }.first()

    /** Pago en línea que empieza: queda 'en_linea' hasta que el banco (o PayPal) responde. */
    fun addOnlinePayment(business: Long, plan: String, months: Int, amount: Long, method: String, order: String, usd: Long): Long =
        q("INSERT INTO pago(negocio_id, plan_id, meses, monto, metodo, orden, monto_usd, estado) VALUES (?, ?, ?, ?, ?, ?, ?, 'en_linea') RETURNING id",
            business, plan, months, amount, method, order, usd) { it.getLong(1) }.first()
    fun paymentSession(id: Long): String = q("SELECT sesion FROM pago WHERE id = ?", id) { it.getString(1) }.firstOrNull().orEmpty()
    fun setPaymentSession(id: Long, session: String) = u("UPDATE pago SET sesion = ? WHERE id = ?", session.take(300), id)
    /** El banco aprobó: pasa a 'pendiente' (para que [Billing.approve] lo resuelva una sola vez) con la tarjeta y la referencia. */
    fun onlineApproved(id: Long, card: String, reference: String): Boolean =
        u("UPDATE pago SET estado = 'pendiente', tarjeta = ?, referencia = ? WHERE id = ? AND estado IN ('en_linea', 'cancelado')", card.take(30), reference.take(80), id) == 1
    fun onlineFailed(id: Long, note: String): Boolean =
        u("UPDATE pago SET estado = 'cancelado', nota = ?, resuelto = now() WHERE id = ? AND estado = 'en_linea'", note.take(300), id) == 1
    /** Pago de práctica aprobado: queda anotado como 'practica' (no se cobró nada y el plan no se extiende). */
    fun onlinePractice(id: Long, card: String, reference: String): Boolean =
        u("UPDATE pago SET estado = 'practica', tarjeta = ?, referencia = ?, nota = 'Práctica: no se cobró y el plan no cambió', resuelto = now() WHERE id = ? AND estado = 'en_linea'",
            card.take(30), reference.take(80), id) == 1
    /**
     * Pagos en línea por revisar con el banco: los que siguen 'en_linea' (desde [openSince]), los cancelados hace poco con
     * CardNET o PayPal (desde [cancelledSince]: pudo cobrarse igual) y los que el banco ya aprobó pero no se aplicaron.
     * Los cobros automáticos los revisa [AutoRenew] (con su propio número de orden), no esta revisión.
     */
    fun onlineToCheck(openSince: Long, cancelledSince: Long): List<PaymentInfo> = q("""$paySelect WHERE (p.estado = 'en_linea' AND p.creado >= ? AND NOT p.automatico)
        OR (p.estado = 'cancelado' AND p.creado >= ? AND p.metodo IN ('tarjeta-cardnet', 'paypal') AND NOT p.automatico)
        OR (p.estado = 'pendiente' AND p.metodo IN ('tarjeta-azul', 'tarjeta-cardnet', 'paypal')) ORDER BY p.id""", Timestamp(openSince), Timestamp(cancelledSince)) { payRow(it) }
    /** Pagos en línea sin terminar, cancelados o de práctica (para que el panel los vea y los resuelva). */
    fun onlineRecent(since: Long, limit: Int = 50): List<PaymentInfo> =
        q("$paySelect WHERE p.estado IN ('en_linea', 'cancelado', 'practica') AND p.creado >= ? ORDER BY p.creado DESC LIMIT ?", Timestamp(since), limit) { payRow(it) }

    fun payment(id: Long): PaymentInfo? = q("$paySelect WHERE p.id = ?", id) { payRow(it) }.firstOrNull()
    fun paymentReceipt(id: Long): String? = q("SELECT comprobante FROM pago WHERE id = ?", id) { it.getString(1) }.firstOrNull()?.takeIf { it.isNotBlank() }
    fun paymentsOf(business: Long, limit: Int = 24): List<PaymentInfo> = q("$paySelect WHERE p.negocio_id = ? AND p.estado NOT IN ('en_linea', 'cancelado', 'practica') ORDER BY p.creado DESC LIMIT ?", business, limit) { payRow(it) }
    fun payments(state: String?, limit: Int = 50): List<PaymentInfo> =
        if (state == null) q("$paySelect WHERE p.estado NOT IN ('en_linea', 'cancelado', 'practica') ORDER BY p.creado DESC LIMIT ?", limit) { payRow(it) }
        else q("$paySelect WHERE p.estado = ? ORDER BY p.creado DESC LIMIT ?", state, limit) { payRow(it) }
    fun paidSince(since: Long): Pair<Long, Int> = q("SELECT COALESCE(SUM(monto), 0), COUNT(*) FROM pago WHERE estado = 'aprobado' AND resuelto >= ?", Timestamp(since)) { it.getLong(1) to it.getInt(2) }.first()

    /**
     * Aprueba un pago pendiente y extiende el plan en una sola transacción: o quedan las dos cosas o ninguna.
     * Devuelve false si ya estaba resuelto (dos clics o dos avisos del banco): nunca se acredita dos veces.
     */
    fun approvePayment(id: Long, business: Long, note: String, until: Long, plan: String? = null): Boolean = tx { c ->
        if (c.u("UPDATE pago SET estado = 'aprobado', nota = ?, hasta = ?, resuelto = now() WHERE id = ? AND estado = 'pendiente'", note.take(300), Timestamp(until), id) != 1) return@tx false
        c.u("UPDATE suscripcion SET pagado_hasta = ? WHERE negocio_id = ?", Timestamp(until), business)
        // Un pago de cambio de plan ([PlanChanges]): el plan nuevo entra junto con el pago (y se olvida una bajada programada).
        if (plan != null) c.u("UPDATE suscripcion SET plan_id = ?, plan_programado = NULL WHERE negocio_id = ?", plan, business)
        // Suspendido por falta de pago: se reactiva con el mismo pago (junto, en esta transacción).
        Suspension.reactivateOnPay(c, business, id)
        true
    }.also { if (it) planTouched(business) }

    /**
     * El panel registra un pago hecho por fuera (efectivo, transferencia que no pasó por la app): queda anotado como pago
     * aprobado ("Registrado en el panel") y el plan pagado hasta [until], juntos. Así Mi plan dice cuánto se pagó (1 año…).
     */
    fun registerPayment(business: Long, plan: String, months: Int, amount: Long, until: Long): Long = tx { c ->
        val id = c.q("INSERT INTO pago(negocio_id, plan_id, meses, monto, metodo, estado, nota, hasta, resuelto) VALUES (?, ?, ?, ?, 'manual', 'aprobado', 'Registrado en el panel', ?, now()) RETURNING id",
            business, plan, months, amount, Timestamp(until)) { it.getLong(1) }.first()
        c.u("UPDATE suscripcion SET pagado_hasta = ? WHERE negocio_id = ?", Timestamp(until), business)
        // Suspendido por falta de pago: el pago registrado en el panel también lo reactiva (como uno en línea).
        Suspension.reactivateOnPay(c, business, id)
        id
    }.also { planTouched(business) }

    /** Resuelve un pago pendiente. Devuelve false si ya estaba resuelto (dos clics o dos avisos del banco). */
    fun resolvePayment(id: Long, approved: Boolean, note: String, until: Long?): Boolean =
        u("UPDATE pago SET estado = ?, nota = ?, hasta = ?, resuelto = now() WHERE id = ? AND estado = 'pendiente'",
            if (approved) "aprobado" else "rechazado", note.take(300), until?.let { Timestamp(it) }, id) == 1

    /** Si ese aviso de vencimiento ya se envió. */
    fun reminderSent(business: Long, until: Long, days: Int): Boolean =
        q("SELECT 1 FROM aviso_cobro WHERE negocio_id = ? AND hasta = ? AND dias = ?", business, until, days) { true }.isNotEmpty()

    /** Anota un aviso de vencimiento; false si ya se había enviado. */
    fun markReminder(business: Long, until: Long, days: Int): Boolean =
        u("INSERT INTO aviso_cobro(negocio_id, hasta, dias) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", business, until, days) == 1

    // ---------- Vigilancia (2.7g) ----------

    fun setting(key: String): String? = cached("ajuste:$key") { q("SELECT valor FROM ajuste WHERE clave = ?", key) { it.getString(1) }.firstOrNull() }
    fun setSetting(key: String, value: String) =
        u("INSERT INTO ajuste(clave, valor) VALUES (?, ?) ON CONFLICT (clave) DO UPDATE SET valor = EXCLUDED.valor", key, value)

    fun addAlert(kind: String, title: String, detail: String, sent: Boolean): Long =
        q("INSERT INTO alerta(tipo, titulo, detalle, enviada) VALUES (?, ?, ?, ?) RETURNING id", kind, title, detail, sent) { it.getLong(1) }.first().also { cache.clear() }
    fun resolveAlert(id: Long) = u("UPDATE alerta SET resuelta = now() WHERE id = ? AND resuelta IS NULL", id)
    /** Una caída que vio el vigía de afuera: se anota ya resuelta. */
    fun addPastAlert(kind: String, title: String, detail: String, from: Long, to: Long) =
        u("INSERT INTO alerta(tipo, titulo, detalle, creada, resuelta, enviada) VALUES (?, ?, ?, ?, ?, TRUE)", kind, title, detail, Timestamp(from), Timestamp(to))
    fun alerts(limit: Int = 30): List<AlertInfo> =
        q("SELECT id, tipo, titulo, detalle, creada, resuelta, enviada FROM alerta ORDER BY creada DESC, id DESC LIMIT ?", limit) {
            AlertInfo(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getTimestamp(5).time, it.getTimestamp(6)?.time, it.getBoolean(7))
        }
    fun openAlerts(): List<AlertInfo> = alerts(200).filter { it.resolvedAt == null }

    fun addAppError(fingerprint: String, business: Long?, device: String, e: AppErrorReport) = u(
        "INSERT INTO error_app(huella, negocio_id, equipo_id, tipo, donde, pantalla, detalle, version, plataforma, modelo, ocurrio) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        fingerprint, business, device, e.type.take(300), e.where.take(200), e.screen.take(80), e.stack.take(8000), e.version.take(20), e.platform.take(30), e.model.take(60),
        Timestamp(if (e.at in 1..System.currentTimeMillis() + 60_000) e.at else System.currentTimeMillis()),
    )
    fun errorsSince(since: Long): Int = q("SELECT COUNT(*) FROM error_app WHERE ocurrio >= ?", Timestamp(since)) { it.getInt(1) }.first()

    /** Errores agrupados por huella (los últimos 90 días). [resolved]: los marcados como resueltos que no volvieron a pasar. */
    /** Errores de la app de un solo negocio (los de sus equipos), para su ficha en el panel. */
    fun appErrorGroupsOf(business: Long, resolved: Boolean = false): List<AppErrorGroup> =
        appErrorGroups(resolved, business)

    fun appErrorGroups(resolved: Boolean, business: Long? = null): List<AppErrorGroup> = q("""
        SELECT e.huella, MAX(e.tipo), MAX(e.donde), MAX(e.pantalla), COUNT(*), COUNT(DISTINCT e.equipo_id),
               ARRAY_AGG(DISTINCT COALESCE(n.nombre, '')), ARRAY_AGG(DISTINCT e.version), ARRAY_AGG(DISTINCT e.plataforma),
               MIN(e.ocurrio), MAX(e.ocurrio), MAX(r.resuelto)
        FROM error_app e LEFT JOIN negocio n ON n.id = e.negocio_id LEFT JOIN error_resuelto r ON r.huella = e.huella
        WHERE e.ocurrio > now() - interval '90 days' ${if (business != null) "AND e.negocio_id = $business" else ""}
        GROUP BY e.huella ORDER BY MAX(e.ocurrio) DESC LIMIT 200""") {
        val solved = it.getTimestamp(12)
        @Suppress("UNCHECKED_CAST") fun arr(i: Int) = ((it.getArray(i).array as Array<Any?>).mapNotNull { v -> (v as? String)?.takeIf(String::isNotBlank) }).sorted()
        AppErrorGroup(it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getInt(5), it.getInt(6), arr(7), arr(8), arr(9),
            it.getTimestamp(10).time, it.getTimestamp(11).time, solved != null && solved.time >= it.getTimestamp(11).time)
    }.filter { it.resolved == resolved }

    fun appErrorDetail(fingerprint: String): AppErrorGroup? {
        val g = (appErrorGroups(false) + appErrorGroups(true)).firstOrNull { it.fingerprint == fingerprint } ?: return null
        val stack = q("SELECT detalle FROM error_app WHERE huella = ? ORDER BY ocurrio DESC LIMIT 1", fingerprint) { it.getString(1) }.firstOrNull().orEmpty()
        val models = q("SELECT DISTINCT modelo FROM error_app WHERE huella = ? AND modelo <> ''", fingerprint) { it.getString(1) }
        return g.copy(stack = stack, models = models)
    }
    fun resolveAppError(fingerprint: String) =
        u("INSERT INTO error_resuelto(huella, resuelto) VALUES (?, now()) ON CONFLICT (huella) DO UPDATE SET resuelto = now()", fingerprint)

    fun setPlanInfo(id: String, name: String, description: String, public: Boolean) =
        u("UPDATE plan SET nombre = ?, descripcion = ?, publico = ? WHERE id = ?", name, description, public, id)

    /** Tipo del plan y si es el recomendado de su tipo (solo uno por tipo). */
    fun setPlanKind(id: String, kind: String, recommended: Boolean) = tx { c ->
        c.u("UPDATE plan SET tipo = ? WHERE id = ?", kind, id)
        if (recommended) c.u("UPDATE plan SET recomendado = (id = ?) WHERE tipo = ?", id, kind)
        else c.u("UPDATE plan SET recomendado = FALSE WHERE id = ?", id)
    }.also { cache.clear() }

    /** Plan nuevo (con Ventas, 1 equipo y 2 usuarios); el resto se ajusta desde el panel. */
    fun createPlan(id: String, name: String, kind: String = PlanKinds.GENERAL) = tx { c ->
        c.u("INSERT INTO plan(id, nombre, max_equipos, max_usuarios, orden, publico, tipo) VALUES (?, ?, 1, 2, (SELECT COALESCE(MAX(orden), 0) + 1 FROM plan), FALSE, ?)", id, name, kind)
        c.u("INSERT INTO plan_modulo(plan_id, modulo) VALUES (?, 'ventas')", id)
    }

    fun setPlanModule(id: String, module: String, include: Boolean) =
        if (include) u("INSERT INTO plan_modulo(plan_id, modulo) VALUES (?, ?) ON CONFLICT DO NOTHING", id, module)
        else u("DELETE FROM plan_modulo WHERE plan_id = ? AND modulo = ?", id, module)

    // ---------- Cuentas ----------

    fun accountByEmail(email: String): Pair<Account, String>? =
        q("SELECT id, correo, nombre, debe_cambiar, hash_contrasena FROM cuenta WHERE correo = ?", email.trim().lowercase()) {
            Account(it.getLong(1), it.getString(2), it.getString(3), it.getBoolean(4)) to it.getString(5)
        }.firstOrNull()

    /** La contraseña guardada (cifrada) de una cuenta: con ella se sabe si una sesión es de antes de cambiarla. */
    fun passwordHashOf(id: Long): String? = q("SELECT hash_contrasena FROM cuenta WHERE id = ?", id) { it.getString(1) }.firstOrNull()

    fun account(id: Long): Account? = q("SELECT id, correo, nombre, debe_cambiar FROM cuenta WHERE id = ?", id) {
        Account(it.getLong(1), it.getString(2), it.getString(3), it.getBoolean(4))
    }.firstOrNull()

    /** Bloqueo por intentos fallidos: hasta cuándo (null = no está bloqueada). */
    fun lockedUntil(accountId: Long): Instant? =
        q("SELECT bloqueada_hasta FROM cuenta WHERE id = ?", accountId) { it.getTimestamp(1)?.toInstant() }.firstOrNull()?.takeIf { it.isAfter(Instant.now()) }

    fun loginFailed(accountId: Long) {
        // Cada 5 fallos seguidos: 15 minutos sin poder entrar.
        u("""UPDATE cuenta SET intentos_fallidos = intentos_fallidos + 1,
             bloqueada_hasta = CASE WHEN (intentos_fallidos + 1) % 5 = 0 THEN now() + interval '15 minutes' ELSE bloqueada_hasta END WHERE id = ?""", accountId)
    }

    fun loginOk(accountId: Long) = u("UPDATE cuenta SET intentos_fallidos = 0, bloqueada_hasta = NULL WHERE id = ?", accountId)

    fun setPassword(accountId: Long, hash: String, mustChange: Boolean) =
        u("UPDATE cuenta SET hash_contrasena = ?, debe_cambiar = ?, intentos_fallidos = 0, bloqueada_hasta = NULL WHERE id = ?", hash, mustChange, accountId)

    /** Crea la cuenta, el negocio y la prueba gratis. Devuelve (cuenta, negocio). */
    fun createAccount(email: String, passwordHash: String, name: String, businessName: String, type: String, trialPlan: String, trialDays: Int, period: String = "mensual"): Pair<Long, Long> = tx { c ->
        val acc = c.q("INSERT INTO cuenta(correo, hash_contrasena, nombre) VALUES (?, ?, ?) RETURNING id", email.trim().lowercase(), passwordHash, name.trim()) { it.getLong(1) }.single()
        val biz = c.q("INSERT INTO negocio(cuenta_id, nombre, tipo) VALUES (?, ?, ?) RETURNING id", acc, businessName.trim(), type) { it.getLong(1) }.single()
        c.u("INSERT INTO suscripcion(negocio_id, plan_id, prueba_hasta, periodo) VALUES (?, ?, now() + make_interval(days => ?), ?)", biz, trialPlan, trialDays, period)
        acc to biz
    }

    // ---------- Negocios y suscripciones ----------

    /** Otro negocio para una cuenta que ya existe (con su prueba gratis). */
    fun createBusiness(accountId: Long, businessName: String, type: String, trialPlan: String, trialDays: Int, period: String = "mensual"): Long = tx { c ->
        val biz = c.q("INSERT INTO negocio(cuenta_id, nombre, tipo) VALUES (?, ?, ?) RETURNING id", accountId, businessName.trim(), type) { it.getLong(1) }.single()
        c.u("INSERT INTO suscripcion(negocio_id, plan_id, prueba_hasta, periodo) VALUES (?, ?, now() + make_interval(days => ?), ?)", biz, trialPlan, trialDays, period)
        biz
    }

    /** El WhatsApp que dejó al registrarse y de dónde vino (web/app). */
    fun setBusinessContact(businessId: Long, whatsapp: String, origin: String) =
        u("UPDATE negocio SET whatsapp = ?, origen = ? WHERE id = ?", whatsapp.take(30), origin.take(10), businessId)

    /** WhatsApp y origen de cada negocio, para el panel. */
    fun businessContacts(): Map<Long, Pair<String, String>> =
        q("SELECT id, whatsapp, origen FROM negocio") { it.getLong(1) to (it.getString(2) to it.getString(3)) }.toMap()

    fun businessesOf(accountId: Long): List<Business> = q("SELECT id, cuenta_id, nombre, tipo, suspendido, suspendido_razon, suspendido_desde FROM negocio WHERE cuenta_id = ? ORDER BY id", accountId, map = ::business)
    fun business(id: Long): Business? = cached("negocio:$id") { q("SELECT id, cuenta_id, nombre, tipo, suspendido, suspendido_razon, suspendido_desde FROM negocio WHERE id = ?", id, map = ::business).firstOrNull() }
    fun allBusinesses(): List<Business> = q("SELECT id, cuenta_id, nombre, tipo, suspendido, suspendido_razon, suspendido_desde FROM negocio ORDER BY id", map = ::business)
    private fun business(r: ResultSet) = Business(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getBoolean(5), r.getString(6), r.getTimestamp(7)?.time)

    /** Cuándo se creó cada negocio (para la ficha del panel). */
    fun businessCreatedAt(): Map<Long, Long> = q("SELECT id, creado FROM negocio") { it.getLong(1) to it.getTimestamp(2).time }.toMap()

    /** ¿Tiene algún pago aprobado? (un negocio así no se borra desde el panel: se suspende). */
    fun hasApprovedPayments(businessId: Long): Boolean =
        q("SELECT 1 FROM pago WHERE negocio_id = ? AND estado = 'aprobado' LIMIT 1", businessId) { true }.isNotEmpty()

    /**
     * Borra un negocio de la base central (panel → Borrar negocio): su suscripción, equipos, módulos, empleados, tarjeta y
     * pagos sin aprobar. Si la cuenta del dueño se queda sin negocios ni trabajos en otros, se borra también (el correo queda libre).
     */
    fun deleteBusiness(businessId: Long) = tx { c ->
        val account = c.q("SELECT cuenta_id FROM negocio WHERE id = ?", businessId) { it.getLong(1) }.singleOrNull() ?: return@tx
        for (t in listOf("cobro_auto", "tarjeta_plan", "aviso_cobro", "pago", "miembro", "equipo", "modulo_extra", "suscripcion"))
            c.u("DELETE FROM $t WHERE negocio_id = ?", businessId)
        c.u("DELETE FROM negocio WHERE id = ?", businessId)
        val others = c.q("SELECT COUNT(*) FROM negocio WHERE cuenta_id = ?", account) { it.getLong(1) }.single() +
            c.q("SELECT COUNT(*) FROM miembro WHERE cuenta_id = ?", account) { it.getLong(1) }.single()
        if (others == 0L) {
            c.u("DELETE FROM restablecimiento WHERE cuenta_id = ?", account)
            c.u("DELETE FROM cuenta WHERE id = ?", account)
        }
    }

    fun renameBusiness(businessId: Long, name: String) = u("UPDATE negocio SET nombre = ? WHERE id = ?", name, businessId)

    /** Tipo de negocio (el nombre de BusinessType), cambiado desde el panel. */
    fun setBusinessType(businessId: Long, type: String) = u("UPDATE negocio SET tipo = ? WHERE id = ?", type, businessId)

    /** WhatsApp del negocio, cambiado desde el panel (el origen no se toca). */
    fun setBusinessWhatsapp(businessId: Long, whatsapp: String) = u("UPDATE negocio SET whatsapp = ? WHERE id = ?", whatsapp.take(30), businessId)

    /** Nombre del dueño (de la cuenta: vale para todos sus negocios). */
    fun setAccountName(accountId: Long, name: String) = u("UPDATE cuenta SET nombre = ? WHERE id = ?", name.trim(), accountId)

    /**
     * Correo de la cuenta (con el que entra el dueño). Los códigos para recuperar la contraseña que no se usaron dejan de
     * servir: se enviaron al correo de antes. Las sesiones y los equipos no dependen del correo (van por el número de cuenta).
     */
    fun setAccountEmail(accountId: Long, email: String) = tx { c ->
        c.u("UPDATE cuenta SET correo = ?, intentos_fallidos = 0, bloqueada_hasta = NULL WHERE id = ?", email.trim().lowercase(), accountId)
        c.u("UPDATE restablecimiento SET usado = TRUE WHERE cuenta_id = ? AND NOT usado", accountId)
    }

    /** Suspende (con la razón: [Suspension.PAY] u [Suspension.OTHER]) o reactiva un negocio. */
    fun setSuspended(businessId: Long, suspended: Boolean, reason: String = Suspension.OTHER) =
        u("UPDATE negocio SET suspendido = ?, suspendido_razon = ?, suspendido_desde = ? WHERE id = ?",
            suspended, if (suspended) Suspension.reason(reason) else "", if (suspended) Timestamp(System.currentTimeMillis()) else null, businessId)
            .also { planTouched(businessId) }

    fun subscription(businessId: Long): Subscription? = cached("suscripcion:$businessId") { loadSubscription(businessId) }

    private fun loadSubscription(businessId: Long): Subscription? =
        q("SELECT plan_id, prueba_hasta, pagado_hasta, periodo, plan_programado FROM suscripcion WHERE negocio_id = ?", businessId) {
            Subscription(it.getString(1), it.getTimestamp(2)?.time, it.getTimestamp(3)?.time, it.getString(4), it.getString(5))
        }.firstOrNull()

    /** Cambia el plan ya (panel o [PlanChanges]): una bajada que estaba programada se olvida. */
    fun setPlan(businessId: Long, planId: String) = u("UPDATE suscripcion SET plan_id = ?, plan_programado = NULL WHERE negocio_id = ?", planId, businessId).also { planTouched(businessId) }
    fun setPaidUntil(businessId: Long, until: Long) = u("UPDATE suscripcion SET pagado_hasta = ? WHERE negocio_id = ?", Timestamp(until), businessId).also { planTouched(businessId) }
    fun extendTrial(businessId: Long, days: Int) =
        u("UPDATE suscripcion SET prueba_hasta = GREATEST(COALESCE(prueba_hasta, now()), now()) + make_interval(days => ?) WHERE negocio_id = ?", days, businessId).also { planTouched(businessId) }

    fun extraModules(businessId: Long): List<String> = cached("extras:$businessId") { loadExtraModules(businessId) }

    private fun loadExtraModules(businessId: Long): List<String> =
        q("SELECT modulo FROM modulo_extra WHERE negocio_id = ? AND (hasta IS NULL OR hasta > now()) ORDER BY modulo", businessId) { it.getString(1) }

    fun addExtraModule(businessId: Long, module: String, monthly: Long) =
        u("INSERT INTO modulo_extra(negocio_id, modulo, precio_mensual) VALUES (?, ?, ?) ON CONFLICT (negocio_id, modulo) DO UPDATE SET hasta = NULL, precio_mensual = EXCLUDED.precio_mensual", businessId, module, monthly).also { planTouched(businessId) }

    /** Precio mensual de cada módulo extra activo (centavos). */
    fun extraPrices(businessId: Long): Map<String, Long> =
        q("SELECT modulo, precio_mensual FROM modulo_extra WHERE negocio_id = ? AND (hasta IS NULL OR hasta > now())", businessId) { it.getString(1) to it.getLong(2) }.toMap()

    fun removeExtraModule(businessId: Long, module: String) = u("UPDATE modulo_extra SET hasta = now() WHERE negocio_id = ? AND modulo = ?", businessId, module).also { planTouched(businessId) }

    // ---------- Equipos ----------

    fun addDevice(id: String, businessId: Long, name: String, platform: String, secretHash: String, branchId: Long = 1, memberUser: Long? = null) =
        u("INSERT INTO equipo(id, negocio_id, nombre, plataforma, secreto_hash, sucursal_id, miembro_usuario) VALUES (?, ?, ?, ?, ?, ?, ?)",
            id, businessId, name.take(60), platform.take(30), secretHash, branchId, memberUser)

    fun deviceSecretHash(id: String): Pair<Device, String>? =
        q("SELECT id, negocio_id, nombre, plataforma, creado, ultimo_uso, revocado, sucursal_id, miembro_usuario, secreto_hash FROM equipo WHERE id = ?", id) { device(it) to it.getString(10) }.firstOrNull()

    /** Cambia la sucursal de un equipo del negocio. */
    // ---------- Receptor electrónico (2.4b): RNC -> negocio ----------

    /** Negocio que recibe facturas electrónicas con ese RNC (o null). */
    fun receptorBusiness(rnc: String): Long? = q("SELECT negocio_id FROM receptor WHERE rnc = ?", rnc) { it.getLong(1) }.firstOrNull()

    /** Anota el RNC del negocio. Si otro negocio ya lo tiene, devuelve ese negocio y no cambia nada. */
    fun setReceptor(rnc: String, businessId: Long): Long? {
        receptorBusiness(rnc)?.let { if (it != businessId) return it }
        u("DELETE FROM receptor WHERE negocio_id = ? AND rnc <> ?", businessId, rnc)
        u("INSERT INTO receptor(rnc, negocio_id) VALUES (?, ?) ON CONFLICT (rnc) DO UPDATE SET actualizado = now()", rnc, businessId)
        return null
    }

    fun clearReceptor(businessId: Long) = u("DELETE FROM receptor WHERE negocio_id = ?", businessId)

    // ---------- Reservas en línea: enlace -> negocio ----------

    /** Negocio de un enlace de reservas (o null). */
    fun bookingBusiness(slug: String): Long? = cached("reserva:$slug") { q("SELECT negocio_id FROM reserva_enlace WHERE slug = ?", slug) { it.getLong(1) }.firstOrNull() }

    /** Anota el enlace del negocio. Si otro negocio ya lo tiene, devuelve ese negocio y no cambia nada. */
    fun setBookingSlug(slug: String, businessId: Long): Long? {
        q("SELECT negocio_id FROM reserva_enlace WHERE slug = ?", slug) { it.getLong(1) }.firstOrNull()?.let { if (it != businessId) return it }
        val old = q("SELECT slug FROM reserva_enlace WHERE negocio_id = ?", businessId) { it.getString(1) }
        u("DELETE FROM reserva_enlace WHERE negocio_id = ?", businessId)
        u("INSERT INTO reserva_enlace(slug, negocio_id) VALUES (?, ?)", slug, businessId)
        (old + slug).forEach { cache.remove("reserva:$it") }
        return null
    }

    /**
     * Reservas separadas por módulo: deja los enlaces del negocio en [slugs] (tipo → enlace; tipo "" = el del negocio,
     * "WASH" o "SPA" = el de esa página). Un enlace repetido se anota una vez (con el primer tipo). Devuelve el negocio que
     * ya tiene alguno de esos enlaces (y no cambia nada), o null.
     */
    fun syncBookingSlugs(businessId: Long, slugs: Map<String, String>): Long? {
        val wanted = LinkedHashMap<String, String>()
        slugs.forEach { (tipo, slug) -> if (slug.isNotBlank() && slug !in wanted) wanted[slug] = tipo }
        for (slug in wanted.keys) q("SELECT negocio_id FROM reserva_enlace WHERE slug = ?", slug) { it.getLong(1) }.firstOrNull()?.let { if (it != businessId) return it }
        val old = q("SELECT slug, tipo FROM reserva_enlace WHERE negocio_id = ?", businessId) { it.getString(1) to it.getString(2) }.toMap()
        if (old == wanted) return null
        u("DELETE FROM reserva_enlace WHERE negocio_id = ?", businessId)
        wanted.forEach { (slug, tipo) -> u("INSERT INTO reserva_enlace(slug, negocio_id, tipo) VALUES (?, ?, ?)", slug, businessId, tipo) }
        (old.keys + wanted.keys).forEach { cache.remove("reserva:$it") }
        return null
    }

    /** Los enlaces de reservas de un negocio. */
    fun bookingSlugs(businessId: Long): List<String> = q("SELECT slug FROM reserva_enlace WHERE negocio_id = ?", businessId) { it.getString(1) }

    fun clearBookingSlug(businessId: Long) {
        q("SELECT slug FROM reserva_enlace WHERE negocio_id = ?", businessId) { it.getString(1) }.forEach { cache.remove("reserva:$it") }
        u("DELETE FROM reserva_enlace WHERE negocio_id = ?", businessId)
    }

    fun setDeviceBranch(businessId: Long, id: String, branchId: Long) = u("UPDATE equipo SET sucursal_id = ? WHERE id = ? AND negocio_id = ?", branchId, id, businessId)

    fun device(id: String): Device? = cached("equipo:$id") { deviceSecretHash(id)?.first }

    fun devices(businessId: Long): List<Device> =
        q("SELECT id, negocio_id, nombre, plataforma, creado, ultimo_uso, revocado, sucursal_id, miembro_usuario FROM equipo WHERE negocio_id = ? ORDER BY creado", businessId, map = ::device)

    fun activeDeviceCount(businessId: Long): Int = q("SELECT count(*) FROM equipo WHERE negocio_id = ? AND NOT revocado", businessId) { it.getInt(1) }.single()

    /** Último uso del equipo y su versión de la app (si la mandó): no borra lo guardado en memoria (pasa en cada ficha). */
    fun touchDevice(id: String, version: String? = null) = ds.connection.use { c ->
        c.u("UPDATE equipo SET ultimo_uso = now(), version = COALESCE(?, version) WHERE id = ?", version?.take(20), id)
    }
    fun revokeDevice(businessId: Long, id: String) = u("UPDATE equipo SET revocado = TRUE WHERE id = ? AND negocio_id = ?", id, businessId)
    fun renameDevice(businessId: Long, id: String, name: String) = u("UPDATE equipo SET nombre = ? WHERE id = ? AND negocio_id = ?", name.take(60), id, businessId)

    private fun device(r: ResultSet) = Device(
        r.getString(1), r.getLong(2), r.getString(3), r.getString(4), r.getTimestamp(5).time, r.getTimestamp(6)?.time, r.getBoolean(7), r.getLong(8),
        r.getLong(9).takeIf { !r.wasNull() },
    )

    // ---------- Empleados con su propio correo (2.3) ----------

    /** Invita (o vuelve a invitar) a un usuario del negocio. Devuelve el id de la invitación. */
    fun invite(businessId: Long, userId: Long, email: String): Long = tx { c ->
        c.u("UPDATE miembro SET estado = 'QUITADO' WHERE negocio_id = ? AND usuario_id = ? AND estado <> 'QUITADO'", businessId, userId)
        c.q("INSERT INTO miembro(negocio_id, usuario_id, correo, vence) VALUES (?, ?, ?, now() + interval '7 days') RETURNING id", businessId, userId, email.trim().lowercase()) { it.getLong(1) }.single()
    }

    fun setInviteCode(id: Long, codeHash: String) = u("UPDATE miembro SET codigo_hash = ? WHERE id = ?", codeHash, id)

    /** Accesos por correo del negocio (invitados y activos). */
    fun members(businessId: Long): List<MemberInfo> =
        q("SELECT usuario_id, correo, estado, COALESCE(aceptado, creado) FROM miembro WHERE negocio_id = ? AND estado <> 'QUITADO' ORDER BY id", businessId) {
            MemberInfo(it.getLong(1), it.getString(2), it.getString(3), it.getTimestamp(4).time)
        }

    /** Invitación vigente con ese correo y código (máximo 5 intentos por invitación). */
    fun findInvite(email: String, check: (Long, String) -> Boolean): Triple<Long, Long, Long>? = tx { c ->
        val rows = c.q("SELECT id, negocio_id, usuario_id, codigo_hash, intentos FROM miembro WHERE correo = ? AND estado = 'INVITADO' AND vence > now() FOR UPDATE", email.trim().lowercase()) {
            listOf(it.getLong(1), it.getLong(2), it.getLong(3)) to (it.getString(4).orEmpty() to it.getInt(5))
        }
        val hit = rows.firstOrNull { (ids, h) -> h.second < 5 && check(ids[0], h.first) }
        if (hit == null) { rows.forEach { (ids, _) -> c.u("UPDATE miembro SET intentos = intentos + 1 WHERE id = ?", ids[0]) }; return@tx null }
        Triple(hit.first[0], hit.first[1], hit.first[2])
    }

    fun activateMember(id: Long, accountId: Long) =
        u("UPDATE miembro SET estado = 'ACTIVO', cuenta_id = ?, aceptado = now(), codigo_hash = NULL WHERE id = ?", accountId, id)

    /** Negocios donde la cuenta trabaja como empleado: negocio → usuario. */
    fun memberships(accountId: Long): Map<Long, Long> =
        q("SELECT negocio_id, usuario_id FROM miembro WHERE cuenta_id = ? AND estado = 'ACTIVO'", accountId) { it.getLong(1) to it.getLong(2) }.toMap()

    /** Quita el acceso por correo de un usuario y de sus celulares. */
    fun revokeMember(businessId: Long, userId: Long): Int = tx { c ->
        c.u("UPDATE equipo SET revocado = TRUE WHERE negocio_id = ? AND miembro_usuario = ?", businessId, userId)
        c.u("UPDATE miembro SET estado = 'QUITADO' WHERE negocio_id = ? AND usuario_id = ? AND estado <> 'QUITADO'", businessId, userId)
    }

    /** Cuenta sin negocio propio (un empleado invitado). */
    fun createMemberAccount(email: String, passwordHash: String, name: String): Long =
        q("INSERT INTO cuenta(correo, hash_contrasena, nombre) VALUES (?, ?, ?) RETURNING id", email.trim().lowercase(), passwordHash, name.trim()) { it.getLong(1) }.single()

    // ---------- Recuperar la contraseña ----------

    /**
     * Guarda un código nuevo (solo vale el último). Seguridad (fase 1): a lo más [RESET_CODES_PER_DAY] códigos por cuenta en
     * 24 horas; pasado eso devuelve false y no se manda nada (así nadie adivina poco a poco pidiendo códigos sin parar, ni
     * le llena el correo a la persona). [force]: "No fui yo" (lo pide el dueño desde su correo) siempre manda el suyo.
     */
    fun addResetCode(accountId: Long, codeHash: String, minutes: Int, force: Boolean = false): Boolean = tx { c ->
        if (!force) {
            val today = c.q("SELECT count(*) FROM restablecimiento WHERE cuenta_id = ? AND creado > now() - interval '24 hours'", accountId) { it.getInt(1) }.single()
            if (today >= RESET_CODES_PER_DAY) return@tx false
        }
        c.u("UPDATE restablecimiento SET usado = TRUE WHERE cuenta_id = ? AND NOT usado", accountId) // solo vale el último
        c.u("INSERT INTO restablecimiento(cuenta_id, codigo_hash, vence) VALUES (?, ?, now() + make_interval(mins => ?))", accountId, codeHash, minutes)
        true
    }

    /**
     * Comprueba el código (5 intentos como máximo por código y, seguridad fase 1, [RESET_FAILS_PER_DAY] fallos por cuenta en
     * 24 horas sumando todos sus códigos). Devuelve true y lo marca usado si es correcto.
     */
    fun useResetCode(accountId: Long, codeHash: String): Boolean = tx { c ->
        val fails = c.q("SELECT coalesce(sum(intentos), 0) FROM restablecimiento WHERE cuenta_id = ? AND creado > now() - interval '24 hours'", accountId) { it.getInt(1) }.single()
        if (fails >= RESET_FAILS_PER_DAY) return@tx false
        val row = c.q("SELECT id, codigo_hash, intentos FROM restablecimiento WHERE cuenta_id = ? AND NOT usado AND vence > now() ORDER BY id DESC LIMIT 1 FOR UPDATE", accountId) {
            Triple(it.getLong(1), it.getString(2), it.getInt(3))
        }.firstOrNull() ?: return@tx false
        if (row.third >= 5) return@tx false
        if (!Secure.same(row.second, codeHash)) { c.u("UPDATE restablecimiento SET intentos = intentos + 1 WHERE id = ?", row.first); return@tx false }
        c.u("UPDATE restablecimiento SET usado = TRUE WHERE id = ?", row.first)
        true
    }

    // ---------- Versión mínima obligatoria ----------

    /** Lo que se pide (se lee en cada operación: queda en memoria como lo demás). */
    fun minVersion(): MinVersionRow = cached("version_minima") {
        q("SELECT version, desde, mensaje FROM version_minima WHERE id = 1") { MinVersionRow(it.getString(1), it.getTimestamp(2)?.time, it.getString(3)) }.firstOrNull() ?: MinVersionRow()
    }

    /** Guarda el requisito; con [version] null se quita. */
    fun setMinVersion(version: String?, deadline: Long?, message: String) {
        u("INSERT INTO version_minima (id) VALUES (1) ON CONFLICT DO NOTHING")
        u("UPDATE version_minima SET version = ?, desde = ?, mensaje = ?, actualizado = now() WHERE id = 1",
            version, deadline?.let { Timestamp(it) }, if (version == null) "" else message.trim().take(300))
    }

    /** Equipos con acceso usados desde [since], juntos por versión y negocio (para el panel). */
    fun devicesByVersion(since: Long): List<DeviceVersionRow> = q("""
        SELECT e.version, n.id, n.nombre, n.whatsapp, COUNT(*), MAX(COALESCE(e.ultimo_uso, e.creado))
        FROM equipo e JOIN negocio n ON n.id = e.negocio_id
        WHERE NOT e.revocado AND COALESCE(e.ultimo_uso, e.creado) >= ?
        GROUP BY e.version, n.id, n.nombre, n.whatsapp""", Timestamp(since)) {
        DeviceVersionRow(it.getString(1), it.getLong(2), it.getString(3), it.getString(4).orEmpty(), it.getInt(5), it.getTimestamp(6).time)
    }

    // ---------- Panel administrativo ----------

    fun adminLog(action: String, detail: String) = u("INSERT INTO admin_actividad(accion, detalle) VALUES (?, ?)", action, detail.take(500))

    fun adminActivity(limit: Int = 200): List<Triple<String, String, Long>> =
        q("SELECT accion, detalle, creado FROM admin_actividad ORDER BY id DESC LIMIT ?", limit) { Triple(it.getString(1), it.getString(2), it.getTimestamp(3).time) }

    companion object {
        val MIGRATIONS = listOf(1 to "V1__inicial.sql", 2 to "V2__sucursales.sql", 3 to "V3__empleados.sql", 4 to "V4__receptor.sql", 5 to "V5__spa.sql", 6 to "V6__planes.sql", 7 to "V7__vigilancia.sql", 8 to "V8__cobros.sql", 9 to "V9__reservas.sql", 10 to "V10__lavadero.sql", 11 to "V11__pago_en_linea.sql", 12 to "V12__registro_web.sql", 13 to "V13__farmacia.sql", 14 to "V14__planes_por_tipo.sql", 15 to "V15__version_minima.sql", 16 to "V16__renovacion_automatica.sql", 17 to "V17__catalogo_vitrina.sql", 18 to "V18__modulos_nuevos.sql", 19 to "V19__clientes_pedidos.sql", 20 to "V20__tienda_fase3.sql", 21 to "V21__temporadas.sql", 22 to "V22__catalogo_estadisticas.sql", 23 to "V23__whatsapp.sql", 24 to "V24__avisos_push.sql", 25 to "V25__reservas_por_modulo.sql", 26 to "V26__correo_pendiente.sql", 27 to "V27__whatsapp_citas.sql", 28 to "V28__tasa_dolar.sql", 29 to "V29__suspension_razon.sql", 30 to "V30__cambio_de_plan.sql")
            // V31: Mi cuenta en la página (datos para los recibos y cerrar las sesiones web).
            .plus(31 to "V31__mi_cuenta.sql").plus(32 to "V32__nombres_de_planes.sql")
            // V33: verificación en dos pasos, navegadores conocidos, dónde entraste y registro del panel.
            .plus(33 to "V33__seguridad.sql")
        /** Cuánto se guardan en memoria el equipo, el plan y la suscripción (2.7d). */
        const val CACHE_MS = 30_000L
    }
}

// ---------- Ayudas de JDBC ----------

private fun bindAll(st: java.sql.PreparedStatement, args: Array<out Any?>) {
    args.forEachIndexed { i, a ->
        when (a) {
            null -> st.setObject(i + 1, null)
            is Timestamp -> st.setTimestamp(i + 1, a)
            is Array<*> -> st.setArray(i + 1, st.connection.createArrayOf("text", a))
            else -> st.setObject(i + 1, a)
        }
    }
}

internal fun <T> Connection.q(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { st ->
        bindAll(st, args)
        st.executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } }
    }

internal fun Connection.u(sql: String, vararg args: Any?): Int = prepareStatement(sql).use { st -> bindAll(st, args); st.executeUpdate() }
