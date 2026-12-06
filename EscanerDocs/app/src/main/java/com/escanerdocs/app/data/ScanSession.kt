package com.escanerdocs.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import java.util.UUID

/** Una imagen capturada/importada que espera a que el usuario confirme el recorte. */
data class SessionItem(
    val file: File,
    val quad: Quad? = null,
    val rotation: Int = 0
)

/**
 * Estado temporal de un escaneo en curso (entre la cámara/galería y la pantalla de recorte).
 * Si [targetDocId] no es null, las páginas se agregan a ese documento en lugar de crear uno nuevo.
 */
object ScanSession {
    var targetDocId: String? = null
    val items = mutableStateListOf<SessionItem>()

    fun start(targetDocId: String?) {
        clear()
        this.targetDocId = targetDocId
    }

    fun clear() {
        items.forEach { it.file.delete() }
        items.clear()
        targetDocId = null
    }

    /** Archivo nuevo en la caché para una captura. */
    fun newTempFile(context: Context, suffix: String = ".jpg"): File {
        val dir = File(context.cacheDir, "session").apply { mkdirs() }
        return File(dir, UUID.randomUUID().toString() + suffix)
    }

    /** Libera la lista sin borrar los archivos (ya se movieron al documento). */
    fun finishWithoutDeleting() {
        items.clear()
        targetDocId = null
    }
}
