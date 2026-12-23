package com.vitrinapos

import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bajas
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.Hr
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_BAJAS
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Bajas sin perder el historial (67): desactivar, reactivar y eliminar usuarios; archivar, recuperar y eliminar clientes;
 * y "Quitar saldo" a favor. Lo que se bloquea, lo que se queda, la actividad, la sincronización y los permisos.
 */
class BajasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "bajas"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    /** El dueño (administrador) y Ana (vendedora); entra el dueño. */
    private suspend fun Repository.team(): Pair<Long, Long> {
        val admin = saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        currentUser.value = db.appUserQueries.selectById(admin).executeAsOne()
        val ana = saveUser(null, "Ana Martínez", "5678", Roles.SELLER, true)
        return admin to ana
    }

    private fun Repository.user(id: Long) = db.appUserQueries.selectById(id).executeAsOneOrNull()
    private suspend fun Repository.product() =
        productById(saveProduct(ProductDraft(null, "Cover iPhone 15 Pro Max", "", null, null, 20_000, 50_000, 100.0, 1.0, "und", true, true, null, "")))!!
    private suspend fun Repository.client(name: String = "Juan Pérez") = clientById(saveClient(null, name, "8095551234", "", "", "", ""))!!
    private fun Repository.balance(clientId: Long) = db.clientCreditQueries.balanceOf(clientId).executeAsOne()
    private fun Repository.log() = db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()

    // ---------------- Usuarios ----------------

    @Test
    fun desactivarNoDejaEntrarYSaleDeLasListasPeroSuHistorialSeQueda(): Unit = runBlocking {
        val r = repo("usuarios")
        val (admin, ana) = r.team()
        val p = r.product()
        // Ana vende.
        r.currentUser.value = r.user(ana)
        val sale = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 50_000, null)
        r.currentUser.value = r.user(admin)
        assertEquals(listOf("ventas"), r.userHistory(ana).take(1))
        // El administrador la desactiva.
        r.setUserActive(ana, false)
        val off = r.user(ana)!!
        assertEquals(0, off.active)
        // No entra: no sale en "¿Quién va a usar la app?", su PIN no sirve y lo que mande un equipo se rechaza.
        // De la base de datos (la lista en pantalla se actualiza aparte y, en una máquina lenta, todavía puede tenerla activa).
        assertFalse(Hr.loginUsers(r.db.appUserQueries.selectAll().executeAsList()).any { it.id == ana }, "no sale para entrar")
        assertFalse(Hr.canEnter(off), "no puede entrar")
        assertTrue(r.pinAttempt(off, "5678", true) !is Repository.PinResult.Ok, "su PIN no sirve")
        assertEquals("Tu usuario está desactivado", OpRules.deny(Op.LogEvent("x", "y"), off))
        // Su historial se queda: la venta con su nombre y su comisión del período.
        assertEquals("Ana Martínez", r.saleById(sale)!!.userName)
        assertTrue(r.db.appUserQueries.selectAll().executeAsList().any { it.id == ana }, "el usuario sigue (desactivado)")
        // Queda en la actividad y en su historial de Recursos Humanos.
        assertTrue(r.log().any { it.action == "Desactivó un usuario" && it.detail.startsWith("Ana Martínez") && it.userName == "Bladimir" })
        assertTrue(r.db.hrQueries.eventsOf(ana).executeAsList().any { it.kind == Hr.EV_STATUS && it.title == "Desactivado" })
        // Si es lavadora o terapeuta en Configuración, tampoco sale para elegir (los que no son usuarios, sí).
        val all = r.db.appUserQueries.selectAll().executeAsList()
        assertEquals(listOf("Rosa"), Bajas.withoutInactive(listOf("Ana Martínez", "Rosa"), all) { it })
        // Con historial no se elimina.
        val e = assertFailsWith<RuleException> { r.deleteUser(ana) }
        assertTrue(e.message!!.contains("desactívalo"), e.message)
        // Reactivar: vuelve a entrar con su mismo PIN.
        r.setUserActive(ana, true)
        val on = r.user(ana)!!
        assertTrue(Hr.canEnter(on), "reactivado puede entrar")
        assertTrue(r.pinAttempt(on, "5678", true) is Repository.PinResult.Ok, "reactivado, su PIN sirve")
        assertTrue(r.log().any { it.action == "Reactivó un usuario" })
    }

    @Test
    fun nadieSeDesactivaASiMismoNiAlUltimoAdministrador(): Unit = runBlocking {
        val r = repo("admin")
        val (admin, ana) = r.team()
        val e = assertFailsWith<RuleException> { r.setUserActive(admin, false) }
        assertTrue(e.message!!.contains("ti mismo"), e.message)
        assertFailsWith<RuleException> { r.deleteUser(admin) }
        // Desde la nube o el principal (otro usuario): el único administrador tampoco.
        val asAna = Op.SetUserActive(admin, false, "Ana Martínez", ana)
        assertFailsWith<RuleException> { r.applyLocal(asAna) }
        assertFailsWith<RuleException> { r.applyLocal(Op.DeleteUser(admin, ana)) }
        // Ni quitándole el rol o el "Activo" al guardarlo.
        assertFailsWith<RuleException> { r.applyLocal(Op.SaveUser(admin, "Bladimir", null, Roles.ADMIN, false)) }
        assertFailsWith<RuleException> { r.applyLocal(Op.SaveUser(admin, "Bladimir", null, Roles.SELLER, true)) }
        assertEquals(1, r.user(admin)!!.active)
        // Con otro administrador, sí (y no se puede reactivar a uno con el mismo nombre de otro activo).
        val luis = r.saveUser(null, "Luis Gómez", "4321", Roles.ADMIN, true)
        r.applyLocal(Op.SetUserActive(admin, false, "Luis Gómez", luis))
        assertEquals(0, r.user(admin)!!.active)
        r.applyLocal(Op.SetUserActive(admin, true, "Luis Gómez", luis))
        r.applyLocal(Op.SetUserActive(ana, false, "Luis Gómez", luis))
        r.saveUser(null, "Ana Martínez", "9999", Roles.SELLER, true)
        assertFailsWith<RuleException> { r.applyLocal(Op.SetUserActive(ana, true, "Luis Gómez", luis)) }
    }

    @Test
    fun eliminarSoloAQuienNuncaHizoNada(): Unit = runBlocking {
        val r = repo("eliminar")
        val (_, ana) = r.team()
        // Pedro nunca hizo nada: se elimina del todo.
        val pedro = r.saveUser(null, "Pedro Núñez", "2468", Roles.CASHIER, true)
        assertEquals(emptyList(), r.userHistory(pedro))
        r.deleteUser(pedro)
        assertNull(r.user(pedro))
        assertTrue(r.log().any { it.action == "Eliminó un usuario" && it.detail.startsWith("Pedro Núñez") })
        // Ana ponchó: tiene historial.
        r.clock(ana, Attendance.IN)
        assertTrue("ponches" in r.userHistory(ana))
        assertFailsWith<RuleException> { r.deleteUser(ana) }
        // Un cajero que abrió una caja, tampoco.
        val caja = r.saveUser(null, "María Caja", "1357", Roles.CASHIER, true)
        r.currentUser.value = r.user(caja)
        r.openCashSession(10_000)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        assertTrue(r.userHistory(caja).isNotEmpty())
        assertFailsWith<RuleException> { r.deleteUser(caja) }
        assertEquals("ventas, ponches y actividad", Bajas.list(listOf("ventas", "ponches", "actividad")))
    }

    // ---------------- Clientes ----------------

    @Test
    fun archivarOcultaYSeRecupera(): Unit = runBlocking {
        val r = repo("archivar")
        r.team()
        val p = r.product()
        val juan = r.client()
        val sale = r.recordSale(listOf(CartLine.of(p)), juan, 0, PaymentMethods.CASH, 50_000, null)
        assertEquals(listOf("ventas"), r.clientHistory(juan.id))
        // Con ventas no se elimina: se archiva.
        val e = assertFailsWith<RuleException> { r.deleteClient(juan.id) }
        assertTrue(e.message!!.contains("archívalo"), e.message)
        r.setClientArchived(juan.id, true)
        val archived = r.clientById(juan.id)!!
        assertEquals(1, archived.archived)
        // Sus ventas siguen con su nombre.
        assertEquals("Juan Pérez", r.saleById(sale)!!.clientName)
        assertTrue(r.log().any { it.action == "Archivó un cliente" && it.detail == "Juan Pérez" })
        // Recuperarlo.
        r.setClientArchived(juan.id, false)
        assertEquals(0, r.clientById(juan.id)!!.archived)
        assertTrue(r.log().any { it.action == "Recuperó un cliente" })
        // Uno que nunca compró nada sí se elimina.
        val nuevo = r.client("Cliente nuevo")
        assertEquals(emptyList(), r.clientHistory(nuevo.id))
        r.deleteClient(nuevo.id)
        assertNull(r.clientById(nuevo.id))
    }

    @Test
    fun conSaldoODeudaNoSeArchivaNiSeElimina(): Unit = runBlocking {
        val r = repo("bloqueo")
        r.team()
        val juan = r.client()
        r.giveClientCredit(juan.id, 35_000, "Devolución del cover")
        assertEquals(35_000, r.clientBlock(juan.id).credit)
        val e = assertFailsWith<RuleException> { r.setClientArchived(juan.id, true) }
        assertTrue(e.message!!.contains("saldo a favor"), e.message)
        assertFailsWith<RuleException> { r.deleteClient(juan.id) }
        assertEquals(0, r.clientById(juan.id)!!.archived)
        // Se le quita el saldo y ya se archiva.
        r.removeClientCredit(juan.id, 35_000, "Se le devolvió por fuera")
        r.setClientArchived(juan.id, true)
        assertEquals(1, r.clientById(juan.id)!!.archived)
        // Con ventas a crédito pendientes: primero se cobra.
        val p = r.product()
        val maria = r.client("María Gómez")
        r.setCreditLimit(maria, 1_000_000)
        r.recordSale(listOf(CartLine.of(p)), r.clientById(maria.id), 0, PaymentMethods.CREDIT, 0, null)
        assertTrue(r.clientBlock(maria.id).debt > 0)
        val d = assertFailsWith<RuleException> { r.setClientArchived(maria.id, true) }
        assertTrue(d.message!!.contains("primero se cobra"), d.message)
        assertFailsWith<RuleException> { r.deleteClient(maria.id) }
    }

    // ---------------- Quitar saldo ----------------

    @Test
    fun quitarSaldoNuncaBajaDeCeroPideMotivoYNoTocaLaCaja(): Unit = runBlocking {
        val r = repo("quitar")
        r.team()
        val juan = r.client()
        r.openCashSession(100_000)
        r.giveClientCredit(juan.id, 35_000, "Devolución venta #0009")
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val before = r.cashSummary(session).expected
        assertFailsWith<RuleException> { r.removeClientCredit(juan.id, 10_000, "  ") }
        assertFailsWith<RuleException> { r.removeClientCredit(juan.id, 0, "Venció") }
        assertFailsWith<RuleException> { r.removeClientCredit(juan.id, 40_000, "Se puso por error") }
        assertEquals(35_000, r.balance(juan.id))
        r.removeClientCredit(juan.id, 10_000, "Se puso por error en la venta #0012")
        assertEquals(25_000, r.balance(juan.id))
        r.removeClientCredit(juan.id, 25_000, "Venció")
        assertEquals(0, r.balance(juan.id))
        assertFailsWith<RuleException> { r.removeClientCredit(juan.id, 1, "Venció") }
        // No sale dinero de la caja.
        assertEquals(before, r.cashSummary(r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()).expected)
        // En el historial del cliente ("Quitado") y en la actividad, con el nombre de quien lo quitó.
        val h = r.db.clientCreditQueries.byClient(juan.id).executeAsList()
        val q = h.first { it.amount == -10_000L }
        assertEquals(ClientCredits.REMOVED, q.kind)
        assertEquals("Quitado", ClientCredits.label(q.kind))
        assertEquals("Se puso por error en la venta #0012", q.note)
        assertEquals("Bladimir", q.userName)
        assertTrue(r.log().any { it.action == "Quitó saldo a favor" && it.detail == "Juan Pérez · RD$100.00 · Se puso por error en la venta #0012" && it.userName == "Bladimir" })
        assertEquals(listOf("Se puso por error", "Se le devolvió por fuera", "Venció"), ClientCredits.removeReasons)
    }

    // ---------------- Red, permisos y cola ----------------

    @Test
    fun llegaALosDemasEquipos(): Unit = runBlocking {
        val cloud = repo("nube")
        val (_, ana) = cloud.team()
        val juan = cloud.client()
        cloud.giveClientCredit(juan.id, 35_000, "x")
        cloud.removeClientCredit(juan.id, 35_000, "Se puso por error")
        cloud.setClientArchived(juan.id, true)
        cloud.setUserActive(ana, false)
        val device = Repository(ServerLikePlatform(dir("equipo")))
        val page = cloud.changesPage(0, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(1, device.clientById(juan.id)!!.archived)
        assertEquals(0, device.db.appUserQueries.selectById(ana).executeAsOne().active)
        assertEquals(0, device.db.clientCreditQueries.balanceOf(juan.id).executeAsOne())
        assertTrue(device.db.clientCreditQueries.byClient(juan.id).executeAsList().any { it.kind == ClientCredits.REMOVED })
        val row = RowCodec.read(cloud.driver, "client", juan.id.toString())!!
        assertEquals("1", row["archived"]!!.jsonPrimitive.content)
        // Un usuario eliminado también se va de los demás equipos.
        val pedro = cloud.saveUser(null, "Pedro Núñez", "2468", Roles.SELLER, true)
        val seq = page.last
        device.applyRemoteChanges(cloud.changesPage(seq, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        assertTrue(device.db.appUserQueries.selectById(pedro).executeAsOneOrNull() != null)
        val seq2 = cloud.changesPage(0, 1_000_000, false).last
        cloud.deleteUser(pedro)
        device.applyRemoteChanges(cloud.changesPage(seq2, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        assertNull(device.db.appUserQueries.selectById(pedro).executeAsOneOrNull())
    }

    @Test
    fun permisosColaYNivelDeRed(): Unit = runBlocking {
        assertEquals(15, NET_LEVEL_BAJAS)
        assertTrue(NET_LEVEL >= NET_LEVEL_BAJAS)
        val ops = listOf(Op.SetUserActive(2, false), Op.DeleteUser(2), Op.SetClientArchived(1, true), Op.RemoveClientCredit(1, 100, "Venció"))
        ops.forEach { assertTrue(Bajas.needsNewPrincipal(it), "$it") }
        assertFalse(Bajas.needsNewPrincipal(Op.DeleteClient(1)))
        // Permisos.
        assertEquals(listOf(Permission.USERS), OpRules.permissionFor(Op.SetUserActive(2, false)))
        assertEquals(listOf(Permission.USERS), OpRules.permissionFor(Op.DeleteUser(2)))
        assertEquals(listOf(Permission.DELETE_RECORDS), OpRules.permissionFor(Op.SetClientArchived(1, true)))
        assertEquals(listOf(Permission.CLIENTS, Permission.DELETE_RECORDS), OpRules.permissionFor(Op.SetClientArchived(1, false)))
        assertEquals(listOf(Permission.CLIENT_CREDIT), OpRules.permissionFor(Op.RemoveClientCredit(1, 100, "Venció")))
        assertFalse(Permission.DELETE_RECORDS in Permissions.defaults(Roles.SELLER))
        assertFalse(Permission.USERS in Permissions.defaults(Roles.SELLER))
        // Una vendedora no puede desactivar a nadie ni archivar clientes; sí recuperar uno.
        val r = repo("permisos")
        val (_, ana) = r.team()
        val seller = r.user(ana)!!
        assertTrue(OpRules.deny(Op.SetUserActive(1, false), seller)!!.contains("permiso"))
        assertTrue(OpRules.deny(Op.SetClientArchived(1, true), seller)!!.contains("permiso"))
        assertNull(OpRules.deny(Op.SetClientArchived(1, false), seller))
        assertTrue(OpRules.deny(Op.RemoveClientCredit(1, 100, "Venció"), seller)!!.contains("permiso"))
        // El principal o la nube ponen quién lo hace (nadie se desactiva a sí mismo diciendo que es otro).
        val stamped = OpRules.stamp(Op.SetUserActive(ana, false, "Otro", 99), seller, "caja-1") as Op.SetUserActive
        assertEquals(ana, stamped.byId)
        assertEquals("Ana Martínez", stamped.by)
        assertEquals(ana, (OpRules.stamp(Op.DeleteUser(3, 99), seller, "caja-1") as Op.DeleteUser).byId)
        val rm = OpRules.stamp(Op.RemoveClientCredit(1, 100, "Venció", "Otro"), seller, "caja-1") as Op.RemoveClientCredit
        assertEquals("Ana Martínez", rm.user); assertEquals("caja-1", rm.deviceId)
        // Sin internet: archivar espera en la cola (como borrar un cliente); quitar saldo y los usuarios piden conexión.
        assertTrue(OfflineQueue.allowed(Op.SetClientArchived(1, true)))
        assertFalse(OfflineQueue.allowed(Op.RemoveClientCredit(1, 100, "Venció")))
        assertFalse(OfflineQueue.allowed(Op.SetUserActive(2, false)))
        assertFalse(OfflineQueue.allowed(Op.DeleteUser(2)))
    }
}
