package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Op
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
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
 * Capturas reales de la pantalla para clientes de los negocios que no son farmacia (colmado, ferretería, celulares y
 * "Precios a la vista"), en Chrome a 1920 x 1080, con el servidor de verdad y datos de ejemplo.
 * Solo corre con TVSHOTS_DIR (carpeta de las capturas) y TVSHOTS_MEDIA (carpeta con combo.jpg y forros.jpg).
 */
class PantallaTodosShots {
    private val json = Json(Op.json) { explicitNulls = false }

    @Test
    fun capturas() {
        val dir = System.getenv("TVSHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val media = File(System.getenv("TVSHOTS_MEDIA") ?: return)
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18094
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val http = HttpClient.newHttpClient()
        try {
            val script = File(dir, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [size, url, ...shots] = process.argv.slice(2);
                      const [w, h] = size.split('x').map(Number);
                      const b = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
                      const p = await b.newPage({ viewport: { width: w, height: h }, deviceScaleFactor: w < 600 ? 2 : 1 });
                      p.on('console', m => console.log('consola:', m.text()));
                      p.on('pageerror', e => console.log('error de la página:', e.message));
                      await p.goto(url);
                      let t0 = Date.now();
                      for (const s of shots) { const [ms, file] = s.split('='); const wait = +ms - (Date.now() - t0); if (wait > 0) await p.waitForTimeout(wait); await p.screenshot({ path: file }); }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            fun capture(url: String, vararg shots: Pair<Int, String>, size: String = "1920x1080") {
                val pb = ProcessBuilder(listOf("node", script.path, size, url) + shots.map { "${it.first}=${File(dir, it.second).path}" }).redirectErrorStream(true)
                pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
                val pr = pb.start()
                val out = pr.inputStream.bufferedReader().readText()
                pr.waitFor()
                if (out.isNotBlank()) println(out)
            }
            fun post(path: String, body: String, token: String? = null): String {
                val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Content-Type", "application/json")
                token?.let { b.header("Authorization", "Bearer $it") }
                return http.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body()
            }

            /** Un negocio con la pantalla en su plan, sus productos y su configuración. Devuelve la dirección de su TV. */
            class Shop(val biz: Long, val token: String) {
                val repo = server.tenants.repo(biz)
                val ids = LinkedHashMap<String, Long>()
                fun product(name: String, price: Long, unit: String = "und", packs: List<Pack>? = null, lab: String = "") {
                    ids[name] = repo.applyLocal(Op.SaveProduct(ProductDraft(null, name, "", null, null, price / 2, price, 20.0, 1.0, unit, false, true, null, "", packs = packs), "Dueño")).toString().toLong()
                }
                fun ids(vararg names: String) = names.map { ids.getValue(it) }
                fun settings(vararg kv: Pair<String, String>) = repo.applyLocal(Op.SaveSettings(kv.toMap()))
                fun media(vararg files: String) {
                    val tvDir = File(server.tenants.dir(biz), "pantalla").apply { mkdirs() }
                    val list = files.mapIndexed { i, f ->
                        val name = "medio${i}ejemplo0001.${f.substringAfterLast('.')}"
                        File(media, f).copyTo(File(tvDir, name), overwrite = true)
                        CustomerTv.Media(name, f, if (f.endsWith(".mp4")) CustomerTv.VIDEO else CustomerTv.PHOTO, 30)
                    }
                    settings("tvMedia" to CustomerTv.formatMedia(list))
                }
                fun page(): String {
                    if (repo.currentSettings().tvKey.isBlank()) PantallaTv(server).newCode(repo, biz, "Dueño", "Nube", com.vitrinapos.data.MAIN_BRANCH)
                    return "http://127.0.0.1:$port/tv/ver#$biz.${repo.currentSettings().tvKey}"
                }
            }
            fun shop(email: String, name: String, type: String): Shop {
                val creds: DeviceCredentials = runBlocking { server.signup(SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja 1", "Windows")) }!!
                server.control.addExtraModule(creds.businessId, Modules.TV, 0)
                val token = json.decodeFromString(TokenResponse.serializer(), post("/v1/sesion/ficha", json.encodeToString(TokenRequest.serializer(), TokenRequest(creds.deviceId, creds.deviceSecret)))).token
                return Shop(creds.businessId, token).also { it.settings("currencySymbol" to "RD$", "phone" to "809-555-0123") }
            }
            fun extra(e: CustomerTv.Extra) = "tvExtra" to CustomerTv.formatExtra(e)

            // ---------- 1 · Colmado, plantilla 3 (clara) ----------
            val col = shop("tv@colmado.com", "Colmado La Esquina", "COLMADO")
            col.product("Arroz Campo 5 lb", 19500)
            col.product("Pollo entero", 9500, "lb")
            col.product("Leche Rica 1 L", 8500, packs = listOf(Pack("", 2.0, 15000, deal = true)))
            col.product("Aceite Crisol 32 oz", 24500)
            col.product("Fab 2 kg", 29900, packs = listOf(Pack("", 2.0, 52000, deal = true)))
            col.product("Refresco 2 L", 11000, packs = listOf(Pack("", 2.0, 20000, deal = true)))
            col.product("Pan sobao", 1000)
            col.product("Huevos", 900, packs = listOf(Pack("", 30.0, 25000, deal = true)))
            col.product("Queso de freír", 26000, "lb")
            col.product("Salami Induveca", 32000, "lb")
            col.product("Café Santo Domingo", 9500)
            col.product("Funda de hielo", 6000)
            col.product("Presidente grande", 17500)
            col.media("combo.jpg")
            col.settings(
                "tvTemplate" to "3", "tvHours" to "1234567=07:00-23:00",
                "tvOfferIds" to col.ids("Arroz Campo 5 lb", "Pollo entero", "Leche Rica 1 L", "Aceite Crisol 32 oz", "Fab 2 kg", "Refresco 2 L").joinToString(","),
                "tvServices" to "Hielo en funda=6000\nGas propano (libra)=14500\nAgua 5 galones=9000",
                "tvTicker" to "🛵 Llevamos a tu casa en 20 minutos\n🧊 Cerveza bien fría\n💳 Aceptamos todas las tarjetas\n📱 Recargas a todas las compañías",
                extra(CustomerTv.Extra(payNote = "Fiamos a clientes de la casa", recharges = "Recargas Claro · Altice · Viva\nPago de luz y agua\nLotería y quinielas",
                    deliveryTitle = "Delivery gratis", deliveryNote = "desde RD$ 500",
                    prices = col.ids("Pan sobao", "Huevos", "Queso de freír", "Salami Induveca", "Café Santo Domingo", "Refresco 2 L", "Funda de hielo", "Presidente grande"),
                    priceNotes = mapOf(col.ids.getValue("Café Santo Domingo").toString() to "1/4 lb", col.ids.getValue("Presidente grande").toString() to "bien fría"))),
            )
            val colPage = col.page()
            capture(colPage, 4000 to "1-colmado-plantilla3.png")
            // Cobrando con la báscula: "Su compra" toma el lugar de las ofertas y sale el peso.
            col.settings("tvCards" to "OFFERS,PAY,RECHARGE,SERVICES,DELIVERY,LIVE,SCALE,HOURS,TICKER")
            fun live(s: Shop, c: CustomerTv.LiveCart) = post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(c)), s.token)
            live(col, CustomerTv.cartFrom(listOf(
                CartLine(1, "Arroz Campo 5 lb", "", 1.0, 19500, 0, false, null, true),
                CartLine(2, "Salami Induveca", "", 1.25, 40000, 0, false, null, true),
                CartLine(3, "Refresco 2 L", "", 2.0, 20000, 0, false, null, true),
            ), 0, null, 79500, "1.250 lb"))
            capture(colPage, 4000 to "1-colmado-plantilla3-cobrando-con-peso.png")
            live(col, CustomerTv.cartFrom(emptyList(), 0, null, 0))
            // ---------- 4 · Precios a la vista (plantilla 5) ----------
            col.settings("tvTemplate" to "5", "tvTicker" to "🛵 Delivery gratis desde RD$ 500 · WhatsApp 809-555-0123\n🕚 Abierto hasta las 11 p. m.\n💳 Tarjeta y transferencia",
                "tvOfferIds" to col.ids("Huevos", "Refresco 2 L", "Arroz Campo 5 lb").joinToString(","))
            capture(colPage, 3000 to "4-precios-a-la-vista.png")
            // Más de 8: se turnan (dos páginas de 6).
            val doce = col.ids("Pan sobao", "Huevos", "Queso de freír", "Salami Induveca", "Café Santo Domingo", "Refresco 2 L", "Funda de hielo", "Presidente grande",
                "Arroz Campo 5 lb", "Pollo entero", "Leche Rica 1 L", "Aceite Crisol 32 oz")
            col.settings(extra(CustomerTv.parseExtra(col.repo.currentSettings().tvExtra).copy(prices = doce)))
            capture(colPage, 3000 to "4-precios-12-productos-pagina1.png", 18000 to "4-precios-12-productos-pagina2.png")

            // ---------- 2 · Ferretería, plantilla 2 (oscura), sin videos: el producto estrella en grande ----------
            val fer = shop("tv@ferreteria.com", "Ferretería Los Pinos", "HARDWARE")
            listOf("Cemento gris 94 lb" to 46500L, "Pintura Tropical cubeta" to 389000L, "Varilla 3/8 x 20'" to 28500L, "Tubo PVC 1/2\"" to 12000L, "Taladro DeWalt 20 V" to 895000L)
                .forEach { (n, p) -> fer.product(n, p) }
            fer.settings(
                "businessTagline" to "Todo para tu obra", "tvTemplate" to "2",
                "tvCards" to "SERVICES,OFFERS,BRANDS,CREDIT,QUOTE,STAR,LIVE,-SCALE,HOURS,TICKER",
                "tvOfferIds" to fer.ids("Cemento gris 94 lb", "Pintura Tropical cubeta", "Varilla 3/8 x 20'", "Tubo PVC 1/2\"").joinToString(","),
                "tvServices" to "Copia de llave=7500\nMezcla de pintura=0\nCorte de tubos=2500\nCorte de vidrio=15000+",
                "tvTicker" to "🚚 Entregamos en obra\n🎨 Te mezclamos cualquier color\n🔑 Copias de llaves al momento\n🧾 Facturamos con comprobante fiscal",
                extra(CustomerTv.Extra(brands = "DeWalt\nTruper\nTropical\nPintura Popular\nStanley\nCemex",
                    credit = "Maestros constructores y plomeros: compra hoy y paga a fin de mes.", quotePhone = "809-555-0177",
                    star = fer.ids.getValue("Taladro DeWalt 20 V"), starNote = "con 2 baterías")),
            )
            capture(fer.page(), 4000 to "2-ferreteria-plantilla2.png")

            // ---------- 3 · Celulares y reparación, plantilla 1 ----------
            val cel = shop("tv@celulares.com", "Repuestos Sánchez", "PHONES")
            cel.product("Cargador 20 W tipo C", 65000)
            cel.product("Audífonos Bluetooth", 99000)
            cel.product("Protector de pantalla", 25000, packs = listOf(Pack("", 2.0, 40000, deal = true)))
            cel.media("forros.jpg")
            cel.settings(
                "businessTagline" to "Celulares · accesorios · reparación", "tvTemplate" to "1",
                "tvOfferIds" to cel.ids("Cargador 20 W tipo C", "Audífonos Bluetooth", "Protector de pantalla").joinToString(","),
                "tvTicker" to "📱 Compramos tu celular usado\n🔧 Reparación en 1 hora\n💳 Hasta 3 cuotas sin intereses",
                extra(CustomerTv.Extra(repairs = "Cambio de pantalla=250000+\nBatería=120000+\nPuerto de carga=80000\nDiagnóstico=0",
                    warranty = "90 días en reparaciones · 30 días en accesorios")),
            )
            capture(cel.page(), 4000 to "3-celulares-plantilla1.png")
            // La página "¿Cómo va tu equipo?" (el QR de la TV), en un celular.
            val rid = cel.repo.applyLocal(Op.SaveRepair(RepairDraft(clientName = "Juan Pérez", clientPhone = "8095550000", brand = "Samsung", model = "A54",
                problem = "Pantalla rota"), "Efectivo", "Caja 1", null, "Dueño")).toString().toLong()
            cel.repo.applyLocal(Op.SetRepairStatus(rid, RepairStatus.REPAIRING, "", "Dueño"))
            val link = "http://127.0.0.1:$port" + PantallaTv(server).repairPath(cel.biz, cel.repo.currentSettings().tvKey)
            capture("$link?c=REP-0001", 2500 to "3-como-va-tu-equipo-celular.png", size = "412x860")
            script.delete()
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
