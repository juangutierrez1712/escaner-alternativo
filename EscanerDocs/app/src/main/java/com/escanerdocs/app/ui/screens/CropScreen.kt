package com.escanerdocs.app.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.escanerdocs.app.data.DocumentRepository
import com.escanerdocs.app.data.PendingPage
import com.escanerdocs.app.data.Prefs
import com.escanerdocs.app.data.Quad
import com.escanerdocs.app.data.ScanSession
import com.escanerdocs.app.processing.DocumentProcessor
import com.escanerdocs.app.processing.ImageUtils
import com.escanerdocs.app.ui.components.BusyOverlay
import com.escanerdocs.app.ui.components.ConfirmDialog
import com.escanerdocs.app.ui.components.CropView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREVIEW_MAX_SIDE = 1600

/** Recorte de todas las fotos del escaneo en curso, una por una. */
@Composable
fun CropSessionScreen(onFinished: (docId: String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    val items = ScanSession.items

    var index by rememberSaveable { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    // Evita que, al vaciar la sesión tras crear el documento, se interprete como "cancelar".
    var finished by remember { mutableStateOf(false) }

    BackHandler { if (!finished) confirmExit = true }

    if (items.isEmpty()) {
        if (!finished) LaunchedEffect(Unit) { onCancel() }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF15181A))
        )
        return
    }
    // Recorta todas las páginas: las que ya revisó el usuario usan su recorte,
    // las demás se detectan automáticamente. Si no se detecta la hoja, se deja la foto completa.
    fun finish() {
        if (busy) return
        scope.launch {
            busy = true
            try {
                val results = withContext(Dispatchers.Default) {
                    items.toList().map { entry ->
                        var detectedOk = true
                        val quad = entry.quad ?: if (!prefs.autoDetect) Quad.FULL else run {
                            val small = ImageUtils.decodeFile(entry.file, 1200)
                            val q = small?.let { b -> DocumentProcessor.detectDocument(b) }
                            small?.recycle()
                            if (q == null) detectedOk = false
                            q ?: Quad.FULL
                        }
                        PendingPage(entry.file, quad, entry.rotation, prefs.defaultFilter) to detectedOk
                    }
                }
                val pending = results.map { it.first }
                val failed = results.count { !it.second }
                val target = ScanSession.targetDocId
                val docId = if (target != null && DocumentRepository.get(target) != null) {
                    DocumentRepository.addPages(target, pending)
                    target
                } else {
                    DocumentRepository.createDocument(pending).id
                }
                finished = true
                ScanSession.finishWithoutDeleting()
                if (failed > 0) {
                    val msg = if (failed == 1) "En 1 página no se encontró el borde de la hoja"
                    else "En $failed páginas no se encontró el borde de la hoja"
                    Toast.makeText(context, "$msg. Usa «Cortar manualmente» para ajustarla.", Toast.LENGTH_LONG).show()
                }
                onFinished(docId)
            } catch (e: Exception) {
                busy = false
                Toast.makeText(context, "No se pudo crear el documento: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // Modo automático (por defecto): no se muestra la pantalla de recorte.
    val autoMode = remember { !prefs.reviewCropAfterScan }
    if (autoMode) {
        LaunchedEffect(Unit) { finish() }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF15181A))
        ) {
            BusyOverlay(
                if (items.size == 1) "Detectando bordes y recortando…"
                else "Detectando bordes y recortando ${items.size} páginas…"
            )
        }
        return
    }

    val idx = index.coerceIn(0, items.lastIndex)
    val item = items[idx]

    val bitmap by produceState<Bitmap?>(null, item.file) {
        value = withContext(Dispatchers.IO) { ImageUtils.decodeFile(item.file, PREVIEW_MAX_SIDE) }
    }

    // Detección automática la primera vez que se ve cada foto.
    LaunchedEffect(item.file, bitmap) {
        val bmp = bitmap ?: return@LaunchedEffect
        if (item.quad != null) return@LaunchedEffect
        val detected = if (prefs.autoDetect) {
            withContext(Dispatchers.Default) { DocumentProcessor.detectDocument(bmp) }
        } else null
        val i = items.indexOfFirst { it.file == item.file }
        if (i >= 0 && items[i].quad == null) items[i] = items[i].copy(quad = detected ?: Quad.inset())
    }

    val isLast = idx == items.lastIndex
    val finishAllButton: @Composable () -> Unit = {
        TextButton(onClick = { finish() }) { Text("Terminar todo") }
    }
    CropScaffold(
        title = "Recortar ${idx + 1} de ${items.size}",
        navIcon = Icons.Default.Close,
        onNav = { confirmExit = true },
        topAction = if (items.size > 1) finishAllButton else null,
        bitmap = bitmap,
        quad = item.quad,
        onQuadChange = { q ->
            val i = items.indexOfFirst { it.file == item.file }
            if (i >= 0) items[i] = items[i].copy(quad = q)
        },
        onAuto = auto@{
            val bmp = bitmap ?: return@auto
            scope.launch {
                val q = withContext(Dispatchers.Default) { DocumentProcessor.detectDocument(bmp) }
                if (q == null) Toast.makeText(context, "No se detectó el documento; ajusta las esquinas a mano", Toast.LENGTH_SHORT).show()
                val i = items.indexOfFirst { it.file == item.file }
                if (i >= 0) items[i] = items[i].copy(quad = q ?: Quad.inset())
            }
        },
        onFull = {
            val i = items.indexOfFirst { it.file == item.file }
            if (i >= 0) items[i] = items[i].copy(quad = Quad.FULL)
        },
        extraAction = {
            ToolButton(Icons.Default.Delete, "Quitar") {
                val removed = items.removeAt(idx)
                removed.file.delete()
                if (index > items.lastIndex) index = (items.lastIndex).coerceAtLeast(0)
            }
        },
        primaryLabel = if (isLast) "Terminar" else "Siguiente",
        onPrimary = {
            if (isLast) {
                finish()
            } else {
                index = idx + 1
            }
        },
        secondaryLabel = if (idx > 0) "Anterior" else null,
        onSecondary = { index = idx - 1 },
        busy = busy
    )

    if (confirmExit) {
        ConfirmDialog(
            title = "¿Cancelar escaneo?",
            message = "Se descartarán las ${items.size} imágenes de este escaneo.",
            confirmText = "Descartar",
            onDismiss = { confirmExit = false },
            onConfirm = {
                confirmExit = false
                ScanSession.clear()
                onCancel()
            }
        )
    }
}

/** Volver a recortar una página que ya está en un documento. */
@Composable
fun RecropScreen(docId: String, pageId: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val page = remember { DocumentRepository.get(docId)?.pages?.firstOrNull { it.id == pageId } }
    if (page == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    var quad by remember { mutableStateOf(page.quad) }
    var busy by remember { mutableStateOf(false) }

    val bitmap by produceState<Bitmap?>(null, pageId) {
        value = withContext(Dispatchers.IO) {
            ImageUtils.decodeFile(DocumentRepository.originalFile(docId, pageId), PREVIEW_MAX_SIDE)
        }
    }

    CropScaffold(
        title = "Cortar manualmente",
        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
        onNav = onDone,
        topAction = null,
        bitmap = bitmap,
        quad = quad,
        onQuadChange = { quad = it },
        onAuto = auto@{
            val bmp = bitmap ?: return@auto
            scope.launch {
                val q = withContext(Dispatchers.Default) { DocumentProcessor.detectDocument(bmp) }
                if (q == null) {
                    Toast.makeText(context, "No se detectó el documento", Toast.LENGTH_SHORT).show()
                } else {
                    quad = q
                }
            }
        },
        onFull = { quad = Quad.FULL },
        extraAction = null,
        primaryLabel = "Aplicar",
        onPrimary = {
            scope.launch {
                busy = true
                DocumentRepository.updatePage(docId, page.copy(quad = quad))
                onDone()
            }
        },
        secondaryLabel = null,
        onSecondary = {},
        busy = busy
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CropScaffold(
    title: String,
    navIcon: ImageVector,
    onNav: () -> Unit,
    topAction: (@Composable () -> Unit)?,
    bitmap: Bitmap?,
    quad: Quad?,
    onQuadChange: (Quad) -> Unit,
    onAuto: () -> Unit,
    onFull: () -> Unit,
    extraAction: (@Composable RowScope.() -> Unit)?,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String?,
    onSecondary: () -> Unit,
    busy: Boolean
) {
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    Scaffold(
        containerColor = Color(0xFF15181A),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onNav) { Icon(navIcon, contentDescription = "Volver") }
                },
                actions = { topAction?.invoke() },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF15181A),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                )
            )
        },
        bottomBar = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF15181A))
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ToolButton(Icons.Default.AutoFixHigh, "Auto detectar", onClick = onAuto)
                    ToolButton(Icons.Default.Fullscreen, "Imagen completa", onClick = onFull)
                    extraAction?.invoke(this)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (secondaryLabel != null) {
                        TextButton(onClick = onSecondary, modifier = Modifier.weight(1f)) {
                            Text(secondaryLabel, color = Color.White)
                        }
                    }
                    Button(onClick = onPrimary, modifier = Modifier.weight(1f), enabled = quad != null && !busy) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Text("  $primaryLabel")
                    }
                }
            }
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center
        ) {
            if (image == null || quad == null) {
                CircularProgressIndicator()
            } else {
                CropView(image = image, quad = quad, onQuadChange = onQuadChange, modifier = Modifier.fillMaxSize())
            }
            if (busy) BusyOverlay("Procesando páginas…")
        }
    }
}

@Composable
fun ToolButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label, tint = if (enabled) Color.White else Color.Gray)
            Text(
                label,
                color = if (enabled) Color.White else Color.Gray,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center
            )
        }
    }
}
