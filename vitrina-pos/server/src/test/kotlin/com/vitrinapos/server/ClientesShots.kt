package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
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
 * Capturas reales de la app Vitrina Pedidos (fase 2) en Chromium (celular 412 px), con el servidor de verdad: crear cuenta,
 * Inicio con favoritos y "Repetir tu último pedido", Mis pedidos, Cuenta, la tienda con el ♡, confirmar con las direcciones
 * guardadas y el seguimiento con la barra de abajo. Solo corre con PEDIDOSAPP_SHOTS_DIR.
 */
class ClientesShots {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun capturas() {
        val dir = System.getenv("PEDIDOSAPP_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vs_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val mail = LogMailer()
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mail)
        val port = 18098
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val http = HttpClient.newHttpClient()
        fun post(path: String, body: String, token: String? = null, ip: String = "10.5.0.1"): String {
            val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Content-Type", "application/json").header("X-Forwarded-For", ip)
            token?.let { b.header("Authorization", "Bearer $it") }
            val r = http.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
            check(r.statusCode() in 200..299) { "$path: ${r.statusCode()} ${r.body()}" }
            return r.body()
        }
        try {
            val allDay = List(7) { "00:00-24:00" }
            fun business(email: String, name: String, type: String, slug: String, products: List<Pair<String, Long>>, c: ShopConfig, fee: Long): Pair<Repository, List<Long>> {
                val creds = runBlocking { server.signup(SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja 1", "Windows")) }!!
                val repo = server.tenants.repo(creds.businessId)
                val ids = products.map { (n, price) ->
                    repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, "", null, null, price / 2, price, 80.0, 0.0, "und", true, true, null, ""), "Dueño")).toString().toLong()
                }
                repo.applyLocal(Op.SaveSettings(mapOf("bookingSlug" to slug, "shopConfig" to Shop.encode(c), "modDelivery" to "true", "phone" to "809-555-0100", "deliveryFee" to fee.toString(),
                    "deliveryZones" to Delivery.encodeZones(listOf(DeliveryZone("Los Mina", fee), DeliveryZone("Villa Duarte", fee))))))
                server.control.setBookingSlug(slug, creds.businessId)
                return repo to ids
            }
            val (superRepo, sp) = business("super@esquina.com", "Súper La Esquina", "SUPER", "super-la-esquina",
                listOf("Arroz Selecto 10 lb" to 59_000L, "Aceite Crisol 1 gl" to 76_000L, "Leche Rica 1 L" to 9_500L, "Malta Morena 12 oz" to 4_500L, "Habichuelas rojas La Famosa" to 6_500L),
                ShopConfig(on = true, hours = allDay, minimum = 50_000, eta = "40-60"), 10_000)
            val (colmadoRepo, cp) = business("colmado@donjose.com", "Colmado Don José", "COLMADO", "colmado-don-jose",
                listOf("Pan de agua" to 1_000L, "Salami Induveca" to 18_000L, "Huevos (cartón)" to 27_000L, "Café Santo Domingo" to 16_500L),
                ShopConfig(on = true, hours = allDay, minimum = 30_000, eta = "20-30"), 5_000)
            val today = com.vitrinapos.data.Time.local(System.currentTimeMillis()).date.dayOfWeek.ordinal
            business("ferreteria@elclavo.com", "Ferretería El Clavo", "HARDWARE", "ferreteria-el-clavo", listOf("Clavos 2 pulgadas (lb)" to 7_500L),
                ShopConfig(on = true, hours = List(7) { if (it == today) "" else "08:00-18:00" }), 15_000)

            // La cliente: crea la cuenta, confirma el correo, guarda Casa y Trabajo y el súper en favoritos.
            val ses = json.decodeFromString(CliSession.serializer(), post("/v1/clientes/registro", """{"name":"María Pérez","phone":"809-555-0142","email":"maria@correo.com","password":"Mostrador2026"}"""))
            val code = Regex("\\b(\\d{6})\\b").find(mail.sent.last().second)!!.groupValues[1]
            post("/v1/clientes/verificar", """{"code":"$code"}""", ses.token)
            post("/v1/clientes/direcciones", """{"label":"Casa","address":"Calle 5 #12, Los Mina","reference":"Casa verde, frente al colmado","zone":"Los Mina","lat":18.4861,"lng":-69.8572}""", ses.token)
            post("/v1/clientes/direcciones", """{"label":"Trabajo","address":"Av. Venezuela #45","zone":"Villa Duarte"}""", ses.token)
            post("/v1/clientes/favoritos", """{"slug":"super-la-esquina","on":true}""", ses.token)
            fun order(slug: String, items: List<ShopItemReq>, ip: String): String {
                val tok = Tienda(server).token(slug, System.currentTimeMillis() - 10_000)
                val req = PubShopOrderReq(items, "Los Mina", "María Pérez", "809-555-0142", "Calle 5 #12, Los Mina", "Casa verde, frente al colmado", 18.4861, -69.8572,
                    Shop.PAY_CASH, 300_000, Shop.SWAP, token = tok)
                return json.decodeFromString(PubShopPlaced.serializer(), post("/v1/tienda/$slug/pedido", json.encodeToString(PubShopOrderReq.serializer(), req), ses.token, ip)).code
            }
            fun deliver(repo: Repository, code: String, done: Boolean, number: Long) {
                val d = repo.db.deliveryQueries.byId(repo.shopOrderByCode(code)!!.deliveryId).executeAsOne()
                repo.driver.execute(null, "UPDATE delivery SET number = $number WHERE id = ${d.id}", 0)
                repo.applyLocal(Op.AcceptShopOrder(d.id, "40-60", "Ana"))
                val junior = repo.applyLocal(Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)).toString().toLong()
                repo.applyLocal(Op.SaveCourier(junior, 0, shareLocation = true))
                repo.applyLocal(Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior), branch = MAIN_BRANCH)
                repo.applyLocal(Op.DeliveryLocation(d.id, 18.4861, -69.8572, System.currentTimeMillis(), junior))
                if (done) repo.applyLocal(Op.ChargeDelivery(d.id, PaymentMethods.CASH, 300_000), branch = MAIN_BRANCH)
            }
            val c1 = order("colmado-don-jose", listOf(ShopItemReq(cp[0], 4.0), ShopItemReq(cp[1], 1.0), ShopItemReq(cp[2], 1.0), ShopItemReq(cp[3], 2.0)), "10.5.0.2")
            deliver(colmadoRepo, c1, true, 41)
            val s1 = order("super-la-esquina", listOf(ShopItemReq(sp[0], 2.0), ShopItemReq(sp[1], 1.0), ShopItemReq(sp[3], 3.0)), "10.5.0.3")
            deliver(superRepo, s1, false, 58)

            val me = post("/v1/clientes/entrar", """{"email":"maria@correo.com","password":"Mostrador2026"}""", ip = "10.5.0.4")
            val sesJson = json.parseToJsonElement(me)
            val token = sesJson.jsonObjectGet("token")
            val meJson = sesJson.jsonObjectGet("me", raw = true)
            val base = "http://127.0.0.1:$port"
            val script = File(dir, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, token, me] = process.argv.slice(2);
                      const b = await chromium.launch();
                      const page = async (logged) => {
                        const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: 2, locale: 'es-DO', serviceWorkers: 'block' });
                        if (logged) await ctx.addInitScript(([t, m]) => {
                          localStorage.setItem('vp:ses', JSON.stringify(t)); localStorage.setItem('vp:me', m);
                          localStorage.setItem('vp:visitados', JSON.stringify(['super-la-esquina', 'ferreteria-el-clavo', 'colmado-don-jose']));
                          localStorage.setItem('vp:noinstall', 'true');
                        }, [token, me]);
                        const p = await ctx.newPage();
                        p.on('pageerror', e => console.log('error de la página:', e.message));
                        return p;
                      };
                      // c1: crear cuenta (sin sesión).
                      let p = await page(false);
                      await p.goto(base + '/pedidos#crear'); await p.waitForTimeout(700);
                      await p.fill('#l-name', 'María Pérez'); await p.fill('#l-phone', '809-555-0142'); await p.fill('#l-email', 'maria@correo.com'); await p.fill('#l-password', 'Mostrador2026');
                      await p.screenshot({ path: out + '/c1-crear-cuenta-cel.png' });
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(700);
                      await p.screenshot({ path: out + '/c2b-inicio-sin-cuenta-cel.png', fullPage: true });
                      await p.goto(base + '/pedidos#entrar'); await p.waitForTimeout(500);
                      await p.screenshot({ path: out + '/c1b-entrar-cel.png' });
                      // Con la sesión.
                      p = await page(true);
                      await p.goto(base + '/pedidos'); await p.waitForTimeout(1500);
                      await p.screenshot({ path: out + '/c2-inicio-favoritos-cel.png' });
                      await p.goto(base + '/pedidos#pedidos'); await p.waitForTimeout(1200);
                      await p.screenshot({ path: out + '/c7-mis-pedidos-cel.png' });
                      await p.goto(base + '/pedidos#cuenta'); await p.waitForTimeout(1200);
                      await p.screenshot({ path: out + '/c8-cuenta-cel.png', fullPage: true });
                      await p.goto(base + '/pedidos#direcciones'); await p.waitForTimeout(600);
                      await p.screenshot({ path: out + '/c9-mis-direcciones-cel.png' });
                      await p.goto(base + '/pedidos/t/super-la-esquina'); await p.waitForTimeout(1300);
                      await p.screenshot({ path: out + '/c3-tienda-con-favorito-cel.png' });
                      const add = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=add]'); await p.waitForTimeout(150); };
                      await add('Arroz Selecto'); await add('Aceite Crisol'); await add('Leche Rica');
                      await p.click('.cartbar'); await p.waitForTimeout(800);
                      await p.click('[data-a=go][data-h="#pagar"]'); await p.waitForTimeout(900);
                      await p.fill('#change', '3,000');
                      await p.screenshot({ path: out + '/c5-confirmar-con-direcciones-cel.png', fullPage: true });
                      await p.click('[data-a=other]'); await p.waitForTimeout(400);
                      await p.screenshot({ path: out + '/c5b-otra-direccion-cel.png', fullPage: true });
                      await p.goto(base + '/pedidos#pedidos'); await p.waitForTimeout(1200);
                      await p.click('.now a.btn, .oc .two a >> nth=0'); await p.waitForTimeout(1500);
                      await p.screenshot({ path: out + '/c6-seguimiento-cel.png' });
                      await p.goto(base + '/pedidos#pedidos'); await p.waitForTimeout(1200);
                      await p.click('[data-a=repeat] >> nth=0'); await p.waitForURL(/#carrito/); await p.waitForTimeout(1500);
                      await p.screenshot({ path: out + '/c10-repetir-pedido-cel.png', fullPage: true });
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

    private fun kotlinx.serialization.json.JsonElement.jsonObjectGet(k: String, raw: Boolean = false): String {
        val v = (this as kotlinx.serialization.json.JsonObject)[k]!!
        return if (raw) v.toString() else (v as kotlinx.serialization.json.JsonPrimitive).content
    }
}
