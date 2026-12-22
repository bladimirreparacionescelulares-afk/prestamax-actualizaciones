package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.Seasons
import com.vitrinapos.data.SeasonsResponse
import com.vitrinapos.net.ErrorBody
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Temporadas: el panel las programa, no deja dos en las mismas fechas y la página pública da solo las puestas y las que vienen. */
class TemporadasTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)
    private val json = Json(Op.json) { explicitNulls = false }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("temporadas").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = adminToken): HttpResponse =
        post(path) { contentType(ContentType.Application.Json); setBody(body); token?.let { header("Authorization", "Bearer $it") } }

    private val today get() = Seasons.today()
    private fun day(n: Int) = today.plus(n, DateTimeUnit.DAY).toString()

    @Test
    fun elPanelProgramaCambiaYQuita() = testApplication {
        val c = api()
        // Sin la clave del panel no se ve nada.
        assertEquals(HttpStatusCode.Unauthorized, c.get("/admin/v1/temporadas").status)
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/admin/v1/temporadas", SeasonSave("navidad", day(0), day(5)), token = "otra").status)

        val empty: SeasonsAdmin = c.get("/admin/v1/temporadas") { header("Authorization", "Bearer $adminToken") }.body()
        assertNull(empty.active)
        assertEquals(8, empty.templates.size)
        assertEquals(8, empty.suggestions.size)

        // Programa Navidad desde hoy: queda "ahora", con los días que faltan para que se quite sola.
        val r1 = c.postJson("/admin/v1/temporadas", SeasonSave("navidad", day(0), day(15), "¡Felices fiestas!"))
        assertEquals(HttpStatusCode.OK, r1.status, r1.body<String>())
        val a1: SeasonsAdmin = r1.body()
        val active = assertNotNull(a1.active)
        assertEquals("navidad", active.template); assertEquals(15, active.daysLeft); assertEquals("#C62828", active.info.frame)
        assertTrue(a1.suggestions.none { Temporadas.overlaps(LocalDate.parse(it.startsOn), LocalDate.parse(it.endsOn), today, today.plus(15, DateTimeUnit.DAY)) })

        // Otra que se cruza: no se guarda y dice con cuál choca.
        val clash = c.postJson("/admin/v1/temporadas", SeasonSave("nuevo", day(10), day(20)))
        assertEquals(HttpStatusCode.Conflict, clash.status)
        assertContains(clash.body<ErrorBody>().error, "Ya hay una temporada en esas fechas: Navidad")

        // Una programada después, solo para Vitrina Pedidos.
        val a2: SeasonsAdmin = c.postJson("/admin/v1/temporadas", SeasonSave("madres", day(30), day(36), pos = false)).body()
        val madres = a2.scheduled.single()
        assertEquals("programada", madres.state); assertFalse(madres.pos); assertTrue(madres.pedidos)

        // Cambiarla a fechas que chocan con Navidad: no; a otras: sí (puede chocar consigo misma).
        assertEquals(HttpStatusCode.Conflict, c.postJson("/admin/v1/temporadas/${madres.id}", SeasonSave("madres", day(14), day(20))).status)
        val a3: SeasonsAdmin = c.postJson("/admin/v1/temporadas/${madres.id}", SeasonSave("madres", day(31), day(37), "¡Feliz día, mamá!", pos = true)).body()
        assertEquals(day(37), a3.scheduled.single().endsOn)
        assertEquals("¡Feliz día, mamá!", a3.scheduled.single().info.message)

        // Reglas: fechas al revés, ya pasadas, sin "dónde se ve", mensaje largo, la mía sin adorno.
        suspend fun refused(body: SeasonSave, text: String) {
            val r = c.postJson("/admin/v1/temporadas", body)
            assertTrue(r.status == HttpStatusCode.BadRequest || r.status == HttpStatusCode.Conflict, "${r.status} para $body")
            assertContains(r.body<ErrorBody>().error, text)
        }
        refused(SeasonSave("padres", day(60), day(55)), "día de fin")
        refused(SeasonSave("padres", day(-10), day(-3)), "ya pasaron")
        refused(SeasonSave("padres", day(60), day(66), pos = false, pedidos = false), "dónde se ve")
        refused(SeasonSave("padres", day(60), day(66), "x".repeat(61)), "60 letras")
        refused(SeasonSave("mia", day(60), day(66), color1 = "#123456"), "adorno")
        refused(SeasonSave("nada", day(60), day(66)), "plantilla")
        refused(SeasonSave("padres", day(60), day(200)), "4 meses")

        // "Quitar ya": Navidad deja de estar puesta en el momento.
        val a4: SeasonsAdmin = c.postJson("/admin/v1/temporadas/${active.id}/quitar", "").body()
        assertNull(a4.active)
        val pub: SeasonsResponse = c.get("/v1/temporadas").body()
        assertEquals(listOf("madres"), pub.seasons.map { it.template })
        assertTrue(server.control.adminActivity(10).any { it.first == "Quitó una temporada" })
    }

    @Test
    fun laPaginaPublicaSoloDaLasPuestasYLasQueVienen() = testApplication {
        val c = api()
        val t = server.temporadas
        t.save(null, SeasonSave("navidad", day(0), day(3)))
        t.save(null, SeasonSave("santa", day(40), day(47)))
        // Más allá de 60 días no se manda todavía.
        t.save(null, SeasonSave("padres", day(90), day(96)))
        val r = c.get("/v1/temporadas")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("public, max-age=600", r.headers["Cache-Control"])
        val tag = assertNotNull(r.headers["ETag"])
        val body: SeasonsResponse = r.body()
        assertEquals(listOf("navidad", "santa"), body.seasons.map { it.template })
        val nav = body.seasons.first()
        assertEquals(Seasons.startMillis(today), nav.start)
        assertEquals(Seasons.endMillis(today.plus(3, DateTimeUnit.DAY)), nav.end)
        assertTrue(Seasons.isActive(nav))
        // La misma respuesta: 304 sin cuerpo.
        assertEquals(HttpStatusCode.NotModified, c.get("/v1/temporadas") { header("If-None-Match", tag) }.status)
        // Al terminar el día de fin (hora de RD) se quita sola, aunque nadie la quite.
        val after = Seasons.endMillis(today.plus(3, DateTimeUnit.DAY))
        assertEquals(listOf("santa"), t.publicList(after).seasons.map { it.template })
        assertEquals(listOf("navidad", "santa"), t.publicList(after - 1).seasons.map { it.template })
        assertNull(Seasons.activeForPos(t.publicList(after).seasons, after))
    }

    @Test
    fun laMiaConSuImagen() = testApplication {
        val c = api()
        // Una imagen que no es PNG, o muy pesada: no.
        assertContains(assertFailsWith<IllegalArgumentException> { Temporadas.decodePng(Base64.getEncoder().encodeToString("hola".toByteArray())) }.message!!, "PNG")
        val png = javaClass.getResourceAsStream("/panel/icon-192.png")?.readBytes() ?: error("falta el ícono")
        val big = png + ByteArray(Seasons.IMAGE_MAX)
        assertContains(assertFailsWith<IllegalArgumentException> { Temporadas.decodePng(Base64.getEncoder().encodeToString(big)) }.message!!, "300 KB")

        val a: SeasonsAdmin = c.postJson("/admin/v1/temporadas", SeasonSave("mia", day(1), day(3), "¡10 años contigo!", color1 = "#FFE9A8", name = "Aniversario",
            image = "data:image/png;base64," + Base64.getEncoder().encodeToString(png))).body()
        val s = a.scheduled.single()
        assertTrue(s.hasImage); assertEquals("Aniversario", s.info.name); assertEquals("image", s.info.corner)
        assertTrue(Seasons.contrastWithWhite(s.info.talon1) >= 3.0, "un color claro se oscurece para que se lea")
        val img = c.get(s.info.image)
        assertEquals(HttpStatusCode.OK, img.status)
        assertEquals("image/png", img.headers["Content-Type"])
        assertTrue(img.readRawBytes().contentEquals(png))
        // Cambiar el mensaje deja la imagen; quitarla y poner un emoji, también se puede.
        val a2: SeasonsAdmin = c.postJson("/admin/v1/temporadas/${s.id}", SeasonSave("mia", day(1), day(3), "Gracias", color1 = "#FFE9A8", name = "Aniversario")).body()
        assertEquals(s.info.image, a2.scheduled.single().info.image)
        val a3: SeasonsAdmin = c.postJson("/admin/v1/temporadas/${s.id}", SeasonSave("mia", day(1), day(3), color1 = "#FFE9A8", emoji = "🎂", removeImage = true)).body()
        assertFalse(a3.scheduled.single().hasImage); assertEquals("emoji", a3.scheduled.single().info.corner)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/temporadas/${s.id}/imagen").status)
    }
    /**
     * Vitrina Pedidos: la página pide /v1/temporadas y sin temporada (o con una que no es para Vitrina Pedidos) no sale
     * ningún adorno; con Navidad puesta se viste Inicio, y al llegar la hora de fin se quita sola con la página abierta.
     * La parte del navegador corre con Chromium y Playwright (si no están en el equipo, solo se revisa la página).
     */
    @Test
    fun vitrinaPedidosSeVisteYSeQuitaSola() {
        val js = javaClass.getResourceAsStream("/tienda/app.js")!!.readBytes().decodeToString()
        assertContains(js, "call('GET', '/v1/temporadas')")
        assertContains(js, "s.pedidos")
        val env = mapOf("NODE_PATH" to (System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"),
            "PLAYWRIGHT_BROWSERS_PATH" to (System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"))
        fun node(vararg args: String): Pair<Int, String> {
            val pb = ProcessBuilder(listOf("node") + args).redirectErrorStream(true)
            pb.environment().putAll(env)
            val pr = runCatching { pb.start() }.getOrElse { return -1 to (it.message ?: "") }
            val out = pr.inputStream.bufferedReader().readText()
            pr.waitFor()
            return pr.exitValue() to out
        }
        if (node("-e", "require('playwright')").first != 0) { println("Sin Playwright: no se revisa en el navegador"); return }
        val port = java.net.ServerSocket(0).use { it.localPort }
        val engine = io.ktor.server.engine.embeddedServer(io.ktor.server.netty.Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val script = Files.createTempFile("temporadas-pedidos", ".cjs").toFile()
        try {
            script.writeText("""
                const { chromium } = require('playwright');
                (async () => {
                  const [base, mode, tpl] = process.argv.slice(2);
                  const b = await chromium.launch();
                  const fails = [];
                  const check = (ok, msg) => { if (!ok) fails.push(msg); };
                  const open = async (mock) => {
                    const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, serviceWorkers: 'block', locale: 'es-DO' });
                    await ctx.addInitScript(() => localStorage.setItem('vp:noinstall', 'true'));
                    const p = await ctx.newPage();
                    const asked = [];
                    p.on('request', r => { if (new URL(r.url()).pathname === '/v1/temporadas') asked.push(r.url()); });
                    p.on('pageerror', e => fails.push('error de la página: ' + e.message));
                    if (mock) await p.route('**/v1/temporadas', r => r.fulfill({ contentType: 'application/json', body: JSON.stringify(mock()) }));
                    await p.goto(base + '/pedidos'); await p.waitForTimeout(1200);
                    return { p, asked };
                  };
                  const dressed = (p) => p.evaluate(() => ({ n: document.querySelectorAll('.ssn,.ssnd').length, on: document.body.classList.contains('temporada'),
                    hello: (document.querySelector('.hello') || {}).textContent || '' }));
                  const t = JSON.parse(tpl);
                  if (mode === 'ninguna') {
                    let { p, asked } = await open(null);
                    check(asked.length >= 1, 'la página no pidió /v1/temporadas');
                    let d = await dressed(p);
                    check(d.n === 0 && !d.on, 'sin temporada no debe haber adornos: ' + JSON.stringify(d));
                    // Puesta, pero solo para la caja: tampoco.
                    ({ p } = await open(() => ({ now: Date.now(), seasons: [Object.assign({}, t, { pedidos: false, start: Date.now() - 60000, end: Date.now() + 3600000 })] })));
                    d = await dressed(p);
                    check(d.n === 0 && !d.on, 'una temporada solo para la caja no viste Vitrina Pedidos: ' + JSON.stringify(d));
                    // Para Vitrina Pedidos pero todavía no empieza: tampoco.
                    ({ p } = await open(() => ({ now: Date.now(), seasons: [Object.assign({}, t, { start: Date.now() + 3600000, end: Date.now() + 7200000 })] })));
                    d = await dressed(p);
                    check(d.n === 0 && !d.on, 'una temporada que no ha empezado no viste nada: ' + JSON.stringify(d));
                  } else {
                    // La de verdad (Navidad puesta en la nube): Inicio se viste y saluda con el mensaje.
                    let { p } = await open(null);
                    let d = await dressed(p);
                    check(d.n > 0 && d.on, 'con Navidad puesta, Inicio se viste: ' + JSON.stringify(d));
                    check(d.hello.indexOf('Felices fiestas') >= 0, 'el saludo lleva el mensaje: ' + d.hello);
                    // Termina en 2.5 segundos: con la página abierta se quita sola y el saludo vuelve a ser el de siempre.
                    const end = Date.now() + 2500;
                    ({ p } = await open(() => ({ now: Date.now(), seasons: [Object.assign({}, t, { start: Date.now() - 60000, end: end })] })));
                    d = await dressed(p);
                    check(d.n > 0 && d.on, 'puesta hasta dentro de un momento: se ve: ' + JSON.stringify(d));
                    await p.waitForTimeout(Math.max(0, end - Date.now()) + 1200);
                    d = await dressed(p);
                    check(d.n === 0 && !d.on && d.hello.indexOf('Felices fiestas') < 0, 'al llegar la hora de fin se quita sola: ' + JSON.stringify(d));
                  }
                  await b.close();
                  console.log(fails.length ? 'FALLA: ' + fails.join(' | ') : 'OK');
                  process.exit(fails.length ? 1 : 0);
                })().catch(e => { console.error(e); process.exit(1); });
            """.trimIndent())
            val base = "http://127.0.0.1:$port"
            val tpl = json.encodeToString(com.vitrinapos.data.SeasonInfo.serializer(), Seasons.resolve(7, "navidad", today, today.plus(10, DateTimeUnit.DAY)))
            val (code1, out1) = node(script.path, base, "ninguna", tpl)
            assertEquals(0, code1, out1)
            server.temporadas.save(null, SeasonSave("navidad", day(0), day(10), pos = false))
            val (code2, out2) = node(script.path, base, "navidad", tpl)
            assertEquals(0, code2, out2)
        } finally {
            script.delete()
            engine.stop(200, 500)
        }
    }
}
