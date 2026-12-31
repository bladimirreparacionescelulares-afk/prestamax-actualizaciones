package com.vitrinapos.server

import java.sql.Timestamp
import java.util.Base64

/**
 * Seguridad de las cuentas (V33): verificación en dos pasos (app de códigos o correo) con códigos de respaldo, los
 * navegadores que ya entraron, "Dónde has entrado" (cada sesión de Mi cuenta se puede cerrar sola), "Confirma que eres
 * tú" antes de lo delicado y el registro del panel. La clave de la app de códigos se guarda cifrada con la MASTER_KEY;
 * los códigos (de respaldo y por correo) solo como huella.
 */
class SeguridadCuenta(private val control: ControlStore, private val masterKey: ByteArray) {

    data class Estado(val active: Boolean, val method: String, val since: Long?, val backupLeft: Int)

    sealed class Check {
        object Ok : Check()
        data class Wrong(val left: Int) : Check()
        data class Locked(val until: Long) : Check()
    }

    data class Acceso(
        val id: Long, val at: Long, val type: String, val browser: String, val place: String,
        val session: String, val closed: Boolean, val last: Long,
    )

    private fun seal(s: String) = Base64.getEncoder().encodeToString(ServerPlatform.seal(masterKey, s.toByteArray()))
    private fun open(s: String) = String(ServerPlatform.open(masterKey, Base64.getDecoder().decode(s)))
    private fun emailHash(acc: Long, code: String) = Secure.sha256("correo-2p|$acc|${code.filter { it.isDigit() }}")

    // ---------- Estado ----------

    fun state(acc: Long): Estado = control.tx { c ->
        val row = c.q("SELECT activo, metodo, activado FROM cuenta_dos_pasos WHERE cuenta_id = ?", acc) {
            Triple(it.getBoolean(1), it.getString(2), it.getTimestamp(3)?.time)
        }.firstOrNull()
        val left = c.q("SELECT count(*) FROM cuenta_respaldo WHERE cuenta_id = ? AND usado IS NULL", acc) { it.getInt(1) }.single()
        if (row == null || !row.first) Estado(false, row?.second ?: "app", null, 0) else Estado(true, row.second, row.third, left)
    }

    fun active(acc: Long): Boolean = state(acc).active

    // ---------- Encender y apagar ----------

    /** Paso 2 con la app: una clave nueva (aún apagada). Si ya estaba encendida, no la toca y devuelve null. */
    fun startApp(acc: Long): String? = control.tx { c ->
        val on = c.q("SELECT activo FROM cuenta_dos_pasos WHERE cuenta_id = ?", acc) { it.getBoolean(1) }.firstOrNull() == true
        if (on) return@tx null
        val secret = Totp.newSecret()
        c.u("""INSERT INTO cuenta_dos_pasos(cuenta_id, metodo, secreto, activo, ultimo_paso) VALUES (?, 'app', ?, FALSE, -1)
               ON CONFLICT (cuenta_id) DO UPDATE SET metodo = 'app', secreto = EXCLUDED.secreto, activo = FALSE, ultimo_paso = -1""", acc, seal(secret))
        secret
    }

    /** Paso 2 por correo: queda el método elegido (aún apagado); el código lo manda quien llama con [newEmailCode]. */
    fun startEmail(acc: Long): Boolean = control.tx { c ->
        val on = c.q("SELECT activo FROM cuenta_dos_pasos WHERE cuenta_id = ?", acc) { it.getBoolean(1) }.firstOrNull() == true
        if (on) return@tx false
        c.u("""INSERT INTO cuenta_dos_pasos(cuenta_id, metodo, secreto, activo) VALUES (?, 'correo', '', FALSE)
               ON CONFLICT (cuenta_id) DO UPDATE SET metodo = 'correo', secreto = '', activo = FALSE""", acc)
        true
    }

    /**
     * Comprueba el primer código y la enciende; devuelve los 10 códigos de respaldo (se muestran una sola vez) o null si
     * el código no es bueno. Sin encender todavía no hay bloqueo, pero cuenta para el límite por IP de quien llama.
     */
    fun confirm(acc: Long, code: String, now: Long = System.currentTimeMillis()): List<String>? {
        val ok = control.tx { c ->
            val row = c.q("SELECT metodo, secreto, activo FROM cuenta_dos_pasos WHERE cuenta_id = ? FOR UPDATE", acc) {
                Triple(it.getString(1), it.getString(2), it.getBoolean(3))
            }.firstOrNull() ?: return@tx false
            if (row.third) return@tx false
            val good = when (row.first) {
                "app" -> Totp.verify(open(row.second), code, now)?.also { step ->
                    c.u("UPDATE cuenta_dos_pasos SET ultimo_paso = ? WHERE cuenta_id = ?", step, acc)
                } != null
                else -> useEmailCode(c, acc, code)
            }
            if (good) c.u("UPDATE cuenta_dos_pasos SET activo = TRUE, activado = now(), intentos = 0, bloqueado_hasta = NULL WHERE cuenta_id = ?", acc)
            good
        }
        return if (ok) newBackups(acc) else null
    }

    /** Apaga la verificación y borra la clave y los códigos de respaldo. */
    fun disable(acc: Long) = control.tx { c ->
        c.u("DELETE FROM cuenta_dos_pasos WHERE cuenta_id = ?", acc)
        c.u("DELETE FROM cuenta_respaldo WHERE cuenta_id = ?", acc)
        c.u("DELETE FROM cuenta_codigo_correo WHERE cuenta_id = ?", acc)
    }

    /** 10 códigos de respaldo nuevos (los de antes dejan de servir). */
    fun newBackups(acc: Long): List<String> {
        val codes = CodigosRespaldo.generate()
        control.tx { c ->
            c.u("DELETE FROM cuenta_respaldo WHERE cuenta_id = ?", acc)
            codes.forEach { c.u("INSERT INTO cuenta_respaldo(cuenta_id, huella) VALUES (?, ?)", acc, CodigosRespaldo.hash(acc, it)) }
        }
        return codes
    }

    // ---------- Códigos por correo ----------

    /** Un código nuevo para mandar por correo, o null si hay otro sin usar pedido hace menos de [waitMs] (45 s). */
    fun newEmailCode(acc: Long, now: Long = System.currentTimeMillis(), waitMs: Long = 45_000): String? = control.tx { c ->
        val last = c.q("SELECT creado FROM cuenta_codigo_correo WHERE cuenta_id = ? AND NOT usado AND intentos < 5 ORDER BY id DESC LIMIT 1", acc) { it.getTimestamp(1).time }.firstOrNull()
        if (last != null && now - last < waitMs) return@tx null
        val code = Secure.digits(6)
        c.u("UPDATE cuenta_codigo_correo SET usado = TRUE WHERE cuenta_id = ? AND NOT usado", acc)
        c.u("INSERT INTO cuenta_codigo_correo(cuenta_id, huella, vence, creado) VALUES (?, ?, ?, ?)", acc, emailHash(acc, code), Timestamp(now + 10 * 60_000), Timestamp(now))
        code
    }

    private fun useEmailCode(c: java.sql.Connection, acc: Long, code: String): Boolean {
        val row = c.q("SELECT id, huella, intentos FROM cuenta_codigo_correo WHERE cuenta_id = ? AND NOT usado AND vence > now() ORDER BY id DESC LIMIT 1 FOR UPDATE", acc) {
            Triple(it.getLong(1), it.getString(2), it.getInt(3))
        }.firstOrNull() ?: return false
        if (row.third >= 5) return false
        if (!Secure.same(row.second, emailHash(acc, code))) { c.u("UPDATE cuenta_codigo_correo SET intentos = intentos + 1 WHERE id = ?", row.first); return false }
        c.u("UPDATE cuenta_codigo_correo SET usado = TRUE WHERE id = ?", row.first)
        return true
    }

    // ---------- Al entrar ----------

    /**
     * El código al entrar (de la app, del correo o de respaldo). 5 malos seguidos bloquean 15 minutos, igual que la
     * contraseña; uno bueno borra la cuenta de intentos. El mismo código de la app no sirve dos veces.
     */
    fun verify(acc: Long, input: String, backup: Boolean = false, now: Long = System.currentTimeMillis()): Check = control.tx { c ->
        val row = c.q("SELECT metodo, secreto, ultimo_paso, intentos, bloqueado_hasta FROM cuenta_dos_pasos WHERE cuenta_id = ? AND activo FOR UPDATE", acc) {
            listOf(it.getString(1), it.getString(2), it.getLong(3), it.getInt(4), it.getTimestamp(5)?.time)
        }.firstOrNull() ?: return@tx Check.Ok // sin la verificación encendida no hay nada que revisar
        val until = row[4] as Long?
        if (until != null && until > now) return@tx Check.Locked(until)
        val good = when {
            backup -> {
                val id = c.q("SELECT id FROM cuenta_respaldo WHERE cuenta_id = ? AND huella = ? AND usado IS NULL", acc, CodigosRespaldo.hash(acc, input)) { it.getLong(1) }.firstOrNull()
                id != null && c.u("UPDATE cuenta_respaldo SET usado = now() WHERE id = ? AND usado IS NULL", id) == 1
            }
            row[0] == "app" -> Totp.verify(open(row[1] as String), input, now, row[2] as Long)?.also { step ->
                c.u("UPDATE cuenta_dos_pasos SET ultimo_paso = ? WHERE cuenta_id = ?", step, acc)
            } != null
            else -> useEmailCode(c, acc, input)
        }
        if (good) {
            c.u("UPDATE cuenta_dos_pasos SET intentos = 0, bloqueado_hasta = NULL WHERE cuenta_id = ?", acc)
            Check.Ok
        } else {
            val tries = (row[3] as Int) + 1
            if (tries >= 5) {
                val lock = now + 15 * 60_000
                c.u("UPDATE cuenta_dos_pasos SET intentos = 0, bloqueado_hasta = ? WHERE cuenta_id = ?", Timestamp(lock), acc)
                Check.Locked(lock)
            } else {
                c.u("UPDATE cuenta_dos_pasos SET intentos = ? WHERE cuenta_id = ?", tries, acc)
                Check.Wrong(5 - tries)
            }
        }
    }

    fun method(acc: Long): String = state(acc).method

    // ---------- Navegadores ----------

    /** Huella de la cookie del navegador (la cookie es al azar; aquí solo su huella). */
    fun browserPrint(acc: Long, cookie: String) = Secure.sha256("navegador|$acc|$cookie")

    fun knownBrowser(acc: Long, print: String): Boolean =
        control.tx { c -> c.q("SELECT 1 FROM cuenta_navegador WHERE cuenta_id = ? AND huella = ?", acc, print) { 1 }.isNotEmpty() }

    fun trustedBrowser(acc: Long, print: String, now: Long = System.currentTimeMillis()): Boolean = control.tx { c ->
        c.q("SELECT confiable_hasta FROM cuenta_navegador WHERE cuenta_id = ? AND huella = ?", acc, print) { it.getTimestamp(1)?.time }.firstOrNull()?.let { it > now } == true
    }

    /** Lo recuerda (para no avisar otra vez); con [trustDays], tampoco pide el código en ese tiempo. */
    fun rememberBrowser(acc: Long, print: String, trustDays: Int? = null, now: Long = System.currentTimeMillis()) = control.tx { c ->
        val until = trustDays?.let { Timestamp(now + it * 86_400_000L) }
        c.u("""INSERT INTO cuenta_navegador(cuenta_id, huella, confiable_hasta) VALUES (?, ?, ?)
               ON CONFLICT (cuenta_id, huella) DO UPDATE SET visto = now(),
               confiable_hasta = COALESCE(EXCLUDED.confiable_hasta, cuenta_navegador.confiable_hasta)""", acc, print, until)
    }

    /** Ningún navegador queda de confianza (al apagar la verificación, "No fui yo" o cambiar la contraseña). */
    fun untrustBrowsers(acc: Long) = control.tx { c -> c.u("UPDATE cuenta_navegador SET confiable_hasta = NULL WHERE cuenta_id = ?", acc) }

    // ---------- Dónde has entrado ----------

    fun logAccess(acc: Long, type: String, browser: String, place: String, session: String = ""): Long = control.tx { c ->
        c.q("INSERT INTO cuenta_acceso(cuenta_id, tipo, navegador, lugar, sesion) VALUES (?, ?, ?, ?, ?) RETURNING id",
            acc, type, browser.take(80), place.take(80), session) { it.getLong(1) }.single()
    }

    fun accesses(acc: Long, days: Int = 30, limit: Int = 40): List<Acceso> = control.tx { c ->
        c.q("""SELECT id, cuando, tipo, navegador, lugar, sesion, cerrada, ultimo FROM cuenta_acceso
               WHERE cuenta_id = ? AND cuando > now() - make_interval(days => ?) ORDER BY cuando DESC LIMIT ?""", acc, days, limit) {
            Acceso(it.getLong(1), it.getTimestamp(2).time, it.getString(3), it.getString(4), it.getString(5), it.getString(6), it.getBoolean(7), it.getTimestamp(8).time)
        }
    }

    /** La sesión de Mi cuenta sigue abierta (no la cerraron desde "Dónde has entrado"); de paso guarda su último uso. */
    fun sessionOpen(acc: Long, session: String): Boolean = control.tx { c ->
        c.u("UPDATE cuenta_acceso SET ultimo = now() WHERE cuenta_id = ? AND sesion = ? AND NOT cerrada", acc, session) == 1
    }

    fun closeSession(acc: Long, id: Long): Boolean =
        control.tx { c -> c.u("UPDATE cuenta_acceso SET cerrada = TRUE WHERE cuenta_id = ? AND id = ? AND sesion <> ''", acc, id) == 1 }

    fun closeAllSessions(acc: Long) = control.tx { c -> c.u("UPDATE cuenta_acceso SET cerrada = TRUE WHERE cuenta_id = ? AND sesion <> ''", acc) }

    // ---------- Confirma que eres tú ----------

    fun confirmSession(acc: Long, session: String, minutes: Int = 10) = control.tx { c ->
        c.u("UPDATE cuenta_acceso SET confirmado_hasta = now() + make_interval(mins => ?) WHERE cuenta_id = ? AND sesion = ?", minutes, acc, session)
    }

    fun confirmed(acc: Long, session: String): Boolean = control.tx { c ->
        c.q("SELECT confirmado_hasta > now() FROM cuenta_acceso WHERE cuenta_id = ? AND sesion = ? AND NOT cerrada", acc, session) { it.getBoolean(1) }.firstOrNull() == true
    }

    // ---------- Registro del panel ----------

    data class PanelEntry(val at: Long, val action: String, val detail: String, val place: String)

    fun panelLog(action: String, detail: String = "", place: String = "") = control.tx { c ->
        c.u("INSERT INTO panel_registro(accion, detalle, lugar) VALUES (?, ?, ?)", action.take(120), detail.take(300), place.take(80))
    }

    fun panelLogs(limit: Int = 50): List<PanelEntry> = control.tx { c ->
        c.q("SELECT cuando, accion, detalle, lugar FROM panel_registro ORDER BY cuando DESC LIMIT ?", limit) {
            PanelEntry(it.getTimestamp(1).time, it.getString(2), it.getString(3), it.getString(4))
        }
    }

    companion object {
        /** "Chrome en Windows", "Safari en iPhone"… del User-Agent (nunca se guarda entero). */
        fun browserName(ua: String?): String {
            val u = ua.orEmpty()
            if (u.startsWith("VitrinaPOS") || u.contains("Ktor")) return "App Vitrina POS"
            val b = when {
                u.contains("Edg/") -> "Edge"; u.contains("OPR/") || u.contains("Opera") -> "Opera"
                u.contains("SamsungBrowser") -> "Samsung Internet"; u.contains("Firefox/") || u.contains("FxiOS") -> "Firefox"
                u.contains("CriOS") || u.contains("Chrome/") -> "Chrome"; u.contains("Safari/") -> "Safari"; else -> "Navegador"
            }
            val os = when {
                u.contains("iPhone") -> "iPhone"; u.contains("iPad") -> "iPad"; u.contains("Android") -> "Android"
                u.contains("Windows") -> "Windows"; u.contains("Mac OS X") || u.contains("Macintosh") -> "Mac"
                u.contains("CrOS") -> "Chromebook"; u.contains("Linux") -> "Linux"; else -> ""
            }
            return if (os.isEmpty()) b else "$b en $os"
        }

        /**
         * Ciudad aproximada si el proxy de adelante la manda (Cloudflare: cf-ipcity / cf-ipcountry). Solo es una pista para
         * el dueño ("aprox."), nunca para decidir nada.
         */
        fun place(city: String?, country: String?): String {
            val ct = city.orEmpty().trim().take(40)
            val co = when (val c = country.orEmpty().trim().uppercase()) { "", "XX", "T1" -> ""; "DO" -> "RD"; "US" -> "EE. UU."; else -> c }
            return listOf(ct, co).filter { it.isNotEmpty() }.joinToString(", ")
        }
    }
}
