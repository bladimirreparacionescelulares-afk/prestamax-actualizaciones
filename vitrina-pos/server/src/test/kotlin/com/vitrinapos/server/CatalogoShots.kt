package com.vitrinapos.server

import com.vitrinapos.data.ComboItem
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.OnlineCatalog
import com.vitrinapos.data.OnlineCatalogConfig
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.Time
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas reales del catálogo en línea en Chromium: el catálogo y la ficha en el celular (412 px) y en la computadora,
 * sin precios y "no está disponible". Solo corre con CATALOGO_SHOTS_DIR (con CATALOGO_GUIA_DIR también las de la guía, a 1x).
 */
class CatalogoShots {
    private fun node(script: File, vararg args: String) {
        val pb = ProcessBuilder(listOf("node", script.path) + args).redirectErrorStream(true)
        pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
        pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
        val pr = pb.start()
        val out = pr.inputStream.bufferedReader().readText()
        pr.waitFor()
        println(out)
        check(pr.exitValue() == 0) { out }
    }

    @Test
    fun capturas() {
        val dir = System.getenv("CATALOGO_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val guia = System.getenv("CATALOGO_GUIA_DIR")?.let(::File)?.also { it.mkdirs() }
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vcs_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18131
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val work = Files.createTempDirectory("catalogo-shots").toFile()
        try {
            // Las fotos de muestra: un dibujo grande sobre un fondo suave (las hace Chromium).
            val photos = listOf("a15-negro" to "📱|#e9eef5|#cfd9e8", "a15-azul" to "📱|#dfe9fb|#b9cff3", "a15-amarillo" to "📱|#fdf3d8|#f6e0a3",
                "audifonos" to "🎧|#efe7f6|#dccbee", "cargador" to "🔌|#e5f3ee|#c4e6d9", "protector" to "🛡️|#fdf3d8|#f6e0a3", "funda" to "📦|#f6e9df|#ecd2bd",
                "reloj" to "⌚|#e9e9e9|#cfcfcf", "bocina" to "🔊|#e6f0f7|#c8dceb", "cable" to "🔋|#e5f3ee|#c4e6d9")
            val gen = File(work, "fotos.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [out, listFile] = process.argv.slice(2);
                      const list = require('fs').readFileSync(listFile, 'utf8');
                      const b = await chromium.launch(); const p = await b.newPage({ viewport: { width: 600, height: 600 } });
                      for (const item of list.split(';')) {
                        const [name, em, c1, c2] = item.split('|');
                        await p.setContent('<body style="margin:0"><div style="width:600px;height:600px;display:flex;align-items:center;justify-content:center;font-size:300px;background:linear-gradient(135deg,' + c1 + ',' + c2 + ')">' + em + '</div></body>');
                        await p.screenshot({ path: out + '/p_' + name + '.png' });
                      }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            val listFile = File(work, "fotos.txt").apply { writeText(photos.joinToString(";") { (n, v) -> "$n|$v" }, Charsets.UTF_8) }
            node(gen, work.path, listFile.path)

            val creds = runBlocking { server.signup(SignupRequest("bladi@tech.com", "Mostrador2026", "Bladimir", "Bladi Tech Celular", "PHONES", "1234", "Caja 1", "Windows")) }!!
            val repo = server.tenants.repo(creds.businessId)
            photos.forEach { (n, _) -> File(work, "p_$n.png").copyTo(File(repo.imagesDir.apply { mkdirs() }, "p_$n.png"), overwrite = true) }
            fun cat(n: String) = repo.applyLocal(Op.SaveCategory(null, n, 0xFF0E7C6B)).toString().toLong()
            val cel = cat("Celulares"); val fundas = cat("Fundas"); val carg = cat("Cargadores"); val audio = cat("Audio"); val relojes = cat("Relojes"); val rep = cat("Repuestos")
            var code = 7460000100000L
            fun p(n: String, price: Long, c: Long, stock: Double = 5.0, photo: String? = null, desc: String = "", offer: Long = 0, group: String = "", variant: String = "") =
                repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, (code++).toString(), c, null, price / 2, price, stock, 0.0, "und", true, true, photo?.let { "p_$it.png" }, desc,
                    variantGroup = group, variantName = variant, offer = if (offer > 0) OfferInfo(offer, Time.local(Time.now() + 4 * 86_400_000L).date.toString()) else null), "Dueño")).toString().toLong()
            val desc = "Pantalla de 6.5\", 128 GB, cámara de 50 MP y batería de 5,000 mAh. Garantía de 6 meses."
            p("Samsung Galaxy A15 128 GB", 1_090_000, cel, 3.0, "a15-negro", desc, 990_000, "g-a15", "Negro")
            p("Samsung Galaxy A15 128 GB", 1_090_000, cel, 2.0, "a15-azul", desc, 990_000, "g-a15", "Azul")
            p("Samsung Galaxy A15 128 GB", 1_090_000, cel, 1.0, "a15-amarillo", desc, 990_000, "g-a15", "Amarillo")
            p("Audífonos Bluetooth Pro", 145_000, audio, photo = "audifonos", desc = "Hasta 30 horas de batería, con estuche de carga.")
            p("Cargador tipo C 25W", 27_500, carg, photo = "cargador", desc = "Carga rápida para Samsung y otros con tipo C.")
            val protector = p("Protector de pantalla 9H", 25_000, fundas, photo = "protector")
            val funda = p("Funda Samsung A15", 40_000, fundas, photo = "funda")
            p("Reloj inteligente S8", 230_000, relojes, 0.0, "reloj")
            p("Bocina portátil JBL Go", 210_000, audio, photo = "bocina")
            p("Cable USB-C 1 m", 15_000, carg, photo = "cable")
            p("Xiaomi Redmi 13C 128 GB", 795_000, cel)
            val iphone = p("iPhone 12 64 GB (usado)", 1_850_000, cel)
            listOf("A10", "A12", "A13", "A14", "A21s", "A22", "A32", "A51", "Redmi 9", "Redmi 10", "Moto G8", "Moto G20").forEach { m ->
                p("Pantalla $m original", 180_000 + m.length * 7_000L, rep)
                p("Funda $m transparente", 30_000, fundas)
                p("Batería $m", 95_000, rep)
            }
            // Servicios del taller: con precio, con "Consultar" (precio al vender) y uno sin categoría.
            fun svc(n: String, price: Long, desc: String, ask: Boolean = false) = repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, (code++).toString(), null, null, 0, price,
                0.0, 0.0, "und", true, false, null, desc, isService = true, askPrice = if (ask) com.vitrinapos.data.AskPrice(true) else null), "Dueño"))
            svc("Cambio de pantalla", 150_000, "Listo en 1 hora · Garantía 30 días")
            svc("Cambio de batería", 50_000, "Listo en 30 minutos")
            svc("Equipo mojado", 100, "Diagnóstico gratis", ask = true)
            p("Soporte de carro para celular", 35_000, 0).let { id -> repo.driver.execute(null, "UPDATE product SET categoryId = NULL WHERE id = ?", 1) { bindLong(0, id) } }
            // Todo se creó hace un mes, menos el iPhone (sale "Nuevo").
            repo.driver.execute(null, "UPDATE product SET createdAt = ?", 1) { bindLong(0, Time.now() - 40L * 86_400_000L) }
            repo.driver.execute(null, "UPDATE product SET createdAt = ? WHERE id = ?", 2) { bindLong(0, Time.now() - 86_400_000L); bindLong(1, iphone) }
            repo.applyLocal(Op.SavePromo(PromoDraft(name = "Funda + protector", kind = Promotions.COMBO, items = listOf(ComboItem(funda, 1), ComboItem(protector, 1)), amount = 55_000), "Dueño"))
            val h = Time.local(Time.now()).hour
            val hours = List(7) { if (h < 18) "00:00-19:00" else "00:00-23:59" }
            fun settings(c: OnlineCatalogConfig) = repo.applyLocal(Op.SaveSettings(mapOf("bookingSlug" to "bladitech", "phone" to "849-409-8756", "businessTagline" to "Celulares, accesorios y reparación",
                "currencySymbol" to "RD$", "modDelivery" to "true", "shopConfig" to Shop.encode(ShopConfig(on = true, hours = hours, sector = "Angelina")),
                OnlineCatalog.SETTING to OnlineCatalog.encode(c))))
            settings(OnlineCatalogConfig(on = true))
            server.control.setBookingSlug("bladitech", creds.businessId)

            val base = "http://127.0.0.1:$port"
            val shots = File(work, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, scale, mode] = process.argv.slice(2);
                      const b = await chromium.launch();
                      const page = async (w, hh) => { const ctx = await b.newContext({ viewport: { width: w, height: hh }, deviceScaleFactor: +scale, locale: 'es-DO' });
                        const p = await ctx.newPage(); p.on('pageerror', e => console.log('error de la página:', e.message)); return p; };
                      const shot = async (p, name, full) => { await p.screenshot({ path: out + '/' + name + '.png', fullPage: !!full }); };
                      if (mode === 'normal') {
                        let p = await page(412, 892);
                        await p.goto(base + '/c/bladitech'); await p.waitForTimeout(1500);
                        await shot(p, 'catalogo-celular');
                        await shot(p, 'catalogo-celular-completo', true);
                        // Al bajar: la barra fija con el logo y el buscador, y las categorías debajo.
                        await p.evaluate(() => window.scrollTo(0, 1100)); await p.waitForTimeout(600);
                        await shot(p, 'barra-fija-celular');
                        await p.evaluate(() => window.scrollTo(0, 0)); await p.waitForTimeout(300);
                        await p.click('.pc:has-text("Samsung Galaxy A15")'); await p.waitForTimeout(700);
                        await shot(p, 'producto-celular');
                        await p.evaluate(() => { const s = document.querySelector('.sh'); s.scrollTop = s.scrollHeight; }); await p.waitForTimeout(400);
                        await shot(p, 'producto-te-puede-interesar-celular');
                        await p.goBack(); await p.waitForTimeout(400);
                        await p.click('.cat:has-text("Repuestos")'); await p.waitForTimeout(300);
                        await p.click('.vt button[data-m="list"]'); await p.waitForTimeout(400);
                        await shot(p, 'lista-celular');
                        await p.click('.vt button[data-m="grid"]'); await p.waitForTimeout(200);
                        await p.click('.cat:has-text("Servicios")'); await p.waitForTimeout(400);
                        await shot(p, 'servicios-celular');
                        await p.click('.svc:has-text("Cambio de pantalla")'); await p.waitForTimeout(600);
                        await shot(p, 'servicio-ficha-celular');
                        await p.goBack(); await p.waitForTimeout(300);
                        await p.click('.cat:has-text("Todo")'); await p.waitForTimeout(300);
                        await p.fill('.search input', 'bateria'); await p.waitForTimeout(400);
                        await shot(p, 'buscar-celular');
                        // Abierta directo con el enlace de un producto (#p/…).
                        p = await page(412, 892);
                        const d = await (await fetch(base + '/v1/c/bladitech/datos')).json();
                        const id = d.items.find(i => i.name.startsWith('Audífonos')).id;
                        await p.goto(base + '/c/bladitech#p/' + id); await p.waitForTimeout(1200);
                        await shot(p, 'producto-enlace-directo-celular');
                        // "Pedir este" abre ese producto en Vitrina Pedidos.
                        await p.click('.b2'); await p.waitForTimeout(2500);
                        await shot(p, 'pedir-este-abre-pedidos-celular');
                        console.log('Pedidos abrió:', p.url(), await p.locator('#ov').count());
                        p = await page(1440, 1000);
                        await p.goto(base + '/c/bladitech'); await p.waitForTimeout(1500);
                        await shot(p, 'catalogo-pc');
                        await shot(p, 'catalogo-pc-completo', true);
                        await p.click('.cat:has-text("Repuestos")'); await p.waitForTimeout(300);
                        await p.click('.vt button[data-m="list"]'); await p.waitForTimeout(400);
                        await shot(p, 'lista-pc');
                        await p.click('.vt button[data-m="grid"]'); await p.waitForTimeout(200);
                        await p.click('.cat:has-text("Servicios")'); await p.waitForTimeout(300);
                        await shot(p, 'servicios-pc');
                        await p.click('.cat:has-text("Celulares")'); await p.waitForTimeout(300);
                        await p.click('.pc:has-text("Samsung Galaxy A15")'); await p.waitForTimeout(700);
                        await shot(p, 'producto-pc');
                        p = await page(1920, 1080);
                        await p.goto(base + '/c/bladitech'); await p.waitForTimeout(1500);
                        await shot(p, 'catalogo-windows');
                        await p.click('.opt:has-text("menor a mayor")'); await p.waitForTimeout(300);
                        await p.click('.tg:has-text("Solo disponibles")'); await p.waitForTimeout(400);
                        await p.evaluate(() => window.scrollTo(0, 900)); await p.waitForTimeout(400);
                        await shot(p, 'catalogo-windows-filtros');
                      } else if (mode === 'sinprecios') {
                        const p = await page(412, 892);
                        await p.goto(base + '/c/bladitech'); await p.waitForTimeout(1500);
                        await p.evaluate(() => window.scrollTo(0, 520)); await p.waitForTimeout(300);
                        await shot(p, 'sin-precios-celular');
                      } else {
                        const p = await page(412, 892);
                        await p.goto(base + '/c/bladitech'); await p.waitForTimeout(800);
                        await shot(p, 'no-disponible-celular');
                      }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            node(shots, base, dir.path, "2", "normal")
            if (guia != null) node(shots, base, guia.path, "1", "normal")
            settings(OnlineCatalogConfig(on = true, prices = false))
            node(shots, base, dir.path, "2", "sinprecios")
            settings(OnlineCatalogConfig(on = false))
            node(shots, base, dir.path, "2", "apagado")
        } finally {
            engine.stop(500, 1000)
            work.deleteRecursively()
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
