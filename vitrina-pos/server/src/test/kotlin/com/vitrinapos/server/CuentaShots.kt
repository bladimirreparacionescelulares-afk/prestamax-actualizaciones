package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas reales de "Mi cuenta" en Chromium (para compararlas con la maqueta aprobada): entrar, Resumen, Pagos y recibos,
 * Equipos, Usuarios, Plan y pagar, Cambiar de plan y el recibo, en la computadora y en el celular (con el menú ☰ abierto).
 * Solo corre con CUENTA_SHOTS_DIR (con CUENTA_GUIA_DIR también las de la guía, en .webp, a 2x como las demás).
 */
class CuentaShots {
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
        val dir = System.getenv("CUENTA_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val guia = System.getenv("CUENTA_GUIA_DIR")?.let(::File)?.also { it.mkdirs() }
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vcu_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18171
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val work = Files.createTempDirectory("cuenta-shots").toFile()
        try {
            val creds = runBlocking { server.signup(SignupRequest("morontad01@correo.com", "Mostrador2026", "Daniela Moronta", "Spa Armonía", "SPA", "1234", "DESKTOP-IHV6BPR", "Windows")) }!!
            val biz = creds.businessId
            server.control.touchDevice(creds.deviceId, "1.113.0")
            val plan = server.control.subscription(biz)!!.planId
            server.control.setPlanLimits(plan, 1, 2, 1)
            server.control.setPlanPrices(plan, 100_000, 1_000_000)
            val repo = server.tenants.repo(biz)
            runBlocking { repo.saveUser(null, "Ana Rosario", "5678", Roles.SELLER, true) }
            // El logo del negocio (como lo pone Configuración → Negocio en la app).
            val img = java.awt.image.BufferedImage(240, 240, java.awt.image.BufferedImage.TYPE_INT_RGB)
            (img.graphics as java.awt.Graphics2D).apply {
                setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                color = java.awt.Color.WHITE; fillRect(0, 0, 240, 240)
                color = java.awt.Color(0x7a, 0x2a, 0x5a); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 54)
                drawString("SPA", 72, 112); font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 40); drawString("ARMONÍA", 18, 166)
                dispose()
            }
            repo.imagesDir.mkdirs()
            javax.imageio.ImageIO.write(img, "png", File(repo.imagesDir, "logo_spa.png"))
            repo.applyLocal(Op.SaveSettings(mapOf("logoPath" to "logo_spa.png")), "Dueño", "Nube")
            // Pagos: dos aprobados (PayPal y transferencia) y uno por aprobar.
            val p1 = server.control.addPayment(biz, plan, 1, 100_000, "transferencia", "88123", "a.jpg"); server.billing.approve(p1)
            val p2 = server.control.addPayment(biz, plan, 1, 100_000, "paypal", "", ""); server.billing.approve(p2)
            server.control.addPayment(biz, plan, 1, 100_000, "transferencia", "88124", "b.jpg")
            server.control.setSetting("cobro.cuentas", "Banco Popular · Ahorros · 812-345678-9 · Vitrina POS")
            CuentaDatos(server).saveBillingData(biz, CuentaFacturas("Spa Armonía SRL", "131246796"))
            // Otro negocio con la misma cuenta.
            runBlocking { server.newBusiness(com.vitrinapos.net.NewBusinessRequest("morontad01@correo.com", "Mostrador2026", "Spa Armonía Naco", "SPA", "Daniela", "1234", "Tableta Naco", "Android")) }

            val base = "http://127.0.0.1:$port"
            val shots = File(work, "shots.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, scale, fid] = process.argv.slice(2);
                      const b = await chromium.launch();
                      async function page(w, h) { const c = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: Number(scale) }); return c.newPage(); }
                      async function shot(p, name, full) { await p.waitForTimeout(350); await p.screenshot({ path: out + '/' + name + '.png', fullPage: !!full }); }
                      async function entrar(p) {
                        await p.goto(base + '/cuenta?correo=morontad01%40correo.com'); await p.waitForSelector('#f-entrar:not([hidden])');
                        await p.fill('#f-entrar input[name=password]', 'Mostrador2026'); await p.click('#f-entrar button[type=submit]');
                        await p.waitForSelector('#app:not([hidden])'); await p.waitForTimeout(700);
                      }
                      // Computadora.
                      let p = await page(1440, 900);
                      await p.goto(base + '/cuenta?correo=morontad01%40correo.com'); await p.waitForSelector('#f-entrar:not([hidden])');
                      if (fid !== 'guia') await shot(p, 'cuenta-entrar-pc');
                      await entrar(p);
                      await shot(p, fid === 'guia' ? 'mi-cuenta-pc' : 'cuenta-resumen-pc');
                      if (fid !== 'guia') {
                        for (const s of ['plan', 'cambiar', 'pagos', 'equipos', 'usuarios', 'negocios', 'exportar', 'facturas', 'descargar', 'seguridad', 'ayuda']) {
                          await p.goto(base + '/cuenta#' + s); await p.waitForTimeout(700); await shot(p, 'cuenta-' + s + '-pc', true);
                        }
                        await p.goto(base + '/cuenta#equipos'); await p.waitForTimeout(600);
                        await p.click('[data-quitar]'); await p.waitForTimeout(300); await shot(p, 'cuenta-quitar-equipo-pc');
                        await p.click('#m-no');
                        const r = await p.context().newPage();
                        await p.goto(base + '/cuenta#pagos');
                        const href = await p.getAttribute('a[href^="/cuenta/recibo/"]', 'href');
                        await r.setViewportSize({ width: 900, height: 900 }); await r.goto(base + href); await r.waitForTimeout(400);
                        await r.screenshot({ path: out + '/cuenta-recibo.png', fullPage: true });
                      }
                      // Celular: "Pagos y recibos" y el menú abierto con ☰.
                      p = await page(412, 892);
                      await entrar(p);
                      if (fid !== 'guia') {
                        await shot(p, 'cuenta-resumen-celular', true);
                        await p.goto(base + '/cuenta#pagos'); await p.waitForTimeout(700); await shot(p, 'cuenta-pagos-celular');
                      }
                      await p.click('#burger'); await p.waitForTimeout(500);
                      await shot(p, fid === 'guia' ? 'mi-cuenta-menu-celular' : 'cuenta-menu-celular');
                      if (fid !== 'guia') {
                        // Un empleado con su correo y una contraseña mala.
                        const q = await page(412, 892);
                        await q.goto(base + '/cuenta'); await q.waitForSelector('#f-entrar:not([hidden])');
                        await q.fill('#f-entrar input[name=email]', 'morontad01@correo.com'); await q.fill('#f-entrar input[name=password]', 'Mala2026');
                        await q.click('#f-entrar button[type=submit]'); await q.waitForTimeout(800); await shot(q, 'cuenta-entrar-mal-celular');
                        // La página pública: "Mi cuenta" arriba.
                        const s = await page(1440, 800); await s.goto(base + '/sitio'); await s.waitForTimeout(600); await shot(s, 'sitio-mi-cuenta-pc');
                      }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            node(shots, base, dir.path, "2", "")
            if (guia != null) {
                val tmp = File(work, "guia").apply { mkdirs() }
                node(shots, base, tmp.path, "2", "guia")
                tmp.listFiles()!!.forEach { f ->
                    val pr = ProcessBuilder("convert", f.path, "-quality", "82", File(guia, f.nameWithoutExtension + ".webp").path).redirectErrorStream(true).start()
                    pr.waitFor(); check(pr.exitValue() == 0) { pr.inputStream.bufferedReader().readText() }
                }
            }
        } finally {
            engine.stop(500, 1000)
            work.deleteRecursively()
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
