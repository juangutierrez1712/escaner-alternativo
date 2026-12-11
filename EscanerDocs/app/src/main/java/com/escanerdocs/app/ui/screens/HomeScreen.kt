package com.escanerdocs.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.escanerdocs.app.data.DocumentRepository
import com.escanerdocs.app.data.Prefs
import com.escanerdocs.app.data.ScanDocument
import com.escanerdocs.app.data.ScanFilter
import com.escanerdocs.app.data.ScanSession
import com.escanerdocs.app.ui.components.BusyOverlay
import com.escanerdocs.app.ui.components.ConfirmDialog
import com.escanerdocs.app.ui.components.PageImage
import com.escanerdocs.app.ui.components.RenameDialog
import com.escanerdocs.app.ui.components.rememberGalleryImporter
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenDocument: (String) -> Unit,
    onScanCamera: () -> Unit,
    onImportedFromGallery: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val docs by DocumentRepository.documents.collectAsStateWithLifecycle()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ScanDocument?>(null) }
    var deleteTarget by remember { mutableStateOf<ScanDocument?>(null) }

    val importer = rememberGalleryImporter(targetDocId = null) { onImportedFromGallery() }

    val visible = if (query.isBlank()) docs else docs.filter { it.name.contains(query.trim(), ignoreCase = true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Buscar por nombre") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text("Escáner Docs", fontWeight = FontWeight.SemiBold)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        searching = !searching
                        if (!searching) query = ""
                    }) {
                        Icon(if (searching) Icons.Default.Close else Icons.Default.Search, contentDescription = "Buscar")
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Ajustes")
                    }
                }
            )
        },
        bottomBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ExtendedFloatingActionButton(
                    onClick = importer.launch,
                    icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                    text = { Text("Galería") },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.weight(1f)
                )
                ExtendedFloatingActionButton(
                    onClick = {
                        ScanSession.start(null)
                        onScanCamera()
                    },
                    icon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                    text = { Text("Escanear") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (visible.isEmpty()) {
                EmptyState(hasDocs = docs.isNotEmpty())
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visible, key = { it.id }) { doc ->
                        DocumentCard(
                            doc = doc,
                            onClick = { onOpenDocument(doc.id) },
                            onRename = { renameTarget = doc },
                            onDuplicate = { scope.launch { DocumentRepository.duplicate(doc.id) } },
                            onDelete = { deleteTarget = doc }
                        )
                    }
                }
            }
            if (importer.busy) BusyOverlay("Importando fotos…")
        }
    }

    renameTarget?.let { doc ->
        RenameDialog(doc.name, onDismiss = { renameTarget = null }) { name ->
            renameTarget = null
            scope.launch { DocumentRepository.rename(doc.id, name) }
        }
    }
    deleteTarget?.let { doc ->
        ConfirmDialog(
            title = "¿Eliminar documento?",
            message = "Se borrará \"${doc.name}\". Lo que ya guardaste en la galería o compartiste no se borra.",
            confirmText = "Eliminar",
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                scope.launch { DocumentRepository.deleteDocument(doc.id) }
            }
        )
    }
    if (showSettings) SettingsDialog { showSettings = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentCard(
    doc: ScanDocument,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val date = remember(doc.updatedAt) {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(doc.updatedAt))
    }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 60.dp, height = 78.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
            ) {
                PageImage(
                    docId = doc.id,
                    page = doc.pages.first(),
                    maxSide = 300,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    doc.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "${doc.pages.size} ${if (doc.pages.size == 1) "página" else "páginas"} · $date",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Opciones")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Cambiar nombre") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Duplicar") }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Eliminar") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun EmptyState(hasDocs: Boolean) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.Description,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            if (hasDocs) "Ningún documento coincide con la búsqueda."
            else "Aún no tienes escaneos.\nToca «Escanear» para usar la cámara o «Galería» para elegir fotos que ya tengas.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!hasDocs) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Todo funciona sin internet: tus documentos se quedan en tu teléfono.",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var filter by remember { mutableStateOf(prefs.defaultFilter) }
    var autoDetect by remember { mutableStateOf(prefs.autoDetect) }
    var reviewCrop by remember { mutableStateOf(prefs.reviewCropAfterScan) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustes") },
        text = {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { autoDetect = !autoDetect; prefs.autoDetect = autoDetect },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Detectar bordes automáticamente", modifier = Modifier.weight(1f))
                    Switch(checked = autoDetect, onCheckedChange = { autoDetect = it; prefs.autoDetect = it })
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clickable { reviewCrop = !reviewCrop; prefs.reviewCropAfterScan = reviewCrop },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Revisar el recorte de cada página al escanear")
                        Text(
                            "Si está apagado, la app recorta sola. Siempre puedes usar «Cortar manualmente».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = reviewCrop, onCheckedChange = { reviewCrop = it; prefs.reviewCropAfterScan = it })
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Filtro inicial para páginas nuevas", style = MaterialTheme.typography.labelLarge)
                ScanFilter.entries.forEach { f ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = filter == f, onClick = { filter = f; prefs.defaultFilter = f })
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = filter == f, onClick = { filter = f; prefs.defaultFilter = f })
                        Text(f.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } }
    )
}
