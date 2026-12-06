package com.escanerdocs.app.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import com.escanerdocs.app.data.DocumentRepository
import com.escanerdocs.app.data.ExportFormat
import com.escanerdocs.app.data.ExportQuality
import com.escanerdocs.app.data.PdfPageSize
import com.escanerdocs.app.data.ScanDocument
import com.escanerdocs.app.processing.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

data class ExportOptions(
    val format: ExportFormat,
    val pageSize: PdfPageSize,
    val quality: ExportQuality,
    val margins: Boolean
)

/** Destinos de "compartir" directos. Varios paquetes = variantes (p. ej. WhatsApp Business). */
enum class ShareTarget(val label: String, val packages: List<String>, val acceptsPdf: Boolean) {
    GMAIL("Gmail", listOf("com.google.android.gm"), true),
    DRIVE("Drive", listOf("com.google.android.apps.docs"), true),
    OUTLOOK("Outlook", listOf("com.microsoft.office.outlook"), true),
    WHATSAPP("WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b"), true),
    INSTAGRAM("Instagram", listOf("com.instagram.android"), false);
}

object Exporter {

    const val FOLDER_NAME = "EscanerDocs"

    // ------------------------------------------------------------------ generar archivos

    /** Genera los archivos finales (PDF o imágenes) en la caché, listos para guardar o compartir. */
    suspend fun buildFiles(context: Context, doc: ScanDocument, options: ExportOptions): List<File> =
        withContext(Dispatchers.IO) {
            val dir = prepareShareDir(context)
            val baseName = sanitize(doc.name)
            when (options.format) {
                ExportFormat.PDF -> listOf(buildPdf(doc, options, File(dir, "$baseName.pdf")))
                ExportFormat.JPG, ExportFormat.PNG -> doc.pages.mapIndexed { index, page ->
                    val suffix = if (doc.pages.size == 1) "" else "_" + (index + 1).toString().padStart(2, '0')
                    val file = File(dir, "$baseName$suffix.${options.format.extension}")
                    val src = DocumentRepository.renderedPage(doc.id, page)
                    val bmp = ImageUtils.decodeFile(src, options.quality.maxSide)
                        ?: error("No se pudo leer la página ${index + 1}")
                    if (options.format == ExportFormat.PNG) ImageUtils.savePng(bmp, file)
                    else ImageUtils.saveJpeg(bmp, file, options.quality.jpegQuality)
                    bmp.recycle()
                    file
                }
            }
        }

    private suspend fun buildPdf(doc: ScanDocument, options: ExportOptions, file: File): File {
        PdfWriter(file, doc.pages.size, doc.name).use { writer ->
            for (page in doc.pages) {
                val src = DocumentRepository.renderedPage(doc.id, page)
                val bmp = ImageUtils.decodeFile(src, options.quality.maxSide)
                    ?: error("No se pudo leer una página")
                val jpeg = ByteArrayOutputStream().use { bos ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, options.quality.jpegQuality, bos)
                    bos.toByteArray()
                }
                val imgW = bmp.width.toFloat()
                val imgH = bmp.height.toFloat()
                bmp.recycle()

                val (pageW, pageH) = if (options.pageSize == PdfPageSize.FIT) {
                    // Ancho A4 y alto proporcional a la imagen.
                    595f to 595f * imgH / imgW
                } else {
                    val w = options.pageSize.widthPt.toFloat()
                    val h = options.pageSize.heightPt.toFloat()
                    // Si la imagen es horizontal, la hoja también.
                    if (imgW > imgH) h to w else w to h
                }
                val margin = if (options.margins && options.pageSize != PdfPageSize.FIT) 28f else 0f
                val availW = pageW - 2 * margin
                val availH = pageH - 2 * margin
                val scale = min(availW / imgW, availH / imgH)
                val drawW = imgW * scale
                val drawH = imgH * scale
                writer.addPage(
                    PdfWriter.Page(
                        jpeg = jpeg,
                        pixelWidth = imgW.toInt(),
                        pixelHeight = imgH.toInt(),
                        pageWidthPt = pageW,
                        pageHeightPt = pageH,
                        drawX = (pageW - drawW) / 2f,
                        drawY = (pageH - drawH) / 2f,
                        drawW = drawW,
                        drawH = drawH
                    )
                )
            }
        }
        return file
    }

    private fun prepareShareDir(context: Context): File {
        val base = File(context.cacheDir, "share").apply { mkdirs() }
        // Limpia exportaciones de más de 1 hora (las apps receptoras ya las habrán copiado).
        val limit = System.currentTimeMillis() - 60 * 60 * 1000L
        base.listFiles()?.forEach { if (it.lastModified() < limit) it.deleteRecursively() }
        return File(base, System.currentTimeMillis().toString()).apply { mkdirs() }
    }

    fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().ifBlank { "Escaneo" }.take(80)

    // ------------------------------------------------------------------ guardar en el teléfono

    /** En Android 9 o anterior se necesita permiso de almacenamiento para guardar. */
    fun needsLegacyPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    /**
     * Guarda en el almacenamiento público:
     *  - Imágenes → galería: DCIM/Camera (carrete) o Pictures/EscanerDocs (álbum propio)
     *  - PDF → Descargas/EscanerDocs (la galería no muestra PDF)
     * Devuelve una descripción de dónde quedaron.
     */
    suspend fun saveToDevice(
        context: Context,
        files: List<File>,
        format: ExportFormat,
        cameraRoll: Boolean
    ): String = withContext(Dispatchers.IO) {
        val isImage = format != ExportFormat.PDF
        for (f in files) {
            if (isImage) saveImage(context, f, format.mime, cameraRoll) else savePdf(context, f)
        }
        when {
            !isImage -> "Descargas/$FOLDER_NAME"
            cameraRoll -> "la galería (carrete de la cámara)"
            else -> "la galería (álbum $FOLDER_NAME)"
        }
    }

    private fun saveImage(context: Context, file: File, mime: String, cameraRoll: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = if (cameraRoll) Environment.DIRECTORY_DCIM + "/Camera"
            else Environment.DIRECTORY_PICTURES + "/" + FOLDER_NAME
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, uniqueName(file.name))
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            insertAndCopy(context, collection, values, file)
        } else {
            @Suppress("DEPRECATION")
            val dir = if (cameraRoll) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera")
            else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER_NAME)
            legacyCopy(context, file, dir, mime)
        }
    }

    private fun savePdf(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, uniqueName(file.name))
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER_NAME)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            insertAndCopy(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, values, file)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER_NAME)
            legacyCopy(context, file, dir, "application/pdf")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insertAndCopy(context: Context, collection: Uri, values: ContentValues, file: File) {
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: error("No se pudo crear el archivo")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("No se pudo escribir el archivo")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun legacyCopy(context: Context, file: File, dir: File, mime: String) {
        dir.mkdirs()
        var target = File(dir, file.name)
        var n = 1
        while (target.exists()) {
            target = File(dir, file.nameWithoutExtension + " ($n)." + file.extension)
            n++
        }
        FileOutputStream(target).use { out -> file.inputStream().use { it.copyTo(out) } }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
    }

    /** Agrega la hora para evitar nombres repetidos en la galería. */
    private fun uniqueName(name: String): String {
        val dot = name.lastIndexOf('.')
        val stamp = (System.currentTimeMillis() % 100000).toString()
        return if (dot > 0) name.substring(0, dot) + "_" + stamp + name.substring(dot) else name + "_" + stamp
    }

    /** Guarda un archivo en una ubicación elegida por el usuario (selector del sistema). */
    suspend fun copyToUri(context: Context, file: File, uri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            ?: error("No se pudo escribir en la ubicación elegida")
    }

    // ------------------------------------------------------------------ compartir

    fun isInstalled(context: Context, target: ShareTarget): Boolean = installedPackage(context, target) != null

    fun installedPackage(context: Context, target: ShareTarget): String? =
        target.packages.firstOrNull { pkg ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(pkg, 0)
                }
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }

    enum class ShareResult { OK, NOT_INSTALLED, NOT_SUPPORTED }

    /**
     * Comparte los archivos. Si [target] es null abre el selector de Android con todas las apps.
     */
    fun share(context: Context, files: List<File>, mime: String, subject: String, target: ShareTarget?): ShareResult {
        if (files.isEmpty()) return ShareResult.NOT_SUPPORTED
        val authority = context.packageName + ".fileprovider"
        val uris = files.map { FileProvider.getUriForFile(context, authority, it) }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = mime
        intent.putExtra(Intent.EXTRA_SUBJECT, subject)
        val clip = ClipData.newRawUri(subject, uris.first())
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (target == null) {
            val chooser = Intent.createChooser(intent, "Compartir con…")
            if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            return ShareResult.OK
        }
        val pkg = installedPackage(context, target) ?: return ShareResult.NOT_INSTALLED
        intent.setPackage(pkg)
        return try {
            context.startActivity(intent)
            ShareResult.OK
        } catch (e: ActivityNotFoundException) {
            ShareResult.NOT_SUPPORTED
        }
    }

    fun shareText(context: Context, text: String, subject: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir texto"))
    }
}
