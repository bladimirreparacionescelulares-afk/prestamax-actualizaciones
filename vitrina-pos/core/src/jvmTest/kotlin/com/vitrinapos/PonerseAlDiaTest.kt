package com.vitrinapos

import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.createFiado
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Change
import com.vitrinapos.net.RowCodec
import com.vitrinapos.net.SchemaSync
import com.vitrinapos.net.SyncServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ponerse al día al actualizar (caso real): la computadora ya actualizada hizo un fiado y el celular, todavía con la versión
 * anterior, bajó los cambios: guardó la venta, saltó el fiado (no conocía la tabla) y su número de cambios avanzó. Al
 * actualizar, el fiado nunca llegaba. Ahora el equipo pide de nuevo solo las tablas nuevas o con columnas nuevas.
 */
class PonerseAlDiaTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun shop(): Repository = Repository(ServerLikePlatform(dir("compu"))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = true, businessName = "Bladi Tech Celular"))
        r.applyLocal(Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        r.openCashSession(500_000)
    }

    /** Un fiado de un Galaxy A15 hecho en la computadora. */
    private suspend fun fiado(r: Repository, imei: String = "356789012345678"): Long {
        val pid = r.saveProduct(ProductDraft(null, "Samsung Galaxy A15 $imei", "A15-$imei", null, null, 1_500_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "").copy(serialized = true))
        r.addUnits(pid, listOf(imei))
        val first = Fiados.firstDue(Time.local(Time.now()).date, Fiados.WEEKLY, 5)
        return r.createFiado(Op.SaveFiado(Op.FiadoClient(null, "María Pérez", "809-555-0142", "maria@correo.do", "001-1234567-8", "Pedro Pérez", "829-555-0199"),
            pid, imei, 2_250_000, 450_000, PaymentMethods.CASH, rate = 10.0, count = 8, freq = Fiados.WEEKLY, freqDay = 5, first = first.toString(), lateFee = 5_000, graceDays = 1))
    }

    private fun phone(): Repository {
        val d = dir("celular")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        return Repository(ServerLikePlatform(d))
    }

    /**
     * Baja los cambios como lo hacía la versión anterior: sin las tablas [unknown] y sin las columnas [unknownCols]
     * (tabla a columnas). Su número de cambios avanza igual.
     */
    private fun oldPull(main: Repository, phone: Repository, unknown: Set<String> = emptySet(), unknownCols: Map<String, Set<String>> = emptyMap()) {
        val since = phone.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = main.changesPage(since, 1_000_000, false)
        val seen = page.changes.filter { it.t !in unknown }.map { c ->
            val drop = unknownCols[c.t]
            val row = c.row?.let { r -> if (drop == null) r else JsonObject(r.filterKeys { it !in drop }) }
            Triple(c.t, c.k, row)
        }
        phone.applyRemoteChanges(seen)
        phone.metaPut("lastSeq", page.last.toString())
    }

    /** Lo anotado por un equipo que se sincronizó sin [tables] (como si su versión no las tuviera). */
    private fun schemaWithout(vararg tables: String) = SchemaSync.current().split(';').filterNot { p -> tables.any { p.startsWith("$it=") } }.joinToString(";")

    /** Lo anotado por un equipo que conocía [table] con otras columnas. */
    private fun schemaChanged(table: String) = SchemaSync.current().split(';').map { if (it.startsWith("$table=")) "$table=viejo" else it }.joinToString(";")

    /** Pide a [main] como la nube (`/v1/cambios?desde=…&tablas=…&reciente=1`), en páginas de [limit]; anota lo que se pidió. */
    private class Fetcher(val main: Repository, val limit: Long = 400) {
        val asked = mutableListOf<Pair<List<String>, Long>>()
        suspend fun fetch(tables: List<String>, from: Long): ApiResponse {
            asked += tables to from
            val p = main.changesPage(from, limit, true, tables)
            return ApiResponse(last = p.last, more = p.more, changes = p.changes)
        }
    }

    private fun lastSeq(r: Repository) = r.metaGet("lastSeq")!!.toLong()

    @Test
    fun elFiadoQueNoConociaLlegaAlPonerseAlDia(): Unit = runBlocking {
        val main = shop()
        val p = phone()
        oldPull(main, p)
        SchemaSync.done(p)
        val id = fiado(main)
        val saleId = main.db.fiadoQueries.byId(id).executeAsOne().saleId
        // El celular con la versión anterior: guarda la venta, salta el fiado y su número avanza.
        oldPull(main, p, unknown = setOf("fiado", "fiadoPay"))
        p.metaPut(SchemaSync.META, schemaWithout("fiado", "fiadoPay"))
        assertNotNull(p.db.saleQueries.selectById(saleId!!).executeAsOneOrNull(), "la venta sí llegó")
        assertNull(p.db.fiadoQueries.byId(id).executeAsOneOrNull(), "el fiado no")
        val seq = lastSeq(p)
        // Antes: la descarga normal ya no lo traía.
        oldPull(main, p)
        assertNull(p.db.fiadoQueries.byId(id).executeAsOneOrNull())
        // Al actualizar: pide de nuevo solo las tablas que no conocía, y el fiado llega.
        assertEquals(listOf("fiado", "fiadoPay"), SchemaSync.pending(p.metaGet(SchemaSync.META), seq))
        val f = Fetcher(main)
        val n = SchemaSync.catchUp(p, seq, Mutex(), f::fetch)
        assertTrue(n >= 1, "$n")
        assertEquals(listOf(listOf("fiado", "fiadoPay")), f.asked.map { it.first })
        assertEquals(0L, f.asked.single().second, "desde el inicio")
        val got = assertNotNull(p.db.fiadoQueries.byId(id).executeAsOneOrNull())
        assertEquals("María Pérez", got.clientName)
        assertEquals(seq, lastSeq(p), "su número de cambios no se toca")
        assertEquals(SchemaSync.current(), p.metaGet(SchemaSync.META))
        assertTrue(p.metaGet(SchemaSync.META_LOG)!!.contains("fiado"))
        // Ya está al día: no vuelve a pedir nada.
        assertNull(SchemaSync.pending(p.metaGet(SchemaSync.META), seq))
        val again = Fetcher(main)
        assertEquals(0, SchemaSync.catchUp(p, seq, Mutex(), again::fetch))
        assertTrue(again.asked.isEmpty())
    }

    @Test
    fun laColumnaNuevaTomaSuValor(): Unit = runBlocking {
        val main = shop()
        val p = phone()
        val cid = main.saveClient(null, "Juan Rosario", "8095550101", "", "", "", "", waOptIn = true)
        assertEquals(1L, main.db.clientQueries.selectById(cid).executeAsOne().waOptIn)
        // La versión anterior no conocía el permiso de WhatsApp: el cliente quedó sin él.
        oldPull(main, p, unknownCols = mapOf("client" to setOf("waOptIn", "waOptAt")))
        p.metaPut(SchemaSync.META, schemaChanged("client"))
        assertEquals(0L, p.db.clientQueries.selectById(cid).executeAsOne().waOptIn)
        val seq = lastSeq(p)
        assertEquals(listOf("client"), SchemaSync.pending(p.metaGet(SchemaSync.META), seq))
        val f = Fetcher(main)
        SchemaSync.catchUp(p, seq, Mutex(), f::fetch)
        assertEquals(1L, p.db.clientQueries.selectById(cid).executeAsOne().waOptIn)
        assertEquals(seq, lastSeq(p))
    }

    @Test
    fun laPrimeraVezPideLaListaFijaYUnEquipoNuevoNoPideNada(): Unit = runBlocking {
        val main = shop()
        val id = fiado(main)
        // Un celular que ya estaba en la 1.110 (sin nada anotado) y no tenía el fiado.
        val p = phone()
        oldPull(main, p, unknown = setOf("fiado", "fiadoPay", "authLog", "clientMsg", "fiadoProof"))
        assertNull(p.metaGet(SchemaSync.META))
        val seq = lastSeq(p)
        val list = SchemaSync.pending(null, seq)!!
        assertEquals(SchemaSync.FIRST_RUN, list)
        for (t in listOf("fiado", "fiadoPay", "fiadoProof", "clientMsg", "authLog", "client", "appUser", "quote", "quoteItem", "delivery", "product", "sale", "saleItem"))
            assertTrue(t in list, t)
        assertTrue(list.all { it in RowCodec.tables }, "todas son tablas compartidas")
        val f = Fetcher(main)
        SchemaSync.catchUp(p, seq, Mutex(), f::fetch)
        assertEquals(SchemaSync.FIRST_RUN, f.asked.first().first)
        assertNotNull(p.db.fiadoQueries.byId(id).executeAsOneOrNull())
        assertEquals(seq, lastSeq(p))
        assertEquals(SchemaSync.current(), p.metaGet(SchemaSync.META))
        // Un equipo nuevo (todavía sin cambios): la descarga normal le trae todo; solo anota.
        val fresh = phone()
        assertEquals(emptyList(), SchemaSync.pending(null, 0))
        val none = Fetcher(main)
        assertEquals(0, SchemaSync.catchUp(fresh, 0, Mutex(), none::fetch))
        assertTrue(none.asked.isEmpty())
        assertEquals(SchemaSync.current(), fresh.metaGet(SchemaSync.META))
    }

    @Test
    fun porPaginasYSoloLasTablasPedidas(): Unit = runBlocking {
        val main = shop()
        // 450 fiados (como los escribe la nube) entre ventas y productos.
        main.db.transaction {
            for (i in 1..450) RowCodec.upsert(main.driver, "fiado", JsonObject(mapOf("id" to JsonPrimitive(i), "number" to JsonPrimitive(i),
                "clientName" to JsonPrimitive("Cliente $i"), "status" to JsonPrimitive("ACTIVE"), "createdAt" to JsonPrimitive(Time.now()))))
        }
        // Uno cambió después (queda una sola vez, con lo último) y otro se borró.
        RowCodec.upsert(main.driver, "fiado", JsonObject(mapOf("id" to JsonPrimitive(7), "number" to JsonPrimitive(7), "clientName" to JsonPrimitive("Cliente 7 (cambió)"),
            "status" to JsonPrimitive("ACTIVE"), "createdAt" to JsonPrimitive(Time.now()))))
        RowCodec.delete(main.driver, "fiado", "9")
        val page1 = main.changesPage(0, 400, true, listOf("fiado"))
        assertTrue(page1.more)
        assertTrue(page1.changes.all { it.t == "fiado" })
        val page2 = main.changesPage(page1.last, 400, true, listOf("fiado"))
        assertTrue(!page2.more)
        val all = page1.changes + page2.changes
        assertEquals(450, all.map { it.k }.toSet().size, "cada fiado una vez")
        assertEquals(450, all.size)
        assertEquals("Cliente 7 (cambió)", (all.single { it.k == "7" }.row!!["clientName"] as JsonPrimitive).content)
        assertNull(all.single { it.k == "9" }.row, "el borrado llega como borrado")
        // Una tabla que no existe no trae nada; sin tablas, todo como siempre.
        assertTrue(main.changesPage(0, 400, false, listOf("noExiste")).changes.isEmpty())
        assertTrue(main.changesPage(0, 1_000_000, false).changes.any { it.t == "product" || it.t == "appUser" })
        // El equipo pide en páginas con su propio número y queda con todos.
        val p = phone()
        oldPull(main, p, unknown = setOf("fiado"))
        p.metaPut(SchemaSync.META, schemaWithout("fiado"))
        val seq = lastSeq(p)
        val f = Fetcher(main)
        assertEquals(450, SchemaSync.catchUp(p, seq, Mutex(), f::fetch))
        assertEquals(listOf(0L, page1.last), f.asked.map { it.second })
        assertEquals(449L, p.driver.executeQuery(null, "SELECT COUNT(*) FROM fiado", { c -> app.cash.sqldelight.db.QueryResult.Value(if (c.next().value) c.getLong(0) else 0L) }, 0).value)
        assertEquals(seq, lastSeq(p))
    }

    @Test
    fun siLosDatosSeReemplazaronNoAnotaNada(): Unit = runBlocking {
        val main = shop()
        val p = phone()
        p.metaPut("epoch", "e1")
        oldPull(main, p)
        p.metaPut(SchemaSync.META, schemaWithout("fiado"))
        val seq = lastSeq(p)
        // La nube responde con otros datos (se restauró un respaldo): la descarga normal los copia desde cero.
        SchemaSync.catchUp(p, seq, Mutex()) { _, _ -> ApiResponse(epoch = "e2", changes = listOf(Change("fiado", "1", null))) }
        assertEquals(schemaWithout("fiado"), p.metaGet(SchemaSync.META), "se repite la próxima vez")
    }

    @Test
    fun conElPrincipalDeLaRed(): Unit = runBlocking {
        val main = shop()
        val port = java.net.ServerSocket(0).use { it.localPort }
        val server = SyncServer(main, { "Caja 1" }, "Prueba", port)
        server.start()
        val d = dir("vendedor")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "client"); close() }
        val p = Repository(ServerLikePlatform(d))
        val pair = com.vitrinapos.net.SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, com.vitrinapos.net.PairRequest(p.deviceId, "Celular", "Prueba"))
        val net = com.vitrinapos.net.SyncClient(p, "127.0.0.1", port, com.vitrinapos.net.Crypto.unhex(pair.keyHex))
        p.remote = net
        try {
            net.pull(); net.pull() // la primera vez se copia todo desde cero (otro principal)
            assertEquals(SchemaSync.current(), p.metaGet(SchemaSync.META), "copió todo con esta versión: queda anotado")
            val id = fiado(main)
            // La versión anterior bajó la venta sin el fiado.
            oldPull(main, p, unknown = setOf("fiado", "fiadoPay"))
            p.metaPut(SchemaSync.META, schemaWithout("fiado", "fiadoPay"))
            val seq = lastSeq(p)
            assertNull(p.db.fiadoQueries.byId(id).executeAsOneOrNull())
            assertTrue(net.catchUpSchema() >= 1)
            assertEquals("María Pérez", p.db.fiadoQueries.byId(id).executeAsOne().clientName)
            assertEquals(seq, lastSeq(p))
            assertEquals(SchemaSync.current(), p.metaGet(SchemaSync.META))
        } finally {
            net.stop(); server.stop()
        }
    }
}
