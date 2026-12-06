package com.escanerdocs.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.escanerdocs.app.data.Quad
import com.escanerdocs.app.ui.theme.CropAccent
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Muestra la imagen con un cuadrilátero de 4 esquinas arrastrables.
 * Mientras se arrastra aparece una lupa para ubicar la esquina con precisión.
 */
@Composable
fun CropView(
    image: ImageBitmap,
    quad: Quad,
    onQuadChange: (Quad) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val handleRadius = with(density) { 11.dp.toPx() }
    val touchRadius = with(density) { 56.dp.toPx() }
    val loupeRadius = with(density) { 58.dp.toPx() }
    val loupeMargin = with(density) { 16.dp.toPx() }
    val zoom = 2.2f

    val currentQuad by rememberUpdatedState(quad)
    val currentOnChange by rememberUpdatedState(onQuadChange)

    var activeCorner by remember { mutableIntStateOf(-1) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(modifier) {
        val cw = constraints.maxWidth.toFloat()
        val ch = constraints.maxHeight.toFloat()
        val padding = with(density) { 18.dp.toPx() }
        val scale = min((cw - 2 * padding) / image.width, (ch - 2 * padding) / image.height)
        val dw = image.width * scale
        val dh = image.height * scale
        val imgRect = Rect(Offset((cw - dw) / 2f, (ch - dh) / 2f), androidx.compose.ui.geometry.Size(dw, dh))

        fun toScreen(q: Quad, i: Int) = Offset(imgRect.left + q.x(i) * dw, imgRect.top + q.y(i) * dh)

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(imgRect) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val q = currentQuad
                            var best = -1
                            var bestDist = Float.MAX_VALUE
                            for (i in 0 until 4) {
                                val d = (toScreen(q, i) - start).getDistance()
                                if (d < bestDist) {
                                    bestDist = d; best = i
                                }
                            }
                            if (bestDist <= touchRadius) {
                                activeCorner = best
                                dragPos = toScreen(q, best)
                            } else {
                                activeCorner = -1
                            }
                        },
                        onDrag = { change, amount ->
                            if (activeCorner >= 0) {
                                change.consume()
                                dragPos += amount
                                val nx = ((dragPos.x - imgRect.left) / dw).coerceIn(0f, 1f)
                                val ny = ((dragPos.y - imgRect.top) / dh).coerceIn(0f, 1f)
                                currentOnChange(currentQuad.withPoint(activeCorner, nx, ny))
                            }
                        },
                        onDragEnd = { activeCorner = -1 },
                        onDragCancel = { activeCorner = -1 }
                    )
                }
        ) {
            val dstOffset = IntOffset(imgRect.left.roundToInt(), imgRect.top.roundToInt())
            val dstSize = IntSize(dw.roundToInt(), dh.roundToInt())
            drawImage(image, dstOffset = dstOffset, dstSize = dstSize)

            val pts = (0 until 4).map { toScreen(quad, it) }
            val quadPath = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 1 until 4) lineTo(pts[i].x, pts[i].y)
                close()
            }

            // Oscurece lo que queda fuera del recorte.
            val outside = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(imgRect)
                addPath(quadPath)
            }
            drawPath(outside, Color.Black.copy(alpha = 0.5f))
            drawPath(quadPath, CropAccent, style = Stroke(width = 2.5.dp.toPx()))

            pts.forEachIndexed { i, p ->
                val active = i == activeCorner
                drawCircle(Color.White, radius = handleRadius + 3.dp.toPx(), center = p)
                drawCircle(if (active) Color(0xFFFFB020) else CropAccent, radius = handleRadius, center = p)
            }

            // Lupa
            if (activeCorner >= 0) {
                val p = pts[activeCorner]
                // Se ubica en la esquina superior contraria al dedo.
                val onLeft = p.x > size.width / 2
                val center = Offset(
                    if (onLeft) loupeMargin + loupeRadius else size.width - loupeMargin - loupeRadius,
                    loupeMargin + loupeRadius
                )
                val circle = Path().apply {
                    addOval(Rect(center, loupeRadius))
                }
                clipPath(circle) {
                    drawRect(Color.Black, topLeft = center - Offset(loupeRadius, loupeRadius),
                        size = androidx.compose.ui.geometry.Size(loupeRadius * 2, loupeRadius * 2))
                    translate(left = center.x - p.x, top = center.y - p.y) {
                        scale(zoom, pivot = p) {
                            drawImage(image, dstOffset = dstOffset, dstSize = dstSize)
                            drawPath(quadPath, CropAccent, style = Stroke(width = 1.5.dp.toPx()))
                        }
                    }
                }
                drawCircle(Color.White, radius = loupeRadius, center = center, style = Stroke(3.dp.toPx()))
                val cross = 9.dp.toPx()
                drawLine(CropAccent, center - Offset(cross, 0f), center + Offset(cross, 0f), strokeWidth = 2.dp.toPx())
                drawLine(CropAccent, center - Offset(0f, cross), center + Offset(0f, cross), strokeWidth = 2.dp.toPx())
            }
        }
    }
}
