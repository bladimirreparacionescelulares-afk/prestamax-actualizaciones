package com.vitrinapos

import com.vitrinapos.data.ClientWas
import com.vitrinapos.data.EditMerge
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.WholesaleInfo
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_FIELD_MERGE
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Dos equipos cambiando el mismo producto o cliente a la vez: cada uno guarda solo lo que cambió (lo del otro se queda);
 * si cambian el mismo dato queda el último y se anota en la actividad; lo que esperó en la cola sin internet no devuelve
 * lo que otro cambió después; y un equipo de antes (sin "was") guarda todo como siempre.
 */
class DosEquiposMismaFichaTest {
    private class Red(val cloud: Repository, val device: String) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Juan", device, opId = opId).first } catch (e: RuleException) { throw RuleException(e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private class Equipo(val repo: Repository, val red: Red)

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private fun equipo(cloud: Repository, n: String): Equipo {
        val d = dir(n)
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud, n)
        device.remote = red
        pull(cloud, device)
        return Equipo(device, red)
    }

    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
    }

    private suspend fun send(cloud: Repository, device: Repository) = device.sendOutbox { id, op ->
        try { cloud.applyLocalOnce(op, "Juan", "cola", opId = id).first to "" } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
    }

    private fun solo(): Repository = Repository(ServerLikePlatform(dir("ficha")))

    private fun draft(name: String, code: String, cost: Long, price: Long) =
        ProductDraft(null, name, code, null, null, cost, price, 20.0, 2.0, "und", true, true, null, "")

    /** Lo que manda la ficha al abrirla: el producto como se ve en ese equipo. */
    private suspend fun abrir(r: Repository, id: Long): ProductDraft = EditMerge.productNow(r.productById(id)!!, r.settings.value.taxRate)

    private fun Repository.clashes() = db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.action == EditMerge.AUDIT_TITLE }

    @Test
    fun distintosDatosSeGuardanLosDos(): Unit = runBlocking {
        val cloud = solo()
        val arroz = cloud.saveProduct(draft("Arroz Selecto 5 lb", "A-1", 16_500, 19_500))
        val compu = equipo(cloud, "computadora")
        val cel = equipo(cloud, "celular")
        // Los dos abren la ficha a la vez.
        val wasCompu = abrir(compu.repo, arroz)
        val wasCel = abrir(cel.repo, arroz)
        // La computadora cambia el precio; el celular, el nombre, el mínimo y el ITBIS (sin ver el precio nuevo).
        compu.repo.saveProduct(wasCompu.copy(price = 21_000), wasCompu)
        val (exento, rate) = Itbis.draftOf(Itbis.Choice.EXEMPT)
        cel.repo.saveProduct(wasCel.copy(name = "Arroz Selecto 5 libras", minStock = 6.0, taxable = exento, taxRate = rate), wasCel)
        val p = cloud.productById(arroz)!!
        assertEquals(21_000, p.price)
        assertEquals("Arroz Selecto 5 libras", p.name)
        assertEquals(6.0, p.minStock)
        assertEquals(0L, p.taxable)
        assertEquals(16_500, p.cost)
        // La existencia no la toca guardar la ficha.
        assertEquals(20.0, p.stock)
        assertTrue(cloud.clashes().isEmpty())
        // La actividad anota cada cambio con lo de verdad (el precio de la computadora, el nombre del celular).
        val log = cloud.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()
        assertTrue(log.any { it.action == "Cambió el precio" && it.detail.contains("195.00") && it.detail.contains("210.00") }, log.toString())
        assertTrue(log.any { it.action == "Cambió el nombre" && it.detail.contains("Arroz Selecto 5 libras") }, log.toString())
        listOf(cloud, compu.repo, cel.repo).forEach { it.close() }
    }

    @Test
    fun elMismoDatoQuedaElUltimoYSeAnota(): Unit = runBlocking {
        val cloud = solo()
        val arroz = cloud.saveProduct(draft("Arroz", "A-1", 10_000, 15_000))
        val compu = equipo(cloud, "computadora")
        val cel = equipo(cloud, "celular")
        val wasCompu = abrir(compu.repo, arroz)
        val wasCel = abrir(cel.repo, arroz)
        cel.repo.saveProduct(wasCel.copy(price = 15_500), wasCel)
        // La computadora no se frena: queda su precio, y se anota que el otro equipo había puesto otro.
        compu.repo.saveProduct(wasCompu.copy(price = 16_000, minStock = 3.0), wasCompu)
        assertEquals(16_000, cloud.productById(arroz)!!.price)
        assertEquals(3.0, cloud.productById(arroz)!!.minStock)
        val line = cloud.clashes().single()
        assertEquals("Arroz (precio: $150.00 → $160.00 aquí, $155.00 en otra caja)", line.detail.replace("RD", ""))
        assertEquals("computadora", line.device)
        // Si los dos pusieron lo mismo no es un choque.
        pull(cloud, compu.repo); pull(cloud, cel.repo)
        val w2 = abrir(compu.repo, arroz)
        val w3 = abrir(cel.repo, arroz)
        cel.repo.saveProduct(w3.copy(price = 17_000), w3)
        compu.repo.saveProduct(w2.copy(price = 17_000), w2)
        assertEquals(1, cloud.clashes().size)
        listOf(cloud, compu.repo, cel.repo).forEach { it.close() }
    }

    @Test
    fun sinInternetNoDevuelveLoQueOtroCambio(): Unit = runBlocking {
        val cloud = solo()
        val arroz = cloud.saveProduct(draft("Arroz", "A-1", 10_000, 15_000))
        val compu = equipo(cloud, "computadora")
        val cel = equipo(cloud, "celular")
        // El celular sin internet cambia el mínimo y el precio por mayor; queda en su cola.
        cel.red.down = true
        val wasCel = abrir(cel.repo, arroz)
        cel.repo.saveProduct(wasCel.copy(minStock = 8.0, wholesale = WholesaleInfo(com.vitrinapos.data.Wholesale.FIXED, 14_000, 12.0)), wasCel)
        assertEquals(1L, cel.repo.db.syncQueries.outboxCount().executeAsOne())
        assertEquals(8.0, cel.repo.productById(arroz)!!.minStock)
        // Horas después la computadora cambia el precio, el nombre y pone una oferta.
        val wasCompu = abrir(compu.repo, arroz)
        compu.repo.saveProduct(wasCompu.copy(price = 16_500, name = "Arroz Selecto", offer = OfferInfo(15_900, "")), wasCompu)
        // Vuelve el internet: lo del celular llega sin devolver lo de la computadora.
        cel.red.down = false
        send(cloud, cel.repo)
        assertEquals(0L, cel.repo.db.syncQueries.outboxCount().executeAsOne())
        val p = cloud.productById(arroz)!!
        assertEquals(16_500, p.price)
        assertEquals("Arroz Selecto", p.name)
        assertEquals(15_900, p.offerPrice)
        assertEquals(8.0, p.minStock)
        assertEquals(14_000, p.wholesalePrice)
        assertEquals(12.0, p.wholesaleMin)
        assertTrue(cloud.clashes().isEmpty())
        listOf(cloud, compu.repo, cel.repo).forEach { it.close() }
    }

    @Test
    fun sinLoQueSeVeiaSeGuardaTodoComoAntes(): Unit = runBlocking {
        val cloud = solo()
        val arroz = cloud.saveProduct(draft("Arroz", "A-1", 10_000, 15_000))
        val viejo = equipo(cloud, "viejo")
        val nuevo = equipo(cloud, "nuevo")
        val antes = abrir(viejo.repo, arroz)
        val w = abrir(nuevo.repo, arroz)
        nuevo.repo.saveProduct(w.copy(price = 16_000), w)
        // Un equipo de antes manda todo el producto sin "was": pisa el precio como siempre.
        viejo.repo.saveProduct(antes.copy(minStock = 9.0))
        assertEquals(15_000, cloud.productById(arroz)!!.price)
        assertEquals(9.0, cloud.productById(arroz)!!.minStock)
        assertTrue(cloud.clashes().isEmpty())
        // Crear un producto con "was" no cambia nada (se ignora).
        val nuevoId = cloud.applyLocal(Op.SaveProduct(draft("Café", "C-1", 20_000, 30_000), "Juan", was = antes)).toString().toLong()
        assertEquals("Café", cloud.productById(nuevoId)!!.name)
        listOf(cloud, viejo.repo, nuevo.repo).forEach { it.close() }
    }

    @Test
    fun clientesIgual(): Unit = runBlocking {
        val cloud = solo()
        val ana = cloud.saveClient(null, "Ana Pérez", "8095550101", "", "", "Calle 1", "")
        val compu = equipo(cloud, "computadora")
        val cel = equipo(cloud, "celular")
        val wasCompu = ClientWas.of(compu.repo.clientById(ana)!!)
        val wasCel = ClientWas.of(cel.repo.clientById(ana)!!)
        // La computadora pone el RNC y la dirección; el celular, el teléfono y "cliente por mayor".
        compu.repo.saveClient(ana, "Ana Pérez", "8095550101", "", "001-1234567-8", "Av. Duarte 12", "", was = wasCompu)
        cel.repo.saveClient(ana, "Ana Pérez", "8295550202", "", "", "Calle 1", "", wholesale = true, was = wasCel)
        val c = cloud.clientById(ana)!!
        assertEquals("001-1234567-8", c.docId)
        assertEquals("Av. Duarte 12", c.address)
        assertEquals("8295550202", c.phone)
        assertEquals(1L, c.wholesale)
        assertTrue(cloud.clashes().isEmpty())
        // El mismo dato: queda el último y se anota.
        val w1 = ClientWas.of(compu.repo.also { pull(cloud, it) }.clientById(ana)!!)
        val w2 = ClientWas.of(cel.repo.also { pull(cloud, it) }.clientById(ana)!!)
        cel.repo.saveClient(ana, c.name, "8495550303", "", c.docId, c.address, "", was = w2)
        compu.repo.saveClient(ana, c.name, "8095559999", "", c.docId, c.address, "", was = w1)
        assertEquals("8095559999", cloud.clientById(ana)!!.phone)
        assertEquals("Ana Pérez (teléfono: 8295550202 → 8095559999 aquí, 8495550303 en otra caja)", cloud.clashes().single().detail)
        // El límite de crédito desde una ficha vieja no devuelve el teléfono de antes.
        val viejo = compu.repo.clientById(ana)!!.copy(phone = "8000000000")
        compu.repo.setCreditLimit(viejo, 500_000)
        assertEquals("8095559999", cloud.clientById(ana)!!.phone)
        assertEquals(500_000, cloud.clientById(ana)!!.creditLimit)
        // Sin "was" (equipo de antes): todo como siempre.
        cel.repo.saveClient(ana, "Ana P.", "8090000000", "", "", "", "")
        assertEquals("8090000000", cloud.clientById(ana)!!.phone)
        assertEquals("", cloud.clientById(ana)!!.address)
        listOf(cloud, compu.repo, cel.repo).forEach { it.close() }
    }

    /** Un principal de la red del local que contesta con el nivel [level] y guarda lo que le llega (para ver si trae "was"). */
    private class Principal(val repo: Repository, val key: ByteArray, val level: Int) {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val ops = java.util.concurrent.CopyOnWriteArrayList<kotlinx.serialization.json.JsonObject>()
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val http = com.vitrinapos.net.MiniHttpServer(port) { _, _, body, _ ->
            val plain = String(com.vitrinapos.net.Crypto.open(key, body))
            val req = json.decodeFromString(com.vitrinapos.net.ApiRequest.serializer(), plain)
            (kotlinx.serialization.json.Json.parseToJsonElement(plain) as kotlinx.serialization.json.JsonObject)["op"]
                ?.let { it as? kotlinx.serialization.json.JsonObject }?.let { ops += it }
            val resp = when (req.type) {
                "op" -> com.vitrinapos.net.ApiResponse(result = repo.applyLocalOnce(req.op!!, req.user, "celular", opId = req.opId).first, last = repo.maxSeq())
                else -> com.vitrinapos.net.ApiResponse(epoch = "e1")
            }.copy(level = level, version = "1.110.1")
            200 to com.vitrinapos.net.Crypto.seal(key, json.encodeToString(com.vitrinapos.net.ApiResponse.serializer(), resp).toByteArray())
        }.also { it.start() }
    }

    @Test
    fun aUnPrincipalDeAntesNoSeLeMandaLoQueSeVeia(): Unit = runBlocking {
        for (level in listOf(38, NET_LEVEL_FIELD_MERGE)) {
            val main = solo()
            val arroz = main.saveProduct(draft("Arroz", "A-1", 10_000, 15_000))
            val key = com.vitrinapos.net.Crypto.randomBytes(32)
            val principal = Principal(main, key, level)
            val d = dir("cel-$level")
            Repository(ServerLikePlatform(d)).apply { metaPut("role", "client"); metaPut("serverName", "Caja 1"); metaPut("epoch", "e1"); metaPut("principal.level", level.toString()); close() }
            val phone = Repository(ServerLikePlatform(d))
            phone.applyRemoteChanges(main.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
            val net = com.vitrinapos.net.SyncClient(phone, "127.0.0.1", principal.port, key)
            phone.remote = net
            try {
                val w = abrir(phone, arroz)
                // Mientras tanto, en el principal cambian el precio.
                val wm = abrir(main, arroz)
                main.saveProduct(wm.copy(price = 16_000), wm)
                phone.saveProduct(w.copy(minStock = 7.0), w)
                val sent = principal.ops.single { (it["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "product" }
                val was = sent["was"]
                assertEquals(7.0, main.productById(arroz)!!.minStock)
                if (level < NET_LEVEL_FIELD_MERGE) {
                    // Uno de antes no sabe juntar: se le manda todo, como antes (el precio vuelve al de la ficha).
                    assertTrue(was == null || was is kotlinx.serialization.json.JsonNull, sent.toString())
                    assertEquals(15_000, main.productById(arroz)!!.price)
                } else {
                    assertTrue(was is kotlinx.serialization.json.JsonObject, sent.toString())
                    assertEquals(16_000, main.productById(arroz)!!.price)
                }
            } finally {
                net.stop(); principal.http.stop()
                main.close(); phone.close()
            }
        }
    }

    @Test
    fun viajaEnJsonYNoSeMandaAUnPrincipalDeAntes() {
        assertEquals(39, NET_LEVEL_FIELD_MERGE)
        assertTrue(NET_LEVEL >= NET_LEVEL_FIELD_MERGE)
        val d = draft("Arroz", "A-1", 10_000, 15_000).copy(id = 7)
        val op: Op = Op.SaveProduct(d.copy(price = 16_000), "Juan", was = d)
        assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))
        val cl: Op = Op.SaveClient(3, "Ana", "809", "", "", "", "", was = ClientWas("Ana", "808"))
        assertEquals(cl, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), cl)))
        // Lo que mandaba un equipo de antes (sin "was") se lee igual.
        val old = Op.json.encodeToString(Op.serializer(), op).replace(Regex(",\"was\":\\{.*\\}\\}$"), "}")
        assertNull((Op.json.decodeFromString(Op.serializer(), old) as Op.SaveProduct).was)
        // A un principal de antes se le manda sin "was".
        assertNull((EditMerge.withoutWas(op) as Op.SaveProduct).was)
        assertNull((EditMerge.withoutWas(cl) as Op.SaveClient).was)
        assertEquals(d.copy(price = 16_000), (EditMerge.withoutWas(op) as Op.SaveProduct).draft)
    }

    @Test
    fun juntarSinBaseDeDatos() {
        val was = draft("Arroz", "A-1", 10_000, 15_000).copy(id = 1, taxRate = 18.0, offer = OfferInfo(0, ""), discount = com.vitrinapos.data.DiscountInfo(0, ""))
        // Otro equipo puso un descuento; este puso una oferta: queda la oferta (una u otra) y se anota.
        val now = was.copy(discount = com.vitrinapos.data.DiscountInfo(10, ""))
        val (d, clashes) = EditMerge.product(was.copy(offer = OfferInfo(12_000, "")), was, now)
        assertEquals(12_000, d.offer!!.price)
        assertEquals(0, d.discount!!.pct)
        assertEquals("oferta o descuento", clashes.single().field)
        // Lo que no cambió no se toca (null = no se toca en lo opcional).
        val (d2, c2) = EditMerge.product(was.copy(price = 16_000), was, now)
        assertNull(d2.offer); assertNull(d2.discount); assertNull(d2.taxRate)
        assertEquals(16_000, d2.price)
        assertTrue(c2.isEmpty())
    }
}
