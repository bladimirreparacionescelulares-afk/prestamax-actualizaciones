package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.net.AppErrorReport
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.Timestamp
import kotlin.test.Test

/**
 * Servidor de verdad con datos de ejemplo para mirar y capturar el panel (11 negocios, planes, pagos, actividad, copias).
 * Solo corre con PANELSHOTS_DIR: escribe ahí "listo.txt" con la dirección y la clave, y se queda encendido hasta que
 * aparezca "parar" en esa carpeta (o una hora).
 */
class PanelShots {
    @Test
    fun servidorConDatos() {
        val dir = System.getenv("PANELSHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val token = "panel-prueba"
        // PANELSHOTS_2FA=1: el panel pide también el código de la app (la clave va en la tercera línea de listo.txt).
        val totp = if (System.getenv("PANELSHOTS_2FA") == "1") Totp.newSecret() else ""
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), token, panelTotp = totp)
        val tenants = Tenants(cfg.dataDir, cfg.masterKey)
        val backups = Backups(cfg.dataDir, tenants, url, Secure.bytes(32), null)
        val server = VitrinaServer(cfg, ControlStore(url), tenants, LogMailer(), backups)
        val c = server.control
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        fun sql(q: String, vararg a: Any?) = DriverManager.getConnection(url).use { cn -> cn.prepareStatement(q).use { st -> a.forEachIndexed { i, v -> st.setObject(i + 1, v) }; st.executeUpdate() } }

        data class B(val name: String, val type: String, val plan: String, val devices: Int, val state: String, val days: Int, val web: Boolean = false)
        val list = listOf(
            B("Tecno Celular Méndez", "PHONES", "pro", 2, "paid", 31),
            B("Comunicaciones del Este", "PHONES", "pro", 0, "trial", 1),
            B("Repostería Dulce Alba", "OTHER", "pro", 0, "trial", 1),
            B("ContaPlus Servicios", "OTHER", "pro", 1, "trial", 2),
            B("Spa Armonía Zen", "SPA", "spa", 0, "suspended", 9),
            B("Comercial Ángel", "COLMADO", "pro", 3, "paid", 29),
            B("Perfumería y Accesorios RS", "CLOTHES", "esencial", 1, "trial", 11),
            B("Supermercado y Carnicería La Fe Hermanos del Cibao", "SUPER", "negocio", 1, "trial", 13),
            B("Deli Gourmet", "COLMADO", "pro", 0, "trial", 11, web = true),
            B("Farmacia San Rafael", "PHARMACY", "farmacia-pro", 1, "late", -2),
            B("Lavadero El Brillo", "CARWASH", "lavadero-pro", 2, "trial", 6),
        )
        val ids = runBlocking {
            list.mapIndexed { i, b ->
                val email = "dueno${i + 1}@ejemplo.com.do"
                val id = server.createFromSignup(SignupRequest(email, "Mostrador2026", "Dueño ${i + 1}", b.name, b.type, "1234", plan = b.plan))
                repeat(b.devices) { n -> server.registerDevice(id, if (n == 0) "Caja" else "Caja ${n + 1}", if (n % 2 == 0) "Android" else "Windows", false) }
                when (b.state) {
                    "trial" -> sql("UPDATE suscripcion SET prueba_hasta = ? WHERE negocio_id = ?", Timestamp(now + b.days * day - 3_600_000), id)
                    "paid" -> { sql("UPDATE suscripcion SET prueba_hasta = ? WHERE negocio_id = ?", Timestamp(now - 20 * day), id); c.setPaidUntil(id, now + b.days * day) }
                    "late" -> { sql("UPDATE suscripcion SET prueba_hasta = ? WHERE negocio_id = ?", Timestamp(now - 40 * day), id); c.setPaidUntil(id, now + b.days * day) }
                    "suspended" -> c.setSuspended(id, true)
                }
                sql("UPDATE negocio SET creado = ? WHERE id = ?", Timestamp(now - (20 - i) * day), id)
                c.setBusinessContact(id, if (i % 3 == 0) "809555010$i" else "", if (b.web) "web" else "app")
                if (i == 0) tenants.use(id) { it.applyLocal(Op.SaveSettings(mapOf("taxId" to "131-23456-7", "phone" to "809-555-0100")), "Prueba", "Nube") }
                id
            }
        }
        // Equipos con su versión (Versiones) y uso reciente.
        sql("UPDATE equipo SET version = '1.86.1', ultimo_uso = ? WHERE negocio_id IN (?, ?)", Timestamp(now - 3_600_000), ids[0], ids[5])
        sql("UPDATE equipo SET version = '1.85.0', ultimo_uso = ? WHERE negocio_id = ?", Timestamp(now - 2 * day), ids[3])
        c.addExtraModule(ids[7], "pedido", 50000)
        // La farmacia con extras de farmacia y RNC (para "Editar datos": al pasarla a supermercado sugiere el plan y quitar los extras).
        c.addExtraModule(ids[9], "seguros", 50000)
        c.addExtraModule(ids[9], "pedido", 30000)
        tenants.use(ids[9]) { it.applyLocal(Op.SaveSettings(mapOf("taxId" to "1-01-50000-2", "phone" to "809-555-0199")), "Prueba", "Nube") }
        // Pagos: dos aprobados este mes, uno el mes pasado, uno rechazado, una transferencia por revisar y un PayPal sin terminar.
        fun pay(biz: Long, plan: String, amount: Long, method: String, state: String, at: Long, until: Long? = null, card: String = "", order: String = "", ref: String = "") =
            sql("INSERT INTO pago(negocio_id, plan_id, meses, monto, metodo, estado, creado, resuelto, hasta, tarjeta, orden, referencia) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                biz, plan, amount, method, state, Timestamp(at), if (state == "aprobado" || state == "rechazado") Timestamp(at + 600_000) else null, until?.let(::Timestamp), card, order, ref)
        pay(ids[0], "pro", 349000, "tarjeta-azul", "aprobado", now - 7 * day, now + 31 * day, card = "Visa ••1111")
        pay(ids[0], "pro", 349000, "transferencia", "rechazado", now - 7 * day - 3_600_000)
        pay(ids[5], "pro", 349000, "transferencia", "aprobado", now - 2 * day, now + 29 * day, ref = "88213")
        pay(ids[5], "pro", 349000, "transferencia", "aprobado", now - 33 * day, now - 2 * day)
        pay(ids[6], "esencial", 99000, "transferencia", "pendiente", now - 5 * 3_600_000, ref = "BP-55120")
        pay(ids[0], "pro", 349000, "paypal", "en_linea", now - 6 * day, order = "VTP-48213")
        c.setSetting("cobro.cuentas", "Banco Popular · Ahorros · 812-345678-9 · A nombre de Vitrina POS\nBanreservas · Corriente · 960-502888-6 · A nombre de Vitrina POS")
        // Tasa del dólar sola cada día (maqueta): los últimos 5 días leídos del Banco Central y la de hoy con 3 %.
        // PANELSHOTS_TASA=salto (saltó 6.2 %), fallo (hoy no se pudo leer) o mano (apagada, a mano).
        val today = java.time.LocalDate.now(Tenants.ZONE)
        val at7 = today.atTime(7, 0).atZone(Tenants.ZONE).toInstant().toEpochMilli()
        listOf(6119L, 6122L, 6120L, 6126L, 6126L).forEachIndexed { i, r -> c.saveDollarRate(today.minusDays(4L - i), "bc", r, at7 - (4L - i) * day) }
        val tasaShot = System.getenv("PANELSHOTS_TASA").orEmpty()
        server.tasa.savePanel(tasaShot != "mano", "bc", 3, at7)
        if (tasaShot == "mano") c.setSetting("cobro.tasa", "6113")
        if (tasaShot == "salto") { c.saveDollarRate(today, "bc", 6506, at7); c.setSetting("cobro.tasa.pendiente", "6506"); c.setSetting("cobro.tasa.aplicada", (at7 - day).toString()) }
        if (tasaShot == "fallo") { sql("DELETE FROM tasa_dolar WHERE dia = ?", java.sql.Date.valueOf(today)); c.setSetting("cobro.tasa.aplicada", (at7 - day).toString()); c.setSetting("tasa.fallo", (at7 + 60_000).toString()) }
        val prev = java.time.ZonedDateTime.now(Tenants.ZONE).minusMonths(1)
        c.setSetting("panel.mensual.%04d-%02d".format(prev.year, prev.monthValue), "349000")
        // Actividad como la de verdad (filas viejas, tal cual se guardan).
        fun log(daysAgo: Double, action: String, detail: String) = sql("INSERT INTO admin_actividad(accion, detalle, creado) VALUES (?, ?, ?)", action, detail, Timestamp(now - (daysAgo * day).toLong()))
        log(7.0, "Suspendió", "negocio ${ids[4]}")
        log(4.0, "Cambió precios", "masajes-basico: 50000/500000")
        log(3.99, "Cambió precios", "spa: 150000/1500000")
        log(3.98, "Cambió los límites de un plan", "lavadero-pro: 20 equipos, 0 usuarios, 0 sucursales")
        log(3.97, "Agregó un módulo a un plan", "esencial · cotizaciones")
        log(2.5, "Restableció una contraseña", "dueno2@ejemplo.com.do")
        log(2.0, "Registró un pago", "negocio ${ids[5]} hasta ${now + 29 * day}")
        log(1.9, "Aprobó un pago", "Comercial Ángel · RD$ 3,490.00")
        log(1.2, "Extendió la prueba", "negocio ${ids[3]} · 7 días")
        log(0.3, "Agregó un módulo", "negocio ${ids[7]} · pedido")
        log(0.2, "Pidió hacer las copias ahora", "")
        log(0.1, "Algo nuevo del servidor", "negocio ${ids[2]} el ${now - day}")
        // Registro del panel (Seguridad): entradas y cambios de los últimos días.
        fun plog(minAgo: Long, action: String, detail: String = "Chrome en Windows", place: String = "Santiago, RD") =
            sql("INSERT INTO panel_registro(accion, detalle, lugar, cuando) VALUES (?, ?, ?, ?)", action, detail, place, Timestamp(now - minAgo * 60_000))
        plog(26 * 60 + 40, PanelSeguro.LOGIN)
        plog(26 * 60 + 30, "Cambió el precio del plan Pro")
        plog(5 * 60, PanelSeguro.LOGIN, "Safari en iPhone")
        plog(5 * 60 - 3, "Aprobó el pago de Comercial Ángel", "Safari en iPhone")
        plog(4 * 60, "Intento fallido de entrar", "Clave incorrecta", "Miami, EE. UU.")
        plog(40, "Suspendió a Spa Armonía Zen")
        plog(12, "Restableció la contraseña de dueno2@ejemplo.com.do")
        // Vigilancia y errores.
        c.addPastAlert("caida", "El servidor no respondía", "Volvió a funcionar.", now - day - 11 * 60_000, now - day)
        c.addAppError("fp-ejemplo", ids[0], "eq_x", AppErrorReport("IllegalStateException: la báscula no respondió", "ScaleReader.kt:88", "Vender", "java.lang.IllegalStateException: la báscula no respondió\n\tat ScaleReader.read(ScaleReader.kt:88)", "1.86.1", "Android", "Galaxy A15", now - 3_600_000))
        runCatching { backups.runAll(ids) }.onFailure { println("copias: ${it.message}") }
        runCatching { server.monitor.check() }

        val port = 18095
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        File(dir, "listo.txt").writeText("http://127.0.0.1:$port/panel\n$token\n$totp\n")
        val stop = File(dir, "parar")
        val until = System.currentTimeMillis() + 60 * 60_000L
        while (!stop.exists() && System.currentTimeMillis() < until) Thread.sleep(500)
        stop.delete(); File(dir, "listo.txt").delete()
        engine.stop(500, 1000)
        tenants.close(); c.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }
}
