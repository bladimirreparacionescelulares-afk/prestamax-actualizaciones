package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas reales de la página de Vitrina Pedidos en Chromium (celular 412 px), con el servidor de verdad: la tienda, el
 * carrito, confirmar, el seguimiento (recibido y en camino) y privacidad. Solo corre con TIENDASHOTS_DIR.
 */
class TiendaShots {
    @Test
    fun capturas() {
        val dir = System.getenv("TIENDASHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18097
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        try {
            val creds = runBlocking { server.signup(SignupRequest("super@esquina.com", "Mostrador2026", "Bladimir", "Súper La Esquina", "SUPER", "1234", "Caja 1", "Windows")) }!!
            val repo = server.tenants.repo(creds.businessId)
            fun cat(n: String) = repo.applyLocal(Op.SaveCategory(null, n, 0)).toString().toLong()
            val viveres = cat("Víveres"); val bebidas = cat("Bebidas"); val lacteos = cat("Lácteos"); val carnes = cat("Carnes")
            fun p(n: String, price: Long, c: Long, unit: String = "und") =
                repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, "", c, null, price / 2, price, 50.0, 0.0, unit, true, true, null, ""), "Dueño")).toString().toLong()
            p("Arroz Selecto 10 lb", 59_000, viveres)
            val aceite = p("Aceite Crisol 1 gl", 76_000, viveres)
            p("Leche Rica 1 L", 9_500, lacteos)
            val malta = p("Malta Morena 12 oz", 4_500, bebidas)
            p("Pollo entero", 9_500, carnes, "lb")
            p("Habichuelas rojas La Famosa", 6_500, viveres)
            p("Queso de freír Geo", 21_000, lacteos)
            p("Refresco Country Club 2 L", 9_000, bebidas)
            repo.db.productQueries.setOffer(69_500, "", aceite)
            repo.applyLocal(Op.SavePromo(PromoDraft(name = "Malta 3x2", kind = Promotions.XY, productIds = listOf(malta), buy = 3, pay = 2), "Dueño"))
            val c = ShopConfig(on = true, hours = List(7) { "00:00-24:00" }, minimum = 50_000, freeFrom = 300_000, transfer = true,
                transferInfo = "Banreservas 960-123456-7 · Súper La Esquina SRL", zoneTimes = mapOf("Alma Rosa" to "60-80"))
            repo.applyLocal(Op.SaveSettings(mapOf("bookingSlug" to "super-la-esquina", "shopConfig" to Shop.encode(c), "modDelivery" to "true", "phone" to "809-555-0100",
                "deliveryZones" to Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Villa Duarte", 10_000), DeliveryZone("Alma Rosa", 20_000))))))
            server.control.setBookingSlug("super-la-esquina", creds.businessId)
            val base = "http://127.0.0.1:$port/pedidos/t/super-la-esquina"
            val script = File(dir, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [mode, url, out] = process.argv.slice(2);
                      const b = await chromium.launch();
                      const p = await b.newPage({ viewport: { width: 412, height: 892 }, deviceScaleFactor: 2, locale: 'es-DO' });
                      p.on('pageerror', e => console.log('error de la página:', e.message));
                      await p.goto(url); await p.waitForTimeout(900);
                      if (mode === 'pedir') {
                        const add = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=add]'); await p.waitForTimeout(150); };
                        const plus = async (n) => { await p.click('.pc:has-text("' + n + '") [data-a=plus]'); await p.waitForTimeout(150); };
                        await add('Arroz Selecto'); await plus('Arroz Selecto'); await add('Aceite Crisol'); await add('Malta Morena'); await plus('Malta Morena'); await plus('Malta Morena');
                        await p.click('[data-a=tab][data-t=ALL]'); await p.waitForTimeout(150); await add('Pollo entero');
                        await p.click('[data-a=tab][data-t=OFERTAS]'); await p.waitForTimeout(300);
                        await p.screenshot({ path: out + '/c3-tienda-del-negocio-cel.png' });
                        await p.click('.cartbar'); await p.waitForTimeout(800);
                        await p.selectOption('#zone', 'Los Mina'); await p.waitForTimeout(800);
                        await p.fill('#note', 'El pollo picado en presas');
                        await p.screenshot({ path: out + '/c4-carrito-cel.png', fullPage: true });
                        await p.click('[data-a=go][data-h="#pagar"]'); await p.waitForTimeout(800);
                        await p.fill('#name', 'María Pérez'); await p.fill('#phone', '809-555-0142'); await p.fill('#address', 'Calle 5 #12, Los Mina');
                        await p.fill('#reference', 'Casa verde, frente al colmado'); await p.fill('#change', '3,000');
                        await p.screenshot({ path: out + '/c5-confirmar-y-pagar-cel.png', fullPage: true });
                        await p.click('[data-a=pay][data-v=TRANSFERENCIA]'); await p.waitForTimeout(300);
                        await p.screenshot({ path: out + '/c5b-transferencia-cel.png', fullPage: true });
                        await p.click('[data-a=pay][data-v=EFECTIVO]'); await p.waitForTimeout(300); await p.fill('#change', '3,000');
                        await p.waitForTimeout(3500);
                        await p.click('[data-a=place]'); await p.waitForURL(/\/p\//); await p.waitForTimeout(1200);
                        await p.screenshot({ path: out + '/c6-seguimiento-recibido-cel.png', fullPage: true });
                        console.log('CODIGO=' + p.url().split('/p/')[1]);
                      } else {
                        await p.screenshot({ path: out, fullPage: true });
                      }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            fun run(vararg args: String): String {
                val pb = ProcessBuilder(listOf("node", script.path) + args).redirectErrorStream(true)
                pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
                pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
                val pr = pb.start()
                val out = pr.inputStream.bufferedReader().readText()
                pr.waitFor()
                println(out)
                return out
            }
            val out = run("pedir", base, dir.path)
            val code = Regex("CODIGO=([A-Z0-9]+)").find(out)?.groupValues?.get(1) ?: error("No se hizo el pedido: $out")
            val o = repo.shopOrderByCode(code)!!
            val d = repo.db.deliveryQueries.byId(o.deliveryId).executeAsOne()
            repo.driver.execute(null, "UPDATE delivery SET number = 58 WHERE id = ${d.id}", 0)
            repo.applyLocal(Op.AcceptShopOrder(d.id, "40-60", "Ana"))
            run("ver", "$base/p/$code", File(dir, "c6-seguimiento-preparando-cel.png").path)
            val junior = repo.applyLocal(Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)).toString().toLong()
            repo.applyLocal(Op.SaveCourier(junior, 0, shareLocation = true))
            repo.applyLocal(Op.WeighDelivery(d.id, mapOf(Delivery.parseWeigh(d.weigh).single() to 4.2)))
            repo.applyLocal(Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior), branch = MAIN_BRANCH)
            repo.applyLocal(Op.DeliveryLocation(d.id, 18.4861, -69.8572, System.currentTimeMillis(), junior))
            run("ver", "$base/p/$code", File(dir, "c6-seguimiento-en-camino-cel.png").path)
            run("ver", "$base/privacidad", File(dir, "c7-privacidad-cel.png").path)
            run("ver", "$base/ayuda", File(dir, "c8-ayuda-cel.png").path)
            script.delete()
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
