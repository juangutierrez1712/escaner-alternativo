package com.escanerdocs.app.data

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import com.escanerdocs.app.processing.DocumentProcessor
import com.escanerdocs.app.processing.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Página recién capturada/importada que todavía no pertenece a un documento. */
data class PendingPage(
    val file: File,
    val quad: Quad,
    val rotation: Int = 0,
    val filter: ScanFilter,
    val strength: Int = 100
)

/**
 * Guarda los documentos en el almacenamiento privado de la app:
 *   files/documents/<docId>/doc.json
 *   files/documents/<docId>/<pageId>_orig.jpg     (foto original, nunca se modifica)
 *   files/documents/<docId>/<pageId>_r<rev>.jpg   (página procesada, caché regenerable)
 */
object DocumentRepository {

    private lateinit var root: File
    private val writeMutex = Mutex()
    private val renderMutex = Mutex()

    private val _documents = MutableStateFlow<List<ScanDocument>>(emptyList())
    val documents: StateFlow<List<ScanDocument>> = _documents.asStateFlow()

    private val bitmapCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun init(context: Context) {
        root = File(context.filesDir, "documents").apply { mkdirs() }
        _documents.value = loadAll()
    }

    // ------------------------------------------------------------------ lectura

    fun get(docId: String): ScanDocument? = _documents.value.firstOrNull { it.id == docId }

    fun originalFile(docId: String, pageId: String) = File(docDir(docId), "${pageId}_orig.jpg")

    private fun renderedFile(docId: String, page: ScanPage) =
        File(docDir(docId), "${page.id}_r${page.revision}.jpg")

    private fun docDir(docId: String) = File(root, docId)

    /** Devuelve el archivo de la página procesada, generándolo si hace falta. */
    suspend fun renderedPage(docId: String, page: ScanPage): File = withContext(Dispatchers.Default) {
        val out = renderedFile(docId, page)
        if (out.exists()) return@withContext out
        renderMutex.withLock {
            if (out.exists()) return@withLock
            val original = ImageUtils.decodeFile(originalFile(docId, page.id), ImageUtils.ORIGINAL_MAX_SIDE)
                ?: error("No se encontró la imagen original")
            val rendered = DocumentProcessor.render(original, page)
            ImageUtils.saveJpeg(rendered, out, 95)
            if (rendered !== original) rendered.recycle()
            original.recycle()
            // Borra versiones viejas de esta página.
            docDir(docId).listFiles()?.forEach {
                if (it.name.startsWith("${page.id}_r") && it.name != out.name) it.delete()
            }
        }
        out
    }

    /** Carga la página procesada en memoria (con caché) limitada a [maxSide] píxeles. */
    suspend fun loadRendered(docId: String, page: ScanPage, maxSide: Int): Bitmap? {
        val key = "$docId/${page.id}/${page.revision}/$maxSide"
        bitmapCache.get(key)?.let { return it }
        val file = try {
            renderedPage(docId, page)
        } catch (e: Exception) {
            return null
        }
        val bmp = withContext(Dispatchers.IO) { ImageUtils.decodeFile(file, maxSide) } ?: return null
        bitmapCache.put(key, bmp)
        return bmp
    }

    // ------------------------------------------------------------------ escritura

    suspend fun createDocument(pending: List<PendingPage>, name: String? = null): ScanDocument =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val now = System.currentTimeMillis()
                val id = UUID.randomUUID().toString()
                docDir(id).mkdirs()
                val pages = pending.map { movePending(id, it) }
                val doc = ScanDocument(
                    id = id,
                    name = name ?: defaultName(now),
                    createdAt = now,
                    updatedAt = now,
                    pages = pages
                )
                persist(doc)
                doc
            }
        }

    suspend fun addPages(docId: String, pending: List<PendingPage>): ScanDocument? =
        mutate(docId) { doc -> doc.copy(pages = doc.pages + pending.map { movePending(docId, it) }) }

    suspend fun updatePage(docId: String, page: ScanPage): ScanDocument? = mutate(docId) { doc ->
        doc.copy(pages = doc.pages.map { if (it.id == page.id) page.copy(revision = newRevision()) else it })
    }

    /** Aplica el mismo filtro e intensidad a todas las páginas. */
    suspend fun setFilterForAll(docId: String, filter: ScanFilter, strength: Int): ScanDocument? = mutate(docId) { doc ->
        doc.copy(pages = doc.pages.map {
            if (it.filter == filter && it.strength == strength) it
            else it.copy(filter = filter, strength = strength, revision = newRevision())
        })
    }

    suspend fun movePage(docId: String, pageId: String, delta: Int): ScanDocument? = mutate(docId) { doc ->
        val list = doc.pages.toMutableList()
        val from = list.indexOfFirst { it.id == pageId }
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (from >= 0 && from != to) list.add(to, list.removeAt(from))
        doc.copy(pages = list)
    }

    /** Borra una página. Si era la última, borra el documento y devuelve null. */
    suspend fun deletePage(docId: String, pageId: String): ScanDocument? {
        val doc = get(docId) ?: return null
        if (doc.pages.size <= 1) {
            deleteDocument(docId)
            return null
        }
        return mutate(docId) { d ->
            docDir(docId).listFiles()?.forEach { if (it.name.startsWith(pageId)) it.delete() }
            d.copy(pages = d.pages.filterNot { it.id == pageId })
        }
    }

    suspend fun rename(docId: String, newName: String): ScanDocument? = mutate(docId) {
        it.copy(name = newName.trim().ifBlank { it.name })
    }

    suspend fun deleteDocument(docId: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            docDir(docId).deleteRecursively()
            _documents.value = _documents.value.filterNot { it.id == docId }
        }
    }

    suspend fun duplicate(docId: String): ScanDocument? = withContext(Dispatchers.IO) {
        val source = get(docId) ?: return@withContext null
        writeMutex.withLock {
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            docDir(id).mkdirs()
            val pages = source.pages.map { p ->
                val newId = UUID.randomUUID().toString()
                originalFile(docId, p.id).copyTo(originalFile(id, newId), overwrite = true)
                p.copy(id = newId, revision = newRevision())
            }
            val doc = ScanDocument(id, source.name + " (copia)", now, now, pages)
            persist(doc)
            doc
        }
    }

    private suspend fun mutate(docId: String, block: (ScanDocument) -> ScanDocument): ScanDocument? =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val current = _documents.value.firstOrNull { it.id == docId } ?: return@withLock null
                val updated = block(current).copy(updatedAt = System.currentTimeMillis())
                persist(updated)
                updated
            }
        }

    private fun movePending(docId: String, pending: PendingPage): ScanPage {
        val pageId = UUID.randomUUID().toString()
        val dest = originalFile(docId, pageId)
        if (!pending.file.renameTo(dest)) {
            pending.file.copyTo(dest, overwrite = true)
            pending.file.delete()
        }
        return ScanPage(
            id = pageId,
            quad = pending.quad,
            rotation = pending.rotation,
            filter = pending.filter,
            strength = pending.strength,
            revision = newRevision()
        )
    }

    private var lastRevision = 0L
    @Synchronized
    private fun newRevision(): Long {
        val now = System.currentTimeMillis()
        lastRevision = if (now > lastRevision) now else lastRevision + 1
        return lastRevision
    }

    private fun defaultName(time: Long): String =
        "Escaneo " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date(time))

    // ------------------------------------------------------------------ JSON

    private fun persist(doc: ScanDocument) {
        val json = JSONObject().apply {
            put("id", doc.id)
            put("name", doc.name)
            put("createdAt", doc.createdAt)
            put("updatedAt", doc.updatedAt)
            put("pages", JSONArray().apply {
                doc.pages.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("quad", JSONArray().apply { p.quad.points.forEach { v -> put(v.toDouble()) } })
                        put("rotation", p.rotation)
                        put("filter", p.filter.name)
                        put("strength", p.strength)
                        put("revision", p.revision)
                    })
                }
            })
        }
        val dir = docDir(doc.id).apply { mkdirs() }
        val tmp = File(dir, "doc.json.tmp")
        tmp.writeText(json.toString())
        val target = File(dir, "doc.json")
        if (!tmp.renameTo(target)) {
            target.writeText(json.toString())
            tmp.delete()
        }
        val others = _documents.value.filterNot { it.id == doc.id }
        _documents.value = (others + doc).sortedByDescending { it.updatedAt }
    }

    private fun loadAll(): List<ScanDocument> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            try {
                val f = File(dir, "doc.json")
                if (!f.exists()) {
                    dir.deleteRecursively(); return@mapNotNull null
                }
                val o = JSONObject(f.readText())
                val pagesJson = o.getJSONArray("pages")
                val pages = (0 until pagesJson.length()).map { i ->
                    val p = pagesJson.getJSONObject(i)
                    val q = p.getJSONArray("quad")
                    ScanPage(
                        id = p.getString("id"),
                        quad = Quad(FloatArray(8) { k -> q.getDouble(k).toFloat() }),
                        rotation = p.optInt("rotation", 0),
                        filter = ScanFilter.fromName(p.optString("filter")),
                        strength = p.optInt("strength", 100).coerceIn(0, 100),
                        revision = p.optLong("revision", 0L)
                    )
                }
                if (pages.isEmpty()) null
                else ScanDocument(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    createdAt = o.getLong("createdAt"),
                    updatedAt = o.getLong("updatedAt"),
                    pages = pages
                )
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.updatedAt }
    }
}
