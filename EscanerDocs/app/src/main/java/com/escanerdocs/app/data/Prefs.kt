package com.escanerdocs.app.data

import android.content.Context

/** Preferencias simples que se recuerdan entre usos. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("escaner_prefs", Context.MODE_PRIVATE)

    var exportFormat: ExportFormat
        get() = ExportFormat.fromName(sp.getString("format", null))
        set(v) = sp.edit().putString("format", v.name).apply()

    var pageSize: PdfPageSize
        get() = PdfPageSize.fromName(sp.getString("page_size", null))
        set(v) = sp.edit().putString("page_size", v.name).apply()

    var quality: ExportQuality
        get() = ExportQuality.fromName(sp.getString("quality", null))
        set(v) = sp.edit().putString("quality", v.name).apply()

    var defaultFilter: ScanFilter
        get() = ScanFilter.fromName(sp.getString("default_filter", null))
        set(v) = sp.edit().putString("default_filter", v.name).apply()

    var autoDetect: Boolean
        get() = sp.getBoolean("auto_detect", true)
        set(v) = sp.edit().putBoolean("auto_detect", v).apply()

    var pdfMargins: Boolean
        get() = sp.getBoolean("pdf_margins", false)
        set(v) = sp.edit().putBoolean("pdf_margins", v).apply()

    /** true: DCIM/Camera (carrete). false: álbum propio Pictures/EscanerDocs. */
    var saveToCameraRoll: Boolean
        get() = sp.getBoolean("camera_roll", true)
        set(v) = sp.edit().putBoolean("camera_roll", v).apply()

    /** Al guardar un PDF, guardar también cada página como imagen en la galería. */
    var pdfAlsoImages: Boolean
        get() = sp.getBoolean("pdf_also_images", false)
        set(v) = sp.edit().putBoolean("pdf_also_images", v).apply()

    /** true: después de escanear se muestra la pantalla de recorte para revisar cada página. */
    var reviewCropAfterScan: Boolean
        get() = sp.getBoolean("review_crop", false)
        set(v) = sp.edit().putBoolean("review_crop", v).apply()
}
