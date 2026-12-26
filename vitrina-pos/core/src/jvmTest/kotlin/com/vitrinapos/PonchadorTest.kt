package com.vitrinapos

import com.vitrinapos.data.Attendance
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.kioskPunch
import com.vitrinapos.data.logKioskClose
import com.vitrinapos.data.printCarnet
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.data.setPunchPin
import com.vitrinapos.data.undoVoidPunch
import com.vitrinapos.data.voidPunch
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Modo ponchador (60): el PIN de ponchar (único y con huella, también para quien no usa el programa), el carnet con QR
 * que se invalida al reimprimirlo, la entrada o salida sola, la pregunta si marcó hace poco, la pausa tras 5 PIN malos,
 * la foto obligatoria (sin foto no se anota, salvo con permiso del administrador), anular una marca y que se borren las
 * fotos de más de 90 días. Se lee siempre de la base (no de los flujos).
 */
class PonchadorTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "ponchador"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, requireCash = false))
        val id = r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(id).executeAsOne()
    }

    private fun Repository.user(id: Long) = db.appUserQueries.selectById(id).executeAsOne()

    /** Este equipo encendido como ponchador (como lo hace Configuración → Ponchador). */
    private fun Repository.station(photo: Boolean = true, name: String = "Entrada principal") {
        applyLocal(Op.SetPonchador(deviceId, name, true, pinOn = true, qrOn = true, photo = photo, by = "Bladimir Sánchez"))
    }

    private fun at(d: LocalDate, h: Int, m: Int) = Time.startOfDay(d) + (h * 60 + m) * 60_000L

    private fun Repository.punches(userId: Long) = db.timeClockQueries.reviewBetween(0, Long.MAX_VALUE).executeAsList().filter { it.userId == userId }.sortedBy { it.at }

    @Test
    fun pinDePoncharUnicoYConHuella(): Unit = runBlocking {
        val r = repo()
        // Pedro no usa el programa (sin PIN de entrar), pero poncha con su PIN de ponchar.
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez", jobTitle = "Delivery"))
        val ana = r.saveEmployee(EmployeeDraft(null, "Ana Pérez", jobTitle = "Cajera"))
        assertEquals(0L, r.user(pedro).usesApp)
        r.setPunchPin(pedro, "4821")
        val hash = r.user(pedro).punchPin
        // Con sal y PBKDF2, como el PIN de entrar (nunca el PIN tal cual), y aparte de ese.
        assertTrue(hash.startsWith("p2\$${Ponchador.PIN_ITERATIONS}\$"), hash)
        assertTrue("4821" !in hash)
        assertTrue(Crypto.verifyPin(hash, "4821"))
        assertEquals("", r.user(pedro).pinHash)
        // Único en el negocio.
        assertFailsWith<RuleException> { r.setPunchPin(ana, "4821") }
        assertEquals("", r.user(ana).punchPin)
        r.setPunchPin(ana, "1357")
        // 4 números, ni más ni menos.
        assertFailsWith<RuleException> { r.setPunchPin(ana, "12a4") }
        assertFailsWith<RuleException> { r.setPunchPin(ana, "12345") }
        val users = r.db.appUserQueries.selectAll().executeAsList()
        assertEquals(pedro, Ponchador.findByPin(users, "4821")?.id)
        assertEquals(ana, Ponchador.findByPin(users, "1357")?.id)
        assertNull(Ponchador.findByPin(users, "0000"))
        // Uno que no tiene nadie.
        val free = Ponchador.freePin(users, null)
        assertTrue(Ponchador.validPin(free) && !Ponchador.pinTaken(users, free, null))
        // Cambiarlo: el viejo deja de servir.
        r.setPunchPin(pedro, "9024")
        assertNull(Ponchador.findByPin(r.db.appUserQueries.selectAll().executeAsList(), "4821"))
        // El PIN de ponchar no deja entrar al programa.
        assertTrue(r.pinAttempt(r.user(pedro), "9024", true) !is Repository.PinResult.Ok)
    }

    @Test
    fun carnetViejoDejaDeServir(): Unit = runBlocking {
        val r = repo("carnet")
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez"))
        val first = r.printCarnet(pedro)
        val key = r.currentSettings().punchKey
        assertTrue(key.length >= 24)
        assertEquals(1L, r.user(pedro).carnetVersion)
        assertEquals(pedro, Ponchador.checkQr(key, first, r.db.appUserQueries.selectAll().executeAsList())?.id)
        // Reimprimir (lo perdió): sube la versión y el viejo ya no sirve.
        val second = r.printCarnet(pedro)
        val users = r.db.appUserQueries.selectAll().executeAsList()
        assertEquals(2L, r.user(pedro).carnetVersion)
        assertNull(Ponchador.checkQr(key, first, users))
        assertEquals(pedro, Ponchador.checkQr(key, second, users)?.id)
        // Uno hecho a mano (firma inventada) o con otra llave no sirve.
        val c = Ponchador.parseQr(second)!!
        assertNull(Ponchador.checkQr(key, "VPC1.${c.userId}.${c.version}.0123456789abcdef0123", users))
        assertNull(Ponchador.checkQr("otra-llave-de-otro-negocio-000000", second, users))
        // El ponchador también lo rechaza al anotar (aunque un equipo sin internet lo hubiera aceptado).
        r.station(photo = false)
        val now = Time.now()
        assertFailsWith<RuleException> { r.applyLocal(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.QR, qr = first, device = r.deviceId)) }
        r.applyLocal(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.QR, qr = second, device = r.deviceId))
        assertEquals(Ponchador.QR, r.punches(pedro).single().method)
    }

    @Test
    fun entradaYSalidaSolasConTardanzaYHoras(): Unit = runBlocking {
        val r = repo("toggle")
        r.station(photo = false)
        val ana = r.saveEmployee(EmployeeDraft(null, "Ana Pérez"))
        r.setUserWork(ana, WorkSchedule((1..7).toSet(), 8 * 60, 17 * 60, 60, 10), false, 0.0)
        val d = Time.local(Time.now()).date.plus(DatePeriod(days = -1))
        fun last() = r.db.timeClockQueries.lastOf(ana).executeAsOneOrNull()
        // Primera marca del día: entrada.
        val inAt = at(d, 8, 15)
        assertEquals(Attendance.IN, Ponchador.nextKind(last(), inAt))
        val u = r.user(ana)
        val entry = Ponchador.result(u, Attendance.IN, inAt, emptyList())
        assertTrue(entry.entry); assertEquals(15, entry.late); assertEquals("15 min tarde", entry.badge); assertEquals("¡Buenos días, Ana!", entry.title)
        assertEquals("✓ A tiempo", Ponchador.result(u, Attendance.IN, at(d, 8, 5), emptyList()).badge)
        r.kioskPunch(Op.KioskPunch(ana, Attendance.IN, inAt, Ponchador.PIN, station = "Entrada principal"))
        // La siguiente: salida (sola).
        val outAt = at(d, 17, 51)
        assertEquals(Attendance.OUT, Ponchador.nextKind(last(), outAt))
        val before = r.punches(ana)
        val exit = Ponchador.result(u, Attendance.OUT, outAt, before)
        assertTrue(!exit.entry)
        assertEquals(9 * 60 + 36, exit.worked)
        assertEquals(36, exit.extra)
        assertEquals("Hoy: 9 h 36 min · 36 min extra", exit.badge)
        assertTrue(exit.title.startsWith("¡Hasta mañana, Ana"))
        r.kioskPunch(Op.KioskPunch(ana, Attendance.OUT, outAt, Ponchador.PIN, station = "Entrada principal"))
        // Quedan en la asistencia de siempre (la nómina y las horas extras las usan igual).
        val rows = r.punches(ana)
        assertEquals(listOf(Attendance.IN, Attendance.OUT), rows.map { it.kind })
        assertEquals("Entrada principal", rows.first().station)
        val day = Attendance.days(rows, WorkSchedule.parse(r.user(ana).schedule), d, d, Time.now()).single()
        assertEquals(15, day.late); assertEquals(36, day.extra)
        // Otra vez: entrada (un turno nuevo).
        assertEquals(Attendance.IN, Ponchador.nextKind(last(), outAt + 3_600_000L * 14))
        // Un equipo que no está encendido como ponchador no anota.
        assertFailsWith<RuleException> { r.applyLocal(Op.KioskPunch(ana, Attendance.IN, outAt + 60_000L * 120, Ponchador.PIN, device = "otro-equipo")) }
    }

    @Test
    fun marcoHacePocoSePregunta() {
        val now = Time.now()
        fun tc(kind: String, ms: Long) = com.vitrinapos.db.TimeClock(1, 1, "Luis Méndez", kind, ms, Attendance.dayOf(ms), "", "", "", 0, ms, "", "", "", "", "", "", null)
        val u = com.vitrinapos.db.AppUser(1, "Luis Méndez", "", Roles.SELLER, 1, 0, "", "", "", "", "", "", 0, "", "", "", "", "", 0, 0.0, 0, "QUINCENAL", "",
            1, "", "", null, "FIJO", "EFECTIVO", "", "", "", "", "", "", 0, 0, 0, 0, "")
        val last = tc(Attendance.IN, now - 2 * 60_000L)
        assertNotNull(Ponchador.recentAt(last, now))
        val rec = Ponchador.recent(u, last, now)
        assertEquals("Luis, ya marcaste la entrada", rec.title)
        assertTrue(rec.line.startsWith("hace 2 minutos ("), rec.line)
        assertEquals("Marcar salida", rec.button)
        // Pasados 5 minutos ya no se pregunta.
        assertNull(Ponchador.recentAt(tc(Attendance.IN, now - 5 * 60_000L - 1), now))
        assertEquals("Marcar entrada", Ponchador.recent(u, tc(Attendance.OUT, now - 30_000L), now).button)
    }

    @Test
    fun pausaDespuesDeCincoPinMalos() {
        var saved: String? = null
        val lock = Ponchador.Lockout({ saved }, { saved = it })
        val now = 1_000_000L
        repeat(4) { i ->
            val (until, left) = lock.fail(now + i)
            assertEquals(0L, until); assertEquals(4 - i, left)
        }
        assertEquals(0L, lock.pausedUntil(now + 10))
        val (until, _) = lock.fail(now + 5)
        assertEquals(now + 5 + Ponchador.PAUSE_MS, until)
        assertEquals(until, lock.pausedUntil(now + 30_000))
        // Pasado el minuto se empieza de nuevo (un intento malo no vuelve a pausar).
        assertEquals(0L, lock.pausedUntil(until + 1))
        assertEquals(0L, lock.fail(until + 1).first)
        // Un PIN bueno reinicia la cuenta.
        lock.ok()
        repeat(4) { lock.fail(until + 10) }
        assertEquals(0L, lock.pausedUntil(until + 20))
        // Se guarda en el equipo (cerrar la app no quita la pausa).
        lock.fail(until + 30)
        assertEquals(until + 30 + Ponchador.PAUSE_MS, Ponchador.Lockout({ saved }, { saved = it }).pausedUntil(until + 40))
    }

    @Test
    fun sinFotoNoSeAnotaSalvoConPermisoDelAdministrador(): Unit = runBlocking {
        val r = repo("foto")
        r.station(photo = true)
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez"))
        val now = Time.now()
        // Foto obligatoria: sin foto no se anota.
        val e = assertFailsWith<RuleException> { r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.PIN)) }
        assertTrue(e.message!!.contains("foto"), e.message)
        assertEquals(0, r.punches(pedro).size)
        // Solo un administrador (o Recursos Humanos) puede permitir ponchar sin foto, y queda anotado quién.
        assertFailsWith<RuleException> { r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.ADMIN, allowedBy = "Pedro Gómez")) }
        r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.ADMIN, allowedBy = "Bladimir Sánchez"))
        val p = r.punches(pedro).single()
        assertEquals(Ponchador.ADMIN, p.method); assertEquals("Bladimir Sánchez", p.allowedBy); assertEquals("", p.photo)
        // Con la foto, sin problema.
        r.kioskPunch(Op.KioskPunch(pedro, Attendance.OUT, now + 120_000L, Ponchador.PIN, photo = "pc_${now}_1234.jpg"))
        assertEquals("pc_${now}_1234.jpg", r.punches(pedro).last().photo)
        // Un nombre de archivo raro no se acepta.
        assertFailsWith<RuleException> { r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, now + 300_000L, Ponchador.PIN, photo = "../etc/passwd")) }
        // En la actividad.
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action.startsWith("Ponchó sin foto (lo permitió Bladimir Sánchez)") })
        // Sin internet se guarda en el equipo y se envía después (con su foto).
        assertTrue(OfflineQueue.allowed(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.PIN)))
    }

    @Test
    fun anularUnaMarcaLaQuitaDeLasHoras(): Unit = runBlocking {
        val r = repo("anular")
        r.station(photo = false)
        val ana = r.saveEmployee(EmployeeDraft(null, "Ana Pérez"))
        r.setUserWork(ana, WorkSchedule((1..7).toSet(), 8 * 60, 17 * 60, 60, 10), false, 0.0)
        val d = Time.local(Time.now()).date.plus(DatePeriod(days = -1))
        r.kioskPunch(Op.KioskPunch(ana, Attendance.IN, at(d, 7, 58), Ponchador.PIN))
        r.kioskPunch(Op.KioskPunch(ana, Attendance.OUT, at(d, 17, 2), Ponchador.PIN))
        fun worked() = Attendance.days(r.db.timeClockQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.userId == ana },
            WorkSchedule.parse(r.user(ana).schedule), d, d, Time.now()).single()
        assertEquals(9 * 60 + 4, worked().worked)
        val out = r.punches(ana).last()
        // Con su motivo (sin motivo no).
        assertFailsWith<RuleException> { r.voidPunch(out.id, "") }
        r.voidPunch(out.id, "La foto es de otra persona")
        val v = r.db.timeClockQueries.byId(out.id).executeAsOne()
        assertEquals(1L, v.voided); assertEquals("La foto es de otra persona", v.voidReason); assertEquals("Bladimir Sánchez", v.voidedBy)
        // Ya no cuenta: queda sin salida (no suma horas).
        assertEquals(0, worked().worked); assertTrue(worked().missingOut)
        // Sigue a la vista en Revisar fotos (anulada) y en la actividad.
        assertEquals(2, r.punches(ana).size)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Anuló una marca" })
        // Deshacer: vuelve a contar.
        r.undoVoidPunch(out.id)
        assertEquals(0L, r.db.timeClockQueries.byId(out.id).executeAsOne().voided)
        assertEquals(9 * 60 + 4, worked().worked)
        // Una marca quitada por una corrección de la asistencia no se "deshace" desde aquí.
        r.clockFix(ana, d.toString(), at(d, 8, 0), at(d, 17, 0), 0, "Olvidó ponchar")
        val fixed = r.db.timeClockQueries.byId(out.id).executeAsOne()
        assertEquals(1L, fixed.voided)
        assertFailsWith<RuleException> { r.undoVoidPunch(out.id) }
        // Solo quien maneja Recursos Humanos.
        val cajero = r.db.appUserQueries.selectById(r.saveUser(null, "Cajero", "1111", Roles.CASHIER, true)).executeAsOne()
        assertNotNull(OpRules.deny(Op.VoidPunch(out.id, "x"), cajero))
        assertNull(OpRules.deny(Op.VoidPunch(out.id, "x"), r.user(r.currentUser.value!!.id)))
    }

    @Test
    fun lasFotosSeBorranA90Dias(): Unit = runBlocking {
        val r = repo("retencion")
        r.station(photo = true)
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez"))
        val now = Time.now()
        val oldAt = now - 91L * 86_400_000L
        val newAt = now - 10L * 86_400_000L
        val oldName = "pc_${oldAt}_1111.jpg"; val newName = "pc_${newAt}_2222.jpg"
        File(r.imagesDir, oldName).writeBytes(byteArrayOf(1, 2, 3)); File(r.imagesDir, newName).writeBytes(byteArrayOf(4, 5, 6))
        // Una copia suelta vieja (de una marca que nunca llegó) también se borra.
        val loose = File(r.imagesDir, "pc_${oldAt - 5}_3333.jpg").also { it.writeBytes(byteArrayOf(7)) }
        val other = File(r.imagesDir, "p_${oldAt}_4444.jpg").also { it.writeBytes(byteArrayOf(8)) }
        r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, oldAt, Ponchador.PIN, photo = oldName))
        r.kioskPunch(Op.KioskPunch(pedro, Attendance.OUT, oldAt + 8 * 3_600_000L, Ponchador.ADMIN, allowedBy = "Bladimir Sánchez"))
        r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, newAt, Ponchador.PIN, photo = newName))
        assertEquals(1, Ponchador.purgePhotos(r, now))
        val rows = r.punches(pedro)
        assertEquals("", rows.first().photo)
        assertEquals(newName, rows.last().photo)
        assertTrue(!File(r.imagesDir, oldName).exists()); assertTrue(File(r.imagesDir, newName).exists())
        assertTrue(!loose.exists()); assertTrue(other.exists(), "las fotos de los productos no se tocan")
        // La marca sigue contando (solo se quitó la foto).
        assertEquals(3, rows.count { it.voided == 0L })
        assertEquals(0, Ponchador.purgePhotos(r, now))
    }

    @Test
    fun viajaALosOtrosEquiposYLaNubeNoAceptaLlaves(): Unit = runBlocking {
        val r = repo("sync")
        r.station(photo = true, name = "Puerta de atrás")
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez"))
        r.setPunchPin(pedro, "4821")
        r.printCarnet(pedro)
        val now = Time.now()
        val id = r.kioskPunch(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.PIN, photo = "pc_${now}_1.jpg", station = "Puerta de atrás"))
        val row = RowCodec.read(r.driver, "timeClock", "$id")!!
        assertEquals("pc_${now}_1.jpg", row["photo"]!!.toString().trim('"'))
        assertEquals("Puerta de atrás", row["station"]!!.toString().trim('"'))
        assertEquals("PIN", row["method"]!!.toString().trim('"'))
        val u = RowCodec.read(r.driver, "appUser", "$pedro")!!
        assertTrue(u["punchPin"]!!.toString().contains("p2$"))
        assertEquals("1", u["carnetVersion"]!!.toString())
        assertEquals("Puerta de atrás", Ponchador.stationName(r.currentSettings(), r.deviceId))
        // Un equipo no puede cambiar la llave de los carnets ni la lista de ponchadores con "Guardar configuración".
        val stamped = OpRules.stamp(Op.SaveSettings(mapOf("punchKey" to "robada", "ponchadores" to "{}", "businessName" to "X")), r.currentUser.value, "equipo")
        assertEquals(setOf("businessName"), (stamped as Op.SaveSettings).values.keys)
        // La marca conserva la hora del ponchador (pudo estar sin internet) y queda a nombre del equipo que la manda.
        val k = OpRules.stamp(Op.KioskPunch(pedro, Attendance.IN, 123L, Ponchador.PIN, device = "mentira"), null, "equipo-real") as Op.KioskPunch
        assertEquals(123L, k.at); assertEquals("equipo-real", k.device)
        // Apagar el ponchador: ya no anota.
        r.applyLocal(Op.SetPonchador(r.deviceId, "", false))
        assertNull(Ponchador.stationName(r.currentSettings(), r.deviceId))
        assertFailsWith<RuleException> { r.kioskPunch(Op.KioskPunch(pedro, Attendance.OUT, now + 120_000L, Ponchador.PIN, photo = "pc_${now}_2.jpg")) }
    }

    @Test
    fun queNoSePuedaSalirVieneEncendidoYSeGuardaEnEsteEquipo(): Unit = runBlocking {
        val r = repo("ponchador-salir")
        // De fábrica, los dos encendidos ("Fijar la app en la pantalla" y "Pedir el PIN para cerrar").
        val d = com.vitrinapos.data.AppSettings()
        assertTrue(d.kioskLockTask); assertTrue(d.kioskClosePin)
        assertTrue(r.currentSettings().kioskLockTask && r.currentSettings().kioskClosePin)
        // Se guardan (con el copy de su grupo) y vuelven igual; son de este equipo, como "kioskOn".
        r.updateSettings { it.copy(kioskLockTask = false, kioskClosePin = false) }
        assertTrue(!r.currentSettings().kioskLockTask && !r.currentSettings().kioskClosePin)
        val back = com.vitrinapos.data.AppSettings.fromMap(r.currentSettings().toMap())
        assertTrue(!back.kioskLockTask && !back.kioskClosePin)
        assertTrue("kioskLockTask" in com.vitrinapos.data.AppSettings.LOCAL_KEYS && "kioskClosePin" in com.vitrinapos.data.AppSettings.LOCAL_KEYS)
        // Cerrar la ventana pide el PIN solo con el ponchador a la vista y el ajuste encendido.
        assertTrue(Ponchador.closeNeedsPin(true, d))
        assertTrue(!Ponchador.closeNeedsPin(false, d))
        assertTrue(!Ponchador.closeNeedsPin(true, d.copy(kioskClosePin = false)))
    }

    @Test
    fun cerrarElPonchadorQuedaEnLaActividad(): Unit = runBlocking {
        val r = repo("ponchador-cerrar")
        r.station()
        val admin = r.currentUser.value!!
        // En el ponchador no hay nadie adentro: queda a nombre de quien puso su PIN.
        r.currentUser.value = null
        r.logKioskClose(admin, "2468")
        val a = r.activity(0, Long.MAX_VALUE).first { it.action == Ponchador.CLOSED_ACTION }
        assertEquals("Bladimir Sánchez", a.userName)
        assertEquals("Bladimir Sánchez · Entrada principal", a.detail)
    }
}
