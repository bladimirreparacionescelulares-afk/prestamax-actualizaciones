package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.Time
import com.vitrinapos.data.Txp
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ScaleJob
import com.vitrinapos.ui.screens.ScaleSendPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Enviar productos a la báscula" (Merkato MK-LPS1): la pantalla en la computadora y en el celular, el aviso de Inicio y
 * "Traer de la báscula", con el Colmado La Esquina de la maqueta (18 productos por peso: 4 precios cambiaron, 2 nuevos).
 * Las capturas, con -Dscreenshots=<carpeta>; la prueba de la pantalla corre siempre.
 */
class BasculaEnvioShots {
    companion object {
        class Sample(val g: AppGraph, val queso: Long)

        /** Nombre, precio por libra (centavos), días, precio enviado la vez pasada (null = nunca se envió). */
        private val items = listOf(
            listOf("Queso de freir", 26_500, 15, 25_000), listOf("Salami Induveca", 17_500, 10, 17_500), listOf("Jamón picado", 12_500, 7, 12_000),
            listOf("Queso amarillo", 31_000, 15, 31_000), listOf("Pechuga de pollo", 14_000, 3, 13_500), listOf("Chuleta ahumada", 19_500, 10, null),
            listOf("Longaniza", 22_000, 10, null), listOf("Pollo entero", 6_700, 3, 6_700), listOf("Costilla de cerdo", 18_500, 5, 18_500),
            listOf("Carne molida", 23_000, 5, 23_000), listOf("Tocineta", 29_000, 10, 29_000), listOf("Queso de hoja", 28_000, 10, 28_000),
            listOf("Mortadela", 12_000, 10, 12_000), listOf("Jamón de pavo", 26_000, 10, 26_000), listOf("Queso crema", 24_000, 15, 22_500),
            listOf("Cebolla", 4_500, 0, 4_500), listOf("Tomate", 5_000, 0, 5_000), listOf("Ají morrón", 9_000, 0, 9_000),
        )

        fun sample(tag: String = "bascula-envio"): Sample {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            var queso = 0L
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false).copy(
                    scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleMode = "WEIGHT", scaleUnit = "lb", scaleDecimals = 2,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                val sentAt = Time.addDays(Time.startOfDay(), -7) + 19 * 3_600_000L
                items.forEachIndexed { i, it ->
                    val code = (i + 1).toString().padStart(5, '0')
                    val id = r.saveProduct(ProductDraft(null, it[0] as String, "", null, null, 0, (it[1] as Int).toLong(), 20.0, 2.0, "lb", true, true, null, "",
                        scale = ScaleInfo(code, it[2] as Int)))
                    if (i == 0) queso = id
                    (it[3] as Int?)?.let { old -> r.db.scaleSentQueries.upsert(id, code, Txp.cleanName(it[0] as String), old.toLong(), (it[2] as Int).toLong(), sentAt, "Juan Pérez") }
                }
                r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "7460170303012", null, null, 20_000, 24_500, 50.0, 5.0, "und", true, true, null, ""))
            }
            return Sample(g, queso)
        }

        /** La báscula con su IP en la red: el botón principal manda directo. */
        fun withIp(g: AppGraph) = runBlocking { g.repo.updateSettings { it.copy(scaleIp = "192.168.1.150") } }

        /** Sube dos precios (para que haya cambios que enviar). */
        fun priceUp(g: AppGraph) = runBlocking {
            g.repo.db.productQueries.selectActive().executeAsList().filter { it.name == "Queso de freir" || it.name == "Longaniza" }.forEach { p ->
                g.repo.saveProduct(ProductDraft(p.id, p.name, p.code, null, null, 0, p.price + 1_000, 0.0, 2.0, "lb", true, true, null, "", scale = ScaleInfo(p.scaleCode, p.shelfDays.toInt())))
            }
        }

        /** El archivo de la báscula para "Traer de la báscula": lo que ya tiene Vitrina, uno con otro precio y dos que faltan. */
        fun scaleFile(): ByteArray = Txp.write(listOf(
            ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(2, "Salami Induveca", 17_500, 10), ScaleItem(3, "Jamón picado", 13_000, 7),
            ScaleItem(19, "Queso blanco", 21_000, 12), ScaleItem(20, "Chicharrón", 32_000, 2),
        ), "22")

        /** De la báscula: "Queso Amarillo" con el 21 (en Vitrina es el 4, a 310.00): pregunta "¿Es el mismo producto?". */
        fun twinFile(): ByteArray = Txp.write(listOf(ScaleItem(1, "Queso de freir", 26_500, 15), ScaleItem(21, "Queso Amarillo", 32_000, 15)), "22")
    }

    /** La pantalla y el aviso, con la app de verdad: 4 precios cambiaron, 2 nuevos; al anotar el envío el aviso se quita. */
    @Test
    fun pantallaYAviso() = runBlocking {
        val s = sample("bascula-envio-prueba")
        val r = s.g.repo
        val sent = r.scaleSent.value.associateBy { it.productId }
        val rows = ScaleSend.rows(r.products.value, sent)
        assertEquals(18, rows.count { it.weighed })
        assertEquals(4, rows.count { it.status == ScaleSend.Status.PRICE })
        assertEquals(2, rows.count { it.status == ScaleSend.Status.NEW })
        assertEquals(listOf("Queso de freir", "Jamón picado", "Pechuga de pollo", "Queso crema"), ScaleSend.priceChanged(r.products.value, sent).map { it.name })
        assertEquals("Queso de freir, Jamón picado y 2 más", ScaleSend.namesText(ScaleSend.priceChanged(r.products.value, sent).map { it.name }))
        val picked = ScaleSend.defaultPicked(rows)
        r.markScaleSent(ScaleSend.sentItems(ScaleSend.items(rows, picked, emptyMap())))
        val after = r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId }
        assertTrue(ScaleSend.priceChanged(r.products.value, after).isEmpty())
        assertTrue(ScaleSend.rows(r.products.value, after).filter { it.weighed }.all { it.status == ScaleSend.Status.SAME })
        r.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample()
        val g = s.g
        data class Shot(val name: String, val w: Int, val h: Int, val prep: () -> Unit = {}, val act: (AppState) -> Unit)
        fun send(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        val shots = listOf(
            Shot("1-enviar-a-la-bascula-pc", 1440, 980, act = ::send),
            Shot("2-enviar-a-la-bascula-celular", 412, 1500, act = ::send),
            Shot("3-aviso-inicio-celular", 412, 900, act = { a -> a.selectTab(Screen.Home) }),
            Shot("3-aviso-inicio-pc", 1440, 820, act = { a -> a.selectTab(Screen.Home) }),
            Shot("4-inventario-pc", 1440, 820, act = { a -> a.selectTab(Screen.More); a.open(Screen.Inventory) }),
            Shot("5-traer-de-la-bascula-pc", 1440, 900, prep = { ScaleSendPreview.importFile = scaleFile() }, act = ::send),
            Shot("5-traer-de-la-bascula-celular", 412, 900, prep = { ScaleSendPreview.importFile = scaleFile() }, act = ::send),
            // Después de preparar el archivo: el aviso se quita y la pantalla dice "Último envío: hoy …".
            Shot("6-despues-de-enviar-pc", 1440, 980, prep = {
                runBlocking {
                    val rows = ScaleSend.rows(g.repo.products.value, g.repo.scaleSent.value.associateBy { it.productId })
                    g.repo.markScaleSent(ScaleSend.sentItems(ScaleSend.items(rows, ScaleSend.defaultPicked(rows), emptyMap())))
                }
            }, act = ::send),
            Shot("6-despues-de-enviar-celular", 412, 1500, act = ::send),
            Shot("7-inicio-sin-aviso-celular", 412, 900, act = { a -> a.selectTab(Screen.Home) }),
            // Directo por la red (con la IP de la báscula): vuelven los cambios para que haya algo que enviar.
            Shot("8-directo-pc", 1440, 980, prep = { withIp(g); priceUp(g) }, act = ::send),
            Shot("8-directo-celular", 412, 1500, act = ::send),
            Shot("9-probar-conexion-pc", 1440, 980, prep = { ScaleSendPreview.ipResult = true to "✓ Báscula conectada" }, act = ::send),
            Shot("9-probar-conexion-celular", 412, 1900, prep = { ScaleSendPreview.ipResult = false to com.vitrinapos.data.RongtaNet.NO_ANSWER }, act = ::send),
            Shot("10-enviando-pc", 1440, 980, prep = { ScaleSendPreview.job = ScaleJob("Enviando 14 productos…", 6, 14) }, act = ::send),
            Shot("10-enviando-celular", 412, 900, prep = { ScaleSendPreview.job = ScaleJob("Enviando 14 productos…", 6, 14) }, act = ::send),
            Shot("11-listo-celular", 412, 900, prep = { ScaleSendPreview.job = ScaleJob("Enviando 14 productos…", 14, 14, result = "Listo: la báscula ya tiene los precios") }, act = ::send),
            Shot("11-no-responde-pc", 1440, 980, prep = { ScaleSendPreview.job = ScaleJob("Enviando 14 productos…", 0, 14, error = com.vitrinapos.data.RongtaNet.NO_ANSWER) }, act = ::send),
            // Al comprobar, la báscula no tenía uno; o no se pudo comprobar.
            Shot("13-no-guardo-celular", 412, 900, prep = { ScaleSendPreview.job = ScaleJob("Enviando 1 producto…", 1, 1, tone = ScaleSend.Tone.FAIL,
                result = "La báscula no guardó: Queso de Freir (4). Usa \"Reemplazar todo en la báscula\".") }, act = ::send),
            Shot("13-no-guardo-pc", 1440, 980, prep = { ScaleSendPreview.job = ScaleJob("Enviando 6 productos…", 6, 6, tone = ScaleSend.Tone.FAIL,
                result = "La báscula no guardó: Queso de freir (1). Los otros 5 sí quedaron. Usa \"Reemplazar todo en la báscula\".") }, act = ::send),
            Shot("13-sin-comprobar-celular", 412, 900, prep = { ScaleSendPreview.job = ScaleJob("Enviando 1 producto…", 1, 1, tone = ScaleSend.Tone.WARN,
                result = "Se envió, pero no se pudo comprobar: la báscula no dejó leer lo que tiene. Revisa en la báscula; si algo no quedó, usa \"Reemplazar todo en la báscula\".") }, act = ::send),
            // "Traer de la báscula": "¿Es el mismo producto?" y ya unido.
            Shot("14-mismo-producto-celular", 412, 900, prep = { ScaleSendPreview.importFile = twinFile() }, act = ::send),
            Shot("14-mismo-producto-pc", 1440, 900, prep = { ScaleSendPreview.importFile = twinFile() }, act = ::send),
            Shot("14-unido-celular", 412, 900, prep = {
                ScaleSendPreview.importFile = twinFile()
                ScaleSendPreview.importJoin = mapOf(21 to g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Queso amarillo" }.id)
            }, act = ::send),
            Shot("12-ajustes-etiquetas-pc", 1440, 1100, act = { a -> a.selectTab(Screen.More); a.open(Screen.ScaleLabels) }),
        )
        val only = System.getProperty("basculaenvio.solo")?.split(',')?.filter { it.isNotBlank() }
        for (sh in shots.filter { sh -> only == null || only.any { sh.name.startsWith(it) } }) {
            ScaleSendPreview.reset()
            sh.prep()
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        ScaleSendPreview.reset()
        g.repo.close()
    }
}
