package com.vitrinapos.server

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Los correos de aviso de seguridad (maqueta S5): entrada a Mi cuenta desde un navegador nuevo, equipo nuevo con la app,
 * contraseña cambiada, verificación encendida o apagada y datos exportados. No se pueden apagar. Cada uno trae el enlace
 * "No fui yo" (firmado, vence en 7 días): abre una página con un botón; recién al tocarlo se cierra todo (un enlace que
 * se abre solo, como hacen algunos lectores de correo, no hace nada).
 */
class AvisosSeguridad(private val s: VitrinaServer) {
    private val zone = ZoneId.of("America/Santo_Domingo")
    private val when_ = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.forLanguageTag("es-DO"))

    private fun now(at: Long) = when_.format(Instant.ofEpochMilli(at).atZone(zone))

    /** Enlace de "No fui yo"; [device] es el equipo nuevo que se quita al tocarlo (vacío si no hay). */
    fun noFuiYoLink(origin: String, acc: Long, device: String = "", at: Long = System.currentTimeMillis()): String {
        val t = Secure.sign(s.config.tokenSecret, Claims(KIND, 0, device = device, account = acc, exp = at + 7 * 86_400_000L))
        return "$origin/cuenta/no-fui-yo?t=" + java.net.URLEncoder.encode(t, Charsets.UTF_8)
    }

    private fun send(acc: Long, subject: String, intro: String, details: List<Pair<String, String>>, after: String, origin: String, device: String = "", at: Long) {
        val a = s.control.account(acc) ?: return
        val lines = details.filter { it.second.isNotBlank() }.joinToString("\n") { "  ${it.first}: ${it.second}" }
        val text = buildString {
            append(if (a.name.isBlank()) "Hola:\n\n" else "Hola ${a.name}:\n\n").append(intro).append("\n\n")
            if (lines.isNotEmpty()) append(lines).append("\n\n")
            append(after).append("\n\n")
            append("¿No fuiste tú? Toca aquí para proteger tu cuenta (cierra Mi cuenta en todos los navegadores")
            if (device.isNotEmpty()) append(", quita ese equipo")
            append(" y te lleva a cambiar la contraseña):\n").append(noFuiYoLink(origin, acc, device, at)).append("\n\n")
            append("Nunca te pediremos tu contraseña ni tus códigos por correo ni por WhatsApp.\n— Vitrina POS")
        }
        s.mail.send(a.email, subject, text)
    }

    fun newBrowser(acc: Long, browser: String, place: String, origin: String, at: Long = System.currentTimeMillis()) =
        send(acc, "Entraron a tu cuenta de Vitrina POS desde un navegador nuevo", "Alguien entró a Mi cuenta con tu correo y tu contraseña.",
            listOf("Cuándo" to now(at), "Navegador" to browser, "Dónde (aprox.)" to place), "Si fuiste tú, no tienes que hacer nada.", origin, at = at)

    fun newDevice(acc: Long, deviceId: String, deviceName: String, place: String, origin: String, at: Long = System.currentTimeMillis()) =
        send(acc, "Entraron con tu correo en un equipo nuevo con la app", "Alguien entró con tu correo y tu contraseña en un equipo nuevo con la app de Vitrina POS.",
            listOf("Cuándo" to now(at), "Equipo" to deviceName, "Dónde (aprox.)" to place), "Si fuiste tú, no tienes que hacer nada.", origin, deviceId, at)

    fun passwordChanged(acc: Long, from: String, place: String, origin: String, at: Long = System.currentTimeMillis()) =
        send(acc, "Tu contraseña de Vitrina POS se cambió", "La contraseña de tu cuenta se cambió.",
            listOf("Cuándo" to now(at), "Desde" to from, "Dónde (aprox.)" to place),
            "Tus equipos con la app siguen funcionando. Si no fuiste tú, toca el enlace: se cierran todas las sesiones y te mandamos un código para poner otra contraseña.", origin, at = at)

    fun twoFactorOn(acc: Long, method: String, origin: String, at: Long = System.currentTimeMillis()) =
        send(acc, "Se encendió la verificación en dos pasos", "Desde ahora, al entrar a Mi cuenta o en un equipo nuevo con la app, se pide un código " +
            (if (method == "app") "de tu app de códigos." else "que te mandamos por correo."),
            listOf("Cuándo" to now(at), "Códigos de respaldo" to "10 (guárdalos)"), "Si fuiste tú, no tienes que hacer nada.", origin, at = at)

    fun twoFactorOff(acc: Long, origin: String, at: Long = System.currentTimeMillis()) =
        send(acc, "Se apagó la verificación en dos pasos", "La verificación en dos pasos de tu cuenta se apagó: desde ahora basta la contraseña para entrar.",
            listOf("Cuándo" to now(at)), "Te recomendamos volver a encenderla en Mi cuenta → Seguridad.", origin, at = at)

    fun exported(acc: Long, business: String, origin: String, at: Long = System.currentTimeMillis()) =
        send(acc, "Se exportaron los datos de $business", "Alguien descargó desde Mi cuenta el Excel con los productos, clientes y ventas de $business.",
            listOf("Cuándo" to now(at)), "Si fuiste tú, no tienes que hacer nada.", origin, at = at)

    companion object { const val KIND = "no-fui-yo" }
}
