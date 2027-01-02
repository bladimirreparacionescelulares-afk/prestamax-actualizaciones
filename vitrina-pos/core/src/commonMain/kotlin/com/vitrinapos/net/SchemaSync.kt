package com.vitrinapos.net

import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Ponerse al día al actualizar la app. Un equipo con una versión anterior recibe los cambios de los demás, pero guarda solo
 * las tablas y columnas que conoce: las filas de una tabla nueva (por ejemplo, un fiado hecho en la computadora ya
 * actualizada) se saltan y las columnas nuevas quedan con su valor por defecto, y su número de cambios ([lastSeq]) avanza
 * igual. Al actualizarse, esas filas ya no volverían a llegar.
 *
 * Por eso cada equipo anota con qué tablas y columnas se sincronizó ([META]). Si al abrir la app hay tablas nuevas o con
 * columnas distintas, pide de nuevo, desde el inicio y por páginas con su propio número, las filas de ahora de solo esas
 * tablas, sin tocar su número de cambios ni lo demás. Se hace una vez; si se corta a mitad, se repite la próxima vez.
 */
object SchemaSync {
    /** Con qué tablas y columnas se sincronizó este equipo la última vez ("tabla=huella;…"). */
    const val META = "syncSchema"

    /** Lo último que se pidió de nuevo (cuándo, cuántas filas y de qué tablas), para revisar un equipo. */
    const val META_LOG = "syncSchema.log"

    /**
     * La primera vez con este arreglo no se sabe con qué se sincronizó el equipo antes: se piden de nuevo las tablas que
     * se agregaron o cambiaron de columnas desde la 1.106 (fiados de equipos, mensajes de los clientes, carnet de permisos,
     * WhatsApp automático, venta al por mayor, vale de cambio). Las ventas van por páginas y sin el historial viejo.
     */
    val FIRST_RUN = listOf(
        "fiado", "fiadoPay", "fiadoProof", "clientMsg", "authLog", "client", "appUser", "quote", "quoteItem", "delivery",
        "product", "payLink", "giftBatch", "giftUse", "sale", "saleItem",
    )

    /** La huella de las columnas de una tabla (su orden no importa). */
    private fun print(t: RowCodec.Table): String = t.cols.map { it.first }.sorted().joinToString(",").hashCode().toUInt().toString(36)

    /** Las tablas y columnas que entiende esta versión. */
    fun current(): String = RowCodec.tables.values.joinToString(";") { it.name + "=" + print(it) }

    private fun decode(s: String): Map<String, String> =
        s.split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) } }.toMap()

    /**
     * Las tablas que hay que pedir de nuevo según lo anotado ([stored]). null: nada que hacer (ya está al día).
     * Vacía: no hay que pedir nada, solo anotar (un equipo nuevo, que recibe todo desde cero, o tablas que ya no se usan).
     */
    fun pending(stored: String?, lastSeq: Long): List<String>? {
        val now = current()
        if (stored == now) return null
        if (lastSeq <= 0L) return emptyList()
        if (stored.isNullOrBlank()) return FIRST_RUN.filter { it in RowCodec.tables }
        val before = decode(stored)
        return RowCodec.tables.values.filter { before[it.name] != print(it) }.map { it.name }
    }

    /** Anota que este equipo ya tiene todo con las tablas y columnas de esta versión. */
    fun done(repo: Repository) = repo.metaPut(META, current())

    /**
     * Si hace falta, pide de nuevo las tablas pendientes con [fetch] (tablas, desde) y aplica sus filas; al terminar anota
     * las tablas de esta versión. [lastSeq]: el número de cambios del equipo (no se toca). Cada página se pide y se aplica
     * con [lock] (el mismo de la descarga normal), para no pisar con una fila vieja un cambio que acaba de llegar.
     * Si los datos de la nube o del principal se reemplazaron a mitad, no anota nada: la descarga normal los copia desde cero.
     * [rows]: lo que se guarda de cada respuesta (en la nube, sin lo privado de Recursos Humanos si quien está no lo ve, [HrSync]).
     * Devuelve cuántas filas llegaron.
     */
    suspend fun catchUp(repo: Repository, lastSeq: Long, lock: Mutex, fetch: suspend (List<String>, Long) -> ApiResponse): Int =
        catchUp(repo, lastSeq, lock, { it.changes }, fetch)

    suspend fun catchUp(repo: Repository, lastSeq: Long, lock: Mutex, rows: (ApiResponse) -> List<Change>, fetch: suspend (List<String>, Long) -> ApiResponse): Int {
        val tables = pending(repo.metaGet(META), lastSeq) ?: return 0
        var cursor = 0L
        var count = 0
        while (tables.isNotEmpty()) {
            val more = lock.withLock {
                val resp = fetch(tables, cursor)
                if (resp.epoch.isNotBlank() && resp.epoch != repo.metaGet("epoch")) return 0
                val list = rows(resp)
                if (list.isNotEmpty()) {
                    withContext(repo.platform.io) { repo.applyRemoteChanges(list.map { Triple(it.t, it.k, it.row) }) }
                    count += list.size
                }
                val next = resp.more && resp.last > cursor
                cursor = resp.last
                next
            }
            if (!more) break
        }
        if (tables.isNotEmpty()) repo.metaPut(META_LOG, "${Time.now()} · $count filas · ${tables.joinToString(",")}")
        done(repo)
        return count
    }
}
