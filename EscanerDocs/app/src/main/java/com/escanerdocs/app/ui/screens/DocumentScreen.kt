package com.escanerdocs.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.escanerdocs.app.data.DocumentRepository
import com.escanerdocs.app.data.ScanFilter
import com.escanerdocs.app.data.ScanSession
import com.escanerdocs.app.processing.OcrHelper
import com.escanerdocs.app.ui.components.BusyOverlay
import com.escanerdocs.app.ui.components.ConfirmDialog
import com.escanerdocs.app.ui.components.PageImage
import com.escanerdocs.app.ui.components.RenameDialog
import com.escanerdocs.app.ui.components.rememberGalleryImporter
import com.escanerdocs.app.util.Exporter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(
    docId: String,
    justScanned: Boolean,
    onBack: () -> Unit,
    onRecrop: (pageId: String) -> Unit,
    onAddFromCamera: () -> Unit,
    onPagesImported: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val docs by DocumentRepository.documents.collectAsStateWithLifecycle()
    val doc = docs.firstOrNull { it.id == docId }

    if (doc == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val pageCount by rememberUpdatedState(doc.pages.size)
    val pagerState = rememberPagerState { pageCount }
    val currentIndex = pagerState.currentPage.coerceIn(0, doc.pages.lastIndex)
    val page = doc.pages[currentIndex]

    var showExport by rememberSaveable { mutableStateOf(false) }
    // Después de un escaneo se muestran los pasos: 2 = revisar, 3 = guardar/compartir.
    var showStepHint by rememberSaveable { mutableStateOf(justScanned) }
    var showMenu by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf(false) }
    var confirmDeleteDoc by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var ocrText by remember { mutableStateOf<String?>(null) }

    val importer = rememberGalleryImporter(targetDocId = docId) { onPagesImported() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        Modifier.clickable { showRename = true },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Edit, contentDescription = "Renombrar", modifier = Modifier.size(18.dp))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showAddMenu = true }) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = "Agregar páginas")
                        }
                        DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Agregar con la cámara") },
                                leadingIcon = { Icon(Icons.Default.PhotoCamera, null) },
                                onClick = {
                                    showAddMenu = false
                                    ScanSession.start(docId)
                                    onAddFromCamera()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Agregar desde la galería") },
                                leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) },
                                onClick = {
                                    showAddMenu = false
                                    importer.launch()
                                }
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Más opciones")
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Cambiar nombre") }, onClick = {
                                showMenu = false; showRename = true
                            })
                            DropdownMenuItem(text = { Text("Duplicar documento") }, onClick = {
                                showMenu = false
                                scope.launch {
                                    DocumentRepository.duplicate(docId)
                                    Toast.makeText(context, "Copia creada", Toast.LENGTH_SHORT).show()
                                }
                            })
                            DropdownMenuItem(text = { Text("Eliminar documento") }, onClick = {
                                showMenu = false; confirmDeleteDoc = true
                            })
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 10.dp)
                ) {
                    // Filtros
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ScanFilter.entries.forEach { f ->
                            FilterChip(
                                selected = page.filter == f,
                                onClick = {
                                    if (page.filter != f) scope.launch {
                                        DocumentRepository.updatePage(docId, page.copy(filter = f))
                                    }
                                },
                                label = { Text(f.label) }
                            )
                        }
                        if (doc.pages.size > 1) {
                            TextButton(onClick = {
                                scope.launch {
                                    DocumentRepository.setFilterForAll(docId, page.filter, page.strength)
                                    Toast.makeText(context, "Filtro e intensidad aplicados a todas las páginas", Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("Aplicar a todas") }
                        }
                    }
                    // Intensidad del filtro (0–100 %). Se aplica al soltar la barra.
                    if (page.filter != ScanFilter.ORIGINAL) {
                        var sliderValue by remember(page.id, page.strength) {
                            mutableFloatStateOf(page.strength.toFloat())
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Intensidad", style = MaterialTheme.typography.labelMedium)
                            Slider(
                                value = sliderValue,
                                onValueChange = { sliderValue = it },
                                valueRange = 0f..100f,
                                steps = 19,
                                onValueChangeFinished = {
                                    val v = sliderValue.roundToInt()
                                    if (v != page.strength) scope.launch {
                                        DocumentRepository.updatePage(docId, page.copy(strength = v))
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp)
                            )
                            Text(
                                "${sliderValue.roundToInt()} %",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.width(44.dp)
                            )
                        }
                    }
                    // Herramientas
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        DocTool(Icons.Default.Crop, "Cortar\nmanualmente") { onRecrop(page.id) }
                        DocTool(Icons.Default.RotateRight, "Rotar") {
                            scope.launch {
                                DocumentRepository.updatePage(docId, page.copy(rotation = (page.rotation + 90) % 360))
                            }
                        }
                        DocTool(Icons.Default.TextFields, "Texto") {
                            scope.launch {
                                busy = "Reconociendo texto…"
                                try {
                                    val bmp = DocumentRepository.loadRendered(docId, page, 2400)
                                        ?: error("No se pudo leer la página")
                                    val text = OcrHelper.recognize(bmp)
                                    ocrText = text.ifBlank { "" }
                                } catch (e: Exception) {
                                    Toast.makeText(context, "No se pudo reconocer el texto", Toast.LENGTH_SHORT).show()
                                } finally {
                                    busy = null
                                }
                            }
                        }
                        DocTool(Icons.Default.ChevronLeft, "Mover", enabled = currentIndex > 0) {
                            scope.launch {
                                DocumentRepository.movePage(docId, page.id, -1)
                                pagerState.animateScrollToPage(currentIndex - 1)
                            }
                        }
                        DocTool(Icons.Default.ChevronRight, "Mover", enabled = currentIndex < doc.pages.lastIndex) {
                            scope.launch {
                                DocumentRepository.movePage(docId, page.id, 1)
                                pagerState.animateScrollToPage(currentIndex + 1)
                            }
                        }
                        DocTool(Icons.Default.Delete, "Borrar") { confirmDeletePage = true }
                    }
                    Button(
                        onClick = { showExport = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .heightIn(min = 52.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (justScanned) "Siguiente: Guardar / Compartir" else "Guardar / Compartir",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(Modifier.fillMaxSize()) {
                if (showStepHint) {
                    StepHint(
                        title = "Paso 2 de 3 · Revisa el resultado",
                        text = "Cambia el filtro o su intensidad, o usa «Cortar manualmente» si el recorte no quedó bien. " +
                            "Cuando esté listo, toca «Siguiente: Guardar / Compartir».",
                        onClose = { showStepHint = false }
                    )
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    pageSpacing = 16.dp,
                    key = { doc.pages.getOrNull(it)?.id ?: it }
                ) { i ->
                    val p = doc.pages.getOrNull(i) ?: return@HorizontalPager
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PageImage(
                            docId = docId,
                            page = p,
                            maxSide = 1600,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Text(
                    "Página ${currentIndex + 1} de ${doc.pages.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )

                if (doc.pages.size > 1) {
                    val listState = rememberLazyListState()
                    LaunchedEffect(currentIndex) { listState.animateScrollToItem(currentIndex) }
                    LazyRow(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(doc.pages, key = { _, p -> p.id }) { i, p ->
                            val selected = i == currentIndex
                            Box(
                                Modifier
                                    .size(width = 52.dp, height = 68.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(
                                        if (selected) 2.5.dp else 1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .background(Color.White)
                                    .clickable { scope.launch { pagerState.animateScrollToPage(i) } }
                            ) {
                                PageImage(docId, p, maxSide = 240, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                Text(
                                    "${i + 1}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(topStart = 6.dp))
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
            busy?.let { BusyOverlay(it) }
            if (importer.busy) BusyOverlay("Importando fotos…")
        }
    }

    if (showExport) {
        ExportSheet(
            doc = doc,
            stepLabel = if (justScanned) "Paso 3 de 3 · Elige formato y destino" else null,
            onDismiss = { showExport = false }
        )
    }

    if (showRename) {
        RenameDialog(doc.name, onDismiss = { showRename = false }) { name ->
            showRename = false
            scope.launch { DocumentRepository.rename(docId, name) }
        }
    }

    if (confirmDeletePage) {
        ConfirmDialog(
            title = "¿Borrar esta página?",
            message = if (doc.pages.size == 1) "Es la única página: se borrará todo el documento." else "La página ${currentIndex + 1} se eliminará del documento.",
            confirmText = "Borrar",
            onDismiss = { confirmDeletePage = false },
            onConfirm = {
                confirmDeletePage = false
                scope.launch { DocumentRepository.deletePage(docId, page.id) }
            }
        )
    }

    if (confirmDeleteDoc) {
        ConfirmDialog(
            title = "¿Eliminar documento?",
            message = "Se borrará \"${doc.name}\" con sus ${doc.pages.size} páginas. Lo que ya guardaste en la galería o compartiste no se borra.",
            confirmText = "Eliminar",
            onDismiss = { confirmDeleteDoc = false },
            onConfirm = {
                confirmDeleteDoc = false
                scope.launch { DocumentRepository.deleteDocument(docId) }
            }
        )
    }

    ocrText?.let { text ->
        OcrDialog(
            text = text,
            onDismiss = { ocrText = null },
            onShare = { Exporter.shareText(context, text, doc.name) }
        )
    }
}

@Composable
private fun StepHint(title: String, text: String, onClose: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun DocTool(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label)
            Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun OcrDialog(text: String, onDismiss: () -> Unit, onShare: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Texto reconocido") },
        text = {
            if (text.isBlank()) {
                Text("No se encontró texto en esta página.")
            } else {
                Box(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        },
        confirmButton = {
            Row {
                if (text.isNotBlank()) {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(context, "Texto copiado", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copiar")
                    }
                    TextButton(onClick = onShare) { Text("Compartir") }
                }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        }
    )
}
