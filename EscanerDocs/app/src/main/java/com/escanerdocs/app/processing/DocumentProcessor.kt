package com.escanerdocs.app.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import com.escanerdocs.app.EscanerApp
import com.escanerdocs.app.data.Quad
import com.escanerdocs.app.data.ScanFilter
import com.escanerdocs.app.data.ScanPage
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Todo el procesamiento de imagen ocurre en el teléfono:
 *  - detección automática de los bordes del documento
 *  - corrección de perspectiva (recorte)
 *  - rotación y filtros (mejorado, grises, blanco y negro, aclarar)
 */
object DocumentProcessor {

    private const val TAG = "DocumentProcessor"

    // ---------------------------------------------------------------------------------------
    // Detección de bordes
    // ---------------------------------------------------------------------------------------

    /** Devuelve las esquinas del documento o null si no se encontró nada convincente. */
    fun detectDocument(bitmap: Bitmap): Quad? {
        if (!EscanerApp.openCvReady) return null
        return try {
            detectInternal(bitmap)
        } catch (t: Throwable) {
            Log.w(TAG, "Fallo en la detección", t)
            null
        }
    }

    private fun detectInternal(bitmap: Bitmap): Quad? {
        val rgba = Mat()
        Utils.bitmapToMat(ensureArgb(bitmap), rgba)

        val workSide = 600.0
        val scale = min(1.0, workSide / max(rgba.cols(), rgba.rows()))
        val small = Mat()
        Imgproc.resize(rgba, small, Size(rgba.cols() * scale, rgba.rows() * scale), 0.0, 0.0, Imgproc.INTER_AREA)
        rgba.release()

        val gray = Mat()
        Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)

        val w = small.cols().toDouble()
        val h = small.rows().toDouble()
        small.release()
        val imageArea = w * h

        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))

        // Varias estrategias: bordes con distintos umbrales y umbral de Otsu.
        val strategies: List<(Mat) -> Mat> = listOf(
            { g -> canny(g, 30.0, 90.0, kernel) },
            { g -> canny(g, 60.0, 180.0, kernel) },
            { g -> canny(g, 10.0, 50.0, kernel) },
            { g ->
                val bin = Mat()
                Imgproc.threshold(g, bin, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
                Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, kernel)
                bin
            }
        )

        var best: Array<Point>? = null
        var bestArea = 0.0
        for (strategy in strategies) {
            val edges = strategy(gray)
            val found = findBestQuad(edges, imageArea)
            edges.release()
            if (found != null && found.second > bestArea) {
                best = found.first
                bestArea = found.second
            }
            // Si ya encontramos algo grande, no hace falta seguir.
            if (bestArea > imageArea * 0.5) break
        }
        gray.release()
        kernel.release()

        val pts = best ?: return null
        val ordered = orderPoints(pts)
        val values = FloatArray(8)
        for (i in 0 until 4) {
            values[i * 2] = (ordered[i].x / w).toFloat().coerceIn(0f, 1f)
            values[i * 2 + 1] = (ordered[i].y / h).toFloat().coerceIn(0f, 1f)
        }
        return Quad(values)
    }

    private fun canny(gray: Mat, low: Double, high: Double, kernel: Mat): Mat {
        val edges = Mat()
        Imgproc.Canny(gray, edges, low, high)
        Imgproc.dilate(edges, edges, kernel)
        return edges
    }

    /** Busca el cuadrilátero convexo más grande. Devuelve sus puntos y su área. */
    private fun findBestQuad(binary: Mat, imageArea: Double): Pair<Array<Point>, Double>? {
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()

        val sorted = contours.sortedByDescending { Imgproc.contourArea(it) }.take(12)
        var result: Pair<Array<Point>, Double>? = null

        for (contour in sorted) {
            val area = Imgproc.contourArea(contour)
            if (area < imageArea * 0.12) break

            val curve = MatOfPoint2f(*contour.toArray())
            val peri = Imgproc.arcLength(curve, true)
            var quadPts: Array<Point>? = null

            for (factor in doubleArrayOf(0.02, 0.03, 0.05)) {
                val approx = MatOfPoint2f()
                Imgproc.approxPolyDP(curve, approx, factor * peri, true)
                if (approx.total() == 4L) {
                    val asInt = MatOfPoint(*approx.toArray())
                    val convex = Imgproc.isContourConvex(asInt)
                    asInt.release()
                    if (convex) {
                        quadPts = approx.toArray()
                        approx.release()
                        break
                    }
                }
                approx.release()
            }

            // Si el contorno es grande pero no tiene 4 lados claros, usamos su rectángulo mínimo.
            if (quadPts == null && area > imageArea * 0.25) {
                val rect = Imgproc.minAreaRect(curve)
                val boxPts = arrayOfNulls<Point>(4)
                rect.points(boxPts)
                quadPts = boxPts.filterNotNull().toTypedArray().takeIf { it.size == 4 }
            }
            curve.release()

            if (quadPts != null) {
                result = quadPts to area
                break
            }
        }
        contours.forEach { it.release() }
        return result
    }

    /** Ordena: arriba-izq, arriba-der, abajo-der, abajo-izq. */
    private fun orderPoints(pts: Array<Point>): Array<Point> {
        val tl = pts.minByOrNull { it.x + it.y }!!
        val br = pts.maxByOrNull { it.x + it.y }!!
        val tr = pts.minByOrNull { it.y - it.x }!!
        val bl = pts.maxByOrNull { it.y - it.x }!!
        return arrayOf(tl, tr, br, bl)
    }

    // ---------------------------------------------------------------------------------------
    // Render completo de una página: recorte -> rotación -> filtro
    // ---------------------------------------------------------------------------------------

    fun render(original: Bitmap, page: ScanPage): Bitmap {
        val cropped = if (page.quad.isFullImage) original else warp(original, page.quad)
        val rotated = ImageUtils.rotate(cropped, page.rotation)
        if (rotated !== cropped && cropped !== original) cropped.recycle()
        val filtered = applyFilter(rotated, page.filter)
        if (filtered !== rotated && rotated !== original) rotated.recycle()
        return filtered
    }

    /** Corrige la perspectiva del documento a partir de sus 4 esquinas. */
    fun warp(src: Bitmap, quad: Quad): Bitmap {
        val p = Array(4) { i -> Point(quad.x(i) * src.width.toDouble(), quad.y(i) * src.height.toDouble()) }
        val widthTop = dist(p[0], p[1])
        val widthBottom = dist(p[3], p[2])
        val heightLeft = dist(p[0], p[3])
        val heightRight = dist(p[1], p[2])
        val outW = max(widthTop, widthBottom).roundToInt().coerceAtLeast(10)
        val outH = max(heightLeft, heightRight).roundToInt().coerceAtLeast(10)

        if (!EscanerApp.openCvReady) return warpWithAndroid(src, p, outW, outH)

        return try {
            val srcMat = Mat()
            Utils.bitmapToMat(ensureArgb(src), srcMat)
            val from = MatOfPoint2f(*p)
            val to = MatOfPoint2f(
                Point(0.0, 0.0),
                Point(outW - 1.0, 0.0),
                Point(outW - 1.0, outH - 1.0),
                Point(0.0, outH - 1.0)
            )
            val transform = Imgproc.getPerspectiveTransform(from, to)
            val out = Mat()
            Imgproc.warpPerspective(
                srcMat, out, transform, Size(outW.toDouble(), outH.toDouble()),
                Imgproc.INTER_CUBIC
            )
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(out, bmp)
            srcMat.release(); from.release(); to.release(); transform.release(); out.release()
            bmp
        } catch (t: Throwable) {
            Log.w(TAG, "warp con OpenCV falló, usando Android", t)
            warpWithAndroid(src, p, outW, outH)
        }
    }

    /** Alternativa sin OpenCV usando Matrix.setPolyToPoly. */
    private fun warpWithAndroid(src: Bitmap, p: Array<Point>, outW: Int, outH: Int): Bitmap {
        val srcPts = FloatArray(8) { i -> if (i % 2 == 0) p[i / 2].x.toFloat() else p[i / 2].y.toFloat() }
        val dstPts = floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat())
        val m = Matrix()
        m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    // ---------------------------------------------------------------------------------------
    // Filtros
    // ---------------------------------------------------------------------------------------

    fun applyFilter(src: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return src
        if (!EscanerApp.openCvReady) return applyFilterFallback(src, filter)
        return try {
            applyFilterCv(src, filter)
        } catch (t: Throwable) {
            Log.w(TAG, "Filtro con OpenCV falló", t)
            applyFilterFallback(src, filter)
        }
    }

    private fun applyFilterCv(src: Bitmap, filter: ScanFilter): Bitmap {
        val rgba = Mat()
        Utils.bitmapToMat(ensureArgb(src), rgba)
        val result: Mat = when (filter) {
            ScanFilter.ENHANCED -> {
                val rgb = Mat()
                Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
                val planes = ArrayList<Mat>()
                Core.split(rgb, planes)
                val cleaned = planes.map { plane ->
                    val c = removeShadows(plane)
                    plane.release()
                    c
                }
                val merged = Mat()
                Core.merge(cleaned, merged)
                cleaned.forEach { it.release() }
                // Un poco más de contraste para que el texto resalte.
                Core.convertScaleAbs(merged, merged, 1.12, -14.0)
                val out = Mat()
                Imgproc.cvtColor(merged, out, Imgproc.COLOR_RGB2RGBA)
                rgb.release(); merged.release()
                out
            }
            ScanFilter.GRAYSCALE -> {
                val gray = Mat()
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
                val cleaned = removeShadows(gray)
                Core.convertScaleAbs(cleaned, cleaned, 1.08, -8.0)
                val out = Mat()
                Imgproc.cvtColor(cleaned, out, Imgproc.COLOR_GRAY2RGBA)
                gray.release(); cleaned.release()
                out
            }
            ScanFilter.BLACK_WHITE -> {
                val gray = Mat()
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
                val cleaned = removeShadows(gray)
                var block = (max(gray.cols(), gray.rows()) / 40).coerceIn(15, 75)
                if (block % 2 == 0) block += 1
                val bw = Mat()
                Imgproc.adaptiveThreshold(
                    cleaned, bw, 255.0,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY,
                    block, 14.0
                )
                val out = Mat()
                Imgproc.cvtColor(bw, out, Imgproc.COLOR_GRAY2RGBA)
                gray.release(); cleaned.release(); bw.release()
                out
            }
            ScanFilter.LIGHTEN -> {
                val out = Mat()
                rgba.convertTo(out, CvType.CV_8UC4, 1.15, 28.0)
                out
            }
            ScanFilter.ORIGINAL -> rgba.clone()
        }
        val bmp = Bitmap.createBitmap(result.cols(), result.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(result, bmp)
        rgba.release(); result.release()
        return bmp
    }

    /**
     * Elimina sombras e iluminación desigual: estima el "fondo" del papel
     * (dilatación + mediana sobre una versión pequeña) y divide la imagen por él.
     */
    private fun removeShadows(plane: Mat): Mat {
        val longest = max(plane.cols(), plane.rows()).toDouble()
        val s = min(1.0, 1000.0 / longest)
        val small = Mat()
        Imgproc.resize(plane, small, Size(plane.cols() * s, plane.rows() * s), 0.0, 0.0, Imgproc.INTER_AREA)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
        Imgproc.dilate(small, small, kernel)
        Imgproc.medianBlur(small, small, 21)
        val background = Mat()
        Imgproc.resize(small, background, plane.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
        val out = Mat()
        Core.divide(plane, background, out, 255.0)
        small.release(); kernel.release(); background.release()
        return out
    }

    /** Filtros básicos sin OpenCV (por si la librería nativa no carga). */
    private fun applyFilterFallback(src: Bitmap, filter: ScanFilter): Bitmap {
        val cm = ColorMatrix()
        when (filter) {
            ScanFilter.GRAYSCALE -> cm.setSaturation(0f)
            ScanFilter.BLACK_WHITE -> {
                cm.setSaturation(0f)
                val k = 2.2f
                val t = -160f
                cm.postConcat(ColorMatrix(floatArrayOf(
                    k, 0f, 0f, 0f, t,
                    0f, k, 0f, 0f, t,
                    0f, 0f, k, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                )))
            }
            ScanFilter.ENHANCED -> cm.set(floatArrayOf(
                1.25f, 0f, 0f, 0f, -20f,
                0f, 1.25f, 0f, 0f, -20f,
                0f, 0f, 1.25f, 0f, -20f,
                0f, 0f, 0f, 1f, 0f
            ))
            ScanFilter.LIGHTEN -> cm.set(floatArrayOf(
                1.15f, 0f, 0f, 0f, 28f,
                0f, 1.15f, 0f, 0f, 28f,
                0f, 0f, 1.15f, 0f, 28f,
                0f, 0f, 0f, 1f, 0f
            ))
            ScanFilter.ORIGINAL -> return src
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun ensureArgb(bitmap: Bitmap): Bitmap =
        if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
        else bitmap.copy(Bitmap.Config.ARGB_8888, false)
}
