package com.vitrinapos.server

import com.vitrinapos.data.Hr
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.PayrollRates
import com.vitrinapos.data.Repository
import org.slf4j.LoggerFactory

// ================= Recursos Humanos: el volante de cada empleado por correo =================
// Al pagar la nómina en la nube, cada empleado que tiene correo en su ficha recibe su volante (ingresos, descuentos y neto)
// sin que el dueño tenga que hacer nada más. El PDF con el logo se comparte por WhatsApp desde el equipo, a un toque.

private val volLog = LoggerFactory.getLogger("volantes")

/** Envía los volantes de la nómina [op] (en segundo plano: el correo puede tardar y la nómina ya quedó pagada). */
fun VitrinaServer.sendPayslips(biz: Long, repo: Repository, op: Op.PayPayroll) {
    val s = repo.currentSettings()
    val rates = PayrollRates.parse(s.payrollRates)
    val people = repo.db.appUserQueries.selectAll().executeAsList().associateBy { it.id }
    val mails = Payroll.decodeLines(op.lines).mapNotNull { l ->
        val u = people[l.userId] ?: return@mapNotNull null
        val to = u.email.trim().takeIf { VitrinaServer.isEmail(it) } ?: return@mapNotNull null
        val slip = Hr.payslip(l, op.from, op.to, rates, u, paid = true)
        Triple(u.id, to, "${s.businessName} · Tu volante de pago · ${slip.period}" to Hr.payslipText(slip, s.businessName, s.currencySymbol))
    }
    if (mails.isEmpty()) return
    Thread {
        for ((userId, to, msg) in mails) {
            val ok = runCatching { mailer.send(to, msg.first, msg.second) }.getOrDefault(false)
            if (ok) runCatching { repo.applyLocal(Op.MarkPayslipSent(userId, op.from, op.to, "correo", "Nube"), "Nube", "Nube") }
            else volLog.warn("No se pudo enviar un volante del negocio {}", biz)
        }
    }.apply { isDaemon = true; name = "volantes-$biz" }.start()
}
