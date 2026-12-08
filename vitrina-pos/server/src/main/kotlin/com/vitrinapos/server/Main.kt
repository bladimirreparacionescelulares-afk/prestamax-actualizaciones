package com.vitrinapos.server

import com.vitrinapos.AppInfo
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import java.io.File
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Arranca el servidor. Todo se configura con variables de entorno (ver server/.env.ejemplo):
 * DATABASE_URL, DATA_DIR, TOKEN_SECRET, MASTER_KEY, ADMIN_TOKEN, PORT, HOST, RESEND_API_KEY, MAIL_FROM.
 */
fun main() {
    // Las reglas con hora local (horario del centro de masajes, cierres del día) usan la hora de República Dominicana.
    if (System.getenv("TZ").isNullOrBlank()) java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(Tenants.ZONE))
    val log = LoggerFactory.getLogger("vitrina")
    fun env(k: String) = System.getenv(k)?.takeIf { it.isNotBlank() }
    fun required(k: String) = env(k) ?: error("Falta la variable de entorno $k")
    fun key(k: String): ByteArray = Base64.getDecoder().decode(required(k)).also { require(it.size >= 32) { "$k debe tener 32 bytes en base64" } }

    val config = Config(
        databaseUrl = required("DATABASE_URL"),
        dataDir = File(env("DATA_DIR") ?: "/datos"),
        tokenSecret = key("TOKEN_SECRET"),
        masterKey = key("MASTER_KEY").copyOf(32),
        adminToken = env("ADMIN_TOKEN") ?: "",
        trialPlan = env("TRIAL_PLAN") ?: "pro",
        trialDays = env("TRIAL_DAYS")?.toIntOrNull() ?: 14,
        bookingUrl = env("RESERVAS_URL")?.trimEnd('/') ?: "",
    )
    val control = ControlStore(config.databaseUrl)
    val tenants = Tenants(config.dataDir, config.masterKey)
    val mailer: Mailer = env("RESEND_API_KEY")?.let { ResendMailer(it, env("MAIL_FROM") ?: "Vitrina POS <no-responder@facturaprord.online>") }
        ?: LogMailer().also { log.warn("Sin RESEND_API_KEY: los correos no se envían (solo se anotan)") }
    // Copias (2.7a): cifradas con BACKUP_KEY y, si está configurado, también fuera del servidor (Spaces).
    val backupKey = env("BACKUP_KEY")?.let { Base64.getDecoder().decode(it) }?.takeIf { it.size >= 32 }
        ?: config.masterKey.also { log.warn("Sin BACKUP_KEY: las copias se cifran con MASTER_KEY (ejecuta vitrina-actualizar para crearla)") }
    val spaces = Spaces.fromEnv(::env)
    if (spaces == null) log.warn("Sin Spaces: las copias quedan solo en este servidor (configúralas con el comando vitrina-copias)")
    val backups = Backups(config.dataDir, tenants, config.databaseUrl, backupKey, spaces)
    val server = VitrinaServer(config, control, tenants, mailer, backups)
    // Vigilancia (2.7g): revisa cada 5 minutos y avisa por correo.
    server.monitor.start()
    Thread({ runCatching { server.grandfatherPharmacy() }.onFailure { log.error("No se pudo revisar las farmacias", it) }; runCatching { server.startFiscal() }.onFailure { log.error("No se pudo arrancar el envío a la DGII", it) } }, "dgii").apply { isDaemon = true }.start()

    // Copias de todos los negocios y de la base central cada noche a las 3:00 a. m. (hora de República Dominicana).
    val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "copias").apply { isDaemon = true } }
    val now = ZonedDateTime.now(Tenants.ZONE)
    var next = now.with(LocalTime.of(3, 0))
    if (!next.isAfter(now)) next = next.plusDays(1)
    scheduler.scheduleAtFixedRate({
        runCatching { backups.runAll(control.allBusinesses().map { it.id }) }.onFailure { log.error("Fallaron las copias de la noche", it) }
        // Una vez al día, el despachador revisa todos los negocios con facturación (secuencias vencidas por anular, etc.).
        runCatching { server.markFiscalBusinesses() }
        // Avisos de vencimiento del plan (2.8).
        runCatching { server.billing.sendReminders() }.onFailure { log.error("Fallaron los avisos de vencimiento", it) }
        // Registro de cambios compacto (2.7f): de cada dato queda solo su último cambio. Uno por uno, sin abrirlos todos a la vez.
        runCatching { server.compactAll() }.onFailure { log.error("Falló la compactación del registro de cambios", it) }
    }, java.time.Duration.between(now, next).toMinutes(), 24 * 60, TimeUnit.MINUTES)
    // Pagos del plan en línea que el cliente no terminó de ver (cerró la pestaña, falló la consulta): se le pregunta al banco
    // al arrancar y cada 15 minutos; si se cobraron, el plan se extiende (una sola vez por pago).
    scheduler.scheduleWithFixedDelay({
        runCatching { server.billing.reconcile() }.onFailure { log.error("Falló la revisión de pagos en línea", it) }
    }, 1, 15, TimeUnit.MINUTES)
    // Si el servidor estuvo apagado a esa hora y la última copia tiene más de un día, se hace una al arrancar.
    if (System.currentTimeMillis() - backups.state().lastRun > 26 * 3_600_000L) scheduler.schedule({
        runCatching { backups.runAll(control.allBusinesses().map { it.id }) }.onFailure { log.error("Fallaron las copias al arrancar", it) }
    }, 5, TimeUnit.MINUTES)

    val port = env("PORT")?.toIntOrNull() ?: 8080
    log.info("Vitrina POS servidor {} en el puerto {}", AppInfo.VERSION, port)
    Runtime.getRuntime().addShutdownHook(Thread { tenants.close(); control.close() })
    embeddedServer(Netty, port = port, host = env("HOST") ?: "0.0.0.0") { vitrinaApi(server) }.start(wait = true)
}
