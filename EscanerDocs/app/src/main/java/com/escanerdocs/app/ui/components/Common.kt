package com.escanerdocs.app.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.produceState
import com.escanerdocs.app.data.DocumentRepository
import com.escanerdocs.app.data.ScanPage
import com.escanerdocs.app.data.ScanSession
import com.escanerdocs.app.data.SessionItem
import com.escanerdocs.app.processing.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Importador de fotos desde la galería del teléfono (selector de fotos del sistema). */
class GalleryImporter(val launch: () -> Unit, val busy: Boolean)

/**
 * @param targetDocId documento al que se agregarán las páginas (null = documento nuevo)
 * @param onReady se llama cuando las imágenes ya están en [ScanSession] listas para recortar
 */
@Composable
fun rememberGalleryImporter(targetDocId: String?, keepSession: Boolean = false, onReady: () -> Unit): GalleryImporter {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val files = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    val dest = ScanSession.newTempFile(context)
                    val ok = try {
                        ImageUtils.normalizeInto(context, uri, dest)
                    } catch (e: Exception) {
                        false
                    }
                    if (ok) dest else null
                }
            }
            busy = false
            if (files.size < uris.size) {
                Toast.makeText(context, "Algunas imágenes no se pudieron abrir", Toast.LENGTH_SHORT).show()
            }
            if (files.isNotEmpty()) {
                if (!keepSession) ScanSession.start(targetDocId)
                files.forEach { ScanSession.items.add(SessionItem(it)) }
                onReady()
            }
        }
    }
    return GalleryImporter(
        launch = {
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        busy = busy
    )
}

/** Imagen procesada de una página (se regenera sola al cambiar filtro, recorte o rotación). */
@Composable
fun PageImage(
    docId: String,
    page: ScanPage,
    maxSide: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit
) {
    val image by produceState<ImageBitmap?>(initialValue = null, docId, page.id, page.revision, maxSide) {
        value = DocumentRepository.loadRendered(docId, page, maxSide)?.asImageBitmap()
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val img = image
        if (img == null) {
            CircularProgressIndicator(Modifier.padding(16.dp))
        } else {
            Image(
                bitmap = img,
                contentDescription = "Página escaneada",
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** Capa semitransparente con indicador de progreso que bloquea los toques. */
@Composable
fun BusyOverlay(message: String = "Procesando…") {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { },
        contentAlignment = Alignment.Center
    ) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(
                Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CircularProgressIndicator()
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cambiar nombre") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("Nombre del documento") }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmText) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
