package com.escanerdocs.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.escanerdocs.app.data.ExportFormat
import com.escanerdocs.app.data.ExportQuality
import com.escanerdocs.app.data.PdfPageSize
import com.escanerdocs.app.data.Prefs
import com.escanerdocs.app.data.ScanDocument
import com.escanerdocs.app.ui.components.BusyOverlay
import com.escanerdocs.app.util.ExportOptions
import com.escanerdocs.app.util.Exporter
import com.escanerdocs.app.util.ShareTarget
import kotlinx.coroutines.launch
import java.io.File

/** Hoja inferior para elegir formato, guardar en el teléfono o compartir. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(doc: ScanDocument, stepLabel: String? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var format by remember { mutableStateOf(prefs.exportFormat) }
    var pageSize by remember { mutableStateOf(prefs.pageSize) }
    var quality by remember { mutableStateOf(prefs.quality) }
    var margins by remember { mutableStateOf(prefs.pdfMargins) }
    var cameraRoll by remember { mutableStateOf(prefs.saveToCameraRoll) }
    var pdfAlsoImages by remember { mutableStateOf(prefs.pdfAlsoImages) }
    var busy by remember { mutableStateOf<String?>(null) }
    var cache by remember { mutableStateOf<Pair<String, List<File>>?>(null) }

    fun options() = ExportOptions(format, pageSize, quality, margins)

    suspend fun filesFor(opts: ExportOptions): List<File> {
        val key = "${doc.id}|${doc.updatedAt}|$opts"
        cache?.let { (k, files) -> if (k == key && files.all { it.exists() }) return files }
        val built = Exporter.buildFiles(context, doc, opts)
        cache = key to built
        return built
    }

    fun doSave() {
        scope.launch {
            busy = "Guardando…"
            try {
                val opts = options()
                val where = Exporter.saveToDevice(context, filesFor(opts), opts.format, cameraRoll)
                var msg = "Guardado en $where"
                if (opts.format == ExportFormat.PDF && pdfAlsoImages) {
                    val imgs = filesFor(opts.copy(format = ExportFormat.JPG))
                    Exporter.saveToDevice(context, imgs, ExportFormat.JPG, cameraRoll)
                    msg += " y las páginas en la galería"
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, "No se pudo guardar: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                busy = null
            }
        }
    }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) doSave()
        else Toast.makeText(context, "Sin permiso de almacenamiento no se puede guardar", Toast.LENGTH_LONG).show()
    }

    fun save() {
        val needs = Exporter.needsLegacyPermission() && ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) != PackageManager.PERMISSION_GRANTED
        if (needs) storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else doSave()
    }

    fun share(target: ShareTarget?) {
        scope.launch {
            busy = "Preparando archivo…"
            try {
                var opts = options()
                if (target != null && !target.acceptsPdf && opts.format == ExportFormat.PDF) {
                    opts = opts.copy(format = ExportFormat.JPG)
                    Toast.makeText(
                        context,
                        "${target.label} no acepta PDF: se compartirán las páginas como imágenes JPG",
                        Toast.LENGTH_LONG
                    ).show()
                }
                val files = filesFor(opts)
                busy = null
                val result = Exporter.share(context, files, opts.format.mime, doc.name, target)
                val label = target?.label ?: ""
                when (result) {
                    Exporter.ShareResult.NOT_INSTALLED -> Toast.makeText(
                        context, "$label no está instalada en este teléfono", Toast.LENGTH_LONG
                    ).show()
                    Exporter.ShareResult.NOT_SUPPORTED -> Toast.makeText(
                        context,
                        if (files.size > 1) "$label no acepta varios archivos a la vez. Prueba con PDF o con «Más apps»."
                        else "$label no acepta este tipo de archivo. Prueba con «Más apps».",
                        Toast.LENGTH_LONG
                    ).show()
                    Exporter.ShareResult.OK -> Unit
                }
            } catch (e: Exception) {
                Toast.makeText(context, "No se pudo compartir: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                busy = null
            }
        }
    }

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
        if (uri != null) {
            scope.launch {
                busy = "Guardando…"
                try {
                    val files = filesFor(options())
                    Exporter.copyToUri(context, files.first(), uri)
                    Toast.makeText(context, "Archivo guardado", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "No se pudo guardar: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    busy = null
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Box {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                if (stepLabel != null) {
                    Text(
                        stepLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(doc.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "${doc.pages.size} ${if (doc.pages.size == 1) "página" else "páginas"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SectionTitle("Formato")
                ChipRow {
                    ExportFormat.entries.forEach { f ->
                        FilterChip(
                            selected = format == f,
                            onClick = { format = f; prefs.exportFormat = f },
                            label = { Text(f.label) }
                        )
                    }
                }
                if (format != ExportFormat.PDF && doc.pages.size > 1) {
                    Hint("Se creará una imagen por cada página (${doc.pages.size} archivos).")
                }

                if (format == ExportFormat.PDF) {
                    SectionTitle("Tamaño de hoja")
                    ChipRow {
                        PdfPageSize.entries.forEach { s ->
                            FilterChip(
                                selected = pageSize == s,
                                onClick = { pageSize = s; prefs.pageSize = s },
                                label = { Text(s.label) }
                            )
                        }
                    }
                    if (pageSize != PdfPageSize.FIT) {
                        SwitchRow("Márgenes blancos", margins) { margins = it; prefs.pdfMargins = it }
                    }
                }

                SectionTitle("Calidad")
                ChipRow {
                    ExportQuality.entries.forEach { q ->
                        FilterChip(
                            selected = quality == q,
                            onClick = { quality = q; prefs.quality = q },
                            label = { Text(q.label) }
                        )
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 16.dp))

                Text("Guardar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SwitchRow(
                    "Imágenes en el carrete de la cámara (si lo apagas, van al álbum \"EscanerDocs\")",
                    cameraRoll
                ) { cameraRoll = it; prefs.saveToCameraRoll = it }
                if (format == ExportFormat.PDF) {
                    SwitchRow("Guardar también las páginas como fotos en la galería", pdfAlsoImages) {
                        pdfAlsoImages = it; prefs.pdfAlsoImages = it
                    }
                    Hint("El PDF se guarda en Descargas/EscanerDocs (la galería no muestra archivos PDF).")
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { save() }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.SaveAlt, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Guardar en el teléfono")
                    }
                    if (format == ExportFormat.PDF || doc.pages.size == 1) {
                        OutlinedButton(onClick = {
                            saveAs.launch("${Exporter.sanitize(doc.name)}.${format.extension}")
                        }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Guardar en…")
                        }
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 16.dp))

                Text("Compartir", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                val targets: List<ShareTarget?> = ShareTarget.entries + listOf(null)
                targets.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { t ->
                            ShareButton(target = t, modifier = Modifier.weight(1f)) { share(t) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
            busy?.let { BusyOverlay(it) }
        }
    }
}

@Composable
private fun ShareButton(target: ShareTarget?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val appIcon: ImageBitmap? = remember(target) {
        val pkg = target?.let { Exporter.installedPackage(context, it) } ?: return@remember null
        try {
            context.packageManager.getApplicationIcon(pkg).toBitmap(144, 144).asImageBitmap()
        } catch (e: Exception) {
            null
        }
    }
    val installed = target == null || appIcon != null
    val fallback: ImageVector = when (target) {
        ShareTarget.GMAIL -> Icons.Default.Email
        ShareTarget.DRIVE -> Icons.Default.CloudUpload
        ShareTarget.OUTLOOK -> Icons.Default.AlternateEmail
        ShareTarget.WHATSAPP -> Icons.AutoMirrored.Filled.Chat
        ShareTarget.INSTAGRAM -> Icons.Default.PhotoCamera
        null -> Icons.Default.Share
    }
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .alpha(if (installed) 1f else 0.45f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            if (appIcon != null) {
                Image(appIcon, contentDescription = target?.label, modifier = Modifier.size(52.dp))
            } else {
                Icon(fallback, contentDescription = target?.label ?: "Más", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            target?.label ?: "Más apps",
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center
        )
        if (!installed) {
            Text("no instalada", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
