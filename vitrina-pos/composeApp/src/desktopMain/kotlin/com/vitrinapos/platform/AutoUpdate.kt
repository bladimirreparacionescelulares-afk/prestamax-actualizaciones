package com.vitrinapos.platform

import com.vitrinapos.data.Updater
import java.io.File

/**
 * Actualizar sin pasos en las computadoras (maqueta maq-actualizar): al terminar de bajar, la app se cierra, un script
 * aparte espera a que cierre, instala (Windows: una barrita, sin "Siguiente"; Mac: la cambia sola en Aplicaciones) y la
 * vuelve a abrir. Al abrir, la app lee cómo fue y lo dice una sola vez ("✅ Vitrina POS se actualizó a la …").
 *
 * Los scripts están en resources/actualizar y reciben todo por variables VITRINA_* (no por la línea de comandos): así una
 * carpeta con espacios o acentos (C:\Users\José Pérez\…) no los rompe. En GitHub se prueban tal cual en Windows y en Mac.
 */
object AutoUpdate {
    const val WINDOWS_SCRIPT = "actualizar-windows.cmd"
    const val MAC_SCRIPT = "actualizar-mac.sh"
    /** La versión que se está instalando (lo escribe la app antes de cerrarse). */
    const val MARK = "instalando.txt"
    /** El código con que terminó el script (lo escribe el script). */
    const val RESULT = "resultado.txt"
    const val LOG = "instalacion.log"

    /** Cómo fue la última actualización sin pasos, para decirlo al abrir. null: no hubo ninguna. */
    fun outcome(target: String?, code: String?, current: String): UpdateOutcome? {
        val want = target?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (current == want || Updater.isNewer(current, want)) return UpdateOutcome(true, "✅ Vitrina POS se actualizó a la $current")
        val stay = "Sigues en la $current."
        return UpdateOutcome(false, when (val c = code?.trim()?.takeIf { it.isNotEmpty() }) {
            "1602" -> "Se canceló la instalación. $stay"
            "1625", "1643", "1925" -> "Windows no dio permiso para instalar. $stay"
            "1618" -> "Windows estaba instalando otra cosa. $stay Inténtalo de nuevo en un rato."
            null -> "No se instaló la actualización. $stay"
            else -> "No se pudo instalar la actualización (código $c). $stay"
        })
    }

    /** Lee y borra lo que dejó la última actualización (se dice una sola vez). */
    fun take(dir: File, current: String): UpdateOutcome? {
        val mark = File(dir, MARK)
        val res = File(dir, RESULT)
        val target = runCatching { mark.takeIf { it.isFile }?.readText() }.getOrNull()
        val code = runCatching { res.takeIf { it.isFile }?.readText() }.getOrNull()
        mark.delete(); res.delete()
        return outcome(target, code, current)
    }

    /** Antes de cerrarse: qué versión se instala (y se borra un resultado viejo). */
    fun mark(dir: File, version: String) {
        dir.mkdirs()
        File(dir, RESULT).delete()
        File(dir, MARK).writeText(version)
    }

    fun unmark(dir: File) { File(dir, MARK).delete() }

    /** Copia el script a la carpeta de actualizaciones. El de Windows va con fin de línea de Windows (si no, "goto" falla). */
    fun writeScript(dir: File, name: String): File {
        dir.mkdirs()
        val text = AutoUpdate::class.java.getResourceAsStream("/actualizar/$name")?.use { it.readBytes().decodeToString() }
            ?: throw IllegalStateException("Falta el script $name")
        val out = File(dir, name)
        out.writeText(if (name.endsWith(".cmd")) text.replace("\r\n", "\n").replace("\n", "\r\n") else text)
        if (name.endsWith(".sh")) out.setExecutable(true)
        return out
    }

    /** La carpeta donde está instalada en Windows (la del .exe), sin la barra del final: con ella msiexec lee mal las comillas. */
    fun windowsInstallDir(exe: File): String = exe.absoluteFile.parentFile.path.trimEnd('\\', '/')

    /** La app de la Mac (…/Vitrina POS.app) a partir del ejecutable (…/Vitrina POS.app/Contents/MacOS/Vitrina POS). */
    fun macBundle(executable: File): File? =
        executable.absoluteFile.parentFile?.parentFile?.parentFile?.takeIf { it.name.endsWith(".app") }

    /** ¿Se puede cambiar sola? Hace falta poder escribir en la app y en su carpeta (Aplicaciones). */
    fun macCanReplace(bundle: File): Boolean = bundle.isDirectory && bundle.canWrite() && bundle.parentFile?.canWrite() == true
}
