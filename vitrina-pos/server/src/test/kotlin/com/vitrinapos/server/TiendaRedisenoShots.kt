package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.DiscountInfo
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas reales del diseño nuevo de Vitrina Pedidos en Chromium (celular 412 px): Inicio con la oferta destacada, el
 * catálogo del negocio, la hoja de un producto, el carrito, confirmar, el seguimiento con la hora de llegada, Mis pedidos,
 * Mi cuenta y Buscar. Solo corre con PEDIDOSAPP_SHOTS_DIR (con PEDIDOSAPP_GUIA_DIR también saca las de la guía, a 1x).
 * Después, las temporadas: Inicio, el catálogo con "Ver carrito", el carrito y el seguimiento sin temporada, en Navidad y
 * en el Día de las Madres ("temporada-…"). Con PEDIDOSAPP_SOLO_TEMPORADA=1 saca solo esas.
 */
class TiendaRedisenoShots {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun capturas() {
        val dir = System.getenv("PEDIDOSAPP_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val guia = System.getenv("PEDIDOSAPP_GUIA_DIR")?.let(::File)?.also { it.mkdirs() }
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vsr_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val mail = LogMailer()
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mail)
        val port = 18101
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val http = HttpClient.newHttpClient()
        fun post(path: String, body: String, token: String? = null, ip: String = "10.7.0.1"): String {
            val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Content-Type", "application/json").header("X-Forwarded-For", ip)
            token?.let { b.header("Authorization", "Bearer $it") }
            val r = http.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
            check(r.statusCode() in 200..299) { "$path: ${r.statusCode()} ${r.body()}" }
            return r.body()
        }
        try {
            val allDay = List(7) { "00:00-24:00" }
            val loyalty = Loyalty.encode(Loyalty.Config(on = true, perAmount = 10_000, pointValue = 100, minRedeem = 200, expireMonths = 0))
            class P(val name: String, val price: Long, val unit: String = "und", val cat: String = "", val pct: Int = 0)
            fun business(email: String, name: String, type: String, slug: String, products: List<P>, c: ShopConfig, zones: List<DeliveryZone>,
                extra: Map<String, String> = emptyMap()): Pair<Repository, List<Long>> {
                val creds = runBlocking { server.signup(SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja 1", "Windows")) }!!
                val repo = server.tenants.repo(creds.businessId)
                val cats = HashMap<String, Long>()
                val ids = products.map { p ->
                    val catId = p.cat.takeIf { it.isNotBlank() }?.let { n -> cats.getOrPut(n) { repo.applyLocal(Op.SaveCategory(null, n, 0xFF0E7C6B)).toString().toLong() } }
                    repo.applyLocal(Op.SaveProduct(ProductDraft(null, p.name, "", catId, null, p.price / 2, p.price, 80.0, 0.0, p.unit, true, true, null, "",
                        discount = if (p.pct > 0) DiscountInfo(p.pct) else null), "Dueño")).toString().toLong()
                }
                repo.applyLocal(Op.SaveSettings(mapOf("bookingSlug" to slug, "shopConfig" to Shop.encode(c), "modDelivery" to "true", "phone" to "809-555-0100",
                    "deliveryFee" to (zones.firstOrNull()?.fee ?: 0).toString(), "deliveryZones" to Delivery.encodeZones(zones)) + extra))
                server.control.setBookingSlug(slug, creds.businessId)
                server.tienda.directorio.refresh(creds.businessId, repo)
                return repo to ids
            }
            val (colmadoRepo, cp) = business("colmado@donjose.com", "Colmado Don José", "COLMADO", "colmado-don-jose",
                listOf(P("Pan de agua", 1_000), P("Salami Induveca", 18_000), P("Huevos (cartón)", 27_000), P("Arroz Campo 5 lb", 29_000)),
                ShopConfig(on = true, directory = true, hours = allDay, minimum = 30_000, eta = "20-30", sector = "Los Mina", mapLink = "https://maps.google.com/?q=18.4870,-69.8565",
                    points = true), listOf(DeliveryZone("Los Mina", 5_000)), mapOf("loyalty" to loyalty))
            val (superRepo, sp) = business("super@esquina.com", "Súper La Esquina", "SUPER", "super-la-esquina",
                listOf(P("Aceite Crisol 1 gl", 90_000, cat = "Aceites", pct = 15), P("Arroz Selecto 10 lb", 59_000, cat = "Granos"), P("Habichuelas rojas 1 lb", 9_500, cat = "Granos"),
                    P("Malta Morena 12 oz", 4_500, cat = "Bebidas"), P("Agua Planeta Azul 1 gl", 6_000, cat = "Bebidas"), P("Pollo entero", 9_500, "lb", "Carnes"),
                    P("Salami Induveca", 18_500, cat = "Carnes"), P("Leche Rica 1 L", 8_500, cat = "Lácteos")),
                ShopConfig(on = true, directory = true, hours = allDay, minimum = 50_000, freeFrom = 100_000, eta = "40-60", sector = "Los Mina", blurb = "Víveres, carnes y bebidas frías",
                    mapLink = "https://maps.google.com/?q=18.4861,-69.8460", cardNow = true, cardProvider = Payments.PRACTICE, points = true,
                    featuredTitle = "Envío gratis", featuredText = "En pedidos desde RD$1,000"),
                listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Villa Duarte", 10_000)),
                mapOf("payPractice" to "true", "loyalty" to loyalty))
            superRepo.applyLocal(Op.SavePromo(PromoDraft(name = "Malta 2x1", kind = Promotions.XY, productIds = listOf(sp[3]), buy = 2, pay = 1), "Dueño"))
            server.tienda.directorio.refresh(server.control.bookingBusiness("super-la-esquina")!!, superRepo)
            val (farmaRepo, fp) = business("farmacia@central.com", "Farmacia Central", "PHARMACY", "farmacia-central",
                listOf(P("Acetaminofén 500 mg", 3_500), P("Alcohol 70 %", 12_000)),
                ShopConfig(on = true, directory = true, hours = allDay, sector = "Los Mina", eta = "30-45", mapLink = "https://maps.google.com/?q=18.4890,-69.8520"),
                listOf(DeliveryZone("Los Mina", 5_000)))
            business("ferreteria@elclavo.com", "Ferretería El Clavo", "HARDWARE", "ferreteria-el-clavo", listOf(P("Clavos 2 pulgadas (lb)", 7_500)),
                ShopConfig(on = true, directory = true, hours = List(7) { "" }, eta = "120-240", sector = "Los Mina", mapLink = "https://maps.google.com/?q=18.4950,-69.8400"),
                listOf(DeliveryZone("Los Mina", 15_000)))
            // María: cliente del súper (261 puntos) y del colmado (40), con el mismo correo (su cuenta se vincula sola).
            val mariaS = superRepo.applyLocal(Op.SaveClient(null, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "")).toString().toLong()
            superRepo.applyLocal(Op.AdjustPoints(mariaS, 261, "Regalo"))
            val mariaC = colmadoRepo.applyLocal(Op.SaveClient(null, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "")).toString().toLong()
            colmadoRepo.applyLocal(Op.AdjustPoints(mariaC, 40, "Regalo"))

            val ses = json.decodeFromString(CliSession.serializer(), post("/v1/clientes/registro", """{"name":"María Pérez","phone":"809-555-0142","email":"maria@correo.com","password":"Mostrador2026"}"""))
            val code = Regex("\\b(\\d{6})\\b").find(mail.sent.last().second)!!.groupValues[1]
            post("/v1/clientes/verificar", """{"code":"$code"}""", ses.token)
            post("/v1/clientes/direcciones", """{"label":"Casa","address":"Calle 5 #12, Los Mina","reference":"Casa verde, frente al colmado","zone":"Los Mina","lat":18.4861,"lng":-69.8572}""", ses.token)
            post("/v1/clientes/direcciones", """{"label":"Trabajo","address":"Av. Venezuela #45","zone":"Villa Duarte"}""", ses.token)
            post("/v1/clientes/favoritos", """{"slug":"colmado-don-jose","on":true}""", ses.token)
            post("/v1/clientes/favoritos", """{"slug":"super-la-esquina","on":true}""", ses.token)
            post("/v1/clientes/favoritos", """{"slug":"farmacia-central","on":true}""", ses.token)
            var ipN = 10
            fun order(repo: Repository, slug: String, items: List<ShopItemReq>, change: Long = 0): Pair<String, Long> {
                val tok = Tienda(server).token(slug, System.currentTimeMillis() - 10_000)
                val req = PubShopOrderReq(items, "Los Mina", "María Pérez", "809-555-0142", "Calle 5 #12, Los Mina", "Casa verde", 18.4861, -69.8572, pay = Shop.PAY_CASH,
                    changeFor = change, token = tok)
                val c = json.decodeFromString(PubShopPlaced.serializer(), post("/v1/tienda/$slug/pedido", json.encodeToString(PubShopOrderReq.serializer(), req), ses.token, "10.7.0.${ipN++}")).code
                return c to repo.db.deliveryQueries.byId(repo.shopOrderByCode(c)!!.deliveryId).executeAsOne().id
            }
            fun deliver(repo: Repository, id: Long) {
                val junior = repo.applyLocal(Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)).toString().toLong()
                repo.applyLocal(Op.AcceptShopOrder(id, "20-30", "Ana"))
                repo.applyLocal(Op.MoveDelivery(id, DeliveryStatus.OUT, junior), branch = MAIN_BRANCH)
                repo.applyLocal(Op.ChargeDelivery(id, PaymentMethods.CASH, 0), branch = MAIN_BRANCH)
            }
            // Dos pedidos entregados (Anteriores y "Pide otra vez") y uno en camino en el súper (el seguimiento).
            deliver(farmaRepo, order(farmaRepo, "farmacia-central", listOf(ShopItemReq(fp[0], 2.0), ShopItemReq(fp[1], 1.0))).second)
            deliver(colmadoRepo, order(colmadoRepo, "colmado-don-jose", listOf(ShopItemReq(cp[0], 4.0), ShopItemReq(cp[1], 1.0), ShopItemReq(cp[2], 1.0), ShopItemReq(cp[3], 2.0))).second)
            val (trackCode, trackId) = order(superRepo, "super-la-esquina", listOf(ShopItemReq(sp[1], 1.0), ShopItemReq(sp[3], 3.0), ShopItemReq(sp[5], 4.0, "Picado en presas, sin pellejo"), ShopItemReq(sp[0], 1.0)), 200_000)
            val junior = superRepo.applyLocal(Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)).toString().toLong()
            superRepo.applyLocal(Op.SaveCourier(junior, 0, shareLocation = true))
            superRepo.applyLocal(Op.AcceptShopOrder(trackId, "40-60", "Ana"))
            val w = superRepo.db.deliveryQueries.byId(trackId).executeAsOne()
            superRepo.applyLocal(Op.WeighDelivery(trackId, mapOf(Delivery.parseWeigh(w.weigh).single() to 4.2)))
            superRepo.applyLocal(Op.MoveDelivery(trackId, DeliveryStatus.OUT, junior), branch = MAIN_BRANCH)
            superRepo.applyLocal(Op.DeliveryLocation(trackId, 18.48, -69.86, System.currentTimeMillis(), junior))

            val me = post("/v1/clientes/entrar", """{"email":"maria@correo.com","password":"Mostrador2026"}""", ip = "10.7.0.99")
            val sesJson = json.parseToJsonElement(me) as kotlinx.serialization.json.JsonObject
            val token = (sesJson["token"] as kotlinx.serialization.json.JsonPrimitive).content
            val meJson = sesJson["me"].toString()
            val base = "http://127.0.0.1:$port"
            val script = File(dir, "capturar-rediseno.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, token, me64, track, scale, prefix] = process.argv.slice(2);
                      const me = Buffer.from(me64, 'base64').toString('utf8');
                      const b = await chromium.launch();
                      const page = async (logged) => {
                        const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: +scale, locale: 'es-DO', serviceWorkers: 'block' });
                        await ctx.addInitScript(([t, m, logged]) => {
                          localStorage.setItem('vp:noinstall', 'true');
                          if (logged) { localStorage.setItem('vp:ses', JSON.stringify(t)); localStorage.setItem('vp:me', m); }
                        }, [token, me, logged]);
                        const p = await ctx.newPage();
                        p.on('pageerror', e => console.log('error de la página:', e.message));
                        return p;
                      };
                      const shot = async (p, name, full) => { await p.screenshot({ path: out + '/' + prefix + name + '.png', fullPage: !!full }); };
                      // Sin cuenta.
                      let p = await page(false);
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(1400);
                      await shot(p, '0-inicio-sin-cuenta', true);
                      await p.goto(base + '/pedidos#crear'); await p.waitForTimeout(600);
                      await shot(p, '0-crear-cuenta');
                      // 1 · Inicio con la cuenta.
                      p = await page(true);
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(1800);
                      await shot(p, '1-inicio');
                      await shot(p, '1-inicio-completo', true);
                      await p.click('[data-a=pickaddr]'); await p.waitForTimeout(500);
                      await shot(p, '1b-entregar-en');
                      await p.click('.ov .bg', { position: { x: 30, y: 30 } }); await p.waitForTimeout(300);
                      // 9 · Buscar.
                      await p.goto(base + '/pedidos#buscar'); await p.waitForTimeout(700);
                      await p.fill('#bq', 'arroz'); await p.waitForTimeout(1300);
                      await shot(p, '9-buscar');
                      // 2 · El catálogo.
                      await p.goto(base + '/pedidos/t/super-la-esquina'); await p.waitForTimeout(1500);
                      const add = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=add]'); await p.waitForTimeout(150); };
                      const plus = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=plus]'); await p.waitForTimeout(150); };
                      await add('Aceite Crisol'); await add('Malta Morena'); await plus('Malta Morena'); await plus('Malta Morena');
                      await p.evaluate(() => window.scrollTo(0, 0)); await p.waitForTimeout(300);
                      await shot(p, '2-tienda');
                      // 3 · La hoja del producto.
                      await p.click('.pc:has-text("Pollo entero") .im'); await p.waitForTimeout(400);
                      await p.click('[data-a=sq][data-v="4"]'); await p.waitForTimeout(250);
                      // La nota para la tienda con las notas rápidas de las carnes.
                      await p.click('[data-a=snchip][data-v="Picado en presas"]'); await p.waitForTimeout(200);
                      await p.click('[data-a=snchip][data-v="Sin pellejo"]'); await p.waitForTimeout(250);
                      await shot(p, '3-producto');
                      await p.click('[data-a=sadd]'); await p.waitForTimeout(3000);
                      // 4 · El carrito.
                      await p.click('.cartbar'); await p.waitForTimeout(1000);
                      await shot(p, '4-carrito');
                      await shot(p, '4-carrito-completo', true);
                      // 5 · Confirmar.
                      await p.click('[data-a=go][data-h="#pagar"]'); await p.waitForTimeout(1200);
                      await p.click('[data-a=pts]'); await p.waitForTimeout(400);
                      await shot(p, '5-confirmar');
                      await shot(p, '5-confirmar-completo', true);
                      // Tarjeta ahora (sin lo que se pesa) y los puntos.
                      await p.evaluate(() => { const c = JSON.parse(localStorage.getItem('vp.super-la-esquina.cart')); Object.keys(c).forEach(k => { if (c[k] % 1 || c[k] === 4) delete c[k]; }); localStorage.setItem('vp.super-la-esquina.cart', JSON.stringify(c)); });
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(500);
                      await p.goto(base + '/pedidos/t/super-la-esquina#pagar'); await p.waitForTimeout(1300);
                      await p.click('[data-a=pay][data-v=TARJETA_APP]'); await p.waitForTimeout(400);
                      await p.click('[data-a=pts]'); await p.waitForTimeout(400);
                      await p.evaluate(() => window.scrollTo(0, 360)); await p.waitForTimeout(200);
                      await shot(p, '5b-tarjeta-y-puntos');
                      // 6 · El seguimiento.
                      await p.goto(base + '/pedidos/t/super-la-esquina/p/' + track); await p.waitForTimeout(1500);
                      await shot(p, '6-seguimiento');
                      await p.evaluate(() => { const d = document.querySelector('.osum details'); if (d) d.open = true; }); await p.waitForTimeout(300);
                      // "Tu pedido" con la nota de cada producto.
                      await p.evaluate(() => document.querySelector('.osum').scrollIntoView({ block: 'end' })); await p.waitForTimeout(300);
                      await shot(p, '6b-seguimiento-tu-pedido');
                      await shot(p, '6-seguimiento-completo', true);
                      // 7 · Mis pedidos.
                      await p.goto(base + '/pedidos#pedidos'); await p.waitForTimeout(1500);
                      await shot(p, '7-mis-pedidos');
                      // 8 · Mi cuenta.
                      await p.goto(base + '/pedidos#cuenta'); await p.waitForTimeout(1600);
                      await shot(p, '8-cuenta');
                      // La computadora (columna al centro).
                      const wide = await (await b.newContext({ viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1, locale: 'es-DO', serviceWorkers: 'block' })).newPage();
                      await wide.goto(base + '/pedidos/t/super-la-esquina'); await wide.waitForTimeout(1300);
                      await wide.screenshot({ path: out + '/' + prefix + '10-computadora.png' });
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            // Las temporadas: las cuatro vistas que se visten (la cuenta de María, con el carrito y el pedido en camino).
            val seasonScript = File(dir, "capturar-temporada.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, token, me64, track, scale, prefix] = process.argv.slice(2);
                      const me = Buffer.from(me64, 'base64').toString('utf8');
                      const b = await chromium.launch();
                      const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: +scale, locale: 'es-DO', serviceWorkers: 'block' });
                      await ctx.addInitScript(([t, m]) => {
                        localStorage.setItem('vp:noinstall', 'true');
                        localStorage.setItem('vp:ses', JSON.stringify(t)); localStorage.setItem('vp:me', m);
                      }, [token, me]);
                      const p = await ctx.newPage();
                      p.on('pageerror', e => console.log('error de la página:', e.message));
                      const shot = async (name) => { await p.screenshot({ path: out + '/' + prefix + name + '.png' }); };
                      // Sin cuenta (arriba va "Entrar").
                      const guest = await (await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: +scale, locale: 'es-DO', serviceWorkers: 'block' })).newPage();
                      await guest.goto(base + '/pedidos'); await guest.waitForTimeout(1200);
                      await guest.screenshot({ path: out + '/' + prefix + '0-inicio-sin-cuenta.png' });
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(1800);
                      await shot('1-inicio');
                      await p.goto(base + '/pedidos/t/super-la-esquina'); await p.waitForTimeout(1500);
                      const add = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=add]'); await p.waitForTimeout(150); };
                      await add('Aceite Crisol'); await add('Malta Morena'); await add('Arroz Selecto');
                      await p.evaluate(() => window.scrollTo(0, 0)); await p.waitForTimeout(300);
                      await shot('2-tienda');
                      await p.click('.cartbar'); await p.waitForTimeout(1000);
                      await shot('3-carrito');
                      await p.goto(base + '/pedidos/t/super-la-esquina/p/' + track); await p.waitForTimeout(1500);
                      await shot('4-seguimiento');
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            fun run(outDir: File, scale: String, js: File = script, prefix: String = "rediseno-") {
                val pb = ProcessBuilder(listOf("node", js.path, base, outDir.path, token, java.util.Base64.getEncoder().encodeToString(meJson.toByteArray()), trackCode, scale, prefix)).redirectErrorStream(true)
                pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
                pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
                val pr = pb.start()
                val out = pr.inputStream.bufferedReader().readText()
                pr.waitFor()
                println(out)
                check(pr.exitValue() == 0) { out }
            }
            if (System.getenv("PEDIDOSAPP_SOLO_TEMPORADA") == null) {
                run(dir, "2")
                if (guia != null) run(guia, "1")
            }
            // Sin temporada, en Navidad y en el Día de las Madres (solo para Vitrina Pedidos, desde hoy).
            val today = com.vitrinapos.data.Seasons.today()
            fun plus(n: Int) = today.plus(n, kotlinx.datetime.DateTimeUnit.DAY).toString()
            run(dir, "2", seasonScript, "temporada-ninguna-")
            val navidad = server.temporadas.save(null, SeasonSave("navidad", plus(0), plus(14), pos = false))
            run(dir, "2", seasonScript, "temporada-navidad-")
            if (guia != null) run(guia, "1", seasonScript, "temporada-navidad-")
            server.temporadas.remove(navidad.id)
            server.temporadas.save(null, SeasonSave("madres", plus(0), plus(5), pos = false))
            run(dir, "2", seasonScript, "temporada-madres-")
            script.delete(); seasonScript.delete()
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
