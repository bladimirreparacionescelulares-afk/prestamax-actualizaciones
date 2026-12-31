package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test

/**
 * Vender y cobrar en caja: la TV de una ferretería cuando la caja llama un pedido ("PASE A CAJA · P-0001 · Juan M. · Caja 1"),
 * en Chrome a 1920 x 1080 con el servidor de verdad. Solo corre con CAJASHOTS_DIR (carpeta de las capturas).
 */
class CajaTvShots {
    @Test
    fun capturas() {
        val dir = System.getenv("CAJASHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18095
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        try {
            val script = File(dir, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [url, wait, file] = process.argv.slice(2);
                      const b = await chromium.launch({ executablePath: '/usr/bin/google-chrome' });
                      const p = await b.newPage({ viewport: { width: 1920, height: 1080 } });
                      p.on('pageerror', e => console.log('error de la página:', e.message));
                      await p.goto(url);
                      await p.waitForTimeout(+wait);
                      await p.screenshot({ path: file });
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            val creds = runBlocking { server.signup(SignupRequest("tv@ferreteria.com", "Mostrador2026", "Dueño", "Ferretería Los Pinos", "HARDWARE", "1234", "Caja 1", "Windows")) }!!
            val biz = creds.businessId
            server.control.addExtraModule(biz, Modules.TV, 0)
            val repo = server.tenants.repo(biz)
            fun product(name: String, price: Long) = repo.applyLocal(Op.SaveProduct(ProductDraft(null, name, "", null, null, price / 2, price, 20.0, 1.0, "und", false, true, null, ""), "Dueño")).toString().toLong()
            val taladro = product("Taladro DeWalt 20 V", 895_000)
            val ids = listOf(taladro, product("Brocas para concreto (5)", 45_000), product("Martillo Truper 16 oz", 65_000), product("Cinta métrica 5 m", 38_000))
            repo.applyLocal(Op.SaveSettings(mapOf("currencySymbol" to "RD$", "phone" to "809-555-0123", "ordersOn" to "true", "tvTemplate" to "3",
                "tvOfferIds" to ids.joinToString(","), "tvCards" to "OFFERS,STAR,HOURS", "tvHours" to "123456=08:00-18:00",
                "tvExtra" to CustomerTv.formatExtra(CustomerTv.Extra(star = taladro, starNote = "Oferta de la semana")))))
            PantallaTv(server).newCode(repo, biz, "Dueño", "Nube", com.vitrinapos.data.MAIN_BRANCH)
            val page = "http://127.0.0.1:$port/tv/ver#$biz.${repo.currentSettings().tvKey}"
            val line = CartLine.of(repo.db.productQueries.selectById(taladro).executeAsOne(), 1.0)
            val id = repo.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), listOf(line), null, "Consumidor final", sellerName = "Luis", callName = "Juan Méndez")).jsonPrimitive.content.toLong()
            repo.applyLocal(Op.CallOrder(id, "Caja 1"))
            val pb = ProcessBuilder("node", script.path, page, "6000", File(dir, "7-tv-llamado.png").path).redirectErrorStream(true)
            pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
            val pr = pb.start(); val out = pr.inputStream.bufferedReader().readText(); pr.waitFor()
            if (out.isNotBlank()) println(out)
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
