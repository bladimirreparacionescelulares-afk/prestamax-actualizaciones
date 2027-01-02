package com.vitrinapos.server

import java.io.File
import java.util.Base64
import kotlin.system.exitProcess

/**
 * Herramienta de la línea de comandos para las copias (la usa "vitrina-copias restaurar-central").
 *   descifrar ENTRADA SALIDA   Abre una copia cifrada (.enc) con las llaves del servidor y la deja en SALIDA.
 * Las llaves se leen de las variables BACKUP_KEY, MASTER_KEY y BACKUP_KEYS_ANTERIORES (nunca de la línea de comandos)
 * y no se muestran.
 */
fun main(args: Array<String>) {
    // Mensajes con tildes bien escritos aunque la terminal del servidor no diga su idioma.
    System.setErr(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), true, "UTF-8"))
    if (args.size != 3 || args[0] != "descifrar") {
        System.err.println("Uso: descifrar ENTRADA SALIDA")
        exitProcess(2)
    }
    fun env(k: String) = System.getenv(k)?.takeIf { it.isNotBlank() }
    fun key(k: String) = env(k)?.let { runCatching { Base64.getDecoder().decode(it.trim()) }.getOrNull() }?.takeIf { it.size >= 32 }
    // Igual que el servidor: BACKUP_KEY primero; MASTER_KEY (recortada a 32 bytes) para las copias de antes de BACKUP_KEY.
    val master = key("MASTER_KEY")?.copyOf(32)
    val keys = (listOfNotNull(key("BACKUP_KEY")) + Backups.oldKeys(::env, master)).distinctBy { it.toList() }.map(Backups::CopyKey)
    if (keys.isEmpty()) { System.err.println("No se encontró BACKUP_KEY ni MASTER_KEY en el archivo de configuración del servidor."); exitProcess(1) }
    val input = File(args[1])
    val output = File(args[2])
    try {
        input.inputStream().use { i -> output.outputStream().use { o -> Backups.decryptWith(keys, input, i, o) } }
    } catch (e: Exception) {
        output.delete()
        System.err.println(e.message ?: "No se pudo abrir la copia")
        exitProcess(1)
    }
}
