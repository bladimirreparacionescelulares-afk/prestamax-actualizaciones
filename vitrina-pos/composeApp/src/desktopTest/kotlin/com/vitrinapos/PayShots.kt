package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Depósitos en línea en el programa: la reserva pagada se cobra en la caja descontando el depósito; capturas de Cobros. */
class PayShots {
    private fun graph(dir: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(dir).toString())
        return AppGraph(DesktopPlatform())
    }

    private class Setup(val g: AppGraph, val paidBooking: Long, val ticket: Long, val deposit: Long)

    private fun setup(name: String, links: Boolean = false): Setup {
        val g = graph(name)
        val repo = g.repo
        return runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero Bladi", onboarded = true, currencySymbol = "RD$",
                requireCash = false).copy(washBays = 3, washers = "Pedro:20;Luis:20", washSetupDone = true, bookingOn = true, bookingSlug = "lavadero-bladi",
                bookingDays = "1,2,3,4,5,6,7", bookingOpen = "00:00", bookingClose = "23:30", bookingMinHours = 0,
                payPractice = true, payDeposit = true, payDepositProvider = Payments.PRACTICE, payAccounts = "AZUL:REAL:0035;PAYPAL:REAL:K7Q2",
                payLink = true, payLinkProvider = Payments.AZUL, payPaypalRate = 5935, payDepositPaypal = true, payLinkPaypal = true)))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.seedWashServices()
            val sv = repo.bookableServices(BookingKind.WASH, web = false)
            fun id(n: String) = sv.first { it.name == n }.id
            val day = Time.startOfDay()
            // Pronto (dentro de una hora larga); de noche, mañana a las 8:00, para que las dos reservas caigan en el horario (cierra 23:30).
            val soon = (((Time.now() - day) / 1_800_000 + 2) * 1_800_000 + day).let { if (it + 2 * 3_600_000L > day + 23 * 3_600_000L) Time.addDays(day, 1) + 8 * 3_600_000L else it }
            fun book(name: String, phone: String, at: Long, svcs: List<Long>): Long =
                repo.applyLocal(Op.CreateBooking(BookingKind.WASH, at, svcs, name, phone, VehicleType.YIPETA.name, "A123456", withDeposit = true)).toString().trim('"').toLong()
            suspend fun pay(b: Long, status: String, card: String, msg: String = ""): Long {
                val bk = repo.bookingById(b)!!
                val p = repo.applyLocal(Op.StartPayment(Payments.DEPOSIT, Payments.AZUL, "REAL", "V" + b + status.take(2), b, null, bk.clientName, bk.phone,
                    "Depósito reserva ${bk.code}", bk.deposit)).toString().trim('"').toLong()
                repo.applyLocal(Op.SetPaymentResult(p, status, if (status == Payments.APPROVED) "OK1234" else "", card, msg))
                return p
            }
            val ana = book("Ana Rosario", "8095550101", soon, listOf(id("Lavado completo"), id("Encerado")))
            assertEquals(BookingStatus.HOLD, repo.bookingById(ana)!!.status)
            val deposit = repo.bookingById(ana)!!.deposit
            assertEquals(Payments.deposit(repo.bookingById(ana)!!.total, 30, 30_000), deposit)
            pay(ana, Payments.APPROVED, "Visa ••4021")
            assertEquals(BookingStatus.CONFIRMED, repo.bookingById(ana)!!.status)
            val pedro = book("Pedro Matos", "8095550102", soon + 3_600_000, listOf(id("Lavado completo")))
            pay(pedro, Payments.DECLINED, "Visa ••1177", "Fondos insuficientes")
            val luisa = book("Luisa Díaz", "8095550103", Time.addDays(day, 1) + 10 * 3_600_000L, listOf(id("Lavado básico")))
            pay(luisa, Payments.APPROVED, "Visa ••0098")
            repo.applyLocal(Op.SetBookingStatus(luisa, BookingStatus.CANCELLED, "Cliente"))
            val ticket = repo.arriveBooking(ana)
            // Enlaces de pago enviados: uno pagado, dos esperando y uno vencido.
            if (links) {
            fun link(code: String, target: String, name: String, concept: String, amount: Long, days: Int, opens: Int = 0): Long {
                repo.applyLocal(Op.CreatePayLink(code, target, null, null, name, "8095550111", concept, "", amount, days, Payments.AZUL, "Bladimir"))
                val l = repo.db.payLinkQueries.byCode(code).executeAsOne()
                repeat(opens) { repo.applyLocal(Op.PayLinkOpened(l.id)) }
                return l.id
            }
            val paidLink = link("1-PAGADO1", Payments.TO_SALE, "Carlos Gómez", "Saldo pendiente · #1042 y #1057", 485_000, 3)
            val pp = repo.applyLocal(Op.StartPayment(Payments.LINK, Payments.AZUL, "REAL", "VLINK1", null, null, "Carlos Gómez", "", "Saldo pendiente", 485_000, paidLink)).toString().trim('"').toLong()
            repo.applyLocal(Op.SetPaymentResult(pp, Payments.APPROVED, "OK9911", "Visa ••4021"))
            val ppl = link("1-PAYPAL1", Payments.TO_SALE, "Rosa Díaz", "Adelanto cotización COT-0091", 300_000, 3)
            val pq = repo.applyLocal(Op.StartPayment(Payments.LINK, Payments.PAYPAL, "REAL", "VLINK2", null, null, "Rosa Díaz", "", "Adelanto cotización COT-0091", 300_000, ppl,
                usd = Payments.usd(300_000, 5935))).toString().trim('"').toLong()
            repo.applyLocal(Op.SetPaymentResult(pq, Payments.APPROVED, "CAP1", "ro••@gmail.com"))
            link("1-ESPERA01", Payments.TO_SALE, "María Pérez", "Venta a distancia", 145_000, 3, opens = 2)
            link("1-ESPERA02", Payments.TO_SALE, "Taller El Primo", "Cotización COT-0088 · adelanto", 600_000, 1)
            val old = link("1-VENCIDO1", Payments.TO_SALE, "Luis Taveras", "Saldo pendiente", 90_000, 1)
            repo.db.payLinkQueries.setStatus("OPEN", null, Time.now(), old)
            repo.driver.execute(null, "UPDATE payLink SET expiresAt = ${Time.now() - 3_600_000} WHERE id = $old", 0)
            }
            Setup(g, ana, ticket, deposit)
        }
    }

    @Test
    fun depositoSeDescuentaAlCobrar() {
        val st = setup("cobro-deposito")
        val repo = st.g.repo
        runBlocking {
            val dep = repo.db.paymentQueries.unapplied().executeAsList().single()
            assertEquals(st.paidBooking, dep.bookingId)
            // Lo cancelado a tiempo queda por devolver.
            assertEquals(1, repo.db.paymentQueries.recent(0, 50).executeAsList().count { it.status == Payments.TO_REFUND })
            val lines = repo.washCartLines(repo.washById(st.ticket)!!)
            val total = lines.sumOf { Math.round(it.price * it.qty) }
            val saleId = repo.recordSale(lines, null, 0, PaymentMethods.CASH, total - st.deposit, null, washTicketId = st.ticket, prepaid = listOf(dep.id))
            assertEquals(saleId, repo.db.paymentQueries.byId(dep.id).executeAsOne().saleId)
            assertTrue(repo.db.paymentQueries.unapplied().executeAsList().isEmpty())
            // Un depósito usado no se devuelve sin anular la venta; al anularla vuelve a quedar libre.
            assertTrue(runCatching { repo.refundPayment(dep.id, "") }.isFailure)
            repo.voidSale(saleId, "Prueba")
            assertEquals(null, repo.db.paymentQueries.byId(dep.id).executeAsOne().saleId)
            repo.refundPayment(dep.id, "Devuelto en el portal")
            assertEquals(Payments.REFUNDED, repo.db.paymentQueries.byId(dep.id).executeAsOne().status)
            assertNotNull(repo.db.paymentQueries.byId(dep.id).executeAsOne().refundedAt)
        }
    }

    /** Pantalla del PIN al bloquearse, con el panel de la marca. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturaBloqueo() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val st = setup("bloqueo-shots")
        runBlocking { st.g.repo.saveUser(st.g.repo.db.appUserQueries.selectAll().executeAsList().first().id, "Bladimir Rodriguez", "2468", Roles.ADMIN, true) }
        ImageComposeScene(1920, 1040, Density(1f)) {
            App(st.g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.lockNow() }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "bloqueo.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        com.vitrinapos.ui.screens.PayPreview.on = true
        val st = setup("cobros-shots", links = true)
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("cobros-config-pc", 1440 to 900) { it.open(Screen.PayOnline) },
            Triple("cobros-recibidos-pc", 1440 to 900) { it.open(Screen.PaymentsReceived) },
            Triple("cobros-reserva-pc", 1440 to 900) { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(com.vitrinapos.data.BookingKind.WASH)); it.bookingShown = st.paidBooking },
            Triple("cobros-caja-pc", 1440 to 900) { a -> a.chargeWash(a.repo.db.washQueries.byId(st.ticket).executeAsOne()) },
            Triple("cobros-config-cel", 412 to 880) { it.open(Screen.PayOnline) },
            Triple("enlaces-pc", 1440 to 900) { com.vitrinapos.ui.screens.PayPreview.tab = 2; it.open(Screen.PaymentsReceived) },
            Triple("enlace-dialogo-pc", 1440 to 900) {
                com.vitrinapos.ui.screens.PayPreview.tab = 2
                com.vitrinapos.ui.screens.PayPreview.draft = com.vitrinapos.ui.screens.PayLinkDraft(Payments.TO_RECEIVABLE, 1, null, "Carlos Gómez", "8095550111",
                    "Saldo pendiente · Facturas #1042 y #1057", "", 485_000, null, "Carlos Gómez · debe RD$4,850.00")
                it.open(Screen.PaymentsReceived)
            },
            Triple("enlaces-cel", 412 to 880) { com.vitrinapos.ui.screens.PayPreview.tab = 2; com.vitrinapos.ui.screens.PayPreview.draft = null; it.open(Screen.PaymentsReceived) },
            Triple("cobros-recibidos-cel", 412 to 880) { it.open(Screen.PaymentsReceived) },
        )
        for ((name, size, setup) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(st.g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
