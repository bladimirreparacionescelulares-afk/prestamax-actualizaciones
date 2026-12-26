package com.vitrinapos

import com.vitrinapos.data.Cp1252
import com.vitrinapos.data.MkpluFile
import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.ScaleImportItem
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleOutput
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.ScaleSentItem
import com.vitrinapos.data.Txp
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SCALE_SEND
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Enviar productos a la báscula de etiquetas (Merkato MK-LPS1 / Rongta RLS1000, 62): el archivo .txp de MKPLU (58 campos,
 * CRLF, windows-1252), leer el archivo de la báscula, qué cambió desde el último envío, "Traer de la báscula", permisos,
 * la cola sin internet y que lo enviado llegue a los otros equipos.
 */
class BasculaEnvioTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private fun res(name: String) = BasculaEnvioTest::class.java.getResource("/bascula/$name")!!.readBytes()
    private fun lines(b: ByteArray) = Cp1252.decode(b).split("\r\n").filter { it.isNotEmpty() }.map { it.split('\t') }

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(requireCash = false, currencySymbol = "RD$").copy(scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleDecimals = 2))
        r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
    }

    /** Los productos tal como están en la base (la lista de las pantallas se pone al día un instante después). */
    private fun ps(r: Repository) = r.db.productQueries.selectActive().executeAsList()

    private suspend fun weighed(r: Repository, name: String, price: Long, code: String?, days: Int = 0, unit: String = "lb"): Long =
        r.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 10.0, 0.0, unit, true, true, null, "", scale = ScaleInfo(code ?: "", days)))

    @Test
    fun elArchivoTieneCadaCampoEnSuLugar() {
        val b = Txp.write(listOf(ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(3, "Jamón picado", 12_345, 7), ScaleItem(12345, "Pollo", 6_700, 0)), "22")
        // CRLF al final de cada línea (también la última) y nada de LF suelto.
        val text = Cp1252.decode(b)
        assertTrue(text.endsWith("\r\n"))
        assertEquals(3, Regex("\r\n").findAll(text).count())
        assertEquals(3, text.count { it == '\n' })
        // windows-1252: la ó es un solo byte 0xF3 (así salió bien "Jamón" en la etiqueta).
        assertTrue(b.contains(0xF3.toByte()))
        assertFalse(String(b, Charsets.UTF_8).contains("Jamón"), "no va en UTF-8")
        val ls = lines(b)
        assertTrue(ls.all { it.size == Txp.FIELDS })
        val t = Txp.TEMPLATE.split('\t')
        assertEquals(58, t.size)
        val f = ls[1]
        assertEquals("3", f[Txp.F_PLU - 1]); assertEquals("Jamón picado", f[Txp.F_NAME - 1]); assertEquals("3", f[Txp.F_LF - 1]); assertEquals("3", f[Txp.F_CODE - 1])
        assertEquals("20", f[Txp.F_BARCODE - 1]); assertEquals("12345", f[Txp.F_PRICE - 1]); assertEquals("6", f[Txp.F_UNIT - 1]); assertEquals("22", f[Txp.F_DEPT - 1])
        assertEquals("7", f[Txp.F_DAYS - 1]); assertEquals("D0", f[Txp.F_FORMAT - 1]); assertEquals("12345", f[Txp.F_PRICE2 - 1])
        val changed = setOf(Txp.F_PLU, Txp.F_NAME, Txp.F_LF, Txp.F_CODE, Txp.F_PRICE, Txp.F_UNIT, Txp.F_DEPT, Txp.F_DAYS, Txp.F_PRICE2)
        ls.forEach { l -> (1..58).filter { it !in changed }.forEach { n -> assertEquals(t[n - 1], l[n - 1], "campo $n") } }
        assertEquals("12345", ls[2][Txp.F_CODE - 1]); assertEquals("0", ls[2][Txp.F_DAYS - 1])
        // Otro prefijo de dos números va en el departamento; uno raro deja el 22 de la báscula.
        assertEquals("21", lines(Txp.write(listOf(ScaleItem(1, "A", 100, 0)), "21"))[0][Txp.F_DEPT - 1])
        assertEquals("22", lines(Txp.write(listOf(ScaleItem(1, "A", 100, 0)), "2"))[0][Txp.F_DEPT - 1])
        // El enlace del archivo de MKPLU da el archivo con su nombre.
        val out = runBlocking { MkpluFile.send(listOf(ScaleItem(1, "Queso de freir", 25_000, 15)), "22") }
        assertIs<ScaleOutput.FileToOpen>(out); assertEquals("vitrina-bascula.txp", out.name); assertEquals(1, out.count)
    }

    @Test
    fun igualQueElArchivoQueImprimioBienEnLaBascula() {
        // El archivo de prueba que imprimió bien: lo mismo, salvo el campo 3 (ahora va el mismo número que en 1 y 4).
        val real = lines(res("prueba-vitrina.txp"))
        val ours = lines(Txp.write(listOf(ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(2, "Salami Induveca", 17_500, 15), ScaleItem(3, "Jamón picado", 12_345, 15)), "22"))
        assertEquals(real.size, ours.size)
        real.zip(ours).forEach { (a, b) -> (1..58).filter { it != Txp.F_LF }.forEach { n -> assertEquals(a[n - 1], b[n - 1], "campo $n") } }
        assertEquals(listOf("1", "2", "3"), ours.map { it[Txp.F_LF - 1] })
        // Con los códigos LF de aquella prueba (50, 51, 52), idéntico byte por byte.
        assertContentEquals(res("prueba-vitrina.txp"), Txp.write(listOf(ScaleItem(1, "Queso de freir", 25_000, 15, lf = 50),
            ScaleItem(2, "Salami Induveca", 17_500, 15, lf = 51), ScaleItem(3, "Jamón picado", 12_345, 15, lf = 52)), "22"))
        assertEquals("Jamón picado", Txp.parse(res("prueba-vitrina.txp")).rows[2].name)
    }

    @Test
    fun leeElArchivoDeFabricaYVuelveIgual() {
        val bytes = res("fabrica.txp")
        val p = Txp.parse(bytes)
        assertEquals(0, p.bad)
        assertEquals(112, p.rows.size)
        val first = p.rows.first()
        assertEquals(1, first.code); assertEquals("Chinese cabbage", first.name); assertEquals(90, first.price); assertEquals(15, first.shelfDays)
        assertEquals("6", first.unit); assertEquals("22", first.dept)
        // Escribirlo otra vez da lo mismo campo por campo (menos el 17 y el 50, que Vitrina siempre pone D0 y el precio).
        val again = lines(Txp.write(p.rows.map { ScaleItem(it.code, it.name, it.price, it.shelfDays) }, "22"))
        val orig = lines(bytes)
        assertEquals(orig.size, again.size)
        orig.zip(again).forEach { (a, b) -> (1..58).filter { it != Txp.F_FORMAT && it != Txp.F_PRICE2 }.forEach { n -> assertEquals(a[n - 1], b[n - 1], "${a[1]}: campo $n") } }
        // Y lo que escribe Vitrina se lee igual.
        val items = listOf(ScaleItem(7, "Jamón picado", 12_500, 7), ScaleItem(45, "Piña", 9_900, 0))
        assertEquals(items, Txp.parse(Txp.write(items, "22")).rows.map { ScaleItem(it.code, it.name, it.price, it.shelfDays) })
        // Líneas rotas se cuentan y se saltan; también con LF solo.
        val mixed = Txp.parse(Cp1252.encode("basura\n" + Txp.line(items[0], "22") + "\n"))
        assertEquals(1, mixed.bad); assertEquals(1, mixed.rows.size)
    }

    @Test
    fun nombresParaLaEtiqueta() {
        assertEquals("Queso de freir", Txp.cleanName("  Queso\tde\nfreir  "))
        assertEquals("Jamón picado", Txp.cleanName("Jamón picado"))
        assertEquals("Salami Induveca Súper", Txp.cleanName("Salami Induveca Súper Especial 1 lb"))
        assertTrue(Txp.cleanName("Salami Induveca Súper Especial 1 lb").length <= Txp.NAME_MAX)
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWX", Txp.cleanName("ABCDEFGHIJKLMNOPQRSTUVWXYZ"))
        // Lo que no cabe en windows-1252: la letra sin adorno o "?". El € sí cabe.
        assertEquals("Cafe Ĉ".replace("Ĉ", "C"), Txp.cleanName("Cafe Ĉ"))
        assertEquals("Pollo ?", Txp.cleanName("Pollo 🐔"))
        assertEquals("€ 5", Cp1252.decode(Cp1252.encode("€ 5")))
        assertContentEquals(byteArrayOf(0x80.toByte(), 0xF1.toByte()), Cp1252.encode("€ñ"))
        val ok = Txp.write(listOf(ScaleItem(1, "Ñame\ttab", 100, 0)), "22")
        assertEquals(58, lines(ok)[0].size)
        assertEquals("Ñame tab", lines(ok)[0][1])
    }

    @Test
    fun queCambioDesdeElUltimoEnvio(): Unit = runBlocking {
        val r = repo("bascula-cambios")
        val queso = weighed(r, "Queso de freir", 25_000, "00001", 15)
        val jamon = weighed(r, "Jamón picado", 12_000, "00002", 7)
        val res = weighed(r, "Carne de res", 66_000, "00003", 3, unit = "kg")
        val sinNumero = weighed(r, "Longaniza", 22_000, null, 10)
        r.saveProduct(ProductDraft(null, "Arroz", "7460000000017", null, null, 0, 4_500, 10.0, 0.0, "und", true, true, null, ""))
        var rows = ScaleSend.rows(ps(r), emptyMap())
        assertEquals(listOf("Queso de freir", "Jamón picado", "Carne de res", "Longaniza"), rows.map { it.name }, "solo lo que se pesa; sin número al final")
        assertTrue(rows.all { it.status == ScaleSend.Status.NEW })
        // Por kilo: a la báscula va el precio por libra.
        assertEquals(29_937, rows.first { it.product.id == res }.price)
        // Al preparar: el que no tenía número recibe el siguiente libre y queda anotado.
        val picked = ScaleSend.defaultPicked(rows)
        val codes = ScaleSend.assignCodes(rows, picked, ps(r), 5)
        assertEquals(mapOf(sinNumero to "00004"), codes)
        val items = ScaleSend.items(rows, picked, codes)
        assertEquals(listOf(1, 2, 3, 4), items.map { it.second.code })
        r.markScaleSent(ScaleSend.sentItems(items))
        assertEquals("00004", r.productById(sinNumero)!!.scaleCode)
        fun now() = ScaleSend.rows(ps(r), r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
        assertTrue(now().all { it.status == ScaleSend.Status.SAME })
        assertTrue(ScaleSend.priceChanged(ps(r), r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId }).isEmpty())
        // Sube el precio: "Precio cambió" con el viejo; cambia el nombre o los días: "Cambió" (no sale en el aviso).
        val q = r.productById(queso)!!
        r.saveProduct(ProductDraft(q.id, q.name, q.code, null, null, 0, 26_500, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo(q.scaleCode, 15)))
        val j = r.productById(jamon)!!
        r.saveProduct(ProductDraft(j.id, "Jamón picado especial", j.code, null, null, 0, j.price, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo(j.scaleCode, 7)))
        weighed(r, "Chuleta ahumada", 19_500, "00005", 10)
        rows = now()
        assertEquals(ScaleSend.Status.PRICE, rows.first { it.product.id == queso }.status)
        assertEquals(25_000, rows.first { it.product.id == queso }.oldPrice)
        assertEquals(ScaleSend.Status.OTHER, rows.first { it.product.id == jamon }.status)
        assertEquals(ScaleSend.Status.NEW, rows.first { it.name == "Chuleta ahumada" }.status)
        val changed = ScaleSend.priceChanged(ps(r), r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
        assertEquals(listOf("Queso de freir"), changed.map { it.name })
        assertEquals("A, B y 2 más", ScaleSend.namesText(listOf("A", "B", "C", "D")))
        assertEquals("A, B y C", ScaleSend.namesText(listOf("A", "B", "C")))
        assertEquals("A y B", ScaleSend.namesText(listOf("A", "B")))
        // Si otro equipo le puso ese número a otro producto mientras tanto, no se pisa.
        val pechuga = weighed(r, "Pechuga", 14_000, null, 3)
        val rows2 = now()
        val c2 = ScaleSend.assignCodes(rows2, setOf(pechuga), ps(r), 5)
        assertEquals("00006", c2[pechuga])
        weighed(r, "Otro", 10_000, "00006")
        assertFailsWith<RuleException> { r.markScaleSent(ScaleSend.sentItems(ScaleSend.items(rows2, setOf(pechuga), c2))) }
        assertEquals("", r.productById(pechuga)!!.scaleCode)
        // Los ajustes de etiquetas para esta báscula.
        val st = ScaleSend.labelSettings(r.currentSettings().copy(scaleOn = false, scaleDecimals = 3, scaleCodeLen = 4))
        assertTrue(ScaleSend.readsLabels(st)); assertFalse(ScaleSend.readsLabels(r.currentSettings().copy(scaleDecimals = 3)))
        assertEquals("22", ScaleSend.prefix(r.currentSettings()))
        r.close()
    }

    @Test
    fun traerDeLaBascula(): Unit = runBlocking {
        val r = repo("bascula-traer")
        val queso = weighed(r, "Queso de freir", 26_500, "00001", 15)
        val salami = weighed(r, "Salami Induveca", 17_500, "00002", 10)
        val file = Txp.parse(Txp.write(listOf(
            ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(2, "Salami", 17_500, 10), ScaleItem(19, "Queso blanco", 21_000, 12), ScaleItem(20, "Sin precio", 0, 0),
        ), "22"))
        val plan = ScaleSend.importPlan(file.rows, ps(r))
        // El salami tiene otro nombre en la báscula: ya no sale "Igual".
        assertEquals(listOf(ScaleSend.ImportKind.PRICE, ScaleSend.ImportKind.NAME, ScaleSend.ImportKind.NEW, ScaleSend.ImportKind.NEW), plan.map { it.kind })
        assertEquals(queso, plan[0].product?.id); assertEquals(salami, plan[1].product?.id)
        assertEquals(setOf(1, 2), ScaleSend.defaultUseScale(plan))
        // Dejando lo de Vitrina (sin "Usar lo de la báscula"): precio y nombre se quedan; el sin precio no se crea.
        val items = ScaleSend.importItems(plan, useScale = emptySet(), len = 5)
        assertEquals(3, items.size)
        assertEquals(ScaleSend.ImportResult(created = 1, updated = 0), r.importScaleItems(items))
        assertEquals(26_500, r.productById(queso)!!.price)
        assertEquals("Salami Induveca", r.productById(salami)!!.name)
        val blanco = ps(r).single { it.name == "Queso blanco" }
        assertEquals("lb", blanco.unit); assertEquals("00019", blanco.scaleCode); assertEquals(12L, blanco.shelfDays); assertEquals(21_000, blanco.price)
        assertEquals(0L, blanco.trackStock, "lo traído de la báscula se vende sin contar existencia")
        // Queda anotado lo que tiene la báscula: el queso sale "Precio cambió" (la báscula tiene 250), el salami "Cambió" (otro nombre).
        val sent = r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId }
        assertEquals(ScaleSend.Status.PRICE, ScaleSend.status(r.productById(queso)!!, sent[queso]))
        assertEquals(ScaleSend.Status.OTHER, ScaleSend.status(r.productById(salami)!!, sent[salami]))
        assertEquals(ScaleSend.Status.SAME, ScaleSend.status(blanco, sent[blanco.id]))
        // Usando lo de la báscula (lo marcado solo): Vitrina toma su precio y su nombre. Otra vez el mismo archivo no repite productos.
        val again = ScaleSend.importPlan(file.rows, ps(r))
        val res2 = r.importScaleItems(ScaleSend.importItems(again, ScaleSend.defaultUseScale(again), len = 5))
        assertEquals(ScaleSend.ImportResult(created = 0, updated = 2, prices = 1, names = 1), res2)
        assertEquals("Listo: 2 productos actualizados, 0 nuevos", ScaleSend.importDoneText(res2))
        assertEquals(25_000, r.productById(queso)!!.price)
        assertEquals("Salami", r.productById(salami)!!.name)
        assertEquals(1, ps(r).count { it.name == "Queso blanco" })
        assertTrue(ScaleSend.importPlan(file.rows, ps(r)).filter { it.product != null }.all { it.kind == ScaleSend.ImportKind.SAME })
        // El archivo de fábrica (112 verduras en inglés, con nombres repetidos) se trae normal.
        val fab = Txp.parse(res("fabrica.txp"))
        val created = r.importScaleItems(ScaleSend.importItems(ScaleSend.importPlan(fab.rows, ps(r)), emptySet(), 5)).created
        // Los números 1, 2 y 19 ya son productos de Vitrina: se crean los otros 109, cada uno con su número.
        assertEquals(109, created)
        val four = fab.rows.first { it.code == 4 }
        assertTrue(ps(r).any { it.name == four.name && it.scaleCode == "00004" && it.price == four.price })
        r.close()
    }

    @Test
    fun permisosYColaSinInternet() {
        val mark = Op.MarkScaleSent(listOf(ScaleSentItem(1, "00001", "Queso", 25_000, 15)))
        val imp = Op.ImportScaleItems(listOf(ScaleImportItem("00001", "Queso", 25_000, 15)))
        assertEquals(listOf(Permission.LABELS, Permission.CATALOG_EDIT), OpRules.permissionFor(mark))
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(imp))
        assertTrue(OfflineQueue.allowed(mark))
        assertFalse(OfflineQueue.allowed(imp), "traer de la báscula crea productos: pide internet")
        assertTrue(ScaleSend.needsNewPrincipal(mark) && ScaleSend.needsNewPrincipal(imp))
        assertTrue(NET_LEVEL >= NET_LEVEL_SCALE_SEND)
        // Traer pide un principal que cambie nombres y cree sin contar existencia (uno viejo los crearía "Agotado").
        assertEquals(NET_LEVEL_SCALE_SEND, ScaleSend.levelFor(mark))
        assertEquals(com.vitrinapos.net.NET_LEVEL_SCALE_IMPORT, ScaleSend.levelFor(imp))
        assertTrue(NET_LEVEL >= com.vitrinapos.net.NET_LEVEL_SCALE_IMPORT)
        runBlocking {
            val r = repo("bascula-permisos")
            r.saveUser(null, "Ana Vendedora", "1357", Roles.SELLER, true)
            val seller = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.SELLER }
            // El vendedor imprime etiquetas: puede enviar a la báscula, no traer productos de ella.
            assertNull(OpRules.deny(mark, seller))
            assertNotNull(OpRules.deny(imp, seller))
            assertEquals("Ana Vendedora", (OpRules.stamp(mark, seller, "d") as Op.MarkScaleSent).user)
            r.setUserPermissions(seller.id, emptySet())
            assertNotNull(OpRules.deny(mark, r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.SELLER }))
            r.close()
        }
    }

    /** La "nube" y la red hacia ella. */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "equipo", "equipo", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
    }

    @Test
    fun loEnviadoLlegaALosOtrosEquiposTambienSinInternet(): Unit = runBlocking {
        assertNotNull(RowCodec.tables["scaleSent"])
        val cloud = repo("bascula-nube")
        val queso = weighed(cloud, "Queso de freir", 25_000, "00001", 15)
        val longaniza = weighed(cloud, "Longaniza", 22_000, null, 10)
        val d = dir("bascula-caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val caja = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        caja.remote = red
        pull(cloud, caja)
        caja.currentUser.value = caja.db.appUserQueries.selectAll().executeAsList().first()
        // Sin internet: se prepara el archivo y lo enviado se anota en la caja (y espera en la cola).
        red.down = true
        val rows = ScaleSend.rows(ps(caja), emptyMap())
        val picked = ScaleSend.defaultPicked(rows)
        caja.markScaleSent(ScaleSend.sentItems(ScaleSend.items(rows, picked, ScaleSend.assignCodes(rows, picked, ps(caja), 5))))
        assertEquals(2, caja.db.scaleSentQueries.all().executeAsList().size)
        assertEquals("00002", caja.productById(longaniza)!!.scaleCode)
        assertTrue(cloud.db.scaleSentQueries.all().executeAsList().isEmpty())
        // Vuelve la red: llega a la nube y a otro equipo.
        red.down = false
        caja.sendOutbox { oid, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = oid).first to "" }
        assertEquals(setOf(queso, longaniza), cloud.db.scaleSentQueries.all().executeAsList().map { it.productId }.toSet())
        assertEquals("00002", cloud.productById(longaniza)!!.scaleCode)
        val d2 = dir("bascula-caja2")
        Repository(ServerLikePlatform(d2)).apply { metaPut("role", "cloud"); close() }
        val caja2 = Repository(ServerLikePlatform(d2))
        pull(cloud, caja2)
        val sent2 = caja2.db.scaleSentQueries.all().executeAsList().associateBy { it.productId }
        assertEquals(25_000, sent2[queso]!!.price)
        assertTrue(ScaleSend.rows(ps(caja2), sent2).all { it.status == ScaleSend.Status.SAME })
        caja.close(); caja2.close(); cloud.close()
    }
}
