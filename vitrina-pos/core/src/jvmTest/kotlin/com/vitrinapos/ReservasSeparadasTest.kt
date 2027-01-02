package com.vitrinapos

import com.vitrinapos.data.BookingConf
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.EditMerge
import com.vitrinapos.data.Op
import com.vitrinapos.data.PooledSqliteDriver
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashPrices
import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_BOOKING_SPLIT
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reservas en línea separadas: el lavadero y masajes tienen cada uno su página (enlace, nombre, color, horario y reglas),
 * los ajustes de antes se reparten a los dos sin escribir nada, y en masajes solo se reservan los servicios marcados
 * "Se reserva en Masajes" (nunca un lavado ni un trabajo del taller).
 */
class ReservasSeparadasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String, carwash: Boolean, spa: Boolean): Repository {
        val r = Repository(ServerLikePlatform(dir(name)))
        r.saveSettings(r.currentSettings().copy(businessName = "Bladitech", modCarwash = carwash, modSpa = spa).copy(
            bookingOn = true, bookingSlug = "bladitech", bookingDays = "1,2,3,4,5,6,7", bookingOpen = "08:00", bookingClose = "18:00",
            bookingStep = 30, bookingMinHours = 0, bookingMaxDays = 30, bookingConfirm = true, bookingHidden = "", payDepositPct = 25, payDepositMin = 10_000, payCancelHours = 12,
        ))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        return r
    }

    private fun service(name: String, price: Long = 150_000, bookSpa: Boolean? = null, wash: WashPrices? = null) =
        ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false, null, "", isService = true, washPrices = wash, bookSpa = bookSpa)

    @Test
    fun losAjustesDeAntesSeRepartenALasDosPaginas() = runBlocking<Unit> {
        val r = repo("rs-reparte", carwash = true, spa = true)
        val s = r.currentSettings()
        val wash = Bookings.conf(s, BookingKind.WASH)
        val spa = Bookings.conf(s, BookingKind.SPA)
        // El enlace de antes se queda con el lavadero; masajes recibe el suyo.
        assertEquals("bladitech", wash.slug)
        assertEquals("bladitech-spa", spa.slug)
        for (c in listOf(wash, spa)) {
            assertTrue(c.on); assertTrue(c.confirm)
            assertEquals("1,2,3,4,5,6,7", c.days); assertEquals(30, c.maxDays); assertEquals(30, c.step); assertEquals(0, c.minHours)
            assertEquals(25, c.depositPct); assertEquals(10_000, c.depositMin); assertEquals(12, c.cancelHours)
        }
        assertEquals("azul", wash.color); assertEquals("rosa", spa.color)
        // Siempre igual (no se escribe nada) y se lee lo mismo después de guardarlo.
        assertEquals(wash, Bookings.conf(r.currentSettings(), BookingKind.WASH))
        assertEquals(spa, Bookings.parse(Bookings.encode(spa)))
        assertTrue(s.bookingWash.isBlank() && s.bookingSpa.isBlank())
        assertEquals(BookingKind.WASH, Bookings.kindOfSlug(s, "bladitech"))
        assertEquals(BookingKind.SPA, Bookings.kindOfSlug(s, "bladitech-spa"))
        assertNull(Bookings.kindOfSlug(s, "otro"))

        // Solo masajes: el enlace de antes es de masajes; el lavadero (apagado) recibiría "-lavado".
        val m = repo("rs-solo-spa", carwash = false, spa = true).currentSettings()
        assertEquals("bladitech", Bookings.conf(m, BookingKind.SPA).slug)
        assertEquals("bladitech-lavado", Bookings.conf(m, BookingKind.WASH).slug)
        assertEquals(BookingKind.SPA, Bookings.kindOfSlug(m, "bladitech"))
        assertNull(Bookings.kindOfSlug(m, "bladitech-lavado"))

        // Guardada una página, la otra no cambia.
        r.saveSettings(r.currentSettings().copy(bookingSpa = Bookings.encode(spa.copy(name = "Bladi Spa", open = "10:00", close = "20:00", days = "2,3,4,5,6,7", confirm = false))))
        val after = r.currentSettings()
        assertEquals("Bladi Spa", Bookings.pageName(after, BookingKind.SPA))
        assertEquals("Bladitech", Bookings.pageName(after, BookingKind.WASH))
        assertEquals(10 * 60 to 20 * 60, Bookings.hours(after, BookingKind.SPA))
        assertEquals(8 * 60 to 18 * 60, Bookings.hours(after, BookingKind.WASH))
        assertTrue(Bookings.conf(after, BookingKind.WASH).confirm)
    }

    /** La TV, el seguimiento del ticket y el carnet del socio usan el enlace de la página del lavadero (no el del negocio). */
    @Test
    fun lasCosasDelLavaderoUsanSuEnlace() = runBlocking<Unit> {
        val r = repo("rs-enlace-lavado", carwash = true, spa = true)
        // Sin guardar la página: es el enlace de siempre.
        assertEquals("bladitech", Bookings.washSlug(r.currentSettings()))
        // La página del lavadero con otro enlace: ese; el del negocio queda igual (los ya impresos siguen sirviendo en la nube).
        val wash = Bookings.conf(r.currentSettings(), BookingKind.WASH)
        r.saveSettings(r.currentSettings().copy(bookingWash = Bookings.encode(wash.copy(slug = "bladi-car-wash"))))
        assertEquals("bladi-car-wash", Bookings.washSlug(r.currentSettings()))
        assertEquals("bladitech", r.currentSettings().bookingSlug)
        // La página guardada sin enlace: el del negocio.
        r.saveSettings(r.currentSettings().copy(bookingWash = Bookings.encode(wash.copy(slug = ""))))
        assertEquals("bladitech", Bookings.washSlug(r.currentSettings()))
        // Sin lavadero no hay enlace del lavadero: queda el del negocio (nunca el "-lavado" que no está anotado).
        assertEquals("bladitech", Bookings.washSlug(repo("rs-enlace-spa", carwash = false, spa = true).currentSettings()))
    }

    @Test
    fun enMasajesSoloLoMarcado() = runBlocking<Unit> {
        val r = repo("rs-marcado", carwash = true, spa = true)
        val kia = r.saveProduct(service("Lavado de KIA K5"))
        val camaras = r.saveProduct(service("Revisión Sistema de Cámaras"))
        val masaje = r.saveProduct(service("Masaje relajante", bookSpa = true))
        val lavado = r.saveProduct(service("Lavado completo", wash = WashPrices(mapOf("CARRO" to 50_000L), minutes = 40)))
        // Un lavado nunca se marca como masaje, aunque lo intenten.
        r.saveProduct(r.productById(lavado)!!.let { EditMerge.productNow(it, 18.0) }.copy(bookSpa = true))

        assertEquals(listOf(masaje), r.bookableServices(BookingKind.SPA).map { it.id })
        assertEquals(listOf(masaje), r.bookableServices(BookingKind.SPA, web = false).map { it.id })
        assertEquals(listOf(lavado), r.bookableServices(BookingKind.WASH).map { it.id })
        assertFalse(kia in r.bookableServices(BookingKind.SPA).map { it.id } || camaras in r.bookableServices(BookingKind.SPA).map { it.id })

        // Marcar y desmarcar desde "¿Qué se reserva aquí?".
        r.setBookSpa(camaras, true)
        assertEquals(setOf(masaje, camaras), r.bookableServices(BookingKind.SPA).map { it.id }.toSet())
        r.setBookSpa(camaras, false)
        assertEquals(listOf(masaje), r.bookableServices(BookingKind.SPA).map { it.id })

        // Pistas de la lista.
        assertEquals("es del lavadero", Bookings.notSpaHint("Lavado de KIA K5", "", ""))
        assertEquals("es del taller", Bookings.notSpaHint("Revisión Sistema de Cámaras", "", ""))
        assertEquals("", Bookings.notSpaHint("Consulta", "", ""))

        // Cada página esconde lo suyo: esconder en el lavadero no toca masajes.
        r.saveSettings(r.currentSettings().copy(bookingWash = Bookings.encode(Bookings.conf(r.currentSettings(), BookingKind.WASH).copy(hidden = "$lavado,$masaje"))))
        assertTrue(r.bookableServices(BookingKind.WASH).isEmpty())
        assertEquals(listOf(masaje), r.bookableServices(BookingKind.SPA).map { it.id })
        assertEquals(listOf(lavado), r.bookableServices(BookingKind.WASH, web = false).map { it.id })
    }

    @Test
    fun cadaPaginaConSusReglas() = runBlocking<Unit> {
        val r = repo("rs-reglas", carwash = true, spa = true)
        val masaje = r.saveProduct(service("Masaje relajante 60 min", bookSpa = true))
        val lavado = r.saveProduct(service("Lavado completo", wash = WashPrices(mapOf("CARRO" to 50_000L), minutes = 40)))
        val s = r.currentSettings()
        // Masajes apagada (el lavadero sigue): por internet no entra un masaje, pero sí un lavado.
        r.saveSettings(s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(on = false)),
            bookingWash = Bookings.encode(Bookings.conf(s, BookingKind.WASH).copy(confirm = false))))
        val at = Time.addDays(Time.startOfDay(), 1) + 10 * 3_600_000L
        val e = assertFailsWith<RuleException> { r.applyLocal(Op.CreateBooking(BookingKind.SPA, at, listOf(masaje), "Ana Pérez", "8095550101")) }
        assertTrue("no está recibiendo" in e.message!!)
        val id = r.applyLocal(Op.CreateBooking(BookingKind.WASH, at, listOf(lavado), "Juan Pérez", "8095550102", "CARRO")).toString().trim('"').toLong()
        // El lavadero ya no confirma a mano (masajes sí): entra confirmada.
        assertEquals(BookingStatus.CONFIRMED, r.bookingById(id)!!.status)
        // Una hora fuera del horario de su página no entra.
        r.saveSettings(r.currentSettings().copy(bookingSpa = Bookings.encode(Bookings.conf(r.currentSettings(), BookingKind.SPA).copy(on = true, open = "14:00", close = "20:00"))))
        assertFailsWith<RuleException> { r.applyLocal(Op.CreateBooking(BookingKind.SPA, at, listOf(masaje), "Ana Pérez", "8095550101")) }
        val spaId = r.applyLocal(Op.CreateBooking(BookingKind.SPA, at + 5 * 3_600_000L, listOf(masaje), "Ana Pérez", "8095550101")).toString().trim('"').toLong()
        assertEquals(BookingStatus.NEW, r.bookingById(spaId)!!.status)
        // En el mostrador también: solo lo marcado.
        val kia = r.saveProduct(service("Lavado de KIA K5"))
        assertFailsWith<RuleException> {
            r.applyLocal(Op.CreateBooking(BookingKind.SPA, at + 6 * 3_600_000L, listOf(kia), "Rosa", "8095550103", source = BookingSource.COUNTER))
        }
    }

    @Test
    fun dosEquiposCambianElMismoServicio() = runBlocking<Unit> {
        val r = repo("rs-merge", carwash = false, spa = true)
        val id = r.saveProduct(service("Masaje descontracturante"))
        val was = EditMerge.productNow(r.productById(id)!!, 18.0)
        // Otro equipo marca "Se reserva en Masajes"; este cambia solo el precio con la ficha que abrió antes: no se pierde la marca.
        r.setBookSpa(id, true)
        r.saveProduct(was.copy(price = 220_000, bookSpa = null), was)
        val p = r.productById(id)!!
        assertEquals(220_000, p.price)
        assertEquals(1L, p.bookSpa)
        // Lo que se ve al abrir la ficha trae la marca.
        assertEquals(true, EditMerge.productNow(p, 18.0).bookSpa)
        val (merged, clashes) = EditMerge.product(was.copy(bookSpa = false), was.copy(bookSpa = true), EditMerge.productNow(p, 18.0))
        assertEquals(false, merged.bookSpa)
        assertTrue(clashes.isEmpty())
    }

    @Test
    fun unPrincipalDeAntesNoLoRecibe() {
        assertEquals(43, NET_LEVEL_BOOKING_SPLIT); assertTrue(NET_LEVEL >= NET_LEVEL_BOOKING_SPLIT)
        assertTrue(Bookings.needsSplitPrincipal(Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(BookingConf())))))
        assertTrue(Bookings.needsSplitPrincipal(Op.SaveProduct(service("Masaje").copy(bookSpa = true), "Ana")))
        assertFalse(Bookings.needsSplitPrincipal(Op.SaveProduct(service("Masaje"), "Ana")))
        // La ficha manda lo que se veía: sin cambiarla, no hace falta un principal nuevo.
        val seen = service("Masaje").copy(id = 1, bookSpa = false)
        assertFalse(Bookings.needsSplitPrincipal(Op.SaveProduct(seen.copy(price = 9_000), "Ana", seen)))
        assertTrue(Bookings.needsSplitPrincipal(Op.SaveProduct(seen.copy(bookSpa = true), "Ana", seen)))
        assertFalse(Bookings.needsSplitPrincipal(Op.SaveSettings(mapOf("bookingOn" to "true"))))
    }

    @Test
    fun laActualizacionMarcaSoloLosMasajes() {
        val props = Properties().apply { put("journal_mode", "WAL"); put("busy_timeout", "8000") }
        val f: File = Files.createTempDirectory("migra-spa").resolve("t.db").toFile()
        val url = "jdbc:sqlite:${f.path}"
        fun sql(vararg st: String) = DriverManager.getConnection(url).use { c -> c.createStatement().use { s -> st.forEach { s.execute(it) } } }
        PooledSqliteDriver.open(url, props, VitrinaDb.Schema).close()
        // Como una base de antes del paso 91 (sin bookSpa), con masajes encendido.
        sql("ALTER TABLE product DROP COLUMN bookSpa", "PRAGMA user_version = 91",
            "INSERT INTO setting(key, content) VALUES ('modSpa', 'true')",
            "INSERT INTO category(name) VALUES ('Tratamientos')")
        val cat = DriverManager.getConnection(url).use { c -> c.createStatement().use { s -> s.executeQuery("SELECT id FROM category").use { it.next(); it.getLong(1) } } }
        fun p(name: String, extra: String = "", category: Long? = null) =
            "INSERT INTO product(name, isService, washPrices, sessions, membership, categoryId, createdAt, updatedAt) VALUES ('$name', 1, '$extra', 0, 0, ${category ?: "NULL"}, 0, 0)"
        sql(p("Masaje relajante"), p("Lavado de KIA K5"), p("Revisión Sistema de Cámaras"), p("LIMPIEZA FACIAL"), p("Exfoliación corporal"),
            p("Piedras calientes"), p("Hidratación", category = cat), p("Lavado y masaje de motor", "{\"prices\":{}}"), p("Espalda y cuello"),
            "INSERT INTO product(name, isService, washPrices, sessions, membership, createdAt, updatedAt) VALUES ('Paquete 5 masajes', 1, '', 5, 0, 0, 0)")
        PooledSqliteDriver.open(url, props, VitrinaDb.Schema).close()
        val marked = DriverManager.getConnection(url).use { c -> c.createStatement().use { s ->
            s.executeQuery("SELECT name FROM product WHERE bookSpa = 1 ORDER BY name").use { r -> buildList { while (r.next()) add(r.getString(1)) } } } }
        assertEquals(listOf("Exfoliación corporal", "Hidratación", "LIMPIEZA FACIAL", "Masaje relajante", "Piedras calientes"), marked)
        // La misma regla que usa la app.
        assertTrue(Bookings.looksSpa("Masaje relajante", "", "", 0, 0))
        assertFalse(Bookings.looksSpa("Lavado de KIA K5", "", "", 0, 0))
        assertFalse(Bookings.looksSpa("Revisión Sistema de Cámaras", "", "", 0, 0))
        assertFalse(Bookings.looksSpa("Masaje de motor", "", "{}", 0, 0))
        assertFalse(Bookings.looksSpa("Paquete 5 masajes", "", "", 5, 0))
        assertTrue(Bookings.looksSpa("Hidratación", "Tratamientos", "", 0, 0))

        // Un negocio sin masajes no se toca.
        val g: File = Files.createTempDirectory("migra-sin-spa").resolve("t.db").toFile()
        val url2 = "jdbc:sqlite:${g.path}"
        PooledSqliteDriver.open(url2, props, VitrinaDb.Schema).close()
        DriverManager.getConnection(url2).use { c -> c.createStatement().use { s ->
            s.execute("ALTER TABLE product DROP COLUMN bookSpa"); s.execute("PRAGMA user_version = 91")
            s.execute("INSERT INTO product(name, isService, createdAt, updatedAt) VALUES ('Masaje relajante', 1, 0, 0)")
        } }
        PooledSqliteDriver.open(url2, props, VitrinaDb.Schema).close()
        val n = DriverManager.getConnection(url2).use { c -> c.createStatement().use { s -> s.executeQuery("SELECT count(*) FROM product WHERE bookSpa = 1").use { it.next(); it.getInt(1) } } }
        assertEquals(0, n)
    }

    // ---------- Protección, Google Maps y depósito de cada página ----------

    @Test
    fun proteccionYMapsDeCadaPagina() = runBlocking<Unit> {
        val r = repo("rs-proteccion", carwash = true, spa = true)
        r.saveSettings(r.currentSettings().copy(bookingPerPhone = 3, bookingMapsUrl = "https://maps.app.goo.gl/local-1"))
        val s = r.currentSettings()
        // Sin guardar nada (al actualizar): las dos páginas salen con lo del negocio.
        for (k in BookingKind.all) {
            assertEquals(0, Bookings.conf(s, k).perPhone); assertNull(Bookings.conf(s, k).mapsUrl)
            assertEquals(3, Bookings.perPhone(s, k)); assertEquals("https://maps.app.goo.gl/local-1", Bookings.mapsUrl(s, k))
        }
        // Masajes con su enlace y su máximo; el lavadero con el enlace borrado (ya no muestra "Cómo llegar").
        r.saveSettings(s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(perPhone = 1, mapsUrl = " https://maps.app.goo.gl/spa-local-2 ")),
            bookingWash = Bookings.encode(Bookings.conf(s, BookingKind.WASH).copy(mapsUrl = ""))))
        val n = r.currentSettings()
        assertEquals(1, Bookings.perPhone(n, BookingKind.SPA)); assertEquals("https://maps.app.goo.gl/spa-local-2", Bookings.mapsUrl(n, BookingKind.SPA))
        assertEquals(3, Bookings.perPhone(n, BookingKind.WASH)); assertEquals("", Bookings.mapsUrl(n, BookingKind.WASH))
        // Lo del negocio no cambió.
        assertEquals(3, n.bookingPerPhone); assertEquals("https://maps.app.goo.gl/local-1", n.bookingMapsUrl)
    }

    @Test
    fun bookingConfViejoYNuevo() {
        // Lo que guardó la 1.111.1 (sin Protección ni Google Maps): se lee con lo del negocio.
        val old = """{"on":true,"slug":"bladitech-spa","name":"Bladi Spa","color":"rosa","days":"2,3","open":"10:00","close":"20:00","confirm":false,""" +
            """"maxDays":14,"step":30,"minHours":1,"hidden":"","deposit":true,"depositPct":30,"depositMin":50000,"cancelHours":12}"""
        val c = Bookings.parse(old)!!
        assertEquals("Bladi Spa", c.name); assertEquals(0, c.perPhone); assertNull(c.mapsUrl)
        // Lo nuevo siempre lleva los dos campos (también el enlace "del negocio", null), y algo que no se conoce se ignora.
        val enc = Bookings.encode(c)
        assertTrue("\"perPhone\":0" in enc && "\"mapsUrl\":null" in enc, enc)
        assertEquals(c, Bookings.parse(enc.dropLast(1) + ""","algoDelFuturo":7}"""))
        assertEquals("", Bookings.parse(Bookings.encode(c.copy(mapsUrl = "")))!!.mapsUrl)
        assertEquals(10, Bookings.parse(Bookings.encode(c.copy(perPhone = 40)))!!.perPhone)
    }

    @Test
    fun unEquipoDeAntesNoBorraLoNuevo() = runBlocking<Unit> {
        val r = repo("rs-viejo", carwash = true, spa = true)
        val s = r.currentSettings()
        r.saveSettings(s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(perPhone = 4, mapsUrl = ""))))
        // Un equipo de la 1.111.1 cambia el nombre de la página: manda su JSON sin perPhone ni mapsUrl.
        val viejo = Bookings.encode(Bookings.conf(r.currentSettings(), BookingKind.SPA).copy(name = "Spa Nuevo"))
            .replace(Regex(",\"perPhone\":\\d+"), "").replace(Regex(",\"mapsUrl\":(null|\"[^\"]*\")"), "")
        assertFalse("perPhone" in viejo || "mapsUrl" in viejo, viejo)
        r.applyLocal(Op.SaveSettings(mapOf("bookingSpa" to viejo)))
        val spa = Bookings.conf(r.currentSettings(), BookingKind.SPA)
        assertEquals("Spa Nuevo", spa.name); assertEquals(4, spa.perPhone); assertEquals("", spa.mapsUrl)
        // Uno nuevo que manda los campos sí los cambia (también "del negocio", null).
        r.applyLocal(Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(spa.copy(perPhone = 0, mapsUrl = null)))))
        Bookings.conf(r.currentSettings(), BookingKind.SPA).let { assertEquals(0, it.perPhone); assertNull(it.mapsUrl) }
        // Sin nada guardado antes, llega igual.
        assertEquals(viejo, Bookings.keepNewFields("", viejo))
    }

    @Test
    fun elLimitePorTelefonoEsDeCadaPagina() = runBlocking<Unit> {
        val r = repo("rs-telefono", carwash = true, spa = true)
        val masaje = r.saveProduct(service("Masaje relajante 60 min", bookSpa = true))
        val lavado = r.saveProduct(service("Lavado completo", wash = WashPrices(mapOf("CARRO" to 50_000L), minutes = 40)))
        val s = r.currentSettings().copy(bookingPerPhone = 2)
        r.saveSettings(s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(perPhone = 1, deposit = false)),
            bookingWash = Bookings.encode(Bookings.conf(s, BookingKind.WASH).copy(deposit = false))))
        val at = Time.addDays(Time.startOfDay(), 1) + 9 * 3_600_000L
        fun wash(h: Int) = r.applyLocal(Op.CreateBooking(BookingKind.WASH, at + h * 3_600_000L, listOf(lavado), "Juan Pérez", "8095550102", "CARRO"))
        fun spa(h: Int) = r.applyLocal(Op.CreateBooking(BookingKind.SPA, at + h * 3_600_000L, listOf(masaje), "Juan Pérez", "8095550102"))
        // El lavadero (2, del negocio) y masajes (1, el suyo) cuentan aparte: las reservas de una no le quitan lugar a la otra.
        wash(0); wash(1); spa(2)
        assertTrue("Ya tienes 2 reservas" in assertFailsWith<RuleException> { wash(3) }.message!!)
        assertTrue("Ya tienes 1 reserva ese día" in assertFailsWith<RuleException> { spa(4) }.message!!)
    }

    @Test
    fun elDepositoDeUnaPaginaDesdeCobros() = runBlocking<Unit> {
        val r = repo("rs-deposito", carwash = true, spa = true)
        val s = r.currentSettings()
        // Negocio que nunca guardó las páginas: las dos sacan el depósito de Cobros en línea (25 %, RD$100, 12 h).
        assertTrue(s.bookingWash.isBlank() && s.bookingSpa.isBlank())
        // "Cambiar" en masajes (que tenía el depósito apagado): solo masajes cambia, y se enciende.
        r.saveSettings(s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(deposit = false))))
        r.updateSettings { Bookings.depositForPage(it, BookingKind.SPA, 30, 50_000, 24) }
        val n = r.currentSettings()
        Bookings.conf(n, BookingKind.SPA).let { assertTrue(it.deposit); assertEquals(30, it.depositPct); assertEquals(50_000, it.depositMin); assertEquals(24, it.cancelHours) }
        Bookings.conf(n, BookingKind.WASH).let { assertEquals(25, it.depositPct); assertEquals(10_000, it.depositMin); assertEquals(12, it.cancelHours) }
        // Lo de todo no cambió; el lavadero quedó guardado como se veía (su enlace de siempre).
        assertEquals(25, n.payDepositPct); assertEquals(10_000, n.payDepositMin); assertEquals(12, n.payCancelHours)
        assertTrue(n.bookingWash.isNotBlank()); assertEquals("bladitech", Bookings.conf(n, BookingKind.WASH).slug)
        // Ahora el lavadero: masajes no se toca.
        r.updateSettings { Bookings.depositForPage(it, BookingKind.WASH, 20, 20_000, 24) }
        val m = r.currentSettings()
        assertEquals(20, Bookings.conf(m, BookingKind.WASH).depositPct); assertEquals(30, Bookings.conf(m, BookingKind.SPA).depositPct)
    }
}
