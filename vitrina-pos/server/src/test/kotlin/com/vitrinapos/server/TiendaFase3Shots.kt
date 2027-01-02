package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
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
 * Capturas reales de la fase 3 de Vitrina Pedidos en Chromium (celular 412 px): Inicio con el directorio (categorías,
 * "Repetir", favoritos y "Te llevan a Los Mina"), los filtros, Buscar productos, el carrito con "⭐ Ganarás N puntos",
 * confirmar con "Tarjeta ahora" y "Usar mis puntos", la práctica de la pasarela, el pago rechazado, el aprobado y el
 * seguimiento pagado. Solo corre con PEDIDOSAPP_SHOTS_DIR.
 */
class TiendaFase3Shots {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun capturas() {
        val dir = System.getenv("PEDIDOSAPP_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vs3_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val mail = LogMailer()
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mail)
        val port = 18099
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val http = HttpClient.newHttpClient()
        fun post(path: String, body: String, token: String? = null, ip: String = "10.6.0.1"): String {
            val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Content-Type", "application/json").header("X-Forwarded-For", ip)
            token?.let { b.header("Authorization", "Bearer $it") }
            val r = http.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
            check(r.statusCode() in 200..299) { "$path: ${r.statusCode()} ${r.body()}" }
            return r.body()
        }
        try {
            val allDay = List(7) { "00:00-24:00" }
            val today = com.vitrinapos.data.Time.local(System.currentTimeMillis()).date.dayOfWeek.ordinal
            fun business(email: String, name: String, type: String, slug: String, products: List<Triple<String, Long, String>>, c: ShopConfig, zones: List<DeliveryZone>,
                extra: Map<String, String> = emptyMap()): Pair<Repository, List<Long>> {
                val creds = runBlocking { server.signup(SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja 1", "Windows")) }!!
                val repo = server.tenants.repo(creds.businessId)
                val ids = products.map { (n, price, unit) ->
                    repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, "", null, null, price / 2, price, 80.0, 0.0, unit, true, true, null, ""), "Dueño")).toString().toLong()
                }
                repo.applyLocal(Op.SaveSettings(mapOf("bookingSlug" to slug, "shopConfig" to Shop.encode(c), "modDelivery" to "true", "phone" to "809-555-0100",
                    "deliveryFee" to (zones.firstOrNull()?.fee ?: 0).toString(), "deliveryZones" to Delivery.encodeZones(zones)) + extra))
                server.control.setBookingSlug(slug, creds.businessId)
                server.tienda.directorio.refresh(creds.businessId, repo)
                return repo to ids
            }
            val (colmadoRepo, cp) = business("colmado@donjose.com", "Colmado Don José", "COLMADO", "colmado-don-jose",
                listOf(Triple("Pan de agua", 1_000L, "und"), Triple("Salami Induveca", 18_000L, "und"), Triple("Huevos (cartón)", 27_000L, "und"), Triple("Arroz Campo 5 lb", 29_000L, "und")),
                ShopConfig(on = true, directory = true, hours = allDay, minimum = 30_000, eta = "20-30", sector = "Los Mina", mapLink = "https://maps.google.com/?q=18.4880,-69.8560"),
                listOf(DeliveryZone("Los Mina", 5_000)))
            val (superRepo, sp) = business("super@esquina.com", "Súper La Esquina", "SUPER", "super-la-esquina",
                listOf(Triple("Arroz Selecto 10 lb", 59_000L, "und"), Triple("Aceite Crisol 1 gl", 76_000L, "und"), Triple("Malta Morena 12 oz", 4_500L, "und"),
                    Triple("Pollo entero", 9_500L, "lb")),
                ShopConfig(on = true, directory = true, hours = allDay, minimum = 50_000, eta = "40-60", sector = "Los Mina", blurb = "Carnes, víveres y bebidas frías",
                    mapLink = "https://maps.google.com/?q=18.4861,-69.8460", cardNow = true, cardProvider = Payments.PRACTICE, points = true),
                listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Villa Duarte", 10_000)),
                mapOf("payPractice" to "true", "loyalty" to Loyalty.encode(Loyalty.Config(on = true, perAmount = 10_000, pointValue = 100, minRedeem = 200, expireMonths = 0))))
            business("ferreteria@elclavo.com", "Ferretería El Clavo", "HARDWARE", "ferreteria-el-clavo", listOf(Triple("Clavos 2 pulgadas (lb)", 7_500L, "und")),
                ShopConfig(on = true, directory = true, hours = allDay, eta = "120-240", sector = "Los Mina", mapLink = "https://maps.google.com/?q=18.4950,-69.8400"),
                listOf(DeliveryZone("Los Mina", 15_000)))
            business("farmacia@popular.com", "Farmacia Popular", "PHARMACY", "farmacia-popular", listOf(Triple("Acetaminofén 500 mg", 3_500L, "und")),
                ShopConfig(on = true, directory = true, hours = List(7) { if (it == today) "" else "08:00-20:00" }, sector = "Los Mina", mapLink = "https://maps.google.com/?q=18.4890,-69.8520"),
                listOf(DeliveryZone("Los Mina", 5_000)))
            // María, cliente del súper con 261 puntos (el mismo correo: su cuenta se vincula sola).
            val maria = superRepo.applyLocal(Op.SaveClient(null, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "")).toString().toLong()
            superRepo.applyLocal(Op.AdjustPoints(maria, 261, "Regalo"))

            val ses = json.decodeFromString(CliSession.serializer(), post("/v1/clientes/registro", """{"name":"María Pérez","phone":"809-555-0142","email":"maria@correo.com","password":"Mostrador2026"}"""))
            val code = Regex("\\b(\\d{6})\\b").find(mail.sent.last().second)!!.groupValues[1]
            post("/v1/clientes/verificar", """{"code":"$code"}""", ses.token)
            post("/v1/clientes/direcciones", """{"label":"Casa","address":"Calle 5 #12, Los Mina","reference":"Casa verde, frente al colmado","zone":"Los Mina","lat":18.4861,"lng":-69.8572}""", ses.token)
            post("/v1/clientes/direcciones", """{"label":"Trabajo","address":"Av. Venezuela #45","zone":"Villa Duarte"}""", ses.token)
            post("/v1/clientes/favoritos", """{"slug":"colmado-don-jose","on":true}""", ses.token)
            // Su último pedido (entregado) en el colmado: "Repetir tu último pedido".
            val tok = Tienda(server).token("colmado-don-jose", System.currentTimeMillis() - 10_000)
            val req = PubShopOrderReq(listOf(ShopItemReq(cp[0], 4.0), ShopItemReq(cp[1], 1.0), ShopItemReq(cp[2], 1.0), ShopItemReq(cp[3], 2.0)), "Los Mina", "María Pérez", "809-555-0142",
                "Calle 5 #12, Los Mina", "Casa verde", pay = Shop.PAY_CASH, token = tok)
            val c1 = json.decodeFromString(PubShopPlaced.serializer(), post("/v1/tienda/colmado-don-jose/pedido", json.encodeToString(PubShopOrderReq.serializer(), req), ses.token, "10.6.0.2")).code
            val d = colmadoRepo.db.deliveryQueries.byId(colmadoRepo.shopOrderByCode(c1)!!.deliveryId).executeAsOne()
            val junior = colmadoRepo.applyLocal(Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)).toString().toLong()
            colmadoRepo.applyLocal(Op.AcceptShopOrder(d.id, "20-30", "Ana"))
            colmadoRepo.applyLocal(Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior), branch = MAIN_BRANCH)
            colmadoRepo.applyLocal(Op.ChargeDelivery(d.id, PaymentMethods.CASH, 0), branch = MAIN_BRANCH)

            val me = post("/v1/clientes/entrar", """{"email":"maria@correo.com","password":"Mostrador2026"}""", ip = "10.6.0.4")
            val sesJson = json.parseToJsonElement(me) as kotlinx.serialization.json.JsonObject
            val token = (sesJson["token"] as kotlinx.serialization.json.JsonPrimitive).content
            val meJson = sesJson["me"].toString()
            val base = "http://127.0.0.1:$port"
            val script = File(dir, "capturar3.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, token, me] = process.argv.slice(2);
                      const b = await chromium.launch();
                      const page = async (logged) => {
                        const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: 2, locale: 'es-DO', serviceWorkers: 'block' });
                        await ctx.addInitScript(([t, m, logged]) => {
                          localStorage.setItem('vp:noinstall', 'true');
                          if (logged) { localStorage.setItem('vp:ses', JSON.stringify(t)); localStorage.setItem('vp:me', m); }
                        }, [token, me, logged]);
                        const p = await ctx.newPage();
                        p.on('pageerror', e => console.log('error de la página:', e.message));
                        return p;
                      };
                      // Sin cuenta: el directorio de todos.
                      let p = await page(false);
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(1200);
                      await p.screenshot({ path: out + '/f3-inicio-sin-cuenta-cel.png', fullPage: true });
                      // c2: Inicio con la cuenta (Entregar en, categorías, Repetir, favoritos y "Te llevan a Los Mina").
                      p = await page(true);
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(1600);
                      await p.screenshot({ path: out + '/f3-c2-inicio-directorio-cel.png' });
                      await p.screenshot({ path: out + '/f3-c2-inicio-directorio-completo-cel.png', fullPage: true });
                      await p.click('[data-a=dopen]'); await p.waitForTimeout(900);
                      await p.screenshot({ path: out + '/f3-c2b-abierto-ahora-cel.png', fullPage: true });
                      await p.click('[data-a=dopen]'); await p.waitForTimeout(500);
                      await p.click('[data-a=dcat][data-v=COLMADO]'); await p.waitForTimeout(900);
                      await p.screenshot({ path: out + '/f3-c2c-categoria-colmados-cel.png', fullPage: true });
                      // Buscar un producto en todos los negocios del directorio.
                      await p.click('[data-a=dcat][data-v=COLMADO]'); await p.waitForTimeout(400);
                      await p.goto(base + '/pedidos#buscar'); await p.waitForTimeout(800);
                      await p.fill('#bq', 'arroz'); await p.waitForTimeout(1300);
                      await p.screenshot({ path: out + '/f3-buscar-producto-cel.png', fullPage: true });
                      // La tienda (sus puntos), el carrito con "Ganarás N puntos" y confirmar con "Tarjeta ahora" y "Usar mis puntos".
                      await p.goto(base + '/pedidos/t/super-la-esquina'); await p.waitForTimeout(1400);
                      await p.screenshot({ path: out + '/f3-c3-tienda-con-puntos-cel.png' });
                      const add = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=add]'); await p.waitForTimeout(150); };
                      const plus = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=plus]'); await p.waitForTimeout(150); };
                      await add('Arroz Selecto'); await plus('Arroz Selecto'); await add('Aceite Crisol'); await add('Malta Morena'); await plus('Malta Morena'); await plus('Malta Morena');
                      await p.click('.cartbar'); await p.waitForTimeout(900);
                      await p.screenshot({ path: out + '/f3-c4-carrito-ganaras-puntos-cel.png', fullPage: true });
                      await p.click('[data-a=go][data-h="#pagar"]'); await p.waitForTimeout(1100);
                      await p.click('[data-a=pay][data-v=TARJETA_APP]'); await p.waitForTimeout(400);
                      await p.click('[data-a=pts]'); await p.waitForTimeout(400);
                      await p.screenshot({ path: out + '/f3-c5-confirmar-tarjeta-ahora-y-puntos-cel.png', fullPage: true });
                      // La pasarela (práctica): rechazada, el resultado y otro intento aprobado.
                      await p.click('[data-a=place]'); await p.waitForURL(/\/pagar\//); await p.waitForTimeout(600);
                      await p.screenshot({ path: out + '/f3-pasarela-practica-cel.png' });
                      await p.click('button.no'); await p.waitForURL(/\/pago\//); await p.waitForTimeout(1300);
                      await p.screenshot({ path: out + '/f3-pago-rechazado-cel.png' });
                      await p.click('a:has-text("Intentar otra vez")'); await p.waitForURL(/\/pagar\//); await p.waitForTimeout(500);
                      await p.click('button.ok'); await p.waitForURL(/\/pago\//); await p.waitForTimeout(1400);
                      await p.screenshot({ path: out + '/f3-pago-aprobado-cel.png' });
                      await p.click('a:has-text("Ver mi pedido")'); await p.waitForTimeout(1500);
                      await p.screenshot({ path: out + '/f3-c6-seguimiento-pagado-cel.png', fullPage: true });
                      // Lo que se pesa: "Tarjeta ahora" no se puede (se paga al recibir).
                      await p.goto(base + '/pedidos/t/super-la-esquina'); await p.waitForTimeout(1200);
                      await add('Arroz Selecto'); await add('Pollo entero'); await plus('Pollo entero'); await plus('Pollo entero');
                      await p.click('.cartbar'); await p.waitForTimeout(800);
                      await p.click('[data-a=go][data-h="#pagar"]'); await p.waitForTimeout(1100);
                      await p.screenshot({ path: out + '/f3-c5b-tarjeta-no-con-lo-que-se-pesa-cel.png', fullPage: true });
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            val pb = ProcessBuilder(listOf("node", script.path, base, dir.path, token, meJson)).redirectErrorStream(true)
            pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
            pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
            val pr = pb.start()
            val out = pr.inputStream.bufferedReader().readText()
            pr.waitFor()
            println(out)
            check(pr.exitValue() == 0) { out }
            script.delete()
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
