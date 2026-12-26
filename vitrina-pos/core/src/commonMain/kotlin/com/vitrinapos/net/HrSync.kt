package com.vitrinapos.net

import com.vitrinapos.data.HrPrivacy
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Nómina y cédulas en un equipo compartido conectado a la nube o al principal de la red del local ([HrPrivacy]). La nube
 * (o el principal, desde el nivel 44) manda lo privado solo si quien entró en el equipo puede verlo; aquí se lleva la
 * cuenta de cómo está la copia del equipo:
 * - Lo que llega se guarda como lo ve quien está ahora en el equipo ([incoming]), aunque la nube lo haya mandado completo
 *   (una espera de cambios que salió con la sesión de antes).
 * - Al salir quien podía verlo (o al abrir la app sin nadie), la copia se deja sin lo privado ([wipe]).
 * - Al entrar alguien que ve más de lo que tiene el equipo, se piden de nuevo, completas, las tablas de Recursos Humanos
 *   con su sesión ([catchUp], como [SchemaSync]).
 *
 * Se enciende solo cuando la nube o el principal dicen que filtran para este equipo ([ApiResponse.privacy]); con un servidor
 * o un principal de antes, o en el celular personal de un empleado (que tiene su propia regla), no hace nada.
 */
object HrSync {
    /** "1": la nube (o el principal de la red del local) filtra lo de Recursos Humanos para este equipo. */
    const val META_ON = "hrPrivacy.on"

    /** Con qué nivel está la copia de este equipo (lo que falta se pide al entrar alguien que ve más). */
    const val META_HELD = "hrPrivacy.held"

    /** El nivel más alto con que se guardó algo desde la última vez que se escondió (si quien entra ve menos, hay que esconder). */
    const val META_TOP = "hrPrivacy.top"

    /** Sube cada vez que la copia queda con menos: una puesta al día que empezó antes no la marca como completa. */
    private const val META_GEN = "hrPrivacy.gen"

    /** Lo último que se pidió de nuevo o se escondió (cuándo y qué), para revisar un equipo. */
    const val META_LOG = "hrPrivacy.log"

    /** Solo mientras el equipo trabaja con la nube o conectado a un principal (si pasa a trabajar solo o a ser el principal, no cuenta). */
    fun active(repo: Repository) = repo.metaGet(META_ON) == "1" &&
        (repo.role == com.vitrinapos.data.NetRole.CLOUD || repo.role == com.vitrinapos.data.NetRole.CLIENT)

    fun held(repo: Repository): Int = repo.metaGet(META_HELD)?.toIntOrNull() ?: HrPrivacy.FULL

    // Un equipo de antes guardaba todo completo.
    private fun top(repo: Repository): Int = repo.metaGet(META_TOP)?.toIntOrNull() ?: HrPrivacy.FULL
    private fun gen(repo: Repository): Long = repo.metaGet(META_GEN)?.toLongOrNull() ?: 0L

    private fun stored(repo: Repository, level: Int, changes: List<Change>) {
        if (level > top(repo) && changes.any { it.row != null && (it.t in HrPrivacy.TABLES || it.t in HrPrivacy.ONE_WAY) }) repo.metaPut(META_TOP, level.toString())
    }

    /** Lo que ve quien está ahora en el equipo. */
    fun want(repo: Repository): Int = HrPrivacy.level(repo.currentUser.value, repo.db.appUserQueries.selectAll().executeAsList())

    private fun lower(repo: Repository, level: Int) {
        if (level >= held(repo)) return
        repo.metaPut(META_GEN, (gen(repo) + 1).toString())
        repo.metaPut(META_HELD, level.toString())
    }

    /** Los datos del equipo se borraron para copiarlos desde cero (datos reemplazados): no falta ni sobra nada. */
    fun reset(repo: Repository) {
        repo.metaPut(META_GEN, (gen(repo) + 1).toString())
        repo.metaPut(META_HELD, HrPrivacy.FULL.toString())
        repo.metaPut(META_TOP, HrPrivacy.NONE.toString())
    }

    /**
     * Lo que se guarda de una respuesta de cambios: como lo ve quien está ahora en el equipo. Si algo llegó o se guarda sin
     * lo privado, la copia queda con ese nivel (y se pide de nuevo cuando entre alguien que ve más).
     */
    fun incoming(repo: Repository, resp: ApiResponse): List<Change> {
        val server = resp.privacy
        if (server == null) {
            if (active(repo)) repo.metaPut(META_ON, "")
            return resp.changes
        }
        if (!active(repo)) repo.metaPut(META_ON, "1")
        val level = minOf(server, want(repo))
        val f = HrPrivacy.filter(resp.changes, level)
        if (resp.redacted || f.altered) lower(repo, level)
        stored(repo, level, f.changes)
        return f.changes
    }

    /**
     * Si quien está ahora ve menos de lo que se guardó en el equipo (salió quien podía verlo, o se abrió la app sin nadie),
     * se esconde de la copia. Devuelve cuántas filas cambió.
     */
    suspend fun wipe(repo: Repository, lock: Mutex): Int {
        if (!active(repo)) return 0
        return lock.withLock {
            val level = want(repo)
            if (level >= top(repo)) return@withLock 0
            val n = withContext(repo.platform.io) { repo.redactHr(level) }
            lower(repo, level)
            repo.metaPut(META_TOP, level.toString())
            repo.metaPut(META_LOG, "${Time.now()} · escondió $n filas · nivel $level")
            n
        }
    }

    /** A la copia de este equipo le falta lo que pide [level] (está escondido y todavía no se ha bajado de nuevo). */
    fun missing(repo: Repository, level: Int) = active(repo) && held(repo) < level

    /** Hace falta pedir de nuevo las tablas de Recursos Humanos (entró alguien que ve más de lo que tiene el equipo). */
    fun needsCatchUp(repo: Repository) = active(repo) && want(repo) > held(repo)

    /**
     * Pide de nuevo, desde el inicio y por páginas, las tablas de Recursos Humanos con la sesión de quien entró ([fetch]:
     * tablas y desde). Cada página se aplica con [lock] (el de la descarga normal) y como la ve quien esté en ese momento.
     * Al terminar, la copia queda con el nivel que llegó (si nada la bajó mientras tanto). Devuelve cuántas filas llegaron.
     */
    suspend fun catchUp(repo: Repository, lock: Mutex, fetch: suspend (List<String>, Long) -> ApiResponse): Int {
        if (!needsCatchUp(repo)) return 0
        val gen = gen(repo)
        var got = want(repo)
        var cursor = 0L
        var rows = 0
        while (true) {
            val more = lock.withLock {
                val resp = fetch(HrPrivacy.TABLES, cursor)
                if (resp.epoch.isNotBlank() && resp.epoch != repo.metaGet("epoch")) return 0
                val level = minOf(resp.privacy ?: HrPrivacy.FULL, want(repo))
                got = minOf(got, level)
                val list = HrPrivacy.filter(resp.changes, level).changes
                stored(repo, level, list)
                if (list.isNotEmpty()) {
                    withContext(repo.platform.io) { repo.applyRemoteChanges(list.map { Triple(it.t, it.k, it.row) }) }
                    rows += list.size
                }
                val next = resp.more && resp.last > cursor
                cursor = resp.last
                next
            }
            if (!more) break
        }
        if (gen == gen(repo) && got > held(repo)) repo.metaPut(META_HELD, got.toString())
        repo.metaPut(META_LOG, "${Time.now()} · pidió $rows filas · nivel $got")
        return rows
    }
}
