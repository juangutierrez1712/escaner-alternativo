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
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.acos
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
            // 1) Método principal: borrar la tinta y buscar las 4 líneas rectas del borde.
            // 2) Respaldo: contornos (útil con bordes curvos o rotos).
            detectByLines(bitmap) ?: detectInternal(bitmap)
        } catch (t: Throwable) {
            Log.w(TAG, "Fallo en la detección", t)
            null
        }
    }


    // ---------------------------------------------------------------------------------------
    // Detección por líneas (v1.2)
    //
    // Idea: el texto, las notas y los pentagramas son trazos oscuros y finos. Un "cierre"
    // morfológico los borra y deja solo las zonas de papel; así, los bordes que quedan son
    // casi exclusivamente los contornos de las hojas, incluso sobre otras hojas impresas.
    // Luego se buscan líneas rectas largas (Hough) y se prueban combinaciones de 2 líneas
    // horizontales + 2 verticales; gana el cuadrilátero con el borde más continuo y mayor área.
    // ---------------------------------------------------------------------------------------

    /** Línea en forma normal: nx·x + ny·y = rho. */
    private class Line(val nx: Double, val ny: Double, val rho: Double, var length: Double, val horizontal: Boolean)

    private class EdgeImage(val data: ByteArray, val w: Int, val h: Int) {
        fun on(x: Int, y: Int) = data[y * w + x].toInt() != 0
    }

    private fun detectByLines(bitmap: Bitmap): Quad? {
        val rgba = Mat()
        Utils.bitmapToMat(ensureArgb(bitmap), rgba)
        val scale = min(1.0, 640.0 / max(rgba.cols(), rgba.rows()))
        val small = Mat()
        Imgproc.resize(rgba, small, Size(rgba.cols() * scale, rgba.rows() * scale), 0.0, 0.0, Imgproc.INTER_AREA)
        rgba.release()
        val w = small.cols()
        val h = small.rows()

        // 1. Mapa de bordes sin tinta, en los tres canales Lab (brillo y color).
        val rgb = Mat()
        Imgproc.cvtColor(small, rgb, Imgproc.COLOR_RGBA2RGB)
        small.release()
        val lab = Mat()
        Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
        rgb.release()
        val planes = ArrayList<Mat>()
        Core.split(lab, planes)
        lab.release()

        var k = max(7, max(w, h) / 55)
        if (k % 2 == 0) k += 1
        val closeK = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(k.toDouble(), k.toDouble()))
        val edges = Mat.zeros(h, w, CvType.CV_8UC1)
        val tmp = Mat()
        planes.forEachIndexed { i, ch ->
            Imgproc.morphologyEx(ch, ch, Imgproc.MORPH_CLOSE, closeK)
            Imgproc.medianBlur(ch, ch, 5)
            if (i == 0) Imgproc.Canny(ch, tmp, 12.0, 36.0) else Imgproc.Canny(ch, tmp, 6.0, 18.0)
            Core.bitwise_or(edges, tmp, edges)
            ch.release()
        }
        tmp.release(); closeK.release()

        // 2. Líneas rectas largas.
        val houghMat = Mat()
        Imgproc.HoughLinesP(edges, houghMat, 1.0, Math.PI / 180, 30, (0.12 * min(w, h)), 12.0)
        val raw = ArrayList<Line>()
        for (r in 0 until houghMat.rows()) {
            val v = houghMat.get(r, 0) ?: continue
            if (v.size < 4) continue
            val dx = v[2] - v[0]
            val dy = v[3] - v[1]
            val len = hypot(dx, dy)
            if (len < 1) continue
            var nx = -dy / len
            var ny = dx / len
            var rho = nx * v[0] + ny * v[1]
            if (rho < 0) { nx = -nx; ny = -ny; rho = -rho }
            raw.add(Line(nx, ny, rho, len, abs(dx) >= abs(dy)))
        }
        houghMat.release()

        // Une segmentos de la misma recta.
        raw.sortByDescending { it.length }
        val merged = ArrayList<Line>()
        val cos3 = kotlin.math.cos(Math.toRadians(3.0))
        for (l in raw) {
            val same = merged.firstOrNull { m ->
                abs(l.nx * m.nx + l.ny * m.ny) > cos3 && abs(l.rho - m.rho) < 8
            }
            if (same != null) same.length += l.length else merged.add(l)
        }
        merged.sortByDescending { it.length }
        val hor = merged.filter { it.horizontal }.take(14)
        val ver = merged.filter { !it.horizontal }.take(14)
        if (hor.size < 2 || ver.size < 2) {
            edges.release()
            return null
        }

        // Mapas para medir qué tanto borde hay sobre cada lado.
        val wide = Mat()
        Imgproc.dilate(edges, wide, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0)))
        val thin = Mat()
        Imgproc.dilate(edges, thin, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))
        edges.release()
        val wideImg = toEdgeImage(wide); wide.release()
        val thinImg = toEdgeImage(thin); thin.release()

        // 3. Combinaciones de 2 horizontales + 2 verticales.
        var best: Array<Point>? = null
        var bestScore = 0.0
        for (a in 0 until hor.size) for (b in a + 1 until hor.size) {
            for (c in 0 until ver.size) for (d in c + 1 until ver.size) {
                val p1 = intersect(hor[a], ver[c]) ?: continue
                val p2 = intersect(hor[a], ver[d]) ?: continue
                val p3 = intersect(hor[b], ver[d]) ?: continue
                val p4 = intersect(hor[b], ver[c]) ?: continue
                val quad = orderPoints(arrayOf(p1, p2, p3, p4))
                val sc = scoreLineQuad(quad, wideImg)
                if (sc > bestScore) {
                    bestScore = sc; best = quad
                }
            }
        }
        val found = best ?: return null

        // 4. Ajuste fino de cada esquina sobre el borde exacto.
        val refined = refineCorners(found, thinImg)
        val values = FloatArray(8)
        for (i in 0 until 4) {
            values[i * 2] = (refined[i].x / w).toFloat().coerceIn(0f, 1f)
            values[i * 2 + 1] = (refined[i].y / h).toFloat().coerceIn(0f, 1f)
        }
        return Quad(values)
    }

    private fun toEdgeImage(m: Mat): EdgeImage {
        val bytes = ByteArray(m.cols() * m.rows())
        m.get(0, 0, bytes)
        return EdgeImage(bytes, m.cols(), m.rows())
    }

    private fun intersect(a: Line, b: Line): Point? {
        val det = a.nx * b.ny - a.ny * b.nx
        if (abs(det) < 1e-6) return null
        val x = (a.rho * b.ny - a.ny * b.rho) / det
        val y = (a.nx * b.rho - a.rho * b.nx) / det
        return Point(x, y)
    }

    /** Fracción de puntos del segmento que caen sobre un borde (0 a 1). */
    private fun edgeSupport(img: EdgeImage, p: Point, q: Point): Double {
        val n = max(8, (hypot(q.x - p.x, q.y - p.y) / 3).toInt())
        var inside = 0
        var hits = 0
        for (i in 0 until n) {
            val t = 0.04 + 0.92 * i / (n - 1)
            val x = (p.x + (q.x - p.x) * t).toInt()
            val y = (p.y + (q.y - p.y) * t).toInt()
            if (x < 0 || y < 0 || x >= img.w || y >= img.h) continue
            inside++
            if (img.on(x, y)) hits++
        }
        if (inside < n * 0.6) return 0.0
        return hits.toDouble() / inside
    }

    private fun scoreLineQuad(q: Array<Point>, img: EdgeImage): Double {
        val w = img.w.toDouble()
        val h = img.h.toDouble()
        for (p in q) {
            if (p.x < -0.03 * w || p.x > 1.03 * w || p.y < -0.03 * h || p.y > 1.03 * h) return 0.0
        }
        val asInt = MatOfPoint(*q)
        val convex = Imgproc.isContourConvex(asInt)
        val area = abs(Imgproc.contourArea(asInt))
        asInt.release()
        if (!convex) return 0.0
        val ratio = area / (w * h)
        if (ratio < 0.08 || ratio > 0.97) return 0.0
        for (i in 0 until 4) {
            val angle = angleDeg(q[(i + 3) % 4], q[i], q[(i + 1) % 4])
            if (angle < 55 || angle > 125) return 0.0
        }
        var sum = 0.0
        var minS = 1.0
        for (i in 0 until 4) {
            val sp = edgeSupport(img, q[i], q[(i + 1) % 4])
            if (sp < 0.35) return 0.0
            sum += sp
            minS = min(minS, sp)
        }
        val mean = sum / 4
        return mean * mean * minS * kotlin.math.sqrt(ratio)
    }

    /** Mueve cada esquina unos píxeles mientras eso aumente el borde que cubren los lados. */
    private fun refineCorners(start: Array<Point>, img: EdgeImage): Array<Point> {
        var q = Array(4) { Point(start[it].x, start[it].y) }
        fun total(c: Array<Point>): Double {
            var t = 0.0
            for (i in 0 until 4) t += edgeSupport(img, c[i], c[(i + 1) % 4])
            return t
        }
        var current = total(q)
        val moves = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
        for (step in intArrayOf(4, 2, 1)) {
            var improved = true
            var guard = 0
            while (improved && guard < 200) {
                improved = false
                guard++
                for (i in 0 until 4) {
                    for (mv in moves) {
                        val candidate = Array(4) { Point(q[it].x, q[it].y) }
                        candidate[i] = Point(q[i].x + mv[0] * step, q[i].y + mv[1] * step)
                        val v = total(candidate)
                        if (v > current + 1e-6) {
                            q = candidate; current = v; improved = true
                        }
                    }
                }
            }
        }
        return q
    }

    /** Cuadrilátero candidato con su puntaje (más grande y más rectangular = mejor). */
    private class Candidate(val pts: Array<Point>, val score: Double)

    /**
     * Detección robusta: prueba varios "mapas de bordes" (gris, cada canal de color,
     * saturación, umbrales automáticos) y se queda con el cuadrilátero más grande y más
     * parecido a una hoja. Así funciona con hojas sobre mesas de madera, telas, fondos claros, etc.
     */
    private fun detectInternal(bitmap: Bitmap): Quad? {
        val rgba = Mat()
        Utils.bitmapToMat(ensureArgb(bitmap), rgba)

        val workSide = 800.0
        val scale = min(1.0, workSide / max(rgba.cols(), rgba.rows()))
        val small = Mat()
        Imgproc.resize(rgba, small, Size(rgba.cols() * scale, rgba.rows() * scale), 0.0, 0.0, Imgproc.INTER_AREA)
        rgba.release()

        val rgb = Mat()
        Imgproc.cvtColor(small, rgb, Imgproc.COLOR_RGBA2RGB)
        small.release()
        Imgproc.GaussianBlur(rgb, rgb, Size(5.0, 5.0), 0.0)

        val w = rgb.cols().toDouble()
        val h = rgb.rows().toDouble()

        val gray = Mat()
        Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
        val hsv = Mat()
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
        val hsvPlanes = ArrayList<Mat>()
        Core.split(hsv, hsvPlanes)
        hsv.release()
        val saturation = hsvPlanes[1]
        hsvPlanes[0].release(); hsvPlanes[2].release()
        val rgbPlanes = ArrayList<Mat>()
        Core.split(rgb, rgbPlanes)
        rgb.release()

        val dilateK = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        val closeK = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))

        fun finishEdges(edges: Mat): Mat {
            Imgproc.dilate(edges, edges, dilateK)
            Imgproc.morphologyEx(edges, edges, Imgproc.MORPH_CLOSE, closeK)
            return edges
        }

        // Umbrales automáticos según el brillo medio de la foto.
        val mean = Core.mean(gray).`val`[0]
        val autoLow = (0.66 * mean).coerceIn(10.0, 120.0)
        val autoHigh = (1.33 * mean).coerceIn(40.0, 250.0)

        val edgeMaps: List<() -> Mat> = listOf(
            { finishEdges(Mat().also { Imgproc.Canny(gray, it, autoLow, autoHigh) }) },
            {
                // Bordes en cada canal de color + saturación (la hoja es blanca/poco saturada).
                val acc = Mat.zeros(gray.size(), CvType.CV_8UC1)
                val tmp = Mat()
                for (plane in rgbPlanes + saturation) {
                    Imgproc.Canny(plane, tmp, 40.0, 120.0)
                    Core.bitwise_or(acc, tmp, acc)
                }
                tmp.release()
                finishEdges(acc)
            },
            { finishEdges(Mat().also { Imgproc.Canny(gray, it, 20.0, 60.0) }) },
            {
                // Hoja clara sobre fondo más oscuro.
                val bin = Mat()
                Imgproc.threshold(gray, bin, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
                Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, closeK)
                bin
            },
            {
                // Hoja poco saturada sobre fondo de color (madera, tela...).
                val bin = Mat()
                Imgproc.threshold(saturation, bin, 0.0, 255.0, Imgproc.THRESH_BINARY_INV + Imgproc.THRESH_OTSU)
                Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, closeK)
                bin
            }
        )

        var best: Candidate? = null
        for (makeEdges in edgeMaps) {
            val edges = makeEdges()
            val c = findBestQuad(edges, w, h)
            edges.release()
            if (c != null && (best == null || c.score > best.score)) best = c
        }

        gray.release(); saturation.release()
        rgbPlanes.forEach { it.release() }
        dilateK.release(); closeK.release()

        val pts = best?.pts ?: return null
        val ordered = orderPoints(pts)
        val values = FloatArray(8)
        for (i in 0 until 4) {
            values[i * 2] = (ordered[i].x / w).toFloat().coerceIn(0f, 1f)
            values[i * 2 + 1] = (ordered[i].y / h).toFloat().coerceIn(0f, 1f)
        }
        return Quad(values)
    }

    /** Busca, entre los contornos grandes, el mejor cuadrilátero con forma de hoja. */
    private fun findBestQuad(binary: Mat, w: Double, h: Double): Candidate? {
        val imageArea = w * h
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()

        val sorted = contours
            .map { it to Imgproc.contourArea(it) }
            .filter { it.second >= imageArea * 0.10 }
            .sortedByDescending { it.second }
            .take(15)

        var best: Candidate? = null
        for ((contour, _) in sorted) {
            val raw = contour.toArray()
            // Se prueba el contorno tal cual y su envolvente convexa (tapa bordes rotos o dedos).
            val hullIdx = MatOfInt()
            Imgproc.convexHull(contour, hullIdx)
            val hullPts = hullIdx.toArray().map { raw[it] }.toTypedArray()
            hullIdx.release()

            for (shape in listOf(raw, hullPts)) {
                if (shape.size < 4) continue
                val curve = MatOfPoint2f(*shape)
                val peri = Imgproc.arcLength(curve, true)
                for (factor in doubleArrayOf(0.015, 0.02, 0.03, 0.045, 0.06)) {
                    val approx = MatOfPoint2f()
                    Imgproc.approxPolyDP(curve, approx, factor * peri, true)
                    val pts = approx.toArray()
                    approx.release()
                    if (pts.size == 4) {
                        val score = scoreQuad(pts, w, h)
                        if (score > 0 && (best == null || score > best.score)) best = Candidate(pts, score)
                        break
                    }
                }
                curve.release()
            }
        }
        contours.forEach { it.release() }
        return best
    }

    /** Puntaje del cuadrilátero; 0 si no parece una hoja. */
    private fun scoreQuad(pts: Array<Point>, w: Double, h: Double): Double {
        val asInt = MatOfPoint(*pts)
        val convex = Imgproc.isContourConvex(asInt)
        val area = abs(Imgproc.contourArea(asInt))
        asInt.release()
        if (!convex) return 0.0

        val ratio = area / (w * h)
        // Muy pequeño: probablemente no es la hoja. Casi toda la foto: es el marco, no la hoja.
        if (ratio < 0.10 || ratio > 0.985) return 0.0

        val o = orderPoints(pts)
        // Ángulos internos razonables (la perspectiva los deforma, pero no tanto).
        var anglePenalty = 0.0
        for (i in 0 until 4) {
            val a = o[(i + 3) % 4]
            val b = o[i]
            val c = o[(i + 1) % 4]
            val angle = angleDeg(a, b, c)
            if (angle < 40 || angle > 140) return 0.0
            anglePenalty += abs(angle - 90) / 90.0
        }
        // Lados opuestos de longitudes parecidas.
        val top = dist(o[0], o[1]); val bottom = dist(o[3], o[2])
        val left = dist(o[0], o[3]); val right = dist(o[1], o[2])
        if (min(top, bottom) / max(top, bottom) < 0.45) return 0.0
        if (min(left, right) / max(left, right) < 0.45) return 0.0

        // Penaliza cuadriláteros cuyos 4 lados están pegados al borde de la foto.
        val margin = 0.01 * max(w, h)
        val onBorder = o.count { it.x < margin || it.y < margin || it.x > w - margin || it.y > h - margin }
        val borderFactor = if (onBorder == 4) 0.6 else 1.0

        return ratio * (1.0 - 0.5 * anglePenalty / 4.0) * borderFactor
    }

    private fun angleDeg(a: Point, b: Point, c: Point): Double {
        val v1x = a.x - b.x; val v1y = a.y - b.y
        val v2x = c.x - b.x; val v2y = c.y - b.y
        val dot = v1x * v2x + v1y * v2y
        val den = hypot(v1x, v1y) * hypot(v2x, v2y)
        if (den == 0.0) return 0.0
        return Math.toDegrees(acos((dot / den).coerceIn(-1.0, 1.0)))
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
        val filtered = applyFilter(rotated, page.filter, page.strength)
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

    /**
     * Aplica el filtro con una intensidad de 0 a 100 %.
     * Con menos de 100 % se mezcla el resultado con la imagen de base:
     *  - Blanco y negro: se mezcla con la versión en grises limpia (texto menos "quemado").
     *  - Los demás: se mezcla con la foto original.
     */
    fun applyFilter(src: Bitmap, filter: ScanFilter, strength: Int = 100): Bitmap {
        if (filter == ScanFilter.ORIGINAL || strength <= 0) return src
        if (!EscanerApp.openCvReady) return applyFilterFallback(src, filter, strength)
        return try {
            applyFilterCv(src, filter, strength)
        } catch (t: Throwable) {
            Log.w(TAG, "Filtro con OpenCV falló", t)
            applyFilterFallback(src, filter, strength)
        }
    }

    private fun applyFilterCv(src: Bitmap, filter: ScanFilter, strength: Int): Bitmap {
        val rgba = Mat()
        Utils.bitmapToMat(ensureArgb(src), rgba)
        var blendBase: Mat? = null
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
                if (strength < 100) {
                    blendBase = Mat().also { Imgproc.cvtColor(cleaned, it, Imgproc.COLOR_GRAY2RGBA) }
                }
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
        val s = strength.coerceIn(0, 100) / 100.0
        if (s < 0.999) {
            val base = blendBase ?: rgba
            Core.addWeighted(result, s, base, 1.0 - s, 0.0, result)
        }
        val bmp = Bitmap.createBitmap(result.cols(), result.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(result, bmp)
        rgba.release(); result.release(); blendBase?.release()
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
    private fun applyFilterFallback(src: Bitmap, filter: ScanFilter, strength: Int): Bitmap {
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
        val canvas = Canvas(out)
        canvas.drawBitmap(src, 0f, 0f, null)
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(cm)
            alpha = (strength.coerceIn(0, 100) * 255 / 100)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun ensureArgb(bitmap: Bitmap): Bitmap =
        if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
        else bitmap.copy(Bitmap.Config.ARGB_8888, false)
}
