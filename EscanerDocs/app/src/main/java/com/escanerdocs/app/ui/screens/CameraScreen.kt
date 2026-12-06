package com.escanerdocs.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.escanerdocs.app.data.ScanSession
import com.escanerdocs.app.data.SessionItem
import com.escanerdocs.app.processing.ImageUtils
import com.escanerdocs.app.ui.components.BusyOverlay
import com.escanerdocs.app.ui.components.ConfirmDialog
import com.escanerdocs.app.ui.components.rememberGalleryImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class FlashSetting { OFF, AUTO, ON, TORCH }

/**
 * Cámara en modo "lote": se pueden tomar varias fotos seguidas y luego recortarlas todas.
 */
@Composable
fun CameraScreen(onDone: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    var confirmExit by remember { mutableStateOf(false) }
    val exit: () -> Unit = {
        if (ScanSession.items.isEmpty()) {
            onCancel()
        } else {
            confirmExit = true
        }
    }
    BackHandler { exit() }

    val importer = rememberGalleryImporter(targetDocId = ScanSession.targetDocId, keepSession = true) { onDone() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (hasPermission) {
            CameraContent(onDone = onDone, onClose = exit, onGallery = importer.launch)
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Para escanear con la cámara la app necesita permiso para usarla.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Dar permiso")
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = importer.launch) { Text("Usar fotos de la galería") }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { exit() }) { Text("Volver") }
            }
        }
        if (importer.busy) BusyOverlay("Importando fotos…")
    }

    if (confirmExit) {
        ConfirmDialog(
            title = "¿Descartar fotos?",
            message = "Se perderán las ${ScanSession.items.size} fotos tomadas en este escaneo.",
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

@Composable
private fun CameraContent(onDone: () -> Unit, onClose: () -> Unit, onGallery: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF)
            .build()
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var flash by remember { mutableStateOf(FlashSetting.OFF) }
    var capturing by remember { mutableIntStateOf(0) }
    val shutterFlash = remember { Animatable(0f) }

    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                p.unbindAll()
                camera = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
            } catch (e: Exception) {
                Toast.makeText(context, "No se pudo abrir la cámara", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            provider?.unbindAll()
        }
    }

    // Aplica el modo de flash / linterna.
    LaunchedEffect(flash, camera) {
        val cam = camera ?: return@LaunchedEffect
        imageCapture.flashMode = when (flash) {
            FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
            FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_OFF
        }
        if (cam.cameraInfo.hasFlashUnit()) cam.cameraControl.enableTorch(flash == FlashSetting.TORCH)
    }

    fun takePhoto() {
        val raw = ScanSession.newTempFile(context, ".raw.jpg")
        previewView.display?.rotation?.let { imageCapture.targetRotation = it }
        capturing++
        scope.launch {
            shutterFlash.snapTo(0.7f)
            shutterFlash.animateTo(0f, tween(250))
        }
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(raw).build(),
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    scope.launch {
                        val finalFile = ScanSession.newTempFile(context)
                        val ok = withContext(Dispatchers.IO) {
                            try {
                                ImageUtils.normalizeInto(raw, finalFile)
                            } catch (e: Exception) {
                                false
                            } finally {
                                raw.delete()
                            }
                        }
                        if (ok) ScanSession.items.add(SessionItem(finalFile))
                        else Toast.makeText(context, "No se pudo guardar la foto", Toast.LENGTH_SHORT).show()
                        capturing--
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    raw.delete()
                    capturing--
                    Toast.makeText(context, "Error al tomar la foto", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        Box(
            Modifier
                .fillMaxSize()
                .background(Color.White.copy(alpha = shutterFlash.value))
        )

        // Barra superior
        Row(
            Modifier
                .fillMaxWidth()
                .systemBarsPadding()
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = Color.White)
            }
            Text(
                "Enfoca el documento sobre un fondo que contraste",
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            IconButton(onClick = {
                flash = FlashSetting.entries[(flash.ordinal + 1) % FlashSetting.entries.size]
            }) {
                val icon = when (flash) {
                    FlashSetting.OFF -> Icons.Default.FlashOff
                    FlashSetting.AUTO -> Icons.Default.FlashAuto
                    FlashSetting.ON -> Icons.Default.FlashOn
                    FlashSetting.TORCH -> Icons.Default.FlashlightOn
                }
                Icon(icon, contentDescription = "Flash", tint = Color.White)
            }
        }

        // Barra inferior
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.35f))
                .systemBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Galería o miniatura de la última foto
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                val last = ScanSession.items.lastOrNull()
                if (last == null) {
                    IconButton(onClick = onGallery, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "Galería", tint = Color.White)
                    }
                } else {
                    BadgedBox(badge = { Badge { Text(ScanSession.items.size.toString()) } }) {
                        LastThumbnail(last)
                    }
                }
            }

            // Disparador
            Box(
                Modifier
                    .size(78.dp)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(enabled = camera != null) { takePhoto() },
                contentAlignment = Alignment.Center
            ) {
                if (capturing > 0) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            }

            Box(Modifier.size(width = 96.dp, height = 56.dp), contentAlignment = Alignment.Center) {
                if (ScanSession.items.isNotEmpty()) {
                    Button(onClick = onDone, enabled = capturing == 0) {
                        Text("Listo", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun LastThumbnail(item: SessionItem) {
    val thumb by produceState<ImageBitmap?>(null, item.file) {
        value = withContext(Dispatchers.IO) { ImageUtils.decodeFile(item.file, 200)?.asImageBitmap() }
    }
    Box(
        Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(2.dp, Color.White, RoundedCornerShape(8.dp))
            .background(Color.DarkGray)
    ) {
        thumb?.let {
            Image(it, contentDescription = "Última foto", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
