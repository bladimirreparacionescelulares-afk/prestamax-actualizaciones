package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.AuthAction
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.StaffCards
import com.vitrinapos.data.authLogs
import com.vitrinapos.data.checkStaffCard
import com.vitrinapos.data.ensureStaffCardSeed
import com.vitrinapos.data.lastCardUse
import com.vitrinapos.data.logAuthorization
import com.vitrinapos.data.newStaffCards
import com.vitrinapos.data.rotateStaffCardKey
import com.vitrinapos.data.setStaffCard
import com.vitrinapos.data.setStaffCards
import com.vitrinapos.data.voidStaffCard
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_STAFF_CARD
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Carnet de permisos (87): la firma del carnet, el número que sube al imprimir otro o anularlo, otro negocio, los permisos
 * del dueño del carnet, Mi carnet (cada 30 s, 30 s antes o después y no dos veces), las acciones que piden también el PIN,
 * lo que queda anotado y sin internet.
 */
class CarnetDePermisosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private class Gente(val r: Repository, val ana: Long, val luis: Long, val pedro: Long)

    /** Ana administradora, Luis cajero y Pedro encargado (vendedor con el permiso de vender por mayor). */
    private suspend fun gente(name: String = "carnet"): Gente {
        val r = Repository(ServerLikePlatform(dir(name)))
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, requireCash = false, businessName = "Colmado La Esquina"))
        val ana = r.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
        val luis = r.saveUser(null, "Luis Pérez", "1357", Roles.CASHIER, true)
        val pedro = r.saveUser(null, "Pedro Gómez", "9753", Roles.SELLER, true)
        r.applyLocal(Op.SetUserPermissions(pedro, (com.vitrinapos.data.Permissions.defaults(Roles.SELLER) + Permission.WHOLESALE).joinToString(",") { it.name }))
        r.currentUser.value = r.db.appUserQueries.selectById(ana).executeAsOne()
        r.setStaffCards(true, AuthAction.entries.filter { it.pinByDefault })
        return Gente(r, ana, luis, pedro)
    }

    private fun Repository.user(id: Long) = db.appUserQueries.selectById(id).executeAsOne()
    private fun Repository.fresh() = db.appUserQueries.selectAll().executeAsList()

    @Test
    fun laFirmaYLoQueLlevaElCarnet(): Unit = runBlocking {
        val g = gente()
        val r = g.r
        val s = r.currentSettings()
        // Al encenderlo se crea la llave (no la cambia un equipo con Guardar) y los 4 números del negocio.
        assertTrue(s.staffCardOn); assertTrue(s.staffCardKey.length >= 24); assertEquals(4, s.staffCardTag.length)
        val stamped = OpRules.stamp(Op.SaveSettings(mapOf("staffCardKey" to "otra", "staffCardTag" to "0000", "businessName" to "X")), null, "d") as Op.SaveSettings
        assertEquals(setOf("businessName"), stamped.values.keys)
        val token = r.newStaffCards(listOf(g.ana)).getValue(g.ana)
        // Solo números (24): sirve en el QR y en un código de barras Code 128 (12 pares).
        assertEquals(24, token.length); assertTrue(token.all { it.isDigit() }); assertTrue(StaffCards.looksLike(token))
        assertTrue(token.startsWith("81" + s.staffCardTag))
        assertFalse(token.contains("2468"), "el carnet no lleva el PIN")
        assertEquals(1L, r.user(g.ana).staffCardNo); assertTrue(r.user(g.ana).staffCardPrintedAt > 0)
        val ok = r.checkStaffCard(token, AuthAction.VOID_SALE)
        assertIs<StaffCards.Check.Ok>(ok); assertEquals("Ana Martínez", ok.user.name); assertEquals(StaffCards.CARD, ok.method); assertEquals(1L, ok.cardNo)
        // Un número cambiado (o la firma) no sirve.
        val bad = token.dropLast(1) + ((token.last() - '0' + 1) % 10)
        assertEquals("Este carnet no sirve: imprime uno nuevo en la ficha de Ana", (r.checkStaffCard(bad, AuthAction.VOID_SALE) as StaffCards.Check.Bad).message)
        // Lo que no es un carnet (un código de producto) no se toma.
        assertFalse(StaffCards.looksLike("7460001000013")); assertFalse(StaffCards.looksLike("8" + "1".repeat(23) + "x"))
        assertEquals("Eso no es un carnet de permisos", (StaffCards.check("12345", s, r.fresh(), AuthAction.VOID_SALE, 0) as StaffCards.Check.Bad).message)
    }

    @Test
    fun imprimirOtroOAnularloMataElViejo(): Unit = runBlocking {
        val g = gente("carnet-anular")
        val r = g.r
        val viejo = r.newStaffCards(listOf(g.ana)).getValue(g.ana)
        val nuevo = r.newStaffCards(listOf(g.ana)).getValue(g.ana)
        assertNotEquals(viejo, nuevo); assertEquals(2L, r.user(g.ana).staffCardNo)
        assertEquals("Este carnet de Ana fue anulado: usa el nuevo o el PIN", (r.checkStaffCard(viejo, AuthAction.VOID_SALE) as StaffCards.Check.Bad).message)
        assertIs<StaffCards.Check.Ok>(r.checkStaffCard(nuevo, AuthAction.VOID_SALE))
        // "Anular (se perdió)": el de ahora deja de servir y queda sin carnet impreso.
        r.voidStaffCard(g.ana)
        assertEquals(3L, r.user(g.ana).staffCardNo); assertEquals(0L, r.user(g.ana).staffCardPrintedAt)
        assertEquals("Carnet #3 · anulado", StaffCards.title(r.user(g.ana)))
        assertIs<StaffCards.Check.Bad>(r.checkStaffCard(nuevo, AuthAction.VOID_SALE))
        // Cambiar la llave: ningún carnet impreso sirve.
        val otro = r.newStaffCards(listOf(g.ana)).getValue(g.ana)
        assertIs<StaffCards.Check.Ok>(r.checkStaffCard(otro, AuthAction.VOID_SALE))
        r.rotateStaffCardKey()
        assertIs<StaffCards.Check.Bad>(r.checkStaffCard(otro, AuthAction.VOID_SALE))
        assertEquals(0L, r.user(g.ana).staffCardPrintedAt)
    }

    @Test
    fun deOtroNegocioNoSirve(): Unit = runBlocking {
        val a = gente("carnet-a")
        val b = gente("carnet-b")
        if (a.r.currentSettings().staffCardTag == b.r.currentSettings().staffCardTag)
            b.r.applyLocal(Op.SaveSettings(mapOf("staffCardTag" to ((a.r.currentSettings().staffCardTag.toInt() + 1) % 10_000).toString().padStart(4, '0'))))
        val token = a.r.newStaffCards(listOf(a.ana)).getValue(a.ana)
        assertEquals("Este carnet es de otro negocio", (b.r.checkStaffCard(token, AuthAction.VOID_SALE) as StaffCards.Check.Bad).message)
        // Con los mismos números del negocio pero otra llave, la firma no cuadra.
        b.r.applyLocal(Op.SaveSettings(mapOf("staffCardTag" to a.r.currentSettings().staffCardTag)))
        assertIs<StaffCards.Check.Bad>(b.r.checkStaffCard(token, AuthAction.VOID_SALE))
        // Apagado: no se revisa nada.
        a.r.setStaffCards(false, emptyList())
        assertEquals("Los carnets están apagados en Configuración: escribe el PIN", (a.r.checkStaffCard(token, AuthAction.VOID_SALE) as StaffCards.Check.Bad).message)
    }

    @Test
    fun soloLosPermisosQueTieneSuDueno(): Unit = runBlocking {
        val g = gente("carnet-permisos")
        val r = g.r
        // El cajero no puede autorizar con carnet (su rol no lo trae): no se le imprime.
        assertFalse(StaffCards.allowed(r.user(g.luis)))
        assertFailsWith<RuleException> { r.newStaffCards(listOf(g.luis)) }
        // Pedro (vendedor) con "Puede autorizar con carnet": vender por mayor sí (tiene el permiso); anular, no (es de un administrador).
        r.setStaffCard(g.pedro, 1)
        val pedro = r.newStaffCards(listOf(g.pedro)).getValue(g.pedro)
        assertIs<StaffCards.Check.Ok>(r.checkStaffCard(pedro, AuthAction.WHOLESALE))
        assertEquals("Pedro no tiene el permiso para esto (lo autoriza un administrador)", (r.checkStaffCard(pedro, AuthAction.VOID_SALE) as StaffCards.Check.Bad).message)
        // Le quitan el permiso: el carnet deja de servir para eso.
        r.applyLocal(Op.SetUserPermissions(g.pedro, com.vitrinapos.data.Permissions.defaults(Roles.SELLER).joinToString(",") { it.name }))
        assertEquals("Pedro no tiene el permiso para esto (Vender al por mayor)", (r.checkStaffCard(pedro, AuthAction.WHOLESALE) as StaffCards.Check.Bad).message)
        // A la administradora le apagan el interruptor: ya no autoriza con carnet.
        val ana = r.newStaffCards(listOf(g.ana)).getValue(g.ana)
        r.setStaffCard(g.ana, 2)
        assertEquals("Ana ya no puede autorizar con carnet", (r.checkStaffCard(ana, AuthAction.WHOLESALE) as StaffCards.Check.Bad).message)
        r.setStaffCard(g.ana, 0)
        assertIs<StaffCards.Check.Ok>(r.checkStaffCard(ana, AuthAction.WHOLESALE))
        // Desactivada: tampoco.
        r.saveUser(null, "Bladimir Sánchez", "1111", Roles.ADMIN, true)
        r.applyLocal(Op.SetUserActive(g.ana, false))
        assertEquals("Ese carnet es de un usuario desactivado", (r.checkStaffCard(ana, AuthAction.WHOLESALE) as StaffCards.Check.Bad).message)
        // Quién puede cambiar todo esto.
        val luis = r.user(g.luis)
        assertEquals("No tienes permiso para esto (Usuarios y permisos)", OpRules.deny(Op.NewStaffCards(listOf(g.luis)), luis))
        assertEquals("No tienes permiso para esto (Configuración del negocio)", OpRules.deny(Op.SetStaffCards(true, emptyList()), luis))
        assertEquals("Cada quien abre su propio Mi carnet", OpRules.deny(Op.EnsureStaffCardSeed(g.ana), luis))
        assertNull(OpRules.deny(Op.EnsureStaffCardSeed(g.luis), luis))
        assertNull(OpRules.deny(Op.LogAuthorization("u", AuthAction.WHOLESALE.name, method = StaffCards.CARD), luis))
    }

    @Test
    fun miCarnetCambiaCada30Segundos(): Unit = runBlocking {
        val g = gente("mi-carnet")
        val r = g.r
        r.ensureStaffCardSeed(g.ana)
        val ana = r.user(g.ana)
        val seed = ana.staffCardSeed
        assertEquals(40, seed.length)
        // Abrir Mi carnet otra vez no le cambia la semilla.
        r.ensureStaffCardSeed(g.ana); assertEquals(seed, r.user(g.ana).staffCardSeed)
        val s = r.currentSettings()
        val t0 = 1_800_000_000_000L - 1_800_000_000_000L % StaffCards.STEP_MS + 5_000
        val code = StaffCards.phoneToken(seed, s.staffCardTag, ana.id, ana.staffCardNo, t0)
        assertTrue(code.startsWith("82")); assertEquals(24, code.length)
        assertEquals(code, StaffCards.phoneToken(seed, s.staffCardTag, ana.id, ana.staffCardNo, t0 + 20_000), "mismo código en los mismos 30 s")
        assertNotEquals(code, StaffCards.phoneToken(seed, s.staffCardTag, ana.id, ana.staffCardNo, t0 + 30_000))
        assertEquals(25L, StaffCards.secondsLeft(t0))
        // 30 s antes o después sirve (la hora del celular no es exacta); un minuto después ya no.
        for ((delta, ok) in listOf(-30_000L to true, 0L to true, 30_000L to true, 65_000L to false, -65_000L to false)) {
            val used = StaffCards.UsedCodes()
            val res = StaffCards.check(code, s, r.fresh(), AuthAction.VOID_SALE, t0 + delta, used)
            assertEquals(ok, res is StaffCards.Check.Ok, "a $delta ms")
            if (res is StaffCards.Check.Ok) assertEquals(StaffCards.PHONE, res.method)
            else assertEquals("Ese código venció: que Ana muestre Mi carnet otra vez", (res as StaffCards.Check.Bad).message)
        }
        // El mismo código no sirve dos veces en el mismo equipo (una foto del celular).
        val used = StaffCards.UsedCodes()
        assertIs<StaffCards.Check.Ok>(StaffCards.check(code, s, r.fresh(), AuthAction.VOID_SALE, t0, used))
        assertEquals("Ese código ya se usó: espera que cambie (30 segundos)", (StaffCards.check(code, s, r.fresh(), AuthAction.VOID_SALE, t0 + 3_000, used) as StaffCards.Check.Bad).message)
        val next = StaffCards.phoneToken(seed, s.staffCardTag, ana.id, ana.staffCardNo, t0 + 30_000)
        assertIs<StaffCards.Check.Ok>(StaffCards.check(next, s, r.fresh(), AuthAction.VOID_SALE, t0 + 30_000, used))
        // Al imprimir otro carnet (o anularlo) cambia la semilla: el Mi carnet viejo no sirve.
        r.newStaffCards(listOf(g.ana))
        assertNotEquals(seed, r.user(g.ana).staffCardSeed)
        assertIs<StaffCards.Check.Bad>(StaffCards.check(code, r.currentSettings(), r.fresh(), AuthAction.VOID_SALE, t0, StaffCards.UsedCodes()))
    }

    @Test
    fun lasDelicadasPidenTambienElPin(): Unit = runBlocking {
        val g = gente("carnet-pin")
        val s = g.r.currentSettings()
        // De entrada: anular, devolver dinero y cerrar la caja con diferencia.
        assertEquals(setOf(AuthAction.VOID_SALE, AuthAction.RETURN, AuthAction.CASH_DIFF), StaffCards.pinActions(s))
        assertTrue(StaffCards.needsPin(s, AuthAction.VOID_SALE)); assertFalse(StaffCards.needsPin(s, AuthAction.WHOLESALE))
        assertEquals(setOf(AuthAction.VOID_SALE, AuthAction.RETURN, AuthAction.CASH_DIFF), StaffCards.pinActions(AppSettings()), "sin guardar, las de siempre")
        g.r.setStaffCards(true, listOf(AuthAction.WHOLESALE))
        assertEquals(setOf(AuthAction.WHOLESALE), StaffCards.pinActions(g.r.currentSettings()))
        g.r.setStaffCards(true, emptyList())
        assertEquals(emptySet(), StaffCards.pinActions(g.r.currentSettings()), "ninguna")
        // El PIN que se pide es el del dueño del carnet.
        val ana = g.r.user(g.ana)
        assertTrue(g.r.pinAttempt(ana, "2468", true) is Repository.PinResult.Ok)
        assertTrue(g.r.pinAttempt(ana, "1357", true) is Repository.PinResult.Wrong)
    }

    @Test
    fun loQueQuedaAnotado(): Unit = runBlocking {
        val g = gente("carnet-anotado")
        val r = g.r
        val ana = r.user(g.ana)
        r.currentUser.value = r.user(g.luis)
        r.logAuthorization(AuthAction.VOID_SALE, "Venta #0128", ana, ana.name, StaffCards.CARD, withPin = true, cardNo = 3)
        r.logAuthorization(AuthAction.DISCOUNT, "Descuento de RD$100", null, "Bladimir", StaffCards.PIN)
        val list = r.authLogs(0, Long.MAX_VALUE)
        assertEquals(2, list.size)
        val first = list.last()
        assertEquals(AuthAction.VOID_SALE.name, first.action); assertEquals("Luis Pérez", first.cashier); assertEquals(g.ana, first.byId)
        assertEquals("CARNET", first.method); assertEquals(1L, first.withPin); assertEquals(3L, first.cardNo)
        // "usado hoy …" en la ficha solo cuenta el carnet (no el PIN).
        assertEquals(first.createdAt, r.lastCardUse(g.ana))
        assertTrue(StaffCards.detail(ana.copy(staffCardPrintedAt = 1), r.lastCardUse(g.ana), first.createdAt).contains("usado hoy"))
        // La misma autorización (reenviada desde la cola) no se anota dos veces.
        val op = Op.LogAuthorization("igual", AuthAction.RETURN.name, "x", method = StaffCards.PHONE, at = com.vitrinapos.data.Time.now())
        r.applyLocal(op); r.applyLocal(op)
        assertEquals(1, r.authLogs(0, Long.MAX_VALUE).count { it.uid == "igual" })
        // Y sale en la actividad.
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Autorizó: Anular una venta" && it.detail.contains("Ana Martínez · Carnet + PIN") })
    }

    /** La red hacia la nube (se corta con [down]). */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    @Test
    fun sinInternetLaCajaRevisaYAnota(): Unit = runBlocking {
        val g = gente("carnet-nube")
        val cloud = g.r
        val token = cloud.newStaffCards(listOf(g.ana)).getValue(g.ana)
        // La caja: un equipo de la nube con su copia (la llave, los números del negocio y los usuarios llegan como lo demás).
        val d = dir("carnet-caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val caja = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        caja.remote = red
        caja.applyRemoteChanges(cloud.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(cloud.currentSettings().staffCardKey, caja.currentSettings().staffCardKey)
        red.down = true
        // Sin internet se revisa en el equipo…
        assertIs<StaffCards.Check.Ok>(caja.checkStaffCard(token, AuthAction.WHOLESALE))
        // …y la autorización espera en la cola.
        val log = Op.LogAuthorization("cola-1", AuthAction.WHOLESALE.name, "Venta", method = StaffCards.CARD, at = com.vitrinapos.data.Time.now())
        assertTrue(OfflineQueue.allowed(log))
        assertFalse(OfflineQueue.allowed(Op.NewStaffCards(listOf(1))), "imprimir un carnet pide internet")
        // Los usuarios recién llegados de la nube se leen de la base (la lista en pantalla se pone al día un momento después).
        val people = caja.db.appUserQueries.selectAll().executeAsList()
        caja.currentUser.value = people.first { it.name == "Luis Pérez" }
        caja.logAuthorization(AuthAction.WHOLESALE, "Venta", people.first { it.name == "Ana Martínez" }, "Ana Martínez", StaffCards.CARD)
        assertEquals(1, caja.outbox().size)
        red.down = false
        caja.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Luis Pérez", "Caja", opId = id).first to "" }
        assertTrue(cloud.authLogs(0, Long.MAX_VALUE).any { it.action == AuthAction.WHOLESALE.name && it.method == "CARNET" && it.byName == "Ana Martínez" })
        // La red del local: nivel 36.
        assertEquals(36, NET_LEVEL_STAFF_CARD); assertTrue(NET_LEVEL >= NET_LEVEL_STAFF_CARD)
        assertTrue(StaffCards.needsNewPrincipal(log)); assertFalse(StaffCards.needsNewPrincipal(Op.LogEvent("a", "b")))
        assertTrue(RowCodec.tables.containsKey("authLog"))
        assertTrue(RowCodec.tables.getValue("appUser").cols.map { it.first }.containsAll(listOf("staffCard", "staffCardNo", "staffCardPrintedAt", "staffCardSeed")))
    }
}
