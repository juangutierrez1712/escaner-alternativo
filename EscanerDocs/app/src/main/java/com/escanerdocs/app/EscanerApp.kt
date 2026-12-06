package com.escanerdocs.app

import android.app.Application
import android.util.Log
import com.escanerdocs.app.data.DocumentRepository
import org.opencv.android.OpenCVLoader

class EscanerApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Carga la librería nativa de OpenCV incluida en el APK (no usa internet).
        openCvReady = try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            Log.e("EscanerApp", "No se pudo cargar OpenCV", t)
            false
        }
        DocumentRepository.init(this)
    }

    companion object {
        /** Si es false, la app sigue funcionando pero sin detección automática ni filtros. */
        @Volatile
        var openCvReady: Boolean = false
            private set
    }
}
