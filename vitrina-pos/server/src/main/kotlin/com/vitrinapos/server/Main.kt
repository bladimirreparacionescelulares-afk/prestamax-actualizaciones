package com.vitrinapos.server

import com.vitrinapos.AppInfo
import org.slf4j.LoggerFactory
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Arranca el servidor. Todo se configura con variables de entorno (ver server/.env.ejemplo):
 * DATABASE_URL, DATA_DIR, TOKEN_SECRET, MASTER_KEY, ADMIN_TOKEN, PORT, HOST, RESEND_API_KEY, MAIL_FROM.
 */
fun main() {
    // Ktor pone su propio apagado, que espera sin límite a los hilos de red: se apaga solo con el nuestro (con límite).
    System.setProperty("io.ktor.server.engine.ShutdownHook", "false")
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
        // Panel: código de la app de códigos (vitrina-panel-2fa) y direcciones permitidas (vitrina-panel-ips).
        panelTotp = env("PANEL_TOTP")?.uppercase()?.filter { it in 'A'..'Z' || it in '2'..'7' } ?: "",
        panelIps = PanelSeguro.parseIps(env("PANEL_IPS")),
    )
    if (config.panelTotp.isNotEmpty() && Totp.unbase32(config.panelTotp).size < 10)
        log.warn("PANEL_TOTP es muy corta: el panel no va a aceptar ningún código. Vuelve a configurarla con vitrina-panel-2fa")
    log.info("Panel: verificación en dos pasos {}; entrar desde {}", if (config.panelTotp.isNotEmpty()) "encendida" else "apagada",
        if (config.panelIps.isEmpty()) "cualquier lugar" else "${config.panelIps.size} direcciones")
    val control = ControlStore(config.databaseUrl)
    // Bases de negocios abiertas a la vez según la memoria del Droplet (unas 10 por GB, entre 20 y 200).
    val maxOpen = Tenants.maxOpenFor(Tenants.totalRam())
    log.info("Bases de negocios abiertas a la vez: hasta {}", maxOpen)
    val tenants = Tenants(config.dataDir, config.masterKey, maxOpen)
    val mailer: Mailer = env("RESEND_API_KEY")?.let { ResendMailer(it, env("MAIL_FROM") ?: "Vitrina POS <no-responder@facturaprord.online>") } ?: LogMailer()
    // Copias (2.7a): cifradas con BACKUP_KEY y, si está configurado, también fuera del servidor (Spaces).
    val backupKey = env("BACKUP_KEY")?.let { Base64.getDecoder().decode(it) }?.takeIf { it.size >= 32 }
        ?: config.masterKey.also { log.warn("Sin BACKUP_KEY: las copias se cifran con MASTER_KEY (ejecuta vitrina-actualizar para crearla)") }
    val spaces = Spaces.fromEnv(::env)
    if (spaces == null) log.warn("Sin Spaces: las copias quedan solo en este servidor (configúralas con el comando vitrina-copias)")
    // Las copias viejas (cifradas con MASTER_KEY antes de que existiera BACKUP_KEY) se siguen pudiendo abrir.
    val backups = Backups(config.dataDir, tenants, config.databaseUrl, backupKey, spaces, Backups.oldKeys(::env, config.masterKey))
    val server = VitrinaServer(config, control, tenants, mailer, backups)
    // Sin la llave de Resend: aviso claro en el registro y en el panel → Vigilancia.
    runCatching { warnIfMailOff(control, mailer) }.onFailure { log.warn("No se pudo revisar el correo: {}", it.message) }
    // 1.87: quien ya usa bancos, áreas, cobrar en caja, báscula, ponchador o Recursos Humanos y su plan no los trae los
    // conserva como extra (una sola vez, antes de atender a los equipos: así ninguno ve un candado por un momento).
    runCatching { ModulosNuevos.grandfather(server) }.onFailure { log.error("No se pudo revisar los módulos nuevos", it) }
    // Los planes de masajes y lavadero sin lo que su tipo no ve (una sola vez; quien ya lo usa lo conserva como extra).
    runCatching { PlanesPorTipo.run(server) }.onFailure { log.error("No se pudo limpiar los planes por tipo", it) }
    // La regla única de qué ve cada tipo de negocio: una sola vez, se apaga en cada negocio lo que quedó encendido de otro tipo
    // (sin datos ni extra; se anota en su Actividad). Lo hace la nube en la base de cada negocio, no sus equipos.
    runCatching { TiposDeNegocio.fitBusinessTypes(server) }.onFailure { log.error("No se pudo ajustar los tipos de negocio", it) }
    // La fila de correos: arranca ya para mandar lo que quedó guardado de antes (al apagar o porque Resend no contestaba).
    server.mail.start()
    // Vigilancia (2.7g): revisa cada 5 minutos y avisa por correo.
    server.monitor.start()
    Thread({ runCatching { server.grandfatherPharmacy() }.onFailure { log.error("No se pudo revisar las farmacias", it) }; runCatching { server.startFiscal() }.onFailure { log.error("No se pudo arrancar el envío a la DGII", it) } }, "dgii").apply { isDaemon = true }.start()

    // Tareas de la noche (hora de República Dominicana), en un solo hilo y una detrás de otra. Cada una anota cuándo corrió:
    // le toca a las 3:00 si no ha corrido desde entonces; si el servidor estuvo apagado a esa hora, corre al arrancar (las
    // pesadas, como las copias, esperan a las 3:00 si es de día, salvo que la última buena tenga más de 30 horas).
    val jobs = DailyJobs(control::setting, control::setSetting)
    // Copias de todos los negocios y de la base central (antes de esta anotación, cuenta la última copia hecha).
    jobs.add("copias", lastFallback = { backups.state().lastRun }, heavy = true, lastOk = { backups.state().lastRun }) { backups.runAll(control.allBusinesses().map { it.id }) }
    // Una vez al día, el despachador revisa todos los negocios con facturación (secuencias vencidas por anular, etc.).
    jobs.add("dgii") { server.markFiscalBusinesses() }
    // Renovación automática con la tarjeta guardada (Cobros 2): avisos de 3 días antes y cobros del día. Antes de los avisos
    // de vencimiento, que se saltan a quien renueva solo.
    // Antes, las bajadas de plan programadas que empiezan hoy (Cambiar de plan): así el cobro de hoy ya es del plan nuevo.
    jobs.add("renovaciones") { runCatching { server.planChanges.applyDue() }.onFailure { log.error("Falló el cambio de plan programado", it) }; server.autoRenew.run() }
    // Membresías de los negocios que se cobran solas (Cobros 2 · Parte B): el día que vencen, con la tarjeta que guardó el cliente.
    jobs.add("membresias") { server.memberAuto.runAll() }
    // Avisos de vencimiento del plan (2.8).
    jobs.add("avisos") { server.billing.sendReminders() }
    // Registro de cambios compacto (2.7f): de cada dato queda solo su último cambio. Uno por uno, sin abrirlos todos a la vez.
    jobs.add("compactar", heavy = true) { server.compactAll() }
    // Modo ponchador (60): las fotos de las marcas se guardan 90 días y después se borran solas.
    jobs.add("fotos-ponchador") { server.purgePunchPhotosAll() }
    // WhatsApp automático: el registro de los mensajes se guarda unos 13 meses.
    jobs.add("whatsapp") { control.waPurge(java.sql.Timestamp(System.currentTimeMillis() - 400L * 86_400_000L)) }
    val scheduler = jobs.start(firstDelayMinutes = 2, periodMinutes = 10)
    // Fiados de equipos (88): los recordatorios por correo (1 día antes, el día y los atrasos) salen a la hora que eligió cada
    // negocio (9:00 a. m. de entrada). Se revisa cada hora, a los 5 minutos; mismo hilo que las tareas de la noche (no se cruzan).
    val toNextHour = 65 - java.time.LocalTime.now(Tenants.ZONE).minute.toLong()
    scheduler.scheduleAtFixedRate({
        runCatching { server.fiados.runHourly() }.onFailure { log.error("Falló la revisión de los recordatorios de fiados", it) }
    }, toNextHour % 60, 60, TimeUnit.MINUTES)
    // Pagos del plan en línea que el cliente no terminó de ver (cerró la pestaña, falló la consulta): se le pregunta al banco
    // al arrancar y cada 15 minutos; si se cobraron, el plan se extiende (una sola vez por pago). Mismo hilo: no se cruza con las copias.
    scheduler.scheduleWithFixedDelay({
        runCatching { server.billing.reconcile() }.onFailure { log.error("Falló la revisión de pagos en línea", it) }
        // Cobros automáticos que quedaron sin respuesta del banco: se pregunta cómo quedaron (nunca se cobran otra vez).
        runCatching { server.autoRenew.resolveUnsure() }.onFailure { log.error("Falló la revisión de cobros automáticos", it) }
        runCatching { server.memberAuto.resolveAll() }.onFailure { log.error("Falló la revisión de cobros de membresías", it) }
        // WhatsApp automático (90): los recibos y "Recordar" que no salieron porque Meta estaba ocupado.
        runCatching { server.whatsapp.runRetries() }.onFailure { log.error("Falló la fila de WhatsApp automático", it) }
        // Masajes: los recordatorios de las citas por WhatsApp automático (un día antes, el mismo día y al agendar).
        runCatching { server.citas.runAll() }.onFailure { log.error("Falló la revisión de los recordatorios de citas", it) }
    }, 1, 15, TimeUnit.MINUTES)

    // Tasa del dólar automática: a las 7:00 a. m. (hora de RD) la lee y, si falla, cada hora hasta las 12:00. Se revisa cada
    // 5 minutos en el mismo hilo (no se cruza con las copias).
    scheduler.scheduleWithFixedDelay({
        runCatching { server.tasa.tick() }.onFailure { log.error("Falló la revisión de la tasa del dólar", it) }
    }, 1, 5, TimeUnit.MINUTES)

    val port = env("PORT")?.toIntOrNull() ?: 8080
    log.info("Vitrina POS servidor {} en el puerto {}", AppInfo.VERSION, port)
    val engine = vitrinaEngine(server, port, env("HOST") ?: "0.0.0.0")
    val diag = File(config.dataDir, "diagnostico")
    // Vigía interno (incidente del 11/12): cada 30 s prueba que el servidor conteste, que haya hilos para los pedidos y que la
    // base central dé conexión. Si algo lleva más de 60 s trabado, deja un volcado de hilos en DATA_DIR/diagnostico.
    val autovigia = Autovigia(diag, listOf(
        Autovigia.Check("salud") { selfCheck(port) },
        Autovigia.Check("pedidos") { server.requests.ping(8_000) },
        Autovigia.Check("base-central") { control.ping() },
    ), info = server::diagnostics)
    // Al apagar (reinicio, actualización): todo en menos de ~20 s y nunca se queda trabado (ver shutdownServer).
    Runtime.getRuntime().addShutdownHook(Thread({
        log.info("Apagando el servidor")
        shutdownServer(server, engine, jobs, autovigia, diag)
    }, "apagado"))
    // La primera revisión del vigía interno es a los 30 s (el servidor ya arrancó).
    autovigia.start()
    engine.start(wait = true)
}

/** Prueba del vigía interno: pide /salud a este mismo servidor (pasa por el motor de red como un pedido de afuera). */
private fun selfCheck(port: Int) {
    val c = java.net.URL("http://127.0.0.1:$port/salud").openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
    try {
        c.connectTimeout = 5_000; c.readTimeout = 8_000
        if (c.responseCode != 200) throw java.io.IOException("/salud respondió ${c.responseCode}")
        c.inputStream.use { it.readBytes() }
    } finally { c.disconnect() }
}
